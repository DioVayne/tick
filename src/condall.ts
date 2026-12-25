import { Hono } from 'hono';
import type { AppEnv, Env } from './index';
import { HttpError } from './errors';
import { userSettingStmt } from './prefs';
import { notifyUser, reminderPayload, RETRY_WINDOW_MS, stillDue, type Locale, type Sender } from './push';
import { armed, HA_TTL, partners, recipients, ROW_SEEN, ROW_SHARE, stale, type HaShare, type HaTrigger } from './hatrigger';
import { translate } from '../public/i18n.js';

/**
 * Condities bij een taak combineren (eerst testfeature "condall", sinds 2026-12-10 voor iedereen; de naam bleef in
 * de routes en de instellingsrijen) (plan: docs/superpowers/specs/2026-11-28-condities-en-of.md,
 * stap 1). Heeft een taak een tijd én een plek, of een tijd én een Home Assistant-trigger, dan kiest de eigenaar
 * "Elke apart" (zoals altijd: elke soort meldt los) of "Pas als alles klopt": één melding, op het moment dat het
 * laatste gebeurt terwijl de rest klopt. De tijd wordt dan "vanaf".
 * - Tijd + plek beslist de Android-telefoon (CondAll.java): vóór de tijd zet hij geen geofence; op de tijd zet hij er
 *   een (bij aankomst met initial trigger, zodat "je bent er al" ook meldt; bij vertrek alleen een echt vertrek).
 *   De server stuurt de telefoon `conditions: "all"` in GET /api/tasks, en stuurt zelf geen tijdmelding.
 * - Tijd + trigger beslist de server: een trigger vóór de tijd wordt onthouden (`condall:held`) en op de tijd gestuurd
 *   door de cron; een trigger na de tijd meldt meteen (gewoon hatrigger). Per trigger kies je in Home Assistant
 *   (integratie ≥ 0.3.0) hoe hij telt: "zolang het zo is" (telt alleen als hij op de tijd aan staat) of "als het
 *   gebeurd is" (telt als hij deze keer al afging); zie `truthOf` (Q-15).
 * - Plek + trigger (met of zonder tijd; Q-9, app ≥ MIN_APP_BOTH) beslist de telefoon, want alleen die weet waar je
 *   bent. De server onthoudt de trigger (`condall:held`, elke keer, ook na de tijd) en stuurt zelf niets; in
 *   GET /api/tasks krijgt de taak `conditions: "all"` en `trigger_at` (wanneer de trigger afging, of null). De app
 *   bewaakt de plek pas vanaf de laatste van tijd en trigger (aankomen: "je bent er al" telt; vertrekken: alleen een
 *   echt vertrek daarna). De server kan de app niet wekken (er is geen stille push): de app hoort van de trigger bij de
 *   volgende sync (elke ~15 minuten, of meteen als je de app opent).
 *
 * Opslag zonder migratie, in `user_settings` van de eigenaar van de taak:
 * - `condall:tasks`: { taskId: true } voor de taken met "Pas als alles klopt";
 * - `condall:held`: { taskId: { by, name, rep, at } }, een trigger die vóór de tijd afging en op de tijd moet melden.
 */
export const ROW_TASKS = 'condall:tasks';
export const ROW_HELD = 'condall:held';
export const MAX_TASKS = 300;
/**
 * Vanaf deze versie kent de Android-app `conditions: "all"`. Een oudere app meldt de plek meteen (te vroeg), dus met
 * een plek is "Pas als alles klopt" pas te kiezen met zo'n telefoon.
 */
export const MIN_APP = '1.15.7';
/** Vanaf deze versie kent de app `trigger_at` (plek + trigger samen); een oudere app zou de trigger negeren. */
export const MIN_APP_BOTH = '1.15.8';

/** De soort combinatie: tijd + plek, tijd + trigger, of plek + trigger (met of zonder tijd). */
export type Kind = 'place' | 'ha' | 'both';

type Held = { by: string; name: string; rep: string | null; at: string };


/** "1.15.7" ≥ "1.15.6"? Per getal vergeleken; iets dat geen versie is, telt als te oud. */
export function versionAtLeast(version: string | null | undefined, min: string): boolean {
  const parse = (v: string) => (/^\d+(\.\d+)*/.exec(v.trim())?.[0] ?? '').split('.').filter(Boolean).map(Number);
  const a = parse(version ?? '');
  if (!a.length) return false;
  const b = parse(min);
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const x = a[i] ?? 0;
    const y = b[i] ?? 0;
    if (x !== y) return x > y;
  }
  return true;
}

