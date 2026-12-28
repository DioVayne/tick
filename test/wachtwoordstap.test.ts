import { env } from 'cloudflare:workers';
import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { afterEach, describe, expect, it, vi } from 'vitest';
import worker, { type Env } from '../src/index';
import { hashKey } from '../src/keys';
import { ADMIN_ID, BASE, call, callAs, callWith, createUser, json, randomIp, session, untilRateLimited } from './helpers';
import { newPhone } from './telefoon';

// Q-95: wat blijft werken als de telefoon is verwijderd (sleutel, verhuiscode, webhook, pushabonnement), maakt een
// websessie van de native app alleen met het wachtwoord (src/confirm.ts); koppelen kan er helemaal niet. Voor ieder
// ander (browser, dev-bypass, gewone sleutels, de Android-app 1.15.x) is alles precies zoals het was.

type Made = { id: string; key: string };
type User = Awaited<ReturnType<typeof createUser>>;

/** Logt in als de native app en opent een webpagina: de app-sleutel en de cookie van de websessie. */
async function native(cookie: string) {
  const { code } = await json<{ code: string }>(await callAs(cookie, '/api/pair', { method: 'POST', json: { app: true } }));
  const { key } = await json<Made>(await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code, name: 'Pixel', kind: 'app' }, headers: { 'cf-connecting-ip': randomIp() } }));
  const id = (await env.DB.prepare('SELECT id FROM api_keys WHERE hash = ?').bind(await hashKey(key)).first<string>('id'))!;
  const { link } = await json<{ link: string }>(await call('/api/app/weblogin', { method: 'POST', auth: `Bearer ${key}`, json: { path: '/?settings=advanced&app=native' } }));
  const res = await call(link, { auth: null, headers: { 'x-tick-app': 'native' } });
  return { key, id, cookie: res.headers.get('set-cookie')!.split(';')[0] };
}

const send = (cookie: string, method: string, path: string, body?: unknown, ip = randomIp()) =>
  callAs(cookie, path, { method, headers: { 'cf-connecting-ip': ip }, ...(body === undefined ? {} : { json: body }) });
