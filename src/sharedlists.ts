import { Hono, type Context } from 'hono';
import type { AppEnv, Env, TaskRow } from './index';
import { HttpError } from './errors';
import { STEP, topMin } from './access';
import { inBackground, notifyUser, sendToAll, type Sender } from './push';
import { recipientOf } from './shares';
import { translate } from '../public/i18n.js';
import { addEmailInvite, afterEmailInvite, assertMayShareWith, MAIL_PREFIX, type OpenRecipient, pendingMemberId, resolveOpenRecipient, revokeEmailInvite } from './invites';
import { openSignup } from './signup';
import { listByIdOrName } from './listref';

/**
 * Gedeelde lijsten: een lijst delen, de uitnodiging accepteren of weigeren, vertrekken en iemand eruit halen.
 * Elke hoofdtaak in de lijst is van de eigenaar (`tasks.user_id`) en draagt `tasks.shared_list`; elk ander
 * geaccepteerd lid heeft er een gewone deelrij voor (modus shared). Toegang loopt dus via `src/access.ts`, zoals bij
 * een gedeelde taak; een openstaande uitnodiging heeft geen deelrijen en geeft geen toegang.
 */
export const sharedListsApi = new Hono<AppEnv>();

/** Een geaccepteerd lidmaatschap; `name` is de naam van de lijst bij deze gebruiker. */
export type ListRef = { id: string; owner_id: string; owner_name: string; name: string; role: 'owner' | 'member' };

/** Deelstatus van een lijst voor `GET /api/lists`; `members` zonder de eigenaar, `pending` alleen voor de eigenaar. */
export type ListShare = {
  id: string; mine: boolean; owner: { id: string; name: string };
  members: { user_id: string; name: string; status: 'pending' | 'accepted' }[]; notify_done: boolean;
};

/**
 * De push van deze routes en van de meldingen bij afvinken en een plek (`copyDone`, `placeShared`); tests zetten er
 * een nep-sender in (zoals `send` bij notifyShareDone).
 */
export const listPush: { send: Sender } = { send: sendToAll };

const now = () => new Date().toISOString();

const REF = 'SELECT m.list_id AS id, l.owner_id, o.name AS owner_name, m.name, m.role FROM list_members m ' +
  "JOIN shared_lists l ON l.id = m.list_id JOIN users o ON o.id = l.owner_id WHERE m.user_id = ? AND m.status = 'accepted' AND ";

/** Het geaccepteerde lidmaatschap met deze naam, of null. */
export function listOf(db: D1Database, userId: string, name: string): Promise<ListRef | null> {
  return db.prepare(REF + 'm.name = ?').bind(userId, name).first<ListRef>();
}

/** Het geaccepteerde lidmaatschap van deze lijst, of null. */
export function listById(db: D1Database, userId: string, listId: string): Promise<ListRef | null> {
  return db.prepare(REF + 'm.list_id = ?').bind(userId, listId).first<ListRef>();
}

/** Alle lijstnamen die `GET /api/lists` deze gebruiker toont (eigen taken, deelnames, bewaarde lijsten, lidmaatschappen). */
export async function listNames(db: D1Database, userId: string): Promise<Set<string>> {
  const { results } = await db.prepare(
    'SELECT list AS name FROM tasks WHERE user_id = ?1 AND deleted_at IS NULL ' +
    "UNION SELECT s.list FROM task_shares s JOIN tasks t ON t.id = s.task_id WHERE s.to_user = ?1 AND s.status = 'accepted' AND t.deleted_at IS NULL " +
    'UNION SELECT name FROM lists WHERE user_id = ?1 ' +
    "UNION SELECT name FROM list_members WHERE user_id = ?1 AND status = 'accepted'",
  ).bind(userId).all<{ name: string | null }>();
  return new Set(['Inbox', ...results.flatMap((r) => (r.name === null ? [] : [r.name]))]);
}

/**
 * De laagste positie in de volgorde van open hoofdtaken van `who` (een SQL-uitdrukking), min `step`: zoals
 * `topMin(…) - STEP`, maar in de query zelf. MIN met twee waarden is NULL als er een NULL is, vandaar de COALESCE.
 */
const topSql = (who: string, step: string) => {
  const own = `(SELECT MIN(position) FROM tasks WHERE user_id = ${who} AND parent_id IS NULL AND done = 0 AND deleted_at IS NULL)`;
  const shared = `(SELECT MIN(s.position) FROM task_shares s JOIN tasks t ON t.id = s.task_id WHERE s.to_user = ${who} AND s.status = 'accepted' AND t.done = 0 AND t.deleted_at IS NULL)`;
  return `COALESCE(MIN(${own}, ${shared}), ${own}, ${shared}, 0) - ${step}`;
};

