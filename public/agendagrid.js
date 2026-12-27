// Het rekenwerk van de agenda-kiezer (agendapick.js), zonder DOM: welke dagen, welke halve uren per dag, welke
// afspraken waar staan en welke halve uren de planner voorstelt. Alles in de ingestelde zone (repeat.js). Een afspraak
// blokkeert niets: je mag ook tijdens een afspraak iets plannen; de kiezer laat alleen zien wat er staat.
import { startOfDay } from './calendar.js';
import { BLOCK_MS, busyAt, calendarSlots } from './planner.js';
import { wallToUtc, zonedParts } from './repeat.js';

/** @typedef {import('./planner.js').Busy} Busy */
/** @typedef {{ key: string, y: number, m: number, d: number, wd: number, start: number, end: number }} GridDay */
/** @typedef {{ at: number, h: number, mi: number, past: boolean, busy: Busy | null, tip: boolean, task: string | null }} GridSlot */
/** @typedef {{ title: string, feed?: string, start: number, end: number, top: number, len: number, lane: number, lanes: number, info?: boolean }} GridEvent info: uit een informatieve agenda (Q-61): getoond, maar blokkeert niets */
/** @typedef {{ id: string, name: string, n: number | string, hex?: string }} FeedSource n: kleurnummer (0..SOURCE_COLORS-1): zelf gekozen, anders op volgorde van koppelen; of bij een eigen kleur (Q-70) 'c' + de hexcode zonder #, zodat class `src-${n}` overal blijft werken */

/** Halve uren per dag: de hele dag, 00:00 tot 24:00 (ook voor wie 's nachts leeft). */
export const SLOTS_PER_DAY = 48;
/** Zoveel dagen tegelijk, en zoveel erbij met "Meer dagen". */
export const PAGE_DAYS = 14;
/** Zover kijkt de kiezer hooguit vooruit: zo ver bewaart de server de afspraken (WINDOW_DAYS in src/calendar.ts). */
export const MAX_DAYS = 42;
/** Zonder keuze opent de kiezer hier (of een uur voor nu, als dat later is). */
export const OPEN_HOUR = 6;

const p2 = (/** @type {number} */ n) => String(n).padStart(2, '0');

/**
 * `count` dagen vanaf vandaag (in de ingestelde zone), elk met begin en eind als UTC-moment.
 * @param {number} now
 * @param {number} count
 * @returns {GridDay[]}
 */
export function gridDays(now, count) {
  const p = zonedParts(now);
  /** @type {GridDay[]} */
  const out = [];
  for (let i = 0; i < count; i++) {
    const c = new Date(Date.UTC(p.y, p.m - 1, p.d + i));
    const y = c.getUTCFullYear(), m = c.getUTCMonth() + 1, d = c.getUTCDate();
    out.push({ key: `${y}-${p2(m)}-${p2(d)}`, y, m, d, wd: (c.getUTCDay() + 6) % 7, start: startOfDay(y, m, d), end: startOfDay(y, m, d + 1) });
  }
  return out;
}

/**
 * De halve uren van een dag. `past`: begonnen of voorbij (niet meer te kiezen: een herinnering in het verleden gaat meteen af). `busy`: de afspraak op dat moment (alleen
 * ter informatie). `tip`: een voorstel van de planner. `task`: de titel van een taak met een herinnering in dat halfuur.
 * Op de dag van een zomertijdwissel volgt de rij de wandklok (een uur dubbel of een uur weg, zoals de klok zelf). Een uur
 * dat twee keer komt is het eerste (wallToUtc): dat is ook de tijd die een tik op dat halfuur zet.
 * @param {GridDay} day
 * @param {{ busy?: Busy[] | null, tasks?: { at: number, title: string }[], now: number, tips?: Set<number> }} ctx
 * @returns {GridSlot[]}
 */
export function daySlots(day, { busy, tasks = [], now, tips = new Set() }) {
  /** @type {GridSlot[]} */
  const out = [];
  for (let i = 0; i < SLOTS_PER_DAY; i++) {
    const h = Math.floor(i / 2), mi = (i % 2) * 30;
    const at = wallToUtc(day.y, day.m, day.d, h, mi);
    const task = tasks.find((x) => x.at >= at && x.at < at + BLOCK_MS);
    out.push({ at, h, mi, past: at <= now, busy: busyAt(at, busy), tip: tips.has(at), task: task ? task.title : null });
  }
  return out;
}

/**
 * Waar een moment op een dag staat, in halve uren vanaf middernacht: op de wandklok, net als de rijen van daySlots. Dus
 * niet de verstreken tijd: op de dag dat de klok verzet wordt scheelt dat een uur (Q-106).
 * @param {number} at
 * @param {GridDay} day
 * @returns {number}
 */
export function rowOf(at, day) {
  if (at <= day.start) return 0;
  if (at >= day.end) return SLOTS_PER_DAY;
  const p = zonedParts(at);
  return ((p.h * 60 + p.mi) * 60_000 + (at % 60_000)) / BLOCK_MS;
}

