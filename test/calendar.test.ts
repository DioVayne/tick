import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { agenda, dayKey, monthGrid, parseTime, pickerDefault, quickDays, startOfDay, taskMoments, tasksByDay } from '../public/calendar.js';
import { occurrencesBetween, setTimeZone } from '../public/repeat.js';

const ms = (s: string) => Date.parse(s);
const task = (id: string, remind_at: string | null, extra: object = {}) => ({ id, title: id, remind_at, done: 0, ...extra });

beforeEach(() => setTimeZone('Europe/Amsterdam'));
afterEach(() => setTimeZone('Europe/Amsterdam'));

describe('monthGrid', () => {
  it('oktober 2026 met maandag als weekstart: 5 weken, begint op ma 28 sep', () => {
    const w = monthGrid(2026, 10, 'mon');
    expect(w).toHaveLength(5);
    expect(w[0][0].key).toBe('2026-09-28');
    expect(w[0][0].inMonth).toBe(false);
    expect(w[4][6].key).toBe('2026-11-01');
  });
  it('met zondag als weekstart begint de eerste rij op zo 27 sep', () => {
    const w = monthGrid(2026, 10, 'sun');
    expect(w[0][0].key).toBe('2026-09-27');
    expect(w[0][0].wd).toBe(6);
    expect(w.every((r) => r.length === 7)).toBe(true);
  });
  it('februari 2027 past precies in 4 weken', () => {
    expect(monthGrid(2027, 2, 'mon')).toHaveLength(4);
  });
});

describe('dagindeling in de ingestelde tijdzone', () => {
  it('23:30 UTC valt in Amsterdam op de volgende dag', () => {
    expect(dayKey(ms('2026-10-19T23:30:00Z'))).toBe('2026-10-20');
    setTimeZone('UTC');
    expect(dayKey(ms('2026-10-19T23:30:00Z'))).toBe('2026-10-19');
  });
  it('startOfDay klopt over de overgang naar wintertijd (zo 25 okt 2026)', () => {
    expect(new Date(startOfDay(2026, 10, 25)).toISOString()).toBe('2026-10-24T22:00:00.000Z');
    expect(new Date(startOfDay(2026, 10, 26)).toISOString()).toBe('2026-10-25T23:00:00.000Z');
  });
});

