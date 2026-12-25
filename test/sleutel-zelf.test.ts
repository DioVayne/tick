import { env } from 'cloudflare:workers';
import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { afterEach, describe, expect, it } from 'vitest';
import worker, { type Env } from '../src/index';
import { hashKey } from '../src/keys';
import { TOKEN, call, callAs, createUser, json, randomIp, session } from './helpers';

// Q-95: DELETE /api/keys/self. Logt de native app uit, dan eindigt haar sleutel ook op de server, met alles wat eraan
// hangt. Alleen de sleutel waarmee het verzoek komt; al het andere op /api/keys blijft dicht voor sleutels.

const bearer = (key: string) => `Bearer ${key}`;
const idOf = async (key: string) => (await env.DB.prepare('SELECT id FROM api_keys WHERE hash = ?').bind(await hashKey(key)).first<string>('id'))!;

async function appKey(cookie: string) {
  const { code } = await json<{ code: string }>(await callAs(cookie, '/api/pair', { method: 'POST', json: { app: true } }));
  const { key } = await json<{ key: string }>(await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code, name: 'Pixel', kind: 'app' }, headers: { 'cf-connecting-ip': randomIp() } }));
  return { key, id: await idOf(key) };
}
const madeKey = async (cookie: string, kind: 'full' | 'inbox') =>
  json<{ key: string; id: string }>(await callAs(cookie, '/api/keys', { method: 'POST', json: { name: 'Script', kind } }));

/** Een weblink uit de app-sleutel, en de websessie die eruit komt. */
const askLink = async (key: string) =>
  (await json<{ link: string }>(await call('/api/app/weblogin', { method: 'POST', auth: bearer(key), json: { path: '/?settings=account&app=native' } }))).link;
const open = (link: string) => call(link, { auth: null, headers: { 'x-tick-app': 'native' } });
const webSession = async (key: string) => (await open(await askLink(key))).headers.get('set-cookie')!.split(';')[0];

/** Alles wat aan een sleutel hangt: status van de telefoon, een agenda met een afspraak, en een push-adres. */
async function fill(key: string, id: string, userId: string) {
  expect((await call('/api/device', { method: 'POST', auth: bearer(key), json: { name: 'Pixel', notifications: true, location: 'always', app_version: '2.0.0' } })).status).toBe(200);
  const start = Date.now() + 86_400_000;
  const put = await call('/api/calendar/phone', { method: 'PUT', auth: bearer(key), json: { device: 'Pixel', select: true, calendars: [{ id: '1', name: 'Werk', events: [{ title: 'Overleg', start, end: start + 3_600_000 }] }] } });
  expect(put.status, await put.clone().text()).toBe(200);
  await env.DB.prepare('INSERT INTO fcm_tokens (token, user_id, key_id, app, locale, created_at) VALUES (?, ?, ?, ?, NULL, ?)').bind(`adres-${id}`, userId, id, 'com.example.tick', new Date().toISOString()).run();
}
async function left(id: string) {
  const n = (sql: string) => env.DB.prepare(sql).bind(id).first<number>('n');
  return {
    key: await n('SELECT COUNT(*) AS n FROM api_keys WHERE id = ?'),
    device: await n('SELECT COUNT(*) AS n FROM devices WHERE key_id = ?'),
    feeds: await n('SELECT COUNT(*) AS n FROM calendar_feeds WHERE key_id = ?'),
    fcm: await n('SELECT COUNT(*) AS n FROM fcm_tokens WHERE key_id = ?'),
  };
}
const ALL = { key: 1, device: 1, feeds: 1, fcm: 1 };
const NONE = { key: 0, device: 0, feeds: 0, fcm: 0 };
const events = (userId: string) => env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_events WHERE feed_id IN (SELECT id FROM calendar_feeds WHERE user_id = ?)').bind(userId).first<number>('n');
const orphans = () => env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_events WHERE feed_id NOT IN (SELECT id FROM calendar_feeds)').first<number>('n');
const self = (auth: string | null, o: { cookie?: string; json?: unknown } = {}) =>
  call('/api/keys/self', { method: 'DELETE', auth, ...(o.cookie ? { headers: { cookie: o.cookie } } : {}), ...(o.json === undefined ? {} : { json: o.json }) });
const refused = async (res: Response) => {
  expect(res.status).toBe(403);
  expect(await json(res)).toMatchObject({ key: 'err.forbidden' });
};

afterEach(async () => { await env.DB.prepare('DELETE FROM fcm_tokens').run(); });