const refused = async (res: Response, key: string, status = 403) => {
  expect(res.status).toBe(status);
  expect(await json(res)).toMatchObject({ key });
};
/** Rijen van iemand; `overdue_next` zet een trigger in de database zelf (migratie 0037) en telt niet mee. */
const count = async (table: string, userId: string) =>
  (await env.DB.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE user_id = ?${table === 'user_settings' ? " AND key != 'overdue_next'" : ''}`).bind(userId).first<number>('n'))!;
const HOOK = 'https://hook.example.test/tick';
const hookOf = (userId: string) => env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'fallback_webhook'").bind(userId).first<string>('value');
const sub = (n: string) => ({ endpoint: `https://push.example.test/${n}-${crypto.randomUUID()}`, keys: { p256dh: 'p', auth: 'a' } });

/** De stappen die het wachtwoord vragen: verzoek, geslaagde status, en hoeveel er van staat. */
const steps: { name: string; method: string; path: string; body: () => Record<string, unknown>; ok: number; made: (id: string) => Promise<number> }[] = [
  { name: 'sleutel (volledig)', method: 'POST', path: '/api/keys', body: () => ({ name: 'Script', kind: 'full' }), ok: 201, made: async (id) => await count('api_keys', id) - 1 },
  { name: 'sleutel (inbox)', method: 'POST', path: '/api/keys', body: () => ({ name: 'Script', kind: 'inbox' }), ok: 201, made: async (id) => await count('api_keys', id) - 1 },
  { name: 'verhuiscode', method: 'POST', path: '/api/move/code', body: () => ({}), ok: 201, made: (id) => count('move_codes', id) },
  { name: 'webhook', method: 'PATCH', path: '/api/settings', body: () => ({ fallbackWebhook: HOOK, weekStart: 'sun' }), ok: 200, made: (id) => count('user_settings', id) },
  { name: 'pushabonnement', method: 'POST', path: '/api/push/subscribe', body: () => sub('x'), ok: 200, made: (id) => count('push_subscriptions', id) },
];

afterEach(() => vi.restoreAllMocks());

describe('websessie van de native app: alleen met het wachtwoord', () => {
  for (const s of steps) {
    it(`${s.name}: zonder, met een fout en met het goede wachtwoord`, async () => {
      const u = await createUser();
      const app = await native(u.cookie);
      const before = await s.made(u.id);
      await refused(await send(app.cookie, s.method, s.path, s.body()), 'err.password_needed');
      for (const password of ['', null, 7, true, [u.password], { a: 1 }]) await refused(await send(app.cookie, s.method, s.path, { ...s.body(), password }), 'err.password_needed');
      await refused(await send(app.cookie, s.method, s.path, { ...s.body(), password: 'fout-wachtwoord' }), 'err.wrong_password');
      await refused(await send(app.cookie, s.method, s.path, { ...s.body(), password: `${u.password} ` }), 'err.wrong_password');
      expect(await s.made(u.id)).toBe(before); // niets van een geweigerd verzoek blijft staan
      const res = await send(app.cookie, s.method, s.path, { ...s.body(), password: u.password });
      expect(res.status).toBe(s.ok);
      expect(await res.text()).not.toContain(u.password);
      expect(await s.made(u.id)).toBeGreaterThan(before);
    });

    it(`${s.name}: geremd zoals inloggen, ook als daarna het goede wachtwoord komt`, async () => {
      const u = await createUser();
      const app = await native(u.cookie);
      const ip = randomIp();
      const all = await untilRateLimited(() => send(app.cookie, s.method, s.path, { ...s.body(), password: 'fout-wachtwoord' }, ip));
      expect(await json(all.at(-1)!)).toMatchObject({ key: 'err.too_many_attempts' });
      for (const r of all.slice(0, -1)) expect(r.status).toBe(403);
      // Dezelfde emmer als het wachtwoord wijzigen, dus verspreiden over de routes geeft geen extra pogingen; en is hij
      // vol, dan helpt het goede wachtwoord niet. Met een nagebootste rem: de echte begint elke minuut opnieuw.
      const asked: string[] = [];
      const full = { ...(env as unknown as Env), LOGIN_LIMITER: { limit: async ({ key }: { key: string }) => { asked.push(key); return { success: false }; } } } as Env;
      const before = await s.made(u.id);
      await refused(await callWith(full, s.path, { method: s.method, cookie: app.cookie, ip, json: { ...s.body(), password: u.password } }), 'err.too_many_attempts', 429);
      await refused(await callWith(full, '/api/account/password', { method: 'POST', cookie: app.cookie, ip, json: { current: u.password, next: 'nieuw-wachtwoord' } }), 'err.too_many_attempts', 429);
      expect(asked).toEqual([ip, ip]);
      expect(await s.made(u.id)).toBe(before);
    });
  }

  it('zonder wachtwoord in het verzoek telt niet als poging', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    const ip = randomIp();
    for (let i = 0; i < 12; i++) await refused(await send(app.cookie, 'POST', '/api/keys', { name: 'x', kind: 'full' }, ip), 'err.password_needed');
    expect((await send(app.cookie, 'POST', '/api/keys', { name: 'x', kind: 'full', password: u.password }, ip)).status).toBe(201);
  });

  it('ongeldige invoer geeft de fout van altijd, vóór het wachtwoord', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    await refused(await send(app.cookie, 'POST', '/api/keys', { name: '', kind: 'full' }), 'err.invalid_key_name', 400);
    await refused(await send(app.cookie, 'POST', '/api/keys', { name: 'x', kind: 'app', password: u.password }), 'err.invalid_key_kind', 400);
    await refused(await send(app.cookie, 'PATCH', '/api/settings', { fallbackWebhook: 'http://x' }), 'err.invalid_webhook', 400);
  });

  it('de rest van de instellingen, en de webhook uitzetten, vragen niets', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    expect((await send(u.cookie, 'PATCH', '/api/settings', { fallbackWebhook: HOOK })).status).toBe(200);
    expect((await send(app.cookie, 'PATCH', '/api/settings', { weekStart: 'sun' })).status).toBe(200);
    expect(await hookOf(u.id)).toBe(HOOK);
    expect((await send(app.cookie, 'PATCH', '/api/settings', { fallbackWebhook: '' })).status).toBe(200);
    expect((await send(app.cookie, 'PATCH', '/api/settings', { fallbackWebhook: null })).status).toBe(200);
    expect(await hookOf(u.id)).toBeNull();
    expect((await send(app.cookie, 'DELETE', '/api/move/code')).status).toBe(200);
  });

  it('koppelen kan niet, ook niet met het wachtwoord', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    for (const body of [undefined, {}, { app: true }, { app: false }, { password: u.password }, { app: true, password: u.password }]) {
      await refused(await send(app.cookie, 'POST', '/api/pair', body), 'err.forbidden');
    }
  });

  it('een account zonder wachtwoord hoort dat het in de browser moet', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    expect(await (await callAs(app.cookie, '/config.js')).text()).toContain('"hasPassword":true');
    await env.DB.prepare('UPDATE users SET password_hash = NULL WHERE id = ?').bind(u.id).run();
    expect(await (await callAs(app.cookie, '/config.js')).text()).toContain('"hasPassword":false');
    for (const s of steps) {
      await refused(await send(app.cookie, s.method, s.path, s.body()), 'err.no_password');
      await refused(await send(app.cookie, s.method, s.path, { ...s.body(), password: 'test-wachtwoord' }), 'err.no_password');
    }
    expect((await send(u.cookie, 'POST', '/api/keys', { name: 'Browser', kind: 'full' })).status).toBe(201);
  });

  it('de beheerder zonder eigen wachtwoord gebruikt LOGIN_PASSWORD; zonder dat is er geen', async () => {
    const admin = await session();
    const app = await native(admin);
    await refused(await send(app.cookie, 'POST', '/api/move/code', { password: 'fout' }), 'err.wrong_password');
    expect((await send(app.cookie, 'POST', '/api/move/code', { password: 'test-wachtwoord' })).status).toBe(201);
    const bare = { ...(env as unknown as Env), LOGIN_PASSWORD: '' };
    await refused(await callWith(bare, '/api/move/code', { method: 'POST', cookie: app.cookie, json: { password: '' } }), 'err.no_password');
    await send(admin, 'DELETE', '/api/move/code');
    await send(admin, 'DELETE', `/api/keys/${app.id}`);
  });
});

