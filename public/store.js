import { Offline, loginHeld, request } from './api.js';
import * as db from './db.js';
import { t as tr } from './i18n.js'; // tr: t is hier meestal een taak
import { zonedParts, zonedToUtc, getDefaultTime, nextOccurrence, normalizeRule, withZone } from './repeat.js';
import { applyListOp, findList, mergeLists, normName } from './lists.js';
import { PUSH_OFF_KEY, PUSH_ON_KEY, closeStaleNotes } from './push.js';
import { staleTasks } from './review.js';
import { uuid } from './uuid.js';

const STEP = 1_000_000;
export const UNDO_MS = 5000;
const REPEAT_UNDO_MS = 15 * 60_000; // zo lang kan een doorgeschoven herhaling nog terug (zoals op de server)

// Oude stand van een doorgeschoven herhalende taak, alleen in het geheugen: id -> { next, at, remind_at, notified, location_notified, kids, ms, action }.
// Een ongedaan maken neemt zijn stand zelf mee in de outbox (`op.step`, zie enqueue).
const undoRepeat = new Map();

// Net afgevinkte taken (justDone): blijven even zichtbaar (onderin de lijst, met Annuleren) zodat je ze kunt terugzetten.
export const state = {
  open: [], done: [], showDone: false, doneLoading: false, list: null, selected: null, justDone: new Map(), query: '',
  // Afgeronde treffers bij zoeken buiten Afgerond (de server zoekt): { q, tasks } voor de zoekterm q, of null.
  // Zoeken buiten Afgerond: de afgeronde treffers van de server voor zoekterm `q` in lijst `list` ('' = alle lijsten).
  // status: 'loading' (nog geen antwoord), 'ok', 'error' (server faalde) of 'offline'; `more`: er is nog een pagina;
  // `page`: 'more' als de laatste (mislukte) poging de volgende pagina was. Zie searchDone.
  doneHits: /** @type {{ q: string, list: string, status: 'loading' | 'ok' | 'error' | 'offline', tasks: any[], more: boolean, page?: 'first' | 'more' } | null} */ (null),
  // Prullenbak: alleen online opgehaald (null = nog niet geladen of offline).
  showTrash: false, trash: /** @type {any[] | null} */ (null),
  // Het scherm Vandaag (Q-41, today.js): de taken voor vandaag uit alle lijsten. `list` blijft staan: terug gaat daarheen.
  showToday: false,
  // Eerste gebruik (Q-81): 'unknown' tot een geslaagde laadronde, dan 'beginner' (nog nooit een taak) of 'known'.
  // tipOpenTask: na de allereerste taak één keer de tip dat je hem kunt openen.
  firstUse: /** @type {'unknown' | 'checking' | 'beginner' | 'known'} */ ('unknown'), tipOpenTask: false,
  // Openstaande uitnodigingen om een taak te delen (alleen online opgehaald).
  invites: /** @type {any[]} */ ([]),
  // Afgevinkte hoofdtaken in je gedeelde lijsten (van iedereen, met jouw lijstnaam), nieuwste eerst; ook offline uit de cache.
  sharedDone: /** @type {any[]} */ ([]),
  // Openstaande uitnodigingen voor een gedeelde lijst (alleen online opgehaald).
  listInvites: /** @type {any[]} */ ([]),
  serverLists: [], extraLists: /** @type {string[]} */ ([]), offline: false, pending: 0,
};

const listeners = { change: [], error: [], reminder: [], lists: [] };
export const on = (event, fn) => listeners[event].push(fn);
const changed = () => listeners.change.forEach((fn) => fn());
const report = (msg) => listeners.error.forEach((fn) => fn(msg));

// De ingelogde gebruiker (init zet hem uit CONFIG): voor claimed_by en done_by bij lokale wijzigingen.
let me = { id: /** @type {string | null} */ (null), name: /** @type {string | null} */ (null) };
const meRef = () => ({ id: me.id, name: me.name });
// Op naam van een ander (de taak zelf of haar ouder): dan vinkt alleen die hem af of heropent hem.
export const claimedByOther = (t) => {
  const by = t.claimed_by ?? (t.parent_id ? find(t.parent_id)?.claimed_by : null);
  return !!by && by.id !== me.id;
};
// In een gedeelde lijst: shared_list staat op de hoofdtaak, een subtaak hoort bij die van haar ouder.
const inSharedList = (t) => !!(t.shared_list ?? (t.parent_id ? find(t.parent_id)?.shared_list : null));

// Ook sharedDone: een taak die een ander in een gedeelde lijst afvinkte, staat alleen daar (heropenen vanuit het blok Afgevinkt).
const find = (id) => (index ? index.byId.get(id)
  : state.open.find((t) => t.id === id) ?? state.done.find((t) => t.id === id) ?? state.sharedDone.find((t) => t.id === id));

/**
 * Opzoektabellen voor de duur van één render (zie indexed): taak op id, open subtaken per hoofdtaak en de lijsten. Zonder
 * zoekt elke rij opnieuw door alle taken; bij 1.000 taken is dat zo'n miljoen stappen per render. Alleen geldig zolang
 * er niets aan de taken verandert, dus alleen rond code die niets wijzigt (render).
 * @type {{ byId: Map<string, any>, kids: Map<string, any[]>, lists: ReturnType<typeof mergeLists> | null } | null}
 */
let index = null;

/** Draait `fn` met de opzoektabellen; een geneste aanroep gebruikt die van de buitenste. */
export function indexed(fn) {
  if (index) return fn();
  const byId = new Map();
  // Dezelfde voorrang als find: open, dan Afgerond, dan sharedDone; binnen een array de eerste.
  for (const arr of [state.open, state.done, state.sharedDone]) for (const t of arr) if (!byId.has(t.id)) byId.set(t.id, t);
  const kids = new Map();
  for (const t of state.open) if (t.parent_id) (kids.get(t.parent_id) ?? kids.set(t.parent_id, []).get(t.parent_id)).push(t);
  index = { byId, kids, lists: null };
  try { return fn(); } finally { index = null; }
}

/** De open subtaken (in state.open) van hoofdtaak `id`, in de volgorde van state.open. */
export const openKids = (id) => (index ? index.kids.get(id) ?? [] : state.open.filter((k) => k.parent_id === id));

/** Een taak op id (open, Afgerond of sharedDone), of undefined. */
export const taskById = (id) => find(id);

const mergedLists = () => mergeLists(state.serverLists, state.open.concat(state.done), state.extraLists);
export const lists = () => (index ? (index.lists ??= mergedLists()) : mergedLists());
export const listNames = () => lists().map((l) => l.name);
/** De `shared` van lijst `name` (eigenaar, leden, meldingen), of null voor een gewone lijst. */
export const sharedOf = (name) => lists().find((l) => l.name === name)?.shared ?? null;

// Ids van lijsten die hier gemaakt zijn en die de server nog niet teruggaf: naam -> id (zie createList).
const ownIds = new Map();
/** De vaste id van lijst `name`, of undefined (Inbox heeft hem niet nodig; een oude server geeft er geen). */
const listIdOf = (name) => (name === 'Inbox' ? undefined : state.serverLists.find((l) => l.name === name)?.id ?? ownIds.get(name));

const listsById = () => new Map(state.serverLists.filter((l) => l.id).map((l) => [l.id, l.name]));
/** Lijsten (id -> naam) die de server niet meer noemt, maar waar hier nog open taken in staan: de volgende ronde beslist. */
let unsure = new Map();

/**
 * Na nieuwe lijsten van de server: wat elders een andere naam kreeg, heet hier overal zo; is de lijst op het scherm elders
 * verwijderd, dan wordt het Alle. Anders blijft de oude naam staan, en maakt een taak die je daar typt de lijst opnieuw.
 * De id beslist (die houdt een lijst bij hernoemen). Wie zelf een lijstnaam bewaart, luistert naar 'lists' en krijgt een
 * functie: oude naam -> naam van nu, of null als de lijst weg is.
 * @param {Map<string, string>} before de lijsten van vlak ervoor (listsById)
 */
function followLists(before) {
  const now = listsById();
  if (!now.size) return; // een server zonder ids: een ontbrekende naam zegt dan niets
  const server = new Set(state.serverLists.map((l) => l.name));
  // Niet state.done: Afgerond wordt niet elke ronde opgehaald en kan oude namen hebben.
  const names = new Set([...server, ...state.extraLists, ...state.open.map((t) => t.list)]);
  const moves = new Map();
  const later = new Map();
  for (const [id, was] of new Map([...unsure, ...before])) {
    const name = now.get(id);
    if (name === was) continue;
    if (name) moves.set(was, name);
    else if (!names.has(was)) moves.set(was, null);
    else if (!server.has(was)) later.set(id, was);
  }
  unsure = later;
  if (!moves.size) return;
  // Taken van vóór deze ronde. Heet er nu een andere lijst zo, dan kan de taak daarvan zijn: die blijft.
  for (const t of [...state.open, ...state.done, ...state.sharedDone]) {
    if (moves.has(t.list) && !server.has(t.list)) t.list = moves.get(t.list) ?? 'Inbox';
  }
  const nameNow = (name) => (moves.has(name) ? moves.get(name) : name);
  state.list = nameNow(state.list);
  listeners.lists.forEach((fn) => fn(nameNow));
}
/** Een eigen id voor een nieuwe lijst, in de vorm die de server gebruikt. */
const newListId = () => uuid().replaceAll('-', '').slice(-12);

