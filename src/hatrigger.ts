import { Hono } from 'hono';
import type { AppEnv, Env } from './index';
import type { Auth } from './auth';
import { HttpError } from './errors';
import { sessionOnly } from './guards';
import { userSettingStmt } from './prefs';
import { inBackground, notifyUser, reminderPayload, sendToAll, type Locale } from './push';
import { translate } from '../public/i18n.js';
import { clearHeldStmt, forgetCleared, holdEarly } from './condall'; // voorwaarden combineren ("én")

/**
 * Home Assistant-triggers (eerst testfeature "hatrigger", sinds 2026-11-24 voor iedereen). De HA-integratie (home-assistant/custom_components/tick) stuurt
 * het lijstje triggers ("Sam komt thuis", "Zon onder") met PUT /triggers en vuurt er een af met POST /fire. In het
 * taakpaneel kies je bij een taak een of meer triggers; de eerste die afgaat geeft één melding, net als een plek.
 * Daarna is de taak "gemeld" tot je op Opnieuw melden tikt, de triggers wijzigt, of een herhalende taak doorschuift.
 * Nam niemand de melding aan (alle push-abonnementen verlopen, webhook kapot), dan zet Tick de taak weer klaar.
 * De pushdienst bewaart een triggermelding HA_TTL lang voor een telefoon die offline is.
 * In Instellingen → Home Assistant deel je triggers met mensen met wie je al een lijst of taak deelt.
 *
 * Bijna alles staat in rijen van `user_settings` (zo gebouwd als testfeature; de lijsten zijn klein), behalve "gemeld":
 * - `hatrigger:triggers`: [{ id, name, entity, last }] (HA schrijft het lijstje, `last` = laatst afgegaan);
 * - `hatrigger:tasks`: { taskId: { ids } }, de gekozen triggers per taak; een gedeelde trigger staat erin als
 *   `<eigenaar>.<trigger>`. Bijwerken per taak met json_set/json_remove, zodat twee verzoeken elkaar niet overschrijven;
 * - "gemeld" staat per taak in de tabel `hatrigger_fired` (migratie 0035): `fired` = wanneer, `rep` = de keer van een
 *   herhalende taak, `fired_by` = de trigger die meldde (het taakpaneel toont "Gemeld <tijd> · <trigger>"). POST /fire
 *   claimt een taak in één SQL-stap; alleen wie de rij krijgt, stuurt de melding. Twee triggers tegelijk melden dus
 *   nooit dubbel. Kwam de melding nergens aan, dan gaat de rij weer weg;
 * - `hatrigger:share`: { all, per: { triggerId: [userId] } } met wie je je triggers deelt; de ontvanger ziet ze zonder
 *   "laatst afgegaan" (dat zou verraden wanneer iemand thuiskomt);
 * - het lijstje wordt per trigger bijgewerkt (POST /fire en /clear, `patchTrigger`) of als geheel alleen als het intussen
 *   niet veranderde (PUT /triggers), zodat verzoeken die tegelijk lopen elkaars stand niet overschrijven (Q-18);
 * - `hatrigger:seen`: wanneer HA (een full-sleutel; niet de sleutel van de native app, zie `isHa`) laatst iets liet horen. De integratie meldt zich elke 6 uur (met
 *   GET; vanaf 0.3.1 op een Tick met "Pas als alles klopt" met PUT /triggers, met de stand van elke "zolang"-trigger,
 *   zodat een gemiste /clear of /fire binnen 6 uur rechtgezet wordt). Is dat
 *   langer dan STALE_DAYS geleden (integratie weg, sleutel ingetrokken), dan toont Tick de triggers niet meer; de rijen
 *   blijven staan, dus komt HA terug, dan is alles er weer.
 */
const ROW_TRIGGERS = 'hatrigger:triggers';
const ROW_TASKS = 'hatrigger:tasks';
export const ROW_SEEN = 'hatrigger:seen';
export const ROW_SHARE = 'hatrigger:share';
export const STALE_DAYS = 21;
/** Zo vaak hoogstens `seen` bijwerken: elke aanroep schrijven is zonde. */
const SEEN_EVERY_MS = 60 * 60_000;
export const MAX_TRIGGERS = 50;
export const MAX_TASKS = 300;
/** Zo lang (seconden) bewaart de pushdienst een triggermelding voor een telefoon die offline is: 6 uur (gewone herinneringen 1 uur). */
export const HA_TTL = 6 * 3600;
const MAX_NAME = 60;