/**
 * Mag deze taak "alles" zijn, en welke combinatie is het? Tijd + plek ('place'), tijd + trigger ('ha'), of plek +
 * trigger, met of zonder tijd ('both'). Eén soort alleen: null.
 */
export function combo(t: { remind_at: string | null; loc_lat?: number | null; location?: unknown }, hasHa: boolean): Kind | null {
  const place = t.location !== undefined ? !!t.location : t.loc_lat != null;
  if (place && hasHa) return 'both';
  if (!t.remind_at || place === hasHa) return null;
  return place ? 'place' : 'ha';
}

/** De rijen `key` van deze gebruikers: userId -> object (kapotte JSON telt als leeg). */
async function rowsOf<T>(env: Env, key: string, userIds: string[]): Promise<Map<string, Record<string, T>>> {
  const out = new Map<string, Record<string, T>>();
  if (!userIds.length) return out;
  const { results } = await env.DB.prepare('SELECT user_id, value FROM user_settings WHERE key = ? AND user_id IN (SELECT value FROM json_each(?))')
    .bind(key, JSON.stringify([...new Set(userIds)])).all<{ user_id: string; value: string }>();
  for (const r of results) {
    try {
      const v = JSON.parse(r.value);
      if (v && typeof v === 'object' && !Array.isArray(v)) out.set(r.user_id, v as Record<string, T>);
    } catch { /* leeg */ }
  }
  return out;
}

/** De Home Assistant-triggers van de taak (de keuze van de eigenaar in `hatrigger:tasks`): eigen id's en `<eigenaar>.<id>`. */
const haOf = (links: Map<string, Record<string, { ids?: unknown }>>, owner: string, taskId: string): string[] => {
  const ids = links.get(owner)?.[taskId]?.ids;
  return Array.isArray(ids) ? ids.filter((id): id is string => typeof id === 'string') : [];
};

type Eff = { kind: Kind; ids: string[] };

/** Per taak de soort waarmee "alles" echt geldt (keuze aan, en een toegestane combinatie), met zijn trigger-id's. */
async function effective(env: Env, tasks: { id: string; user_id: string; parent_id: string | null; remind_at: string | null; loc_lat?: number | null; location?: unknown }[]) {
  const out = new Map<string, Eff>();
  const top = tasks.filter((t) => !t.parent_id && (t.remind_at || (t.location !== undefined ? !!t.location : t.loc_lat != null)));
  if (!top.length) return out;
  const owners = top.map((t) => t.user_id);
  const [flags, links] = await Promise.all([rowsOf<boolean>(env, ROW_TASKS, owners), rowsOf<{ ids?: unknown }>(env, 'hatrigger:tasks', owners)]);
  for (const t of top) {
    if (flags.get(t.user_id)?.[t.id] !== true) continue;
    const ids = haOf(links, t.user_id, t.id);
    const kind = combo(t, ids.length > 0);
    if (kind) out.set(t.id, { kind, ids });
  }
  return out;
}

/** De onthouden trigger van deze keer van de taak (`rep` = repeat_at), of null: een vorige keer telt niet meer. */
const heldNow = (h: Held | undefined, rep: string | null | undefined) => (h && (h.rep ?? null) === (rep ?? null) ? h : null);

/** De triggerlijstjes (`hatrigger:triggers`) van deze mensen. */
async function triggersOf(env: Env, userIds: string[]): Promise<Map<string, HaTrigger[]>> {
  const out = new Map<string, HaTrigger[]>();
  if (!userIds.length) return out;
  const { results } = await env.DB.prepare("SELECT user_id, value FROM user_settings WHERE key = 'hatrigger:triggers' AND user_id IN (SELECT value FROM json_each(?))")
    .bind(JSON.stringify([...new Set(userIds)])).all<{ user_id: string; value: string }>();
  for (const r of results) {
    try {
      const v = JSON.parse(r.value);
      if (Array.isArray(v)) out.set(r.user_id, v as HaTrigger[]);
    } catch { /* leeg */ }
  }
  return out;
}

/** Eigen trigger-id of `<eigenaar>.<id>` (de eigenaar is een uuid, zonder punt): van wie, en welke. */
const splitLink = (linkId: string, owner: string): [string, string] => {
  const dot = linkId.indexOf('.');
  return dot > 0 ? [linkId.slice(0, dot), linkId.slice(dot + 1)] : [owner, linkId];
};

/** Klopt de trigger nu: wie (`by`, zoals in de taak), de naam, sinds wanneer, en of het een "zolang"-trigger is die aan staat. */
export type Truth = { by: string; name: string; at: string; now: boolean };

