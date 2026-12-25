import { Hono } from 'hono';
import type { AppEnv, TaskRow } from './index';
import { HttpError } from './errors';
import { sessionOnly } from './guards';
import { normalizeRule, zonedParts } from '../public/repeat.js';
import { inZone } from './time';
import type { User } from './users';
import { readTickTickText, tickTickRows } from '../public/ticktick.js';
import { attachStmts, listOf, type ListRef } from './sharedlists';
import { cleanMoreJson } from './location';

/** Kolommen van `tasks` die in een backup horen; alles daarbuiten wordt genegeerd. */
export const TASK_COLUMNS: (keyof TaskRow)[] = [
  'id', 'title', 'description', 'list', 'parent_id', 'position', 'remind_at', 'notified', 'done', 'done_at', 'source',
  'created_at', 'updated_at', 'loc_name', 'loc_lat', 'loc_lng', 'loc_radius', 'loc_trigger', 'loc_more', 'loc_notified',
  'repeat_rule', 'repeat_start', 'repeat_at', 'repeat_prev', 'pinned', 'reviewed_at',
  // aiduration (Q-79): de duur en waar hij vandaan komt; leeg zonder de testfeature.
  'duration_min', 'duration_source',
];
export const PLACE_COLUMNS = ['id', 'name', 'lat', 'lng', 'radius', 'created_at', 'updated_at'] as const;

type Row = Record<string, unknown>;

/** Voert statements per `size` stuks uit via `db.batch` (D1 beperkt het aantal per batch); geeft het totaal aantal gewijzigde rijen terug. */
export async function insertBatched(db: D1Database, stmts: D1PreparedStatement[], size = 50): Promise<number> {
  let changes = 0;
  for (let i = 0; i < stmts.length; i += size) {
    for (const r of await db.batch(stmts.slice(i, i + size))) changes += r.meta.changes;
  }
  return changes;
}

/**
 * `INSERT … ON CONFLICT(id) DO UPDATE`: nooit INSERT OR REPLACE, want de cascade zou subtaken wissen. `keep`: kolommen
 * die een bestaande rij houdt zolang `when` voor die rij geldt.
 */
function upsert(db: D1Database, table: string, cols: readonly string[], row: Row, userId: string, keep: { cols: string[]; when: string } | null = null): D1PreparedStatement {
  row = { ...row, user_id: userId };
  const present = [...cols.filter((c) => row[c] !== undefined), 'user_id'];
  const updates = present.filter((c) => c !== 'id').map((c) =>
    `${c} = ${keep?.cols.includes(c) ? `CASE WHEN ${keep.when} THEN ${table}.${c} ELSE excluded.${c} END` : `excluded.${c}`}`).join(', ');
  return db.prepare(
    `INSERT INTO ${table} (${present.join(', ')}) VALUES (${present.map(() => '?').join(', ')}) ON CONFLICT(id) DO UPDATE SET ${updates} WHERE ${table}.user_id = excluded.user_id`,
  ).bind(...present.map((c) => row[c]));
}

const isObj = (v: unknown): v is Row => !!v && typeof v === 'object' && !Array.isArray(v);
const isStr = (v: unknown) => typeof v === 'string';
const isId = (v: unknown) => typeof v === 'string' && v !== '';
/** Kolommen met NOT NULL; een null of ontbrekende waarde laat de DB-standaard gelden. */
const NOT_NULL = new Set(['title', 'description', 'list', 'position', 'notified', 'done', 'source', 'created_at', 'updated_at', 'loc_notified', 'pinned']);
const isNum = (v: unknown) => typeof v === 'number' && Number.isFinite(v);
const invalid = () => new HttpError(400, 'err.backup_invalid');
/** Een tijd als UTC-ISO, of null als hij niet te lezen is. */
const isoOrNull = (v: unknown): string | null => {
  const ms = isStr(v) ? Date.parse(v as string) : NaN;
  return Number.isNaN(ms) ? null : new Date(ms).toISOString();
};