/**
 * `counts` (integratie ≥ 0.3.0): telt de trigger "zolang het zo is" (`while`, bijvoorbeeld "Sam en Alex samen") of "als
 * het gebeurd is" (`once`, bijvoorbeeld "Post bezorgd")? Bij `while` ook `on` (staat hij nu aan; null = onbekend) en
 * `since` (sinds wanneer). Alleen van belang bij "Pas als alles klopt" (condall); zonder `counts` (oudere
 * integratie) telt een trigger als gebeurd.
 */
export type HaTrigger = { id: string; name: string; entity: string | null; last: string | null; counts?: 'while' | 'once'; on?: boolean | null; since?: string | null };
export type HaTaskLink = { ids: string[]; fired: string | null; rep: string | null; by?: string | null };
type Links = Record<string, HaTaskLink>;
/** Per trigger met wie hij gedeeld is, of alles met iedereen (`all`). Los van het lijstje, dat HA telkens overschrijft. */
export type HaShare = { all: boolean; per: Record<string, string[]> };
type Person = { id: string; name: string };

async function readRow<T>(env: Env, userId: string, key: string, empty: T): Promise<T> {
  const row = await env.DB.prepare('SELECT value FROM user_settings WHERE user_id = ? AND key = ?').bind(userId, key).first<{ value: string }>();
  if (!row) return empty;
  try { return JSON.parse(row.value) as T; } catch { return empty; }
}
const readTriggers = (env: Env, userId: string) => readRow<HaTrigger[]>(env, userId, ROW_TRIGGERS, []);
const readIds = (env: Env, userId: string) => readRow<Record<string, { ids: string[] }>>(env, userId, ROW_TASKS, {});
const readShare = (env: Env, userId: string) => readRow<HaShare>(env, userId, ROW_SHARE, { all: false, per: {} });

/**
 * Q-18: één trigger in het lijstje bijwerken, in één SQL-stap, zonder de rest te lezen en terug te schrijven. Zo kunnen
 * verzoeken die tegelijk lopen (HA stuurt bij één entiteit `/clear` voor "Sam thuis" en `/fire` voor "Sam weg") elkaars
 * stand niet overschrijven. `mark` krijgt `j` (het element uit json_each(value), met `j.key` = zijn plek) en geeft de
 * nieuwe waarde van de hele rij; `when` beperkt welke trigger meedoet. Geeft het nieuwe lijstje, of null als die trigger
 * er niet is (of niet aan `when` voldoet).
 */
async function patchTrigger(env: Env, userId: string, id: string, mark: string, when = '1', bind: unknown[] = []): Promise<HaTrigger[] | null> {
  const match = `json_extract(j.value, '$.id') = ?3 AND (${when})`;
  const row = (await env.DB.prepare(
    `UPDATE user_settings SET value = (SELECT ${mark} FROM json_each(user_settings.value) j WHERE ${match} LIMIT 1)
     WHERE user_id = ?1 AND key = ?2 AND json_valid(value) AND json_type(value) = 'array'
       AND EXISTS (SELECT 1 FROM json_each(user_settings.value) j WHERE ${match})
     RETURNING value`,
  ).bind(userId, ROW_TRIGGERS, id, ...bind).all<{ value: string }>()).results[0];
  if (!row) return null;
  try { return JSON.parse(row.value) as HaTrigger[]; } catch { return null; }
}
const at = (field: string) => `'$[' || j.key || '].${field}'`;
/** Afgegaan: `last` = nu; een "zolang"-trigger die nog niet aan stond, staat nu aan, sinds nu (?4 = nu). */
const fireTrigger = (env: Env, userId: string, id: string, now: string) => patchTrigger(env, userId, id,
  `CASE WHEN json_extract(j.value, '$.counts') = 'while' AND json_extract(j.value, '$.on') IS NOT 1
     THEN json_set(user_settings.value, ${at('last')}, ?4, ${at('on')}, json('true'), ${at('since')}, ?4)
     ELSE json_set(user_settings.value, ${at('last')}, ?4) END`, '1', [now]);
/** Voorbij: een "zolang"-trigger die niet al uit stond, staat uit. */
const clearTrigger = (env: Env, userId: string, id: string) => patchTrigger(env, userId, id,
  `json_set(user_settings.value, ${at('on')}, json('false'), ${at('since')}, NULL)`,
  `json_extract(j.value, '$.counts') = 'while' AND json_extract(j.value, '$.on') IS NOT 0`);

