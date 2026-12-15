// Agenda van vandaag (Q-43, Q-52): op een breed scherm (pc) staat rechts, zolang er geen taak open is, op elke lijst een
// dagstrook met de afspraken van vandaag uit je gekoppelde agenda; met de Tickmanager aan staat die als strook erboven
// (detail.js). Alleen afspraken, geen taken: die staan al in het midden, dus niets dubbel. Een afspraak aanklikken opent
// de kalender op vandaag met die afspraak in beeld. Zonder gekoppelde agenda (of voordat de server antwoordde) tekent dit
// niets en blijft het paneel zoals het was (de kaart van de Tickmanager of "Kies een taak").
import { busyNow, calendarOn, sourceName, sourceOf, sourcesNow } from './agenda.js';
import { todayAgenda } from './agendagrid.js';
import { dateLocale, t } from './i18n.js';
import { icon } from './icons.js';
import { el } from './render.js';
import { getTimeZone } from './repeat.js';

/** Hoogte van een halfuur in de strook (px). */
const SLOT_PX = 22;

/**
 * Uit welke agenda (Q-53): een legenda met een gekleurd blokje en de naam per agenda, alleen met twee of meer agenda's.
 * `only`: alleen deze agenda's (die vandaag iets hebben). Ook gebruikt door de kalender en de agenda-kiezer.
 * @param {Set<string | undefined>} [only]
 */
export function sourceLegend(only) {
  const list = sourcesNow().filter((s) => !only || only.has(s.id));
  if (!list.length) return null;
  return el('p', { class: 'src-legend' }, ...list.map((s) =>
    el('span', { class: `src-key src-${s.n}` }, el('i', { class: 'src-sw', 'aria-hidden': 'true' }), sourceName(s))));
}

/** Er is een gekoppelde agenda en de afspraken zijn er: dan pas de strook. */
export const hasTodayAgenda = () => calendarOn() && busyNow() !== null;

const timeText = (/** @type {number} */ ms) => new Date(ms).toLocaleTimeString(dateLocale(), { hour: '2-digit', minute: '2-digit', timeZone: getTimeZone() });
const px = (/** @type {number} */ n) => `${Math.round(n)}px`;

/** @typedef {{ start: number, title: string }} AgendaFocus een afspraak om in de kalender te laten zien */
/** @type {(focus?: AgendaFocus) => void} */
let openCalendar = () => {};
/**
 * Haak voor de knop Kalender en voor een aangeklikte afspraak; app.js opent dan de kalender (zo importeert dit bestand
 * calendarview.js niet).
 * @param {(focus?: AgendaFocus) => void} fn
 */
export const onAgendaOpen = (fn) => { openCalendar = fn; };

/**
 * Tekent de kaart in het lege paneel; "nu" schuift mee met de renders.
 * @param {HTMLElement} root
 */
export function renderTodayAgenda(root) {
  const now = Date.now();
  const { events, notes, from, to, nowAt } = todayAgenda(busyNow(), now);
  // Alleen opnieuw opbouwen als er iets veranderde (een afspraak die voorbij raakt telt mee): zo blijft de focus op de
  // knop. De nu-lijn schuift los daarvan elke minuut mee (Q-65), zonder de kaart opnieuw te bouwen.
  const sig = JSON.stringify([document.documentElement.lang, sourcesNow(), events, notes, from, to]);
  const old = /** @type {HTMLElement | null} */ (root.firstElementChild);
  if (old?.dataset.sig === sig) {
    const grid = /** @type {HTMLElement | null} */ (old.querySelector('.tagenda-grid'));
    if (grid) placeNow(grid, nowAt, from);
    return;
  }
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
      const name = e.title || t('tagenda.untitled');
      const src = sourceOf(e.feed);
      const via = src ? ` · ${sourceName(src)}` : '';
      const info = e.info ? ` · ${t('cal.info_label')}` : ''; // Q-61: uit een informatieve agenda
      const box = el('button', { type: 'button', class: 'tagenda-ev' + (e.past ? ' past' : '') + (e.info ? ' info' : '') + (src ? ` src src-${src.n}` : ''), title: `${when} ${name}${via}${info}`,
        'aria-label': t('tagenda.open_event', { title: name + via + info, time: when }), onclick: () => openCalendar({ start: e.start, title: e.title }) },
        el('span', { class: 'tagenda-time' }, timeText(e.start)), ' ', el('span', { class: 'tagenda-t' }, name));
      box.style.setProperty('top', px((e.top - from * 2) * SLOT_PX));
      box.style.setProperty('height', px(Math.max(e.len * SLOT_PX - 2, SLOT_PX - 2)));
      box.style.setProperty('--lane', String(e.lane));
      box.style.setProperty('--lanes', String(e.lanes));
      // Q-69: twee regels als het past (een uur of langer); de hele titel staat in de tooltip (title).
      box.style.setProperty('--clamp', String(e.len >= 2 ? 2 : 1));
      grid.append(box);
    }
    placeNow(grid, nowAt, from);
    card.append(grid);
    const legend = sourceLegend(new Set(events.map((e) => e.feed)));
    if (legend) card.append(legend);
  }
  root.replaceChildren(card);
}

/**
 * Zet de nu-lijn op zijn plek (of haalt hem weg buiten het bereik van de strook).
 * @param {HTMLElement} grid @param {number | null} nowAt in halve uren vanaf middernacht @param {number} from eerste uur
 */
function placeNow(grid, nowAt, from) {
  let line = /** @type {HTMLElement | null} */ (grid.querySelector('.tagenda-now'));
  if (nowAt === null) { line?.remove(); return; }
  if (!line) { line = el('div', { class: 'tagenda-now', 'aria-hidden': 'true' }); grid.append(line); }
  line.style.setProperty('top', px((nowAt - from * 2) * SLOT_PX));
}

/** Elke minuut (Q-65): elke getekende agenda van vandaag bijwerken (nu-lijn, voorbije afspraken), zonder de rest te tekenen. */
export function tickTodayAgenda() {
  if (!hasTodayAgenda()) return;
  for (const card of document.querySelectorAll('.tagenda')) {
    const root = card.parentElement;
    if (root) renderTodayAgenda(root);
  }
}

/**
 * Bij weinig hoogte (Q-52): schuift het paneel zo dat de nu-lijn in beeld staat, met ongeveer een uur erboven; wat er
 * boven de agenda staat en blijft plakken (de strook van de Tickmanager) telt mee. Past alles al, of is er geen nu-lijn,
 * dan gebeurt er niets. Alleen bij het opbouwen van het paneel, zodat het niet terugspringt terwijl je zelf scrolt.
 * @param {HTMLElement} agenda waar de kaart in staat
 * @param {HTMLElement} scroller het paneel dat scrolt
 */
export function scrollAgendaToNow(agenda, scroller) {
  const line = agenda.querySelector('.tagenda-now');
  if (!line || scroller.scrollHeight <= scroller.clientHeight) return;
  const sticky = /** @type {HTMLElement | null} */ (scroller.querySelector('.side-mgr'));
  const room = (sticky?.offsetHeight ?? 0) + 2 * SLOT_PX + 16;
  const delta = line.getBoundingClientRect().top - scroller.getBoundingClientRect().top - room;
  if (delta > 0) scroller.scrollTop += delta;
}
