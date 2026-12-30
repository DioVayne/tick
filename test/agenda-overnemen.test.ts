// Q-129: "Voortaan van deze telefoon": de sleutel van de native app haalt een stille agenda van een ander toestel weg.
import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { PHONE_SILENT_MS, UNCHANGED_TOUCH_MS } from '../src/calendar';
import { hashKey } from '../src/keys';
import { INBOX, TOKEN, call, callAs, callWith, createUser, json, randomIp } from './helpers';

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
type Key = { key: string; id: string };

/** Logt in zoals de native app (soort `app`). */
async function appKey(cookie: string): Promise<Key> {
  const { code } = await json<{ code: string }>(await callAs(cookie, '/api/pair', { method: 'POST', json: { app: true } }));
  const res = await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code, name: 'Pixel', kind: 'app' }, headers: { 'cf-connecting-ip': randomIp() } });
  const { key } = await json<{ key: string }>(res);
  const row = await env.DB.prepare('SELECT id FROM api_keys WHERE hash = ?').bind(await hashKey(key)).first<{ id: string }>();
  return { key, id: row!.id };
}
const madeKey = async (cookie: string, kind: 'full' | 'inbox') =>
  json<Key>(await callAs(cookie, '/api/keys', { method: 'POST', json: { name: 'Tablet', kind } }));

const event = (title: string) => ({ title, start: Date.now() + DAY, end: Date.now() + DAY + HOUR });
/** Een toestel stuurt zijn agenda's; geeft de nummers van de koppelingen, in dezelfde volgorde. */
async function sends(key: string, cals: string[], select = true): Promise<string[]> {
  const res = await call('/api/calendar/phone', { method: 'PUT', auth: `Bearer ${key}`, json: {
    device: 'Tablet', select, calendars: cals.map((id) => ({ id, name: `Agenda ${id}`, events: [event(`Afspraak ${id}`)] })) } });
  const { feeds } = await json<{ feeds: { id: string; cal: string }[] }>(res);
  return cals.map((c) => feeds.find((f) => f.cal === c)!.id);
}
/** Alsof deze koppeling zo lang geleden voor het laatst binnenkwam. */
const ago = (id: string, ms: number) => {
  const at = new Date(Date.now() - ms).toISOString();
  return env.DB.prepare('UPDATE calendar_feeds SET created_at = ?1, fetched_at = ?1, ok_at = ?1 WHERE id = ?2').bind(at, id).run();
};
const del = (key: string, id: string) => call(`/api/calendar/feeds/${id}`, { method: 'DELETE', auth: `Bearer ${key}` });
const left = async (id: string) => [
  await env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_feeds WHERE id = ?').bind(id).first<number>('n'),
  await env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_events WHERE feed_id = ?').bind(id).first<number>('n'),
];
async function refused(res: Response, status: number, key: string) {
  expect(res.status).toBe(status);
  expect(await json(res)).toMatchObject({ key });
}
const SILENT = PHONE_SILENT_MS + 60_000;

/** Iemand met een ander toestel (gewone sleutel, zoals de oude app) dat één agenda stuurde, en de native app. */
async function two() {
  const u = await createUser();
  const other = await madeKey(u.cookie, 'full');
  const app = await appKey(u.cookie);
  const [feed] = await sends(other.key, ['1']);
  return { u, other, app, feed };
}