/**
 * Maakt een eigen hoofdtaak (met subtaken) deel van de lijst: van de eigenaar, in diens naam van de lijst, met een
 * deelrij voor elk ander geaccepteerd lid. De aanvrager krijgt `actorPosition`, de anderen komen bovenaan. De leden
 * leest de batch zelf, zodat wie intussen vertrok of accepteerde goed meetelt. Is de lijst intussen opgeheven, of hoort
 * de aanvrager er niet meer bij, dan doet geen van de statements iets: de taak blijft gewoon van hem.
 */
export async function attachStmts(db: D1Database, task: Pick<TaskRow, 'id'>, list: ListRef, actorId: string, actorPosition: number): Promise<D1PreparedStatement[]> {
  const ts = now();
  const ownerPosition = list.owner_id === actorId ? actorPosition : ((await topMin(db, list.owner_id)) ?? 0) - STEP;
  const member = (listId: string, actor: string) =>
    `EXISTS (SELECT 1 FROM shared_lists l JOIN list_members a ON a.list_id = l.id AND a.user_id = ${actor} AND a.status = 'accepted' WHERE l.id = ${listId})`;
  return [
    db.prepare('UPDATE tasks SET user_id = ?1, list = COALESCE((SELECT name FROM list_members WHERE list_id = ?2 AND user_id = ?1), ?3), updated_at = ?4 ' +
      `WHERE (id = ?5 OR parent_id = ?5) AND ${member('?2', '?6')}`).bind(list.owner_id, list.id, list.name, ts, task.id, actorId),
    // added_by: wie hem in de lijst zette (voor melden; de taak zelf staat op naam van de eigenaar).
    db.prepare(`UPDATE tasks SET shared_list = ?1, position = ?2, added_by = ?3 WHERE id = ?4 AND ${member('?1', '?3')}`).bind(list.id, ownerPosition, actorId, task.id),
    // De eigenaar heeft de taak nu zelf; een deelrij voor hem zou hem dubbel geven. Een open uitnodiging van de vorige
    // eigenaar geldt niet voor de nieuwe (een lid van de lijst krijgt hieronder gewoon zijn deelrij).
    db.prepare(`DELETE FROM task_shares WHERE task_id = ?1 AND (to_user = ?2 OR (status = 'pending' AND from_user != ?2)) AND ${member('?3', '?4')}`)
      .bind(task.id, list.owner_id, list.id, actorId),
    db.prepare(
      'INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, list, position, created_at, responded_at) ' +
      `SELECT lower(hex(randomblob(16))), ?1, ?2, m.user_id, 'shared', 'accepted', m.name, CASE WHEN m.user_id = ?4 THEN ?5 ELSE ${topSql('m.user_id', '?6')} END, ?7, ?7 ` +
      `FROM list_members m WHERE m.list_id = ?3 AND m.status = 'accepted' AND m.user_id != ?2 AND ${member('?3', '?4')} ` +
      "ON CONFLICT (task_id, to_user) DO UPDATE SET mode = 'shared', status = 'accepted', list = excluded.list, position = excluded.position, responded_at = excluded.responded_at",
    ).bind(task.id, list.owner_id, list.id, actorId, actorPosition, STEP, ts),
  ];
}

/**
 * Een hoofdtaak die al in lijst `listId` zit (bij terugzetten uit de prullenbak): een deelrij voor elk geaccepteerd
 * lid dat er geen heeft (erbij gekomen terwijl de taak in de prullenbak lag, of zijn prullenbak geleegd), bovenaan in
 * zijn volgorde. Een bestaande deelrij blijft zoals hij is. Doet niets als de lijst niet meer bestaat.
 */
export function rejoinStmt(db: D1Database, taskId: string, listId: string): D1PreparedStatement {
  return db.prepare(
    'INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, list, position, created_at, responded_at) ' +
    `SELECT lower(hex(randomblob(16))), ?1, l.owner_id, m.user_id, 'shared', 'accepted', m.name, ${topSql('m.user_id', '?3')}, ?4, ?4 ` +
    "FROM list_members m JOIN shared_lists l ON l.id = m.list_id WHERE m.list_id = ?2 AND m.status = 'accepted' AND m.user_id != l.owner_id " +
    'ON CONFLICT (task_id, to_user) DO NOTHING',
  ).bind(taskId, listId, STEP, now());
}

