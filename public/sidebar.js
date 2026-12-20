import CONFIG from './settings.js';
import { t } from './i18n.js';
import { selectTask } from './detail.js';
import { $, el, render } from './render.js';
import { icon } from './icons.js';
import { listColor, pillTarget } from './lists.js';
import { reviewPrefsOf } from './review.js';
import { createList, listNames, lists, load, loadTrash, staleNow, state } from './store.js';
import { swipedAway } from './swipe.js';
import { dueCount } from './badge.js';

/** Tickmanager: aantal oude taken nu (0 als hij uit staat), zonder een taak die net weggeveegd is (zoals de pagina). */
export const staleCount = () => staleNow(reviewPrefsOf(CONFIG)).filter((x) => !swipedAway(x)).length;

let contextHandler = () => {};
/** Haak voor het lijstmenu (rechtsklik op een lijst); de aanroeper krijgt de naam en het knopelement. */
export const onListContext = (fn) => { contextHandler = fn; };

// Het uitschuifmenu houdt de focus bij zich: de rest is zolang inert (niet te tabben, niet voor een schermlezer).
const behindDrawer = () => ['#topbar', '#main', '#detail'].map((s) => /** @type {HTMLElement} */ ($(s)));

export function openDrawer() {
  document.body.classList.add('drawer-open');
  $('#btn-menu').setAttribute('aria-expanded', 'true');
  for (const e of behindDrawer()) e.inert = true;
  /** @type {HTMLElement | null} */ ($('#side .item.on, #side .item[aria-pressed="true"], #side .item'))?.focus();
}
export function closeDrawer() {
  if (!document.body.classList.contains('drawer-open')) return; // ook op desktop aangeroepen: dan geen focus verplaatsen
  const inside = $('#side').contains(document.activeElement);
  document.body.classList.remove('drawer-open');
  $('#btn-menu').setAttribute('aria-expanded', 'false');
  for (const e of behindDrawer()) e.inert = false;
  if (inside) $('#btn-menu').focus();
}

export function selectList(name) {
  state.list = name;
  state.showDone = false;
  state.showTrash = false;
  state.showToday = false;
  closeDrawer();
  render();
}

/**
 * Sprongen via een lijstpilletje, oudste eerst: de weergave waar je vandaan kwam. Elke sprong is een eigen stap in de
 * geschiedenis ({ jump: n }), zodat terug (ook de Android-terugknop) naar Alle, Afgerond of de vorige lijst gaat in
 * plaats van de app te sluiten. app.js zet bij terug de weergave terug en ruimt de stappen op bij een klik in de zijbalk.
 * @type {{ list: string | null, showDone: boolean, showTrash: boolean, showToday: boolean }[]}
 */
export const jumps = [];

/** Naar de lijst van een pilletje, met een stap in de geschiedenis terug naar waar je was. */
export function jumpToList(name) {
  jumps.push({ list: state.list, showDone: state.showDone, showTrash: state.showTrash, showToday: state.showToday });
  if (state.selected) selectTask(null, { push: false }); // net als een lijst kiezen in de zijbalk: het paneel gaat dicht
  history.pushState({ jump: jumps.length }, '');
  selectList(name);
}

/**
 * De lijst van een taak als pilletje in de kleur van die lijst. Waar het kan, is het een knop die die lijst opent
 * (zonder de taak te openen of af te vinken); anders, of als je al in die lijst staat, alleen een label.
 * @param {string} name
 * @param {string[]} [names] de lijstnamen, als de aanroeper ze al heeft
 */
export function listPill(name, names = listNames()) {
  const target = pillTarget(name, names, state);
  const label = target ? t('render.open_list', { list: target }) : null;
  const pill = target
    ? el('button', {
      class: 'lpill', type: 'button', title: label, 'aria-label': label,
      onclick: (e) => { e.stopPropagation(); jumpToList(target); },
    }, name)
    : el('span', { class: 'lpill' }, name);
  const color = listColor(name, names);
  if (color) pill.style.setProperty('--lc', color); // CSSOM: geen style-attribuut (CSP)
  return pill;
}

export function selectDone() {
  state.showDone = true;
  state.doneLoading = true;
  state.showTrash = false;
  state.showToday = false;
  closeDrawer();
  render();
  load();
}