/**
 * De namen van iedereen met wie `userId` iets deelt (gedeelde lijsten en taken, ook openstaande uitnodigingen), uit wat
 * hier al staat. Een kopie telt niet: die geeft geen toegang.
 */
export function sharedPeople(userId) {
  const people = new Map();
  const add = (id, name) => { if (id !== userId) people.set(id, name); };
  for (const s of [...state.serverLists.map((l) => l.shared), ...state.open.concat(state.done, state.sharedDone).map((x) => x.share)]) {
    if (!s) continue;
    if (s.owner) add(s.owner.id, s.owner.name);
    for (const m of s.members ?? []) add(m.user_id, m.name);
  }
  return [...people.values()].sort((a, b) => String(a).localeCompare(String(b), undefined, { sensitivity: 'base' }));
}

/**
 * Afgevinkte hoofdtaken in lijst `name`: van de server (state.sharedDone, ook die van anderen), uit Afgerond en lokaal
 * afgevinkt (behalve wat nog even in justDone staat). Een lokaal bekende taak wint van de serverkopie (die loopt achter),
 * dus een lokaal heropende taak valt weg. Nieuwste done_at eerst.
 */
export function doneInList(name) {
  const byId = new Map();
  for (const t of [...state.sharedDone, ...state.done, ...state.open]) byId.set(t.id, t);
  return [...byId.values()]
    .filter((t) => t.done && !t.parent_id && t.list === name && !state.justDone.has(t.id))
    .sort((a, b) => String(b.done_at ?? '').localeCompare(String(a.done_at ?? '')));
}

/**
 * Een nieuwe lijst staat meteen lokaal (extraLists) en gaat via de outbox naar de server, die hem ook leeg bewaart.
 * Een bestaande schrijfwijze wint.
 */
export function createList(name) {
  const known = findList(listNames(), name);
  if (known) return known;
  const fresh = normName(name);
  // Met een eigen id: ook wat hierna offline in deze lijst komt, zegt zo welke lijst het bedoelt.
  mutate({ type: 'list-create', name: fresh, listId: newListId() });
  return fresh;
}

// ---------- wijzigingen ----------
// Elke wijziging is een op: { type: 'create' | 'update' | 'delete', ... }. Die passen we meteen lokaal toe
// (optimistisch), zetten we in de outbox en spelen we op volgorde af zodra de server bereikbaar is.

/** De start van een ritme zonder reminder: vandaag op de standaardtijd (zoals todayDefaultIso op de server). */
function defaultStart() {
  const p = zonedParts(Date.now());
  return new Date(zonedToUtc(p.y, p.m, p.d, getDefaultTime().h, getDefaultTime().mi)).toISOString();
}

/**
 * Een ritme zonder reminder krijgt zijn start hier en stuurt hem mee: komt de wijziging pas later aan (offline), dan zou
 * de server anders bij de dag van aankomst beginnen, en wordt "elke week" een andere weekdag dan hier te zien was.
 * Niet bij de taak van een ander: daar neemt de server diens standaardtijd en zone, en die zijn hier niet bekend.
 */
const withStart = (body, t) => (typeof body.repeat === 'string' && body.repeat.trim() && !t?.remind_at && body.remind_at === undefined
  && (!t?.user_id || t.user_id === me.id) ? { ...body, remind_at: defaultStart() } : body);

/** Zet een ritme lokaal zoals de server het doet: de eerste keer vanaf `remindAt` (of vandaag op de standaardtijd). */
function applyRepeat(t, repeat, remindAt) {
  try {
    const rule = normalizeRule(repeat);
    const start = remindAt ?? defaultStart();
    // De taak van een ander herhaalt in diens zone (repeat.zone); een eigen taak heeft dat veld niet.
    const zone = t.repeat?.zone;
    const at = withZone(zone, () => nextOccurrence(rule, start, Date.now() - 1));
    if (at === null) throw new Error('einddatum voorbij');
    t.repeat = { rule, start, at, ...(zone ? { zone } : {}) };
    t.remind_at = at;
    t.notified = false;
  } catch { /* ongeldig ritme: de server weigert het en load() zet de stand recht */ }
}

/**
 * De stand waar ongedaan maken `op` naar terug gaat, of undefined. Alleen de stap van die afvinkactie (undo), of zonder
 * undo de huidige keer: een oud ongedaan maken draait een nieuwere stap niet terug.
 */
function stepBack(op) {
  if (op.type !== 'update' || op.body.done !== false) return undefined;
  const t = find(op.id);
  if (!t || t.done || !t.repeat) return undefined;
  const { undo, occurrence } = op.body;
  const prev = undoRepeat.get(t.id);
  return (undo !== undefined ? prev?.action === undo : occurrence === undefined || occurrence === t.repeat.at) ? prev : undefined;
}

/**
 * Past een wijziging toe op de lokale taken. Een wachtende wijziging komt zo op elke lijst die van de server binnenkomt,
 * dus dit mag niet steunen op iets wat na de eerste keer weg is.
 */