describe('verhuizen naar deze Tick vanuit de native app', () => {
  const CODE = `https://old.example.test/api/move/out/${'a'.repeat(43)}`;
  const bundle = (settings: Record<string, string>) => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => Response.json({ app: 'tick', kind: 'move', version: 1, tasks: [], places: [], settings }));
  };

  it('een webhook in het pakket vraagt het wachtwoord; zonder komt er niets binnen', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    bundle({ fallback_webhook: HOOK, week_start: 'sun' });
    expect(await json(await send(app.cookie, 'POST', '/api/move/preview', { code: CODE }))).toMatchObject({ settings: 2, needs_password: true });
    await refused(await send(app.cookie, 'POST', '/api/move/import', { code: CODE }), 'err.password_needed');
    await refused(await send(app.cookie, 'POST', '/api/move/import', { code: CODE, password: 'fout' }), 'err.wrong_password');
    expect(await count('user_settings', u.id)).toBe(0);
    expect((await send(app.cookie, 'POST', '/api/move/import', { code: CODE, password: u.password })).status).toBe(200);
    expect(await hookOf(u.id)).toBe(HOOK);
  });

  it('zonder webhook, en in een browser altijd, is er niets anders', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    bundle({ fallback_webhook: '', week_start: 'sun' });
    expect(await json(await send(app.cookie, 'POST', '/api/move/preview', { code: CODE }))).not.toHaveProperty('needs_password');
    expect((await send(app.cookie, 'POST', '/api/move/import', { code: CODE })).status).toBe(200);
    bundle({ fallback_webhook: HOOK });
    expect(await json(await send(u.cookie, 'POST', '/api/move/preview', { code: CODE }))).not.toHaveProperty('needs_password');
    expect((await send(u.cookie, 'POST', '/api/move/import', { code: CODE })).status).toBe(200);
    expect(await hookOf(u.id)).toBe(HOOK);
  });
});

