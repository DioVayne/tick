// Testfeature "aimanager" (Q-87, Q-90, src/aimanager.ts): de Tickmanager met AI-hulp, op het scherm "Opruimen". Bovenaan
// in één zin waar het over gaat. Daaronder één van drie toestanden: (a) Tick deelt nog in (of er is nog geen soort):
// een hoofdknop "Begin met opruimen" (de gewone ronde van manager.js) en een rustige regel met een voortgangsbalk;
// (b) ingedeeld: "Waar heb je nu ruimte voor?" met alleen de soorten die taken hebben, elk met het aantal (Dio wil
// aantallen op de kaarten, Q-90), en "Gewoon alles" eronder; (c) niets te doen: "Alles is bij". Zolang het scherm open
// is en er nog oude taken zonder duur zijn, vraagt de app steeds een portie indeling (`POST /api/aimanager/sort`) en
// zet de duren meteen in de taken, zodat de aantallen kloppen. Een ronde per soort laat alleen oude taken van die soort
// zien, met eigen knoppen; na een paar taken (of als de soort op is) een rustpunt. Op de computer staat in de
// rechterkolom eerst "Hoe Tick indeelt" en tijdens de ronde de hulp van de AI (stapjes of titels); op de telefoon staat
// die hulp in de kaart. Omschrijving, subtaken en bijlagen staan op elke kaart en bij Nu doen (taskcard.js). Alles komt met textContent in beeld (el() met tekst), nooit als HTML.
import CONFIG from './settings.js';
import { request } from './api.js';
import { openDatePicker } from './datepicker.js';
import { openAgendaPicker } from './agendapick.js';
import { errorText, t } from './i18n.js';
import { el, fromLocalInput, render, toast, toLocalInput } from './render.js';
import { reviewPrefsOf, staleDays, topOf } from './review.js';
import { addSubtask, markReviewed, staleNow, state, toggleDone, update } from './store.js';
import { deleteWithUndo, swipedAway } from './swipe.js';
import { KINDS, countKinds, kindOf } from './aisort.js';
import { closeOther, refreshInfo, taskInfo } from './taskcard.js';

/** Na zoveel taken in één ronde even een rustpunt. */
export const PAUSE_AFTER = 5;

/** Staat de AI-hulp in de Tickmanager aan (de server zegt het in /config.js). */
export const aiManagerOn = () => !!CONFIG.aiManager;

const wideQuery = matchMedia('(min-width: 1024px)');
const wide = () => wideQuery.matches;

/**
 * @typedef {{ root: HTMLElement, startAll: () => void, close: () => void, settings: () => HTMLElement[] }} Ctx
 * @typedef {'small' | 'big' | 'unclear'} Kind
 * @typedef {{ type: 'split', busy: boolean, steps: string[] | null }
 *   | { type: 'titles', busy: boolean, titles: string[] | null, picked: string, resolved: boolean }} Help
 */
const A = {
  /** @type {Ctx | null} */ ctx: null,
  /** @type {'ask' | 'card' | 'now' | 'pause'} */ view: 'ask',
  /** @type {Kind | null} */ kind: null,
  /** @type {Set<string>} */ unclear: new Set(),
  rest: false,
  /** Hoe ver het indelen is (van de server); null = nog niet bekend. */
  /** @type {{ total: number, done: number, left: number } | null} */ progress: null,
  /** Loopt het ophalen en indelen al. */ sorting: false,
  handled: 0,
  /** Taken die deze ronde al langs kwamen. */ /** @type {Set<string>} */ passed: new Set(),
  /** @type {string | null} */ current: null,
  busy: false,
  /** @type {Help | null} */ help: null,
  /** Het hulpblok (zelfde element zolang de taak blijft, zodat getypte tekst blijft staan). */ /** @type {HTMLElement | null} */ helpEl: null,
  /** Nu doen: welke taak afgevinkt wordt bij Klaar (de taak zelf of de eerste stap) en de titel. */
  /** @type {{ id: string, title: string } | null} */ now: null,
  askKey: '',
};

const prefs = () => reviewPrefsOf(CONFIG);
/** De oude taken van nu, zonder een taak die net weggeveegd is en nog op Ongedaan maken wacht. */
const staleShown = () => staleNow(prefs()).filter((x) => !swipedAway(x));
const online = () => navigator.onLine && !state.offline;