/** Voorvoegsel voor TickTick-ids: de beheerder houdt `tt`, anderen krijgen een eigen reeks zodat ids niet botsen. */
export function tickTickPrefix(user: Pick<User, 'id' | 'role'>): string {
  return user.role === 'admin' ? 'tt' : `tt${user.id.slice(0, 8)}-`;
}

/** Zoekt de eigenaar van de gegeven ids op, in chunks van 50. */
export async function ownersOf(db: D1Database, table: 'tasks' | 'places', ids: string[]): Promise<Map<string, string>> {
  const owners = new Map<string, string>();
  for (let i = 0; i < ids.length; i += 50) {
    const chunk = ids.slice(i, i + 50);
    const { results } = await db.prepare(`SELECT id, user_id FROM ${table} WHERE id IN (${chunk.map(() => '?').join(',')})`).bind(...chunk).all<{ id: string; user_id: string }>();
    for (const r of results) owners.set(r.id, r.user_id);
  }
  return owners;
}

export const exportApi = new Hono<AppEnv>();
exportApi.use('*', sessionOnly);
exportApi.get('/', async (c) => {
  const userId = c.get('auth').userId;
  const [tasks, places, attachments] = await Promise.all([
    c.env.DB.prepare(`SELECT ${TASK_COLUMNS.join(', ')} FROM tasks WHERE user_id = ? AND deleted_at IS NULL ORDER BY created_at, id`).bind(userId).all(),
    c.env.DB.prepare(`SELECT ${PLACE_COLUMNS.join(', ')} FROM places WHERE user_id = ? ORDER BY created_at, id`).bind(userId).all(),
    // Alleen wat er bij hoort, niet de bestanden zelf; importeren slaat dit over.
    c.env.DB.prepare('SELECT a.id, a.task_id, a.name, a.mime, a.size, a.width, a.height, a.created_at FROM attachments a JOIN tasks t ON t.id = a.task_id ' +
      "WHERE t.user_id = ? AND t.deleted_at IS NULL AND a.status = 'ready' ORDER BY a.created_at, a.id").bind(userId).all(),
  ]);
  const now = Date.now();
  // De datum in de bestandsnaam: vandaag in de zone van de gebruiker.
  const z = inZone(c.get('prefs'), () => zonedParts(now));
  const date = `${z.y}-${String(z.m).padStart(2, '0')}-${String(z.d).padStart(2, '0')}`;
  c.header('Content-Disposition', `attachment; filename="tick-backup-${date}.json"`);
  return c.json({ app: 'tick', version: 1, exported_at: new Date(now).toISOString(), tasks: tasks.results, places: places.results, attachments: attachments.results });
});

export const importApi = new Hono<AppEnv>();
importApi.use('*', sessionOnly);
importApi.post('/backup', async (c) => {
  const body = await c.req.json<unknown>().catch(() => null);
  if (!isObj(body) || body.app !== 'tick' || body.version !== 1 || !Array.isArray(body.tasks)) throw invalid();
  const places = body.places === undefined ? [] : body.places;
  if (!Array.isArray(places)) throw invalid();
  const r = await mergeTasks(c.env.DB, c.get('auth').userId, body.tasks as unknown[], places);
  return c.json({ tasks: r.tasks, places: r.places, skipped: r.skipped });
});

/**
 * Taken en plekken uit een back-up of verhuizing samenvoegen met het account (`upsert` per id; niets wordt gewist).
 * Eerst alles valideren, zodat een ongeldig bestand niets schrijft (400 err.backup_invalid). Ids van een ander
 * account vallen weg (`skipped`). Met `keepDeleted` houdt een taak uit de prullenbak zijn `deleted_at` (verhuizen);
 * anders komt hij terug (back-up terugzetten).
 */
