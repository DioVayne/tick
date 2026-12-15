// Gekoppelde agenda's in de app: de afspraken van de komende 6 weken (alleen titel en tijden) in het geheugen, voor de
// planner, het herinneringsmenu en de kalender. Bij het openen van de app (en terug na een kwartier) vraagt de app de
// server de feeds te verversen. Zonder CALENDAR_FEEDS of zonder gekoppelde agenda: null, en niets verandert.
import CONFIG from './settings.js';
import { request } from './api.js';
import { t } from './i18n.js';
import { setBusySource } from './planner.js';
import { feedSources } from './agendagrid.js';

/** @typedef {import('./planner.js').Busy & { feed: string, marked?: boolean, info?: boolean }} CalBusy marked: in Tick op "telt niet als bezet" gezet; info: uit een informatieve agenda (Q-61) */

const STALE_MS = 15 * 60_000;
const S = {
  /** @type {CalBusy[] | null} null: geen agenda gekoppeld of nog niet geladen */ events: null,
  at: 0,
  /** @type {Promise<CalBusy[] | null> | null} */ loading: null,
  /** @type {Set<() => void>} */ listeners: new Set(),
  /** @type {Map<string, import('./agendagrid.js').FeedSource>} uit welke agenda (Q-53); leeg met één agenda */ sources: new Map(),
};

export const calendarOn = () => CONFIG.calendarFeeds === true;

/** De afspraken die er nu zijn (null zonder agenda), zonder te laden. */
export const busyNow = () => S.events;

/** Heeft de server al eens geantwoord? Pas dan betekent busyNow() === null echt "geen agenda gekoppeld". */
export const busyLoaded = () => S.at > 0;

/**
 * Uit welke agenda een afspraak komt (Q-53): naam en kleurnummer, of null met maar één gekoppelde agenda (dan hoeft het
 * niet: alles komt uit dezelfde).
 * @param {string | undefined} feed
 */
export const sourceOf = (feed) => (feed && S.sources.get(feed)) || null;

/** De naam van een agenda; zonder naam "Agenda 2" (zijn plek in de lijst). @param {import('./agendagrid.js').FeedSource} src */
export const sourceName = (src) => src.name || t('cal.src_n', { n: [...S.sources.keys()].indexOf(src.id) + 1 });

/** Alle agenda's met hun kleur, voor een legenda (leeg met één agenda). */
export const sourcesNow = () => [...S.sources.values()];

/** Afroepen als de afspraken veranderen (de kalender tekent dan opnieuw). @param {() => void} fn */
export const onAgenda = (fn) => { S.listeners.add(fn); };

/**
 * `free`: de agenda zegt zelf "vrij"; `freeTitles`: de titels die je in Tick op "telt niet als bezet" zette.
 * Q-61: een feed met `info` is informatief: zijn afspraken tellen nooit als bezet (ook als de server dat nog niet zegt).
 * @param {{ feeds: { id: string, name: string, color?: number | null, info?: boolean }[], events: { feed: string, title: string, start: string, end: string, allDay: boolean, free?: boolean, info?: boolean }[], freeTitles?: string[] }} r
 */
function take(r) {
  const before = S.at ? JSON.stringify([S.events, [...S.sources.values()]]) : ''; // het eerste antwoord altijd melden
  S.sources = feedSources(r.feeds);
  const marked = new Set(r.freeTitles ?? []);
  const infoFeeds = new Set(r.feeds.filter((f) => f.info).map((f) => f.id));
  S.events = r.feeds.length
    ? r.events.map((e) => {
      const info = !!e.info || infoFeeds.has(e.feed);
      const mine = !info && !!e.title && marked.has(e.title);
      return { feed: e.feed, title: e.title, start: Date.parse(e.start), end: Date.parse(e.end), allDay: e.allDay, free: !!e.free || mine || info, marked: mine, info };
    })
    : null;
  S.at = Date.now();
  // Q-65: niets veranderd (het verversen elk kwartier)? Dan ook niet opnieuw tekenen: zo springt het scherm niet en blijft
  // een open menu open.
  if (JSON.stringify([S.events, [...S.sources.values()]]) !== before) for (const fn of S.listeners) fn();
  return S.events;
}

/**
 * De afspraken, van de server als ze ouder zijn dan een kwartier. `refresh`: de server haalt verouderde feeds eerst
 * opnieuw op (bij het openen van de app). Offline of een fout: wat er al was.
 * @param {{ refresh?: boolean, force?: boolean }} [o]
 * @returns {Promise<CalBusy[] | null>}
 */
export function loadBusy({ refresh = false, force = false } = {}) {
  if (!calendarOn()) return Promise.resolve(null);
  if (!force && S.at && Date.now() - S.at < STALE_MS) return Promise.resolve(S.events);
  S.loading ??= (refresh ? request('POST', '/api/calendar/refresh') : request('GET', '/api/calendar/events'))
    .then(take, () => S.events)
    .finally(() => { S.loading = null; });
  return S.loading;
}

/**
 * Afspraken met deze titel tellen niet (`free`) of weer wel als bezet, ook alle herhalingen. Gooit bij een fout.
 * @param {string} title @param {boolean} free
 */
export async function setFreeTitle(title, free) {
  take(await request('PUT', '/api/calendar/free', { title, free }));
}

/** Na koppelen of ontkoppelen in de instellingen: meteen opnieuw. */
export const reloadBusy = () => loadBusy({ force: true });

/**
 * Bij het openen van de app, als hij weer zichtbaar wordt of de focus krijgt, en zolang hij open staat elke minuut
 * (Q-65): verversen als het langer dan een kwartier geleden is. `minute`: de minuutklok (clock.js).
 * @param {(fn: () => void) => void} [minute]
 */
export function startAgenda(minute) {
  if (!calendarOn()) return;
  const tick = () => { if (!document.hidden && navigator.onLine) loadBusy({ refresh: true }); };
  tick();
  document.addEventListener('visibilitychange', tick);
  window.addEventListener('focus', tick);
  minute?.(tick);
}

setBusySource(() => loadBusy());