const NS = 'http://www.w3.org/2000/svg';
/** Een lijnicoon (eigen paden uit het ontwerp). */
function svg(d, cls = 'ico') {
  const s = document.createElementNS(NS, 'svg');
  s.setAttribute('class', cls);
  s.setAttribute('viewBox', '0 0 24 24');
  s.setAttribute('aria-hidden', 'true');
  const p = document.createElementNS(NS, 'path');
  p.setAttribute('d', d);
  s.append(p);
  return s;
}
const ICON = {
  small: 'M13 2L4 14h7l-1 8 9-12h-7z',
  big: 'M4 7h16M4 12h10M4 17h6',
  unclear: 'M9.5 9a2.5 2.5 0 1 1 3.5 2.3c-.6.3-1 .9-1 1.6V14M12 18h.01',
  all: 'M4 6h16M4 12h16M4 18h16',
  chevron: 'M9 6l6 6-6 6',
  back: 'M15 6l-6 6 6 6',
  sparkle: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z',
  moon: 'M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z',
  check: 'M5 12l5 5 9-10',
};

function ensureCss() {
  if (!document.querySelector('link[href="/aimanager.css"]')) document.head.append(el('link', { rel: 'stylesheet', href: '/aimanager.css' }));
}

// ---------- de server ----------

/** Het antwoord van GET of POST /sort verwerken: onduidelijk, rust, voortgang, en de nieuwe duren in de taken zetten. */
function apply(/** @type {any} */ r) {
  if (!r || typeof r !== 'object') return;
  A.unclear = new Set(Array.isArray(r.unclear) ? r.unclear.filter((x) => typeof x === 'string') : []);
  A.rest = r.rest === true;
  const p = r.progress;
  if (p && [p.total, p.done, p.left].every((n) => Number.isInteger(n) && n >= 0)) A.progress = { total: p.total, done: p.done, left: p.left };
  for (const [id, d] of Object.entries(r.durations && typeof r.durations === 'object' ? r.durations : {})) {
    const task = state.open.find((x) => x.id === id);
    // Alleen waar nog niets staat: een duur met de hand (of een nieuwere) wint.
    if (task && !task.duration_source && Number.isInteger(d?.min)) { task.duration_min = d.min; task.duration_source = 'ai'; }
  }
  if (A.ctx && A.view === 'ask') drawAsk();
}

/**
 * De stand ophalen, en zolang er nog oude taken zonder duur zijn en het scherm open is: steeds een portie laten
 * indelen. Scherm dicht, de AI op, offline of geen vooruitgang meer: stoppen. Offline of fout: wat we wisten blijft.
 */
async function load() {
  if (A.sorting) return;
  A.sorting = true;
  try {
    apply(await request('GET', '/api/aimanager'));
    while (A.ctx && !A.rest && online() && (A.progress?.left ?? 0) > 0) {
      const before = A.progress?.left;
      apply(await request('POST', '/api/aimanager/sort'));
      if (A.progress?.left === before) break; // geen vooruitgang: niet blijven vragen
    }
  } catch { /* offline of geen route: geen (verdere) indeling, Gewoon alles werkt altijd */ }
  A.sorting = false;
  if (A.ctx && A.view === 'ask') drawAsk();
}

/**
 * Een AI-aanroep. Budget op (429 err.ai_limit) of het dagtegoed van Workers AI op (429 err.ai_quota): de AI rust, zonder
 * melding. Andere fout of offline: een melding, null.
 * @param {string} path
 */
async function askAi(path) {
  if (!online()) { toast(t('aim.offline')); return null; }
  try {
    const res = await fetch(path, { method: 'POST' });
    if (res.status === 401) { location.href = '/login'; return null; }
    const data = await res.json().catch(() => ({}));
    if (res.status === 429 && (data?.key === 'err.ai_limit' || data?.key === 'err.ai_quota')) { A.rest = true; return null; }
    if (!res.ok) { toast(errorText(data, t('err.ai_failed'))); return null; }
    return data;
  } catch {
    toast(t('aim.offline'));
    return null;
  }
}

// ---------- de vraag ----------

/** Toont de vraag (de startpagina van de Tickmanager met deze testfeature). */
export function showAsk(/** @type {Ctx} */ ctx) {
  ensureCss();
  A.ctx = ctx;
  leaveRound();
  A.askKey = '';
  drawAsk();
  void load();
}

