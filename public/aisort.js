// Testfeature "aimanager" (Q-87): de soort van een oude taak voor de Tickmanager met AI-hulp. Puur, zonder DOM, zodat
// de tests hem kunnen gebruiken. Klein en Groot komen uit de duur (aiduration: geschat of met de hand), Onduidelijk uit
// de lijst van de server (src/aimanager.ts). Een duur met de hand wint van "onduidelijk": wie hem koos, weet wat het is.
// Taken van 16 tot 59 minuten (een halfuurtje) hebben geen soort: die staan alleen in "Gewoon alles".

/** Hooguit zoveel minuten is Klein. */
export const SMALL_MAX = 15;
/** Vanaf zoveel minuten is Groot. */
export const BIG_MIN = 60;
/** De soorten in de volgorde van de knoppen. */
export const KINDS = /** @type {const} */ (['small', 'big', 'unclear']);

/** @typedef {'small' | 'big' | 'unclear'} Kind */

/**
 * De soort van een taak, of null (tussen 15 en 60 minuten, of nog niet ingedeeld: alleen in "Gewoon alles").
 * @param {{ id: string, duration_min?: number | null, duration_source?: string | null }} task
 * @param {Set<string>} unclear
 * @returns {Kind | null}
 */
export function kindOf(task, unclear) {
  const m = typeof task.duration_min === 'number' && task.duration_min > 0 ? task.duration_min : null;
  if (task.duration_source !== 'user' && unclear.has(task.id)) return 'unclear';
  if (m === null) return null;
  if (m <= SMALL_MAX) return 'small';
  if (m >= BIG_MIN) return 'big';
  return null;
}

/**
 * Welke soorten er nu taken hebben.
 * @param {{ id: string, duration_min?: number | null, duration_source?: string | null }[]} tasks
 * @param {Set<string>} unclear
 * @returns {Set<Kind>}
 */
export function kindsPresent(tasks, unclear) {
  /** @type {Set<Kind>} */
  const out = new Set();
  for (const x of tasks) {
    const k = kindOf(x, unclear);
    if (k) out.add(k);
  }
  return out;
}

/**
 * Hoeveel oude taken er per soort zijn (voor de aantallen op de kaarten, Q-90), plus `half`: taken met een duur
 * tussen Klein en Groot (een halfuurtje), die alleen in "Gewoon alles" staan.
 * @param {{ id: string, duration_min?: number | null, duration_source?: string | null }[]} tasks
 * @param {Set<string>} unclear
 * @returns {Record<Kind | 'half', number>}
 */
export function countKinds(tasks, unclear) {
  const out = { small: 0, big: 0, unclear: 0, half: 0 };
  for (const x of tasks) {
    const k = kindOf(x, unclear);
    if (k) out[k]++;
    else if (typeof x.duration_min === 'number' && x.duration_min > 0) out.half++;
  }
  return out;
}
