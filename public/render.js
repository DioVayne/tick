import { isCouple } from './confetti.js';
import { celebrate } from './celebrate.js';
import { copyMeta } from './copies.js';
import { bindTitle, renderDetail, selectTask, titleOf } from './detail.js';
import { autoGrow } from './editor.js';
import { icon } from './icons.js';
import { dateLocale, t, t as tr } from './i18n.js'; // tr waar t al een taak is
import { plainText } from './markdown.js';
import { toHash } from './route.js';
import { listPill, renderSidebar } from './sidebar.js';
import { UNDO_MS, claimedByOther, indexed, listNames, lists, openKids, searchDone, sharedOf, state, taskById, toggleDone, update, wantDoneHits } from './store.js';
import { renderTrash, shareLabel, shareNames } from './trash.js';
import { renderInvites } from './share.js';
import { claimControl, doneBlock } from './sharedlist.js';
import { deleteWithUndo, enableSwipe, swipedAway } from './swipe.js';
import { dueTasks } from './badge.js';
import { todaySections } from './today.js';
import { waits } from './condwait.js'; // condall
import { durationMeta } from './aiduration.js'; // aiduration
import { fromWallInput, getTimeZone, toWallInput, zonedFormat } from './repeat.js';

export const $ = (s) => document.querySelector(s);

/** Of `e` in beeld kan zijn (niet display: none). Een oude Android System WebView (vóór 105) heeft geen checkVisibility. */
const isShown = (/** @type {Element} */ e) => (e.checkVisibility ? e.checkVisibility() : e.getClientRects().length > 0);

export function el(tag, props = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === 'class') e.className = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (v !== false && v != null) e.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids.flat()) if (k != null) e.append(k);
  return e;
}

export function status(msg) {
  $('#status').textContent = msg || '';
}

// Melding die even onderin verschijnt en vanzelf weer verdwijnt: standaard een fout, met kind 'ok' een bevestiging.
const toastEl = el('div', { class: 'toast', role: 'alert', hidden: true });
document.body.append(toastEl);
let toastTimer;
/** @param {string} msg @param {'ok'} [kind] */
// Met action ({ label, run, ms }) staat er een knop naast, bijvoorbeeld "Ongedaan maken".
export function toast(msg, kind, action) {
  toastEl.replaceChildren(el('span', {}, msg));
  if (action) {
    toastEl.append(el('button', { type: 'button', onclick: () => { toastEl.hidden = true; action.run(); } }, action.label));
  }
  toastEl.classList.toggle('ok', kind === 'ok');
  toastEl.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { toastEl.hidden = true; }, action?.ms ?? 4000);
}

/**
 * Afvinken of terugzetten. Staat de taak in beeld in de lijst, dan staat Annuleren op de taak zelf (onderin, zie
 * renderList); anders, zoals vanuit de rijweergave of de taak op een telefoon, een melding met "Ongedaan maken".
 */
export function checkOff(task) {
  const fresh = !task.done && !state.justDone.has(task.id);
  const row = document.querySelector(`#list li.task[data-id="${task.id}"]`);
  const inView = !!row && isShown(row) && (wide.matches || !document.body.classList.contains('task-open'));
  toggleDone(task);
  if (!fresh || inView) return;
  toast(tr('render.checked_off'), 'ok', {
    label: tr('render.undo'), ms: UNDO_MS,
    run: () => { if (state.justDone.has(task.id)) toggleDone(task); },
  });
}