export function selectTrash() {
  state.showTrash = true;
  state.showDone = false;
  state.showToday = false;
  state.trash = null;
  closeDrawer();
  render();
  loadTrash();
}

/** Het scherm Vandaag (today.js). De gekozen lijst blijft staan: Taken (de balk onderin) en terug gaan daarheen. */
export function selectToday() {
  state.showToday = true;
  state.showDone = false;
  state.showTrash = false;
  closeDrawer();
  render();
}

/** Zijbalk (en uitschuifmenu), mobiele titel en het invoerveld, passend bij de gekozen lijst. */
export function renderSidebar() {
  hideMore(); // de knoppen worden hieronder vervangen
  // Tijdens het hernoemen blijft het invoerveld staan; de volgende render zet de rest recht.
  if ($('#side-lists .rename-input')) { updateHeader(); return; }
  const all = lists();
  // Met de instellingen open is geen lijst gekozen in de zijbalk; ⚙ Instellingen is dan gemarkeerd.
  const current = (name) => !settingsOpen() && !calendarOpen() && !helpOpen() && !managerOpen() && !state.showDone && !state.showTrash && !state.showToday && state.list === name;
  const item = (name, label, count, lead, shared = false) =>
    el('button', {
      class: 'item' + (current(name) ? ' on' : ''),
      'data-list': name ?? '',
      'aria-current': current(name) ? 'true' : false,
    }, lead, el('span', { class: 'name' }, label),
    // Een gedeelde lijst: het icoontje van delen naast de naam.
    shared ? el('span', { class: 'slist-ico', title: t('slist.shared_list'), 'aria-label': t('slist.shared_list'), role: 'img' }, icon('users', 'sm')) : null,
    el('span', { class: 'count' }, String(count)));
  // Een lijst die alleen afgeronde taken heeft staat er gewoon met 0.
  const total = all.reduce((n, l) => n + l.open, 0);
  const inbox = all.find((l) => l.name === 'Inbox');
  // Had een lijst de focus (Enter op een lijst, of een verversing terwijl je met Tab door de lijsten gaat), dan krijgt
  // dezelfde lijst hem na het opnieuw opbouwen terug; is die weg, dan de gekozen lijst.
  const side = $('#side-lists');
  const a = document.activeElement;
  const had = a instanceof HTMLElement && side.contains(a) ? (a.id ? { id: a.id } : { list: a.closest('[data-list]')?.getAttribute('data-list') ?? null }) : null;
  // Blokken: Alle en Inbox, dan de eigen lijsten (met Nieuwe lijst eronder, in #side-new), elk met een vaste kleur.
  // Bovenaan de wisselknop Vandaag | Taken (Q-43); op de telefoon met de balk onderin is dat de oude regel Vandaag
  // in het eerste blok (Q-41, zie .side-today-row in bottombar.css).
  side.replaceChildren(
    viewSwitch(),
    el('div', { class: 'side-grp' },
      todayRow(),
      item(null, t('ui.all'), total, icon('all')),
      inbox ? item(inbox.name, inbox.name, inbox.open, icon('inbox')) : null,
      managerItem()),
    el('p', { class: 'side-h' }, t('ui.lists')),
    el('div', { class: 'side-grp side-mine' }, ...all.filter((l) => l !== inbox).map((l) => item(l.name, l.name, l.open, dot(l.name, all.map((x) => x.name)), !!l.shared))),
  );
  if (had && (!document.activeElement || document.activeElement === document.body)) {
    const items = /** @type {HTMLElement[]} */ ([...side.querySelectorAll('button.item')]);
    const back = had.id ? items.find((b) => b.id === had.id) : items.find((b) => b.dataset.list === had.list);
    (back ?? side.querySelector('button.item.on') ?? items[0])?.focus({ preventScroll: true });
  }
  updateHeader();
}

/** Staat er een pagina voor (Instellingen, Kalender, Help, Tickmanager)? Dan is geen van beide vakken gekozen. */
const pageOpen = () => settingsOpen() || calendarOpen() || helpOpen() || managerOpen();

/**
 * Wisselknop Vandaag | Taken (Q-43), zoals het eerste vak van de balk onderin op de telefoon. Vandaag is geen lijst (geen
 * data-list); het getal is dat van het icoon, rood als er iets te laat is. Taken gaat naar de lijst die je had (Alle als
 * je er geen had). De klikken zitten in setupSidebar (en de geschiedenis in app.js, net als Afgerond).
 */