/** De keuzes per taak met hun meldstand uit `hatrigger_fired`. */
async function readLinks(env: Env, userId: string): Promise<Links> {
  const [stored, fired] = await Promise.all([
    readIds(env, userId),
    env.DB.prepare('SELECT task_id, fired, rep, fired_by FROM hatrigger_fired WHERE user_id = ?')
      .bind(userId).all<{ task_id: string; fired: string; rep: string | null; fired_by: string | null }>(),
  ]);
  const out: Links = {};
  for (const [id, l] of Object.entries(stored)) if (Array.isArray(l?.ids)) out[id] = { ids: l.ids, fired: null, rep: null, by: null };
  for (const f of fired.results) if (out[f.task_id]) Object.assign(out[f.task_id], { fired: f.fired, rep: f.rep, by: f.fired_by });
  return out;
}

/** De keuze bij één taak zetten (`ids`) of weghalen (null), zonder de andere taken te lezen en terug te schrijven. */
function linkStmt(env: Env, userId: string, taskId: string, ids: string[] | null): D1PreparedStatement {
  if (!ids) {
    return env.DB.prepare(`UPDATE user_settings SET value = json_remove(value, '$."' || ?3 || '"') WHERE user_id = ?1 AND key = ?2 AND json_valid(value)`)
      .bind(userId, ROW_TASKS, taskId);
  }
  return env.DB.prepare(
    `INSERT INTO user_settings (user_id, key, value) VALUES (?1, ?2, json_object(?3, json_object('ids', json(?4))))
     ON CONFLICT(user_id, key) DO UPDATE SET value = json_set(CASE WHEN json_valid(value) THEN value ELSE '{}' END, '$."' || ?3 || '"', json_object('ids', json(?4)))`,
  ).bind(userId, ROW_TASKS, taskId, JSON.stringify(ids));
}

/**
 * Claimt een taak als gemeld, in één stap: lukt alleen als hij nog klaarstond (geen rij, of een herhalende taak die
 * sinds `rep` doorschoof; zie `armed`). Geeft een rij terug als dit verzoek hem kreeg. Een taak die intussen definitief
 * weg is, wordt niet geclaimd.
 */
const claimStmt = (env: Env, userId: string, taskId: string, at: string, rep: string | null, by: string) => env.DB.prepare(
  `INSERT INTO hatrigger_fired (task_id, user_id, fired, rep, fired_by) SELECT ?1, ?2, ?3, ?4, ?5 FROM tasks WHERE id = ?1
   ON CONFLICT(task_id) DO UPDATE SET user_id = excluded.user_id, fired = excluded.fired, rep = excluded.rep, fired_by = excluded.fired_by
   WHERE excluded.rep IS NOT NULL AND excluded.rep IS NOT hatrigger_fired.rep
   RETURNING task_id`,
).bind(taskId, userId, at, rep, by);

const validId = (v: unknown): v is string => typeof v === 'string' && /^[A-Za-z0-9_-]{1,64}$/.test(v);
/** Een eigen trigger, of een gedeelde als `<eigenaar>.<trigger>`. */
const validLinkId = (v: unknown): v is string => typeof v === 'string' && /^([0-9a-f-]{36}\.)?[A-Za-z0-9_-]{1,64}$/.test(v);
const sharedId = (owner: string, triggerId: string) => `${owner}.${triggerId}`;

/**
 * Het lijstje van HA, schoon: geldige id's, een naam van 1 tot 60 tekens, elke id één keer, hoogstens 50. Een
 * "zolang"-trigger neemt `on` mee als HA het weet (anders blijft de oude stand); `since` blijft staan zolang hij aan blijft.
 */
export function cleanTriggers(raw: unknown, old: HaTrigger[], now = new Date().toISOString()): HaTrigger[] {
  if (!Array.isArray(raw) || raw.length > MAX_TRIGGERS) throw new HttpError(400, 'err.hatrigger_invalid');
  const seen = new Set<string>();
  const out: HaTrigger[] = [];
  for (const item of raw) {
    const r = (item ?? {}) as Record<string, unknown>;
    const name = typeof r.name === 'string' ? r.name.replace(/\s+/g, ' ').trim() : '';
    if (!validId(r.id) || !name || name.length > MAX_NAME) throw new HttpError(400, 'err.hatrigger_invalid');
    if (seen.has(r.id)) continue;
    seen.add(r.id);
    const entity = typeof r.entity === 'string' && r.entity.length <= 255 ? r.entity : null;
    const was = old.find((o) => o.id === r.id);
    const t: HaTrigger = { id: r.id, name, entity, last: was?.last ?? null };
    if (r.counts === 'once') t.counts = 'once';
    if (r.counts === 'while') {
      t.counts = 'while';
      const on = typeof r.on === 'boolean' ? r.on : was?.counts === 'while' ? was.on ?? null : null;
      t.on = on;
      t.since = on ? (was?.on === true && was.since ? was.since : now) : null;
    }
    out.push(t);
  }
  return out;
}