export async function mergeTasks(db: D1Database, userId: string, tasks: unknown[], places: unknown[], opts: { keepDeleted?: boolean } = {}):
  Promise<{ tasks: number; places: number; skipped: number }> {
  // Eerst alles valideren, zodat een ongeldig bestand niets schrijft.
  for (const t of tasks) {
    if (!isObj(t) || !isId(t.id) || !isStr(t.title) || !isNum(t.position) || !isStr(t.created_at) || !isStr(t.updated_at)) throw invalid();
    if (opts.keepDeleted && t.deleted_at !== undefined && t.deleted_at !== null && !isStr(t.deleted_at)) throw invalid();
  }
  for (const p of places) {
    if (!isObj(p) || !isId(p.id) || !isStr(p.name) || !isNum(p.lat) || !isNum(p.lng) || !isNum(p.radius) || !isStr(p.created_at) || !isStr(p.updated_at)) throw invalid();
  }
  // Optionele kolommen: tekst, getal of null; null bij een NOT NULL-kolom valt weg zodat de standaardwaarde geldt.
  // Een reminder die al voorbij is telt als gemeld: anders komt na het terugzetten een stoot oude meldingen.
  const now = Date.now();
  let skipped = 0;
  const taskRows0 = (tasks as Row[]).map((t) => {
    const row: Row = {};
    for (const col of TASK_COLUMNS) {
      const v = t[col];
      if (v === undefined) continue;
      if (v === null) { if (!NOT_NULL.has(col)) row[col] = null; continue; }
      if (!isStr(v) && !isNum(v)) throw invalid();
      row[col] = v;
    }
    if (opts.keepDeleted && isStr(t.deleted_at)) row.deleted_at = t.deleted_at;
    // Tijden als UTC-ISO; een onleesbare tijd wordt null (bij een ritme valt dan hieronder het ritme weg).
    for (const col of ['remind_at', 'repeat_start', 'repeat_at'] as const) {
      if (row[col] !== undefined && row[col] !== null) row[col] = isoOrNull(row[col]);
    }
    if (isStr(row.remind_at) && Date.parse(row.remind_at as string) <= now) row.notified = 1;
    // Extra plekken alleen zoals de API ze ook zou aannemen; anders alleen de eerste plek.
    if (row.loc_more !== undefined) row.loc_more = cleanMoreJson(row.loc_more, row.loc_trigger);
    // Een duur alleen zoals de API hem zou aannemen (hele minuten 1..1440, bron 'ai' of 'user'); anders geen duur.
    const dm = row.duration_min;
    const okDuration = typeof dm === 'number' && Number.isInteger(dm) && dm >= 1 && dm <= 1440 && (row.duration_source === 'ai' || row.duration_source === 'user');
    if (row.duration_min !== undefined || row.duration_source !== undefined) {
      row.duration_min = okDuration ? dm : null;
      row.duration_source = okDuration ? row.duration_source : null;
    }
    // Geen ongedaan-maakstand uit een bestand (die is na 15 minuten toch verlopen), en een ritme alleen als het klopt.
    row.repeat_prev = null;
    if (row.repeat_rule !== undefined && row.repeat_rule !== null) {
      const ok = isStr(row.repeat_start) && isStr(row.repeat_at) && (() => {
        try { row.repeat_rule = normalizeRule(row.repeat_rule as string); return true; } catch { return false; }
      })();
      if (!ok) Object.assign(row, { repeat_rule: null, repeat_start: null, repeat_at: null });
    }
    return row;
  });

  // Ids die van een ander account zijn, vallen weg.
  const taskOwners = await ownersOf(db, 'tasks', [...new Set(taskRows0.map((t) => t.id as string))]);
  const taskRows = taskRows0.filter((t) => {
    const o = taskOwners.get(t.id as string);
    if (o !== undefined && o !== userId) { skipped++; return false; }
    return true;
  });
  const placeOwners = await ownersOf(db, 'places', [...new Set((places as Row[]).map((p) => p.id as string))]);
  const placeRows = (places as Row[]).filter((p) => {
    const o = placeOwners.get(p.id as string);
    if (o !== undefined && o !== userId) { skipped++; return false; }
    return true;
  });
  const inBackup = new Set(taskRows.map((t) => t.id as string));
  const parentIds = [...new Set(taskRows.map((t) => t.parent_id).filter((v): v is string => isStr(v) && !inBackup.has(v)))];
  const inDb = new Set<string>();
  for (let i = 0; i < parentIds.length; i += 50) {
    const chunk = parentIds.slice(i, i + 50);
    // Alleen hoofdtaken: een subtaak kan zelf geen subtaken hebben (één niveau).
    const { results } = await db.prepare(`SELECT id FROM tasks WHERE user_id = ? AND parent_id IS NULL AND id IN (${chunk.map(() => '?').join(',')})`).bind(userId, ...chunk).all<{ id: string }>();
    for (const r of results) inDb.add(r.id);
  }
  // Ouders eerst; een ouder die nergens bestaat wordt null.
  const linked: Row[] = taskRows.map((t): Row => {
    const pid = t.parent_id;
    return isStr(pid) && (inBackup.has(pid) || inDb.has(pid)) && pid !== t.id ? t : { ...t, parent_id: null };
  });
  // Een ouder uit het bestand die zelf een ouder heeft: dan wordt het kind een hoofdtaak.
  const nested = new Set(linked.filter((t) => isStr(t.parent_id)).map((t) => t.id as string));
  const clean: Row[] = linked.map((t) => (isStr(t.parent_id) && nested.has(t.parent_id) ? { ...t, parent_id: null } : t));
  const roots = clean.filter((t) => t.parent_id === null || t.parent_id === undefined);
  const children = clean.filter((t) => isStr(t.parent_id));
  // Kinderen onderling op diepte: pas schrijven als de ouder al aan de beurt was.
  const ordered: Row[] = [...roots];
  const done = new Set(roots.map((t) => t.id as string));
  let rest = children;
  while (rest.length) {
    const ready = rest.filter((t) => done.has(t.parent_id as string) || inDb.has(t.parent_id as string));
    const batch: Row[] = ready.length ? ready : rest.map((t) => ({ ...t, parent_id: null })); // kringverwijzing: losmaken
    const readySet = new Set(ready);
    for (const t of batch) done.add(t.id as string);
    ordered.push(...batch);
    rest = ready.length ? rest.filter((t) => !readySet.has(t)) : [];
  }

  // Plekken: de naam is uniek (hoofdletterongevoelig); een andere id met dezelfde naam slaan we over.
  const { results: existing } = await db.prepare('SELECT id, name FROM places WHERE user_id = ?').bind(userId).all<{ id: string; name: string }>();
  const nameOwner = new Map(existing.map((p) => [p.name.toLowerCase(), p.id]));
  const placeStmts: D1PreparedStatement[] = [];
  for (const p of placeRows) {
    const key = (p.name as string).toLowerCase();
    const owner = nameOwner.get(key);
    if (owner !== undefined && owner !== p.id) { skipped++; continue; }
    nameOwner.set(key, p.id as string);
    placeStmts.push(upsert(db, 'places', PLACE_COLUMNS, p, userId));
  }

  // Vóór het terugzetten, zodat niemand de taken tussendoor ziet: wat van een opgeheven gedeelde lijst was, is weer alleen van jou.
  await endOrphanSharing(db, userId, ordered.filter((t) => !isStr(t.deleted_at)).flatMap((t) => [t.id as string, ...(isStr(t.parent_id) ? [t.parent_id as string] : [])]));
  // deleted_at = NULL: een taak uit het bestand die in de prullenbak staat, komt terug (behalve bij verhuizen).
  // Een taak die nu in een gedeelde lijst zit, blijft een hoofdtaak in die lijst: anders ziet de eigenaar hem ergens
  // anders staan dan de leden.
  await insertBatched(db, ordered.map((t) => upsert(db, 'tasks', [...TASK_COLUMNS, 'deleted_at'], { ...t, deleted_at: t.deleted_at ?? null }, userId,
    { cols: ['list', 'parent_id'], when: 'tasks.shared_list IS NOT NULL' })));
  // Hun subtaken staan in dezelfde lijst, ook als het bestand een oude naam noemt.
  for (let i = 0; i < children.length; i += 1000) {
    await db.prepare('UPDATE tasks SET list = p.list FROM tasks p WHERE p.id = tasks.parent_id AND p.shared_list IS NOT NULL AND tasks.list != p.list ' +
      'AND tasks.user_id = ?1 AND tasks.id IN (SELECT value FROM json_each(?2))').bind(userId, JSON.stringify(children.slice(i, i + 1000).map((t) => t.id))).run();
  }
  await insertBatched(db, placeStmts);
  await attachImported(db, userId, ordered.filter((t) => !isStr(t.parent_id)).map((t) => t.id as string));
  return { tasks: ordered.length, places: placeStmts.length, skipped };
}

