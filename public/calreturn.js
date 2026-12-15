// Q-69: Instellingen › Agenda's ververst als je terugkomt in Tick (bijvoorbeeld uit de telefoonagenda's van de
// Android-app). De app stuurt de agenda's net ná het terugkomen, dus na een korte pauze nog een keer. Geen imports
// buiten de browser-API's: de tests gebruiken dit bestand direct met een eigen klok.

/** Na het terugkomen meteen, en daarna nog na deze pauzes (ms): de eerste sync van de app komt net later binnen. */
export const RETURN_DELAYS = [0, 4000, 12000];

/**
 * Maakt een functie die bij terugkomen `refresh` aanroept, meteen en na `delays`, zolang `active()` waar is.
 * Een nieuwe terugkomst vervangt de nog lopende pauzes van de vorige (geen dubbele verversingen); focus,
 * visibilitychange en pageshow komen vaak samen, dus binnen `gap` ms na de vorige telt een terugkomst niet.
 * @param {{ active: () => boolean, refresh: () => void, delays?: number[], gap?: number, now?: () => number,
 *   setTimer?: (fn: () => void, ms: number) => unknown, clearTimer?: (id: unknown) => void }} opts
 */
export function returnRefresher({ active, refresh, delays = RETURN_DELAYS, gap = 1000, now = Date.now, setTimer = setTimeout, clearTimer = clearTimeout }) {
  /** @type {unknown[]} */
  let timers = [];
  let last = -Infinity;
  const run = () => { if (active()) refresh(); };
  return () => {
    if (now() - last < gap) return;
    last = now();
    timers.forEach((id) => clearTimer(id));
    timers = [];
    if (!active()) return;
    for (const ms of delays) {
      if (ms <= 0) run();
      else timers.push(setTimer(run, ms));
    }
  };
}