describe('DELETE /api/keys/self', () => {
  it('de app-sleutel eindigt, met telefoonstatus, agenda, push-adres en websessies; de laatste wijziging blijft', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    await fill(app.key, app.id, u.id);
    const web = await webSession(app.key);
    const unused = await askLink(app.key);
    expect((await callAs(web, '/api/tasks')).status).toBe(200);
    expect(await left(app.id)).toEqual(ALL);
    expect(await events(u.id)).toBe(1);

    const task = await call('/api/tasks', { method: 'POST', auth: bearer(app.key), json: { title: 'Melk' } });
    expect(task.status).toBe(201);
    const { id } = await json<{ id: string }>(task);
    expect((await call(`/api/tasks/${id}`, { method: 'PATCH', auth: bearer(app.key), json: { title: 'Melk en brood' } })).status).toBe(200);

    const res = await self(bearer(app.key));
    expect(res.status).toBe(200);
    expect(await json(res)).toEqual({ ok: true });

    expect(await left(app.id)).toEqual(NONE);
    expect(await orphans()).toBe(0);
    expect((await call('/api/tasks', { auth: bearer(app.key) })).status).toBe(401);
    expect((await callAs(web, '/api/tasks')).status).toBe(401);
    expect((await open(unused)).headers.get('set-cookie')).toBeNull(); // een link die nog openstond, geeft ook niets meer
    // De wijziging van vlak ervoor staat er, en de gewone sessie werkt door.
    expect(await env.DB.prepare('SELECT title FROM tasks WHERE id = ?').bind(id).first('title')).toBe('Melk en brood');
    expect((await callAs(u.cookie, '/api/tasks')).status).toBe(200);
  });

  it('nog een keer geeft de gewone 401', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    expect((await self(bearer(app.key))).status).toBe(200);
    const again = await self(bearer(app.key));
    expect(again.status).toBe(401);
    expect(await json(again)).toMatchObject({ key: 'err.unauthorized' });
  });

  it('een gewone volledige sleutel (de Android-app 1.15.x) ook', async () => {
    const u = await createUser();
    const full = await madeKey(u.cookie, 'full');
    await fill(full.key, full.id, u.id);
    expect(await json(await self(bearer(full.key)))).toEqual({ ok: true });
    expect(await left(full.id)).toEqual(NONE);
    expect((await call('/api/tasks', { auth: bearer(full.key) })).status).toBe(401);
  });

  it('raakt geen andere sleutel, ook niet als het verzoek er een noemt', async () => {
    const u = await createUser();
    const other = await createUser();
    const app = await appKey(u.cookie);
    const second = await appKey(u.cookie);
    const theirs = await appKey(other.cookie);
    await fill(second.key, second.id, u.id);
    await fill(theirs.key, theirs.id, other.id);
    const web = await webSession(second.key);
    expect((await self(bearer(app.key), { json: { id: second.id, key_id: theirs.id } })).status).toBe(200);
    expect(await left(app.id)).toEqual(NONE);
    expect(await left(second.id)).toEqual(ALL);
    expect(await left(theirs.id)).toEqual(ALL);
    expect([await events(u.id), await events(other.id)]).toEqual([1, 1]);
    for (const k of [second, theirs]) expect((await call('/api/tasks', { auth: bearer(k.key) })).status).toBe(200);
    expect((await callAs(web, '/api/tasks')).status).toBe(200);
  });

  it('weigert ieder ander, en dan verandert er niets', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const inbox = await madeKey(u.cookie, 'inbox');
    await fill(app.key, app.id, u.id);
    const web = await webSession(app.key);
    const count = () => env.DB.prepare('SELECT COUNT(*) AS n FROM api_keys').first<number>('n');
    const before = await count();
    await refused(await self(bearer(inbox.key)));
    await refused(await self(null, { cookie: u.cookie }));
    await refused(await self(null, { cookie: web })); // een webpagina in de app logt de app niet uit
    await refused(await self(null, { cookie: await session() }));
    await refused(await self(bearer(TOKEN))); // API_TOKEN: staat in de installatie, niet in de lijst
    await refused(await self(bearer((env as unknown as Env).INBOX_TOKEN!)));
    expect((await self(null)).status).toBe(401);
    expect((await self(bearer('tick_bestaat-niet'))).status).toBe(401);
    expect(await count()).toBe(before);
    expect(await left(app.id)).toEqual(ALL);
    expect((await call('/api/tasks')).status).toBe(200); // API_TOKEN werkt nog
  });

  it('weigert de dev-bypass, ook met een sleutel erbij', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const ctx = createExecutionContext();
    const res = await worker.fetch(new Request('http://localhost/api/keys/self', { method: 'DELETE', headers: { authorization: bearer(app.key) } }), { ...(env as unknown as Env), DEV_AUTH_BYPASS: '1' }, ctx);
    await waitOnExecutionContext(ctx);
    await refused(res);
    expect((await left(app.id)).key).toBe(1);
  });

  it('de rest van /api/keys blijft dicht voor sleutels, en intrekken in Instellingen werkt zoals het deed', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const full = await madeKey(u.cookie, 'full');
    await fill(full.key, full.id, u.id);
    for (const key of [app.key, full.key]) {
      const auth = bearer(key);
      await refused(await call('/api/keys', { auth }));
      await refused(await call('/api/keys', { method: 'POST', auth, json: { name: 'x', kind: 'full' } }));
      await refused(await call('/api/keys/self', { auth }));
      await refused(await call('/api/keys/self', { method: 'PATCH', auth, json: { off: true } }));
      for (const id of [app.id, full.id, 'env-api', 'SELF']) await refused(await call(`/api/keys/${id}`, { method: 'DELETE', auth }));
    }
    expect(await left(full.id)).toEqual(ALL);
    expect(await json(await callAs(u.cookie, `/api/keys/${full.id}`, { method: 'DELETE' }))).toEqual({ ok: true });
    expect(await left(full.id)).toEqual(NONE);
    expect((await callAs(u.cookie, `/api/keys/${full.id}`, { method: 'DELETE' })).status).toBe(404);
  });
});
