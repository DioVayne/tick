import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { dueCount } from '../public/badge.js';
import { agenda } from '../public/calendar.js';
import { waits } from '../public/condwait.js';
import { setTimeZone } from '../public/repeat.js';
import { todaySections } from '../public/today.js';

// Q-48 (testfeature condall): een taak in de stand "Pas als alles klopt" waarvan de tijd voorbij is, maar die nog op een
// plek of Home Assistant-trigger wacht (`cond_wait` van de server), is niet te laat.
const ms = (s: string) => Date.parse(s);
const task = (id: string, remind_at: string | null, extra: object = {}) => ({ id, title: id, remind_at, done: 0, parent_id: null, ...extra });
const now = ms('2026-12-09T12:00:00Z'); // 13:00 in Amsterdam

beforeEach(() => setTimeZone('Europe/Amsterdam'));
afterEach(() => setTimeZone('Europe/Amsterdam'));

const tasks = [
  task('rekening', '2026-12-08T09:00:00Z'), // gisteren, gewoon te laat
  task('lampje', '2026-12-08T17:00:00Z', { cond_wait: true }), // gisteren, wacht op de plek
  task('pakket', '2026-12-09T08:00:00Z', { cond_wait: true }), // vanochtend, wacht op de plek
  task('was', '2026-12-09T10:00:00Z'),
];

describe('waits', () => {
  it('alleen met cond_wait en als de tijd voorbij is', () => {
    expect(waits(task('x', '2026-12-09T08:00:00Z', { cond_wait: true }), now)).toBe(true);
    expect(waits(task('x', '2026-12-09T18:00:00Z', { cond_wait: true }), now)).toBe(false);
    expect(waits(task('x', '2026-12-09T08:00:00Z'), now)).toBe(false);
    expect(waits(task('x', null, { cond_wait: true }), now)).toBe(false);
  });
});

describe('een wachtende taak is niet te laat', () => {
  it('Vandaag: bij Vandaag, niet bij Te laat', () => {
    const { late, today } = todaySections(tasks, new Map(), now);
    expect(late.map((t) => t.id)).toEqual(['rekening']);
    expect(today.map((t) => t.id)).toEqual(['lampje', 'pakket', 'was']);
  });

  it('de teller telt hem mee, maar maakt het getal niet rood', () => {
    expect(dueCount(tasks, now)).toEqual({ count: 4, overdue: 1 });
    expect(dueCount(tasks.filter((t) => t.id !== 'rekening'), now)).toEqual({ count: 3, overdue: 0 });
  });

  it('agenda: niet bij Te laat maar bij vandaag', () => {
    const a = agenda(tasks, now, 7);
    expect(a.overdue.map((i) => i.task.id)).toEqual(['rekening']);
    expect(a.days[0].key).toBe('2026-12-09');
    expect(a.days[0].ms).toBeGreaterThanOrEqual(ms('2026-12-08T23:00:00Z'));
    expect(a.days[0].items.map((i) => i.task.id)).toEqual(['lampje', 'pakket', 'was']);
  });
});