/**
 * Maakt een hoofdtaak uit een gedeelde lijst een persoonlijke taak van `actorId` in `list`, met zijn subtaken. De
 * deelrijen gaan weg, en de meldrijen van wie geen deelrij meer heeft (`task_watch`, `reminder_sent`). Zonder melding.
 * `keepOutsiders`: de eigenaar houdt de taak (en de lijst bestaat nog), dan gaan alleen de deelrijen van de leden weg;
 * wie de taak per taak gedeeld kreeg zonder lid te zijn, houdt hem. De deletes staan vóór de updates: ze lezen de lijst
 * van de taak nog.
 */
export function detachStmts(db: D1Database, task: Pick<TaskRow, 'id'>, actorId: string, list: string, position: number, keepOutsiders = false): D1PreparedStatement[] {
  const family = '(task_id = ?2 OR task_id IN (SELECT id FROM tasks WHERE parent_id = ?2))';
  const members = "SELECT user_id FROM list_members WHERE status = 'accepted' AND list_id = (SELECT shared_list FROM tasks WHERE id = ?1)";
  return [
    keepOutsiders
      ? db.prepare(`DELETE FROM task_shares WHERE task_id = ?1 AND to_user IN (${members})`).bind(task.id)
      : db.prepare('DELETE FROM task_shares WHERE task_id = ?').bind(task.id),
    // Uitnodigingen aan adressen van de vorige eigenaar gelden niet voor de nieuwe.
    db.prepare('DELETE FROM email_invites WHERE task_id = ? AND from_user != ?').bind(task.id, actorId),
    db.prepare(`DELETE FROM task_watch WHERE user_id != ?1 AND ${family}`).bind(actorId, task.id),
    db.prepare(`DELETE FROM reminder_sent WHERE user_id != ?1 AND user_id NOT IN (SELECT to_user FROM task_shares WHERE task_id = ?2) AND ${family}`)
      .bind(actorId, task.id),
    db.prepare('UPDATE tasks SET user_id = ?1, list = ?2, updated_at = ?3 WHERE id = ?4 OR parent_id = ?4').bind(actorId, list, now(), task.id),
    db.prepare('UPDATE tasks SET position = ?, shared_list = NULL, claimed_by = NULL WHERE id = ?').bind(position, task.id),
  ];
}

/**
 * De eigenaar heft de lijst op en houdt de taken: zoals `detachStmts` naar de eigenaar (met `keepOutsiders`) voor elke
 * hoofdtaak van de lijst (ook in de prullenbak), maar in een vast aantal statements, want D1 telt elk statement van een
 * batch als query. De leden zijn de taken kwijt; wie een taak per taak gedeeld kreeg zonder lid te zijn, houdt hem. De
 * lijstnaam verandert hier niet (dat doet de route); het lidmaatschap gaat weg met de cascade.
 */
export function dissolveStmts(db: D1Database, listId: string, ownerId: string): D1PreparedStatement[] {
  const inList = 'SELECT id FROM tasks WHERE shared_list = ?1';
  const family = `(task_id IN (${inList}) OR task_id IN (SELECT id FROM tasks WHERE parent_id IN (${inList})))`;
  const members = "SELECT user_id FROM list_members WHERE list_id = ?1 AND status = 'accepted' AND user_id != ?2";
  return [
    db.prepare(`DELETE FROM task_shares WHERE task_id IN (${inList}) AND to_user IN (${members})`).bind(listId, ownerId),
    db.prepare(`DELETE FROM task_watch WHERE user_id != ?2 AND ${family}`).bind(listId, ownerId),
    db.prepare(`DELETE FROM reminder_sent WHERE user_id IN (${members}) AND ${family}`).bind(listId, ownerId),
    db.prepare('UPDATE tasks SET shared_list = NULL, claimed_by = NULL, updated_at = ?2 WHERE shared_list = ?1').bind(listId, now()),
    db.prepare('DELETE FROM shared_lists WHERE id = ?').bind(listId),
  ];
}

/**
 * Statements voor vertrekken of eruit gehaald worden: de deelrijen van de gebruiker op de taken van de lijst (ook in
 * de prullenbak), zijn meldrijen op die taken en hun subtaken, zijn naam op taken, en zijn lidmaatschap. De taken
 * zelf blijven bij de eigenaar.
 */