function applyLocal(op) {
  if (op.type === 'reviewed') {
    const t = find(op.id);
    if (t) t.reviewed_at = op.at;
    return;
  }
  if (op.type === 'create') {
    if (find(op.task.id)) return;
    const t = { ...op.task };
    if (typeof op.body.repeat === 'string') applyRepeat(t, op.body.repeat, t.remind_at);
    state.open.push(t);
    return;
  }
  if (op.type === 'delete') {
    const gone = (t) => t.id === op.id || t.parent_id === op.id;
    state.open = state.open.filter((t) => !gone(t));
    state.done = state.done.filter((t) => !gone(t));
    state.sharedDone = state.sharedDone.filter((t) => !gone(t));
    return;
  }
  if (op.type === 'list-create') {
    // Tot de server hem in /api/lists teruggeeft (of na herladen offline, uit de outbox); dubbel bekend is geen probleem.
    if (!state.extraLists.includes(op.name)) state.extraLists.push(op.name);
    if (op.listId) ownIds.set(op.name, op.listId);
    return;
  }
  if (op.type === 'list-rename' || op.type === 'list-delete') {
    state.open = applyListOp(state.open, op);
    state.done = applyListOp(state.done, op);
    state.sharedDone = applyListOp(state.sharedDone, op);
    const from = op.type === 'list-rename' ? op.from : op.name;
    const to = op.type === 'list-rename' ? op.to : 'Inbox';
    if (state.list === from) state.list = to; // na verwijderen ga je naar Inbox, ook als de taken mee zijn
    // Een lijst blijft bij hernoemen bestaan onder de nieuwe naam, ook als hij (nog) leeg is: nieuw en nog niet van de
    // server terug, of een lege lijst die de server bewaart (die staat alleen in serverLists).
    const wasExtra = state.extraLists.includes(from) || state.serverLists.some((l) => l.name === from);
    state.extraLists = state.extraLists.filter((n) => n !== from);
    if (wasExtra && op.type === 'list-rename' && !state.extraLists.includes(to)) state.extraLists.push(to);
    if (op.type === 'list-rename' && ownIds.has(from) && !listIdOf(to)) ownIds.set(to, ownIds.get(from));
    ownIds.delete(from);
    // Hernoemen houdt de id (zoals de server doet), behalve bij samenvoegen: dan houdt de bestaande lijst de zijne.
    const kept = state.serverLists.find((l) => l.name === from);
    state.serverLists = state.serverLists.filter((l) => l.name !== from);
    if (kept?.id && op.type === 'list-rename' && !state.serverLists.some((l) => l.name === to)) state.serverLists.push({ ...kept, name: to });
    return;
  }
  const t = find(op.id);
  if (!t) return;
  // `at` (moment van de tik) is alleen voor de server; lokaal telt op.at.
  const { done, occurrence, claimed, action, undo: _undo, at: _tickAt, ...fields } = op.body;
  const { repeat, ...plain } = fields;
  Object.assign(t, plain);
  if (claimed !== undefined) t.claimed_by = claimed ? meRef() : null;
  if ('remind_at' in fields) t.notified = false;
  if ('parent_id' in fields && fields.parent_id !== null) t.repeat = null;
  if ('remind_at' in fields || 'repeat' in fields) undoRepeat.delete(t.id); // een nieuwe tijd of ritme: niets meer om terug te draaien
  if (repeat === null || fields.remind_at === null) t.repeat = null; // zonder reminder bestaat geen ritme (ook niet als er een regel meekomt)
  else if (typeof repeat === 'string') applyRepeat(t, repeat, fields.remind_at ?? t.remind_at);
  if ('location' in fields) t.location_notified = false;
  if ('list' in fields) for (const x of state.open) if (x.parent_id === t.id) x.list = fields.list;
  // Subtaak met de keer van haar herhalende parent (zoals de server): hoort de tik bij een andere keer (de parent is
  // intussen elders afgevinkt), dan niets.
  if (done !== undefined && occurrence !== undefined && t.parent_id) {
    const p = find(t.parent_id);
    if (p?.repeat && Date.parse(p.repeat.at) !== Date.parse(occurrence)) return;
  }
  // Herhalende taak: schuift door naar de volgende keer en blijft open (alleen als dit de verwachte keer is).
  // Na de einddatum is er geen volgende keer en rondt afvinken de taak gewoon af.
  const rolling = done === true && !t.done && t.repeat && !t.parent_id;
  if (rolling && occurrence !== undefined && occurrence !== t.repeat.at) return;
  const now = Date.parse(op.at);
  const next = rolling ? withZone(t.repeat.zone, () => nextOccurrence(t.repeat.rule, t.repeat.start, Math.max(now, Date.parse(t.repeat.at)))) : null;
  if (rolling && next !== null) {
    const kids = [...state.open, ...state.done].filter((x) => x.parent_id === t.id && x.done);
    // Elke stap overschrijft de stand: ongedaan maken draait de laatste stap terug (zoals op de server).
    undoRepeat.set(t.id, {
      next, at: t.repeat.at, remind_at: t.remind_at, notified: t.notified, location_notified: t.location_notified,
      kids: kids.map((x) => ({ id: x.id, done_at: x.done_at, done_by: x.done_by })), ms: now, action,
    });
    t.remind_at = next;
    t.repeat = { ...t.repeat, at: next };
    t.notified = false;
    if (t.location) t.location_notified = false;
    for (const x of kids) {
      x.done = false;
      x.done_at = null;
      if ('done_by' in x) x.done_by = null;
      if (!state.open.includes(x)) state.open.push(x);
    }
    state.done = state.done.filter((x) => x.done);
  } else if (done === false && !t.done && t.repeat) {
    // Wat het ongedaan maken zelf meenam, telt ook als er hier al een nieuwere stap is of geen (meer) bekend is.
    const known = stepBack(op);
    if (known) undoRepeat.delete(t.id);
    const prev = known ?? op.step;
    if (prev && prev.next === t.repeat.at && Date.parse(op.at) - prev.ms < REPEAT_UNDO_MS) {
      t.remind_at = prev.remind_at;
      t.repeat = { ...t.repeat, at: prev.at };
      t.notified = prev.notified;
      t.location_notified = prev.location_notified;
      for (const k of prev.kids) {
        const x = find(k.id);
        if (x) { x.done = true; x.done_at = k.done_at; if (k.done_by !== undefined) x.done_by = k.done_by; }
      }
    }
  } else if (done === true && !t.done) {
    // Net als de server: open subtaken gaan mee, met hetzelfde done_at.
    const by = inSharedList(t) ? meRef() : null; // zoals de server: wie afvinkt, staat erbij
    for (const x of [t, ...state.open.filter((x) => x.parent_id === t.id && !x.done)]) {
      x.done = true;
      x.done_at = op.at;
      if (by) x.done_by = by;
    }
  } else if (done === false && t.done) {
    // Heropenen zet precies die subtaken terug, en een heropende subtaak opent ook haar parent.
    const kids = [...state.open, ...state.done].filter((x) => x.parent_id === t.id && x.done && x.done_at === t.done_at);
    const parent = t.parent_id ? find(t.parent_id) : null;
    for (const x of [t, ...kids, ...(parent?.done ? [parent] : [])]) {
      x.done = false;
      x.done_at = null;
      if ('done_by' in x) x.done_by = null;
      if (!state.open.includes(x)) state.open.push(x);
    }
    state.done = state.done.filter((x) => x.done);
    state.sharedDone = state.sharedDone.filter((x) => x.done);
  }
}

/**
 * De lijst waar een wijziging over gaat, voor de vaste id erbij (`op.listId`, zie enqueue): een naam kan op de server van
 * een andere, gedeelde lijst zijn geworden voordat de wijziging daar aankomt. Null als er geen lijst in zit.
 */
function listNamed(op) {
  if (op.type === 'create') return op.body.parent_id ? null : op.body.list ?? null;
  if (op.type === 'update') return op.body.list ?? null;
  if (op.type === 'list-rename') return op.from;
  return op.type === 'list-delete' ? op.name : null;
}

export function toHttp(op) {
  // `listId` ontbreekt bij een wijziging van vóór deze versie en bij een lijst zonder bekende id: dan telt de naam.
  const id = op.listId ? { id: op.listId } : {};
  const listId = op.listId ? { list_id: op.listId } : {};
  if (op.type === 'create') return ['POST', '/api/tasks', { ...op.body, ...listId }];
  if (op.type === 'delete') return ['DELETE', `/api/tasks/${op.id}`];
  if (op.type === 'reviewed') return ['POST', `/api/tasks/${op.id}/reviewed`, {}];
  if (op.type === 'list-create') return ['POST', '/api/lists', { name: op.name, ...id }];
  if (op.type === 'list-rename') return ['POST', '/api/lists/rename', { from: op.from, to: op.to, ...id }];
  if (op.type === 'list-delete') return ['POST', '/api/lists/delete', { name: op.name, tasks: op.tasks, ...id }];
  // `at`: wanneer de wijziging hier gemaakt werd. Komt hij pas later aan (offline), dan slaat de server de velden over
  // die elders na dat moment veranderden: de nieuwste wint (src/fieldtime.ts). Een afvinktik heeft zijn eigen `at`.
  const body = { ...op.body, ...listId };
  return ['PATCH', `/api/tasks/${op.id}`, op.at ? { ...body, at: op.body.at ?? op.at } : body];
}

async function mutate(op) {
  await track(enqueue(op));
  // Een eigen wijziging die een herinnering op tijd of plek zet: de balk "Zet meldingen aan" (pushnudge.js) kijkt mee.
  if ((op.type === 'create' || op.type === 'update') && (op.body.remind_at || op.body.location)) {
    const place = !!op.body.location;
    listeners.reminder.forEach((fn) => fn({ place }));
  }
  // aiduration: de server schat de duur van een nieuwe of hernoemde taak op de achtergrond; even later de taken ophalen.
  if (estimating && (op.type === 'create' || (op.type === 'update' && ('title' in op.body || op.body.duration_min === null)))) {
    clearTimeout(estimateTimer);
    estimateTimer = setTimeout(() => load({ tasks: true, lists: false, sharedDone: false, invites: false }), ESTIMATE_WAIT_MS);
  }
  return load(partsFor(op));
}

/** aiduration: zo lang na een nieuwe of hernoemde taak de schatting ophalen (de AI doet er een paar seconden over). */
const ESTIMATE_WAIT_MS = 6000;
/** @type {ReturnType<typeof setTimeout> | undefined} */
let estimateTimer;
let estimating = false;
/** aiduration: public/aiduration.js zet dit aan als de testfeature voor deze persoon aanstaat. */
export const watchEstimates = () => { estimating = true; };

// ---------- wat een ronde ophaalt ----------
// Een volledige ronde (openen, terug in Tick, verversen) haalt alles. Na een eigen wijziging alleen wat die raakt: de
// uitnodigingen niet (die haalt de lichte poll elke twee minuten, en elke volledige ronde), en bij een "lichte" wijziging
// ook de taken niet: dan geeft het antwoord van de server op de wijziging de taak zoals hij nu is.

/** Velden waarvan een wijziging niets anders raakt dan de taak zelf (geen subtaken, volgorde, lijsten of afvinken). */
const LIGHT_FIELDS = new Set(['title', 'description', 'pinned', 'claimed', 'watch', 'location_notified', 'remind_at', 'location', 'duration_min', 'duration_source']);

/** Of het antwoord van de server op deze wijziging genoeg is (geen nieuwe takenlijst nodig). */
export function lightOp(op) {
  if (op.type === 'reviewed' || op.type === 'create') return true;
  return op.type === 'update' && Object.keys(op.body).every((k) => LIGHT_FIELDS.has(k));
}

/** @typedef {{ tasks: boolean, lists: boolean, sharedDone: boolean, invites: boolean }} Parts */
/** @type {Parts} */
const ALL = { tasks: true, lists: true, sharedDone: true, invites: true };

