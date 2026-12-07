// Agenda van vandaag (Q-43): op een breed scherm (pc) staat rechts naast het scherm Vandaag, zolang er geen taak open is, een
// dagstrook met de afspraken van vandaag uit je gekoppelde agenda. Alleen afspraken, geen taken: die staan al in het
// midden, dus niets dubbel. Zonder gekoppelde agenda (of voordat de server antwoordde) tekent dit niets en blijft het
// paneel zoals het was (de kaart van de Tickmanager of "Kies een taak").
import { busyNow, calendarOn } from './agenda.js';
import { todayAgenda } from './agendagrid.js';
import { dateLocale, t } from './i18n.js';
import { icon } from './icons.js';
import { el } from './render.js';
import { getTimeZone } from './repeat.js';

/** Hoogte van een halfuur in de strook (px). */
const SLOT_PX = 22;

/** Er is een gekoppelde agenda en de afspraken zijn er: dan pas de strook. */
export const hasTodayAgenda = () => calendarOn() && busyNow() !== null;

const timeText = (/** @type {number} */ ms) => new Date(ms).toLocaleTimeString(dateLocale(), { hour: '2-digit', minute: '2-digit', timeZone: getTimeZone() });
const px = (/** @type {number} */ n) => `${Math.round(n)}px`;

let openCalendar = () => {};
/** Haak voor de knop Kalender in de kaart; app.js opent dan de kalender (zo importeert dit bestand calendarview.js niet). */
export const onAgendaOpen = (fn) => { openCalendar = fn; };

/**
 * Tekent de kaart in het lege paneel; "nu" schuift mee met de renders.
 * @param {HTMLElement} root
 */
export function renderTodayAgenda(root) {
  const now = Date.now();
  const { events, notes, from, to, nowAt } = todayAgenda(busyNow(), now);
  // Alleen opnieuw opbouwen als er iets veranderde (of "nu" een paar minuten verder is): zo blijft de focus op de knop.
  const sig = JSON.stringify([document.documentElement.lang, events, notes, from, to, nowAt === null ? null : Math.floor(nowAt * 6)]);
  if (/** @type {HTMLElement | null} */ (root.firstElementChild)?.dataset.sig === sig) return;
  const card = el('section', { class: 'tagenda', 'data-sig': sig, 'aria-label': t('tagenda.title') },
    el('div', { class: 'tagenda-head' },
      el('h3', {}, t('tagenda.title')),
      el('button', { type: 'button', class: 'tagenda-open', onclick: () => openCalendar() }, icon('calendar', 'sm'), t('cal.open'))),
    el('p', { class: 'tagenda-sub' }, t('tagenda.sub')));
  for (const title of notes) card.append(el('p', { class: 'tagenda-note' }, title));
  if (!events.length) card.append(el('p', { class: 'tagenda-empty' }, t('tagenda.empty')));
  else {
    const grid = el('div', { class: 'tagenda-grid' });
    grid.style.setProperty('height', px((to - from) * 2 * SLOT_PX)); // CSSOM: geen style-attribuut (CSP)
    for (let h = from; h < to; h++) {
      const row = el('div', { class: 'tagenda-hour', 'aria-hidden': 'true' }, `${String(h).padStart(2, '0')}:00`);
      row.style.setProperty('top', px((h - from) * 2 * SLOT_PX));
      grid.append(row);
    }
    for (const e of events) {
      const when = `${timeText(e.start)}–${timeText(e.end)}`;
      const box = el('div', { class: 'tagenda-ev' + (e.past ? ' past' : ''), title: `${when} ${e.title}` },
        el('span', { class: 'tagenda-time' }, timeText(e.start)), ' ', el('span', { class: 'tagenda-t' }, e.title || t('tagenda.untitled')));
      box.style.setProperty('top', px((e.top - from * 2) * SLOT_PX));
      box.style.setProperty('height', px(Math.max(e.len * SLOT_PX - 2, SLOT_PX - 2)));
      box.style.setProperty('--lane', String(e.lane));
      box.style.setProperty('--lanes', String(e.lanes));
      grid.append(box);
    }
    if (nowAt !== null) {
      const line = el('div', { class: 'tagenda-now', 'aria-hidden': 'true' });
      line.style.setProperty('top', px((nowAt - from * 2) * SLOT_PX));
      grid.append(line);
    }
    card.append(grid);
  }
  root.replaceChildren(card);
}
