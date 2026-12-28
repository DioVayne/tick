import { env } from 'cloudflare:workers';
import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { hashKey } from '../src/keys';
import worker, { type Env } from '../src/index';
import { translate } from '../public/i18n.js';
import { BASE, callWith, createUser, json, openEnv, randomIp, session } from './helpers';

// Q-95 (mijlpaal 6C): account maken, wachtwoord vergeten en de demo vanaf het inlogscherm van de native app. De app
// vraagt aan GET /api/hello wat deze Tick aanbiedt, opent /signup of /forgot in een venster zonder sessie, en wisselt
// na het aanmelden de sessiecookie van dat venster één keer in voor zijn eigen sleutel (POST /api/pair {app:true} +
// /api/pair/redeem, daarna POST /logout), precies zoals inloggen met wachtwoord doet.

const demoEnv: Env = { ...env, DEMO: 'true' };
const openDemoEnv: Env = { ...openEnv, DEMO: 'true' };
const hello = async (e: Env) => json<Record<string, unknown>>(await callWith(e, '/api/hello'));
const fresh = () => `native-${crypto.randomUUID()}@ex.test`;
const cookieOf = (res: Response) => res.headers.get('set-cookie')!.split(';')[0];

/** Een verzoek met een sleutel (Bearer) en een eigen env; met `body` een POST. */
async function withKey(e: Env, path: string, key: string, body?: unknown) {
  const headers = new Headers({ authorization: `Bearer ${key}`, 'cf-connecting-ip': randomIp() });
  if (body !== undefined) headers.set('content-type', 'application/json');
  const ctx = createExecutionContext();
  const res = await worker.fetch(new Request(BASE + path, { method: body === undefined ? 'GET' : 'POST', headers, body: body === undefined ? undefined : JSON.stringify(body) }), e, ctx);
  await waitOnExecutionContext(ctx);
  return res;
}

/** De stappen van de app met een sessiecookie: koppelcode voor een app-sleutel, inwisselen, uitloggen. */
async function appKeyFrom(e: Env, cookie: string) {
  const pair = await callWith(e, '/api/pair', { method: 'POST', json: { app: true }, cookie });
  if (pair.status !== 200 && pair.status !== 201) return { pair, redeem: null, key: null };
  const { code } = await json<{ code: string }>(pair);
  const redeem = await callWith(e, '/api/pair/redeem', { method: 'POST', json: { code, name: 'Pixel (Tick Next)', kind: 'app' }, ip: randomIp() });
  const out = redeem.status === 201 ? await json<{ key: string; user_id: string; kind?: string }>(redeem) : null;
  return { pair, redeem, key: out };
}

beforeEach(() => { vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('{"id":"x"}', { status: 200 })); });
afterEach(() => vi.restoreAllMocks());

describe('GET /api/hello: wat deze Tick vóór het inloggen aanbiedt', () => {
  it('een besloten Tick zonder mail en demo biedt niets aan', async () => {
    expect(await hello(env)).toEqual({ app: 'tick', signup: false, forgot: false, demo: false, emptyEmail: true });
  });

  it('zelfde voorwaarden als de pagina\'s zelf: /signup, /forgot en /demo', async () => {
    const page = async (e: Env, path: string) => (await callWith(e, path, { accept: 'text/html' })).status;
    for (const e of [env, openEnv, demoEnv, openDemoEnv, { ...env, RESEND_API_KEY: 'x', MAIL_FROM: 'Tick <noreply@ex.test>' } as Env]) {
      const h = await hello(e);
      expect(h.app).toBe('tick');
      expect(h.signup, 'signup').toBe((await page(e, '/signup')) === 200);
      expect(h.forgot, 'forgot').toBe((await page(e, '/forgot')) === 200);
      expect(h.demo, 'demo').toBe((await page(e, '/demo')) === 200);
    }
    expect(await hello(openDemoEnv)).toEqual({ app: 'tick', signup: true, forgot: true, demo: true, emptyEmail: false });
  });

  it('emptyEmail: alleen zolang een beheerder geen e-mailadres heeft en de Tick niet openbaar is, net als de hint op /login', async () => {
    const hint = async (e: Env) => (await (await callWith(e, '/login', { accept: 'text/html', lang: 'en' })).text()).includes(translate('en', 'login.empty_email_hint'));
    const both = async (e: Env) => [(await hello(e)).emptyEmail, await hint(e)];
    expect(await both(env)).toEqual([true, true]);
    expect(await both(openEnv)).toEqual([false, false]);
    const { results } = await env.DB.prepare("SELECT id FROM users WHERE role = 'admin' AND email IS NULL").all<{ id: string }>();
    const member = await createUser();
    await env.DB.prepare('UPDATE users SET email = NULL WHERE id = ?').bind(member.id).run(); // een gewoon lid zonder adres telt niet
    try {
      for (const { id } of results) await env.DB.prepare('UPDATE users SET email = ? WHERE id = ?').bind(fresh(), id).run();
      expect(await both(env)).toEqual([false, false]);
      expect(await both(openEnv)).toEqual([false, false]);
    } finally {
      for (const { id } of results) await env.DB.prepare('UPDATE users SET email = NULL WHERE id = ?').bind(id).run();
    }
  });

  it('de beheerder zet de demo uit: dan biedt de app hem ook niet meer aan', async () => {
    const admin = await session();
    await callWith(demoEnv, '/api/demo/admin', { method: 'PATCH', json: { on: false }, cookie: admin });
    expect((await hello(demoEnv)).demo).toBe(false);
    await callWith(demoEnv, '/api/demo/admin', { method: 'PATCH', json: { on: true }, cookie: admin });
    expect((await hello(demoEnv)).demo).toBe(true);
  });

  it('werkt zonder inlog en verraadt niets over accounts', async () => {
    const res = await callWith(openEnv, '/api/hello');
    expect(res.status).toBe(200);
    expect(Object.keys(await json(res)).sort()).toEqual(['app', 'demo', 'emptyEmail', 'forgot', 'signup']);
    expect((await json<Record<string, unknown>>(await callWith(env, '/api/hello'))).emptyEmail).toBe(true); // alleen ja of nee
  });
});