/** Wat een ronde na deze wijziging moet ophalen. */
function partsFor(op) {
  if (!lightOp(op)) return { tasks: true, lists: true, sharedDone: true, invites: false };
  // Een nieuwe taak in een lijst die de server nog niet teruggaf: de lijsten, voor de vaste id van die lijst.
  const newList = op.type === 'create' && !op.body.parent_id && !state.serverLists.some((l) => l.name === op.body.list);
  return { tasks: false, lists: newList, sharedDone: false, invites: false };
}

/** @param {Parts | null} a @param {Parts} b */
const joinParts = (a, b) => (a ? { tasks: a.tasks || b.tasks, lists: a.lists || b.lists, sharedDone: a.sharedDone || b.sharedDone, invites: a.invites || b.invites } : b);

/**
 * De antwoorden van de server op wat de outbox in de lopende ronde verstuurde (op volgorde), en of er iets misging
 * (geweigerd, opzij gezet, niet verstuurd): dan is alleen een volledige takenlijst betrouwbaar.
 */
let answered = /** @type {{ op: any, res: any }[]} */ ([]);
let answerTrouble = false;

/**
 * Zet het antwoord van de server op een verstuurde wijziging in de lokale taak: wat de server zelf invulde (positie,
 * tijden, ritme, wie hem heeft) staat dan meteen goed, zonder de hele lijst op te halen.
 */
function applyAnswer(op, res) {
  if (!res || typeof res !== 'object' || typeof res.id !== 'string') return;
  if (op.type !== 'create' && op.type !== 'update') return;
  const t = find(res.id);
  if (t) Object.assign(t, res);
  else if (op.type === 'create' && !res.done && !res.deleted_at) state.open.push(res);
}

/** Lokaal toepassen en in de outbox zetten. Resolvet zodra de wijziging veilig in IndexedDB staat (nog niet verstuurd). */
async function enqueue(op) {
  op.at = new Date().toISOString();
  // Vóór applyLocal: hernoemen en verwijderen halen de naam hieronder weg.
  const named = listNamed(op);
  const listId = named === null ? undefined : listIdOf(named);
  if (listId) op.listId = listId;
  // Ongedaan maken van een herhaling: waar de taak naar terug gaat, blijft bij de wijziging zolang die wacht. Een lijst
  // van de server kan nog van vóór het ongedaan maken zijn. Alleen voor dit apparaat (toHttp stuurt het niet mee).
  const step = stepBack(op);
  if (step) op.step = step;
  applyLocal(op);
  state.pending++;
  changed();
  try {
    // Niet in de outbox van de vorige gebruiker schrijven terwijl die nog gewist wordt. Mislukte de controle, dan
    // kan de outbox van een ander zijn: dan niet erin schrijven (sync speelt hem dan toch niet af).
    // Niet stil: de wijziging staat alleen in beeld en is na de volgende load weg.
    if (!(await ownerReady)) throw ownerError ?? new Error(tr('api.offline'));
    if (!(await stillOwner())) return; // de outbox is nu van een ander
    const seq = await db.outboxAdd(op);
    if (seq !== undefined) mine.add(seq);
  } catch (e) {
    report(tr('store.save_failed', { reason: e.message }));
  }
}

/** Een wijziging die zo vaak een 5xx kreeg ... */
export const SET_ASIDE_ATTEMPTS = 5;
/** ... en waarvan de eerste fout zo oud is, gaat uit de outbox (met een melding), zodat de rest niet blijft wachten. */
export const SET_ASIDE_AFTER_MS = 10 * 60_000;

// Wanneer de server voor het laatst een verzoek van deze store gewoon beantwoordde (een wijziging uit de outbox, of de
// lijst ophalen in load()). Een wijziging gaat pas opzij als dat na zijn eerste fout nog gebeurde: dan ligt het aan die
// ene wijziging. Is de server helemaal plat, dan gaat er niets opzij en wacht alles, zoals offline.
let serverOkAt = 0;

// Taken waarvan het aanmaken opzij is gezet of geweigerd (in deze sessie). Een latere wijziging aan zo'n taak (of een
// subtaak eronder) die daarna ook mislukt, vervalt stil: de melding over de eerste zegt al wat er niet bewaard is.
const abandoned = new Set();
const dependsOnAbandoned = (op) => abandoned.has(op.id) || (op.type === 'create' && abandoned.has(op.body?.parent_id));
/** Laat een wijziging vallen; was het een nieuwe taak, dan geldt alles wat daarvan afhangt als vervallen. */
function forget(op) {
  if (op.type === 'create' && op.task?.id) abandoned.add(op.task.id);
}
/** Melding bij een opzijgezette wijziging, met de naam van de taak of lijst als die bekend is. */
function setAsideText(op) {
  const title = op.type === 'create' ? op.body?.title : op.id ? find(op.id)?.title : op.name ?? op.from;
  return title ? tr('store.set_aside', { title }) : tr('store.set_aside_plain');
}

/** Wijzigingen die nog op weg zijn naar de outbox. */
const adding = new Set();
const track = (p) => {
  adding.add(p);
  return p.finally(() => adding.delete(p));
};

const SEND_ALL_MS = 8000;

/**
 * Vlak voor uitloggen: verstuurt wat nog wacht (hoogstens `ms`) en geeft terug hoeveel wijzigingen er dan nog staan.
 * @param {number} [ms]
 */
export async function sendAll(ms = SEND_ALL_MS) {
  await Promise.allSettled(adding);
  if (!(await ownerReady)) return 0; // de outbox kan van een ander zijn
  /** @type {ReturnType<typeof setTimeout> | undefined} */
  let timer;
  await Promise.race([sync().catch(() => {}), new Promise((done) => { timer = setTimeout(done, ms); })]);
  clearTimeout(timer);
  return (await db.outboxAll().catch(() => [])).length;
}

/** Volgnummers van wijzigingen uit dit tabblad die nog wachten. */
const mine = new Set();
/**
 * Of een ander tabblad een wijziging van hier verstuurde: dan kreeg dat tabblad het antwoord (of de weigering), en is
 * hier alleen een volledige takenlijst betrouwbaar.
 */
async function sentElsewhere() {
  if (!mine.size) return false;
  const left = new Set((await db.outboxAll().catch(() => [])).map((op) => op.seq));
  const gone = [...mine].filter((seq) => !left.has(seq));
  gone.forEach((seq) => mine.delete(seq));
  return gone.length > 0;
}

let syncing = null;

/**
 * Alle tabbladen delen één outbox (IndexedDB). Het slot zorgt dat er steeds maar één tegelijk verstuurt, anders kan een
 * vertraagd oud verzoek uit het ene tabblad een nieuwere wijziging uit het andere overschrijven. Zonder Web Locks
 * (oude browser) gaat het zonder slot; de server herkent verouderde verzoeken dan nog aan x-tick-op.
 */
const outboxLock = (fn) => (globalThis.navigator?.locks ? navigator.locks.request('tick-outbox', fn) : fn());

/**
 * Id van deze browser voor x-tick-op: de outbox-volgnummers (seq) lopen per browser op. Staat bij de lokale kopie, dus
 * na wissen (andere gebruiker) een nieuw id, ook als IndexedDB de nummers daarna opnieuw uitdeelt.
 */
async function deviceId() {
  let id = await db.kvGet('device').catch(() => null);
  if (!id) {
    id = uuid();
    await db.kvSet('device', id).catch(() => {});
  }
  return id;
}

/**
 * Het verzoek voor een wijziging uit de outbox; een PATCH draagt x-tick-op, zodat de server verouderde herkent, en
 * `sent` (de klok hier bij versturen), zodat de server `at` kan omrekenen als de klok van dit apparaat ernaast zit.
 */
function sendOp(op, device) {
  const [method, path, raw] = toHttp(op);
  const body = method === 'PATCH' && raw?.at ? { ...raw, sent: new Date().toISOString() } : raw;
  return method === 'PATCH' && op.seq > 0 // negatief: alleen in het geheugen (db.js), dus zonder volgnummer van deze browser
    ? request(method, path, body, { 'x-tick-op': `${device}:${op.seq}` })
    : request(method, path, body);
}

/**
 * Verstuurt een wijziging. Een nieuwe taak voor een lijst die er niet meer is, terwijl haar naam nu van een gedeelde lijst
 * is, weigert de server: die taak gaat dan naar Inbox (met een melding), zodat hij niet bij anderen en niet weg is.
 */
