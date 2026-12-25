// Kalender: een eigen pagina in de middenkolom, naar het voorbeeld van de instellingen. Maandraster en agenda.
import { agenda, dayKey, monthGrid, startOfDay, tasksByDay } from './calendar.js';
import { selectTask } from './detail.js';
import { dateLocale, t } from './i18n.js';
import { chipDays, getTimeZone, zonedParts } from './repeat.js';
import { $, el, render, toast } from './render.js';
import { closeDrawer } from './sidebar.js';
import { state } from './store.js';
import { busyLoaded, busyNow, calendarOn, setFreeTitle, sourceName, sourceOf } from './agenda.js';
import { sourceLegend } from './todayagenda.js';
import { Offline } from './api.js';
import { ask } from './dialog.js';
import { icon } from './icons.js';

const MODE_KEY = 'tick.calMode';
const TIP_KEY = 'tick.calLinkTipOff';
const MAX_CHIPS = 3;
const AGENDA_STEP = 30;

const S = { open: false, root: null, mode: 'month', y: 0, m: 0, from: 0, days: AGENDA_STEP };

try { if (localStorage.getItem(MODE_KEY) === 'agenda') S.mode = 'agenda'; } catch { /* geen opslag */ }

export const isCalendarOpen = () => S.open;

const weekStart = () => (chipDays()[0] === 6 ? 'sun' : 'mon');
const tz = () => getTimeZone();
const timeText = (ms) => new Date(ms).toLocaleTimeString(dateLocale(), { hour: '2-digit', minute: '2-digit', timeZone: tz() });
const dayText = (ms) => new Date(ms).toLocaleDateString(dateLocale(), { weekday: 'long', day: 'numeric', month: 'long', timeZone: tz() });
const tasks = () => state.open.filter((x) => x.remind_at && !x.done && !x.deleted_at);

function today() {
  const p = zonedParts(Date.now());
  return { y: p.y, m: p.m, d: p.d, key: dayKey(Date.now()), ms: startOfDay(p.y, p.m, p.d) };
}

function goToday() {
  const n = today();
  S.y = n.y; S.m = n.m; S.from = n.ms; S.days = AGENDA_STEP;
}

function step(delta) {
  if (S.mode === 'month') {
    const d = new Date(Date.UTC(S.y, S.m - 1 + delta, 1));
    S.y = d.getUTCFullYear(); S.m = d.getUTCMonth() + 1;
  } else {
    const p = zonedParts(S.from);
    S.from = startOfDay(p.y, p.m, p.d + delta * AGENDA_STEP);
  }
  paint();
}

function setMode(mode) {
  S.mode = mode;
  try { localStorage.setItem(MODE_KEY, mode); } catch { /* geen opslag */ }
  paint();
}

const taskButton = (task, ms, cls) =>
  el('button', { class: cls, type: 'button', onclick: () => selectTask(task.id) },
    el('span', { class: 'cal-time' }, timeText(ms)), ' ', el('span', { class: 'cal-name' }, task.title));

/**
 * Afspraken uit gekoppelde agenda's in [from, to), per dag (alleen-lezen, grijs). Een afspraak van meer dagen of over
 * middernacht staat op elke dag van begin tot einde − 1 ms (het einde is exclusief, ook bij een hele dag), binnen
 * [from, to). Dagen in de tijdzone van de kalender; ms is het begin, of 00:00 op een vervolgdag.
 * @param {import('./agenda.js').CalBusy[]} events
 * @param {number} from
 * @param {number} to
 */
export function busyByDay(events, from, to) {
  /** @type {Map<string, { ms: number, ev: import('./agenda.js').CalBusy }[]>} */
  const map = new Map();
  for (const ev of events) {
    const last = Math.min(Math.max(ev.start, ev.end - 1), to - 1); // laatste moment; een afspraak zonder duur telt op zijn begin
    if (last < from || ev.start >= to) continue;
    for (let ms = Math.max(ev.start, from); ms <= last;) {
      const key = dayKey(ms);
      if (!map.has(key)) map.set(key, []);
      map.get(key)?.push({ ms, ev });
      const p = zonedParts(ms);
      const next = startOfDay(p.y, p.m, p.d + 1);
      if (next <= ms) break; // nooit blijven hangen op dezelfde dag
      ms = next;
    }
  }
  return map;
}

const busyTitle = (ev) => ev.title || t('cal.busy');

