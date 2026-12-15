import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { setTimeZone } from '../public/repeat.js';
import { DAY_FROM, DAY_TO, emptyPanel, todayAgenda } from '../public/agendagrid.js';
import { call } from './helpers';

// Q-43: op de pc een wisselknop Vandaag | Taken bovenin de zijbalk (op een tablet in de kopregel) en rechts naast Vandaag
// de afspraken van vandaag uit de gekoppelde agenda.
const ms = (s: string) => Date.parse(s);
const now = ms('2026-12-07T10:00:00Z'); // 11:00 in Amsterdam
const ev = (title: string, start: string, end: string, extra: object = {}) => ({ feed: 'f', title, start: ms(start), end: ms(end), allDay: false, ...extra });

beforeEach(() => setTimeZone('Europe/Amsterdam'));
afterEach(() => setTimeZone('Europe/Amsterdam'));

describe('todayAgenda', () => {
  it('alleen de afspraken van vandaag, met voorbij, en de dag van 08:00 tot 18:00', () => {
    const a = todayAgenda([
      ev('Overleg', '2026-12-07T08:30:00Z', '2026-12-07T09:30:00Z'), // 09:30-10:30, voorbij
      ev('Lunch', '2026-12-07T11:30:00Z', '2026-12-07T12:30:00Z'),
      ev('Morgen', '2026-12-08T09:00:00Z', '2026-12-08T10:00:00Z'),
    ], now);
    expect(a.events.map((e) => [e.title, e.past])).toEqual([['Overleg', true], ['Lunch', false]]);
    expect(a.events[0].top).toBe(19); // 09:30 = halfuur 19
    expect([a.from, a.to]).toEqual([DAY_FROM, DAY_TO]);
    expect(a.nowAt).toBe(22); // 11:00
  });

  it('een vroege of late afspraak rekt de dag op; nu buiten de strook geeft geen lijn', () => {
    const a = todayAgenda([ev('Vroeg', '2026-12-07T05:15:00Z', '2026-12-07T06:00:00Z'), ev('Laat', '2026-12-07T19:00:00Z', '2026-12-07T20:30:00Z')], ms('2026-12-07T04:00:00Z'));
    expect([a.from, a.to]).toEqual([6, 22]);
    expect(a.nowAt).toBeNull();
  });

  it('hele dag en "telt niet als bezet" als regel bovenaan, niet in de strook', () => {
    const a = todayAgenda([
      ev('Verjaardag Sam', '2026-12-06T23:00:00Z', '2026-12-07T23:00:00Z', { allDay: true }),
      ev('Thuiswerken', '2026-12-07T08:00:00Z', '2026-12-07T16:00:00Z', { free: true }),
    ], now);
    expect(a.events).toEqual([]);
    expect(a.notes).toEqual(['Verjaardag Sam', 'Thuiswerken']);
  });

  it('zonder agenda: niets', () => {
    expect(todayAgenda(null, now).events).toEqual([]);
  });
});

// Q-52: agenda van vandaag op elke lijst, onder de Tickmanager-strook.
describe('emptyPanel', () => {
  const p = (agenda: boolean, managerOn: boolean, managerOpen = false) => emptyPanel({ agenda, managerOn, managerOpen });
  it('agenda en Tickmanager: allebei, onder elkaar', () => expect(p(true, true)).toBe('both'));
  it('Tickmanager uit: alleen de agenda', () => expect(p(true, false)).toBe('agenda'));
  it('pagina van de Tickmanager open: alleen de agenda, geen dubbele strook', () => expect(p(true, true, true)).toBe('agenda'));
  it('geen agenda: zoals voorheen', () => {
    expect(p(false, true)).toBe('manager');
    expect(p(false, false)).toBe('pick');
    expect(p(false, true, true)).toBe('pick');
  });
});

describe('bedrading', () => {
  it('Q-52: paneel kiest met emptyPanel, schuift naar nu, afspraak opent de kalender', async () => {
    const detail = await (await call('/detail.js')).text();
    expect(detail).toContain('emptyPanel(');
    expect(detail).toContain('scrollAgendaToNow(bottom, root)');
    const ta = await (await call('/todayagenda.js')).text();
    expect(ta).toContain('openCalendar({ start: e.start, title: e.title })');
    const cal = await (await call('/calendarview.js')).text();
    expect(cal).toContain('if (focus) showBusy(focus);');
    const app = await (await call('/app.js')).text();
    expect(app).toContain('onAgendaOpen((focus) => showCalendar(focus));');
  });

  it('wisselknop in zijbalk en kopregel, agenda rechts, module in de shell', async () => {
    const side = await (await call('/sidebar.js')).text();
    expect(side).toContain("id: 'side-switch'");
    expect(side).toContain("id: 'btn-tasks'");
    expect(side).toContain('side-today-row'); // de telefoon houdt de regel Vandaag van Q-41 in het menu
    const html = await (await call('/')).text();
    expect(html).toContain('id="top-switch"');
    const detail = await (await call('/detail.js')).text();
    expect(detail).toContain('renderTodayAgenda(root)');
    const sw = await (await call('/sw.js')).text();
    expect(sw).toContain("'/todayagenda.js'");
    const bb = await (await call('/bottombar.css')).text();
    expect(bb).toContain('html[data-bottombar] #top-switch, html[data-bottombar] #side-switch { display: none; }');
  });
});