describe('taskMoments / tasksByDay', () => {
  const from = startOfDay(2026, 10, 1);
  const to = startOfDay(2026, 11, 1);
  it('slaat taken zonder datum, afgeronde en verwijderde over', () => {
    const list = [task('a', null), task('b', '2026-10-05T08:00:00Z', { done: 1 }), task('c', '2026-10-05T08:00:00Z', { deleted_at: 'x' })];
    expect(tasksByDay(list, from, to).size).toBe(0);
  });
  it('sorteert per dag op tijd', () => {
    const m = tasksByDay([task('laat', '2026-10-05T15:00:00Z'), task('vroeg', '2026-10-05T07:00:00Z')], from, to);
    expect(m.get('2026-10-05')!.map((i) => i.task.id)).toEqual(['vroeg', 'laat']);
  });
  it('herhaling: elke zondag vanaf de huidige keer, niet eerder', () => {
    const t = task('r', '2026-10-11T08:00:00Z', { repeat: { rule: 'FREQ=WEEKLY;BYDAY=SU', start: '2026-10-04T08:00:00Z', at: '2026-10-11T08:00:00Z' } });
    expect([...tasksByDay([t], from, to).keys()]).toEqual(['2026-10-11', '2026-10-18', '2026-10-25']);
  });
  it('herhaling verzet naar woensdag: de woensdag staat erin, daarna de zondagen na de keer van het ritme', () => {
    // Zondag 11-10 verzet naar woensdag 14-10: afvinken schuift door naar 18-10, dus 11-10 zelf komt niet meer.
    const rule = { rule: 'FREQ=WEEKLY;BYDAY=SU', start: '2026-10-04T08:00:00Z', at: '2026-10-11T08:00:00Z' };
    const t = task('w', '2026-10-14T08:00:00Z', { repeat: rule });
    expect([...tasksByDay([t], from, to).keys()]).toEqual(['2026-10-14', '2026-10-18', '2026-10-25']);
    // Naar voren verzet (donderdag 8-10): die dag, dan pas de zondag na de keer van het ritme.
    const v = task('v', '2026-10-08T08:00:00Z', { repeat: rule });
    expect([...tasksByDay([v], from, to).keys()]).toEqual(['2026-10-08', '2026-10-18', '2026-10-25']);
  });
  it('herhaling uitgesteld op dezelfde dag: het uitgestelde tijdstip, niet ook nog het oude', () => {
    const t = task('s', '2026-10-11T10:00:00Z', { repeat: { rule: 'FREQ=WEEKLY;BYDAY=SU', start: '2026-10-04T08:00:00Z', at: '2026-10-11T08:00:00Z' } });
    expect(taskMoments(t, from, to)).toEqual([ms('2026-10-11T10:00:00Z'), ms('2026-10-18T08:00:00Z'), ms('2026-10-25T09:00:00Z')]); // 25-10: wintertijd
  });
  it('per minuut of uur: één keer per dag (de eerste), niet honderden', () => {
    const r = { rule: 'FREQ=MINUTELY;INTERVAL=5', start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' };
    const t = task('m', '2026-10-05T08:00:00Z', { repeat: r });
    const got = taskMoments(t, ms('2026-10-05T00:00:00Z'), ms('2026-10-07T22:00:00Z')); // t/m 7 okt Amsterdamse tijd
    // 5 okt 10:00 (nu), dan 6 en 7 okt elk om 00:00 Amsterdamse tijd (= 22:00 UTC de dag ervoor).
    expect(got).toEqual([ms('2026-10-05T08:00:00Z'), ms('2026-10-05T22:00:00Z'), ms('2026-10-06T22:00:00Z')]);
    const h = task('h', '2026-10-05T08:00:00Z', { repeat: { ...r, rule: 'FREQ=HOURLY;UNTIL=20261006' } });
    expect([...tasksByDay([h], from, to).keys()]).toEqual(['2026-10-05', '2026-10-06']);
  });
  it('een herhaling zonder volgende keer valt terug op één keer', () => {
    const t = task('x', '2026-10-05T08:00:00Z', { repeat: { rule: 'ONZIN', start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' } });
    expect(taskMoments(t, from, to)).toEqual([ms('2026-10-05T08:00:00Z')]);
  });
});

describe('occurrencesBetween', () => {
  it('houdt zich aan de cap bij een dagelijkse regel', () => {
    expect(occurrencesBetween('FREQ=DAILY', '2026-01-01T08:00:00Z', ms('2026-01-01T00:00:00Z'), ms('2030-01-01T00:00:00Z'), 10)).toHaveLength(10);
  });
  it('is leeg als het bereik voor de start ligt', () => {
    expect(occurrencesBetween('FREQ=DAILY', '2026-10-10T08:00:00Z', ms('2026-10-01T00:00:00Z'), ms('2026-10-10T00:00:00Z'))).toEqual([]);
  });
});

describe('agenda', () => {
  it('toont achterstallige taken apart en laat lege dagen weg', () => {
    const now = ms('2026-10-19T10:00:00Z');
    const a = agenda([task('oud', '2026-10-10T08:00:00Z'), task('nu', '2026-10-19T12:00:00Z'), task('later', '2026-10-22T08:00:00Z')], now, 30);
    expect(a.overdue.map((i) => i.task.id)).toEqual(['oud']);
    expect(a.days.map((d) => d.key)).toEqual(['2026-10-19', '2026-10-22']);
  });
});

describe('datumkiezer: beginstand en snelknoppen', () => {
  const nine = { h: 9, mi: 0 };
  it('leeg: het volgende hele uur, na 23:00 morgen op de standaardtijd', () => {
    expect(pickerDefault({ y: 2026, m: 10, d: 21, h: 14 }, nine)).toEqual({ day: '2026-10-21', time: '15:00' });
    expect(pickerDefault({ y: 2026, m: 10, d: 21, h: 22 }, nine)).toEqual({ day: '2026-10-21', time: '23:00' });
    expect(pickerDefault({ y: 2026, m: 12, d: 31, h: 23 }, { h: 8, mi: 30 })).toEqual({ day: '2027-01-01', time: '08:30' });
  });
  it('volgende week is de eerste dag van de volgende week, naar de weekstart', () => {
    const wo = { y: 2026, m: 10, d: 21 }; // woensdag
    expect(quickDays(wo, 'mon')).toEqual({ today: '2026-10-21', tomorrow: '2026-10-22', nextWeek: '2026-10-26' });
    expect(quickDays(wo, 'sun').nextWeek).toBe('2026-10-25');
    expect(quickDays({ y: 2026, m: 10, d: 25 }, 'mon').nextWeek).toBe('2026-10-26'); // zondag: morgen
    expect(quickDays({ y: 2026, m: 10, d: 26 }, 'mon').nextWeek).toBe('2026-11-02'); // maandag: over een week
    expect(quickDays({ y: 2026, m: 10, d: 31 }, 'mon').tomorrow).toBe('2026-11-01');
  });
});

describe('parseTime', () => {
  it('leest getypte tijden ruim', () => {
    expect(['7', '07', '715', '7.15', '7:15', '1915', '19:15', ' 23:59 ', '0'].map(parseTime))
      .toEqual(['07:00', '07:00', '07:15', '07:15', '07:15', '19:15', '19:15', '23:59', '00:00']);
  });

  it('met een teken ertussen zijn het uren en minuten, ook met één cijfer (Q-96)', () => {
    expect(['1:5', '1.05', '10:5', '9 30', '12:60', '25:1'].map(parseTime)).toEqual(['01:05', '01:05', '10:05', '09:30', null, null]);
  });

  it('geeft null bij iets dat geen tijd is', () => {
    expect(['', '24', '2400', '760', '7:5:1', 'acht', '12345'].map(parseTime)).toEqual([null, null, null, null, null, null, null]);
  });
});

describe('zones waar de klok om middernacht verspringt (Q-100)', () => {
  // 28 maart 2027: op de Azoren bestaat 00:00-01:00 niet; de dag begint om 01:00 (= 01:00Z).
  it('startOfDay is het eerste moment van die dag, niet 23:00 de avond ervoor', () => {
    for (const [zone, y, m, d] of [['Atlantic/Azores', 2027, 3, 28], ['America/Santiago', 2026, 9, 6], ['America/Havana', 2027, 3, 14]] as const) {
      setTimeZone(zone);
      const at = startOfDay(y, m, d);
      const key = `${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
      expect([zone, dayKey(at)]).toEqual([zone, key]);
      expect([zone, dayKey(at - 1)]).not.toEqual([zone, key]);
    }
  });
  it('bestaat 00:00 twee keer, dan begint de dag bij de eerste', () => {
    setTimeZone('Atlantic/Azores'); // 31 oktober 2027: 01:00 wordt 00:00
    const at = startOfDay(2027, 10, 31);
    expect(new Date(at).toISOString()).toBe('2027-10-31T00:00:00.000Z');
    expect(dayKey(at - 1)).toBe('2027-10-30');
  });
  it('een taak per uur staat ook na zo een dag nog op elke dag', () => {
    setTimeZone('Atlantic/Azores');
    const hourly = task('u', '2027-03-26T12:00:00Z', { repeat: { rule: 'FREQ=HOURLY', start: '2027-03-26T12:00:00Z', at: '2027-03-26T12:00:00Z' } });
    const days = taskMoments(hourly, startOfDay(2027, 3, 26), startOfDay(2027, 3, 31)).map(dayKey);
    expect(days).toEqual(['2027-03-26', '2027-03-27', '2027-03-28', '2027-03-29', '2027-03-30']);
  });
});
