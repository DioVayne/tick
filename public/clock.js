// Minuutklok (Q-65): Tick kan uren open staan (pc). Alles wat "nu" of "vandaag" toont (de nu-lijn in de agenda van
// vandaag en in het weekrooster, voorbije vakjes, de kalender, de lijst Vandaag) hoort dan mee te lopen. Deze klok tikt
// op elke hele minuut en zegt erbij of het een nieuwe dag is (in de ingestelde tijdzone). Timers lopen niet door als de
// computer slaapt; daarom kijkt de klok ook bij terugkomen (zichtbaar worden, focus) meteen of de minuut of dag verschoof.
// De kern is zonder DOM en met een in te spuiten tijd en timer, zodat hij met een nep-klok te testen is.
import { dayKey } from './calendar.js';

/** Tijd tot de volgende hele minuut (ms), minstens 1 ms. @param {number} now */
export const msToNextMinute = (now) => 60_000 - (now % 60_000) || 60_000;

/**
 * @typedef {{ now?: () => number, setTimer?: (fn: () => void, ms: number) => any, clearTimer?: (id: any) => void, day?: (ms: number) => string }} ClockDeps
 * @typedef {(info: { now: number, newDay: boolean }) => void} ClockListener
 */

/** @param {ClockDeps} [deps] */
export function createClock({ now = Date.now, setTimer = (fn, ms) => setTimeout(fn, ms), clearTimer = (id) => clearTimeout(id), day = dayKey } = {}) {
  /** @type {Set<ClockListener>} */
  const listeners = new Set();
  let minute = Math.floor(now() / 60_000);
  let today = day(now());
  /** @type {any} */
  let timer = null;

  /** Kijkt of de minuut (of dag) verschoof en roept dan iedereen af; plant de volgende tik. */
  function check() {
    const t = now();
    const m = Math.floor(t / 60_000);
    if (m !== minute) {
      minute = m;
      const d = day(t);
      const newDay = d !== today;
      today = d;
      for (const fn of [...listeners]) {
        try { fn({ now: t, newDay }); } catch (e) { console.error(e); }
      }
    }
    schedule();
  }

  function schedule() {
    if (timer !== null) clearTimer(timer);
    timer = setTimer(check, msToNextMinute(now()) + 50); // net over de minuut, zodat Math.floor zeker verder is
  }

  return {
    check,
    start: schedule,
    stop() { if (timer !== null) clearTimer(timer); timer = null; },
    /** Afroepen op elke nieuwe minuut; geeft een functie terug om weer af te melden. @param {ClockListener} fn */
    onMinute(fn) { listeners.add(fn); return () => { listeners.delete(fn); }; },
  };
}

/** De klok van de app. */
export const clock = createClock();

/** Start de klok; bij terugkomen in het tabblad of venster meteen kijken (timers slapen mee met de computer). */
export function startClock() {
  clock.start();
  document.addEventListener('visibilitychange', () => { if (!document.hidden) clock.check(); });
  window.addEventListener('focus', () => clock.check());
}

/** @param {ClockListener} fn */
export const onMinute = (fn) => clock.onMinute(fn);