/** Staat de taak klaar om te melden? Nog niet gemeld, of een herhalende taak die sindsdien doorschoof. */
export const armed = (link: HaTaskLink, repeatAt: string | null) => !link.fired || (!!repeatAt && repeatAt !== link.rep);

/** Is HA te lang stil? Zonder `seen` (nog nooit met een sleutel, zoals lokaal testen) niet. */
export const stale = (seen: string | null, now = Date.now()) => !!seen && now - Date.parse(seen) > STALE_DAYS * 86_400_000;

// ---------- delen met huisgenoten ----------

/**
 * Met wie je mag delen: wie al een taak met je deelt (geaccepteerd, beide kanten op) of samen met jou in een gedeelde
 * lijst zit. Wie de een de ander blokkeerde, valt af. De relatie is wederzijds.
 */
export async function partners(env: Env, userId: string): Promise<Person[]> {
  return (await env.DB.prepare(
    `SELECT id, name FROM users WHERE id != ?1 AND id IN (
       SELECT to_user FROM task_shares WHERE from_user = ?1 AND status = 'accepted'
       UNION SELECT from_user FROM task_shares WHERE to_user = ?1 AND status = 'accepted'
       UNION SELECT m2.user_id FROM list_members m1 JOIN list_members m2 ON m2.list_id = m1.list_id
         WHERE m1.user_id = ?1 AND m1.status = 'accepted' AND m2.status = 'accepted')
     AND id NOT IN (SELECT blocked_id FROM blocks WHERE user_id = ?1 UNION SELECT user_id FROM blocks WHERE blocked_id = ?1)
     ORDER BY name COLLATE NOCASE`,
  ).bind(userId).all<Person>()).results;
}

/** Wie deze trigger krijgt: iedereen (alles gedeeld) of de gekozen mensen, altijd binnen de huidige partners. */
export const recipients = (share: HaShare, triggerId: string, ok: Set<string>) =>
  (share.all ? [...ok] : (share.per[triggerId] ?? []).filter((id) => ok.has(id)));

export type SharedTrigger = { id: string; name: string; entity: null; last: null; owner: Person };

/** Triggers die anderen met mij delen, zonder "laatst afgegaan"; niet van iemand wiens HA al weken stil is. */
async function sharedWithMe(env: Env, me: string): Promise<SharedTrigger[]> {
  const mine = await partners(env, me);
  if (!mine.length) return [];
  const rows = (await env.DB.prepare(
    'SELECT user_id, key, value FROM user_settings WHERE key IN (?, ?, ?) AND user_id IN (SELECT value FROM json_each(?))',
  ).bind(ROW_TRIGGERS, ROW_SHARE, ROW_SEEN, JSON.stringify(mine.map((p) => p.id))).all<{ user_id: string; key: string; value: string }>()).results;
  const out: SharedTrigger[] = [];
  for (const owner of mine) {
    const get = <T>(key: string, empty: T): T => {
      const r = rows.find((x) => x.user_id === owner.id && x.key === key);
      try { return r ? JSON.parse(r.value) as T : empty; } catch { return empty; }
    };
    const share = get<HaShare>(ROW_SHARE, { all: false, per: {} });
    if (!share.all && !Object.values(share.per).some((ids) => ids.includes(me))) continue;
    if (stale(get<string | null>(ROW_SEEN, null))) continue;
    for (const t of get<HaTrigger[]>(ROW_TRIGGERS, [])) {
      if (share.all || share.per[t.id]?.includes(me)) out.push({ id: sharedId(owner.id, t.id), name: t.name, entity: null, last: null, owner });
    }
  }
  return out;
}

// ---------- routes ----------

export const haTriggerApi = new Hono<AppEnv>();

// Een sessie of een full-sleutel (de HA-integratie); inbox-sleutels komen hier niet (de auth laat die alleen bij
// POST /api/inbox).

/**
 * Is dit Home Assistant (of een ander script) met een gewone volledige sleutel, of API_TOKEN?
 * Q-95: de sleutel van de native app zelf (`app` op de sleutel, src/pair.ts) is dat niet. Daarmee kijkt een mens in de
 * app: die krijgt wat een sessie krijgt en telt niet als teken van leven van HA.
 */