function leaveRound() {
  A.view = 'ask';
  A.kind = null;
  A.current = null;
  A.help = null;
  A.helpEl = null;
  A.now = null;
  A.busy = false;
  render(); // de rechterkolom terug naar "Hoe Tick indeelt"
}

function drawAsk() {
  if (!A.ctx) return;
  const stale = staleShown();
  const counts = countKinds(stale, A.unclear);
  const present = KINDS.filter((k) => counts[k] > 0);
  // (a) Tick deelt nog in, of er is (nog) geen soort: de hoofdknop. (b) Ingedeeld: de vraag. (c) Niets te doen.
  const sorting = !A.rest && !!A.progress && A.progress.left > 0;
  const mode = !stale.length ? 'empty' : sorting || !present.length ? 'start' : 'ask';
  const key = JSON.stringify([mode, counts, sorting && A.progress, A.rest, CONFIG.locale]);
  if (key === A.askKey && A.ctx.root.querySelector('.aim-ask')) return; // niets veranderd: focus en open blok blijven
  const focus = document.activeElement instanceof HTMLElement && A.ctx.root.contains(document.activeElement) ? document.activeElement.dataset.kind : null;
  A.askKey = key;
  const choice = (/** @type {string} */ k, onclick) => el('button', { type: 'button', class: 'aim-choice', 'data-kind': k, onclick },
    el('span', { class: 'aim-choice-ico' }, svg(ICON[k])),
    el('span', { class: 'aim-choice-text' },
      el('span', { class: 'aim-choice-title' }, ...titleWithCount(t(`aim.c_${k}`), counts[k])),
      el('span', { class: 'aim-choice-sub' }, t(`aim.c_${k}_sub`))),
    svg(ICON.chevron, 'ico aim-chev'));
  const cards = () => present.length ? el('div', { class: 'aim-choices' }, ...present.map((k) => choice(k, () => startKind(k)))) : null;
  const startAll = () => A.ctx?.startAll();
  /** @type {(HTMLElement | null)[]} */
  let body;
  if (mode === 'empty') body = [el('p', { class: 'aim-empty' }, t('aim.empty'))];
  else if (mode === 'start') {
    body = [
      el('button', { type: 'button', class: 'aim-main aim-start', 'data-kind': 'all', onclick: startAll },
        el('span', {}, t('aim.start')), el('span', { class: 'aim-start-sub' }, t('aim.start_sub'))),
      sorting && A.progress ? el('div', { class: 'aim-status', role: 'status' },
        el('span', {}, t('aim.sorting')),
        el('progress', { class: 'aim-progress', max: String(Math.max(1, A.progress.total)), value: String(A.progress.done), 'aria-label': t('aim.sorting') })) : null,
      cards(),
    ];
  } else {
    body = [
      el('h3', { class: 'aim-q' }, t('aim.ask_title')),
      el('p', { class: 'aim-sub' }, t('aim.ask_sub')),
      cards(),
      el('button', { type: 'button', class: 'ghost aim-all', 'data-kind': 'all', onclick: startAll }, t('aim.all')),
      counts.half ? el('p', { class: 'aim-hint' }, t('aim.half_hint')) : null,
      el('p', { class: 'aim-note' }, t('aim.sorted_note')),
    ];
  }
  A.ctx.root.replaceChildren(el('div', { class: 'aim-ask' },
    el('p', { class: 'aim-intro' }, t('aim.intro')),
    ...body,
    A.rest && mode !== 'empty' ? restBox() : null,
    el('details', { class: 'aim-settings' },
      el('summary', {}, el('span', {}, t('aim.settings')), svg(ICON.chevron, 'ico aim-sum-chev')),
      el('p', { class: 'aim-note' }, t('aim.settings_intro')),
      ...A.ctx.settings())));
  if (focus) /** @type {HTMLElement | null} */ (A.ctx.root.querySelector(`[data-kind="${focus}"]`))?.focus({ preventScroll: true });
}

/** De titel van een kaart met het aantal erachter; het laatste woord en het aantal breken niet los van elkaar. */
function titleWithCount(/** @type {string} */ title, /** @type {number} */ n) {
  const cut = title.lastIndexOf(' ');
  return [title.slice(0, cut + 1), el('span', { class: 'aim-choice-n' }, el('span', { class: 'aim-choice-last' }, title.slice(cut + 1)), ` · ${n}`)];
}