describe('aanmelden in de app eindigt met een sleutel van de app', () => {
  it('de sessie van een nieuw (nog niet bevestigd) account geeft een app-sleutel; daarna is die sessie weg', async () => {
    const email = fresh();
    const signup = await callWith(openEnv, '/signup', { method: 'POST', json: { name: 'Sanne', email, password: 'lang-genoeg-1' } });
    expect(signup.status).toBe(201);
    const cookie = cookieOf(signup);
    const user = await env.DB.prepare('SELECT id, email_verified_at FROM users WHERE email = ?').bind(email).first<{ id: string; email_verified_at: string | null }>();
    expect(user!.email_verified_at, 'nog niet bevestigd').toBeNull();

    const { key } = await appKeyFrom(openEnv, cookie);
    expect(key).not.toBeNull();
    expect(key!.kind).toBe('app');
    expect(key!.user_id).toBe(user!.id);
    const row = await env.DB.prepare('SELECT user_id, app FROM api_keys WHERE hash = ?').bind(await hashKey(key!.key)).first<{ user_id: string; app: number }>();
    expect(row).toEqual({ user_id: user!.id, app: 1 });
    // De app logt die ene sessie uit: de cookie werkt daarna niet meer, de sleutel wel (en die mag webpagina's openen).
    expect((await callWith(openEnv, '/api/tasks', { cookie })).status).toBe(200);
    expect((await callWith(openEnv, '/logout', { method: 'POST', json: {}, cookie })).status).toBeLessThan(400);
    expect((await callWith(openEnv, '/api/tasks', { cookie })).status).toBe(401);
    expect((await withKey(openEnv, '/api/tasks', key!.key)).status).toBe(200);
    const link = await withKey(openEnv, '/api/app/weblogin', key!.key, { path: '/?settings=calendar&app=native' });
    expect(link.status).toBe(201);
    expect((await json<{ link: string }>(link)).link).toMatch(/^\/app-login\/[A-Za-z0-9_-]{43}$/);
  });

  it('een cookie die niets is, geeft geen sleutel', async () => {
    for (const cookie of ['tick_session=', 'tick_session=x', 'tick_session=1.2.3.4.5', 'other=1']) {
      const { pair, key } = await appKeyFrom(openEnv, cookie);
      expect(pair.status, cookie).toBe(401);
      expect(key).toBeNull();
    }
  });

  it('een geblokkeerd account krijgt geen sleutel', async () => {
    const u = await createUser({ email: fresh() });
    await env.DB.prepare("UPDATE users SET suspended_at = '2026-01-01T00:00:00.000Z' WHERE id = ?").bind(u.id).run();
    const { pair, key } = await appKeyFrom(openEnv, u.cookie);
    expect(pair.status).toBe(401);
    expect(key).toBeNull();
  });

  it('een demo-account kan niet koppelen: de demo blijft in de browser', async () => {
    const res = await callWith(demoEnv, '/demo', { method: 'POST', json: { timeZone: 'Europe/Amsterdam' } });
    expect(res.status).toBe(201);
    const { pair, key } = await appKeyFrom(demoEnv, cookieOf(res));
    expect(pair.status).toBe(403);
    expect((await json(pair)).key).toBe('err.demo_blocked');
    expect(key).toBeNull();
  });

  it('een Tick zonder open aanmelden heeft de pagina niet (de app biedt hem dan ook niet aan)', async () => {
    expect((await callWith(env, '/signup', { accept: 'text/html' })).status).toBe(404);
    expect((await callWith(env, '/signup', { method: 'POST', json: { name: 'A', email: fresh(), password: 'lang-genoeg-1' } })).status).toBe(404);
  });
});