const isHa = (auth: Auth): boolean => auth.kind === 'token' && !auth.app;

// Een request met een full-sleutel is HA (of een ander script met die sleutel): onthoud dat hij er nog is.
haTriggerApi.use('*', async (c, next) => {
  const auth = c.get('auth');
  if (isHa(auth)) {
    const seen = await readRow<string | null>(c.env, auth.userId, ROW_SEEN, null);
    if (!seen || Date.now() - Date.parse(seen) > SEEN_EVERY_MS) await userSettingStmt(c.env.DB, auth.userId, ROW_SEEN, JSON.stringify(new Date().toISOString())).run();
  }
  await next();
});

haTriggerApi.get('/', async (c) => {
  const auth = c.get('auth');
  const userId = auth.userId;
  const [triggers, tasks, seen] = await Promise.all([readTriggers(c.env, userId), readLinks(c.env, userId), readRow<string | null>(c.env, userId, ROW_SEEN, null)]);
  // HA zelf krijgt alleen zijn eigen lijstje, en of "zolang of gebeurd" hier iets doet (dan vraagt HA het bij een trigger).
  // Q-95: de sleutel van de native app is niet HA (isHa): die krijgt hieronder wat een sessie krijgt.
  if (isHa(auth)) return c.json({ triggers, tasks, seen, stale: false, combine: true }); // combine: condall (sinds 2026-12-10 altijd; een oudere Tick stuurt false of niets)
  // Mijn HA is al weken stil: mijn eigen triggers niet meer tonen (ze gaan toch niet af). Gedeelde wel.
  const own = stale(seen) ? [] : triggers;
  return c.json({ triggers: [...own, ...await sharedWithMe(c.env, userId)], tasks, seen, stale: stale(seen) });
});

/**
 * HA stuurt het hele lijstje (na koppelen en na elke wijziging). De keuzes bij taken blijven staan, ook voor een
 * trigger die (even) niet in het lijstje staat: een onbekende id toont de app niet en gaat nooit af, en komt hij terug,
 * dan werkt hij weer. Zo kan een lijstje dat te laat binnenkomt nooit keuzes wissen.
 */
haTriggerApi.put('/triggers', async (c) => {
  const userId = c.get('auth').userId;
  const body = await c.req.json<{ triggers?: unknown }>().catch(() => ({} as { triggers?: unknown }));
  return c.json({ triggers: await replaceTriggers(c.env, userId, body.triggers) });
});

/**
 * Het nieuwe lijstje opslaan, met `last` (en zonder `on` van HA de stand) uit het oude. Q-18: alleen als het oude
 * intussen niet veranderde (een /fire of /clear tegelijk); anders opnieuw lezen en samenvoegen, zodat zo'n stand niet
 * verloren gaat. Na een paar pogingen wint dit lijstje (het is toch het nieuwste).
 */
async function replaceTriggers(env: Env, userId: string, raw: unknown): Promise<HaTrigger[]> {
  for (let attempt = 0; ; attempt++) {
    const row = await env.DB.prepare('SELECT value FROM user_settings WHERE user_id = ? AND key = ?').bind(userId, ROW_TRIGGERS).first<{ value: string }>();
    let old: HaTrigger[] = [];
    try { if (row) old = JSON.parse(row.value) as HaTrigger[]; } catch { /* kapot: als leeg */ }
    const triggers = cleanTriggers(raw, Array.isArray(old) ? old : []);
    const value = triggers.length ? JSON.stringify(triggers) : null;
    if (attempt >= 4) { await userSettingStmt(env.DB, userId, ROW_TRIGGERS, value).run(); return triggers; }
    const stmt = !row
      ? (value ? env.DB.prepare('INSERT INTO user_settings (user_id, key, value) VALUES (?1, ?2, ?3) ON CONFLICT(user_id, key) DO NOTHING').bind(userId, ROW_TRIGGERS, value) : null)
      : value
        ? env.DB.prepare('UPDATE user_settings SET value = ?3 WHERE user_id = ?1 AND key = ?2 AND value = ?4').bind(userId, ROW_TRIGGERS, value, row.value)
        : env.DB.prepare('DELETE FROM user_settings WHERE user_id = ?1 AND key = ?2 AND value = ?3').bind(userId, ROW_TRIGGERS, row.value);
    if (!stmt || (await stmt.run()).meta.changes) return triggers;
  }
}

