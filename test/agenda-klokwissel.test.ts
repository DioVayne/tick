import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { dayEvents, daySlots, gridDays, rowOf, todayAgenda } from '../public/agendagrid.js';
import { fromWallInput, setTimeZone, toWallInput } from '../public/repeat.js';

// Q-106: op de dag dat de klok verzet wordt staan afspraken, de nu-lijn en de halve uren op dezelfde wandklok.
const reset = () => setTimeZone('Europe/Amsterdam');
beforeEach(reset);
afterEach(reset);

const ms = Date.parse;
const ev = (start: string, end: string, title = 'Tandarts') => ({ start: ms(start), end: ms(end), title, allDay: false });
const spring = () => gridDays(ms('2027-03-28T00:30:00Z'), 1)[0]; // 02:00 wordt 03:00
const autumn = () => gridDays(ms('2027-10-30T22:30:00Z'), 1)[0]; // 03:00 wordt 02:00
const place = (day: ReturnType<typeof spring>, ...evs: ReturnType<typeof ev>[]) => dayEvents(day, evs).map((e) => [e.top, e.len]);

describe('rooster op de dag van de klokwissel', () => {
  it('een afspraak om 14:00 staat op 14:00, net als de halve uren eronder', () => {
    for (const [day, e] of [
      [spring(), ev('2027-03-28T12:00:00Z', '2027-03-28T13:00:00Z')],
      [autumn(), ev('2027-10-31T13:00:00Z', '2027-10-31T14:00:00Z')],
    ] as const) {
      expect(place(day, e)).toEqual([[28, 2]]);
      expect(daySlots(day, { busy: [e], now: 0 }).flatMap((s, i) => (s.busy ? [i] : []))).toEqual([28, 29]);
    }
  });

  it('vóór de wissel verandert er niets, en tot middernacht loopt door tot onderaan', () => {
    expect(place(spring(), ev('2027-03-28T00:00:00Z', '2027-03-28T00:30:00Z'))).toEqual([[2, 1]]);
    expect(place(spring(), ev('2027-03-28T21:00:00Z', '2027-03-28T23:00:00Z'))).toEqual([[46, 2]]);
    expect(place(autumn(), ev('2027-10-31T22:00:00Z', '2027-11-01T00:00:00Z'))).toEqual([[46, 2]]);
  });

  it('een afspraak over de wissel heen loopt van begin- tot eindtijd op de klok', () => {
    expect(place(spring(), ev('2027-03-28T00:30:00Z', '2027-03-28T01:30:00Z'))).toEqual([[3, 4]]); // 01:30-03:30, één uur
    expect(place(autumn(), ev('2027-10-30T23:30:00Z', '2027-10-31T02:30:00Z'))).toEqual([[3, 4]]); // 01:30-03:30, drie uur
    expect(place(autumn(), ev('2027-10-30T20:00:00Z', '2027-10-31T05:00:00Z'))).toEqual([[0, 12]]); // nachtdienst tot 06:00
  });

  it('in het dubbele uur: nooit een negatieve hoogte, en wat op dezelfde plek staat komt naast elkaar', () => {
    expect(place(autumn(), ev('2027-10-31T00:45:00Z', '2027-10-31T01:15:00Z'))).toEqual([[5.5, 0.5]]); // 02:45 tot de tweede 02:15
    const twice = dayEvents(autumn(), [ev('2027-10-31T00:00:00Z', '2027-10-31T00:30:00Z', 'Eerste'), ev('2027-10-31T01:00:00Z', '2027-10-31T01:30:00Z', 'Tweede')]);
    expect(twice.map((e) => [e.title, e.top, e.lane, e.lanes])).toEqual([['Eerste', 4, 0, 2], ['Tweede', 4, 1, 2]]);
  });

  it('de nu-lijn staat op de klok, ook in de agenda van vandaag', () => {
    for (const [day, now] of [[spring(), ms('2027-03-28T12:15:00Z')], [autumn(), ms('2027-10-31T13:15:00Z')]] as const) {
      expect(rowOf(now, day)).toBe(28.5);
      expect(todayAgenda([], now).nowAt).toBe(28.5);
    }
  });

  it('een gekozen halfuur komt als dezelfde tijd terug en staat dan als gekozen in het rooster', () => {
    for (const day of [spring(), autumn()]) {
      for (const [i, s] of daySlots(day, { now: 0 }).entries()) {
        const wall = toWallInput(new Date(s.at).toISOString());
        expect(ms(fromWallInput(wall)!), wall).toBe(s.at);
        const gap = day.m === 3 && (i === 4 || i === 5); // 02:00 en 02:30 bestaan dan niet: een uur later
        expect(rowOf(s.at, day)).toBe(gap ? i + 2 : i);
      }
    }
    expect(new Date(daySlots(autumn(), { now: 0 })[5].at).toISOString()).toBe('2027-10-31T00:30:00.000Z'); // de eerste 02:30
  });
});