export function leaveListStmts(db: D1Database, listId: string, userId: string): D1PreparedStatement[] {
  const inList = 'SELECT id FROM tasks WHERE shared_list = ?1';
  return [
    db.prepare(`DELETE FROM reminder_sent WHERE user_id = ?2 AND (task_id IN (${inList}) OR task_id IN (SELECT id FROM tasks WHERE parent_id IN (${inList})))`).bind(listId, userId),
    db.prepare(`DELETE FROM task_watch WHERE user_id = ?2 AND task_id IN (${inList})`).bind(listId, userId),
    db.prepare('UPDATE tasks SET claimed_by = NULL, updated_at = ?3 WHERE shared_list = ?1 AND claimed_by = ?2').bind(listId, userId, now()),
    db.prepare(`DELETE FROM task_shares WHERE to_user = ?2 AND task_id IN (${inList})`).bind(listId, userId),
    db.prepare('DELETE FROM list_members WHERE list_id = ? AND user_id = ?').bind(listId, userId),
  ];
}

/**
 * Statements voor het verwijderen van de eigenaar van lijsten, vóór `deleteUserStmts`. Elke lijst gaat naar het
 * geaccepteerde lid met de vroegste `responded_at` (gelijk: kleinste `user_id`): zijn positie en pin worden die van
 * de taak, taken en subtaken worden van hem met zijn lijstnaam, zijn deelrijen verdwijnen, de andere deelrijen komen
 * van hem, en hij wordt eigenaar. Een lijst zonder geaccepteerde leden verdwijnt (de taken gaan mee met het
 * account). Elk statement kiest de erfgenaam zelf, in SQL, als de batch draait: wie intussen vertrok, erft niets.
 * Een vast aantal statements, hoeveel lijsten het ook zijn, want D1 telt elk statement van een batch als query.
 */
export function transferListsStmts(db: D1Database, userId: string): D1PreparedStatement[] {
  const owned = 'SELECT id FROM shared_lists WHERE owner_id = ?1';
  const heir = (list: string) =>
    `(SELECT h.user_id FROM list_members h WHERE h.list_id = ${list} AND h.status = 'accepted' AND h.user_id != ?1 ORDER BY h.responded_at, h.user_id LIMIT 1)`;
  const heirName = (list: string) => `(SELECT n.name FROM list_members n WHERE n.list_id = ${list} AND n.user_id = ${heir(list)})`;
  // De lijst van een taak of subtaak: een subtaak draagt hem niet zelf, haar ouder wel.
  const listOfTask = (id: string) => `(SELECT COALESCE(t.shared_list, p.shared_list) FROM tasks t LEFT JOIN tasks p ON p.id = t.parent_id WHERE t.id = ${id})`;
  const inList = `SELECT id FROM tasks WHERE shared_list IN (${owned})`;
  const heirShare = (col: string) => `(SELECT s.${col} FROM task_shares s WHERE s.task_id = tasks.id AND s.to_user = ${heir('tasks.shared_list')})`;
  const parentList = '(SELECT p.shared_list FROM tasks p WHERE p.id = tasks.parent_id)';
  const shareHeir = heir(listOfTask('task_shares.task_id'));
  const ts = now();
  return [
    db.prepare(
      `UPDATE tasks SET position = ${heirShare('position')}, pinned = ${heirShare('pinned')}, loc_notified = ${heirShare('loc_notified')} ` +
      `WHERE shared_list IN (${owned}) AND ${heirShare('id')} IS NOT NULL`,
    ).bind(userId),
    // Eerst de subtaken (de lijst lezen ze bij hun ouder), dan de hoofdtaken.
    db.prepare(
      `UPDATE tasks SET user_id = ${heir(parentList)}, list = ${heirName(parentList)}, updated_at = ?2 ` +
      `WHERE parent_id IN (${inList}) AND ${heir(parentList)} IS NOT NULL`,
    ).bind(userId, ts),
    db.prepare(
      `UPDATE tasks SET user_id = ${heir('tasks.shared_list')}, list = ${heirName('tasks.shared_list')}, updated_at = ?2 ` +
      `WHERE shared_list IN (${owned}) AND ${heir('tasks.shared_list')} IS NOT NULL`,
    ).bind(userId, ts),
    db.prepare(`DELETE FROM task_shares WHERE task_id IN (${inList}) AND to_user = ${shareHeir}`).bind(userId),
    db.prepare(`UPDATE task_shares SET from_user = ${shareHeir} WHERE task_id IN (${inList}) AND ${shareHeir} IS NOT NULL`).bind(userId),
    db.prepare(
      `DELETE FROM task_watch WHERE (task_id IN (${inList}) OR task_id IN (SELECT id FROM tasks WHERE parent_id IN (${inList}))) ` +
      `AND user_id = ${heir(listOfTask('task_watch.task_id'))}`,
    ).bind(userId),
    db.prepare(`UPDATE list_members SET role = 'owner' WHERE list_id IN (${owned}) AND user_id = ${heir('list_members.list_id')}`).bind(userId),
    db.prepare(`UPDATE shared_lists SET owner_id = ${heir('shared_lists.id')} WHERE owner_id = ?1 AND ${heir('shared_lists.id')} IS NOT NULL`).bind(userId),
    // Een lijst zonder erfgenaam gaat mee met het account (de taken blijven van de eigenaar).
    db.prepare('DELETE FROM shared_lists WHERE owner_id = ?').bind(userId),
  ];
}

