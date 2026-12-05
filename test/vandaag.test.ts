import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { dueTasks } from '../public/badge.js';
import { setTimeZone } from '../public/repeat.js';
import { slotTarget, todayDefault, todaySections } from '../public/today.js';
import { call } from './helpers';

// Q-41: Vandaag is een eigen scherm (geen strook meer bovenaan de lijst) en het eerste vak van de balk onderin wisselt
// tussen Vandaag en Taken.
const ms = (s: string) => Date.parse(s);
const task = (id: string, remind_at: string | null, extra: object = {}) => ({ id, title: id, remind_at, done: 0, parent_id: null, ...extra });
const now = ms('2026-10-21T10:00:00Z'); // 12:00 in Amsterdam

beforeEach(() => setTimeZone('Europe/Amsterdam'));
afterEach(() => setTimeZone('Europe/Amsterdam'));

describe('todaySections', () => {
  const tasks = [
    task('vanavond', '2026-10-21T20:00:00Z'),
    task('te laat', '2026-10-19T08:00:00Z'),
    task('vanochtend', '2026-10-21T06:00:00Z'),
    task('morgen', '2026-10-22T07:00:00Z'),
    task('zonder', null),
    task('sub', '2026-10-21T06:00:00Z', { parent_id: 'x' }),
    task('af', '2026-10-21T06:00:00Z', { done: 1 }),
  ];

  it('dezelfde taken als de teller, gesplitst in Te laat en Vandaag, vroegste eerst', () => {
    const { late, today } = todaySections(tasks, new Map(), now);
    expect(late.map((t) => t.id)).toEqual(['te laat']);
    expect(today.map((t) => t.id)).toEqual(['vanochtend', 'vanavond']);
    expect([...late, ...today].map((t) => t.id)).toEqual(dueTasks(tasks, now).tasks.map((t: { id: string }) => t.id));
  });

  it('een net afgevinkte taak blijft zolang Annuleren loopt, ook een herhaling die al naar morgen schoof', () => {
    const just = new Map([['af', {}], ['morgen', {}]]);
    const { late, today } = todaySections(tasks, just, now);
    expect(late.map((t) => t.id)).toEqual(['te laat']);
    expect(today.map((t) => t.id)).toEqual(['vanochtend', 'af', 'vanavond', 'morgen']);
  });

  it('de dag volgt de ingestelde tijdzone', () => {
    const late = task('laat', '2026-10-21T22:30:00Z'); // 00:30 morgen in Amsterdam
    expect(todaySections([late], new Map(), now).today).toEqual([]);
    setTimeZone('UTC');
    expect(todaySections([late], new Map(), now).today.map((t) => t.id)).toEqual(['laat']);
  });
});

describe('todayDefault', () => {
  it('een nieuwe taak in Vandaag zonder tijd: het volgende hele uur, in de ingestelde tijdzone', () => {
    expect(todayDefault(now)).toBe('2026-10-21T13:00');
    expect(todayDefault(ms('2026-10-21T10:59:00Z'))).toBe('2026-10-21T13:00');
  });
  it('na 23:00 niet morgen, maar 23:59', () => {
    expect(todayDefault(ms('2026-10-21T21:30:00Z'))).toBe('2026-10-21T23:59'); // 23:30 in Amsterdam
  });
});

describe('slotTarget (het wisselvak van de balk)', () => {
  it('op de takenlijst naar Vandaag, op Vandaag naar Taken', () => {
    expect(slotTarget({ page: false, today: false })).toBe('today');
    expect(slotTarget({ page: false, today: true })).toBe('tasks');
  });
  it('met een pagina ervoor terug naar het takenscherm eronder', () => {
    expect(slotTarget({ page: true, today: false })).toBe('tasks');
    expect(slotTarget({ page: true, today: true })).toBe('today');
  });
});

describe('bedrading', () => {
  it('geen strook meer: duestrip.js is weg, today.js zit in de shell en de balk heeft één wisselvak', async () => {
    expect((await call('/duestrip.js')).status).toBe(404);
    const sw = await (await call('/sw.js')).text();
    expect(sw).toContain("'/today.js'");
    expect(sw).not.toContain('duestrip');
    const render = await (await call('/render.js')).text();
    expect(render).not.toContain('dueStrip');
    expect(render).toContain('function renderToday(root)');
    const bb = await (await call('/bottombar.js')).text();
    expect(bb).toContain("data-bb': 'slot'");
    expect(bb).not.toContain("item('tasks'");
    // De wisselknop klikt de knop Vandaag in de zijbalk aan; die bouwt sidebar.js.
    expect(bb).toContain("getElementById('btn-today')");
    const side = await (await call('/sidebar.js')).text();
    expect(side).toContain("id: 'btn-today'");
  });
});