/**
 * Klopt de trigger-voorwaarde van een taak (Q-15)? Elke trigger kiest in Home Assistant hoe hij telt:
 * - "zolang het zo is" (`counts: 'while'`, bijvoorbeeld "Sam en Alex samen"): alleen als hij nu aan staat, ook als hij
 *   al aan ging vóór deze keer van de taak; een onthouden trigger van zo'n trigger telt niet meer als hij uit is;
 * - "als het gebeurd is" (`once`, en elke trigger van een oudere integratie): als hij deze keer van de taak al afging
 *   (de onthouden trigger, `held`).
 */
export function truthOf(ids: string[], owner: string, trigs: Map<string, HaTrigger[]>, held: Held | null): Truth | null {
  const find = (linkId: string) => {
    const [who, id] = splitLink(linkId, owner);
    return trigs.get(who)?.find((t) => t.id === id);
  };
  for (const linkId of ids) {
    const t = find(linkId);
    if (t?.counts === 'while' && t.on === true) return { by: linkId, name: t.name, at: t.since ?? t.last ?? held?.at ?? new Date().toISOString(), now: true };
  }
  if (held && find(held.by)?.counts !== 'while') return { by: held.by, name: held.name, at: held.at, now: false };
  return null;
}

/**
 * Welke triggers mogen nu meetellen voor wie (Q-17)? Een trigger telt alleen zolang de HA van zijn eigenaar leeft (niet
 * langer dan STALE_DAYS stil), en een gedeelde (`<eigenaar>.<id>`) alleen zolang de eigenaar hem nog met de eigenaar van
 * de taak deelt (binnen de huidige partners: wie blokkeert, valt af). Zo telt een "zolang"-trigger die niet meer
 * gedeeld is, of waarvan HA weg is en die dus nooit meer uit gaat, niet eeuwig door.
 */
async function allowedFor(env: Env, links: { owner: string; linkId: string }[]): Promise<(owner: string, linkId: string) => boolean> {
  const sources = [...new Set(links.map((l) => splitLink(l.linkId, l.owner)[0]))];
  const rows = sources.length ? (await env.DB.prepare('SELECT user_id, key, value FROM user_settings WHERE key IN (?, ?) AND user_id IN (SELECT value FROM json_each(?))')
    .bind(ROW_SEEN, ROW_SHARE, JSON.stringify(sources)).all<{ user_id: string; key: string; value: string }>()).results : [];
  const get = <T>(who: string, key: string, empty: T): T => {
    const r = rows.find((x) => x.user_id === who && x.key === key);
    try { return r ? JSON.parse(r.value) as T : empty; } catch { return empty; }
  };
  // De partners alleen van wie echt iets deelt met een ander (meestal niemand).
  const sharers = [...new Set(links.map((l) => splitLink(l.linkId, l.owner)[0]).filter((who, i) => who !== links[i].owner))];
  const ok = new Map(await Promise.all(sharers.map(async (who) => [who, new Set((await partners(env, who)).map((p) => p.id))] as const)));
  return (owner, linkId) => {
    const [who, id] = splitLink(linkId, owner);
    if (stale(get<string | null>(who, ROW_SEEN, null))) return false;
    if (who === owner) return true;
    return recipients(get<HaShare>(who, ROW_SHARE, { all: false, per: {} }), id, ok.get(who) ?? new Set()).includes(owner);
  };
}

/** Per taak (met trigger) of zijn trigger nu klopt; leest de onthouden triggers en de lijstjes van alle eigenaren in één keer. */
async function truths(env: Env, tasks: { id: string; user_id: string; repeat_at: string | null }[], eff: Map<string, Eff>): Promise<Map<string, Truth | null>> {
  const out = new Map<string, Truth | null>();
  const mine = tasks.filter((t) => eff.get(t.id)?.ids.length);
  if (!mine.length) return out;
  const owners = mine.flatMap((t) => [t.user_id, ...eff.get(t.id)!.ids.map((id) => splitLink(id, t.user_id)[0])]);
  const [held, trigs] = await Promise.all([rowsOf<Held>(env, ROW_HELD, mine.map((t) => t.user_id)), triggersOf(env, owners)]);
  const heldOf = (t: (typeof mine)[number]) => heldNow(held.get(t.user_id)?.[t.id], t.repeat_at);
  const allowed = await allowedFor(env, mine.flatMap((t) => [...eff.get(t.id)!.ids, ...(heldOf(t) ? [heldOf(t)!.by] : [])].map((linkId) => ({ owner: t.user_id, linkId }))));
  for (const t of mine) {
    const h = heldOf(t);
    out.set(t.id, truthOf(eff.get(t.id)!.ids.filter((id) => allowed(t.user_id, id)), t.user_id, trigs, h && allowed(t.user_id, h.by) ? h : null));
  }
  return out;
}