/** Triggers bij een eigen taak kiezen (een lege lijst haalt ze weg). Zet de taak altijd weer klaar ("Opnieuw melden"). */
haTriggerApi.put('/tasks/:id', async (c) => {
  const userId = c.get('auth').userId;
  const taskId = c.req.param('id');
  const body = await c.req.json<{ ids?: unknown }>().catch(() => ({} as { ids?: unknown }));
  if (!Array.isArray(body.ids) || !body.ids.every(validLinkId)) throw new HttpError(400, 'err.hatrigger_invalid');
  // Alleen je eigen hoofdtaak: van een ander zijn taak (of een subtaak) kun je de melding niet regelen.
  const task = await c.env.DB.prepare('SELECT id, repeat_at FROM tasks WHERE id = ? AND user_id = ? AND parent_id IS NULL AND deleted_at IS NULL')
    .bind(taskId, userId).first<{ id: string; repeat_at: string | null }>();
  if (!task) throw new HttpError(404, 'err.not_found');
  const [triggers, shared, links] = await Promise.all([readTriggers(c.env, userId), sharedWithMe(c.env, userId), readIds(c.env, userId)]);
  const known = new Set([...triggers.map((t) => t.id), ...shared.map((t) => t.id)]);
  const ids = [...new Set(body.ids as string[])].filter((id) => known.has(id));
  if (ids.length && !links[taskId] && Object.keys(links).length >= MAX_TASKS) throw new HttpError(400, 'err.hatrigger_too_many', { max: MAX_TASKS });
  // Altijd weer klaar: de meldstand van deze taak gaat weg.
  await c.env.DB.batch([linkStmt(c.env, userId, taskId, ids.length ? ids : null), c.env.DB.prepare('DELETE FROM hatrigger_fired WHERE task_id = ?').bind(taskId),
    clearHeldStmt(c.env, userId, taskId)]); // condall: een onthouden trigger vergeten
  return c.json({ task: taskId, link: ids.length ? { ids, fired: null, rep: null, by: null } : null });
});

type FireRow = { id: string; title: string; description: string; done: number; deleted_at: string | null; repeat_at: string | null; remind_at?: string | null; loc_lat?: number | null };

/**
 * Eén persoon: elke open taak die op `linkId` wacht en nog klaarstaat, wordt geclaimd (claimStmt, in één batch). Geeft
 * alleen de taken die dit verzoek kreeg: een ander verzoek dat tegelijk loopt, krijgt ze niet ook.
 */
async function fireFor(env: Env, userId: string, linkId: string, now: string, name = ''): Promise<FireRow[]> {
  const links = await readLinks(env, userId);
  const candidates = Object.entries(links).filter(([, l]) => l.ids.includes(linkId)).map(([taskId]) => taskId);
  if (!candidates.length) return [];
  const rows = (await env.DB.prepare('SELECT id, title, description, done, deleted_at, repeat_at, remind_at, loc_lat FROM tasks WHERE user_id = ? AND id IN (SELECT value FROM json_each(?))')
    .bind(userId, JSON.stringify(candidates)).all<FireRow>()).results;
  // condall: met "Pas als alles klopt" onthouden in plaats van melden (de tijd is er nog niet, of er is een plek: dan meldt de telefoon).
  const early = await holdEarly(env, userId, rows.filter((r) => !r.done && !r.deleted_at && armed(links[r.id], r.repeat_at)), linkId, name, now);
  for (const id of early) candidates.splice(candidates.indexOf(id), 1); // condall
  const byId = new Map(rows.map((r) => [r.id, r]));
  const stmts: D1PreparedStatement[] = [];
  const claimed: (FireRow | null)[] = [];
  for (const taskId of candidates) {
    const t = byId.get(taskId);
    if (!t) { stmts.push(linkStmt(env, userId, taskId, null)); claimed.push(null); continue; } // definitief weg (of niet meer van mij)
    if (t.done || t.deleted_at || !armed(links[taskId], t.repeat_at)) continue;
    stmts.push(claimStmt(env, userId, taskId, now, t.repeat_at, linkId));
    claimed.push(t);
  }
  if (!stmts.length) return [];
  const res = await env.DB.batch<{ task_id: string }>(stmts);
  return claimed.flatMap((t, i) => (t && res[i].results.length ? [t] : []));
}