function viewSwitch() {
  const today = state.showToday && !pageOpen();
  const tasks = !state.showToday && !state.showDone && !state.showTrash && !pageOpen();
  const { count, overdue } = dueCount(state.open, Date.now());
  return el('div', { id: 'side-switch', class: 'vswitch', role: 'group', 'aria-label': t('today.switch') },
    el('button', { type: 'button', id: 'btn-today', class: 'vs-btn' + (today ? ' on' : ''), 'aria-current': today ? 'true' : false },
      icon('sun'), el('span', { class: 'name' }, t('today.title')),
      count ? el('span', { class: 'vs-count' + (overdue ? ' late' : '') }, String(count)) : null),
    el('button', { type: 'button', id: 'btn-tasks', class: 'vs-btn' + (tasks ? ' on' : ''), 'aria-current': tasks ? 'true' : false },
      icon('checkbox'), el('span', { class: 'name' }, t('bb.tasks'))));
}

/**
 * Vandaag als regel boven Alle, zoals in Q-41: alleen te zien op de telefoon met de balk onderin (daar staat de
 * wisselknop al onderin). Klikt #btn-today aan, zodat de geschiedenis hetzelfde gaat.
 */
function todayRow() {
  const on = state.showToday && !pageOpen();
  const { count, overdue } = dueCount(state.open, Date.now());
  return el('button', { type: 'button', class: 'item side-today-row' + (on ? ' on' : ''), 'aria-current': on ? 'true' : false },
    icon('sun'), el('span', { class: 'name' }, t('today.title')),
    el('span', { class: 'count' + (overdue ? ' late' : '') }, count ? String(count) : ''));
}

/**
 * Naar het takenscherm: de lijst die je had (of Alle), via de knop van die lijst in de zijbalk, zodat de geschiedenis
 * gaat zoals daar (app.js). Ook voor de wisselknop in de kopregel (tablet, smal venster).
 */
export function showTasks() {
  const list = /** @type {HTMLElement[]} */ ([...document.querySelectorAll('#side-lists button[data-list]')]);
  (list.find((b) => b.dataset.list === (state.list ?? '')) ?? list.find((b) => !b.dataset.list))?.click();
}

/**
 * Tickmanager: een vast item onder Inbox, geen lijst (geen data-list: kiest geen lijst en is geen plek om op te slepen).
 * De klik zit in app.js. Gemarkeerd zolang de pagina open is, zoals Instellingen.
 */
function managerItem() {
  if (!reviewPrefsOf(CONFIG).on) return null;
  const n = staleCount();
  const on = managerOpen();
  return el('button', { type: 'button', id: 'btn-manager', class: 'item' + (on ? ' on' : ''), 'aria-current': on ? 'true' : false },
    icon('bolt', 'mgr-ico'), el('span', { class: 'name' }, t('mgr.title')), el('span', { class: 'count' }, n ? String(n) : ''));
}

/** Het kleurbolletje van een eigen lijst (de kleur volgt uit de naam, zie listColor). */
function dot(name, names) {
  const span = el('span', { class: 'dot', 'aria-hidden': 'true' });
  span.style.setProperty('--dot', listColor(name, names) ?? ''); // CSSOM: geen style-attribuut (CSP)
  return span;
}

const settingsOpen = () => document.body.classList.contains('settings-open');
const calendarOpen = () => document.body.classList.contains('calendar-open');
const helpOpen = () => document.body.classList.contains('help-open');
const managerOpen = () => document.body.classList.contains('manager-open');