/** "De slimme hulp is op voor vandaag…" */
const restBox = () => el('p', { class: 'aim-box aim-rest' }, svg(ICON.moon), el('span', {}, t('aim.rest')));

// ---------- de ronde ----------

function startKind(/** @type {Kind} */ kind) {
  A.kind = kind;
  A.handled = 0;
  A.passed = new Set();
  // Terug (of Esc) brengt je bij de vraag: de ronde is een eigen stap in de geschiedenis.
  if (!history.state?.aimgr) history.pushState({ ...(history.state ?? {}), manager: true, aimgr: true }, '');
  next();
}

/** De volgende taak van deze soort; geen meer: het rustpunt. */
function next() {
  const kind = A.kind;
  if (!kind) return;
  const task = staleShown().find((x) => !A.passed.has(x.id) && kindOf(x, A.unclear) === kind);
  A.help = null;
  A.helpEl = null;
  A.now = null;
  A.busy = false;
  if (!task) { A.current = null; showPause(true); return; }
  A.current = task.id;
  A.passed.add(task.id);
  showCard();
  closeOther(task.id);
}

/** Een taak is behandeld: tellen, en door (of na PAUSE_AFTER even een rustpunt). */
function handled() {
  A.handled++;
  A.busy = false;
  if (A.handled % PAUSE_AFTER === 0) showPause(false);
  else next();
}

const currentTask = () => (A.current ? state.open.find((x) => x.id === A.current && !x.done && !swipedAway(x)) ?? null : null);

/** Terug naar de vraag (Andere keuze, Esc, terug): via de geschiedenis als de ronde een stap heeft. */
function backToAsk() {
  if (history.state?.aimgr) history.back(); // popstate hieronder doet de rest
  else if (A.ctx) showAsk(A.ctx);
}

/** Leeftijd als tekst, zoals in manager.js. */
function ageText(days) {
  const n = days < 14 ? days : days < 60 ? Math.floor(days / 7) : Math.floor(days / 30);
  const key = days < 14 ? 'mgr.age_days' : days < 60 ? 'mgr.age_weeks' : 'mgr.age_months';
  return t(n === 1 ? `${key}_one` : key, { n });
}

function bar() {
  return el('div', { class: 'mgr-bar' },
    el('button', { type: 'button', class: 'ghost aim-back', onclick: backToAsk }, svg(ICON.back), t('aim.other')),
    el('button', { type: 'button', class: 'ghost mgr-stop', onclick: () => A.ctx?.close() }, t('mgr.stop')));
}

/** De gewone keuzes voor de taak. `which`: welke knoppen. */
function choices(task, /** @type {('plan' | 'top' | 'keep' | 'drop')[]} */ which) {
  const current = task.remind_at ? toLocalInput(task.remind_at) : '';
  const pick = (/** @type {string | null} */ remind_at) => {
    if (!remind_at || A.current !== task.id || A.busy) return; // intussen verder
    A.busy = true; update(task.id, { remind_at }); markReviewed(task.id); handled();
  };
  const plan = (/** @type {HTMLElement} */ anchor) => openAgendaPicker(anchor, current, (value) => pick(fromLocalInput(value)), {
    title: t('mgr.plan'),
    onClear: () => update(task.id, { remind_at: null }),
    onOther: () => openDatePicker(anchor, current, (value) => { if (value) pick(fromLocalInput(value)); }, { quick: false }),
  });
  const B = {
    plan: () => el('button', { type: 'button', class: 'ghost', onclick: (e) => plan(/** @type {HTMLElement} */ (e.currentTarget)) }, t('mgr.plan')),
    top: () => el('button', { type: 'button', class: 'ghost', onclick: () => {
      if (A.busy) return;
      A.busy = true; update(task.id, { position: topOf(task, state.open) }); markReviewed(task.id); handled();
    } }, t('mgr.top')),
    keep: () => el('button', { type: 'button', class: 'ghost', onclick: () => { if (A.busy) return; A.busy = true; markReviewed(task.id); handled(); } }, t('mgr.keep')),
    drop: () => el('button', { type: 'button', class: 'danger aim-drop', onclick: async () => {
      if (A.busy) return;
      A.busy = true; // deleteWithUndo geeft zelf een wijziging door
      if (await deleteWithUndo(task)) handled();
      else A.busy = false; // geweigerd: de kaart blijft
    } }, t('aim.drop')),
  };
  return which.map((k) => B[k]());
}