describe('een stille agenda overnemen met de sleutel van de app (Q-129)', () => {
  it('mag als het andere toestel twee dagen stil is; de afspraken gaan mee weg, de eigen agenda blijft', async () => {
    const { app, feed } = await two();
    const [own] = await sends(app.key, ['1']);
    await ago(feed, SILENT);
    expect((await del(app.key, feed)).status).toBe(200);
    expect(await left(feed)).toEqual([0, 0]);
    expect(await left(own)).toEqual([1, 1]);
    await refused(await del(app.key, feed), 404, 'err.not_found');
  });

  it('mag niet zolang het andere toestel nog stuurt', async () => {
    const { app, feed } = await two();
    await refused(await del(app.key, feed), 409, 'err.calendar_phone_active');
    await ago(feed, PHONE_SILENT_MS - 60_000);
    await refused(await del(app.key, feed), 409, 'err.calendar_phone_active');
    expect(await left(feed)).toEqual([1, 1]);
  });

  it('telt het uur mee dat de tijd bij ongewijzigde afspraken achterloopt', async () => {
    const { other, app, feed } = await two();
    // Bijna een uur na de laatste bijwerking stuurt het toestel hetzelfde: de tijd blijft staan.
    const e = event('Vast');
    const same = () => call('/api/calendar/phone', { method: 'PUT', auth: `Bearer ${other.key}`, json: { device: 'Tablet', select: false, calendars: [{ id: '1', name: 'Agenda 1', events: [e] }] } });
    await same();
    await ago(feed, UNCHANGED_TOUCH_MS - 60_000);
    const before = await env.DB.prepare('SELECT ok_at FROM calendar_feeds WHERE id = ?').bind(feed).first('ok_at');
    await same();
    expect(await env.DB.prepare('SELECT ok_at FROM calendar_feeds WHERE id = ?').bind(feed).first('ok_at')).toBe(before);
    // Twee dagen na die tijd is het toestel dus misschien nog maar 47 uur stil.
    expect(PHONE_SILENT_MS).toBe(2 * DAY + UNCHANGED_TOUCH_MS);
    await ago(feed, 2 * DAY + 60_000);
    await refused(await del(app.key, feed), 409, 'err.calendar_phone_active');
  });

  it('kijkt naar het hele toestel: stuurt het nog een andere agenda, dan is het niet stil', async () => {
    const u = await createUser();
    const other = await madeKey(u.cookie, 'full');
    const app = await appKey(u.cookie);
    const [a, b] = await sends(other.key, ['1', '2']);
    await ago(a, SILENT);
    await refused(await del(app.key, a), 409, 'err.calendar_phone_active');
    await ago(b, SILENT);
    expect((await del(app.key, a)).status).toBe(200);
    expect(await left(b)).toEqual([1, 1]);
  });

  it('een koppeling die nog nooit afspraken kreeg, telt vanaf het aanmaken', async () => {
    const { app, feed } = await two();
    await env.DB.prepare('UPDATE calendar_feeds SET ok_at = NULL, fetched_at = NULL WHERE id = ?').bind(feed).run();
    await refused(await del(app.key, feed), 409, 'err.calendar_phone_active');
    await env.DB.prepare('UPDATE calendar_feeds SET created_at = ? WHERE id = ?').bind(new Date(Date.now() - SILENT).toISOString(), feed).run();
    expect((await del(app.key, feed)).status).toBe(200);
  });

  it('mag meteen als de login van het andere toestel niet meer bestaat', async () => {
    const { other, app, feed } = await two();
    await env.DB.prepare('DELETE FROM api_keys WHERE id = ?').bind(other.id).run();
    expect((await del(app.key, feed)).status).toBe(200);
    expect(await left(feed)).toEqual([0, 0]);
  });

  it('de oude API_TOKEN staat niet in de lijst met sleutels, maar geldt niet als verdwenen', async () => {
    const { app, feed } = await two();
    await env.DB.prepare("UPDATE calendar_feeds SET key_id = 'env-api' WHERE id = ?").bind(feed).run();
    await refused(await del(app.key, feed), 409, 'err.calendar_phone_active');
    await ago(feed, SILENT);
    expect((await del(app.key, feed)).status).toBe(200);
  });

  it('nooit de eigen agenda, ook niet als die oud is', async () => {
    const { app } = await two();
    const [own] = await sends(app.key, ['5']);
    await ago(own, SILENT);
    await refused(await del(app.key, own), 409, 'err.calendar_this_phone');
    expect(await left(own)).toEqual([1, 1]);
  });

  it('een iCal-adres blijft dicht voor de app', async () => {
    const { u, app } = await two();
    const id = crypto.randomUUID();
    await env.DB.prepare("INSERT INTO calendar_feeds (id, user_id, name, url_enc, url_hash, host, created_at) VALUES (?, ?, 'Werk', '', ?, 'example.com', '2020-01-01T00:00:00.000Z')").bind(id, u.id, id).run();
    await refused(await del(app.key, id), 403, 'err.forbidden');
    expect((await left(id))[0]).toBe(1);
  });

  it('de agenda van iemand anders is niet te onderscheiden van een die niet bestaat', async () => {
    const { feed } = await two();
    await ago(feed, SILENT);
    const app = await appKey((await createUser()).cookie);
    const theirs = await del(app.key, feed);
    const none = await del(app.key, crypto.randomUUID());
    expect([theirs.status, await theirs.text()]).toEqual([none.status, await none.text()]);
    expect(theirs.status).toBe(404);
    expect(await left(feed)).toEqual([1, 1]);
  });

  it('elke andere sleutel krijgt 403; de rest van de koppelingen blijft ook voor de app dicht', async () => {
    const { u, app, feed } = await two();
    await ago(feed, SILENT);
    const full = await madeKey(u.cookie, 'full');
    const inbox = await madeKey(u.cookie, 'inbox');
    for (const auth of [`Bearer ${full.key}`, `Bearer ${inbox.key}`, `Bearer ${TOKEN}`, INBOX]) {
      expect((await call(`/api/calendar/feeds/${feed}`, { method: 'DELETE', auth })).status).toBe(403);
    }
    const auth = `Bearer ${app.key}`;
    expect((await call('/api/calendar/feeds', { auth })).status).toBe(403);
    expect((await call('/api/calendar/feeds', { method: 'POST', auth, json: { url: 'https://example.com/a.ics' } })).status).toBe(403);
    expect((await call(`/api/calendar/feeds/${feed}`, { method: 'PATCH', auth, json: { color: 1 } })).status).toBe(403);
    expect(await left(feed)).toEqual([1, 1]);
  });

  it('in de browser verandert er niets: ontkoppelen mag altijd', async () => {
    const { u, feed } = await two();
    expect((await callAs(u.cookie, `/api/calendar/feeds/${feed}`, { method: 'DELETE' })).status).toBe(200);
  });

  it('/config.js zegt of deze Tick het kan', async () => {
    const { u } = await two();
    expect(await (await callAs(u.cookie, '/config.js')).text()).toContain('"calendarUnlink":true');
    const off = { ...env, CALENDAR_FEEDS: 'false' };
    expect(await (await callWith(off, '/config.js', { cookie: u.cookie })).text()).toContain('"calendarUnlink":false');
  });
});