/**
 * Wat tikken op een afspraak laat kiezen (Q-40): 'info' als de agenda zelf al "vrij" zegt, 'unmark' als je hem in Tick op
 * "telt niet als bezet" zette, anders 'mark'. Zonder titel niets: dat zou voor alle afspraken zonder titel gelden.
 * Q-61: uit een informatieve agenda altijd 'feed' (alleen uitleg: dat stel je per agenda in, in Instellingen).
 * @param {import('./agenda.js').CalBusy} ev
 * @returns {'info' | 'unmark' | 'mark' | 'feed' | null}
 */
export function busyChoice(ev) {
  if (ev.info) return 'feed';
  if (!ev.title) return null;
  if (ev.marked) return 'unmark';
  return ev.free ? 'info' : 'mark';
}

/** @param {import('./agenda.js').CalBusy} ev */
async function openBusy(ev) {
  const kind = busyChoice(ev);
  if (!kind) return;
  const close = { label: t('cal.close'), value: null, kind: /** @type {'ghost'} */ ('ghost') };
  const buttons = kind === 'mark' ? [{ label: t('cal.mark_free'), value: 'free' }, close]
    : kind === 'unmark' ? [{ label: t('cal.unmark_free'), value: 'busy' }, close]
      : [{ label: t('cal.close'), value: null }];
  const choice = await ask({ title: busyTitle(ev), text: t(`cal.${kind}_text`), buttons });
  if (!choice) return;
  try {
    await setFreeTitle(ev.title, choice === 'free');
    toast(t(choice === 'free' ? 'cal.marked_free' : 'cal.marked_busy', { title: ev.title }), 'ok');
  } catch (e) {
    toast(e instanceof Offline ? t('set.online_only') : /** @type {Error} */ (e).message, 'error');
  }
}

/** Een afspraak als regel of blokje. Tikken (met een titel): kiezen of hij als bezet telt. */
function busyItem(b, cls) {
  const choice = busyChoice(b.ev);
  // Uit welke agenda (Q-53): met twee of meer agenda's een kleur per agenda en de naam erachter (in de maand alleen in
  // de tooltip; daar is geen plek).
  const src = sourceOf(b.ev.feed);
  const srcName = src ? sourceName(src) : '';
  const kids = [
    b.ev.allDay ? null : el('span', { class: 'cal-time' }, `${timeText(b.ev.start)}–${timeText(b.ev.end)}`), b.ev.allDay ? null : ' ',
    el('span', { class: 'cal-name' }, busyTitle(b.ev)),
    b.ev.free ? el('span', { class: 'cal-freelabel' }, t(b.ev.info ? 'cal.info_label' : 'cal.not_busy')) : null,
    src ? el('span', { class: 'cal-src' }, srcName) : null,
  ];
  const c = `${cls} cal-busy${b.ev.free ? ' cal-free' : ''}${b.ev.info ? ' cal-info' : ''}${src ? ` src src-${src.n}` : ''}`;
  // Op een telefoon is een blokje in de maand alleen een streepje: de naam staat dan in aria-label.
  const label = [busyTitle(b.ev), b.ev.free ? t(b.ev.info ? 'cal.info_label' : 'cal.not_busy') : '', srcName].filter(Boolean).join(', ');
  const tip = src ? t('cal.from_calendar_name', { name: srcName }) : t('cal.from_calendar');
  const start = String(b.ev.start); // om een afspraak uit de agenda van vandaag terug te vinden (showBusy)
  return choice
    ? el('button', { class: c, type: 'button', title: tip, 'aria-label': label, 'data-start': start, onclick: () => openBusy(b.ev) }, ...kids)
    : el('div', { class: c, title: tip, 'aria-label': label, 'data-start': start, tabindex: '-1' }, ...kids);
}

function monthTitle() {
  return new Date(Date.UTC(S.y, S.m - 1, 1)).toLocaleDateString(dateLocale(), { month: 'long', year: 'numeric', timeZone: 'UTC' });
}