describe('na het verwijderen van de telefoon', () => {
  it('werkt niets meer dat er zonder wachtwoord mee te maken was', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    for (const s of steps) expect((await send(app.cookie, s.method, s.path, s.body())).status, s.name).toBe(403);
    expect((await send(app.cookie, 'POST', '/api/pair')).status).toBe(403);
    // Ook de sleutel van de app zelf: geen pushabonnement dat blijft.
    const auth = `Bearer ${app.key}`;
    await refused(await call('/api/push/subscribe', { method: 'POST', auth, json: sub('sleutel') }), 'err.password_needed');
    expect((await send(u.cookie, 'DELETE', `/api/keys/${app.id}`)).status).toBe(200);
    expect((await callAs(app.cookie, '/api/tasks')).status).toBe(401);
    expect((await call('/api/tasks', { auth })).status).toBe(401);
    for (const table of ['api_keys', 'move_codes', 'pair_codes', 'push_subscriptions', 'fcm_tokens', 'user_settings', 'web_logins']) {
      // De koppelcode van het inloggen zelf staat er nog, verbruikt.
      const left = table === 'pair_codes'
        ? await env.DB.prepare('SELECT COUNT(*) AS n FROM pair_codes WHERE user_id = ? AND used_at IS NULL').bind(u.id).first<number>('n')
        : await count(table, u.id);
      expect(left, table).toBe(0);
    }
  });

  it('een FCM-adres uit een websessie hangt nergens aan: alleen met het wachtwoord; de app zelf merkt niets', async () => {
    const u = await createUser();
    const app = await native(u.cookie);
    const phone = await newPhone();
    const e = {
      ...(env as unknown as Env), FCM_PROJECT_ID: 'p', FCM_SENDER_ID: '1', FCM_API_KEY: 'k', FCM_APPS: '{"com.example.tick":"1:1:android:a"}',
      FCM_PUSH_ACCOUNT: JSON.stringify({ client_email: 'a@example.test', private_key: '-----BEGIN PRIVATE KEY-----' }),
    };
    const body = { token: 'adres-'.repeat(8), app: 'com.example.tick', kind: 'fid', p256dh: phone.p256dh, auth: phone.auth };
    const post = (o: { cookie?: string; password?: string }) => callWith(e, '/api/push/fcm', { method: 'POST', cookie: o.cookie, json: { ...body, ...(o.password ? { password: o.password } : {}) } });
    await refused(await post({ cookie: app.cookie }), 'err.password_needed');
    await refused(await post({ cookie: app.cookie, password: 'fout' }), 'err.wrong_password');
    expect(await count('fcm_tokens', u.id)).toBe(0);
    expect((await post({ cookie: app.cookie, password: u.password })).status).toBe(200);
    // Met de sleutel van de app: geen wachtwoord, en het adres gaat met de telefoon weg.
    const ctx = createExecutionContext();
    const res = await worker.fetch(new Request(BASE + '/api/push/fcm', { method: 'POST', headers: { authorization: `Bearer ${app.key}`, 'content-type': 'application/json' }, body: JSON.stringify(body) }), e, ctx);
    await waitOnExecutionContext(ctx);
    expect(res.status).toBe(200);
    expect(await count('fcm_tokens', u.id)).toBe(1);
    await send(u.cookie, 'DELETE', `/api/keys/${app.id}`);
    expect(await count('fcm_tokens', u.id)).toBe(0);
  });
});

