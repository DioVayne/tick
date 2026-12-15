import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { createClock, msToNextMinute } from '../public/clock.js';
import { todayAgenda } from '../public/agendagrid.js';
import { setTimeZone } from '../public/repeat.js';

// Q-65: de nu-lijn en "vandaag" lopen mee als Tick lang open staat. Een nep-klok: tijd en timer in eigen hand.
function fakeClock(start: number) {
  let t = start;
  let pending: { fn: () => void; at: number } | null = null;
  const clock = createClock({
    now: () => t,
    setTimer: (fn, ms) => { pending = { fn, at: t + ms }; return 1; },
    clearTimer: () => { pending = null; },
  });
  return {
    clock,
    /** Tijd verder; de timer gaat af als zijn moment voorbij is (zoals de browser). */
    advance(ms: number) {
      const end = t + ms;
      while (pending && pending.at <= end) { const p = pending; pending = null; t = p.at; p.fn(); }
      t = end;
    },
    /** Tijd verder zonder dat de timer afgaat (computer sliep). */
    sleep(ms: number) { t += ms; },
    get timerAt() { return pending?.at ?? null; },
  };
}

beforeEach(() => setTimeZone('Europe/Amsterdam'));
afterEach(() => setTimeZone('Europe/Amsterdam'));

describe('minuutklok', () => {
  it('tijd tot de volgende hele minuut', () => {
    expect(msToNextMinute(Date.parse('2026-12-15T13:50:00Z'))).toBe(60_000);
    expect(msToNextMinute(Date.parse('2026-12-15T13:50:45Z'))).toBe(15_000);
  });

  it('tikt op elke hele minuut, niet ertussen', () => {
    const f = fakeClock(Date.parse('2026-12-15T13:50:30Z'));
    const seen: number[] = [];
    f.clock.onMinute(({ now }) => seen.push(now));
    f.clock.start();
    f.advance(20_000);
    expect(seen).toHaveLength(0);
    f.advance(15_000); // 13:51:05
    expect(seen).toHaveLength(1);
    f.advance(3 * 60_000);
    expect(seen).toHaveLength(4);
  });

  it('na middernacht (Amsterdam) zegt de klok: nieuwe dag', () => {
    const f = fakeClock(Date.parse('2026-12-15T22:58:30Z')); // 23:58:30 in Amsterdam
    const days: boolean[] = [];
    f.clock.onMinute(({ newDay }) => days.push(newDay));
    f.clock.start();
    f.advance(3 * 60_000);
    expect(days).toEqual([false, true, false]);
  });

  it('na slaapstand: bij terugkomen meteen bijgewerkt, ook de dag', () => {
    const f = fakeClock(Date.parse('2026-12-15T13:50:00Z'));
    const seen: { now: number; newDay: boolean }[] = [];
    f.clock.onMinute((x) => seen.push(x));
    f.clock.start();
    f.sleep(20 * 60 * 60_000); // de timer ging niet af
    f.clock.check(); // zichtbaar of focus
    expect(seen).toEqual([{ now: Date.parse('2026-12-16T09:50:00Z'), newDay: true }]);
    f.clock.check(); // zelfde minuut: niets
    expect(seen).toHaveLength(1);
    expect(f.timerAt).not.toBeNull();
  });

  it('afmelden werkt, en een fout in één luisteraar stopt de rest niet', () => {
    const f = fakeClock(Date.parse('2026-12-15T13:50:30Z'));
    let a = 0, b = 0;
    const off = f.clock.onMinute(() => { a++; });
    f.clock.onMinute(() => { throw new Error('stuk'); });
    f.clock.onMinute(() => { b++; });
    f.clock.start();
    const err = console.error;
    console.error = () => {};
    try {
      f.advance(60_000);
      off();
      f.advance(60_000);
    } finally { console.error = err; }
    expect([a, b]).toEqual([1, 2]);
  });

  it('de nu-lijn van de agenda van vandaag schuift met de minuut mee', () => {
    const at = (s: string) => todayAgenda([], Date.parse(s)).nowAt;
    const a = at('2026-12-15T13:50:00Z'); // 14:50
    const b = at('2026-12-15T13:51:00Z');
    expect(a).toBeCloseTo(29 + 2 / 3);
    expect(b! - a!).toBeCloseTo(1 / 30);
  });
});