/**
 * De afspraken (geen hele dag) die op deze dag vallen, afgekapt op de dag, met hun plek in halve uren (`top`, `len`).
 * Afspraken die elkaar overlappen staan naast elkaar: `lane` van `lanes`.
 * Q-61: afspraken uit een informatieve agenda staan er ook (met `info`), op hun tijd; ze tellen alleen niet als bezet.
 * @param {GridDay} day
 * @param {Busy[] | null | undefined} busy
 * @returns {GridEvent[]}
 */
export function dayEvents(day, busy) {
  const evs = (busy ?? []).filter((b) => !b.allDay && (!b.free || isInfo(b)) && b.start < day.end && b.end > day.start)
    .map((b) => ({ title: b.title, feed: /** @type {{ feed?: string }} */ (b).feed, info: isInfo(b), start: b.start, end: b.end, s: rowOf(b.start, day), e: rowOf(b.end, day) }))
    // In het uur dat twee keer komt kan het eind op de klok vóór het begin liggen: dan het kleinste vlak.
    .map((ev) => ({ ...ev, e: Math.max(ev.e, ev.s) }))
    .sort((a, b) => a.s - b.s || b.e - a.e);
  /** @type {GridEvent[]} */
  const out = [];
  // Groepen die aan elkaar hangen; binnen een groep krijgt elke afspraak de eerste vrije baan.
  let group = /** @type {GridEvent[]} */ ([]);
  let groupEnd = -Infinity;
  /** @type {number[]} */
  let laneEnds = [];
  const flush = () => { for (const g of group) g.lanes = laneEnds.length; group = []; laneEnds = []; };
  for (const ev of evs) {
    if (ev.s >= groupEnd) { flush(); groupEnd = -Infinity; }
    let lane = laneEnds.findIndex((end) => end <= ev.s);
    if (lane < 0) { lane = laneEnds.length; laneEnds.push(ev.e); } else laneEnds[lane] = ev.e;
    const g = { title: ev.title, feed: ev.feed, ...(ev.info ? { info: true } : {}), start: ev.start, end: ev.end, top: ev.s, len: Math.max(ev.e - ev.s, 0.5), lane, lanes: 1 };
    group.push(g);
    out.push(g);
    groupEnd = Math.max(groupEnd, ev.e);
  }
  flush();
  return out;
}

/** Komt deze afspraak uit een informatieve agenda (Q-61)? @param {Busy} b */
export const isInfo = (b) => !!(/** @type {{ info?: boolean }} */ (b).info);

/** Zoveel kleuren voor agenda's (src-0 … src-7 in style.css); daarna beginnen ze opnieuw. */
export const SOURCE_COLORS = 8;

/** Een zelf gekozen kleur als die geldig is, anders null (automatisch). @param {unknown} c */
export const pickedColor = (c) => (Number.isInteger(c) && /** @type {number} */ (c) >= 0 && /** @type {number} */ (c) < SOURCE_COLORS ? /** @type {number} */ (c) : null);