/**
 * GET /api/tasks (src/index.ts): `conditions: "all"` bij taken met een plek in de stand "alles",
 * zodat de Android-app de plek pas na de tijd bewaakt; met een trigger erbij ook `trigger_at` (wanneer hij deze keer
 * afging, of null), zodat de app de plek pas daarna bewaakt. Q-48: ook `cond_wait: true` bij elke taak in de stand
 * "alles" (ook tijd + trigger) die deze keer nog niet meldde; ook na een wijziging (presentOne). Q-51: en `ha_wait: true`
 * bij elke hoofdtaak die op een Home Assistant-trigger wacht (ook zonder "alles"), voor het icoontje in de rij.
 */
export async function markConditions<T extends { id: string; user_id: string; parent_id: string | null; remind_at: string | null; location: unknown; location_notified?: boolean; repeat?: { at: string } | null }>(env: Env, tasks: T[]): Promise<void> {
  const [eff, ha] = await Promise.all([effective(env, tasks), haWaiting(env, tasks)]);
  const both = tasks.filter((t) => eff.get(t.id)?.kind === 'both');
  const [now, wait] = await Promise.all([
    truths(env, both.map((t) => ({ id: t.id, user_id: t.user_id, repeat_at: t.repeat?.at ?? null })), eff),
    waitingOf(env, tasks.map((t) => ({ id: t.id, placeDone: !!t.location_notified, repeat_at: t.repeat?.at ?? null })), eff),
  ]);
  for (const t of tasks) {
    const kind = eff.get(t.id)?.kind;
    const out = t as T & { conditions?: string; trigger_at?: string | null; cond_wait?: boolean; ha_wait?: boolean };
    // Q-51: wacht op een Home Assistant-trigger (icoontje in de rij en de widget). Plek + trigger in "alles" meldt de
    // telefoon (zonder hatrigger_fired-rij): daar is hij klaar zodra de plek meldde.
    if (ha.has(t.id) && !(kind === 'both' && t.location_notified)) out.ha_wait = true;
    // Q-48: nog geen melding van "alles" deze keer; is de tijd voorbij, dan is de taak niet te laat maar wacht hij.
    if (wait.has(t.id)) out.cond_wait = true;
    if (kind !== 'place' && kind !== 'both') continue;
    out.conditions = 'all';
    if (kind === 'both') out.trigger_at = now.get(t.id)?.at ?? null;
  }
}

/**
 * Q-51: welke hoofdtaken wachten op een Home Assistant-trigger? Een gekozen trigger (eigen of gedeeld) die bestaat en
 * nog mag meetellen (HA van zijn eigenaar niet weken stil, nog gedeeld; `allowedFor`), en de taak meldde deze keer nog
 * niet via een trigger (`armed`, zoals de stap in het paneel). Geldt ook voor wie de taak gedeeld kreeg: de keuze is
 * die van de eigenaar. Alleen ja of nee, geen namen: een gedeelde trigger mag niet iedereen op de taak zien.
 */
async function haWaiting(env: Env, tasks: { id: string; user_id: string; parent_id: string | null; repeat?: { at: string } | null }[]): Promise<Set<string>> {
  const out = new Set<string>();
  const top = tasks.filter((t) => !t.parent_id);
  if (!top.length) return out;
  const links = await rowsOf<{ ids?: unknown }>(env, 'hatrigger:tasks', top.map((t) => t.user_id));
  const linked = top.map((t) => ({ t, ids: haOf(links, t.user_id, t.id) })).filter((x) => x.ids.length);
  if (!linked.length) return out;
  const [fired, trigs, allowed] = await Promise.all([
    env.DB.prepare('SELECT task_id, fired, rep FROM hatrigger_fired WHERE task_id IN (SELECT value FROM json_each(?))')
      .bind(JSON.stringify(linked.map((x) => x.t.id))).all<{ task_id: string; fired: string; rep: string | null }>()
      .then((r) => new Map(r.results.map((f) => [f.task_id, f]))),
    triggersOf(env, linked.flatMap((x) => x.ids.map((id) => splitLink(id, x.t.user_id)[0]))),
    allowedFor(env, linked.flatMap((x) => x.ids.map((linkId) => ({ owner: x.t.user_id, linkId })))),
  ]);
  const exists = (owner: string, linkId: string) => {
    const [who, id] = splitLink(linkId, owner);
    return !!trigs.get(who)?.some((x) => x.id === id);
  };
  for (const { t, ids } of linked) {
    const f = fired.get(t.id);
    if (f && !armed({ ids: [], fired: f.fired, rep: f.rep }, t.repeat?.at ?? null)) continue;
    if (ids.some((id) => exists(t.user_id, id) && allowed(t.user_id, id))) out.add(t.id);
  }
  return out;
}

