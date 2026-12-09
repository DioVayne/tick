// Het scherm Vandaag (Q-41): de taken achter de teller op het icoon (dueTasks in badge.js), uit alle lijsten, in twee
// blokken: Te laat en Vandaag. In de takenlijst (Alle, een lijst) staan ze niet nog eens bovenaan; daar krijgen ze een
// sterretje (render.js). render.js tekent het scherm; dit bestand rekent (puur, voor de tests).
import { startOfDay } from './calendar.js';
import { zonedParts } from './repeat.js';
import { waits } from './condwait.js'; // testfeature condall

// Tot Q-41 was Vandaag een strook bovenaan de lijst die je open en dicht kon klappen; die stand is niet meer nodig.
try { localStorage.removeItem('tick.dueOpen'); } catch { /* geen opslag */ }

/**
 * De blokken van het scherm. Zelfde taken als de teller (open hoofdtaken met een herinnering vóór middernacht), plus een
 * net afgevinkte taak zolang Annuleren loopt (die zakt naar het bakje onderin, of blijft staan als het een herhaling is
 * die al doorschoof). Vroegste eerst.
 * @param {any[]} tasks
 * @param {Map<string, unknown>} justDone
 * @param {number} nowMs
 * @returns {{ late: any[], today: any[], start: number }}
 */
export function todaySections(tasks, justDone, nowMs) {
  const p = zonedParts(nowMs);
  const start = startOfDay(p.y, p.m, p.d);
  const end = startOfDay(p.y, p.m, p.d + 1);
  const at = (t) => Date.parse(t.remind_at);
  const shown = tasks.filter((t) => !t.parent_id && !t.deleted_at
    && (justDone.has(t.id) || (t.remind_at && !t.done && at(t) < end)));
  shown.sort((a, b) => at(a) - at(b));
  // Een herhaling die net doorschoof, staat (met Annuleren) gewoon bij Vandaag.
  // Testfeature condall (Q-48): een taak die na zijn tijd nog op een plek of trigger wacht, is niet te laat.
  const late = (t) => at(t) < start && !waits(t, nowMs);
  return { late: shown.filter(late), today: shown.filter((t) => !late(t)), start };
}

/**
 * Een nieuwe taak in Vandaag zonder eigen tijd: het volgende hele uur, maar niet later dan 23:59, als
 * 'YYYY-MM-DDTHH:MM' (wandklok in de ingestelde tijdzone, zoals de datumkiezer).
 * @param {number} nowMs
 */
export function todayDefault(nowMs) {
  const p = zonedParts(nowMs);
  const [h, mi] = p.h >= 23 ? [23, 59] : [p.h + 1, 0];
  const two = (/** @type {number} */ n) => String(n).padStart(2, '0');
  return `${p.y}-${two(p.m)}-${two(p.d)}T${two(h)}:${two(mi)}`;
}

/**
 * Waar het wisselvak van de balk onderin heen gaat (bottombar.js). Vandaag en de takenlijst sluiten elkaar uit: op de
 * lijst wijst het naar Vandaag, op Vandaag naar Taken. Staat er een pagina voor (Agenda, Opruimen, Instellingen,
 * Afgerond…), dan terug naar het takenscherm eronder: Vandaag als je daar vandaan kwam, anders Taken.
 * @param {{ page: boolean, today: boolean }} v
 * @returns {'today' | 'tasks'}
 */
export function slotTarget(v) {
  if (v.page) return v.today ? 'today' : 'tasks';
  return v.today ? 'tasks' : 'today';
}