describe('melden en blokkeren met de sleutel van de app (alleen op een openbare Tick)', () => {
  /** a deelt een taak met b; b neemt aan en heeft een sleutel van de app. */
  async function shared() {
    const a = await createUser({ name: `Alex ${crypto.randomUUID().slice(0, 6)}`, email: fresh() });
    const b = await createUser({ name: `Sanne ${crypto.randomUUID().slice(0, 6)}`, email: fresh() });
    const t = await json<{ id: string }>(await callWith(openEnv, '/api/tasks', { method: 'POST', json: { title: 'Samen', list: 'Thuis' }, cookie: a.cookie }));
    expect((await callWith(openEnv, '/api/shares', { method: 'POST', json: { task_id: t.id, mode: 'shared', to: b.email }, cookie: a.cookie })).status).toBe(201);
    const [inv] = await json<{ id: string }[]>(await callWith(openEnv, '/api/shares/incoming', { cookie: b.cookie }));
    await callWith(openEnv, `/api/shares/${inv.id}/accept`, { method: 'POST', json: {}, cookie: b.cookie });
    const { key } = await appKeyFrom(openEnv, b.cookie);
    return { a, b, t, key: key!.key };
  }

  it('een gedeelde taak melden (met blokkeren) werkt met de sleutel; het delen stopt', async () => {
    const { a, b, t, key } = await shared();
    const res = await withKey(openEnv, '/api/reports', key, { task_id: t.id, reason: 'spam', note: 'stuurt steeds dingen', block: true });
    expect(res.status).toBe(201);
    const report = await env.DB.prepare('SELECT reason, note, reported_id FROM reports WHERE reporter_id = ?').bind(b.id).first<{ reason: string; note: string; reported_id: string }>();
    expect(report).toEqual({ reason: 'spam', note: 'stuurt steeds dingen', reported_id: a.id });
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM blocks WHERE user_id = ? AND blocked_id = ?').bind(b.id, a.id).first<{ n: number }>()).toEqual({ n: 1 });
    // De taak is weg uit de Tick van de melder.
    const mine = await json<{ id: string }[]>(await withKey(openEnv, '/api/tasks', key));
    expect(mine.some((x) => x.id === t.id)).toBe(false);
  });

  it('alleen blokkeren werkt ook met de sleutel', async () => {
    const { a, b, t, key } = await shared();
    expect((await withKey(openEnv, '/api/blocks', key, { task_id: t.id })).status).toBeLessThan(300);
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM blocks WHERE user_id = ? AND blocked_id = ?').bind(b.id, a.id).first<{ n: number }>()).toEqual({ n: 1 });
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM reports WHERE reporter_id = ?').bind(b.id).first<{ n: number }>()).toEqual({ n: 0 });
  });

  it('wat de server weigert, weigert hij ook de app: eigen taak, onbekende reden, besloten Tick', async () => {
    const { a, t, key } = await shared();
    const own = await appKeyFrom(openEnv, a.cookie);
    expect((await withKey(openEnv, '/api/reports', own.key!.key, { task_id: t.id, reason: 'spam', block: false })).status).toBeGreaterThanOrEqual(400);
    expect((await withKey(openEnv, '/api/reports', key, { task_id: t.id, reason: 'omdat', block: false })).status).toBe(400);
    // Op een besloten Tick bestaan melden en blokkeren niet: de app toont de knop daar niet (openSignup is uit).
    expect((await withKey(env, '/api/reports', key, { task_id: t.id, reason: 'spam', block: false })).status).toBe(404);
    expect((await withKey(env, '/api/blocks', key, { task_id: t.id })).status).toBe(404);
  });
});