/** Een eigen kleur (Q-70) als die geldig is ('#rrggbb', kleine letters), anders null. @param {unknown} c */
export const pickedHex = (c) => (typeof c === 'string' && /^#[0-9a-f]{6}$/i.test(c) ? c.toLowerCase() : null);

/** @type {Set<string>} */
const hexRules = new Set();
/** @type {CSSStyleSheet | null} */
let hexSheet = null;
/**
 * Q-70: een eigen kleur heeft geen vaste class in style.css. Zet een regel `.src-cRRGGBB { --src: #rrggbb }` in een
 * eigen stylesheet (CSSOM: mag onder de CSP, inline stijl niet). Zo werkt `src src-${n}` overal zonder aanpassing.
 * In tests (geen document) doet dit niets.
 * @param {string} hex
 */
function hexRule(hex) {
  if (hexRules.has(hex) || typeof document === 'undefined' || typeof CSSStyleSheet === 'undefined') return;
  try {
    if (!hexSheet) {
      hexSheet = new CSSStyleSheet();
      document.adoptedStyleSheets = [...document.adoptedStyleSheets, hexSheet];
    }
    hexSheet.insertRule(`.src-c${hex.slice(1)} { --src: ${hex}; }`, hexSheet.cssRules.length);
    hexRules.add(hex);
  } catch { /* oude browser: dan de automatische kleur van de class src-cRRGGBB niet; er blijft een rand zonder kleur */ }
}

/**
 * De class-sleutel voor een zelf gekozen kleur: een vaste (0..SOURCE_COLORS-1), een eigen (Q-70: 'cRRGGBB'), of null.
 * @param {unknown} color
 * @returns {number | string | null}
 */
export function colorKey(color) {
  const hex = pickedHex(color);
  if (!hex) return pickedColor(color);
  hexRule(hex);
  return 'c' + hex.slice(1);
}

/**
 * Uit welke agenda een afspraak komt (Q-53): per gekoppelde agenda een naam en een kleurnummer, op de volgorde van
 * koppelen (zoals in Instellingen). Met één agenda (of geen) een lege map: dan komt alles uit dezelfde en blijft het
 * beeld zoals het was. `name` kan leeg zijn (geen naam opgegeven); de app toont dan "Agenda 2".
 * Q-56: een zelf gekozen kleur (`color`, 0..SOURCE_COLORS-1, bewaard op de server) gaat voor de automatische.
 * Q-70: of een eigen kleur ('#rrggbb'): dan is `n` 'cRRGGBB' en `hex` de kleur.
 * @param {{ id: string, name?: string, color?: number | string | null }[] | null | undefined} feeds
 * @returns {Map<string, FeedSource>}
 */
export function feedSources(feeds) {
  /** @type {Map<string, FeedSource>} */
  const out = new Map();
  if (!feeds || feeds.length < 2) return out;
  feeds.forEach((f, i) => {
    const hex = pickedHex(f.color);
    out.set(f.id, { id: f.id, name: (f.name ?? '').trim(), n: colorKey(f.color) ?? i % SOURCE_COLORS, ...(hex ? { hex } : {}) });
  });
  return out;
}

/**
 * Titels van afspraken van een hele dag op deze dag, en van afspraken die niet als bezet tellen (die blokkeren niets;
 * ze staan als strookje boven de dag). Afspraken uit een informatieve agenda (Q-61) staan op hun tijd in de dag
 * (dayEvents), dus hier alleen als ze de hele dag duren.
 * @param {GridDay} day
 * @param {Busy[] | null | undefined} busy
 * @returns {string[]}
 */
export function allDayTitles(day, busy) {
  return (busy ?? []).filter((b) => (b.allDay || (b.free && !isInfo(b))) && b.start < day.end && b.end > day.start).map((b) => b.title);
}

/**
 * De voorstellen van de planner (vrije halve uren uit calendarSlots) als set van UTC-momenten.
 * @param {Busy[] | null | undefined} busy
 * @param {number} now
 * @returns {Set<number>}
 */
export function tipSet(busy, now) {
  return busy ? new Set(calendarSlots(busy, now).map((s) => Date.parse(s.at))) : new Set();
}

/**
 * Op welk uur de kiezer opent: een uur voor de keuze; zonder keuze een uur voor nu, maar niet vóór 06:00 (behalve
 * 's nachts zelf: dan het uur van nu).
 * @param {number | null} picked
 * @param {number} now
 * @returns {number}
 */
export function openHour(picked, now) {
  if (picked != null) return Math.max(zonedParts(picked).h - 1, 0);
  const h = zonedParts(now).h;
  return h < OPEN_HOUR ? h : Math.max(h - 1, OPEN_HOUR);
}

// Agenda van vandaag (Q-43, todayagenda.js): de dagstrook rechts naast het scherm Vandaag.
/** Zo vroeg en zo laat loopt de strook minstens (uren); een afspraak erbuiten rekt hem op. */
export const DAY_FROM = 8;
export const DAY_TO = 18;
/**
 * Wat de strook toont, zonder DOM: de afspraken van vandaag (met baan, zoals de agenda-kiezer), de titels van hele-dag-
 * en "telt niet als bezet"-afspraken, het bereik in uren en waar "nu" staat (in halve uren vanaf middernacht, of null
 * buiten het bereik). `past`: de afspraak is voorbij.
 * @param {import('./planner.js').Busy[] | null | undefined} busy
 * @param {number} now
 */
export function todayAgenda(busy, now) {
  const [day] = gridDays(now, 1);
  const events = dayEvents(day, busy).map((e) => ({ ...e, past: e.end <= now }));
  const notes = [...new Set(allDayTitles(day, busy))];
  let from = DAY_FROM, to = DAY_TO;
  for (const e of events) {
    from = Math.min(from, Math.floor(e.top / 2));
    to = Math.max(to, Math.ceil((e.top + e.len) / 2));
  }
  const at = rowOf(now, day);
  const nowAt = at >= from * 2 && at <= to * 2 ? at : null;
  return { day, events, notes, from, to: Math.min(to, 24), nowAt };
}

/**
 * Wat het lege rechterpaneel op de pc toont als er geen taak open is (Q-52), zonder DOM. Met een gekoppelde agenda
 * staat de agenda van vandaag er op elke lijst; met de Tickmanager aan komt die er als smalle strook boven. Staat de
 * pagina van de Tickmanager zelf open, dan alleen de agenda (de strook zou dubbel zijn).
 * @param {{ agenda: boolean, managerOn: boolean, managerOpen: boolean }} s
 * @returns {'both' | 'agenda' | 'manager' | 'pick'}
 */
export function emptyPanel({ agenda, managerOn, managerOpen }) {
  const manager = managerOn && !managerOpen;
  if (agenda) return manager ? 'both' : 'agenda';
  return manager ? 'manager' : 'pick';
}