/**
 * Q-48: welke taken in de stand "alles" wachten deze keer nog op hun melding? Met een plek (tijd + plek, plek +
 * trigger): tot de telefoon meldde (`loc_notified`). Tijd + trigger: tot de trigger deze keer meldde (`hatrigger_fired`
 * met dezelfde `rep`; ook na snoozen of verzetten telt hij dan als gemeld, zoals in gateReminders). Zo'n taak is na zijn
 * tijd niet te laat: de tijd betekent "vanaf".
 */
async function waitingOf(env: Env, tasks: { id: string; placeDone: boolean; repeat_at: string | null }[], eff: Map<string, Eff>): Promise<Set<string>> {
  const out = new Set<string>();
  const ha = tasks.filter((t) => eff.get(t.id)?.kind === 'ha');
  const fired = new Map(ha.length ? (await env.DB.prepare('SELECT task_id, fired, rep FROM hatrigger_fired WHERE task_id IN (SELECT value FROM json_each(?))')
    .bind(JSON.stringify(ha.map((t) => t.id))).all<{ task_id: string; fired: string; rep: string | null }>()).results.map((r) => [r.task_id, r]) : []);
  for (const t of tasks) {
    const kind = eff.get(t.id)?.kind;
    if (!kind) continue;
    if (kind !== 'ha') {
      if (!t.placeDone) out.add(t.id);
      continue;
    }
    const f = fired.get(t.id);
    if (!f || armed({ ids: [], fired: f.fired, rep: f.rep }, t.repeat_at)) out.add(t.id);
  }
  return out;
}

/**
 * Q-50: PATCH `location_notified: true` (src/index.ts, patchTask) van een telefoon die nog op een vervallen keer stond.
 * Een herhalende hoofdtaak met een plek in de stand "alles" kan vóór zijn tijd niet melden (de app zet dan geen
 * geofence), dus staat remind_at nog in de toekomst, dan hoort de melding bij een vorige keer (de server liet die
 * vervallen, src/lapse.ts, of hij werd elders afgevinkt) en geldt hij niet voor de nieuwe. De app (ook 1.15.11) vergeet
 * de melding bij de volgende sync, omdat de server hem toen al aannam.
 */
export async function staleLocNotified(env: Env, t: { id: string; user_id: string; parent_id: string | null; remind_at: string | null; repeat_rule: string | null; loc_lat: number | null }): Promise<boolean> {
  if (t.parent_id || !t.repeat_rule || !t.remind_at || t.loc_lat == null || Date.parse(t.remind_at) <= Date.now()) return false;
  return (await rowsOf<boolean>(env, ROW_TASKS, [t.user_id])).get(t.user_id)?.[t.id] === true;
}

/**
 * Ochtendronde "Verlopen" (runOverdue, src/overdue.ts): de taken die nog wachten (Q-48) zijn niet
 * verlopen en krijgen die melding niet.
 */
export async function waitingTasks(env: Env, tasks: { id: string; user_id: string; parent_id: string | null; remind_at: string | null; loc_lat: number | null; loc_notified: number; repeat_at: string | null }[]): Promise<Set<string>> {
  if (!tasks.length) return new Set();
  const eff = await effective(env, tasks);
  return waitingOf(env, tasks.map((t) => ({ id: t.id, placeDone: !!t.loc_notified, repeat_at: t.repeat_at })), eff);
}

/**
 * Cron (runReminders, src/push.ts): taken in de stand "alles" krijgen op de tijd geen gewone
 * herinnering. Is er een trigger die vóór de tijd afging, dan nu zijn melding; de tijd telt daarna als gemeld
 * (`notified`), zodat een trigger na de tijd meteen meldt. Geeft per taak die de gewone ronde moet overslaan
 * het werk ervoor; de ronde voert dat uit op de beurt van die taak, zodat niemand een ander ophoudt.
 * Q-17: meldde de taak deze keer al (daarna gesnoozed of verzet), dan is de tijd geen poort meer; kwam de melding nergens
 * aan, dan probeert de volgende ronde het opnieuw, binnen hetzelfde retry-venster als een gewone herinnering.
 */