async function sendOrInbox(op, device) {
  try {
    return await sendOp(op, device);
  } catch (e) {
    if (e.key !== 'err.list_changed' || op.type !== 'create') throw e;
  }
  report(tr('store.list_changed', { title: op.body.title, list: op.body.list }));
  answerTrouble = true; // de lijsten hier kloppen niet meer: straks alles ophalen
  delete op.listId;
  op.body = { ...op.body, list: 'Inbox' };
  op.task = { ...op.task, list: 'Inbox' };
  for (const t of state.open) if (t.id === op.task.id || t.parent_id === op.task.id) t.list = 'Inbox';
  await db.outboxPut(op).catch(() => {}); // valt de verbinding nu weg, dan wacht hij voor Inbox
  return sendOp(op, device);
}

/**
 * Speelt de outbox op volgorde af, onder het slot van outboxLock. Geeft false als er nog iets wacht (offline of serverfout).
 * Wacht eerst op de eigenaarscontrole van init; mislukte die, dan speelt hij niets af (de outbox kan van een ander zijn).
 * Een wijziging die steeds een 5xx krijgt (SET_ASIDE_ATTEMPTS keer, en de eerste fout SET_ASIDE_AFTER_MS geleden), gaat
 * met een melding uit de outbox, maar alleen als de server na die eerste fout nog wel iets anders gewoon beantwoordde
 * (`serverOkAt`); daarna volgt een load(), zodat het scherm de stand van de server toont. Offline of een netwerkfout
 * telt niet als poging; bij een server die helemaal plat is, wacht alles.
 */
export function sync() {
  const flags = { setAside: false };
  syncing ??= (async () => {
    try {
      if (!(await ownerReady)) return false;
      return await outboxLock(() => drainOutbox(flags));
    } finally {
      syncing = null;
      state.pending = (await ownerReady) ? (await db.outboxAll().catch(() => [])).length : 0;
      // Binnen een load() haalt die ronde de serverstand al op; anders hier een ronde starten.
      if (flags.setAside && !loading) load().catch(() => {});
    }
  })();
  return syncing;
}

/** Het afspelen zelf (zie sync); zet `flags.setAside` als er een wijziging opzij ging. */
async function drainOutbox(flags) {
  if (!(await stillOwner())) return false;
  const device = await deviceId();
  for (let ops = await db.outboxAll(); ops.length; ops = await db.outboxAll()) {
    for (const op of ops) {
      try {
        answered.push({ op, res: await sendOrInbox(op, device) });
        serverOkAt = Date.now();
      } catch (e) {
        answerTrouble = true;
        if (e instanceof Offline) {
          state.offline = true;
          return false;
        }
        // Te druk of te traag: niets mis met deze wijziging, dus nooit laten vallen.
        if (e.status === 408 || e.status === 425 || e.status === 429) return false;
        // Een 403 of 404 zonder `key` komt niet van Tick zelf maar van iets ervoor (een controlepagina, een storing): als
        // een serverfout behandelen, anders verdwijnt in één ronde de hele wachtrij.
        if (e.status >= 500 || (!e.key && (e.status === 403 || e.status === 404))) {
          const now = Date.now();
          op.attempts = (op.attempts ?? 0) + 1;
          op.firstFailAt ??= now;
          const serverWorks = serverOkAt > op.firstFailAt;
          if (op.attempts < SET_ASIDE_ATTEMPTS || now - op.firstFailAt < SET_ASIDE_AFTER_MS || !serverWorks) {
            await db.outboxPut(op).catch(() => {});
            return false; // later opnieuw
          }
          if (!dependsOnAbandoned(op)) report(setAsideText(op));
          forget(op);
          flags.setAside = true;
        } else if (!e.status || e.status === 401) return false; // later opnieuw
        else {
          // 404: de taak is elders al verwijderd, dan vervalt de wijziging stil. Andere 4xx lukken nooit meer.
          if (e.status !== 404 && !dependsOnAbandoned(op)) report(tr('store.change_refused', { reason: e.message }));
          // 409 op een nieuwe taak (err.id_taken): die taak staat al op de server, dus niets hangt ervan af.
          if (!(op.type === 'create' && e.status === 409)) forget(op);
        }
      }
      await db.outboxDelete(op.seq);
      mine.delete(op.seq);
    }
  }
  state.offline = false;
  return true;
}

let loading = null; // de ronde die nu loopt
let again = null; // de ene ronde daarna, voor iedereen die intussen om een load vroeg
let wanted = /** @type {Parts | null} */ (null); // wat de volgende ronde ophaalt: alles wat de aanvragers samen willen

/**
 * Eerst de outbox versturen, dan de lijst van de server halen. Offline blijft de lokale lijst staan.
 * Loopt er al een ronde, dan volgt er na afloop precies één nieuwe: snel na elkaar afvinken of typen geeft zo niet
 * per wijziging een volledige ronde. Wie wacht, krijgt de stand van na zijn aanvraag.
 * @param {Parts} [parts] wat er opgehaald moet worden; zonder: alles (na een eigen wijziging: zie partsFor)
 */
export function load(parts = ALL) {
  wanted = joinParts(wanted, parts);
  if (!loading) return startLoad();
  // Ook na een mislukte ronde: anders blijft `again` op die fout staan en volgt er nooit meer een ronde.
  // Startte intussen al een ronde (die nam `wanted` mee), dan is dat de ronde voor deze aanvragers.
  again ??= loading.catch(() => {}).then(() => { again = null; return loading ?? (wanted ? startLoad() : undefined); });
  return again;
}

function startLoad() {
  const parts = wanted ?? ALL;
  wanted = null;
  return (loading = loadOnce(parts).finally(() => { loading = null; }));
}

/**
 * Alleen de uitnodigingen (taken en lijsten) ophalen: de lichte poll zolang Tick open staat, zodat een nieuwe
 * uitnodiging ook zonder pushmelding of verversen verschijnt. Twee kleine verzoeken in plaats van een hele ronde;
 * loopt er al een ronde, dan haalt die ze toch. Mislukt het (offline), dan blijft de oude stand staan.
 */
export async function refreshInvites() {
  if (loading || !(await stillOwner())) return;
  const [invites, listInvites] = await Promise.all([
    request('GET', '/api/shares/incoming'),
    request('GET', '/api/shared-lists/incoming'),
  ]).catch(() => [null, null]);
  const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  let diff = false;
  if (invites && !same(invites, state.invites)) { state.invites = invites; diff = true; }
  if (listInvites && !same(listInvites, state.listInvites)) { state.listInvites = listInvites; diff = true; }
  if (diff) changed();
}

/** Een fout bij lijsten of uitnodigingen houdt de taken niet tegen (dan null: de oude stand blijft); offline wel. */
const soft = (p) => p.catch((e) => { if (e instanceof Offline) throw e; return null; });

/**
 * Een ronde zonder nieuwe takenlijst, na alleen lichte wijzigingen die allemaal goed aankwamen: de antwoorden van de
 * server gaan in de lokale taken, en alleen als dat nodig is de lijsten. Geeft false als het toch niet kan (dan haalt
 * de ronde alles wat `parts` vraagt, met de takenlijst erbij).
 * @param {Parts} parts @param {boolean} drained
 */
async function lightRound(parts, drained) {
  if (parts.tasks || !drained || answerTrouble || !answered.every(({ op }) => lightOp(op))) return false;
  for (const { op, res } of answered) applyAnswer(op, res);
  const owned = await ownerReady;
  if (parts.lists) {
    try {
      const serverLists = await request('GET', '/api/lists');
      const before = listsById();
      state.serverLists = serverLists;
      followLists(before);
      if (owned) db.kvSet('lists', state.serverLists).catch(() => {});
    } catch (e) {
      if (e instanceof Offline) state.offline = true; // de wijzigingen zelf staan al op de server
    }
  }
  // De lokale kopie volgt, zodat Tick offline opent met wat de server nu heeft. Alleen met een lege outbox: anders
  // past init de wachtende wijzigingen er nog eens overheen (twee keer doorschuiven van een herhaling).
  if (owned && !(await db.outboxAll().catch(() => [1])).length) db.kvSet('open', state.open.filter((t) => !t.done)).catch(() => {});
  changed();
  return true;
}

/**
 * Een hier heropende taak waarvan het heropenen nog wacht, is op de server nog klaar en staat dus niet in de open lijst:
 * zet haar terug zoals ze hier stond (`was`), met haar subtaken, anders is ze tot de volgende ronde van het scherm.
 * @param {any[]} queued @param {any[]} was
 */
function keepReopened(queued, was) {
  for (const op of queued) {
    if (op.type !== 'update' || op.body.done !== false || find(op.id)) continue;
    const parent = was.find((t) => t.id === op.id)?.parent_id; // een heropende subtaak opent ook haar hoofdtaak
    for (const t of was) if ((t.id === op.id || t.parent_id === op.id || t.id === parent) && !find(t.id)) state.open.push(t);
  }
}

