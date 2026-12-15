import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { dayEvents, feedSources, gridDays, SOURCE_COLORS, todayAgenda } from '../public/agendagrid.js';
import { setTimeZone } from '../public/repeat.js';

// Q-53: uit welke agenda een afspraak komt. Met twee of meer gekoppelde agenda's krijgt elke agenda een kleur (op de
// volgorde van koppelen) en houden de afspraken bij uit welke agenda ze komen.
const ms = (s: string) => Date.parse(s);
const ev = (feed: string, title: string, start: string, end: string) => ({ feed, title, start: ms(start), end: ms(end), allDay: false });

beforeEach(() => setTimeZone('Europe/Amsterdam'));
afterEach(() => setTimeZone('Europe/Amsterdam'));

describe('feedSources', () => {
  it('met één agenda (of geen) niets: dan verandert het beeld niet', () => {
    expect(feedSources([]).size).toBe(0);
    expect(feedSources(null).size).toBe(0);
    expect(feedSources([{ id: 'a', name: 'Werk' }]).size).toBe(0);
  });

  it('met twee of meer een kleur per agenda op volgorde, en de naam (leeg als die er niet is)', () => {
    const m = feedSources([{ id: 'a', name: ' Werk ' }, { id: 'b', name: '' }, { id: 'c', name: 'Sam' }]);
    expect([...m.values()]).toEqual([
      { id: 'a', name: 'Werk', n: 0 },
      { id: 'b', name: '', n: 1 },
      { id: 'c', name: 'Sam', n: 2 },
    ]);
  });

  it('Q-56: een zelf gekozen kleur gaat voor de automatische; een ongeldige telt niet', () => {
    const m = feedSources([{ id: 'a', name: 'Werk', color: 5 }, { id: 'b', name: '', color: null }, { id: 'c', name: 'Sam', color: 99 }]);
    expect([...m.values()].map((s) => s.n)).toEqual([5, 1, 2]);
  });

  it('Q-70: een eigen kleur wordt class-sleutel cRRGGBB met de hexcode erbij; een ongeldige telt niet', () => {
    const m = feedSources([{ id: 'a', name: 'Werk', color: '#A1B2C3' }, { id: 'b', name: '', color: '#xyz' }, { id: 'c', name: 'Sam', color: 6 }]);
    expect([...m.values()].map((s) => [s.n, s.hex])).toEqual([['ca1b2c3', '#a1b2c3'], [1, undefined], [6, undefined]]);
  });

  it('na de laatste kleur beginnen de kleuren opnieuw', () => {
    const feeds = Array.from({ length: SOURCE_COLORS + 2 }, (_, i) => ({ id: `f${i}`, name: `Agenda ${i}` }));
    const m = feedSources(feeds);
    expect(m.get(`f${SOURCE_COLORS}`)?.n).toBe(0);
    expect(m.get(`f${SOURCE_COLORS + 1}`)?.n).toBe(1);
  });
});

describe('afspraken onthouden hun agenda', () => {
  it('dezelfde afspraak uit twee agenda\'s staat twee keer naast elkaar, elk met zijn eigen agenda', () => {
    const busy = [
      ev('eigen', 'Overleg met Alex', '2026-12-07T09:00:00Z', '2026-12-07T10:00:00Z'),
      ev('van-sam', 'Overleg met Alex', '2026-12-07T09:00:00Z', '2026-12-07T10:00:00Z'),
    ];
    const [day] = gridDays(ms('2026-12-07T08:00:00Z'), 1);
    const out = dayEvents(day, busy);
    expect(out.map((e) => [e.feed, e.lane, e.lanes])).toEqual([['eigen', 0, 2], ['van-sam', 1, 2]]);
    const today = todayAgenda(busy, ms('2026-12-07T08:00:00Z'));
    expect(today.events.map((e) => e.feed)).toEqual(['eigen', 'van-sam']);
  });
});