/**
 * Een verwijderde gedeelde lijst laat haar taken in de prullenbak staan met `shared_list` en de deelrijen (zodat de leden
 * ze in hun prullenbak zien). Komen ze terug uit een back-up, dan is dat delen voorbij, net als bij terugzetten uit de
 * prullenbak: deelrijen, meldrijen en claims weg. `ids`: de taken die terugkomen; hun hoofdtaak telt mee.
 */
async function endOrphanSharing(db: D1Database, userId: string, ids: string[]): Promise<void> {
  const heads = 'SELECT id FROM tasks WHERE user_id = ?1 AND shared_list IS NOT NULL AND shared_list NOT IN (SELECT id FROM shared_lists) ' +
    'AND (id IN (SELECT value FROM json_each(?2)) OR id IN (SELECT parent_id FROM tasks WHERE id IN (SELECT value FROM json_each(?2))))';
  const family = `(task_id IN (${heads}) OR task_id IN (SELECT id FROM tasks WHERE parent_id IN (${heads})))`;
  const all = [...new Set(ids)];
  for (let i = 0; i < all.length; i += 1000) {
    const chunk = JSON.stringify(all.slice(i, i + 1000));
    await db.batch([
      `DELETE FROM task_watch WHERE user_id != ?1 AND ${family}`,
      `DELETE FROM reminder_sent WHERE user_id != ?1 AND ${family}`,
      `DELETE FROM task_shares WHERE task_id IN (${heads})`,
      `UPDATE tasks SET shared_list = NULL, claimed_by = NULL WHERE id IN (${heads})`,
    ].map((sql) => db.prepare(sql).bind(userId, chunk)));
  }
}

