import { beforeAll, describe, expect, it, vi } from 'vitest';
import { startOfDay } from '../public/calendar.js';
import { setTimeZone } from '../public/repeat.js';

// calendarview.js is een pagina van de app: de modules met DOM en opslag vallen hier weg (alleen busyByDay telt), en
// hij hangt bij het laden een toetsluisteraar aan document, dat de Workers-runtime niet heeft.
vi.mock('../public/detail.js', () => ({ selectTask() {} }));
vi.mock('../public/render.js', () => ({ $() {}, el() {}, render() {}, toast() {} }));
vi.mock('../public/api.js', () => ({ Offline: class extends Error {} }));
vi.mock('../public/dialog.js', () => ({ ask: async () => null }));
vi.mock('../public/sidebar.js', () => ({ closeDrawer() {} }));
vi.mock('../public/store.js', () => ({ state: {} }));
vi.mock('../public/agenda.js', () => ({ busyNow: () => null, busyLoaded: () => true, calendarOn: () => true, setFreeTitle: async () => {} }));
vi.mock('../public/icons.js', () => ({ icon() {} }));
let busyByDay: typeof import('../public/calendarview.js').busyByDay;
let linkTipShown: typeof import('../public/calendarview.js').linkTipShown;
let busyChoice: typeof import('../public/calendarview.js').busyChoice;
beforeAll(async () => {
  vi.stubGlobal('document', { addEventListener() {} });
  ({ busyByDay, linkTipShown, busyChoice } = await import('../public/calendarview.js'));
  vi.unstubAllGlobals();
});

describe('kalender: tikken op een afspraak (Q-40)', () => {
  const ev = { feed: 'f', title: 'Weekend weg', start: 0, end: 1, allDay: false };
  it('bezet: kies "telt niet als bezet"', () => expect(busyChoice(ev)).toBe('mark'));
  it('in Tick op niet bezet gezet: terugzetten', () => expect(busyChoice({ ...ev, free: true, marked: true })).toBe('unmark'));
  it('de agenda zegt zelf vrij: alleen uitleg', () => expect(busyChoice({ ...ev, free: true })).toBe('info'));
  it('zonder titel niets (dat zou voor alle afspraken zonder titel gelden)', () => expect(busyChoice({ ...ev, title: '' })).toBeNull());
});

describe('kalender: tip "Koppel je agenda" (Q-39)', () => {
  const base = { on: true, loaded: true, linked: false, dismissed: false };
  it('staat er als de functie aan is, de server antwoordde en er nog geen agenda gekoppeld is', () => {
    expect(linkTipShown(base)).toBe(true);
  });
  it('weg zodra er een agenda gekoppeld is, na ✕, zonder de functie, of zolang de server nog niet antwoordde', () => {
    expect(linkTipShown({ ...base, linked: true })).toBe(false);
    expect(linkTipShown({ ...base, dismissed: true })).toBe(false);
    expect(linkTipShown({ ...base, on: false })).toBe(false);
    expect(linkTipShown({ ...base, loaded: false })).toBe(false); // offline bij het openen: niet zeuren op een gok
  });
});

const H = 3_600_000;
const ev = (start: number, end: number, allDay = false) => ({ feed: 'f', title: 'Afspraak', start, end, allDay });
const days = (map: Map<string, { ms: number }[]>) => [...map.keys()].sort();

describe('kalender: afspraken uit een gekoppelde agenda per dag', () => {
  beforeAll(() => setTimeZone('Europe/Amsterdam'));
  const from = startOfDay(2026, 11, 1);
  const to = startOfDay(2026, 12, 1);

  it('een gewone afspraak staat op één dag, op zijn begintijd', () => {
    const start = startOfDay(2026, 11, 10) + 10 * H;
    const map = busyByDay([ev(start, start + H)], from, to);
    expect(days(map)).toEqual(['2026-11-10']);
    expect(map.get('2026-11-10')?.[0].ms).toBe(start);
  });

  it('over middernacht: op beide dagen, de tweede vanaf 00:00', () => {
    const start = startOfDay(2026, 11, 10) + 22 * H;
    const map = busyByDay([ev(start, start + 4 * H)], from, to);
    expect(days(map)).toEqual(['2026-11-10', '2026-11-11']);
    expect(map.get('2026-11-11')?.[0].ms).toBe(startOfDay(2026, 11, 11));
  });

  it('eindigt precies om middernacht: niet op de volgende dag', () => {
    const start = startOfDay(2026, 11, 10) + 22 * H;
    expect(days(busyByDay([ev(start, startOfDay(2026, 11, 11))], from, to))).toEqual(['2026-11-10']);
  });

  it('hele dagen: het einde is exclusief', () => {
    const one = ev(startOfDay(2026, 11, 10), startOfDay(2026, 11, 11), true);
    expect(days(busyByDay([one], from, to))).toEqual(['2026-11-10']);
    const three = ev(startOfDay(2026, 11, 10), startOfDay(2026, 11, 13), true);
    expect(days(busyByDay([three], from, to))).toEqual(['2026-11-10', '2026-11-11', '2026-11-12']);
  });

  it('afgekapt op het zichtbare stuk, ook over de wintertijd heen', () => {
    // 25 oktober 2026 gaat de klok terug (een dag van 25 uur).
    const long = ev(startOfDay(2026, 10, 20), startOfDay(2026, 11, 3), true);
    expect(days(busyByDay([long], from, to))).toEqual(['2026-11-01', '2026-11-02']);
    expect(days(busyByDay([long], startOfDay(2026, 10, 24), startOfDay(2026, 10, 27))))
      .toEqual(['2026-10-24', '2026-10-25', '2026-10-26']);
    expect(days(busyByDay([ev(startOfDay(2026, 11, 29), startOfDay(2026, 12, 5), true)], from, to)))
      .toEqual(['2026-11-29', '2026-11-30']);
  });

  it('buiten het zichtbare stuk: niets; een afspraak zonder duur telt op zijn begin', () => {
    expect(busyByDay([ev(startOfDay(2026, 10, 1), from)], from, to).size).toBe(0);
    expect(busyByDay([ev(to, to + H)], from, to).size).toBe(0);
    const at = startOfDay(2026, 11, 5) + 9 * H;
    expect(days(busyByDay([ev(at, at)], from, to))).toEqual(['2026-11-05']);
  });
});

describe('zone waar de klok om middernacht verspringt (Q-100)', () => {
  it('een afspraak over zo een middernacht staat op precies twee dagen, en de lus stopt', () => {
    setTimeZone('Atlantic/Azores'); // 28 maart 2027 begint daar om 01:00 (= 01:00Z)
    try {
      const map = busyByDay([ev(Date.parse('2027-03-27T23:00:00Z'), Date.parse('2027-03-28T02:00:00Z'))], startOfDay(2027, 3, 1), startOfDay(2027, 4, 1));
      expect([...map].map(([key, list]) => [key, list.length])).toEqual([['2027-03-27', 1], ['2027-03-28', 1]]);
    } finally { setTimeZone('Europe/Amsterdam'); }
  });
});