/** Deelstatus per lijst waar je geaccepteerd lid van bent, met als sleutel jouw naam van de lijst. */
export async function listSharing(db: D1Database, userId: string, open = false): Promise<Map<string, ListShare>> {
  // Op een openbare Tick ziet de eigenaar openstaande uitnodigingen als e-mailadres, plus die aan adressen zonder
  // account (user_id `mail:<id>`); zo ziet hij niet welke adressen een account hebben (zie shareInfo).
  // Gekozen op naam (by_email = 0): dan de naam, niet het adres dat de eigenaar nooit typte.
  const userName = open ? "CASE WHEN m.status = 'pending' AND m.by_email = 1 THEN u.email ELSE u.name END" : 'u.name';
  const { results } = await db.prepare(
    'SELECT me.list_id, me.name AS list_name, me.role AS my_role, me.notify_done, l.owner_id, o.name AS owner_name, ' +
    `m.user_id, m.role, m.status, ${userName} AS user_name FROM list_members me JOIN shared_lists l ON l.id = me.list_id ` +
    'JOIN users o ON o.id = l.owner_id JOIN list_members m ON m.list_id = me.list_id JOIN users u ON u.id = m.user_id ' +
    "WHERE me.user_id = ? AND me.status = 'accepted' ORDER BY m.created_at, m.user_id",
  ).bind(userId).all<{
    list_id: string; list_name: string; my_role: string; notify_done: number; owner_id: string; owner_name: string;
    user_id: string; role: string; status: 'pending' | 'accepted'; user_name: string;
  }>();
  const out = new Map<string, ListShare>();
  for (const r of results) {
    let share = out.get(r.list_name);
    if (!share) {
      out.set(r.list_name, share = {
        id: r.list_id, mine: r.my_role === 'owner', owner: { id: r.owner_id, name: r.owner_name }, members: [], notify_done: !!r.notify_done,
      });
    }
    if (r.role === 'owner' || (r.status === 'pending' && !share.mine)) continue;
    const uid = open && r.status === 'pending' ? await pendingMemberId(r.list_id, r.user_id) : r.user_id;
    share.members.push({ user_id: uid, name: r.user_name, status: r.status });
  }
  if (open) {
    const { results: invites } = await db.prepare('SELECT id, email, list_id FROM email_invites WHERE from_user = ? AND list_id IS NOT NULL ' +
      'AND expires_at > ? ORDER BY created_at, id').bind(userId, new Date().toISOString()).all<{ id: string; email: string; list_id: string }>();
    for (const i of invites) {
      const share = [...out.values()].find((s) => s.id === i.list_id && s.mine);
      share?.members.push({ user_id: MAIL_PREFIX + i.id, name: i.email, status: 'pending' });
    }
  }
  return out;
}

/**
 * Afvinken of heropenen mag alleen wie de hoofdtaak (de taak zelf, of de ouder van een subtaak) op naam heeft, of
 * iedereen als niemand hem heeft. Anders 403 `err.claimed` met de naam van wie hem meeneemt.
 */
export async function assertMayTick(db: D1Database, t: TaskRow, userId: string): Promise<void> {
  const by = t.parent_id
    ? (await db.prepare('SELECT claimed_by FROM tasks WHERE id = ?').bind(t.parent_id).first<{ claimed_by: string | null }>())?.claimed_by
    : t.claimed_by;
  if (by && by !== userId) throw new HttpError(403, 'err.claimed', { name: await nameOf(db, by) });
}