/**
 * Een geïmporteerde hoofdtaak in de naam van een van jouw gedeelde lijsten hoort bij die lijst, net als een nieuwe
 * taak daar (`attachStmts`): anders ziet alleen jij hem. Niet een taak die al per taak gedeeld is; die kan er ook
 * niet in gesleept worden. Per taak één batch-deel, zodat een taak nooit half in de lijst komt.
 */
export async function attachImported(db: D1Database, userId: string, ids: string[]): Promise<void> {
  const refs = new Map<string, ListRef | null>();
  const parts: D1PreparedStatement[][] = [];
  for (let i = 0; i < ids.length; i += 50) {
    const chunk = ids.slice(i, i + 50);
    const { results } = await db.prepare(
      `SELECT id, list, position FROM tasks WHERE user_id = ?1 AND id IN (${chunk.map(() => '?').join(',')}) AND parent_id IS NULL ` +
      "AND shared_list IS NULL AND deleted_at IS NULL AND list IN (SELECT name FROM list_members WHERE user_id = ?1 AND status = 'accepted') " +
      "AND NOT EXISTS (SELECT 1 FROM task_shares s WHERE s.task_id = tasks.id AND s.mode = 'shared')",
    ).bind(userId, ...chunk).all<{ id: string; list: string; position: number }>();
    for (const t of results) {
      if (!refs.has(t.list)) refs.set(t.list, await listOf(db, userId, t.list));
      const ref = refs.get(t.list);
      if (ref) parts.push(await attachStmts(db, t, ref, userId, t.position));
    }
  }
  const per = Math.max(1, Math.floor(50 / (parts[0]?.length || 1)));
  for (let i = 0; i < parts.length; i += per) await db.batch(parts.slice(i, i + per).flat());
}