function updateHeader() {
  const open = settingsOpen();
  const cal = calendarOpen();
  const help = helpOpen();
  const mgr = managerOpen();
  // De wisselknop in de kopregel (tablet, smal venster): dezelfde stand en hetzelfde getal als die in de zijbalk.
  const onToday = state.showToday && !pageOpen();
  const onTasks = !state.showToday && !state.showDone && !state.showTrash && !pageOpen();
  $('#top-today').classList.toggle('on', onToday);
  $('#top-today').setAttribute('aria-current', String(onToday));
  $('#top-tasks').classList.toggle('on', onTasks);
  $('#top-tasks').setAttribute('aria-current', String(onTasks));
  const due = dueCount(state.open, Date.now());
  const dueEl = /** @type {HTMLElement} */ ($('#top-today .vs-count'));
  dueEl.textContent = due.count ? String(due.count) : '';
  dueEl.hidden = !due.count;
  dueEl.classList.toggle('late', !!due.overdue);
  $('#btn-done').setAttribute('aria-pressed', String(state.showDone && !open && !cal && !help && !mgr));
  $('#btn-trash').setAttribute('aria-pressed', String(state.showTrash && !open && !cal && !help && !mgr));
  $('#btn-calendar').setAttribute('aria-pressed', String(cal));
  $('#btn-help')?.setAttribute('aria-pressed', String(help));
  $('#btn-settings')?.setAttribute('aria-pressed', String(open));
  $('#btn-gear')?.setAttribute('aria-pressed', String(open));
  $('#title').textContent = open ? (document.body.classList.contains('accounts-open') ? t('acc.title') : t('set.title')) : cal ? t('cal.title') : help ? t('help.title') : mgr ? t(CONFIG.aiManager ? 'aim.title' : 'mgr.title') // aimanager: het scherm heet Opruimen, zoals de tab
    : state.showToday ? t('today.title') : state.showTrash ? t('ui.trash') : state.showDone ? t('ui.completed') : state.list ?? t('ui.all');
  // Alleen een eigen lijst heeft een menu achter de titel; Alle, Inbox en de andere weergaven niet.
  /** @type {HTMLButtonElement} */ ($('#title')).disabled = open || cal || help || mgr || state.showToday || state.showTrash || state.showDone || !state.list || state.list === 'Inbox';
  // Afgerond toont alle lijsten; een nieuwe taak gaat daar naar Inbox, net als bij Alle.
  // In Vandaag krijgt een nieuwe taak zonder eigen tijd een tijd vandaag (zie composer.js) en gaat hij naar Inbox.
  $('#add-title').placeholder = state.showToday ? t('today.add_placeholder')
    : state.list && !state.showDone && !state.showTrash ? t('sidebar.add_to_list', { list: state.list }) : t('ui.new_task_placeholder');
  // Geen nieuwe taak in Afgerond, de prullenbak, de help of de Tickmanager, en niet tijdens zoeken (de lijst toont dan alleen treffers).
  $('#add').hidden = help || mgr || state.showDone || state.showTrash || !!state.query.trim();
  // De ronde +-knop (mobiel) onder dezelfde voorwaarde, en ook niet in de instellingen of de kalender (daar is geen invoerveld).
  $('#fab').hidden = $('#add').hidden || open || cal;
  // De oranje knop van de Tickmanager (mobiel, links van de +): naar de pagina, met het aantal oude taken.
  const n = staleCount();
  const fab = $('#mgr-fab');
  fab.hidden = !reviewPrefsOf(CONFIG).on || help || mgr || open || cal || state.showTrash || state.showDone || !!state.query.trim();
  const label = n ? t(n === 1 ? 'mgr.open_count_one' : 'mgr.open_count', { n }) : t('mgr.open');
  fab.setAttribute('aria-label', label);
  fab.title = label;
  const badge = /** @type {HTMLElement} */ (fab.querySelector('.mgr-badge'));
  badge.textContent = n ? String(n) : '';
  badge.hidden = !n;
}

const listButton = (e) => e.target.closest('button[data-list]');
const hasMenu = (b) => b && b.dataset.list && b.dataset.list !== 'Inbox';

// ⋯ bij hover (alleen met een muis): één zwevend knopje, omdat een knop in een knop niet kan.
let more = null;
let moreFor = null;
function hideMore() { if (more) more.hidden = true; moreFor = null; }
function showMore(b) {
  if (!more) {
    more = el('button', { class: 'list-more', type: 'button', 'aria-label': t('lists.menu'), 'aria-haspopup': 'menu', hidden: true,
      onclick: () => { if (moreFor) contextHandler(moreFor.dataset.list, moreFor); } }, '⋯');
    more.addEventListener('pointerleave', (e) => { if (!e.relatedTarget?.closest?.('#side-lists')) hideMore(); });
    document.body.append(more);
  }
  const r = b.getBoundingClientRect();
  more.style.left = r.right - 34 + 'px';
  more.style.top = r.top + 3 + 'px';
  more.style.height = r.height - 6 + 'px';
  more.hidden = false;
  moreFor = b;
}