let unsavedTold = false;
/** @param {Parts} parts */
async function loadOnce(parts) {
  answered = [];
  answerTrouble = false;
  if (!(await stillOwner())) return;
  // Een fout in de outbox (IndexedDB) houdt het ophalen van de server niet tegen; de wijzigingen blijven erin staan.
  const drained = await sync().catch((e) => { report(tr('store.save_failed', { reason: e.message })); return false; });
  // Opslag vol en nog niet verstuurd: één keer zeggen dat het nog niet bewaard is, niet bij elke ronde.
  const unsaved = db.unsavedCount();
  if (unsaved && !unsavedTold) report(tr('store.unsaved'));
  unsavedTold = unsaved > 0;
  if (await sentElsewhere()) answerTrouble = true;
  if (await lightRound(parts, drained === true)) return;
  // Ging er iets mis met een wijziging, dan ook alles wat die geraakt kan hebben (zoals een zware wijziging).
  if (!parts.tasks) parts = joinParts(parts, { tasks: true, lists: true, sharedDone: true, invites: false });
  try {
    // Alles tegelijk: elk verzoek is een ronde over het netwerk. Afgeronde taken laden we maar tot 200, dus daarin zoekt de server.
    // Zoeken buiten Afgerond vraagt zijn afgeronde treffers apart (searchDone), niet in deze ronde.
    const q = state.query.trim();
    const [open, done, serverLists, invites, sharedDone, listInvites] = await Promise.all([
      request('GET', '/api/tasks'),
      state.showDone ? request('GET', '/api/tasks?done=1&limit=200' + (q ? '&q=' + encodeURIComponent(q) : '')) : null,
      parts.lists ? soft(request('GET', '/api/lists')) : null,
      parts.invites ? soft(request('GET', '/api/shares/incoming')) : null,
      parts.sharedDone ? soft(request('GET', '/api/tasks?shared_done=1')) : null,
      parts.invites ? soft(request('GET', '/api/shared-lists/incoming')) : null,
    ]);
    if (!(await stillOwner())) return; // gewisseld tijdens het ophalen: dit antwoord is van de ander
    // Een ander tabblad verstuurde intussen een wijziging van hier: deze lijst kan van daarvoor zijn, en die wijziging
    // staat niet meer in de outbox. De ronde die al klaarstaat haalt hem opnieuw.
    if (again && await sentElsewhere()) { wanted = joinParts(wanted, parts); return; }
    serverOkAt = Date.now(); // de server antwoordde (GET /api/tasks gaf 2xx)
    const owned = await ownerReady; // false: de lokale gegevens kunnen van een ander zijn, dan niet lezen of schrijven
    // Verbinding met IndexedDB kwijt: dan toch de verse serverdata tonen; de outbox komt bij de volgende ronde terug.
    // Wat nog op weg is naar de outbox hoort er ook bij: anders zet deze lijst een tik van net terug.
    let queued = [];
    if (owned) do {
      await Promise.allSettled(adding);
      queued = await db.outboxAll().catch(() => []);
    } while (adding.size);
    const before = listsById();
    const was = [...state.open, ...state.done, ...state.sharedDone];
    state.open = open;
    // Herinneringen op dit apparaat van taken die elders afgevinkt, verwijderd of verzet zijn, weghalen.
    closeStaleNotes(open, me.id ?? undefined);
    // Wat de server laat zien, bestaat: dat is niet (meer) vervallen.
    if (abandoned.size) for (const x of [...open, ...(done ?? [])]) abandoned.delete(x.id);
    if (done) { state.done = done; state.doneLoading = false; } // een eerdere ronde zonder Afgerond laat "Laden…" staan
    if (serverLists) {
      state.serverLists = serverLists;
      // Wat hier gemaakt is, staat nu in serverLists, of zo weer hieronder uit de outbox; anders is het elders verwijderd.
      if (owned) state.extraLists = [];
    }
    if (invites) state.invites = invites;
    if (sharedDone) state.sharedDone = sharedDone;
    if (listInvites) state.listInvites = listInvites;
    // Een zoekopdracht die openstaat: de afgeronde treffers ook verversen (elders afgevinkt of heropend).
    if (state.doneHits && state.query.trim() && !state.showDone) searchDone();
    state.offline = false;
    state.pending = queued.length;
    if (owned) {
      db.kvSet('open', open).catch(() => {});
      if (serverLists) db.kvSet('lists', serverLists).catch(() => {});
      if (sharedDone) db.kvSet('sharedDone', sharedDone).catch(() => {});
    }
    keepReopened(queued, was);
    queued.forEach(applyLocal); // wat de server nog niet heeft, bijvoorbeeld na een serverfout
    if (serverLists) followLists(before); // na applyLocal: een eigen hernoeming die nog wacht, telt mee
    checkFirstUse();
  } catch (e) {
    if (e instanceof Offline) {
      state.offline = true;
    } else report(tr('store.load_failed', { reason: e.message }));
    if (state.showDone) state.doneLoading = false;
  }
  changed();
}

export const HIT_PAGE = 50;
let hitSeq = 0; // alleen het antwoord op de laatste zoekvraag telt
let hitTimer = /** @type {ReturnType<typeof setTimeout> | undefined} */ (undefined);
let hitKey = ''; // de zoekterm en lijst waarvoor al een zoekvraag gepland of gesteld is

/**
 * Voor render: de afgeronde treffers horen bij de huidige zoekterm en lijst. Zo niet, dan na een korte pauze (typen)
 * er gericht om vragen. Geeft de treffers terug als die erbij horen, anders null (dan wachten we nog).
 * @param {number} [delay]
 */
export function wantDoneHits(delay = 250) {
  const key = state.query.trim() && !state.showDone ? `${state.list ?? ''}\n${state.query.trim()}` : '';
  const dh = state.doneHits;
  const fits = dh && key && dh.q === state.query.trim() && dh.list === (state.list ?? '') ? dh : null;
  if (key && key !== hitKey) {
    hitKey = key;
    clearTimeout(hitTimer);
    hitSeq++; // een antwoord op een oudere vraag telt niet meer
    hitTimer = setTimeout(() => searchDone(), delay);
  }
  if (!key) { hitKey = ''; clearTimeout(hitTimer); }
  return fits;
}

/**
 * Afgeronde taken doorzoeken voor de zoekbalk buiten Afgerond: alleen dit ene verzoek, niet een hele laadronde. De
 * gekozen lijst gaat mee naar de server, zodat die vóór de limiet filtert. Een antwoord op een oudere vraag (andere
 * zoekterm of lijst) telt niet. Mislukt het, dan blijven de treffers die er al waren staan, met status 'error' of
 * 'offline'; de lijst zegt dan dat de afgeronde taken niet (helemaal) doorzocht zijn.
 * @param {{ more?: boolean }} [opts] more: de volgende pagina erbij (Meer resultaten)
 */
export async function searchDone({ more = false } = {}) {
  const q = state.query.trim();
  const list = state.list ?? '';
  if (!q || state.showDone) { state.doneHits = null; return; }
  hitKey = `${list}\n${q}`;
  clearTimeout(hitTimer);
  const cur = state.doneHits?.q === q && state.doneHits.list === list ? state.doneHits : null;
  if (more && !cur) return;
  const seq = ++hitSeq;
  const offset = more && cur ? cur.tasks.length : 0;
  // Verversen van dezelfde zoekvraag houdt de treffers in beeld; een nieuwe vraag begint leeg en "bezig".
  if (more) state.doneHits = { ...cur, status: 'loading', page: 'more' };
  else if (!cur || cur.status !== 'ok') state.doneHits = { q, list, status: 'loading', tasks: cur?.tasks ?? [], more: cur?.more ?? false, page: 'first' };
  changed();
  try {
    const page = await request('GET', `/api/tasks?done=1&limit=${HIT_PAGE}&offset=${offset}&q=${encodeURIComponent(q)}`
      + (list ? '&list=' + encodeURIComponent(list) : ''));
    if (seq !== hitSeq) return;
    const tasks = page.map(keepDone);
    state.doneHits = { q, list, status: 'ok', tasks: more && cur ? [...cur.tasks, ...tasks.filter((t) => !cur.tasks.includes(t))] : tasks, more: page.length === HIT_PAGE };
  } catch (e) {
    if (seq !== hitSeq) return;
    const prev = state.doneHits ?? { q, list, tasks: [], more: false };
    state.doneHits = { ...prev, status: e instanceof Offline ? 'offline' : 'error', page: more ? 'more' : 'first' };
  }
  changed();
}

/**
 * Een afgeronde treffer als hetzelfde object als in state.done (bijgewerkt, of erbij): het detailpaneel vindt hem dan,
 * en heropenen past de taak aan die ook in de treffers staat.
 */
function keepDone(t) {
  const known = state.done.find((x) => x.id === t.id);
  if (known) return Object.assign(known, t);
  state.done.push(t);
  return t;
}

