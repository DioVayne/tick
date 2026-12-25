// Kalenderberekeningen: puur, zonder DOM. Dagen volgen de ingestelde tijdzone (zonedParts), nooit die van de browser.
import { nextOccurrence, occurrencesBetween, parseRule, weekdayOrder, wallToUtc, withZone, zonedParts } from './repeat.js';
import { waits } from './condwait.js'; // condall

const pad = (n) => String(n).padStart(2, '0');

/** Dagsleutel `YYYY-MM-DD` van een UTC-moment, in de ingestelde tijdzone. */
export function dayKey(ms) {
  const p = zonedParts(ms);
  return `${p.y}-${pad(p.m)}-${pad(p.d)}`;
}

const keyOf = (y, m, d) => `${y}-${pad(m)}-${pad(d)}`;

/** Dagsleutel van een wandklok-datum plus n dagen (`m` is 1-12). */
function addDays(y, m, d, n) {
  const t = new Date(Date.UTC(y, m - 1, d + n));
  return keyOf(t.getUTCFullYear(), t.getUTCMonth() + 1, t.getUTCDate());
}

/**
 * Snelknoppen van de datumkiezer. Volgende week is de eerste dag van de volgende week (maandag of zondag,
 * naar de weekstart), dus altijd 1 tot 7 dagen verder.
 * @param {{ y: number, m: number, d: number }} now wandklok van nu
 * @param {'mon' | 'sun'} weekStart
 * @returns {{ today: string, tomorrow: string, nextWeek: string }}
 */
export function quickDays(now, weekStart) {
  const wd = (new Date(Date.UTC(now.y, now.m - 1, now.d)).getUTCDay() + 6) % 7; // 0 = maandag
  const toNext = 7 - ((wd - weekdayOrder(weekStart)[0] + 7) % 7);
  return { today: keyOf(now.y, now.m, now.d), tomorrow: addDays(now.y, now.m, now.d, 1), nextWeek: addDays(now.y, now.m, now.d, toNext) };
}

/**
 * Beginstand van een lege datumkiezer: vandaag op het volgende hele uur; na 23:00 is dat er niet meer,
 * dan wordt het morgen op de standaardtijd.
 * @param {{ y: number, m: number, d: number, h: number }} now wandklok van nu
 * @param {{ h: number, mi: number }} def standaardtijd (getDefaultTime)
 * @returns {{ day: string, time: string }}
 */
export function pickerDefault(now, def) {
  if (now.h < 23) return { day: keyOf(now.y, now.m, now.d), time: `${pad(now.h + 1)}:00` };
  return { day: addDays(now.y, now.m, now.d, 1), time: `${pad(def.h)}:${pad(def.mi)}` };
}

/**
 * Begin van de dag met deze wandklok-datum, als UTC-moment. `m` is 1-12; d mag buiten de maand lopen. Springt de klok om
 * middernacht (Azoren, Chili, Cuba), dan begint de dag om 01:00: wallToUtc schuift over het gat heen. zonedToUtc gaf daar
 * 23:00 de avond ervoor, en wie van dag naar dag stapte kwam dan nooit verder (Q-100).
 */
export function startOfDay(y, m, d) {
  const n = new Date(Date.UTC(y, m - 1, d));
  return wallToUtc(n.getUTCFullYear(), n.getUTCMonth() + 1, n.getUTCDate(), 0, 0);
}

/**
 * Weken van een maandraster (altijd hele weken, 4 tot 6 rijen).
 * @param {number} year
 * @param {number} month 1-12
 * @param {'mon' | 'sun'} weekStart
 * @returns {{ y: number, m: number, d: number, key: string, inMonth: boolean, wd: number }[][]}
 */
export function monthGrid(year, month, weekStart) {
  const order = weekdayOrder(weekStart);
  const first = new Date(Date.UTC(year, month - 1, 1));
  const firstWd = (first.getUTCDay() + 6) % 7; // 0 = maandag
  const lead = (firstWd - order[0] + 7) % 7;
  const days = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const rows = Math.ceil((lead + days) / 7);
  const weeks = [];
  for (let r = 0; r < rows; r++) {
    const week = [];
    for (let c = 0; c < 7; c++) {
      const dt = new Date(Date.UTC(year, month - 1, 1 - lead + r * 7 + c));
      const y = dt.getUTCFullYear();
      const m = dt.getUTCMonth() + 1;
      const d = dt.getUTCDate();
      week.push({ y, m, d, key: keyOf(y, m, d), inMonth: m === month, wd: (dt.getUTCDay() + 6) % 7 });
    }
    weeks.push(week);
  }
  return weeks;
}

/**
 * De momenten waarop een taak in [fromMs, toMs) valt. Een herhalende taak telt vanaf zijn huidige keer mee
 * (eerdere keren zijn niet bewaard): eerst de herinnering zelf, ook als die verzet is naar een dag buiten het ritme,
 * dan de volgende keren van het ritme na de herinnering én na de keer waar het ritme staat (repeat.at), zoals afvinken
 * hem ook laat doorschuiven.
 * @param {any} task
 * @param {number} fromMs
 * @param {number} toMs
 * @returns {number[]}
 */