// ---------- tijd ----------
// Eén zone in de hele app: de ingestelde tijdzone (TIMEZONE, setTimeZone in repeat.js), ook als het apparaat in een
// andere zone staat. 'YYYY-MM-DDTHH:MM' is de wandklok in die zone (de vorm van de datumkiezer).
export const toLocalInput = (iso) => toWallInput(iso);
export const fromLocalInput = (v) => fromWallInput(v);
// Eén formatter per taal en zone: een nieuwe per taak met een datum is merkbaar traag.
let fmtCache = { key: '', f: /** @type {Intl.DateTimeFormat | null} */ (null) };
export const fmt = (iso) => {
  const key = `${dateLocale()}|${getTimeZone()}`;
  if (fmtCache.key !== key) {
    fmtCache = { key, f: zonedFormat(dateLocale(), { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) };
  }
  return /** @type {Intl.DateTimeFormat} */ (fmtCache.f).format(new Date(iso));
};
// Alleen de tijd (Vandaag: de dag staat er al boven) en de hele datum (bovenaan Vandaag).
let timeCache = { key: '', f: /** @type {Intl.DateTimeFormat | null} */ (null), day: /** @type {Intl.DateTimeFormat | null} */ (null) };
const fmts = () => {
  const key = `${dateLocale()}|${getTimeZone()}`;
  if (timeCache.key !== key) {
    timeCache = { key, f: zonedFormat(dateLocale(), { hour: '2-digit', minute: '2-digit' }), day: zonedFormat(dateLocale(), { weekday: 'long', day: 'numeric', month: 'long' }) };
  }
  return /** @type {{ f: Intl.DateTimeFormat, day: Intl.DateTimeFormat }} */ (timeCache);
};
const fmtTime = (iso) => fmts().f.format(new Date(iso));
const fmtDay = (ms) => fmts().day.format(new Date(ms));

// ---------- zoeken ----------
const norm = (s) => s.toLowerCase();

function matches(t, q) {
  return norm(t.title).includes(q) || norm(t.description).includes(q);
}

/** Tekst met elke treffer van de zoekterm in een <mark>, als losse nodes (geen innerHTML). */
function highlight(text) {
  const q = norm(state.query.trim());
  if (!q) return [text];
  const out = [];
  const lower = norm(text);
  let i = 0;
  for (let j = lower.indexOf(q); j !== -1; j = lower.indexOf(q, i)) {
    if (j > i) out.push(text.slice(i, j));
    out.push(el('mark', {}, text.slice(j, j + q.length)));
    i = j + q.length;
  }
  if (i < text.length) out.push(text.slice(i));
  return out;
}

/** Stukje omschrijving: de eerste regel, of bij zoeken het stuk rond de treffer. */
function snippet(description) {
  const q = norm(state.query.trim());
  const j = q ? norm(description).indexOf(q) : -1;
  if (j === -1) return description.split('\n')[0].slice(0, 60);
  const start = Math.max(0, j - 20);
  const part = description.slice(start, start + 60).replace(/\s+/g, ' ');
  return (start > 0 ? '…' : '') + part + (start + 60 < description.length ? '…' : '');
}

// ---------- weergave ----------

/**
 * "Wordt opgeslagen…" als er na 2 seconden nog iets niet bij de server is; offline meteen "offline" of "Nog niet
 * opgeslagen – geen verbinding". De regel staat onder in de kopbalk, in ruimte die er altijd is (Q-119): komt of gaat hij,
 * dan schuift er niets. Hij is altijd aanwezig, soms leeg: een schermlezer leest alleen dan elke verandering voor.
 */
let slowTimer = null;
let slow = false;
function renderNet() {
  const waiting = state.pending > 0;
  if (!waiting || state.offline) { clearTimeout(slowTimer); slowTimer = null; slow = false; }
  else if (!slow && !slowTimer) slowTimer = setTimeout(() => { slowTimer = null; slow = true; renderNet(); }, 2000);
  const text = state.offline ? t(waiting ? 'render.pending_offline' : 'render.offline') : waiting && slow ? t('render.pending') : '';
  const net = $('#net');
  if (net.textContent !== text) net.textContent = text;
  net.classList.toggle('offline', state.offline);
}

// Desktop: de gekozen taak heeft in de lijst een titelveld, zoals in TickTick. Klik je op een titel, dan staat de
// cursor meteen op de plek waar je klikte.
let rebuilding = false; // de lijst wordt opnieuw opgebouwd: de blur van het oude veld is geen "klaar met typen"

function titleField(t) {
  const f = el('textarea', { class: 'title title-edit', rows: '1', 'aria-label': tr('detail.title'), 'aria-current': 'true', maxlength: '500', enterkeyhint: 'done' });
  f.value = titleOf(t);
  bindTitle(f, t.id, { skipBlur: () => rebuilding });
  return f;
}

/** Hoeveel tekens van de titelknop vóór het klikpunt staan (een klik met het toetsenbord: het einde). */
function clickOffset(button, e) {
  const pos = document.caretPositionFromPoint?.(e.clientX, e.clientY);
  const range = pos ? null : document.caretRangeFromPoint?.(e.clientX, e.clientY);
  const node = pos ? pos.offsetNode : range?.startContainer;
  if (!node || !button.contains(node)) return button.textContent.length;
  const before = document.createRange();
  before.setStart(button, 0);
  before.setEnd(node, pos ? pos.offset : range.startOffset);
  return before.toString().length;
}

function openTask(e, id) {
  const at = wide.matches ? clickOffset(e.currentTarget, e) : null;
  selectTask(id);
  const f = at == null ? null : $('#list .title-edit');
  if (!f) return;
  f.focus({ preventScroll: true });
  f.setSelectionRange(at, at);
}

// Wat in een taakrij zelf iets doet (vinkje, titel, Annuleren, losmaken, meenemen, het titelveld…): daar geen "taak openen".
const ROW_OWN = 'button, a, input, textarea, select, label, [contenteditable], .grip';

/**
 * Een klik ergens anders op de taak (de metaregel met bel en tijd, de omschrijving, het lijstpilletje, de lege ruimte)
 * opent hem ook, net als een klik op de titel. Niet in een subtaak: die heeft haar eigen li.
 * @param {HTMLElement} li @param {string} id
 */
export function openFromRow(li, id) {
  li.classList.add('opens');
  li.addEventListener('click', (e) => {
    if (!(e.target instanceof Element) || e.target.closest('li.task') !== li || e.target.closest(ROW_OWN)) return;
    if (!getSelection()?.isCollapsed) return; // tekst geselecteerd, geen klik
    selectTask(id);
  });
  return li;
}

/**
 * "2/4" bij een hoofdtaak met subtaken: afgerond van alle. De server telt de afgeronde (`sub_done`, die staan niet in de
 * lijst); de open subtaken, ook de net lokaal afgevinkte, tellen we uit wat we hebben, zodat het ook offline klopt.
 */
function subCount(t) {
  if (t.parent_id) return null;
  const kids = openKids(t.id);
  const base = t.sub_done ?? 0;
  const total = base + kids.length;
  if (!total) return null;
  const done = base + kids.filter((k) => k.done).length;
  return el('span', { class: 'subcount', title: tr('render.subs_progress', { done, total }), 'aria-label': tr('render.subs_progress', { done, total }) }, `${done}/${total}`);
}

function taskItem(t, children) {
  const selected = state.selected === t.id;
  const pending = state.justDone.get(t.id);
  const done = t.done || !!pending;
  const li = el('li', { class: 'task' + (done ? ' done' : '') + (pending ? ' pending' : '') + (selected ? ' sel' : ''), 'data-id': t.id });
  openFromRow(li, t.id);
  // Op naam van een ander (in een gedeelde lijst): alleen die vinkt hem af.
  const locked = claimedByOther(t);
  const lockedBy = locked ? (t.claimed_by ?? taskById(t.parent_id)?.claimed_by) : null;
  const row = el('div', { class: 'row' },
    done || state.query.trim() || state.showToday ? null : el('span', { class: 'grip', 'aria-hidden': 'true', title: tr('render.drag'), 'aria-label': tr('render.drag') }, '⋮⋮'),
    el('button', {
      class: 'check', role: 'checkbox', 'aria-checked': String(done), disabled: locked,
      'aria-label': lockedBy ? tr('slist.claimed_by', { name: lockedBy.name })
        : tr(state.justDone.has(t.id) ? 'render.undo_named' : t.done ? 'render.reopen_named' : 'render.check_named', { title: t.title }),
      title: lockedBy ? tr('slist.claimed_by', { name: lockedBy.name }) : false,
      onclick: (e) => { if (!done) celebrate(e.currentTarget, isCouple(t.share ?? state.open.find((p) => p.id === t.parent_id)?.share)); checkOff(t); },
    }),
    // Q-41: in de takenlijst een sterretje bij een taak die vandaag af moet (die staat ook in Vandaag; nooit twee keer op één scherm).
    !done && !state.showToday && !state.showDone && dueInfo().ids.has(t.id) ? starMark() : null,
    selected && !done && wide.matches ? titleField(t)
      : el('button', { class: 'title', 'aria-current': selected ? 'true' : false, onclick: (e) => openTask(e, t.id) }, ...highlight(t.title)),
    done ? null : subCount(t),
    // Waar taken uit meer lijsten samen staan (Alle, Afgerond): de lijst als pilletje in zijn kleur. Subtaken volgen hun hoofdtaak.
    !t.parent_id && (!state.list || state.showDone || state.showToday) ? listPill(t.list, pillNames ??= listNames()) : null,
    // Rechts in de rij; een klik maakt de taak los.
    t.pinned && !t.parent_id && !done
      ? el('button', { class: 'pinned', type: 'button', title: tr('render.pinned'), 'aria-label': tr('render.pinned'), onclick: () => update(t.id, { pinned: false }) }, icon('pin', 'sm'))
      : null,
    pending ? el('button', {
      class: 'undo', type: 'button', 'aria-label': tr('render.undo_named', { title: t.title }),
      onclick: () => { if (state.justDone.has(t.id)) toggleDone(t); },
    }, tr('render.cancel')) : null,
  );
  li.append(row);
  if (pending) {
    // Aftelbalkje: loopt leeg in UNDO_MS. Een nieuwe render bouwt de rij opnieuw, dus hij begint waar hij was.
    const bar = el('span', { class: 'undo-bar', 'aria-hidden': 'true' });
    bar.style.setProperty('--undo-ms', UNDO_MS + 'ms');
    bar.style.setProperty('--elapsed', Math.min(UNDO_MS, Date.now() - (pending.at ?? Date.now())) + 'ms');
    li.append(bar);
  }

  const meta = [];
  // Gedeelde lijst: wie het meeneemt, vooraan in de metaregel (alleen bij een open hoofdtaak). Wie de taak per taak
  // deelt zonder lid te zijn, heeft hem in een eigen lijst (geen sharedOf) en neemt hem niet mee.
  if (t.shared_list && sharedOf(t.list) && !t.parent_id && !done) meta.push(claimControl(t));
  // Een doorgeschoven herhaling (net afgevinkt, nog open) toont meteen de volgende keer; de rij houdt zo ook zijn hoogte.
  // Condall (Q-48): na de tijd nog wachten op een plek of trigger is niet te laat: grijs "vanaf …".
  const wait = !done && waits(t, Date.now());
  if (t.remind_at && (!done || !t.done)) {
    const at = Date.parse(t.remind_at);
    const past = at < Date.now() && !wait;
    // Vóór vandaag: te laat (rood). In Vandaag staat dat al in het kopje, en bij een taak van vandaag alleen de tijd.
    const late = !done && !t.parent_id && at < dueInfo().start && !wait;
    const time = state.showToday && !late && at >= dueInfo().start ? fmtTime(t.remind_at) : fmt(t.remind_at);
    const when = wait ? tr('condall.wait_from', { when: time }) : time; // condall
    meta.push(el('span', { class: 'bell' + (past ? ' past' : '') + (late ? ' late' : '') }, icon('bell', 'sm'), when,
      late && !state.showToday ? ` · ${tr('today.late_short')}` : null, t.repeat ? icon('repeat', 'sm') : null));
  }
  if (t.location && !t.location_notified && !done) {
    const place = t.location.more?.length ? tr('places.and_more', { name: t.location.name, n: String(t.location.more.length) }) : t.location.name;
    meta.push(el('span', { class: 'loc' + (wait ? ' wait' : '') }, icon('place', 'sm'), wait ? tr('condall.wait_place', { place }) : place)); // wait: condall
  } else if (wait && !t.location) meta.push(el('span', { class: 'loc wait' }, icon('bolt', 'sm'), tr('condall.wait_trigger'))); // condall
  // Q-51: wacht op een Home Assistant-trigger (ha_wait van de server): de bliksem, zoals de stap in het paneel. Zegt
  // de regel hierboven al "wacht op trigger", dan niet nog eens.
  if (t.ha_wait && !done && !(wait && !t.location)) {
    const label = tr('render.ha_wait');
    meta.push(el('span', { class: 'ha', role: 'img', title: label, 'aria-label': label }, icon('bolt', 'sm')));
  }
  // In een gedeelde lijst is elke taak gedeeld met de leden; dat staat al bij de lijst.
  if (t.share && !t.shared_list) {
    const label = shareLabel(t);
    const names = shareNames(t) || label;
    meta.push(el('span', { class: 'shared', title: label, 'aria-label': label }, icon('users', 'sm'), names));
  }
  if (!t.parent_id && t.copies) meta.push(...copyMeta(t));
  // aiduration: hoe lang de taak duurt ("±45 min" geschat, anders "30 min"), alleen bij een open taak.
  if (!done && !t.done) { const dur = durationMeta(t); if (dur) meta.push(dur); }
  if (t.attachments?.length) {
    const label = tr('att.count', { n: t.attachments.length });
    meta.push(el('span', { class: 'att', title: label, 'aria-label': label }, icon('clip', 'sm'), String(t.attachments.length)));
  }
  // Zonder markdowntekens; zoeken gebeurt wel in de ruwe tekst.
  const plain = t.description ? plainText(t.description) : '';
  if (plain.trim()) meta.push(el('span', {}, ...highlight(snippet(plain))));
  if (meta.length) li.append(el('div', { class: 'meta' }, ...meta));

  if (children && children.length) {
    const ul = el('ul', { class: 'tasks sub', 'data-parent': t.id });
    // Een net afgevinkte subtaak zakt naar onderen binnen haar hoofdtaak.
    const sunk = (c) => Number(state.justDone.has(c.id) && !!c.done);
    [...children].sort((a, b) => sunk(a) - sunk(b)).forEach((c) => ul.append(taskItem(c)));
    li.append(ul);
  }
  if (!done && !state.showDone) enableSwipe(li, t);
  return li;
}

// De lijstnamen voor de kleuren: één keer per render, niet per taak.
let pillNames = null;
// De taken voor vandaag (sterretje) en het begin van vandaag (te laat): ook één keer per render.
let dueNow = /** @type {{ ids: Set<string>, start: number } | null} */ (null);
const dueInfo = () => {
  if (!dueNow) {
    const { tasks, today } = dueTasks(state.open, Date.now());
    dueNow = { ids: new Set(tasks.map((x) => x.id)), start: today };
  }
  return dueNow;
};

/** Het sterretje voor een taak die vandaag af moet. */
function starMark() {
  const label = tr('today.star');
  return el('span', { class: 'star', role: 'img', 'aria-label': label, title: label }, icon('star', 'sm'));
}

/** De taken zonder parent in de lijst zelf: een subtaak zonder haar parent staat los. */
function topTasks(tasks) {
  const ids = new Set(tasks.map((t) => t.id));
  return tasks.filter((t) => !t.parent_id || !ids.has(t.parent_id));
}

/** Een <ul> met de taken, subtaken onder hun parent (als die erbij is). */
function taskList(tasks, cls = 'tasks') {
  const byParent = new Map();
  for (const t of tasks) if (t.parent_id) (byParent.get(t.parent_id) ?? byParent.set(t.parent_id, []).get(t.parent_id)).push(t);
  const ul = el('ul', { class: cls, 'data-parent': '' });
  topTasks(tasks).forEach((t) => ul.append(taskItem(t, byParent.get(t.id))));
  return ul;
}

/** Vastgepinde hoofdtaken staan bovenaan, elk deel in zijn eigen volgorde. */
const pinnedOf = (t) => !!t?.pinned && !t.parent_id;

/**
 * De boomlijn van de subtaken (zie style.css) loopt in één stuk onder het midden van het vinkje van de hoofdtaak tot de
 * laatste subtaak, met een takje naar het vinkje van elke subtaak. Waar die staan hangt af van het greepje en de lettergrootte, dus we meten ze.
 */
function alignBranches(root) {
  // Eerst alles meten, dan pas schrijven: een stijl zetten tussen twee metingen laat de browser de hele lijst opnieuw
  // opmaken (bij 150 hoofdtaken met subtaken ruim 3 seconden). De lijnen zijn absoluut geplaatst (style.css), dus
  // het schrijven verschuift niets aan wat er gemeten is.
  /** @type {[HTMLElement, string, string][]} */
  const writes = [];
  for (const ul of /** @type {NodeListOf<HTMLElement>} */ (root.querySelectorAll('ul.sub'))) {
    const mark = ul.parentElement.querySelector(':scope > .row > .check');
    if (!mark) continue;
    const u = ul.getBoundingClientRect(), m = mark.getBoundingClientRect();
    const bx = m.left + m.width / 2 - u.left;
    const up = Math.max(0, u.top - m.bottom - 3);
    writes.push([ul, '--bx', bx + 'px'], [ul, '--up', up + 'px']);
    const rows = /** @type {HTMLElement[]} */ ([...ul.querySelectorAll(':scope > li > .row')]);
    for (const row of rows) {
      const c = row.querySelector(':scope > .check')?.getBoundingClientRect();
      if (c) writes.push([row, '--ew', Math.max(4, c.left - u.left - bx - 2) + 'px']);
    }
    const last = rows[rows.length - 1]?.getBoundingClientRect();
    if (last) writes.push([ul, '--ly', Math.max(0, (last.top + last.bottom) / 2 - u.top + up) + 'px']);
  }
  for (const [e, prop, value] of writes) e.style.setProperty(prop, value);
}

/** Open taken, plus net afgevinkte die tijdens de ongedaan-maken-periode zichtbaar blijven. */
function openTasks() {
  const shown = state.open.filter((t) => (!t.done || state.justDone.has(t.id)) && !swipedAway(t));
  for (const { task } of state.justDone.values()) if (!shown.some((t) => t.id === task.id)) shown.push(task);
  return shown.sort((a, b) => Number(pinnedOf(b)) - Number(pinnedOf(a)) || a.position - b.position);
}

// Met opzoektabellen (store.indexed): subtaken, taken op id en de lijsten één keer per render in plaats van per rij.
export function render() {
  indexed(renderNow);
}

function renderNow() {
  renderNet();
  if (sorting && Sortable.active) { renderAfterSort = true; return; }
  renderAfterSort = false;
  renderSidebar();
  renderDetail(); // eerst: kan de keuze wissen als de taak elders verwijderd is
  writeHash();
  const root = $('#list');
  // Typ je in het titelveld van de lijst (opslaan rendert ook), dan blijven focus en cursor staan.
  const a = document.activeElement;
  const typing = a instanceof HTMLTextAreaElement && a.classList.contains('title-edit') && root.contains(a)
    ? { start: a.selectionStart, end: a.selectionEnd, dir: a.selectionDirection } : null;
  // Een andere knop in een taakrij (vinkje, titel, Annuleren…): na het opnieuw opbouwen dezelfde knop van dezelfde taak.
  const focus = !typing && a instanceof HTMLElement && root.contains(a) ? focusKey(root, a) : null;
  // Dezelfde weergave als de vorige keer en in beeld (verborgen, zoals achter de instellingen, staat alles op 0): wat
  // verschuift, glijdt (zie glide).
  const view = JSON.stringify([state.list, state.showDone, state.showTrash, state.showToday, state.query]);
  const before = view === lastView && isShown(root) ? rowTops(root) : null;
  rebuilding = true;
  try { renderList(root); } finally { rebuilding = false; pillNames = null; dueNow = null; }
  alignBranches(root);
  const shown = isShown(root);
  const after = shown ? rowTops(root) : new Map(); // nieuwe rijen: nog zonder animatie
  if (before && shown) glide(root, before, after);
  layout = after;
  lastView = shown ? view : '';
  if (focus) restoreFocus(root, focus);
  const f = root.querySelector('.title-edit');
  if (!(f instanceof HTMLTextAreaElement)) return;
  autoGrow(f);
  if (!typing) return;
  f.focus({ preventScroll: true });
  f.setSelectionRange(typing.start, typing.end, typing.dir);
}

// De knoppen van een taakrij, op volgorde van voorkeur als de knop zelf weg is (Annuleren na ongedaan maken: het vinkje).
const ROW_CONTROLS = ['check', 'title', 'undo', 'pinned', 'claim'];

/**
 * Wat de focus had, zo dat het na renderList terug te vinden is: de taak (data-id), welke knop van de rij, en de taken in
 * volgorde (voor een buurman als de taak zelf weg is). Iets buiten een taakrij: alleen de class en de positie.
 * @param {HTMLElement} root @param {HTMLElement} a
 */
function focusKey(root, a) {
  const li = a.closest('li.task[data-id]');
  const ids = [...root.querySelectorAll('li.task[data-id]')].map((x) => /** @type {HTMLElement} */ (x).dataset.id);
  if (!li) {
    const all = [...root.querySelectorAll('button, a[href], input, textarea, select, [tabindex]')];
    return { id: null, cls: a.className, index: all.indexOf(a), ids };
  }
  return { id: /** @type {HTMLElement} */ (li).dataset.id, cls: ROW_CONTROLS.find((c) => a.classList.contains(c)) ?? null, ids };
}

/**
 * Zet de focus terug na een nieuwe opbouw van de lijst, maar alleen als hij weg is (op <body> viel): wie intussen
 * zelf ergens anders heen ging, houden we niet tegen.
 * @param {HTMLElement} root @param {ReturnType<typeof focusKey>} key
 */
function restoreFocus(root, key) {
  const a = document.activeElement;
  if (a && a !== document.body) return;
  const usable = (/** @type {Element | null | undefined} */ e) =>
    e instanceof HTMLElement && !(/** @type {any} */ (e).disabled) && isShown(e) ? e : null;
  const inRow = (/** @type {string} */ id) => {
    const li = root.querySelector(`li.task[data-id="${CSS.escape(id)}"]`);
    if (!li) return null;
    const own = (/** @type {string} */ c) => usable(li.querySelector(`:scope > .row .${c}, :scope > .meta .${c}`));
    return (key.cls && own(key.cls)) || own('check') || own('title') || own('title-edit');
  };
  let target = null;
  if (key.id) {
    target = inRow(key.id);
    // De taak is weg (afgevinkt en verdwenen, elders verwijderd): de volgende taak, anders de vorige.
    const at = key.ids.indexOf(key.id);
    for (let i = 1; !target && (at + i < key.ids.length || at - i >= 0); i++) {
      target = (at + i < key.ids.length && inRow(key.ids[at + i])) || (at - i >= 0 && inRow(key.ids[at - i])) || null;
    }
  } else {
    const all = [...root.querySelectorAll('button, a[href], input, textarea, select, [tabindex]')];
    // Dezelfde plek met dezelfde soort knop (bijvoorbeeld de tweede uitnodiging), anders de eerste van die soort.
    const same = all[key.index]?.className === key.cls ? all[key.index] : all.find((e) => e.className === key.cls);
    target = usable(same) ?? usable(all[Math.min(key.index, all.length - 1)]);
  }
  target ??= usable(root.querySelector('li.task .check'));
  target?.focus({ preventScroll: true });
}

/**
 * Het adres volgt wat je ziet (zie route.js). Zonder nieuwe stap in de geschiedenis; de stap onthoudt zijn adres, zodat
 * app.js bij terug een eigen stap kan onderscheiden van een bladwijzer.
 */
function writeHash() {
  const on = (c) => document.body.classList.contains(c);
  const page = on('accounts-open') ? 'accounts' : on('settings-open') ? 'settings' : on('help-open') ? 'help' : on('calendar-open') ? 'calendar' : on('manager-open') ? 'manager' : null;
  const listId = state.list ? lists().find((l) => l.name === state.list)?.id : undefined;
  const hash = toHash({ page, task: state.selected, showDone: state.showDone, showTrash: state.showTrash, showToday: state.showToday, list: state.list, listId });
  if (hash === location.hash && history.state?.hash === hash) return;
  history.replaceState({ ...history.state, hash }, '', hash || location.pathname + location.search);
}

function renderList(root) {
  clearSorting();
  root.replaceChildren();
  if (state.showTrash) { renderTrash(root); return; }
  if (!state.showDone) renderInvites(root);
  if (state.showToday) { renderToday(root); return; }
  // Afgerond toont alle lijsten; de zijbalk markeert dan alleen "Afgerond".
  let visible = state.showDone ? state.done : openTasks().filter((t) => !state.list || t.list === state.list);
  const q = norm(state.query.trim());
  if (q && !state.showDone) {
    // Een subtaak die matcht, neemt haar parent mee.
    const hit = new Set(visible.filter((t) => matches(t, q)).flatMap((t) => (t.parent_id ? [t.id, t.parent_id] : [t.id])));
    visible = visible.filter((t) => hit.has(t.id));
  }
  const ids = new Set(visible.map((t) => t.id));
  // Zoeken buiten Afgerond: daaronder de afgeronde treffers van de server, alleen als ze bij deze zoekterm en lijst horen
  // (anders vraagt wantDoneHits ze op). Wat al bij de open taken staat, zoals een net afgevinkte taak, niet nog eens.
  const hits = q && !state.showDone ? wantDoneHits() : null;
  const hitStatus = q && !state.showDone ? hits?.status ?? 'loading' : null;
  const doneHits = hits
    ? hits.tasks.filter((t) => t.done && !ids.has(t.id) && !state.justDone.has(t.id) && (!state.list || t.list === state.list))
    : [];
  const { main, tray, hidden } = state.showDone ? { main: visible, tray: [], hidden: 0 } : splitTray(visible);
  const tops = topTasks(main);
  // Een gedeelde lijst: onder de open taken het blok Afgevinkt (niet in Alle, Afgerond, zoeken of de prullenbak).
  const block = state.list && !state.showDone && !q && sharedOf(state.list) ? doneBlock(state.list) : null;
  if (state.selected) state.tipOpenTask = false; // de tip heeft zijn werk gedaan
  if (!tops.length && !doneHits.length) {
    // Zoeken: "Niets gevonden" alleen als ook de afgeronde taken doorzocht zijn; anders zegt searchNote wat er ontbreekt.
    const empty = q ? (state.showDone || hitStatus === 'ok' ? t('render.nothing_found') : hitStatus === 'loading' ? t('render.searching_done') : t('render.nothing_open_found'))
      : state.showDone ? (state.offline ? t('render.done_offline') : state.doneLoading ? t('render.loading') : t('render.nothing_done'))
      : emptyText();
    root.append(el('p', { class: 'empty' + (!q && state.firstUse === 'beginner' && !state.list ? ' first-task' : '') }, empty));
  }
  if (tops.length) root.append(taskList(main));
  if (tops.length && state.tipOpenTask && !q && !state.showDone) root.append(el('p', { class: 'first-tip', role: 'status' }, t('render.tip_open_task')));
  if (doneHits.length) root.append(el('h2', { class: 'list-head' }, t('ui.completed')), taskList(doneHits));
  if (hitStatus) { const note = searchNote(hits, hitStatus, tops.length + doneHits.length > 0); if (note) root.append(note); }
  if (!state.showDone && !q) enableSorting(root); // in een gefilterde lijst zou slepen posities verkeerd berekenen
  // Na enableSorting: het bakje en het blok sorteren niet mee.
  if (tray.length || hidden) root.append(trayList(tray, hidden));
  if (block) root.append(block);
}

/**
 * Lege lijst zonder zoeken (Q-81): een nieuw account krijgt een begintip, een leeggemaakte lijst het feestje. Nog niet
 * geladen (of in een lijst die een beginner nog niet gebruikte): een neutrale zin.
 */
function emptyText() {
  if (state.firstUse === 'beginner') return state.list ? t('render.list_empty') : t('render.first_task');
  return state.firstUse === 'known' ? t('render.nothing_to_do') : t('render.list_empty');
}

/**
 * Onder de zoekresultaten buiten Afgerond: wat er met de afgeronde taken is (Q-81). Bezig (alleen als er al open
 * treffers staan; anders zegt de lege regel het), mislukt met Opnieuw proberen, offline, of Meer resultaten.
 * @param {any} hits state.doneHits als die bij deze zoekvraag hoort @param {string} status @param {boolean} any
 */
function searchNote(hits, status, any) {
  const more = hits?.page === 'more';
  if (status === 'loading') return any ? el('p', { class: 'search-note', role: 'status' }, t(more ? 'render.loading' : 'render.searching_done')) : null;
  if (status === 'error') {
    return el('p', { class: 'search-note warn', role: 'alert' }, t('render.done_search_failed'), ' ',
      el('button', { type: 'button', class: 'link-button', onclick: () => searchDone({ more }) }, t('render.retry')));
  }
  if (status === 'offline') return el('p', { class: 'search-note', role: 'status' }, t('render.search_offline'));
  if (hits?.more) {
    return el('p', { class: 'search-note' },
      el('button', { type: 'button', class: 'link-button', onclick: () => searchDone({ more: true }) }, t('render.more_results')));
  }
  return null;
}

/**
 * Het scherm Vandaag (Q-41, today.js): de datum, dan Te laat en Vandaag, uit alle lijsten, vroegste eerst. Zoeken zoekt
 * alleen hierin. Geen slepen: de volgorde is die van de tijd. Afgevinkt zakt naar het bakje, net als in de lijst.
 */
function renderToday(root) {
  const q = norm(state.query.trim());
  const { late, today } = todaySections(openTasks(), state.justDone, Date.now());
  const hit = (/** @type {any[]} */ list) => (q ? list.filter((x) => matches(x, q)) : list);
  const { main, tray, hidden } = splitTray([...hit(late), ...hit(today)]);
  const keep = new Set(main.map((x) => x.id));
  const L = late.filter((x) => keep.has(x.id));
  const T = today.filter((x) => keep.has(x.id));
  const head = (/** @type {string} */ label, /** @type {number} */ n, cls = '') =>
    el('h2', { class: 'list-head today-head' + cls }, label, el('small', {}, String(n)));
  root.append(el('p', { class: 'today-date' }, fmtDay(Date.now())));
  if (!L.length && !T.length) root.append(el('p', { class: 'empty' }, q ? t('render.nothing_found') : t('today.empty')));
  if (L.length) root.append(head(t('today.late'), L.length, ' late'), taskList(L));
  if (T.length) root.append(head(t('today.title'), T.length), taskList(T));
  if (!q && (L.length || T.length)) root.append(el('p', { class: 'today-hint' }, t('today.hint')));
  if (tray.length || hidden) root.append(trayList(tray, hidden));
}

// ---------- net afgevinkt ----------
// Een afgevinkte hoofdtaak zakt meteen naar een bakje onderin de lijst, in omgekeerde kleuren met Annuleren erop, en
// verdwijnt daar na UNDO_MS. De lijst erboven verspringt dus één keer, op het moment dat je zelf tikt, en daarna niet
// meer. Het bakje blijft onderaan het scherm (sticky) zodat Annuleren in een lange lijst in beeld is. Er staan er hooguit
// TRAY_MAX helemaal in; oudere vouwen in tot één regel "+2 afgevinkt" die het bakje openklapt.
// Een herhalende taak schuift door en blijft open: die blijft op zijn plek staan, ook met Annuleren.
const TRAY_MAX = 3;
let trayOpen = false;

/** Splitst de zichtbare taken in de lijst zelf en het bakje (net afgevinkte hoofdtaken, met hun subtaken). */
function splitTray(visible) {
  const order = [...state.justDone.keys()]; // oudste eerst, de nieuwste onderaan
  const tops = topTasks(visible).filter((t) => t.done && state.justDone.has(t.id))
    .sort((a, b) => order.indexOf(a.id) - order.indexOf(b.id));
  if (!tops.length) trayOpen = false;
  const hidden = trayOpen ? 0 : Math.max(0, tops.length - TRAY_MAX);
  const all = new Set(tops.map((t) => t.id));
  const shown = new Set(tops.slice(hidden).map((t) => t.id));
  return {
    main: visible.filter((t) => !all.has(t.id) && !all.has(t.parent_id)),
    tray: visible.filter((t) => shown.has(t.id) || shown.has(t.parent_id)).sort((a, b) => order.indexOf(a.id) - order.indexOf(b.id)),
    hidden,
  };
}

function trayList(tray, hidden) {
  const ul = taskList(tray, 'tasks tray');
  if (hidden) {
    ul.prepend(el('li', { class: 'tray-more' },
      el('button', { type: 'button', onclick: () => { trayOpen = true; render(); } }, tr('render.more_done', { n: hidden }))));
  }
  return ul;
}

// Alles wat bij een nieuwe render van plek verandert, glijdt erheen (FLIP): de afgevinkte taak naar het bakje, de taken
// eronder omhoog, een volgorde van de server. Alleen binnen dezelfde weergave; een andere lijst kiezen springt gewoon.
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const GLIDE_MS = 220;
let lastView = '';
/** Wanneer de rij (op id) voor het laatst verschoof: een tik op een vinkje dat net onder je vinger kwam, telt niet. */
const moved = new Map();
const SETTLE_MS = 350;

/** Waar de rijen staan, ten opzichte van de lijst: scrollen telt dan niet als verschuiven. */
let layout = new Map();
const rowTops = (root) => {
  const top = root.getBoundingClientRect().top;
  return new Map([...root.querySelectorAll('li.task[data-id]')].map((li) => [li.dataset.id, li.getBoundingClientRect().top - top]));
};

/**
 * `before` is waar de rijen te zien waren (een lopende animatie meegeteld), zodat ze vanaf daar verder glijden. Voor het
 * vangnet telt alleen een echte verschuiving tegenover de vorige render, niet het restje van een animatie.
 */
function glide(root, before, after) {
  const now = performance.now();
  for (const [id, top] of after) if (Math.abs(top - (layout.get(id) ?? top)) >= 1) moved.set(id, now);
  if (reduced.matches) return;
  // Eerst alles meten (after), dan pas animeren: een lopende animatie verschuift de rijen die erin staan.
  const shift = new Map(); // li → hoeveel hij verschoof; een subtaak beweegt al mee met haar hoofdtaak
  for (const li of root.querySelectorAll('li.task[data-id]')) {
    const was = before.get(li.dataset.id);
    if (was != null) shift.set(li, was - after.get(li.dataset.id));
  }
  for (const [li, dy] of shift) {
    const own = dy - (shift.get(li.parentElement?.closest('li.task')) ?? 0);
    if (Math.abs(own) < 1) continue;
    li.animate([{ transform: `translateY(${own}px)` }, { transform: 'none' }], { duration: GLIDE_MS, easing: 'cubic-bezier(.2, .7, .3, 1)' });
  }
}

document.addEventListener('click', (e) => {
  const check = e.target instanceof Element ? e.target.closest('#list .check') : null;
  const id = check?.closest('li.task')?.dataset.id;
  if (id && performance.now() - (moved.get(id) ?? -Infinity) < SETTLE_MS) { e.stopPropagation(); e.preventDefault(); }
}, true);

// ---------- handmatig sorteren ----------
const wide = matchMedia('(min-width: 1024px)');
let dragging = null; // { id, hit, off } tijdens een sleep van een hoofdtaak op desktop

/** De lijst of de prullenbak in de zijbalk onder de cursor, of null: Alle, Afgerond en de huidige lijst van de taak nemen niets aan. */
function dropTarget(e, id) {
  const over = document.elementFromPoint(e.clientX, e.clientY);
  const bin = over?.closest('#btn-trash');
  if (bin) return bin;
  const b = over?.closest('#side-lists button.item[data-list]');
  const name = b?.dataset.list;
  if (!b || !name || name === state.open.find((t) => t.id === id)?.list) return null;
  return b;
}

function startListDrop(id) {
  stopListDrop(); // een eerdere sleepactie zonder dragend mag geen luisteraars achterlaten
  const move = (e) => {
    if (e.clientX == null) return;
    const b = dropTarget(e, id);
    if (b === dragging.hit) return;
    dragging.hit?.classList.remove('drop');
    b?.classList.add('drop');
    dragging.hit = b;
  };
  // Sortable gebruikt native slepen (dragover) of, als terugval, pointer-events.
  const events = ['dragover', 'pointermove'];
  events.forEach((t) => document.addEventListener(t, move));
  dragging = { id, hit: null, off: () => events.forEach((t) => document.removeEventListener(t, move)) };
}

/** Ruimt de markering op en geeft de knop waarop is neergezet (een lijst of de prullenbak), of null. */
function stopListDrop() {
  if (!dragging) return null;
  const { hit, off } = dragging;
  off();
  hit?.classList.remove('drop');
  dragging = null;
  return hit;
}

const findOpen = (id) => state.open.find((t) => t.id === id);

// Een vinger die na het slepen loslaat op het vinkje mag de taak niet afvinken.
let dragEnded = 0;
document.addEventListener('click', (e) => {
  if (performance.now() - dragEnded < 350) { e.stopPropagation(); e.preventDefault(); }
}, true);

// Tijdens het slepen met een vinger mag de pagina niet meescrollen (touch-action wordt al bij het aanraken vastgelegd).
document.addEventListener('touchmove', (e) => { if (e.cancelable && document.querySelector('.sortable-chosen')) e.preventDefault(); }, { passive: false });

// Sortable bewaart elke lijst in een eigen globale rij tot destroy(): zonder opruimen bleef na elke render de hele vorige
// lijst in het geheugen. Even later pas: onEnd rendert zelf, en dan is Sortable nog met die lijst bezig.
/** @type {any[]} */
let sortables = [];
function clearSorting() {
  const old = sortables;
  sortables = [];
  if (old.length) setTimeout(() => old.forEach((s) => s.destroy()));
}

// Tijdens het slepen niet opnieuw opbouwen: dan verdwijnt de rij onder je vinger. Na het loslaten alsnog.
let sorting = false;
let renderAfterSort = false;

function enableSorting(root) {
  root.querySelectorAll('ul.tasks').forEach((ul) => {
    const sortable = new Sortable(ul, {
      // Muis: de rij indrukken en bewegen; een klik zonder beweging opent de taak nog. Aanraking: eerst vasthouden
      // (kort scrollen of vegen blijft gewoon werken). Terugval in plaats van native slepen: in Firefox start native
      // slepen niet vanaf een knop, zoals de titel.
      filter: (evt) => !!evt.target.closest('input, textarea, button:not(.title, .check), a, select'),
      preventOnFilter: false, forceFallback: true, fallbackTolerance: 5,
      delay: 250, touchStartThreshold: 8,
      animation: 150, direction: 'vertical',
      // Alleen een hoofdtaak naar een lijst of de prullenbak: een subtaak die hier los staat (zoekresultaat, ouder niet
      // in beeld) volgt de lijst van haar ouder, en de server weigert `{ list }` op een subtaak.
      onStart: (evt) => {
        sorting = true;
        if (ul.dataset.parent === '' && wide.matches && !findOpen(evt.item.dataset.id)?.parent_id) startListDrop(evt.item.dataset.id);
      },
      // Slepen blijft binnen het eigen deel: een vastgepinde taak niet tussen de andere, en andersom.
      onMove: (evt) => pinnedOf(findOpen(evt.dragged.dataset.id)) === pinnedOf(findOpen(evt.related.dataset.id)),
      onEnd: (evt) => {
        dragEnded = performance.now();
        sorting = false;
        if (renderAfterSort) setTimeout(() => { if (renderAfterSort) render(); });
        const target = stopListDrop();
        if (target) {
          // Neergezet op een lijst of de prullenbak: de taak blijft in Sortable op zijn plek (geen positiewijziging).
          // Tellen zonder de taak zelf: stond hij al hoger, dan schuift children[oldIndex] anders één plek op.
          const rest = [...ul.children].filter((c) => c !== evt.item);
          ul.insertBefore(evt.item, rest[evt.oldIndex] ?? null);
          const task = findOpen(evt.item.dataset.id);
          if (target.id === 'btn-trash') { if (task) deleteWithUndo(task); } // net als vegen: bevestigen bij delen, Ongedaan maken
          else update(evt.item.dataset.id, { list: target.dataset.list });
          return;
        }
        if (evt.oldIndex === evt.newIndex) return; // op dezelfde plek losgelaten: niets te bewaren
        // Alleen de buren in hetzelfde deel (vastgepind of niet) tellen voor de nieuwe positie.
        const pinned = pinnedOf(findOpen(evt.item.dataset.id));
        const items = [...ul.children].filter((li) => pinnedOf(findOpen(li.dataset.id)) === pinned);
        const idx = items.indexOf(evt.item);
        const pos = (li) => findOpen(li.dataset.id)?.position;
        const prev = idx > 0 ? pos(items[idx - 1]) : null;
        const next = idx < items.length - 1 ? pos(items[idx + 1]) : null;
        let p;
        if (prev != null && next != null) p = (prev + next) / 2;
        else if (prev != null) p = prev + 1_000_000;
        else if (next != null) p = next - 1_000_000;
        else return;
        // De server verdeelt de posities opnieuw als ze te dicht bij elkaar komen; de volgende load haalt dat op.
        update(items[idx].dataset.id, { position: p });
      },
    });
    sortables.push(sortable);
    // Met de muis en aan het greepje meteen slepen (dat scrolt niet, dus de vinger beweegt direct); elders eerst vasthouden.
    // In de capture-fase, zodat dit gebeurt voordat Sortable zelf op de aanraking reageert.
    ul.addEventListener('pointerdown', (e) => sortable.option('delay', e.pointerType === 'mouse' || e.target.closest('.grip') ? 0 : 250), true);
    ul.addEventListener('touchstart', (e) => sortable.option('delay', e.target.closest('.grip') ? 0 : 250), true);
  });
}
