// Q-69: Instellingen › Agenda's haalt de lijst opnieuw op als je terugkomt in Tick, en kort erna nog eens.
import { describe, expect, it } from 'vitest';
import { RETURN_DELAYS, returnRefresher } from '../public/calreturn.js';

function clock() {
  let t = 0;
  let id = 0;
  const timers = new Map<number, { at: number; fn: () => void }>();
  return {
    now: () => t,
    setTimer: (fn: () => void, ms: number) => { timers.set(++id, { at: t + ms, fn }); return id; },
    clearTimer: (i: unknown) => { timers.delete(i as number); },
    advance(ms: number) {
      const end = t + ms;
      for (;;) {
        const next = [...timers.entries()].filter(([, v]) => v.at <= end).sort((a, b) => a[1].at - b[1].at)[0];
        if (!next) break;
        timers.delete(next[0]);
        t = next[1].at;
        next[1].fn();
      }
      t = end;
    },
    pending: () => timers.size,
  };
}

describe('agenda verversen bij terugkomen', () => {
  it('meteen en na de pauzes, zolang het blok open is', () => {
    const c = clock();
    let n = 0;
    const back = returnRefresher({ active: () => true, refresh: () => n++, ...c });
    back();
    expect(n).toBe(1);
    c.advance(Math.max(...RETURN_DELAYS));
    expect(n).toBe(RETURN_DELAYS.length);
    expect(RETURN_DELAYS.length).toBeGreaterThan(1); // de tweede keer vangt de sync van de app op
  });

  it('niets als Instellingen › Agenda\'s dicht is, en stopt als hij tussendoor dichtgaat', () => {
    const c = clock();
    let open = false;
    let n = 0;
    const back = returnRefresher({ active: () => open, refresh: () => n++, ...c });
    back();
    c.advance(60_000);
    expect(n).toBe(0);
    expect(c.pending()).toBe(0);
    open = true;
    back();
    expect(n).toBe(1);
    open = false;
    c.advance(60_000);
    expect(n).toBe(1);
  });

  it('focus, visibilitychange en pageshow tegelijk tellen als één terugkomst', () => {
    const c = clock();
    let n = 0;
    const back = returnRefresher({ active: () => true, refresh: () => n++, delays: [0, 4000], ...c });
    back(); back(); back();
    expect(n).toBe(1);
    c.advance(4000);
    expect(n).toBe(2);
  });

  it('een nieuwe terugkomst vervangt de lopende pauzes', () => {
    const c = clock();
    let n = 0;
    const back = returnRefresher({ active: () => true, refresh: () => n++, delays: [0, 4000], ...c });
    back();
    c.advance(2000);
    back();
    expect(n).toBe(2);
    c.advance(10_000);
    expect(n).toBe(3); // alleen de pauze van de tweede terugkomst
  });
});