// Lang drukken (mobiel) opent het lijstmenu; de klik die erop volgt mag de lijst niet kiezen.
const LONG_PRESS_MS = 500;
let pressTimer = 0;
let pressed = false;
let opened = { name: '', at: 0 };

/** Opent het lijstmenu, maar niet twee keer kort na elkaar voor dezelfde lijst (lang drukken plus contextmenu). */
function openMenu(b) {
  const name = b.dataset.list;
  if (opened.name === name && Date.now() - opened.at < 1000) return;
  opened = { name, at: Date.now() };
  contextHandler(name, b);
}

/** Koppelt de knoppen. Pas aanroepen vanuit app.js: render.js en dit bestand importeren elkaar. */
export function setupSidebar() {
  const side = $('#side-lists');
  side.addEventListener('click', (e) => {
    if (pressed) { pressed = false; return; }
    if (e.target instanceof Element && e.target.closest('#btn-today')) { selectToday(); return; }
    if (e.target instanceof Element && e.target.closest('.side-today-row')) { $('#btn-today').click(); return; }
    if (e.target instanceof Element && e.target.closest('#btn-tasks')) { showTasks(); return; }
    const b = listButton(e);
    if (b) selectList(b.dataset.list || null);
  });
  side.addEventListener('contextmenu', (e) => {
    const b = listButton(e);
    if (!hasMenu(b)) return;
    e.preventDefault();
    // Android stuurt bij lang drukken ook zelf een contextmenu: dat is hetzelfde drukken, dus één menu.
    if (start || pressed) { cancelPress(); pressed = true; }
    openMenu(b);
  });
  side.addEventListener('pointerover', (e) => {
    if (e.pointerType !== 'mouse') return;
    const b = listButton(e);
    if (hasMenu(b)) { if (b !== moreFor) showMore(b); } else hideMore();
  });
  side.addEventListener('pointerleave', (e) => { if (!e.relatedTarget?.closest?.('.list-more')) hideMore(); });
  // Het ⋯ staat vast op het scherm en zou bij scrollen naast een andere lijst blijven hangen.
  $('#side').addEventListener('scroll', hideMore, { passive: true });

  let start = null;
  const cancelPress = () => { clearTimeout(pressTimer); start = null; };
  side.addEventListener('pointerdown', (e) => {
    const b = listButton(e);
    if (e.pointerType !== 'touch' || !hasMenu(b)) return;
    pressed = false;
    start = { x: e.clientX, y: e.clientY };
    pressTimer = setTimeout(() => { pressed = true; start = null; openMenu(b); }, LONG_PRESS_MS);
  });
  side.addEventListener('pointermove', (e) => {
    if (start && Math.hypot(e.clientX - start.x, e.clientY - start.y) > 10) cancelPress();
  });
  for (const type of ['pointerup', 'pointercancel']) side.addEventListener(type, cancelPress);
  // Blijft het drukken zonder klik (vinger weggesleept), dan niet de volgende klik opeten.
  side.addEventListener('pointerup', () => setTimeout(() => { pressed = false; }, 400));

  $('#btn-menu').addEventListener('click', openDrawer);
  // Breder geworden met het menu open: de zijbalk staat dan vast, dus niets meer inert laten.
  matchMedia('(min-width: 1024px)').addEventListener('change', (e) => { if (e.matches) closeDrawer(); });
  $('.scrim').addEventListener('click', closeDrawer);
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeDrawer(); });

  $('#top-today').addEventListener('click', () => $('#btn-today').click());
  $('#top-tasks').addEventListener('click', showTasks);
  $('#btn-done').addEventListener('click', selectDone);
  $('#btn-trash').addEventListener('click', selectTrash);

  // "+ Nieuwe lijst" wordt op zijn plek een invoerveld.
  const button = $('#btn-newlist');
  const input = $('#newlist-input');
  const stop = () => { input.hidden = true; input.value = ''; button.hidden = false; };
  button.addEventListener('click', () => {
    button.hidden = true;
    input.hidden = false;
    input.focus();
  });
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') { e.stopPropagation(); stop(); return; }
    if (e.key !== 'Enter') return;
    e.preventDefault();
    const value = input.value.trim();
    stop();
    if (!value) return;
    state.list = createList(value);
    state.showDone = false;
    state.showTrash = false;
    state.showToday = false;
    closeDrawer();
    render();
    $('#add-title').focus();
  });
  input.addEventListener('blur', stop);
}