/** De naam van een gebruiker voor een foutmelding; een verdwenen account heeft er geen. */
export async function nameOf(db: D1Database, userId: string): Promise<string> {
  return (await db.prepare('SELECT name FROM users WHERE id = ?').bind(userId).first<{ name: string }>())?.name ?? '?';
}

/**
 * Push "{name} heeft dit afgevinkt ✓" bij een hoofdtaak in een gedeelde lijst: naar de geaccepteerde leden (de
 * eigenaar ook) die meldingen bij afvinken voor de hele lijst aan hebben, of alleen voor deze taak; nooit naar wie
 * hem afvinkte. Standaard krijgt niemand iets.
 */
export async function notifyListDone(env: Env, task: TaskRow, actorId: string, actorName: string, defaultLocale: 'en' | 'nl', send: Sender = sendToAll): Promise<void> {
  if (task.parent_id || !task.shared_list) return;
  const { results } = await env.DB.prepare(
    "SELECT m.user_id FROM list_members m WHERE m.list_id = ?1 AND m.status = 'accepted' AND m.user_id != ?3 " +
    'AND (m.notify_done = 1 OR EXISTS (SELECT 1 FROM task_watch w WHERE w.task_id = ?2 AND w.user_id = m.user_id))',
  ).bind(task.shared_list, task.id, actorId).all<{ user_id: string }>();
  for (const { user_id } of results) {
    await notifyUser(env, user_id, (locale) => ({
      title: translate(locale, 'share.push_done', { name: actorName }), body: task.title, url: `/?task=${task.id}`, tag: `share-${task.id}`, actions: [],
    }), defaultLocale, send);
  }
}

async function readBody(c: Context<AppEnv>): Promise<Record<string, unknown>> {
  return c.req.json<Record<string, unknown>>().catch(() => { throw new HttpError(400, 'err.invalid_json'); });
}

/** Lijst `name` delen met `to`/`to_user`. De eerste keer wordt de lijst een gedeelde lijst, met al je hoofdtaken erin. */
sharedListsApi.post('/', async (c) => {
  const b = await readBody(c);
  if (b.mode !== undefined && b.mode !== 'shared') throw new HttpError(400, 'err.list_mode');
  const given = String(b.name ?? '');
  if (!given.trim()) throw new HttpError(400, 'err.required', { field: 'name' });
  if (given === 'Inbox') throw new HttpError(400, 'err.inbox_share');
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const name = await listByIdOrName(db, userId, given, b.id);
  if (name === 'Inbox') throw new HttpError(400, 'err.inbox_share');
  const list = await listOf(db, userId, name);
  if (list && list.role !== 'owner') throw new HttpError(403, 'err.shared_list_owner_only');
  if (!list && !(await listNames(db, userId)).has(name)) throw new HttpError(404, 'err.list_unknown');
  let to: OpenRecipient;
  if (openSignup(c.env)) {
    to = await resolveOpenRecipient(c.env, c.get('user'), b);
    if (!('userId' in to && to.userId === userId)) await assertMayShareWith(c.env, c.get('user'), to);
  }
  else to = { userId: await recipientOf(db, b) };
  if ('userId' in to && to.userId === userId) throw new HttpError(400, 'err.share_self');
  const ts = now();
  const listId = list?.id ?? crypto.randomUUID();
  const stmts: D1PreparedStatement[] = [];
  if (!list) {
    stmts.push(
      db.prepare("INSERT INTO shared_lists (id, owner_id, mode, created_at) VALUES (?, ?, 'shared', ?)").bind(listId, userId, ts),
      db.prepare("INSERT INTO list_members (list_id, user_id, role, status, name, created_at, responded_at) VALUES (?, ?, 'owner', 'accepted', ?, ?, ?)")
        .bind(listId, userId, name, ts, ts),
      // Open én afgevinkt; subtaken volgen hun hoofdtaak. Wat al per taak gedeeld was, houdt die deelnemers.
      db.prepare('UPDATE tasks SET shared_list = ?, updated_at = ? WHERE user_id = ? AND list = ? AND parent_id IS NULL AND deleted_at IS NULL')
        .bind(listId, ts, userId, name),
    );
  }
  if ('email' in to) {
    // Openbare Tick, adres zonder bevestigd account: de lijst wordt toch gedeeld (anders ziet de deler het verschil).
    if (stmts.length) await db.batch(stmts);
    const inv = await addEmailInvite(db, userId, to.email, { kind: 'list', listId });
    await afterEmailInvite(c, inv.id, to.email, to.silent);
    return c.json({ id: listId, list_id: listId, status: 'pending' }, 201);
  }
  const toUser = to.userId;
  const byEmail = typeof b.to_user === 'string' && b.to_user ? 0 : 1; // gekozen op naam of een getypt adres (listSharing)
  stmts.push(db.prepare("INSERT INTO list_members (list_id, user_id, role, status, name, created_at, by_email) VALUES (?, ?, 'member', 'pending', ?, ?, ?) " +
    'ON CONFLICT (list_id, user_id) DO NOTHING').bind(listId, toUser, name, ts, byEmail));
  const res = await db.batch(stmts);
  if (!res.at(-1)!.meta.changes) throw new HttpError(409, 'err.list_member_exists');
  const fromName = c.get('user').name;
  await inBackground(c, notifyUser(c.env, toUser, (locale) => ({
    title: translate(locale, 'slist.push_invite', { name: fromName, list: name }), body: '',
    url: `/?listInvite=${listId}`, listInviteId: listId, tag: `slist-${listId}`,
    actions: [{ action: 'accept', title: translate(locale, 'push.accept') }, { action: 'decline', title: translate(locale, 'push.decline') }],
  }), c.get('install').defaultLocale, listPush.send), 'lijstuitnodiging');
  return c.json({ id: listId, list_id: listId, status: 'pending' }, 201);
});