/**
 * Een taak die na een verversing uit de open lijst verdween: elders afgevinkt of elders verwijderd. Kijkt bij de
 * laatst afgeronde taken (nieuwste eerst). Gevonden: hij komt in state.done en wordt teruggegeven; anders null.
 */
export async function findDone(id) {
  try {
    const recent = await request('GET', '/api/tasks?done=1&limit=50');
    const t = recent.find((x) => x.id === id);
    if (!t) return null;
    if (!find(id)) state.done.push(t);
    return t;
  } catch {
    return null; // niet na te gaan: dan als verwijderd behandelen, zoals voorheen
  }
}

export const SETTINGS_CACHE = 'tick.settings-cache';

/**
 * Uitkomst van de eigenaarscontrole die init start: true als de lokale gegevens van de ingelogde gebruiker zijn
 * (of gewist zijn), false als de controle mislukte. sync, load en de outbox wachten hierop.
 * @type {Promise<boolean>}
 */
let ownerReady = Promise.resolve(true);
/** Waarom de eigenaarscontrole mislukte (voor de foutmelding bij een wijziging), of null. */
let ownerError = /** @type {Error | null} */ (null);

/**
 * Of dit tabblad nog van de ingelogde gebruiker is. Alle tabbladen delen de cookie en de lokale opslag: wisselde een
 * ander tabblad van account, dan zou dit tabblad de taken van de nieuwe gebruiker onder de oude naam tonen en getypte
 * tekst in diens account zetten. Dan niets meer versturen, tonen of bewaren, en de pagina opnieuw laden.
 */
async function stillOwner() {
  if (!me.id || !(await ownerReady)) return true; // zonder geslaagde controle leest en schrijft Tick de opslag al niet
  if ((await db.kvGet('owner').catch(() => me.id)) === me.id) return true;
  if (!loginHeld()) location.reload();
  return false;
}

/** Tussen tabbladen: het account is hier gewisseld of uitgelogd (zie stillOwner). */
const accountChannel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('tick-account') : null;
if (accountChannel) accountChannel.onmessage = () => { stillOwner(); };
export const tellAccountChange = () => accountChannel?.postMessage('changed');

const PUSH_TIMEOUT_MS = 2000;

/**
 * Meldt het push-abonnement van deze browser af, als dat er is. Faalt nooit en wacht hoogstens PUSH_TIMEOUT_MS
 * (een service worker die niet klaar wordt, mag het opstarten niet ophouden). De push-dienst geeft daarna 410 en
 * de server ruimt de rij op bij de volgende verzending.
 */
async function unsubscribePush() {
  const sw = globalThis.navigator?.serviceWorker;
  if (!sw) return;
  let timer;
  const work = (async () => {
    const reg = await sw.ready;
    const sub = await reg?.pushManager?.getSubscription();
    await sub?.unsubscribe();
  })().catch(() => {});
  await Promise.race([work, new Promise((r) => { timer = setTimeout(r, PUSH_TIMEOUT_MS); })]);
  clearTimeout(timer);
}

/**
 * De lokale kopie hoort bij één gebruiker. Hoort hij bij een ander (of bij niemand: een cache van vóór de accounts),
 * dan wissen we kopie, outbox en de cache van de instellingen, zodat een gedeelde browser niets van de vorige laat zien.
 * Geeft true als er gewist is.
 * @param {string} userId
 */
export async function ensureOwner(userId) {
  const previous = await db.kvGet('owner');
  if (previous === userId) return false;
  // Een sessie kan eindigen zonder de knop Uitloggen (cookie verlopen, elders uitgelogd, resetlink). Het push-abonnement
  // van de browser hoort dan nog bij de vorige gebruiker: afmelden, anders krijgt deze browser diens herinneringen.
  // Zonder vorige eigenaar (cache van vóór de accounts) niet, anders verliest elke browser na de update zijn meldingen.
  if (previous) await unsubscribePush();
  await db.clearAll();
  try { localStorage.removeItem(SETTINGS_CACHE); localStorage.removeItem(PUSH_OFF_KEY); localStorage.removeItem(PUSH_ON_KEY); } catch { /* geen opslag */ }
  await db.kvSet('owner', userId);
  tellAccountChange();
  return true;
}

/**
 * Start: eerst de lokale kopie tonen (ook offline), dan verversen vanaf het netwerk.
 * @param {string} userId de ingelogde gebruiker (CONFIG.userId)
 * @param {string} [userName] diens naam (CONFIG.userName), voor claimed_by en done_by bij lokale wijzigingen
 */
export async function init(userId, userName) {
  me = { id: userId, name: userName ?? null };
  state.firstUse = stored(hadKey()) ? 'known' : 'unknown';
  ownerError = null;
  ownerReady = ensureOwner(userId).then(() => true, (e) => { ownerError = e instanceof Error ? e : new Error(String(e)); return false; });
  // Fail-closed: zonder geslaagde controle geen lokale kopie en geen outbox, alleen wat de server geeft.
  if (await ownerReady) {
    try {
      state.open = (await db.kvGet('open')) ?? [];
      state.serverLists = (await db.kvGet('lists')) ?? [];
      state.sharedDone = (await db.kvGet('sharedDone')) ?? [];
      const queued = await db.outboxAll();
      state.pending = queued.length;
      queued.forEach(applyLocal);
    } catch { /* geen lokale kopie */ }
  }
  changed();
  return load();
}

// ---------- eerste gebruik (Q-81) ----------
// Een leeg account krijgt een begintip in plaats van "Niets te doen 🎉" (dat past bij een leeggemaakte lijst). Pas na
// een geslaagde laadronde; zonder open taken vragen we één keer of er afgeronde zijn. Eenmaal een taak gezien: per
// gebruiker onthouden in localStorage, zodat het daarna geen vraag meer kost.
const hadKey = () => `tick.hadTask.${me.id ?? ''}`;
const TIP_KEY = 'tick.tipOpenTask';
const stored = (key) => { try { return localStorage.getItem(key) === '1'; } catch { return false; } };
const store1 = (key) => { try { localStorage.setItem(key, '1'); } catch { /* geen opslag */ } };

function markHadTask() {
  state.firstUse = 'known';
  store1(hadKey());
}

/** Na een geslaagde laadronde: is dit een account zonder ooit een taak? */
function checkFirstUse() {
  if (state.firstUse === 'known' || state.firstUse === 'checking') return;
  if (stored(hadKey()) || state.open.length || state.sharedDone.length || state.done.length) { markHadTask(); return; }
  if (state.firstUse === 'beginner') return;
  state.firstUse = 'checking';
  request('GET', '/api/tasks?done=1&limit=1').then((done) => {
    if (done.length || state.open.length) markHadTask();
    else state.firstUse = 'beginner';
    changed();
  }, () => { state.firstUse = 'unknown'; }); // volgende ronde opnieuw
}

// ---------- acties ----------
const newTask = (fields) => ({
  id: uuid(), description: '', remind_at: null, notified: false, location: null, location_notified: false, pinned: false, done: false, done_at: null, source: 'app', ...fields,
});

/**
 * Nieuwe taak bovenaan; de server bepaalt bij het versturen de definitieve positie. Geeft het id terug (staat direct lokaal).
 * @param {{ description?: string, repeat?: string | null, location?: object | null }} [extra] wat de invoerkaart nog meer meegeeft
 */
export function addTask(title, remind_at, list, extra = {}) {
  // De allereerste taak: daarna één keer de tip dat je hem kunt openen (zie renderList).
  if (state.firstUse === 'beginner' && !stored(TIP_KEY)) { state.tipOpenTask = true; store1(TIP_KEY); }
  if (state.firstUse !== 'known') markHadTask();
  return createTop(title, remind_at, list, extra).id;
}

/** Als addTask, maar geeft ook de belofte die resolvet zodra de taak in de outbox staat. */
function createTop(title, remind_at, list, extra) {
  const tops = state.open.filter((t) => !t.done);
  const position = tops.length ? Math.min(...tops.map((t) => t.position)) - STEP : 0;
  const more = Object.fromEntries(Object.entries(extra).filter(([, v]) => v !== undefined && v !== null && v !== ''));
  const { repeat, ...fields } = more;
  if (repeat && !remind_at) remind_at = defaultStart(); // zie withStart
  const task = newTask({ title, remind_at, list, parent_id: null, position, ...fields });
  const queued = mutate({ type: 'create', task, body: { id: task.id, title, remind_at, list, ...more } });
  return { id: task.id, queued };
}

/** Nieuwe subtaak onderaan, in de lijst van de parent. Werkt ook als de parent zelf nog offline is aangemaakt. */
export function addSubtask(parent, title) {
  const sibs = state.open.filter((t) => t.parent_id === parent.id && !t.done);
  const position = sibs.length ? Math.max(...sibs.map((t) => t.position)) + STEP : 0;
  const task = newTask({ title, list: parent.list, parent_id: parent.id, position });
  return mutate({ type: 'create', task, body: { id: task.id, title, parent_id: parent.id } });
}