function showCard() {
  const task = currentTask();
  if (!task || !A.ctx || !A.kind) { next(); return; }
  A.view = 'card';
  const kind = A.kind;
  const card = el('article', { class: 'mgr-card aim-card' },
    el('span', { class: `aim-label aim-label-${kind}` }, t(`aim.label_${kind}`)),
    el('h3', { class: 'mgr-title', 'data-live': 'title' }, task.title),
    el('p', { class: 'mgr-meta' }, el('span', { 'data-live': 'list' }, task.list), el('span', {}, ageText(staleDays(task, Date.now())))),
    taskInfo(task));
  /** @type {(HTMLElement | null)[]} */
  let body = [];
  if (kind === 'small') {
    body = [
      el('button', { type: 'button', class: 'aim-main', onclick: () => doNow({ id: task.id, title: task.title }) }, t('aim.now')),
      el('div', { class: 'aim-row' }, ...choices(task, ['plan', 'keep'])),
      ...choices(task, ['drop']),
    ];
  } else if (kind === 'big') {
    A.help ??= { type: 'split', busy: false, steps: null };
    // De stapjes staan op de telefoon in plaats van de kaart (zoals in het ontwerp), op de computer rechts.
    if (A.help.steps?.length && !wide()) { drawRound([splitBlock(task)]); return; }
    body = [
      wide() ? null : helpBlock(task),
      el('div', { class: 'aim-row' }, ...choices(task, ['plan', 'top', 'keep', 'drop'])),
    ];
  } else {
    if (!A.help) {
      A.help = { type: 'titles', busy: false, titles: null, picked: '', resolved: false };
      if (!A.rest) void fetchTitles(task);
    }
    const resolved = A.help.type === 'titles' && A.help.resolved;
    body = [
      wide() || resolved ? null : helpBlock(task),
      ...(resolved ? [el('div', { class: 'aim-row' }, ...choices(task, ['plan', 'top', 'keep', 'drop']))] : choices(task, ['drop'])),
      resolved ? null : el('p', { class: 'aim-note' }, t('aim.after')),
    ];
  }
  drawRound([card, ...body, A.rest && kind !== 'small' ? restBox() : null]);
}

function drawRound(/** @type {(HTMLElement | null)[]} */ parts) {
  if (!A.ctx) return;
  const active = document.activeElement;
  const keep = A.helpEl && active instanceof HTMLInputElement && A.helpEl.contains(active) ? active : null;
  A.ctx.root.replaceChildren(el('div', { class: 'mgr-round aim-round', role: 'group', 'aria-label': t('mgr.round') }, bar(), ...parts));
  if (keep) keep.focus({ preventScroll: true });
  else /** @type {HTMLElement | null} */ (A.ctx.root.querySelector('.aim-main, .aim-card ~ * button:not(.aim-back)'))?.focus({ preventScroll: true });
  render(); // de rechterkolom (op de computer de hulp)
}

/** De AI-hulp bij deze taak: Opsplitsen (Groot) of titelvoorstellen (Onduidelijk). Telefoon: in de kaart; computer: rechts. */
function helpBlock(task) {
  const h = A.help;
  if (!h) return null;
  if (A.helpEl && A.helpEl.dataset.task === task.id && A.helpEl.dataset.key === helpKey()) return A.helpEl;
  /** @type {HTMLElement} */
  let node;
  if (h.type === 'split') {
    if (h.steps) node = splitBlock(task);
    else if (A.rest) node = el('p', { class: 'aim-note' }, t('aim.big_rest'));
    else {
      node = el('div', { class: 'aim-help' },
        el('button', { type: 'button', class: 'aim-main', disabled: h.busy, onclick: () => fetchSplit(task) }, svg(ICON.sparkle), h.busy ? t('aim.thinking') : t('aim.split')),
        el('p', { class: 'aim-note' }, t('aim.split_hint')));
    }
  } else node = titlesBlock(task);
  node.dataset.task = task.id;
  node.dataset.key = helpKey();
  A.helpEl = node;
  return node;
}