export async function gateReminders(env: Env, due: { id: string; user_id: string; parent_id: string | null; title: string; description: string; remind_at: string; repeat_at: string | null }[],
  defaultLocale: Locale, send: Sender): Promise<Map<string, () => Promise<void>>> {
  if (!due.length) return new Map();
  const ids = due.map((t) => t.id);
  const locs = new Map((await env.DB.prepare('SELECT id, loc_lat FROM tasks WHERE id IN (SELECT value FROM json_each(?))')
    .bind(JSON.stringify(ids)).all<{ id: string; loc_lat: number | null }>()).results.map((r) => [r.id, r.loc_lat]));
  const eff = await effective(env, due.map((t) => ({ ...t, loc_lat: locs.get(t.id) ?? null })));
  // Q-17: tijd + trigger die deze keer al meldde (op de tijd, of een trigger daarna) en daarna gesnoozed, naar morgen of
  // op een andere tijd gezet werd: dan is de nieuwe tijd een gewone herinnering (de gewone ronde stuurt hem), geen poort.
  const fired = new Map((await env.DB.prepare('SELECT task_id, fired, rep FROM hatrigger_fired WHERE task_id IN (SELECT value FROM json_each(?))')
    .bind(JSON.stringify(due.filter((t) => eff.get(t.id)?.kind === 'ha').map((t) => t.id))).all<{ task_id: string; fired: string; rep: string | null }>()).results
    .map((r) => [r.task_id, r]));
  for (const t of due) {
    const f = fired.get(t.id);
    if (f && !armed({ ids: [], fired: f.fired, rep: f.rep }, t.repeat_at)) eff.delete(t.id);
  }
  if (!eff.size) return new Map();
  const ha = await truths(env, due.filter((t) => eff.get(t.id)?.kind === 'ha'), eff);
  const now = new Date().toISOString();
  const work = async (t: (typeof due)[number]): Promise<void> => {
    // Klopt de trigger nu (Q-15: een "zolang"-trigger die al uit is, telt niet; een die al aan stond wel)?
    const h = ha.get(t.id) ?? null;
    // Intussen afgevinkt, weg of verzet: niets melden en niets vastleggen (een nieuwe tijd komt in een volgende ronde).
    if (!(await stillDue(env, t.id, t.remind_at))) return;
    if (eff.get(t.id)?.kind === 'ha' && h) {
      // Claimen zoals hatrigger (één keer, ook als een tweede cron tegelijk loopt): wie de rij krijgt, stuurt.
      const claim = await env.DB.prepare(
        `INSERT INTO hatrigger_fired (task_id, user_id, fired, rep, fired_by) VALUES (?1, ?2, ?3, ?4, ?5)
         ON CONFLICT(task_id) DO UPDATE SET user_id = excluded.user_id, fired = excluded.fired, rep = excluded.rep, fired_by = excluded.fired_by
         WHERE excluded.rep IS NOT NULL AND excluded.rep IS NOT hatrigger_fired.rep
         RETURNING task_id`,
      ).bind(t.id, t.user_id, now, t.repeat_at, h.by).all();
      if (claim.results.length) {
        const shares = (await env.DB.prepare("SELECT to_user FROM task_shares WHERE task_id = ? AND status = 'accepted' AND mode = 'shared'")
          .bind(t.id).all<{ to_user: string }>()).results;
        // Geen remindAt: de controle vlak voor het tonen kijkt alleen of de taak nog open is.
        const make = (locale: Locale) => ({ ...reminderPayload(t, locale), remindAt: undefined, body: translate(locale, 'hatrigger.push_body', { name: h.name }), tag: `hatrigger-${t.id}` });
        const got = await Promise.all([...new Set([t.user_id, ...shares.map((s) => s.to_user)])]
          .map((who) => notifyUser(env, who, make, defaultLocale, send, { ttl: HA_TTL })));
        // Q-17: nam niemand hem aan terwijl er wel een adres was, dan staat de taak weer klaar (zoals unfire in
        // hatrigger). Binnen het retry-venster blijft alles verder staan, zodat de volgende ronde het opnieuw probeert;
        // daarna geven we het op zoals een gewone herinnering, en meldt een trigger die nog komt meteen.
        if (!got.includes('ok') && got.includes('failed')) {
          await env.DB.prepare('DELETE FROM hatrigger_fired WHERE task_id = ? AND fired = ?').bind(t.id, now).run();
          if (Date.now() - Date.parse(t.remind_at) <= RETRY_WINDOW_MS) return;
        }
      }
    }
    // Met een plek erbij ('both') blijft de trigger onthouden: de telefoon wacht er nog op.
    await env.DB.batch([
      env.DB.prepare('UPDATE tasks SET notified = 1 WHERE id = ? AND remind_at = ?').bind(t.id, t.remind_at),
      ...(eff.get(t.id)?.kind === 'both' ? [] : [clearHeldStmt(env, t.user_id, t.id)]),
    ]);
  };
  return new Map(due.filter((t) => eff.has(t.id)).map((t) => [t.id, () => work(t)]));
}