/**
 * Kopie van een hoofdtaak, bovenaan in dezelfde lijst en altijd open: titel, omschrijving, reminder, ritme, plek en
 * de subtaken (in dezelfde volgorde). Niet mee: bijlagen, delen, Home Assistant-triggers en "én"-voorwaarden.
 * Een reminder die al voorbij is gaat alleen mee met een ritme (de server rekent dan de volgende uit). Geeft het nieuwe id.
 */
export async function duplicateTask(task) {
  const future = !!task.remind_at && new Date(task.remind_at).getTime() > Date.now();
  const remind = task.repeat || future ? task.remind_at : null;
  // Alle subtaken (ook afgevinkte), als open subtaak: een afgeronde taak kopiëren is "nog een keer doen".
  const seen = new Set();
  const kids = [...state.open, ...state.done, ...state.sharedDone]
    .filter((k) => k.parent_id === task.id && !seen.has(k.id) && seen.add(k.id))
    .sort((a, b) => a.position - b.position);
  const { id, queued } = createTop(task.title, remind, task.list, {
    description: task.description, repeat: task.repeat?.rule, location: task.location,
  });
  // Na elkaar: de outbox moet eerst de taak hebben en daarna de subtaken in volgorde (ook offline).
  await queued;
  const copy = { id, list: task.list };
  for (const k of kids) await addSubtask(copy, k.title);
  return id;
}

export const update = (id, body) => mutate({ type: 'update', id, body: withStart(body, find(id)) });

/** Als update, maar wacht alleen tot de wijziging in de outbox staat. Voor vlak voor een navigatie (Android-app wekken). */
export async function updateQueued(id, body) {
  await track(enqueue({ type: 'update', id, body }));
  load();
}

// Absolute tijd in plaats van minuten: een offline uitgestelde reminder schuift dan niet op tot het moment van versturen.
export const snooze = (id, minutes) => update(id, { remind_at: new Date(Date.now() + minutes * 60_000).toISOString() });

export function remove(id) {
  if (state.selected === id) state.selected = null;
  return mutate({ type: 'delete', id });
}

// Ook een lege lijst kent de server (of krijgt hij eerst uit de outbox): hernoemen en verwijderen gaan dus altijd mee,
// zodat de bewaarde lijst ook verhuist of verdwijnt.
export const renameList = (from, to) => mutate({ type: 'list-rename', from, to });
export const deleteList = (name, tasks) => mutate({ type: 'list-delete', name, tasks });

// Op naam zetten en een melding bij afvinken: via de outbox; applyLocal past claimed_by en watch meteen aan.
export const claim = (id, on) => update(id, { claimed: on });
export const watchTask = (id, on) => update(id, { watch: on });

export function toggleDone(t) {
  if (claimedByOther(t)) return Promise.resolve(); // de server weigert het toch (403 err.claimed)
  // Subtaak van een herhalende taak: de keer van de parent gaat mee. Komt de tik pas aan als de parent elders al is
  // afgevinkt, dan zet de server hem niet op de volgende keer.
  const parentAt = t.parent_id ? find(t.parent_id)?.repeat?.at : undefined;
  const occ = parentAt ? { occurrence: parentAt } : {};
  const pending = state.justDone.get(t.id);
  if (pending) { // opnieuw tikken binnen de periode: ongedaan maken
    clearTimeout(pending.timer);
    state.justDone.delete(t.id);
    // Intussen ververst: de afgevinkte taak staat niet meer in state.open (en Afgerond is niet geladen). Eerst terugzetten,
    // anders vindt applyLocal hem niet en verdwijnt de rij tot de volgende load.
    if (!find(t.id)) state.open.push(pending.task ?? t);
    // Herhalende taak: het id van de afvinkactie, zodat de server precies die stap terugdraait, ook als hij (na offline)
    // een andere volgende keer berekende dan wij hier.
    return update(t.id, pending.action ? { done: false, undo: pending.action } : { done: false, ...occ });
  }
  if (t.done) return update(t.id, { done: false, ...occ }); // tab "Afgerond": direct heropenen
  const timer = setTimeout(() => {
    state.justDone.delete(t.id);
    changed();
  }, UNDO_MS);
  const action = t.repeat && !t.parent_id ? uuid() : undefined;
  state.justDone.set(t.id, { timer, task: t, at: Date.now(), action }); // at: voor het aftelbalkje in de lijst
  // `at`: het moment van de tik. Komt hij pas later aan (offline), dan schuift de server vanaf dan door, zoals hier
  // lokaal, en slaat hij de keer erna niet over.
  return update(t.id, action ? { done: true, occurrence: t.repeat.at, action, at: new Date().toISOString() } : { done: true, ...occ });
}

// ---------- prullenbak (alleen online) ----------

const TRASH_LIMIT = 200;

/** Haalt de prullenbak op; offline blijft state.trash null en toont de weergave dat. */
export async function loadTrash() {
  try {
    state.trash = await request('GET', `/api/tasks?deleted=1&limit=${TRASH_LIMIT}`);
  } catch (e) {
    state.trash = null;
    if (!(e instanceof Offline)) report(tr('store.load_failed', { reason: e.message }));
  }
  changed();
}

/** Een prullenbakactie op de server, daarna prullenbak en takenlijst opnieuw ophalen. */
async function trashAction(method, path, body = {}) {
  try {
    await request(method, path, method === 'POST' ? body : undefined);
  } catch (e) {
    report(e instanceof Offline ? tr('trash.offline') : tr('store.change_refused', { reason: e.message }));
    return;
  }
  await Promise.all([loadTrash(), load()]);
}

export const restoreTask = (id) => trashAction('POST', `/api/tasks/${id}/restore`);
export const purgeTask = (id) => trashAction('DELETE', `/api/tasks/${id}?purge=1`);
/**
 * Wist wat er bij de bevestiging in beeld stond (`seen`): een taak die intussen op een ander apparaat teruggezet of pas
 * verwijderd is, blijft. Was de prullenbak groter dan wat hier opgehaald is, dan alles.
 */
export const emptyTrash = (seen) => trashAction('POST', '/api/trash/empty', seen.length < TRASH_LIMIT ? { ids: seen.map((t) => t.id) } : {});

// ---------- gedeelde lijsten (alleen online) ----------

/** Een actie op een gedeelde lijst op de server, daarna opnieuw laden. Geeft het antwoord, of null als het mislukte. */
async function listAction(method, path, body) {
  let res;
  try {
    res = await request(method, path, body);
  } catch (e) {
    report(tr('store.change_refused', { reason: e instanceof Offline ? tr('api.offline') : e.message }));
    return null;
  }
  await load();
  return res;
}

/** Deelt lijst `name` met `{ to }` (e-mailadres) of `{ to_user }` (een gebruiker op deze installatie). */
export const shareList = (name, who) => listAction('POST', '/api/shared-lists', { name, id: listIdOf(name), ...who });
/** Accepteren geeft `{ ok, name }` (de naam die de lijst bij jou krijgt); weigeren `{ ok }`. */
export const answerListInvite = (id, accept) => listAction('POST', `/api/shared-lists/${id}/${accept ? 'accept' : 'decline'}`, {});
export const leaveList = (id) => listAction('DELETE', `/api/shared-lists/${id}/members/${me.id}`);
export const removeListMember = (id, userId) => listAction('DELETE', `/api/shared-lists/${id}/members/${userId}`);
export const setListNotify = (id, on) => listAction('PATCH', `/api/shared-lists/${id}/me`, { notify_done: on });
/** De afgevinkte taken `seen` in lijst `name` naar de prullenbak (in een gedeelde lijst voor iedereen). Geeft `{ deleted }`. */
export const clearDone = (name, seen) => listAction('POST', '/api/lists/clear-done', { name, id: listIdOf(name), ids: seen.map((t) => t.id) });

// ---------- Tickmanager ----------

/** Taak als bekeken markeren: meteen lokaal, de server zet de tijd daarna recht. Werkt ook offline (outbox). */
export const markReviewed = (id) => mutate({ type: 'reviewed', id });
/** Een lijst wel of niet meenemen in de ronde (alleen online, zoals de lijstacties). */
export const setListReview = (listId, include) => listAction('PUT', `/api/review/lists/${listId}`, { include });
/** Namen van lijsten die de persoon overslaat in de ronde. */
export const skippedLists = () => new Set(state.serverLists.filter((l) => l.review === false).map((l) => l.name));
/** De oude taken van dit moment; leeg als Tickmanager uit staat. */
export const staleNow = (prefs) => (prefs.on ? staleTasks(state.open, prefs, skippedLists(), Date.now()) : []);