const helpKey = () => {
  const h = A.help;
  if (!h) return '';
  return h.type === 'split' ? JSON.stringify([h.type, h.busy, !!h.steps, A.rest]) : JSON.stringify([h.type, h.busy, h.titles, h.resolved, A.rest]);
};

// ---------- Klein: nu doen ----------

function doNow(/** @type {{ id: string, title: string }} */ what) {
  if (!A.ctx) return;
  A.view = 'now';
  A.now = what;
  const parentId = A.current;
  const finish = (/** @type {boolean} */ tick) => {
    if (A.busy) return;
    A.busy = true;
    const t2 = state.open.find((x) => x.id === what.id);
    if (tick && t2 && !t2.done) toggleDone(t2);
    if (parentId && state.open.some((x) => x.id === parentId)) markReviewed(parentId);
    handled();
  };
  // De omschrijving hoort bij de hele taak; bij een stapje staat erboven van welke taak hij is.
  const parent = state.open.find((x) => x.id === parentId);
  const step = !!parent && what.title !== parent.title;
  const ok = el('button', { type: 'button', class: 'aim-ok', onclick: () => finish(true) }, svg(ICON.check), t('aim.done'));
  A.ctx.root.replaceChildren(el('div', { class: 'aim-now', role: 'group', 'aria-label': t('aim.busy') },
    el('span', { class: 'aim-now-ico' }, svg(ICON.small)),
    el('p', { class: 'aim-now-lead' }, t('aim.busy')),
    el('h3', { class: 'aim-now-title', 'data-live': step ? null : 'title' }, what.title),
    step ? el('p', { class: 'aim-note' }, t('aim.step_of', { title: parent.title })) : null,
    parent ? taskInfo(parent, { extra: !step }) : null,
    el('p', { class: 'aim-note' }, t('aim.calm')),
    ok,
    el('button', { type: 'button', class: 'ghost aim-later', onclick: () => finish(false) }, t('aim.later'))));
  ok.focus({ preventScroll: true });
  render();
}

// ---------- Groot: opsplitsen ----------

async function fetchSplit(task) {
  const h = A.help;
  if (!h || h.type !== 'split' || h.busy) return;
  h.busy = true;
  showCard();
  const data = await askAi(`/api/makesmaller/tasks/${encodeURIComponent(task.id)}`);
  if (A.help !== h || A.current !== task.id) return; // intussen verder
  h.busy = false;
  if (data) h.steps = (Array.isArray(data.steps) ? data.steps : []).filter((s) => typeof s === 'string' && s.trim());
  A.helpEl = null;
  showCard();
}

/** De voorgestelde stapjes: aanpassen of uitvinken, dan toevoegen (en eventueel de eerste meteen doen). */
function splitBlock(task) {
  const h = A.help;
  const steps = h?.type === 'split' && h.steps ? h.steps : [];
  if (!steps.length) {
    return el('div', { class: 'aim-help aim-split' }, el('p', { class: 'aim-note' }, t('aim.split_none')),
      el('button', { type: 'button', class: 'ghost', onclick: () => fetchSplit(task) }, t('aim.again')));
  }
  const rows = steps.map((step, i) => {
    const on = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', checked: true, 'aria-label': t('smaller.keep') }));
    const text = /** @type {HTMLInputElement} */ (el('input', { type: 'text', maxlength: '500', 'aria-label': t('smaller.step', { n: i + 1 }) }));
    text.value = step;
    return { on, text, li: el('li', { class: i === 0 ? 'aim-step first' : 'aim-step' }, on,
      el('span', { class: 'aim-step-text' }, text, i === 0 ? el('span', { class: 'aim-first' }, t('aim.first_step')) : null)) };
  });
  const add = (/** @type {boolean} */ doFirst) => {
    if (A.busy || A.current !== task.id) return;
    const parent = state.open.find((x) => x.id === task.id) ?? task;
    const names = rows.filter((r) => r.on.checked && r.text.value.trim()).map((r) => r.text.value.trim());
    if (!names.length) return;
    for (const name of names) addSubtask(parent, name); // op volgorde: elke nieuwe komt onderaan
    toast(t('smaller.added', { n: names.length }), 'ok');
    if (!doFirst) { A.busy = true; markReviewed(task.id); handled(); return; }
    // De eerste nieuwe subtaak (de store zette hem meteen lokaal neer).
    const first = state.open.filter((x) => x.parent_id === task.id && x.title === names[0] && !x.done).at(-1);
    doNow(first ? { id: first.id, title: first.title } : { id: task.id, title: names[0] });
  };
  const addDo = el('button', { type: 'button', class: 'aim-main', onclick: () => add(true) }, t('aim.add_do'));
  const addOnly = el('button', { type: 'button', class: 'ghost', onclick: () => add(false) }, t('aim.add_only'));
  const sync = () => { const none = !rows.some((r) => r.on.checked && r.text.value.trim()); addDo.disabled = none; addOnly.disabled = none; };
  const box = el('div', { class: 'aim-help aim-split', oninput: sync, onchange: sync },
    ...(wide() ? [] : [el('h3', { class: 'mgr-title', 'data-live': 'title' }, task.title), taskInfo(task)]),
    el('p', { class: 'aim-lead' }, t('aim.split_ask')),
    el('ol', { class: 'aim-steps' }, rows.map((r) => r.li)),
    addDo,
    el('div', { class: 'aim-row' }, addOnly, el('button', { type: 'button', class: 'ghost', onclick: () => { if (h?.type === 'split') { h.steps = null; } fetchSplit(task); } }, t('aim.again'))),
    el('p', { class: 'aim-note' }, t('aim.split_edit')));
  sync();
  return box;
}