/**
 * POST /api/hatrigger/fire (src/hatrigger.ts): taken in de stand "alles" onthouden de trigger in
 * plaats van te melden: tijd + trigger als de tijd nog niet daar is (de cron meldt op de tijd), plek + trigger altijd
 * (de telefoon meldt, zie markConditions). De eerste keer telt; een onthouden trigger van een vorige keer van een
 * herhalende taak (andere `rep`) wordt overschreven. Geeft hun id's; die slaat fire over.
 */
export async function holdEarly(env: Env, userId: string, rows: { id: string; remind_at?: string | null; loc_lat?: number | null; repeat_at: string | null }[],
  linkId: string, name: string, now: string): Promise<Set<string>> {
  if (!rows.length) return new Set();
  const eff = await effective(env, rows.map((r) => ({ ...r, user_id: userId, parent_id: null, remind_at: r.remind_at ?? null })));
  const hold = rows.filter((r) => eff.get(r.id)?.kind === 'both' || (eff.get(r.id)?.kind === 'ha' && !!r.remind_at && r.remind_at > now));
  if (!hold.length) return new Set();
  await env.DB.batch(hold.map((r) => env.DB.prepare(
    `INSERT INTO user_settings (user_id, key, value) VALUES (?1, ?2, json_object(?3, json(?4)))
     ON CONFLICT(user_id, key) DO UPDATE SET value = CASE
       WHEN json_valid(value) AND json_type(value, '$."' || ?3 || '"') IS NOT NULL AND json_extract(value, '$."' || ?3 || '".rep') IS ?5 THEN value
       ELSE json_set(CASE WHEN json_valid(value) THEN value ELSE '{}' END, '$."' || ?3 || '"', json(?4)) END`,
  ).bind(userId, ROW_HELD, r.id, JSON.stringify({ by: linkId, name, rep: r.repeat_at, at: now } satisfies Held), r.repeat_at)));
  return new Set(hold.map((r) => r.id));
}

/**
 * POST /api/hatrigger/clear (src/hatrigger.ts): de toestand van een trigger is weer voorbij ("Sam en
 * Alex samen" werd uit). Een onthouden trigger telt alleen zolang hij nog waar is; anders zou een trigger van gisteren
 * vandaag op de tijd melden terwijl hij al lang niet meer klopt (Q-15). Vergeet hem bij de eigen taken van `owner` en
 * bij die van wie hem gedeeld kreeg (`<owner>.<trigger>`). Geeft het aantal personen bij wie iets vergeten werd.
 */
export async function forgetCleared(env: Env, owner: string, triggerId: string): Promise<number> {
  const match = `json_extract(j.value, '$.by') = ?3 OR (user_settings.user_id = ?1 AND json_extract(j.value, '$.by') = ?2)`;
  const { results } = await env.DB.prepare(
    `UPDATE user_settings SET value = (SELECT json_group_object(j.key, json(j.value)) FROM json_each(user_settings.value) j WHERE NOT (${match}))
     WHERE key = '${ROW_HELD}' AND json_valid(value) AND EXISTS (SELECT 1 FROM json_each(user_settings.value) j WHERE ${match})
     RETURNING user_id`,
  ).bind(owner, triggerId, `${owner}.${triggerId}`).all();
  return results.length;
}

/** Een onthouden trigger van een taak vergeten (bij een andere keuze, Opnieuw melden of de cron). */
export const clearHeldStmt = (env: Env, userId: string, taskId: string) => env.DB.prepare(
  `UPDATE user_settings SET value = json_remove(value, '$."' || ?3 || '"') WHERE user_id = ?1 AND key = ?2 AND json_valid(value)`,
).bind(userId, ROW_HELD, taskId);

// ---------- routes ----------

export const condAllApi = new Hono<AppEnv>();

/** De laatst gemelde app-versies van de Android-telefoons van deze persoon. */
async function appVersions(env: Env, userId: string): Promise<(string | null)[]> {
  const { results } = await env.DB.prepare(
    "SELECT d.app_version FROM devices d JOIN api_keys k ON k.id = d.key_id WHERE k.kind = 'full' AND k.user_id = ?",
  ).bind(userId).all<{ app_version: string | null }>();
  return results.map((r) => r.app_version);
}