/** De melding kwam bij niemand aan: de taak staat weer klaar (alleen als hij nog op deze keer staat). */
async function unfire(env: Env, taskIds: string[], at: string): Promise<void> {
  if (taskIds.length) await env.DB.batch(taskIds.map((id) => env.DB.prepare('DELETE FROM hatrigger_fired WHERE task_id = ? AND fired = ?').bind(id, at)));
}

/**
 * HA meldt dat een trigger afging. Mijn taken die erop wachten, en die van wie ik hem deel, krijgen elk één melding
 * (aan de eigenaar van de taak en wie die taak gedeeld kreeg); daarna zijn ze gemeld. De naam van de trigger zien
 * alleen wie hem van mij kreeg; bij de taak van een ander hoort wie met mij een blokkade heeft niets.
 */
haTriggerApi.post('/fire', async (c) => {
  const userId = c.get('auth').userId;
  const body = await c.req.json<{ id?: unknown }>().catch(() => ({} as { id?: unknown }));
  if (!validId(body.id)) throw new HttpError(400, 'err.hatrigger_invalid');
  const id = body.id;
  const now = new Date().toISOString();
  // Q-18: eerst alleen deze trigger bijwerken (laatst afgegaan; een "zolang"-trigger staat aan), in één stap.
  const [triggers, share] = await Promise.all([fireTrigger(c.env, userId, id, now), readShare(c.env, userId)]);
  const trigger = triggers?.find((t) => t.id === id);
  if (!trigger) throw new HttpError(404, 'err.hatrigger_unknown');

  const others = share.all || Object.keys(share.per).length
    ? recipients(share, id, new Set((await partners(c.env, userId)).map((p) => p.id))) : [];
  const results = await Promise.all([
    fireFor(c.env, userId, id, now, trigger.name).then((fire) => ({ who: userId, fire })), // trigger.name: voor condall
    ...others.map((who) => fireFor(c.env, who, sharedId(userId, id), now, trigger.name).then((fire) => ({ who, fire }))),
  ]);

  const fired = results.flatMap((r) => r.fire);
  if (fired.length) {
    const prefs = c.get('prefs');
    const shares = (await c.env.DB.prepare(
      "SELECT task_id, to_user FROM task_shares WHERE status = 'accepted' AND mode = 'shared' AND task_id IN (SELECT value FROM json_each(?))",
    ).bind(JSON.stringify(fired.map((t) => t.id))).all<{ task_id: string; to_user: string }>()).results;
    // Een gedeelde trigger bij de taak van een ander: wie de taak deelt maar de trigger niet van mij kreeg, hoort over de
    // taak zonder de naam van de trigger; wie met mij een blokkade heeft (in welke richting ook), hoort niets.
    const mayKnow = new Set([userId, ...others]);
    const blocked = new Set(results.some((r) => r.who !== userId && r.fire.length)
      ? (await c.env.DB.prepare('SELECT blocked_id AS id FROM blocks WHERE user_id = ?1 UNION SELECT user_id FROM blocks WHERE blocked_id = ?1')
        .bind(userId).all<{ id: string }>()).results.map((b) => b.id)
      : []);
    const make = (t: FireRow, named: boolean) => (locale: Locale) => ({
      ...reminderPayload(t, locale),
      remindAt: undefined, // een trigger is geen herinnering op een tijd: de controle vlak voor het tonen kijkt alleen of de taak nog open is
      ...(named ? { body: translate(locale, 'hatrigger.push_body', { name: trigger.name }) } : {}),
      tag: `hatrigger-${t.id}`,
    });
    // Per taak iedereen die hem krijgt. Nam niemand hem aan terwijl er wel een adres was, dan weer klaarzetten.
    const sending = Promise.all(results.flatMap((r) => r.fire.map(async (t) => {
      const own = r.who === userId;
      const to = [...new Set([r.who, ...shares.filter((s) => s.task_id === t.id).map((s) => s.to_user)])].filter((who) => own || !blocked.has(who));
      const got = await Promise.all(to.map((who) => notifyUser(c.env, who, make(t, own || mayKnow.has(who)), prefs.defaultLocale, sendToAll, { ttl: HA_TTL })));
      return { taskId: t.id, lost: !got.includes('ok') && got.includes('failed') };
    }))).then((done) => unfire(c.env, done.filter((x) => x.lost).map((x) => x.taskId), now));
    await inBackground(c, sending, 'hatrigger');
  }
  return c.json({ trigger: trigger.name, notified: results[0].fire.map((t) => t.id), shared: fired.length - results[0].fire.length });
});