// ---------- Onduidelijk: titels ----------

async function fetchTitles(task) {
  const h = A.help;
  if (!h || h.type !== 'titles' || h.busy) return;
  h.busy = true;
  const data = await askAi(`/api/aimanager/tasks/${encodeURIComponent(task.id)}/titles`);
  if (A.help !== h || A.current !== task.id) return;
  h.busy = false;
  h.titles = data ? (Array.isArray(data.titles) ? data.titles : []).filter((s) => typeof s === 'string' && s.trim()).slice(0, 3) : [];
  A.helpEl = null;
  showCard();
}

/** Klaar met ophelderen (Neem over of Laat zo): niet meer onduidelijk, en dan de gewone keuzes. */
function resolve(task, /** @type {string | null} */ title) {
  const h = A.help;
  if (!h || h.type !== 'titles' || A.current !== task.id) return;
  if (title && title !== task.title) update(task.id, { title });
  h.resolved = true;
  A.unclear.delete(task.id);
  request('DELETE', `/api/aimanager/unclear/${encodeURIComponent(task.id)}`).catch(() => { /* offline: de server deelt hem later opnieuw in */ });
  A.helpEl = null;
  showCard();
}

function titlesBlock(task) {
  const h = /** @type {Extract<Help, { type: 'titles' }>} */ (A.help);
  const own = /** @type {HTMLInputElement} */ (el('input', { type: 'text', maxlength: '500', class: 'aim-own', placeholder: t('aim.own_ph') }));
  own.value = h.picked;
  own.addEventListener('input', () => {
    h.picked = own.value;
    for (const b of box.querySelectorAll('.aim-idea')) b.classList.toggle('on', b.textContent === own.value);
  });
  const ideas = A.rest ? null : h.busy || h.titles === null
    ? el('p', { class: 'aim-note', role: 'status' }, t('aim.thinking'))
    : h.titles.length
      ? h.titles.map((s) => el('button', { type: 'button', class: 'aim-idea' + (s === h.picked ? ' on' : ''), onclick: () => {
        h.picked = s; own.value = s;
        for (const b of box.querySelectorAll('.aim-idea')) b.classList.toggle('on', b.textContent === s);
      } }, s))
      : el('p', { class: 'aim-note' }, t('aim.ideas_none'));
  const box = el('div', { class: 'aim-help aim-ideas' },
    A.rest ? null : el('p', { class: 'aim-lead' }, svg(ICON.sparkle), t('aim.ideas')),
    ideas,
    el('label', { class: 'aim-own-label' }, el('span', {}, t('aim.own')), own),
    el('div', { class: 'aim-row' },
      el('button', { type: 'button', class: 'aim-main', onclick: () => { const v = own.value.trim(); if (v) resolve(task, v); else own.focus(); } }, t('aim.take')),
      el('button', { type: 'button', class: 'ghost', onclick: () => resolve(task, null) }, t('aim.keep_title'))));
  return box;
}

