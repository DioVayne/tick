// Q-50: een herhalende taak in de stand "alles" (tijd én plek of trigger) die deze keer nog wacht, verloopt op de
// "dagwissel" van zijn eigenaar (instelling "Wanneer verloopt een taak?", standaard 04:00, niet 00:00 vanwege uitgaan
// en nachtdiensten). Dan schuift hij door naar de volgende keer, zonder afvinken (src/lapse.ts). Gedeeld met de server.
import { zonedParts, zonedToUtc } from './repeat.js';

/** De standaard dagwissel (HH:MM, in de zone van de eigenaar). */
export const DAY_RESET = '04:00';

/**
 * Zo lang krijgt een keer minstens: een keer verloopt op de eerste dagwissel die minstens zoveel later is. Met 04:00
 * verloopt een keer tot en met 00:00 de volgende ochtend om 04:00; een keer na middernacht (bijvoorbeeld 02:00) krijgt
 * de dag erna (tot 04:00 de ochtend daarop), en verloopt niet al na twee uur.
 */
export const LAPSE_GAP_MS = 4 * 3_600_000;

/** Is dit een geldige dagwissel (HH:MM)? */
export const validReset = (s) => typeof s === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(s);

/**
 * Wanneer verloopt de keer op `occMs` (ms)? De eerste dagwissel `reset` (HH:MM, in de huidige zone van repeat.js; de
 * server zet die met inZone) die minstens LAPSE_GAP_MS na de keer valt. Valt de dagwissel in het gat van de zomertijd,
 * dan geeft zonedToUtc het moment net erna; bestaat hij twee keer (wintertijd), dan het tweede.
 * @param {number} occMs
 * @param {string} [reset]
 * @returns {number}
 */
export function lapseAt(occMs, reset = DAY_RESET) {
  const [h, mi] = clock(reset);
  const from = occMs + LAPSE_GAP_MS;
  const p = zonedParts(from);
  const same = zonedToUtc(p.y, p.m, p.d, h, mi);
  return same >= from ? same : zonedToUtc(p.y, p.m, p.d + 1, h, mi);
}

/** @param {string} reset @returns {number[]} */
const clock = (reset) => (validReset(reset) ? reset : DAY_RESET).split(':').map(Number);

/**
 * Vanaf welk moment een keer nog niet vervallen is op `nowMs`: een keer verloopt (lapseAt ≤ nu) precies als hij
 * uiterlijk LAPSE_GAP_MS vóór de laatste dagwissel tot nu valt. De volgende open keer is dus de eerste ná dit moment.
 * @param {number} nowMs
 * @param {string} [reset]
 * @returns {number}
 */
export function openAfter(nowMs, reset = DAY_RESET) {
  const [h, mi] = clock(reset);
  const p = zonedParts(nowMs);
  const today = zonedToUtc(p.y, p.m, p.d, h, mi);
  return (today <= nowMs ? today : zonedToUtc(p.y, p.m, p.d - 1, h, mi)) - LAPSE_GAP_MS;
}
