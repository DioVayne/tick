// Agenda's bijwerken schrijft alleen de verschillen naar D1 (gratis limiet: 100.000 geschreven rijen per dag).
// Een tijdelijke trigger telt elke rij die in calendar_events geschreven, gewist of gewijzigd wordt.
import { env } from 'cloudflare:workers';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { call, createUser, json } from './helpers';
import { eventDiff } from '../src/calendar';

const DAY = 86_400_000;
const keyFor = async (cookie: string) =>
  (await json<{ key: string }>(await call('/api/keys', { auth: null, headers: { cookie }, method: 'POST', json: { name: 'Pixel 9', kind: 'full' } })));
const put = (key: string, body: unknown) => call('/api/calendar/phone', { method: 'PUT', auth: `Bearer ${key}`, json: body });
const base = Date.now();
const timed = (title: string, days: number, extra: object = {}) => ({ title, start: base + days * DAY, end: base + days * DAY + 3_600_000, ...extra });
type PhoneFeed = { id: string; ok_at: string | null; events: number };

const writes = async (userId: string) =>
  (await env.DB.prepare('SELECT COUNT(*) AS n FROM test_event_writes WHERE user_id = ?').bind(userId).first<number>('n')) ?? 0;

beforeAll(async () => {
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS test_event_writes (user_id TEXT, op TEXT)'),
    env.DB.prepare(`CREATE TRIGGER IF NOT EXISTS test_ev_ins AFTER INSERT ON calendar_events
      BEGIN INSERT INTO test_event_writes VALUES (NEW.user_id, 'insert'); END`),
    env.DB.prepare(`CREATE TRIGGER IF NOT EXISTS test_ev_del AFTER DELETE ON calendar_events
      BEGIN INSERT INTO test_event_writes VALUES (OLD.user_id, 'delete'); END`),
    env.DB.prepare(`CREATE TRIGGER IF NOT EXISTS test_ev_upd AFTER UPDATE ON calendar_events
      BEGIN INSERT INTO test_event_writes VALUES (OLD.user_id, 'update'); END`),
  ]);
});
afterAll(async () => {
  await env.DB.batch(['test_ev_ins', 'test_ev_del', 'test_ev_upd'].map((t) => env.DB.prepare(`DROP TRIGGER IF EXISTS ${t}`)));
});

describe('agenda bijwerken schrijft alleen de verschillen', () => {
  it('twee keer dezelfde agenda sturen: de tweede keer 0 rijen in calendar_events, en de feed blijft ook staan', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    const events = [timed('Overleg', 1), timed('Lunch', 2, { free: true }), timed('Overleg', 1), { title: 'Vakantie', allDay: true, start: '2099-01-01', end: '2099-01-02' }];
    // Zelfde afspraken, andere volgorde.
    const first = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'Pixel 9', select: true, calendars: [{ id: '3', name: 'Werk', events }] }));
    expect(first.feeds[0].events).toBe(3); // de afspraak in 2099 valt buiten het venster
    const after1 = await writes(u.id);
    expect(after1).toBe(3);
    const second = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'Pixel 9', select: false, calendars: [{ id: '3', name: 'Werk', events: [...events].reverse() }] }));
    expect(await writes(u.id)).toBe(after1);
    // Binnen het uur ook geen nieuwe tijd op de feed.
    expect(second.feeds[0].ok_at).toBe(first.feeds[0].ok_at);
  });

  it('één afspraak verschoven: precies één rij gewist en één toegevoegd', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    await put(key, { device: 'Pixel 9', select: true, calendars: [{ id: '3', name: 'Werk', events: [timed('A', 1), timed('B', 2), timed('C', 3)] }] });
    const before = await writes(u.id);
    const res = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'Pixel 9', select: false, calendars: [{ id: '3', name: 'Werk', events: [timed('A', 1), timed('B', 4), timed('C', 3), timed('D', 5)] }] }));
    expect(res.feeds[0].events).toBe(4);
    const ops = await env.DB.prepare('SELECT op, COUNT(*) AS n FROM test_event_writes WHERE user_id = ? GROUP BY op ORDER BY op').bind(u.id).all<{ op: string; n: number }>();
    expect(await writes(u.id) - before).toBe(3);
    expect(ops.results).toEqual([{ op: 'delete', n: 1 }, { op: 'insert', n: 5 }]);
    const { results } = await env.DB.prepare('SELECT title FROM calendar_events WHERE user_id = ? ORDER BY start_at').bind(u.id).all<{ title: string }>();
    expect(results.map((r) => r.title)).toEqual(['A', 'C', 'B', 'D']);
  });

  it('verschil berekenen: volgorde maakt niet uit, dubbele afspraken tellen apart', () => {
    const iso = (d: number) => new Date(base + d * DAY).toISOString();
    const row = (rid: number, title: string, d: number) => ({ rid, title, start_at: iso(d), end_at: iso(d), all_day: 0, free: 0 });
    const ev = (title: string, d: number) => ({ title, start: base + d * DAY, end: base + d * DAY, allDay: false, free: false });
    expect(eventDiff([row(1, 'A', 1), row(2, 'A', 1), row(3, 'B', 2)], [ev('B', 2), ev('A', 1), ev('A', 1)])).toEqual({ remove: [], add: [] });
    const d = eventDiff([row(1, 'A', 1), row(2, 'A', 1)], [ev('A', 1), ev('C', 3)]);
    expect(d.remove).toHaveLength(1);
    expect(d.add.map((a) => a[0])).toEqual(['C']);
  });
});