// ---------- het rustpunt ----------

function showPause(/** @type {boolean} */ out) {
  if (!A.ctx || !A.kind) return;
  if (out && A.handled === 0) { backToAsk(); return; } // niets gedaan en niets meer: terug naar de vraag
  A.view = 'pause';
  const kind = A.kind;
  const more = el('button', { type: 'button', class: 'aim-main', onclick: () => next() }, t('aim.more'));
  A.ctx.root.replaceChildren(el('div', { class: 'aim-now aim-pause', role: 'group', 'aria-label': t('aim.pause_title') },
    el('span', { class: 'aim-now-ico aim-pause-ico' }, svg(ICON.check)),
    el('h3', { class: 'aim-now-title' }, t('aim.pause_title')),
    el('p', { class: 'aim-note' }, t(out ? `aim.out_${kind}` : `aim.pause_${kind}`)),
    out ? null : more,
    el('button', { type: 'button', class: out ? 'aim-main' : 'ghost', onclick: backToAsk }, t('aim.choose_other')),
    el('button', { type: 'button', class: 'ghost', onclick: () => A.ctx?.close() }, t('aim.enough'))));
  /** @type {HTMLElement | null} */ (A.ctx.root.querySelector('button'))?.focus({ preventScroll: true });
  render();
}

// ---------- vanuit manager.js en detail.js ----------

/** Na een wijziging in de store: de vraag bijwerken, of door als de taak van de kaart intussen weg is. */
export function refreshAi() {
  if (!A.ctx) return;
  if (A.view === 'ask') { drawAsk(); return; }
  if (A.view === 'card' && !A.busy && !currentTask()) next();
  else if (A.view === 'card' || A.view === 'now') refreshInfo(A.ctx.root); // de taak is geopend en veranderd
}

/** Esc: in een ronde terug naar de vraag. Geeft true als dat gebeurde. */
export function aiEscape() {
  if (!A.ctx || A.view === 'ask') return false;
  backToAsk();
  return true;
}

/** De Tickmanager gaat dicht. */
export function resetAi() {
  A.ctx = null;
  A.view = 'ask';
  A.kind = null;
  A.current = null;
  A.help = null;
  A.helpEl = null;
  A.now = null;
}

/**
 * De rechterkolom op de computer zolang de Tickmanager open is: tijdens een ronde de hulp van de AI, anders "Hoe Tick
 * indeelt". Geeft false als deze testfeature niet meedoet (dan blijft "Kies een taak").
 * @param {HTMLElement} root
 */
export function aiSide(root) {
  if (!aiManagerOn() || !A.ctx) return false;
  ensureCss();
  // Alleen op de computer: op de telefoon staat de hulp in de kaart (en mag de verborgen kolom hem niet wegpakken).
  const task = A.view === 'card' && wide() ? currentTask() : null;
  const help = task && A.help && !(A.help.type === 'titles' && A.help.resolved) ? helpBlock(task) : null;
  const node = help ?? howBlock();
  if (root.firstElementChild !== node) root.replaceChildren(node);
  return true;
}

let how = /** @type {HTMLElement | null} */ (null);
function howBlock() {
  if (how && how.dataset.lang === CONFIG.locale) return how;
  how = el('div', { class: 'aim-how' },
    el('p', { class: 'aim-how-head' }, svg(ICON.sparkle), t('aim.how')),
    ...KINDS.map((k) => el('div', { class: 'aim-how-kind' }, el('strong', {}, t(`aim.how_${k}`)), el('span', {}, t(`aim.how_${k}_sub`)))),
    el('p', { class: 'aim-note' }, t('aim.how_note')));
  how.dataset.lang = CONFIG.locale ?? '';
  return how;
}

// Terug-knop tijdens een ronde: de stap van de ronde is weg, dus terug naar de vraag.
addEventListener('popstate', () => {
  if (A.ctx && A.view !== 'ask' && !history.state?.aimgr && history.state?.manager) showAsk(A.ctx);
});
// Telefoon ↔ computer: de hulp verhuist tussen kaart en rechterkolom.
wideQuery.addEventListener('change', () => { if (A.ctx && A.view === 'card') { A.helpEl = null; showCard(); } });