describe('ieder ander: precies zoals het was', () => {
  it('een browser: hetzelfde antwoord, en een wachtwoordveld wordt niet bekeken of geteld', async () => {
    const u = await createUser();
    const ip = randomIp();
    for (const extra of [{}, { password: 'fout' }, { password: 7 }, { password: null }, {}, {}, {}]) {
      const key = await send(u.cookie, 'POST', '/api/keys', { name: 'Script', kind: 'full', ...extra }, ip);
      expect(key.status).toBe(201);
      expect(Object.keys(await json(key)).sort()).toEqual(['created_at', 'hint', 'id', 'key', 'kind', 'name']);
      const hook = await send(u.cookie, 'PATCH', '/api/settings', { fallbackWebhook: HOOK, ...extra }, ip);
      expect(hook.status).toBe(200);
      expect(await json(hook)).toMatchObject({ fallbackWebhook: HOOK });
      expect(await json(await send(u.cookie, 'POST', '/api/push/subscribe', { ...sub('b'), ...extra }, ip))).toEqual({ ok: true });
      const pair = await send(u.cookie, 'POST', '/api/pair', extra, ip);
      expect(pair.status).toBe(201);
      expect(Object.keys(await json(pair)).sort()).toEqual(['code', 'expires_at', 'id']);
    }
    // De verhuiscode: geen body (zo doet de pagina het), een kapotte body, of een wachtwoord dat niet klopt.
    for (const init of [{}, { body: '{kapot' }, { json: { password: 'fout' } }, { json: null }]) {
      const res = await callAs(u.cookie, '/api/move/code', { method: 'POST', ...init });
      expect(res.status).toBe(201);
      expect(Object.keys(await json(res)).sort()).toEqual(['code', 'expires_at']);
    }
    const config = await (await callAs(u.cookie, '/config.js')).text();
    expect(config).toContain('"nativeSession":false');
    expect(config).not.toContain('hasPassword');
  });

  it('een browser op een account zonder wachtwoord ook', async () => {
    const u: User = await createUser();
    await env.DB.prepare('UPDATE users SET password_hash = NULL WHERE id = ?').bind(u.id).run();
    for (const s of steps) expect((await send(u.cookie, s.method, s.path, s.body())).status, s.name).toBe(s.ok);
  });

  it('de dev-bypass (localhost)', async () => {
    const e = { ...(env as unknown as Env), DEV_AUTH_BYPASS: '1' };
    const go = async (method: string, path: string, body?: unknown) => {
      const ctx = createExecutionContext();
      const res = await worker.fetch(new Request('http://localhost' + path, { method, headers: { 'content-type': 'application/json' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) }), e, ctx);
      await waitOnExecutionContext(ctx);
      return res;
    };
    for (const s of steps) expect((await go(s.method, s.path, s.body())).status, s.name).toBe(s.ok);
    expect((await go('POST', '/api/pair')).status).toBe(201);
    await go('PATCH', '/api/settings', { fallbackWebhook: null, weekStart: 'mon' });
    await env.DB.batch(['api_keys', 'move_codes', 'push_subscriptions', 'pair_codes'].map((t) => env.DB.prepare(`DELETE FROM ${t} WHERE user_id = ?`).bind(ADMIN_ID)));
  });

  it('de Android-app 1.15.x: koppelen via de PWA, opnieuw koppelen met old_key, en zijn sleutel', async () => {
    const u = await createUser();
    const pairOnce = async (body: Record<string, unknown>) => {
      const made = await send(u.cookie, 'POST', '/api/pair'); // de PWA stuurt geen body
      expect(made.status).toBe(201);
      const { id, code } = await json<{ id: string; code: string }>(made);
      const res = await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code, name: 'Android', ...body }, headers: { 'cf-connecting-ip': randomIp() } });
      expect(res.status).toBe(201);
      const out = await json<{ key: string; user_id: string }>(res);
      expect(Object.keys(out).sort()).toEqual(['key', 'user_id']);
      expect(await json(await callAs(u.cookie, `/api/pair/${id}`))).toEqual({ used: true });
      return out.key;
    };
    const first = await pairOnce({});
    const second = await pairOnce({ old_key: first });
    expect((await call('/api/tasks', { auth: `Bearer ${first}` })).status).toBe(401);
    const auth = `Bearer ${second}`;
    expect((await call('/api/tasks', { auth })).status).toBe(200);
    expect((await call('/api/device', { method: 'POST', auth, json: { name: 'Pixel', notifications: true, location: 'always', app_version: '1.15.23' } })).status).toBe(200);
    // Een gewone sleutel mag een browser aanmelden, zoals altijd; sleutels, codes en instellingen niet.
    expect(await json(await call('/api/push/subscribe', { method: 'POST', auth, json: sub('oud') }))).toEqual({ ok: true });
    for (const s of steps.slice(0, 4)) await refused(await call(s.path, { method: s.method, auth, json: { ...s.body(), password: u.password } }), 'err.forbidden');
    await refused(await call('/api/pair', { method: 'POST', auth }), 'err.forbidden');
  });
});