function monthView() {
  const weeks = monthGrid(S.y, S.m, weekStart());
  const first = weeks[0][0];
  const last = weeks[weeks.length - 1][6];
  const from = startOfDay(first.y, first.m, first.d);
  const to = startOfDay(last.y, last.m, last.d + 1);
  const byDay = tasksByDay(tasks(), from, to);
  const busy = busyByDay(busyNow() ?? [], from, to);
  const now = today();
  const head = weeks[0].map((c) => el('div', { class: 'cal-wd' }, t(`wd.short.${c.wd}`)));
  const cells = weeks.flat().map((c) => {
    const items = [...(byDay.get(c.key) ?? []), ...(busy.get(c.key) ?? [])].sort((a, b) => a.ms - b.ms);
    const shown = items.slice(0, MAX_CHIPS).map((i) => ('task' in i ? taskButton(i.task, i.ms, 'cal-chip') : busyItem(i, 'cal-chip')));
    const date = new Date(Date.UTC(c.y, c.m - 1, c.d)).toLocaleDateString(dateLocale(), { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'UTC' });
    return el('div', { class: 'cal-cell' + (c.inMonth ? '' : ' out') + (c.key === now.key ? ' today' : '') },
      el('button', { class: 'cal-num', type: 'button', 'aria-label': t('cal.day', { date }),
        onclick: () => { S.from = startOfDay(c.y, c.m, c.d); S.days = AGENDA_STEP; setMode('agenda'); } }, String(c.d)),
      ...shown,
      items.length > MAX_CHIPS
        ? el('button', { class: 'cal-more', type: 'button', onclick: () => { S.from = startOfDay(c.y, c.m, c.d); S.days = AGENDA_STEP; setMode('agenda'); } },
          t('cal.more', { n: items.length - MAX_CHIPS }))
        : null);
  });
  return el('div', { class: 'cal-grid' }, ...head, ...cells);
}

function agendaView() {
  const now = today();
  const a = agenda(tasks(), S.from, S.days);
  const root = el('div', { class: 'cal-agenda' });
  if (S.from === now.ms && a.overdue.length) {
    root.append(el('h3', { class: 'cal-day overdue' }, t('cal.overdue')),
      ...a.overdue.map((i) => el('div', { class: 'cal-row' }, taskButton(i.task, i.ms, 'cal-item'),
        el('span', { class: 'cal-when' }, new Date(i.ms).toLocaleDateString(dateLocale(), { day: 'numeric', month: 'short', timeZone: tz() })))));
  }
  // Taken en afspraken uit de agenda door elkaar, op tijd; ook een dag met alleen afspraken.
  const end = startOfDay(zonedParts(S.from).y, zonedParts(S.from).m, zonedParts(S.from).d + S.days);
  const busy = busyByDay(busyNow() ?? [], S.from, end);
  const days = new Map(a.days.map((d) => [d.key, { ms: d.ms, items: /** @type {any[]} */ ([...d.items]) }]));
  for (const [key, list] of busy) {
    if (!days.has(key)) days.set(key, { ms: list[0].ms, items: [] });
    days.get(key)?.items.push(...list);
  }
  for (const [key, day] of [...days.entries()].sort(([x], [y]) => (x < y ? -1 : 1))) {
    day.items.sort((x, y) => x.ms - y.ms);
    root.append(el('h3', { class: 'cal-day' + (key === now.key ? ' today' : '') }, dayText(day.ms)),
      ...day.items.map((i) => el('div', { class: 'cal-row' }, 'task' in i ? taskButton(i.task, i.ms, 'cal-item') : busyItem(i, 'cal-item'))));
  }
  if (!days.size && !(S.from === now.ms && a.overdue.length)) root.append(el('p', { class: 'cal-empty' }, t('cal.empty')));
  root.append(el('button', { class: 'cal-morebtn', type: 'button', onclick: () => { S.days += AGENDA_STEP; paint(); } }, t('cal.more_days')));
  return root;
}

// Tip "Koppel je agenda" (Q-39): bovenaan de kalender zolang er geen agenda gekoppeld is. Tikken opent Instellingen ›
// Agenda's (app.js geeft door hoe, met dezelfde stap als de knop Instellingen); ✕ verbergt de tip op dit apparaat.
let linkCalendar = () => {};
/** @param {() => void} fn */
export const onLinkCalendar = (fn) => { linkCalendar = fn; };

/**
 * Hoort de tip er te staan? Alleen als de functie aan is, de server al antwoordde (anders weten we het niet) en er
 * geen agenda gekoppeld is, en niet als je hem wegtikte. Puur, voor de tests.
 * @param {{ on: boolean, loaded: boolean, linked: boolean, dismissed: boolean }} s
 */
export const linkTipShown = (s) => s.on && s.loaded && !s.linked && !s.dismissed;