/** Je openstaande uitnodigingen, met het aantal open taken (meer zie je pas na accepteren). */
sharedListsApi.get('/incoming', async (c) => {
  const { results } = await c.env.DB.prepare(
    'SELECT m.list_id AS id, m.name, o.name AS from_name, (SELECT count(*) FROM tasks t WHERE t.shared_list = m.list_id ' +
    'AND t.parent_id IS NULL AND t.done = 0 AND t.deleted_at IS NULL) AS open FROM list_members m JOIN shared_lists l ON l.id = m.list_id ' +
    "JOIN users o ON o.id = l.owner_id WHERE m.user_id = ? AND m.status = 'pending' ORDER BY m.created_at DESC",
  ).bind(c.get('auth').userId).all<{ id: string; name: string; from_name: string; open: number }>();
  return c.json(results.map((r) => ({ id: r.id, name: r.name, from: { name: r.from_name }, open: r.open })));
});

/**
 * Accepteren: je lidmaatschap krijgt een naam die je nog niet hebt, en elke hoofdtaak van de lijst een deelrij,
 * bovenaan in jouw volgorde en in die van de eigenaar. De deelrijen lezen de taken in dezelfde batch, zodat er geen
 * taak tussendoor valt; een taak die al per taak met je gedeeld was, komt ook in de lijst, en een openstaande
 * uitnodiging per taak wordt een deelname in de lijst.
 */
sharedListsApi.post('/:id/accept', async (c) => {
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const listId = c.req.param('id');
  const m = await db.prepare('SELECT m.name, o.name AS owner_name FROM list_members m JOIN shared_lists l ON l.id = m.list_id ' +
    "JOIN users o ON o.id = l.owner_id WHERE m.list_id = ? AND m.user_id = ? AND m.status = 'pending'").bind(listId, userId)
    .first<{ name: string; owner_name: string }>();
  if (!m) throw new HttpError(404, 'err.not_found');
  const taken = await listNames(db, userId);
  let name = m.name;
  if (taken.has(name)) {
    const base = `${m.name} (${m.owner_name})`;
    name = base;
    for (let i = 2; taken.has(name); i++) name = `${base} ${i}`;
  }
  const top = (await topMin(db, userId)) ?? 0;
  const ts = now();
  const [res] = await db.batch([
    db.prepare("UPDATE list_members SET status = 'accepted', name = ?, responded_at = ? WHERE list_id = ? AND user_id = ? AND status = 'pending'")
      .bind(name, ts, listId, userId),
    db.prepare(
      'INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, list, position, created_at, responded_at) ' +
      "SELECT lower(hex(randomblob(16))), id, user_id, ?2, 'shared', 'accepted', ?3, ?4 - (n - rn + 1) * ?5, ?6, ?6 FROM (" +
      'SELECT id, user_id, row_number() OVER (ORDER BY position, id) AS rn, count(*) OVER () AS n FROM tasks ' +
      'WHERE shared_list = ?1 AND parent_id IS NULL AND deleted_at IS NULL) ' +
      "WHERE EXISTS (SELECT 1 FROM list_members WHERE list_id = ?1 AND user_id = ?2 AND status = 'accepted') " +
      // Een openstaande uitnodiging per taak (gedeeld of kopie) wordt een gewone deelname in de lijst, en een al
      // geaccepteerde deelname komt in de lijst: met de lijstnaam en positie van dit lid, zoals elke andere taak.
      "ON CONFLICT (task_id, to_user) DO UPDATE SET mode = 'shared', status = 'accepted', list = excluded.list, position = excluded.position, " +
      'responded_at = excluded.responded_at',
    ).bind(listId, userId, name, top, STEP, ts),
    // De naam is vrij, maar kan nog een id hebben van een eigen lijst die leegliep en verdween. Die id mag niet ineens
    // deze gedeelde lijst aanwijzen: een wachtende privétaak met die id kwam dan bij anderen terecht (src/listref.ts).
    db.prepare('DELETE FROM list_ids WHERE user_id = ? AND name = ?').bind(userId, name),
  ]);
  if (!res.meta.changes) throw new HttpError(404, 'err.not_found'); // intussen geweigerd of ingetrokken
  return c.json({ ok: true, name });
});

