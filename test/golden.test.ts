import { describe, expect, it } from 'vitest';
// tools/golden.mjs: answers of the JavaScript modules in public/ for a fixed set of inputs, which the Kotlin ports in
// android/logic must repeat (docs/native-plan.md, "Logic parity").
import { FIXTURE_DIR, fixtures } from '../tools/golden.mjs';

declare global {
  interface ImportMeta {
    glob<T = unknown>(pattern: string, options?: { query?: string; import?: string; eager?: boolean }): Record<string, T>;
  }
}

const committed = import.meta.glob<string>('../android/logic/src/test/resources/golden/*.json', { query: '?raw', import: 'default', eager: true });
const file = (name: string) => `../${FIXTURE_DIR}/${name}.json`;

describe('golden fixtures for the Android app (tools/golden.mjs)', () => {
  const now = fixtures();

  it('the committed fixtures are what the JavaScript gives now (else: node tools/golden.mjs, then fix the Kotlin port)', () => {
    for (const [name, text] of Object.entries(now)) expect(committed[file(name)], `${FIXTURE_DIR}/${name}.json is stale`).toBe(text);
  });

  it('there is no fixture file without a module in the script', () => {
    expect(Object.keys(committed).sort()).toEqual(Object.keys(now).map(file).sort());
  });

  it('today: every group has cases, with the answer next to the input', () => {
    const today = JSON.parse(now.today);
    expect(today.source).toBe('public/today.js');
    for (const group of ['sections', 'defaults', 'slots']) {
      expect(today[group].length, group).toBeGreaterThan(0);
      for (const c of today[group]) expect(c, group).toHaveProperty('expect');
    }
    // The clock-change nights are in: a day of 23 and of 25 hours.
    const start = (name: string) => Date.parse(today.sections.find((c: { name: string }) => c.name.startsWith(name)).expect.dayStart);
    expect(start('Amsterdam, the night the clock goes forward')).toBe(Date.parse('2026-03-28T23:00:00Z'));
    expect(start('Amsterdam, the night the clock goes back')).toBe(Date.parse('2026-10-24T22:00:00Z'));
  });
});