/**
 * De taken in de stand "alles" (van mij), wat Tick onthield (met `rep`: de PWA toont een vorige keer niet), en of mijn
 * telefoon het kan: `app` voor tijd + plek, `appBoth` voor plek + trigger.
 */
condAllApi.get('/', async (c) => {
  const userId = c.get('auth').userId;
  const [flags, versions] = await Promise.all([rowsOf<boolean>(c.env, ROW_TASKS, [userId]), appVersions(c.env, userId)]);
  const tasks = Object.entries(flags.get(userId) ?? {}).filter(([, v]) => v === true).map(([id]) => id);
  // Per taak wat er nu klopt (Q-15): een "zolang"-trigger die aan staat (`now`), of een trigger die deze keer al afging.
  const rows = tasks.length ? (await c.env.DB.prepare('SELECT id, user_id, parent_id, remind_at, loc_lat, repeat_at FROM tasks WHERE user_id = ? AND done = 0 AND deleted_at IS NULL AND id IN (SELECT value FROM json_each(?))')
    .bind(userId, JSON.stringify(tasks)).all<{ id: string; user_id: string; parent_id: string | null; remind_at: string | null; loc_lat: number | null; repeat_at: string | null }>()).results : [];
  const eff = await effective(c.env, rows);
  const now = await truths(c.env, rows.filter((r) => eff.get(r.id)?.kind !== 'place'), eff);
  const waiting: Record<string, { name: string; at: string; rep: string | null; now: boolean }> = {};
  for (const r of rows) {
    const h = now.get(r.id);
    if (h) waiting[r.id] = { name: h.name, at: h.at, rep: r.repeat_at, now: h.now };
  }
  return c.json({
    tasks, held: waiting,
    app: versions.some((v) => versionAtLeast(v, MIN_APP)), appBoth: versions.some((v) => versionAtLeast(v, MIN_APP_BOTH)),
    minApp: MIN_APP, minAppBoth: MIN_APP_BOTH,
  });
});

/**
 * De keuze bij een eigen hoofdtaak: `{ all: true }` of `{ all: false }`. Zet de taak altijd weer klaar (plek en trigger
 * opnieuw meldbaar, onthouden trigger weg), net als een andere plek of trigger.
 */
condAllApi.put('/tasks/:id', async (c) => {
  const userId = c.get('auth').userId;
  const taskId = c.req.param('id');
  const body = await c.req.json<{ all?: unknown }>().catch(() => ({} as { all?: unknown }));
  if (typeof body.all !== 'boolean') throw new HttpError(400, 'err.must_be_bool', { field: 'all' });
  const task = await c.env.DB.prepare('SELECT id FROM tasks WHERE id = ? AND user_id = ? AND parent_id IS NULL AND deleted_at IS NULL')
    .bind(taskId, userId).first<{ id: string }>();
  if (!task) throw new HttpError(404, 'err.not_found');
  const flags = (await rowsOf<boolean>(c.env, ROW_TASKS, [userId])).get(userId) ?? {};
  // Opruimen: taken die er niet meer zijn (definitief weg) hoeven niet te blijven staan.
  const alive = new Set((await c.env.DB.prepare('SELECT id FROM tasks WHERE user_id = ? AND id IN (SELECT value FROM json_each(?))')
    .bind(userId, JSON.stringify(Object.keys(flags))).all<{ id: string }>()).results.map((r) => r.id));
  const next: Record<string, true> = {};
  for (const id of Object.keys(flags)) if (alive.has(id) && flags[id] === true) next[id] = true;
  if (body.all) next[taskId] = true; else delete next[taskId];
  if (body.all && Object.keys(next).length > MAX_TASKS) throw new HttpError(400, 'err.condall_too_many', { max: MAX_TASKS });
  await c.env.DB.batch([
    userSettingStmt(c.env.DB, userId, ROW_TASKS, Object.keys(next).length ? JSON.stringify(next) : null),
    clearHeldStmt(c.env, userId, taskId),
    c.env.DB.prepare('DELETE FROM hatrigger_fired WHERE task_id = ?').bind(taskId),
    c.env.DB.prepare('UPDATE tasks SET loc_notified = 0 WHERE id = ?').bind(taskId),
    c.env.DB.prepare('UPDATE task_shares SET loc_notified = 0 WHERE task_id = ?').bind(taskId),
  ]);
  return c.json({ task: taskId, all: body.all });
});
