// Q-64: de Android-app stuurt de agenda's van de telefoon zelf naar Tick (PUT /api/calendar/phone, volledige sleutel).
import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { call, callAs, createUser, json, randomIp } from './helpers';
import { phoneEvent } from '../src/calendar';
import { buildBundle } from '../src/move';

const DAY = 86_400_000;
const keyFor = async (cookie: string, name = 'Pixel 9') =>
  (await json<{ key: string; id: string }>(await call('/api/keys', { auth: null, headers: { cookie }, method: 'POST', json: { name, kind: 'full' } })));
const put = (key: string, body: unknown) => call('/api/calendar/phone', { method: 'PUT', auth: `Bearer ${key}`, json: body });
const timed = (title: string, days: number, extra: object = {}) => {
  const start = Date.now() + days * DAY;
  return { title, start, end: start + 3_600_000, ...extra };
};
type PhoneFeed = { id: string; cal: string; name: string; source: string; device: string; ok_at: string | null; events: number; info: boolean };
type Events = { feeds: { id: string; name: string }[]; events: { feed: string; title: string; allDay: boolean; free: boolean; start: string }[] };

describe('agenda van de telefoon', () => {
  it('aanvinken maakt een agenda met bron telefoon; de afspraken staan in Tick, ook voor de pc', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    const res = await put(key, { device: 'Pixel 9', select: true, calendars: [
      { id: '3', name: 'Werk', events: [timed('Overleg', 1), timed('Lunch', 2, { free: true }), timed('Oud', -5), timed('Ver weg', 60)] },
    ] });
    expect(res.status).toBe(200);
    const { feeds } = await json<{ feeds: PhoneFeed[] }>(res);
    expect(feeds).toEqual([expect.objectContaining({ cal: '3', name: 'Werk', source: 'phone', device: 'Pixel 9', events: 2, info: false })]);
    expect(feeds[0].ok_at).toBeTruthy();
    // Op de pc (sessie): zelfde lijst als iCal-agenda's, met bron en laatst bijgewerkt.
    const list = await json<PhoneFeed[]>(await callAs(u.cookie, '/api/calendar/feeds'));
    expect(list).toEqual([expect.objectContaining({ id: feeds[0].id, source: 'phone', device: 'Pixel 9' })]);
    const ev = await json<Events>(await callAs(u.cookie, '/api/calendar/events'));
    expect(ev.events.map((e) => [e.title, e.free])).toEqual([['Overleg', false], ['Lunch', true]]);
  });

  it('een gewone sync vervangt de afspraken, maar maakt geen nieuwe agenda en haalt er geen weg', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    await put(key, { device: 'Pixel 9', select: true, calendars: [{ id: '3', name: 'Werk', events: [timed('Overleg', 1)] }] });
    const res = await put(key, { device: 'Pixel 9', select: false, calendars: [
      { id: '3', name: 'Werk (nieuw)', events: [timed('Tandarts', 3)] },
      { id: '9', name: 'Niet gekozen', events: [timed('X', 1)] },
    ] });
    const { feeds } = await json<{ feeds: PhoneFeed[] }>(res);
    expect(feeds.map((f) => [f.cal, f.name])).toEqual([['3', 'Werk (nieuw)']]);
    const ev = await json<Events>(await callAs(u.cookie, '/api/calendar/events'));
    expect(ev.events.map((e) => e.title)).toEqual(['Tandarts']);
  });

  it('ontkoppelen op de pc: de volgende sync van de telefoon brengt hem niet terug', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    const first = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'Pixel 9', select: true, calendars: [{ id: '3', name: 'Werk', events: [] }] }));
    expect((await callAs(u.cookie, `/api/calendar/feeds/${first.feeds[0].id}`, { method: 'DELETE' })).status).toBe(200);
    const again = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'Pixel 9', select: false, calendars: [{ id: '3', name: 'Werk', events: [timed('A', 1)] }] }));
    expect(again.feeds).toEqual([]);
    expect(await json(await callAs(u.cookie, '/api/calendar/feeds'))).toEqual([]);
  });

  it('uitvinken op de telefoon (select) haalt de agenda en zijn afspraken weg', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    await put(key, { device: 'Pixel 9', select: true, calendars: [{ id: '3', name: 'Werk', events: [timed('A', 1)] }, { id: '4', name: 'Thuis', events: [timed('B', 1)] }] });
    const res = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'Pixel 9', select: true, calendars: [{ id: '4', name: 'Thuis', events: [timed('B', 1)] }] }));
    expect(res.feeds.map((f) => f.cal)).toEqual(['4']);
    const n = await env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_events WHERE user_id = ?').bind(u.id).first<number>('n');
    expect(n).toBe(1);
  });

  it('twee telefoons met hetzelfde agendanummer zitten elkaar niet in de weg', async () => {
    const u = await createUser();
    const a = await keyFor(u.cookie, 'A');
    const b = await keyFor(u.cookie, 'B');
    await put(a.key, { device: 'Telefoon A', select: true, calendars: [{ id: '1', name: 'Agenda', events: [timed('Van A', 1)] }] });
    await put(b.key, { device: 'Telefoon B', select: true, calendars: [{ id: '1', name: 'Agenda', events: [timed('Van B', 1)] }] });
    await put(a.key, { device: 'Telefoon A', select: true, calendars: [] });
    const list = await json<PhoneFeed[]>(await callAs(u.cookie, '/api/calendar/feeds'));
    expect(list.map((f) => f.device)).toEqual(['Telefoon B']);
  });

  it('informatief zetten op de pc blijft staan na een sync, en de afspraken tellen dan niet als bezet', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    const { feeds } = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'P', select: true, calendars: [{ id: '3', name: 'Partner', events: [] }] }));
    await callAs(u.cookie, `/api/calendar/feeds/${feeds[0].id}`, { method: 'PATCH', json: { info: true, color: 2 } });
    const after = await json<{ feeds: PhoneFeed[] }>(await put(key, { device: 'P', select: false, calendars: [{ id: '3', name: 'Partner', events: [timed('Etentje', 1)] }] }));
    expect(after.feeds[0]).toMatchObject({ info: true });
    const ev = await json<Events>(await callAs(u.cookie, '/api/calendar/events'));
    expect(ev.events[0]).toMatchObject({ title: 'Etentje', free: true });
  });

  it('alleen met een volledige sleutel; sessie en inbox-sleutel mogen niet', async () => {
    const u = await createUser();
    const body = { device: 'P', select: true, calendars: [] };
    expect((await callAs(u.cookie, '/api/calendar/phone', { method: 'PUT', json: body })).status).toBe(403);
    const inbox = await json<{ key: string }>(await call('/api/keys', { auth: null, headers: { cookie: u.cookie }, method: 'POST', json: { name: 'i', kind: 'inbox' } }));
    expect((await put(inbox.key, body)).status).toBe(403);
  });

  it('weigert een kapotte body en te veel agenda\'s', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    expect((await put(key, { select: true, calendars: [] })).status).toBe(400);
    expect((await put(key, { device: 'P', calendars: 'x' })).status).toBe(400);
    expect((await put(key, { device: 'P', calendars: [{ id: '', name: 'x' }] })).status).toBe(400);
    expect((await put(key, { device: 'P', calendars: [{ id: '1' }, { id: '1' }] })).status).toBe(400);
    const many = Array.from({ length: 11 }, (_, i) => ({ id: String(i), name: 'x', events: [] }));
    expect((await put(key, { device: 'P', select: true, calendars: many })).status).toBe(400);
  });

  it('telt niet mee voor het maximum aan iCal-adressen, en de cron haalt hem niet op', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    await put(key, { device: 'P', select: true, calendars: [{ id: '1', name: 'x', events: [] }] });
    const row = await env.DB.prepare("SELECT url_enc, host, key_id FROM calendar_feeds WHERE user_id = ?").bind(u.id).first<{ url_enc: string; key_id: string }>();
    expect(row).toMatchObject({ url_enc: '' });
    expect(row!.key_id).toBeTruthy();
  });

  it('sleutel intrekken haalt de agenda\'s van die telefoon weg', async () => {
    const u = await createUser();
    const { key, id } = await keyFor(u.cookie);
    await put(key, { device: 'P', select: true, calendars: [{ id: '1', name: 'x', events: [timed('A', 1)] }] });
    expect((await call(`/api/keys/${id}`, { auth: null, headers: { cookie: u.cookie }, method: 'DELETE' })).status).toBe(200);
    expect(await json(await callAs(u.cookie, '/api/calendar/feeds'))).toEqual([]);
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_events WHERE user_id = ?').bind(u.id).first<number>('n')).toBe(0);
  });

  it('opnieuw koppelen met hetzelfde account: de agenda gaat over op de nieuwe sleutel', async () => {
    const u = await createUser();
    const { code } = await json<{ code: string }>(await call('/api/pair', { method: 'POST', auth: null, headers: { cookie: u.cookie } }));
    const first = await json<{ key: string }>(await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code }, headers: { 'cf-connecting-ip': randomIp() } }));
    await put(first.key, { device: 'P', select: true, calendars: [{ id: '1', name: 'Werk', events: [timed('A', 1)] }] });
    const { code: code2 } = await json<{ code: string }>(await call('/api/pair', { method: 'POST', auth: null, headers: { cookie: u.cookie } }));
    const second = await json<{ key: string }>(await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code: code2, old_key: first.key }, headers: { 'cf-connecting-ip': randomIp() } }));
    const res = await json<{ feeds: PhoneFeed[] }>(await put(second.key, { device: 'P', select: false, calendars: [{ id: '1', name: 'Werk', events: [timed('B', 1)] }] }));
    expect(res.feeds.map((f) => f.cal)).toEqual(['1']);
  });

  it('opnieuw koppelen met een ander account: de agenda gaat niet mee', async () => {
    const u = await createUser();
    const other = await createUser();
    const { code } = await json<{ code: string }>(await call('/api/pair', { method: 'POST', auth: null, headers: { cookie: u.cookie } }));
    const first = await json<{ key: string }>(await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code }, headers: { 'cf-connecting-ip': randomIp() } }));
    await put(first.key, { device: 'P', select: true, calendars: [{ id: '1', name: 'Werk', events: [timed('A', 1)] }] });
    const { code: code2 } = await json<{ code: string }>(await call('/api/pair', { method: 'POST', auth: null, headers: { cookie: other.cookie } }));
    await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code: code2, old_key: first.key }, headers: { 'cf-connecting-ip': randomIp() } });
    expect(await json(await callAs(u.cookie, '/api/calendar/feeds'))).toEqual([]);
    expect(await json(await callAs(other.cookie, '/api/calendar/feeds'))).toEqual([]);
  });

  it('verhuizen neemt alleen iCal-adressen mee, geen agenda\'s van de telefoon', async () => {
    const u = await createUser();
    const { key } = await keyFor(u.cookie);
    await put(key, { device: 'P', select: true, calendars: [{ id: '1', name: 'Werk', events: [] }] });
    const bundle = await buildBundle(env, u.id, 'https://tick.test');
    expect(bundle.calendars).toEqual([]);
  });
});

describe('phoneEvent', () => {
  it('hele dag als datum, in de tijdzone van de gebruiker', () => {
    const e = phoneEvent({ title: ' Verjaardag ', start: '2026-12-20', end: '2026-12-21', allDay: true }, 'Europe/Amsterdam')!;
    expect(e.title).toBe('Verjaardag');
    expect(new Date(e.start).toISOString()).toBe('2026-12-19T23:00:00.000Z');
    expect(e.end - e.start).toBe(DAY);
  });
  it('ongeldig wordt null; eind voor begin wordt begin', () => {
    expect(phoneEvent({ title: 'x', start: 'morgen', end: 1, allDay: false }, 'UTC')).toBeNull();
    expect(phoneEvent({ title: 'x', start: '20-12-2026', allDay: true }, 'UTC')).toBeNull();
    expect(phoneEvent(null, 'UTC')).toBeNull();
    const e = phoneEvent({ title: 'x', start: 2000, end: 1000 }, 'UTC')!;
    expect(e.end).toBe(2000);
  });
});
