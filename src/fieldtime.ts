/**
 * Nieuwste wijziging wint. Een wijziging uit een offline wachtrij (PWA-outbox, Android-outbox) draagt `at`: het moment
 * waarop hij op het apparaat gemaakt werd, en `sent`: de klok van het apparaat bij versturen. De server bewaart per taak
 * wanneer elk veld het laatst veranderde (`tasks.field_at`, JSON). Was een veld op de server nieuwer dan `at`, dan slaat
 * de wijziging dat veld over: een oude offline wijziging zet een taak die intussen elders verzet is niet terug.
 *
 * Velden (groepen): title, description, remind (remind_at en repeat samen), location, done (met occurrence/action/undo).
 * Zonder `at` (oudere clients) gaat alles door zoals altijd; de server zet de tijd dan op nu.
 *
 * Per veld staat er ook wie het als laatste schreef (`field_at.by`, het `x-tick-op` van die wijziging). Een wijziging van
 * hetzelfde apparaat met een hoger volgnummer is altijd nieuwer, ook als de klok er intussen teruggezet is (writtenBefore).
 */

/** Zo ver terug mag `at` liggen; ouder telt als zo lang geleden (ook voor tickBase in index.ts). */
export const CLIENT_AT_MAX_AGE_MS = 7 * 86_400_000;
/** Loopt de klok van het apparaat (volgens `sent`) meer dan dit voor of achter, dan rekent de server `at` om. */
export const SKEW_FIX_MS = 60_000;
/** Pas zoveel nieuwer telt een veld op de server als echt nieuwer (schommelingen van klok en netwerk). */
export const NEWER_BY_MS = 2_000;

export type FieldGroup = 'title' | 'description' | 'remind' | 'location' | 'done';

/** Welke sleutels van een PATCH-body bij welke groep horen. */
const KEYS: Record<FieldGroup, string[]> = {
  title: ['title'],
  description: ['description'],
  remind: ['remind_at', 'repeat'],
  location: ['location'],
  done: ['done', 'occurrence', 'action', 'undo'],
};

/** Sleutels die alleen iets over de wijziging zeggen, geen veld zijn. */
const META = new Set(['at', 'sent', 'occurrence', 'action', 'undo']);

const parseMs = (v: unknown): number => (typeof v === 'string' ? Date.parse(v) : NaN);

/**
 * Het moment van de wijziging in servertijd (ms), of null zonder (geldige) `at`. Loopt de klok van het apparaat volgens
 * `sent` meer dan SKEW_FIX_MS ernaast, dan schuift `at` mee met dat verschil. Daarna begrensd: nooit in de toekomst,
 * hooguit CLIENT_AT_MAX_AGE_MS terug. Zo kan een verkeerde klok geen kwaad.
 */
export function clientTime(b: Record<string, unknown>, now = Date.now()): number | null {
  let at = parseMs(b.at);
  if (!Number.isFinite(at)) return null;
  const sent = parseMs(b.sent);
  if (Number.isFinite(sent) && Math.abs(now - sent) > SKEW_FIX_MS) at += now - sent;
  return Math.min(now, Math.max(at, now - CLIENT_AT_MAX_AGE_MS));
}

/** De veldtijden van een taak (`field_at`), leeg bij NULL of onleesbare JSON. */
export function fieldTimes(raw: string | null | undefined): Partial<Record<FieldGroup, string>> {
  if (!raw) return {};
  try {
    const v = JSON.parse(raw) as unknown;
    return v && typeof v === 'object' && !Array.isArray(v) ? v as Partial<Record<FieldGroup, string>> : {};
  } catch {
    return {};
  }
}

/**
 * De body zonder de velden die op de server nieuwer zijn dan `edit` (minstens NEWER_BY_MS), en of er daarna nog iets
 * te wijzigen overblijft. `skipped` noemt de overgeslagen groepen. `op`: het volgnummer van deze wijziging, als hij dat heeft.
 */
export function dropOlder(b: Record<string, unknown>, raw: string | null | undefined, edit: number, op: Op | null = null):
  { body: Record<string, unknown>; skipped: FieldGroup[]; left: boolean } {
  const times = fieldTimes(raw);
  const skipped = (Object.keys(KEYS) as FieldGroup[]).filter((g) =>
    KEYS[g].some((k) => k in b) && parseMs(times[g]) > edit + NEWER_BY_MS && !writtenBefore(raw, g, op));
  if (!skipped.length) return { body: b, skipped, left: true };
  const drop = new Set(skipped.flatMap((g) => KEYS[g]));
  const body = Object.fromEntries(Object.entries(b).filter(([k]) => !drop.has(k)));
  return { body, skipped, left: Object.keys(body).some((k) => !META.has(k)) };
}

/** De groepen die deze body wijzigt (voor het bijwerken van de veldtijden). */
export function groupsIn(b: Record<string, unknown>, ...exclude: FieldGroup[]): FieldGroup[] {
  return (Object.keys(KEYS) as FieldGroup[]).filter((g) => !exclude.includes(g) && KEYS[g].some((k) => k in b && !META.has(k)));
}

const ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/;

/**
 * SQL-stuk voor in een `UPDATE tasks SET …`: zet de veldtijd van `groups` op `at`, of laat een latere staan (een
 * wijziging binnen NEWER_BY_MS mag nog door, maar zet de tijd niet terug). ISO-tijden in hetzelfde formaat sorteren als
 * tekst goed. `at` komt van toISOString (en wordt gecontroleerd), dus het mag letterlijk in de SQL; zo hoeven de
 * bind-plaatsen van de bestaande statements niet te schuiven. Met een voorloopkomma, of leeg zonder groepen. `op`: wie de
 * velden schrijft (null: geen volgnummer, dan telt voortaan alleen de tijd). `ticked`: onthoud ook dat deze wijziging een
 * herhalende taak liet doorschuiven (alreadyTicked).
 */
export function stampSql(groups: FieldGroup[], at: string, op: Op | null = null, ticked = false): string {
  if (!ISO.test(at)) throw new Error(`stampSql: geen ISO-tijd: ${at}`);
  if (!groups.length) return '';
  const pairs = groups.map((g) => `'$.${g}', MAX(COALESCE(json_extract(field_at, '$.${g}'), ''), '${at}')`);
  for (const g of groups) pairs.push(`'$.by.${g}', ${op ? `'${op.device}:${op.seq}'` : 'NULL'}`);
  if (op && ticked) pairs.push(`'$.ticks."${op.device}"', ${op.seq}`);
  return `, field_at = json_set(COALESCE(field_at, '{}'), ${pairs.join(', ')})`;
}

/** Een wijziging uit een outbox: het apparaat en het volgnummer uit `x-tick-op`. */
export type Op = { device: string; seq: number };

/** Leest `x-tick-op: <apparaat>:<volgnummer>`; null zonder (geldige) header. Het apparaat kan veilig in SQL en een JSON-pad. */
export function parseOp(header: string | undefined): Op | null {
  const m = /^([A-Za-z0-9-]{8,64}):(\d{1,15})$/.exec(header ?? '');
  return m && { device: m[1], seq: Number(m[2]) };
}

/** Schreef hetzelfde apparaat veld `g` als laatste, met een lager volgnummer? Dan is `op` nieuwer, wat de tijden ook zeggen. */
function writtenBefore(raw: string | null | undefined, g: FieldGroup, op: Op | null): boolean {
  const by = parseOp(writer(raw, g));
  return !!op && !!by && by.device === op.device && by.seq < op.seq;
}

/** Het `x-tick-op` van wie veld `g` als laatste schreef, of '' als dat er niet was. */
const writer = (raw: string | null | undefined, g: FieldGroup): string =>
  String((fieldTimes(raw) as { by?: Partial<Record<FieldGroup, unknown>> }).by?.[g] ?? '');

/**
 * Liet deze wijziging (of een latere van hetzelfde apparaat) de herhalende taak al doorschuiven? Het volgnummer daarvan
 * staat in `field_at.ticks`, geschreven in dezelfde UPDATE als het doorschuiven zelf (stampSql met `ticked`): staat het er,
 * dan is de tik echt verwerkt.
 */
export function alreadyTicked(raw: string | null | undefined, op: Op | null): boolean {
  const ticks = (fieldTimes(raw) as { ticks?: Record<string, unknown> }).ticks;
  return !!op && Number(ticks?.[op.device] ?? -1) >= op.seq;
}

/** Het moment om een wijziging mee te stempelen: dat van de client (clientTime) of nu, als ISO. */
export const stampTime = (b: Record<string, unknown>): string => new Date(clientTime(b) ?? Date.now()).toISOString();

/**
 * SQL-stuk voor achter de WHERE van een `UPDATE tasks`: alleen als de veldtijden van `groups` nog zijn zoals ze gelezen
 * werden (`raw`). Kwam er intussen een andere wijziging van zo'n veld tussen, dan verandert de UPDATE niets en leest de
 * aanroeper de taak opnieuw; een wijziging van een ánder veld houdt hem niet tegen. Het kijkt alleen naar de rij die de
 * UPDATE toch al leest, dus het kost geen extra rijen. Leeg zonder groepen.
 */
export function unchangedSql(groups: FieldGroup[], raw: string | null | undefined): { sql: string; binds: string[] } {
  const times = fieldTimes(raw);
  return {
    // Ook wie het schreef: de tijd kan gelijk blijven terwijl een ander het veld overnam (NEWER_BY_MS, MAX in stampSql).
    sql: groups.map((g) => ` AND COALESCE(json_extract(field_at, '$.${g}'), '') = ? AND COALESCE(json_extract(field_at, '$.by.${g}'), '') = ?`).join(''),
    binds: groups.flatMap((g) => [String(times[g] ?? ''), writer(raw, g)]),
  };
}