/**
 * HA meldt dat de toestand van een "zolang"-trigger weer voorbij is (de entiteit verliet de gekozen toestand): hij
 * staat uit. Een gewone melding blijft een melding; alleen "Pas als alles klopt" (condall) telt hem dan niet meer, en
 * een trigger die daar wachtte, wordt vergeten. Een "als het gebeurd is"-trigger blijft gebeurd: dan doet dit niets.
 */
haTriggerApi.post('/clear', async (c) => {
  const userId = c.get('auth').userId;
  const body = await c.req.json<{ id?: unknown }>().catch(() => ({} as { id?: unknown }));
  if (!validId(body.id)) throw new HttpError(400, 'err.hatrigger_invalid');
  const id = body.id;
  const trigger = (await readTriggers(c.env, userId)).find((t) => t.id === id);
  if (trigger?.counts === 'once') return c.json({ cleared: 0 });
  // Q-18: alleen deze trigger uit zetten, in één stap (een /fire van een andere trigger tegelijk zet hem niet terug).
  if (trigger?.counts === 'while') await clearTrigger(c.env, userId, id);
  const cleared = await forgetCleared(c.env, userId, id); // condall
  return c.json({ cleared });
});

// ---------- instellingen (alleen met een sessie) ----------

async function settingsOf(env: Env, userId: string) {
  const [triggers, share, seen, people] = await Promise.all([
    readTriggers(env, userId), readShare(env, userId), readRow<string | null>(env, userId, ROW_SEEN, null), partners(env, userId),
  ]);
  const ok = new Set(people.map((p) => p.id));
  return {
    seen, stale: stale(seen), all: share.all, partners: people,
    triggers: triggers.map((t) => ({ ...t, share: (share.per[t.id] ?? []).filter((who) => ok.has(who)) })),
  };
}

haTriggerApi.get('/settings', sessionOnly, async (c) => c.json(await settingsOf(c.env, c.get('auth').userId)));

/**
 * Delen instellen: `all` (alles met iedereen) en/of `per` (per trigger de gekozen mensen; een lege lijst = niet gedeeld).
 * Wie hierdoor voor het eerst triggers van mij krijgt, hoort dat één keer met een melding.
 */
haTriggerApi.put('/share', sessionOnly, async (c) => {
  const userId = c.get('auth').userId;
  const body = await c.req.json<{ all?: unknown; per?: unknown }>().catch(() => ({} as { all?: unknown; per?: unknown }));
  const [triggers, old, people] = await Promise.all([readTriggers(c.env, userId), readShare(c.env, userId), partners(c.env, userId)]);
  const ok = new Set(people.map((p) => p.id));
  const known = new Set(triggers.map((t) => t.id));
  const next: HaShare = { all: old.all, per: { ...old.per } };
  if (body.all !== undefined) {
    if (typeof body.all !== 'boolean') throw new HttpError(400, 'err.hatrigger_invalid');
    next.all = body.all;
  }
  if (body.per !== undefined) {
    if (!body.per || typeof body.per !== 'object' || Array.isArray(body.per)) throw new HttpError(400, 'err.hatrigger_invalid');
    for (const [tid, who] of Object.entries(body.per as Record<string, unknown>)) {
      if (!known.has(tid) || !Array.isArray(who) || !who.every((w) => typeof w === 'string' && ok.has(w))) throw new HttpError(400, 'err.hatrigger_invalid');
      if (who.length) next.per[tid] = [...new Set(who as string[])]; else delete next.per[tid];
    }
  }
  // Triggers die uit HA verdwenen: hun keuze hoeft niet te blijven.
  for (const tid of Object.keys(next.per)) if (!known.has(tid)) delete next.per[tid];
  await userSettingStmt(c.env.DB, userId, ROW_SHARE, next.all || Object.keys(next.per).length ? JSON.stringify(next) : null).run();

  const count = (s: HaShare, who: string) => triggers.filter((t) => recipients(s, t.id, ok).includes(who)).length;
  const fresh = people.filter((p) => count(old, p.id) === 0 && count(next, p.id) > 0);
  if (fresh.length) {
    const me = c.get('user').name;
    const prefs = c.get('prefs');
    await inBackground(c, Promise.all(fresh.map((p) => notifyUser(c.env, p.id, (locale) => ({
      title: 'Tick', body: translate(locale, 'hatrigger.shared_push', { name: me, n: count(next, p.id) }), url: '/', tag: `hatrigger-share-${userId}`,
    }), prefs.defaultLocale))), 'hatrigger delen');
  }
  return c.json(await settingsOf(c.env, userId));
});