export function taskMoments(task, fromMs, toMs) {
  if (!task.remind_at || task.done || task.deleted_at) return [];
  const at = Date.parse(task.remind_at);
  if (isNaN(at)) return [];
  if (!task.repeat) return at >= fromMs && at < toMs ? [at] : [];
  try {
    const { freq } = parseRule(task.repeat.rule); // een onbekende regel valt terug op de ene keer
    const current = at >= fromMs && at < toMs ? [at] : [];
    const rhythm = Date.parse(task.repeat.at);
    const after = Math.max(at, isNaN(rhythm) ? at : rhythm);
    const from = Math.max(fromMs, after + 1);
    if (freq === 'HOURLY' || freq === 'MINUTELY') return current.concat(firstPerDay(task.repeat.rule, task.repeat.start, from, toMs, current));
    return current.concat(withZone(task.repeat.zone, () => occurrencesBetween(task.repeat.rule, task.repeat.start, from, toMs)));
  } catch { return at >= fromMs && at < toMs ? [at] : []; }
}

/**
 * Een ritme per uur of minuut: alleen de eerste keer van elke dag (in de ingestelde zone), anders vult één taak de hele
 * agenda. Een dag waarop `taken` al een keer heeft, slaat hij over.
 * @param {string} rule
 * @param {string} start
 * @param {number} fromMs
 * @param {number} toMs
 * @param {number[]} taken
 * @returns {number[]}
 */
function firstPerDay(rule, start, fromMs, toMs, taken) {
  const out = [];
  const dayOf = (ms) => { const p = zonedParts(ms); return `${p.y}-${p.m}-${p.d}`; };
  const seen = new Set(taken.map(dayOf));
  let after = fromMs - 1;
  for (let i = 0; i < 400; i++) {
    const next = nextOccurrence(rule, start, after);
    if (next === null) break;
    const ms = Date.parse(next);
    if (ms >= toMs) break;
    const p = zonedParts(ms);
    if (!seen.has(dayOf(ms))) { seen.add(dayOf(ms)); out.push(ms); }
    after = startOfDay(p.y, p.m, p.d + 1) - 1; // door naar de volgende dag
  }
  return out;
}

/**
 * Taken per dag in [fromMs, toMs), op tijd gesorteerd.
 * @param {any[]} tasks
 * @param {number} fromMs
 * @param {number} toMs
 * @returns {Map<string, { task: any, ms: number }[]>}
 */
export function tasksByDay(tasks, fromMs, toMs) {
  const map = new Map();
  for (const task of tasks) {
    for (const ms of taskMoments(task, fromMs, toMs)) {
      const key = dayKey(ms);
      if (!map.has(key)) map.set(key, []);
      map.get(key).push({ task, ms });
    }
  }
  for (const list of map.values()) list.sort((a, b) => a.ms - b.ms || a.task.title.localeCompare(b.task.title));
  return map;
}

/**
 * Agenda: achterstallige taken en de komende dagen met taken (lege dagen blijven weg).
 * @param {any[]} tasks
 * @param {number} nowMs
 * @param {number} days hoeveel dagen vooruit, vanaf vandaag
 * @returns {{ overdue: { task: any, ms: number }[], days: { key: string, ms: number, items: { task: any, ms: number }[] }[] }}
 */
export function agenda(tasks, nowMs, days) {
  const t = zonedParts(nowMs);
  const today = startOfDay(t.y, t.m, t.d);
  const end = startOfDay(t.y, t.m, t.d + days);
  const overdue = [];
  const waiting = []; // condall (Q-48): wacht na zijn tijd nog op een plek of trigger; staat bij vandaag
  for (const task of tasks) {
    if (!task.remind_at || task.done || task.deleted_at) continue;
    const at = Date.parse(task.remind_at);
    if (at < today) (waits(task, nowMs) ? waiting : overdue).push({ task, ms: at });
  }
  overdue.sort((a, b) => a.ms - b.ms);
  const map = tasksByDay(tasks, today, end);
  if (waiting.length) map.set(dayKey(today), [...waiting.sort((a, b) => a.ms - b.ms), ...(map.get(dayKey(today)) ?? [])]);
  const list = [...map.entries()].sort(([a], [b]) => (a < b ? -1 : 1)).map(([key, items]) => ({ key, ms: Math.max(items[0].ms, today), items }));
  return { overdue, days: list };
}

/**
 * Een getypte tijd als 'HH:MM', of null als het geen tijd is. Ruim: "7" is 07:00, "715" en "7.15" zijn 07:15,
 * "1915" en "19:15" zijn 19:15.
 */
export function parseTime(text) {
  const parts = /^(\d{1,2})[:.\s](\d{1,2})$/.exec(String(text).trim());
  const s = parts ? parts[1] + parts[2].padStart(2, '0') : String(text).trim(); // "1:5" is 01:05, niet 15:00
  if (!/^\d{1,4}$/.test(s)) return null;
  const h = Number(s.length <= 2 ? s : s.slice(0, -2));
  const m = Number(s.length <= 2 ? 0 : s.slice(-2));
  return h <= 23 && m <= 59 ? `${pad(h)}:${pad(m)}` : null;
}