function linkTip() {
  let dismissed = false;
  try { dismissed = localStorage.getItem(TIP_KEY) === '1'; } catch { /* geen opslag */ }
  if (!linkTipShown({ on: calendarOn(), loaded: busyLoaded(), linked: busyNow() !== null, dismissed })) return null;
  return el('div', { class: 'cal-tip' },
    el('button', { class: 'cal-tip-link', type: 'button', onclick: () => linkCalendar() },
      icon('calendar'), el('span', {}, t('cal.link_tip')), el('span', { class: 'cal-tip-go', 'aria-hidden': 'true' }, '›')),
    el('button', { class: 'cal-tip-close', type: 'button', 'aria-label': t('cal.link_tip_hide'), title: t('cal.link_tip_hide'),
      onclick: () => { try { localStorage.setItem(TIP_KEY, '1'); } catch { /* geen opslag */ } paint(); } }, '✕'));
}

function paint() {
  if (!S.root) return;
  const month = S.mode === 'month';
  const mode = (id, label) => el('button', { class: 'cal-mode', type: 'button', 'aria-pressed': String(S.mode === id), onclick: () => setMode(id) }, label);
  S.root.replaceChildren(
    el('div', { class: 'cal-bar' },
      el('button', { class: 'cal-nav', type: 'button', 'aria-label': t('cal.prev'), onclick: () => step(-1) }, '‹'),
      el('button', { class: 'cal-nav', type: 'button', 'aria-label': t('cal.next'), onclick: () => step(1) }, '›'),
      el('button', { class: 'cal-nav cal-today', type: 'button', onclick: () => { goToday(); paint(); } }, t('cal.today')),
      el('h2', { class: 'cal-heading', 'aria-live': 'polite' }, month ? monthTitle() : dayText(S.from)),
      el('div', { class: 'cal-modes', role: 'group' }, mode('month', t('cal.month')), mode('agenda', t('cal.agenda')))),
    linkTip() ?? '',
    month ? monthView() : agendaView(),
    sourceLegend() ?? '');
}

/** Tekent de kalender opnieuw als de taken veranderen. */
export function refreshCalendar() { if (S.open) paint(); }

/**
 * Een afspraak uit de agenda van vandaag (Q-52): de agenda-weergave vanaf vandaag (zonder je keuze maand/agenda te
 * onthouden), de afspraak in het midden van beeld, even gemarkeerd en met de focus erop.
 * @param {{ start: number, title: string }} focus
 */
function showBusy(focus) {
  if (!S.root) return;
  S.mode = 'agenda';
  goToday();
  paint();
  const hit = [...S.root.querySelectorAll(`.cal-busy[data-start="${focus.start}"]`)]
    .find((x) => x.querySelector('.cal-name')?.textContent === busyTitle({ title: focus.title })) ?? S.root.querySelector(`.cal-busy[data-start="${focus.start}"]`);
  if (!(hit instanceof HTMLElement)) return;
  hit.classList.add('cal-hit');
  hit.scrollIntoView({ block: 'center' });
  hit.focus({ preventScroll: true });
}

/** @param {{ push?: boolean, focus?: { start: number, title: string } | null }} [o] */
export function openCalendar({ push = true, focus = null } = {}) {
  closeDrawer();
  if (S.open) { if (focus) showBusy(focus); return; }
  S.open = true;
  if (push) history.pushState({ calendar: true }, '');
  goToday();
  S.root = el('section', { id: 'calendar', 'aria-label': t('cal.title') });
  $('#main').append(S.root);
  document.body.classList.add('calendar-open');
  render();
  paint();
  $('#main').scrollTop = 0;
  window.scrollTo(0, 0);
  if (focus) showBusy(focus);
}

/** Verbergt de pagina zonder de geschiedenis te raken (voor popstate). */
export function hideCalendar() {
  if (!S.open) return;
  S.open = false;
  S.root?.remove();
  S.root = null;
  document.body.classList.remove('calendar-open');
  render();
}

export function closeCalendar() {
  if (!S.open) return;
  if (history.state?.calendar) history.back(); // popstate verbergt de pagina
  else hideCalendar();
}

// Esc buiten een veld sluit de pagina (niet als er een dialoog, het menu of een taak open is).
document.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape' || !S.open || state.selected) return;
  if (document.querySelector('dialog[open]') || document.body.classList.contains('drawer-open')) return;
  if (e.target instanceof Element && e.target.closest('input, textarea, select, [contenteditable]')) return;
  e.stopPropagation();
  closeCalendar();
}, true);