sharedListsApi.post('/:id/decline', async (c) => {
  const res = await c.env.DB.prepare("DELETE FROM list_members WHERE list_id = ? AND user_id = ? AND status = 'pending'")
    .bind(c.req.param('id'), c.get('auth').userId).run();
  if (!res.meta.changes) throw new HttpError(404, 'err.not_found');
  return c.json({ ok: true });
});

/** Vertrekken (jezelf, niet de eigenaar), of iemand eruit halen of een uitnodiging intrekken (alleen de eigenaar). */
sharedListsApi.delete('/:id/members/:userId', async (c) => {
  const db = c.env.DB;
  const me = c.get('auth').userId;
  const listId = c.req.param('id');
  const target = c.req.param('userId');
  const member = (uid: string) => db.prepare('SELECT role, status, name FROM list_members WHERE list_id = ? AND user_id = ?')
    .bind(listId, uid).first<{ role: string; status: string; name: string }>();
  const mine = await member(me);
  if (!mine) throw new HttpError(404, 'err.not_found');
  let theirs = mine;
  if (target.startsWith(MAIL_PREFIX)) {
    // Openbare Tick: een uitnodiging aan een adres, of een openstaand lid onder zijn ondoorzichtige id. Alleen de eigenaar.
    if (mine.role !== 'owner') throw new HttpError(404, 'err.not_found');
    if (await revokeEmailInvite(db, me, target.slice(MAIL_PREFIX.length), { kind: 'list', listId })) return c.json({ ok: true });
    const { results: pending } = await db.prepare("SELECT user_id FROM list_members WHERE list_id = ? AND status = 'pending'").bind(listId).all<{ user_id: string }>();
    let real: string | null = null;
    for (const p of pending) if ((await pendingMemberId(listId, p.user_id)) === target) real = p.user_id;
    if (!real) throw new HttpError(404, 'err.not_found');
    await db.batch(leaveListStmts(db, listId, real));
    return c.json({ ok: true });
  }
  if (target === me) {
    if (mine.role === 'owner') throw new HttpError(400, 'err.shared_list_owner_leave');
  } else {
    if (mine.role !== 'owner') throw new HttpError(404, 'err.not_found');
    const m = await member(target);
    if (!m) throw new HttpError(404, 'err.not_found');
    theirs = m;
  }
  await db.batch(leaveListStmts(db, listId, target));
  if (target !== me && theirs.status === 'accepted') {
    const fromName = c.get('user').name;
    await inBackground(c, notifyUser(c.env, target, (locale) => ({
      title: translate(locale, 'slist.push_removed', { name: fromName, list: theirs.name }), body: '', url: '/', tag: `slist-${listId}`, actions: [],
    }), c.get('install').defaultLocale, listPush.send), 'uit lijst gehaald');
  }
  return c.json({ ok: true });
});

/** Je eigen keuze voor meldingen bij afvinken in deze lijst. */
sharedListsApi.patch('/:id/me', async (c) => {
  const b = await readBody(c);
  if (typeof b.notify_done !== 'boolean') throw new HttpError(400, 'err.must_be_bool', { field: 'notify_done' });
  const res = await c.env.DB.prepare("UPDATE list_members SET notify_done = ? WHERE list_id = ? AND user_id = ? AND status = 'accepted'")
    .bind(b.notify_done ? 1 : 0, c.req.param('id'), c.get('auth').userId).run();
  if (!res.meta.changes) throw new HttpError(404, 'err.not_found');
  return c.json({ ok: true });
});
