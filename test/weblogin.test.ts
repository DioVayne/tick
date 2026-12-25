import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { sessionCookie } from '../src/auth';
import type { Env } from '../src/index';
import { hashKey } from '../src/keys';
import { safePath } from '../src/weblogin';
import { ADMIN_ID, BASE, INBOX, call, callAs, createUser, json, login, randomIp, session, untilRateLimited } from './helpers';

// Q-95: "een webpagina in de app". De native app wisselt zijn sleutel (soort `app`) in voor een eenmalige link, en de
// link voor een websessie die aan die sleutel hangt (src/weblogin.ts, src/pair.ts, src/auth.ts).

type Redeemed = { key: string; user_id: string; kind?: string };

/** Koppelcode maken met een sessie; `body` is wat de client meestuurt (de native app: `{app: true}`). */
const pair = (cookie: string, body?: unknown) =>
  call('/api/pair', { method: 'POST', auth: null, headers: { cookie }, ...(body === undefined ? {} : { json: body }) });
const redeem = (body: Record<string, unknown>) =>
  call('/api/pair/redeem', { method: 'POST', auth: null, json: body, headers: { 'cf-connecting-ip': randomIp() } });

/** Logt in zoals de native app: koppelcode voor een app-sleutel, en die inwisselen met `kind: "app"`. */
async function appKey(cookie: string, extra: Record<string, unknown> = {}): Promise<Redeemed & { id: string }> {
  const { code } = await json<{ code: string }>(await pair(cookie, { app: true }));
  const res = await redeem({ code, name: 'Pixel (Tick Next)', kind: 'app', ...extra });
  expect(res.status).toBe(201);
  const out = await json<Redeemed>(res);
  const row = await env.DB.prepare('SELECT id FROM api_keys WHERE hash = ?').bind(await hashKey(out.key)).first<{ id: string }>();
  return { ...out, id: row!.id };
}

const appFlag = async (key: string) =>
  (await env.DB.prepare('SELECT app, kind FROM api_keys WHERE hash = ?').bind(await hashKey(key)).first<{ app: number; kind: string }>())!;

const askLink = (key: string | null, path: unknown = '/?settings=account&app=native', init: RequestInit = {}) =>
  call('/api/app/weblogin', { method: 'POST', auth: key === null ? null : `Bearer ${key}`, json: { path }, ...init });

/** De link openen zoals het webvenster van de app dat doet: een GET met de header van de app. */
const open = (url: string, headers: Record<string, string> = { 'x-tick-app': 'native' }) =>
  call(url.replace(BASE, ''), { auth: null, headers });

const cookieOf = (res: Response) => res.headers.get('set-cookie')?.split(';')[0] ?? null;

/** Een link vragen en openen: geeft de cookie van de websessie en waar de link heen stuurde. */
async function webSession(key: string, path: unknown = '/?settings=account&app=native') {
  const asked = await askLink(key, path);
  expect(asked.status).toBe(201);
  const { url } = await json<{ url: string }>(asked);
  const res = await open(url);
  expect(res.status).toBe(302);
  return { cookie: cookieOf(res)!, location: res.headers.get('location'), res, url };
}

describe('soort app: wie een app-sleutel krijgt', () => {
  it('de native app logt in: een code voor een app-sleutel, ingewisseld met kind app', async () => {
    const u = await createUser();
    const res = await pair(u.cookie, { app: true });
    expect(res.status).toBe(201);
    const made = await json<{ id: string; code: string; app?: boolean }>(res);
    expect(made.app).toBe(true);
    const out = await json<Redeemed>(await redeem({ code: made.code, name: 'Pixel', kind: 'app' }));
    expect(out).toEqual({ key: expect.stringMatching(/^tick_/), user_id: u.id, kind: 'app' });
    expect(await appFlag(out.key)).toEqual({ app: 1, kind: 'full' });
    // Voor al het andere is het een volledige sleutel, ook in de lijst van het sleutelscherm.
    expect((await call('/api/tasks', { auth: `Bearer ${out.key}` })).status).toBe(200);
    const { keys } = await json<{ keys: Record<string, unknown>[] }>(await callAs(u.cookie, '/api/keys'));
    expect(keys).toContainEqual(expect.objectContaining({ name: 'Pixel', kind: 'full' }));
  });

  it('een oudere app (zonder de nieuwe velden) krijgt precies wat hij altijd kreeg', async () => {
    const u = await createUser();
    const res = await pair(u.cookie);
    expect(Object.keys(await json(res.clone())).sort()).toEqual(['code', 'expires_at', 'id']);
    const { code } = await json<{ code: string }>(res);
    const out = await redeem({ code, name: 'Oude app' });
    expect(out.status).toBe(201);
    const body = await json<Redeemed>(out);
    expect(Object.keys(body).sort()).toEqual(['key', 'user_id']);
    expect(await appFlag(body.key)).toEqual({ app: 0, kind: 'full' });
    expect((await call('/api/tasks', { auth: `Bearer ${body.key}` })).status).toBe(200);
    expect((await askLink(body.key)).status).toBe(403);
  });

  it('een gewone koppelcode (uit de PWA) wordt nooit een app-sleutel, wat de inwisselaar ook vraagt', async () => {
    const u = await createUser();
    for (const body of [undefined, {}, { app: false }, { app: 'true' }, { app: 1 }, { kind: 'app' }, [true]]) {
      const { code } = await json<{ code: string }>(await pair(u.cookie, body));
      const out = await json<Redeemed>(await redeem({ code, kind: 'app' }));
      expect(out.kind).toBe('full'); // het antwoord zegt eerlijk wat het geworden is
      expect(await appFlag(out.key)).toEqual({ app: 0, kind: 'full' });
      expect((await askLink(out.key)).status).toBe(403);
    }
  });

  it('een code voor een app-sleutel geeft een gewone sleutel als de inwisselaar er niet om vraagt', async () => {
    const u = await createUser();
    for (const kind of [undefined, 'full', 'APP', true, ['app']]) {
      const { code } = await json<{ code: string }>(await pair(u.cookie, { app: true }));
      const out = await json<Redeemed>(await redeem({ code, kind }));
      expect(out.kind).toBeUndefined();
      expect(await appFlag(out.key)).toEqual({ app: 0, kind: 'full' });
    }
  });

  it('het sleutelscherm maakt geen app-sleutel', async () => {
    const u = await createUser();
    const post = (body: unknown) => callAs(u.cookie, '/api/keys', { method: 'POST', json: body });
    expect((await post({ name: 'Stiekem', kind: 'app' })).status).toBe(400);
    const made = await post({ name: 'Met vlag', kind: 'full', app: true });
    expect(made.status).toBe(201);
    const { key, ...rest } = await json<{ key: string }>(made);
    expect(rest).not.toHaveProperty('app');
    expect(await appFlag(key)).toEqual({ app: 0, kind: 'full' });
    const inbox = await json<{ key: string }>(await post({ name: 'Inbox', kind: 'inbox', app: true }));
    expect(await appFlag(inbox.key)).toEqual({ app: 0, kind: 'inbox' });
    expect((await askLink(key)).status).toBe(403);
  });

  it('een sleutel maakt geen app-sleutel: niet zelf, en niet via zijn websessie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    // Met de sleutel zelf: koppelcodes en sleutels zijn alleen voor een sessie.
    expect((await call('/api/pair', { method: 'POST', auth: `Bearer ${app.key}`, json: { app: true } })).status).toBe(403);
    expect((await call('/api/keys', { method: 'POST', auth: `Bearer ${app.key}`, json: { name: 'x', kind: 'full' } })).status).toBe(403);
    // Met de websessie die uit de sleutel komt: geen code voor een app-sleutel.
    const web = await webSession(app.key);
    const refused = await pair(web.cookie, { app: true });
    expect(refused.status).toBe(403);
    expect(await json(refused)).toMatchObject({ key: 'err.forbidden' });
    // Een gewone code mag (zoals elke sessie), en die blijft een gewone sleutel.
    const { code } = await json<{ code: string }>(await pair(web.cookie));
    const out = await json<Redeemed>(await redeem({ code, kind: 'app' }));
    expect(await appFlag(out.key)).toEqual({ app: 0, kind: 'full' });
  });

  it('geen route maakt van een bestaande sleutel een app-sleutel', async () => {
    const u = await createUser();
    const made = await json<{ id: string; key: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'Gewoon', kind: 'full' } }));
    for (const method of ['PATCH', 'PUT', 'POST']) {
      const res = await callAs(u.cookie, `/api/keys/${made.id}`, { method, json: { app: true, kind: 'app' } });
      expect(res.status).toBeGreaterThanOrEqual(400);
    }
    // Opnieuw koppelen met deze sleutel als oude sleutel: de oude vervalt, hij wordt niet opgewaardeerd.
    const fresh = await appKey(u.cookie, { old_key: made.key });
    expect((await call('/api/tasks', { auth: `Bearer ${made.key}` })).status).toBe(401);
    expect(await appFlag(fresh.key)).toEqual({ app: 1, kind: 'full' });
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM api_keys WHERE user_id = ? AND app = 1').bind(u.id).first()).toEqual({ n: 1 });
  });

  it('bestaande soorten doen wat ze deden; een app-sleutel is voor de rest een volledige sleutel', async () => {
    const u = await createUser();
    const full = await json<{ key: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'Vol', kind: 'full' } }));
    const inbox = await json<{ key: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'In', kind: 'inbox' } }));
    const app = await appKey(u.cookie);
    for (const key of [full.key, app.key]) {
      const auth = `Bearer ${key}`;
      expect((await call('/api/tasks', { auth })).status).toBe(200);
      expect((await call('/api/tasks', { method: 'POST', auth, json: { title: 'Melk' } })).status).toBe(201);
      expect((await call('/api/config', { auth })).status).toBe(200);
      // Wat alleen met een sessie mag, blijft dicht voor de sleutel zelf (ook voor een app-sleutel).
      for (const path of ['/api/keys', '/api/account', '/api/export']) {
        expect((await call(path, { auth })).status, path).toBe(403);
      }
      // De instellingen van het account en het overzicht van apparaten: alleen de app-sleutel, voor de schermen van de
      // app zelf (sessionOrApp; alles daarover in test/app-instellingen.test.ts). Een gewone sleutel als altijd niet.
      for (const path of ['/api/settings', '/api/devices']) {
        expect((await call(path, { auth })).status, path).toBe(key === app.key ? 200 : 403);
      }
      expect((await call('/api/pair', { method: 'POST', auth })).status).toBe(403);
      expect((await call('/api/inbox', { method: 'POST', auth, json: { title: 'x' } })).status).toBe(403);
    }
    expect((await call('/api/inbox', { method: 'POST', auth: `Bearer ${inbox.key}`, json: { title: 'Brood' } })).status).toBe(201);
    expect((await call('/api/tasks', { auth: `Bearer ${inbox.key}` })).status).toBe(403);
    // De telefoon van een app-sleutel staat bij Apparaten zoals elke gekoppelde telefoon.
    const { phones } = await json<{ phones: { key_id: string }[] }>(await callAs(u.cookie, '/api/devices'));
    expect(phones.map((p) => p.key_id)).toContain(app.id);
  });

  it('GET /api/config zegt dat deze Tick weblinks kent', async () => {
    expect(await json(await call('/api/config'))).toMatchObject({ webLogin: true });
  });
});

describe('POST /api/app/weblogin', () => {
  it('geeft een eenmalige link die een minuut geldt; de database bewaart alleen de hash', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const res = await askLink(app.key);
    expect(res.status).toBe(201);
    expect(res.headers.get('cache-control')).toBe('no-store');
    const { url, link, expires_at } = await json<{ url: string; link: string; expires_at: string }>(res);
    const token = url.slice(`${BASE}/app-login/`.length);
    expect(url.startsWith(`${BASE}/app-login/`)).toBe(true);
    expect(token).toMatch(/^[A-Za-z0-9_-]{43}$/); // 32 willekeurige bytes
    // Dezelfde link als pad alleen: de app plakt die achter het adres waar hij zelf op ingelogd is.
    expect(link).toBe(`/app-login/${token}`);
    expect(url).toBe(BASE + link);
    const ms = Date.parse(expires_at) - Date.now();
    expect(ms).toBeGreaterThan(50_000);
    expect(ms).toBeLessThanOrEqual(60_000);
    const { results } = await env.DB.prepare('SELECT * FROM web_logins WHERE user_id = ?').bind(u.id).all<Record<string, string>>();
    expect(results).toEqual([{ hash: await hashKey(token), user_id: u.id, key_id: app.id, path: '/?settings=account&app=native', expires_at }]);
    expect(JSON.stringify(results)).not.toContain(token);
  });

  it('twee aanvragen geven twee verschillende links', async () => {
    const app = await appKey((await createUser()).cookie);
    const a = await json<{ url: string }>(await askLink(app.key));
    const b = await json<{ url: string }>(await askLink(app.key));
    expect(a.url).not.toBe(b.url);
  });

  it('alleen met een app-sleutel: al het andere wordt geweigerd', async () => {
    const u = await createUser();
    const full = await json<{ key: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'Vol', kind: 'full' } }));
    const inbox = await json<{ key: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'In', kind: 'inbox' } }));
    const paired = await json<Redeemed>(await redeem({ code: (await json<{ code: string }>(await pair(u.cookie))).code }));
    const before = await env.DB.prepare('SELECT COUNT(*) AS n FROM web_logins').first<{ n: number }>();

    for (const key of [full.key, paired.key]) {
      const res = await askLink(key);
      expect(res.status).toBe(403);
      expect(await json(res)).toEqual({ error: 'Only the Tick app itself can open this.', key: 'err.app_key_only', vars: {} });
    }
    // De oude API_TOKEN uit de omgeving (volledige toegang, maar geen app-sleutel).
    expect(await json(await askLink('test-token'))).toMatchObject({ key: 'err.app_key_only' });
    // Een inbox-sleutel mag alleen de inbox (de algemene regel, vóór de route).
    expect((await askLink(inbox.key)).status).toBe(403);
    expect((await call('/api/app/weblogin', { method: 'POST', auth: INBOX, json: { path: '/' } })).status).toBe(403);
    // Een sessie (ook die van de beheerder) is geen app-sleutel.
    const viaSession = await callAs(u.cookie, '/api/app/weblogin', { method: 'POST', json: { path: '/' } });
    expect(viaSession.status).toBe(403);
    expect(await json(viaSession)).toMatchObject({ key: 'err.app_key_only' });
    expect((await callAs(await session(), '/api/app/weblogin', { method: 'POST', json: { path: '/' } })).status).toBe(403);
    // Zonder inlog, met een verzonnen sleutel, of met de sleutel op de verkeerde plek.
    expect((await askLink(null)).status).toBe(401);
    expect((await askLink('tick_verzonnen')).status).toBe(401);
    expect((await call('/api/app/weblogin?key=' + full.key, { method: 'POST', auth: null, json: { path: '/' } })).status).toBe(401);
    // Alleen POST.
    expect((await call('/api/app/weblogin', { auth: `Bearer ${full.key}` })).status).toBe(404);

    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM web_logins').first()).toEqual(before);
  });

  it('de foutmelding komt in de taal van het verzoek', async () => {
    const u = await createUser();
    const full = await json<{ key: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'Vol', kind: 'full' } }));
    const res = await askLink(full.key, '/', { headers: { 'accept-language': 'nl' } });
    expect(await json(res)).toEqual({ error: 'Alleen de Tick-app zelf kan dit openen.', key: 'err.app_key_only', vars: {} });
  });

  it('niet vanaf een andere site (zoals elk schrijfverzoek)', async () => {
    const app = await appKey((await createUser()).cookie);
    expect((await askLink(app.key, '/', { headers: { origin: 'https://evil.example' } })).status).toBe(403);
    expect((await askLink(app.key, '/', { headers: { 'sec-fetch-site': 'cross-site' } })).status).toBe(403);
  });

  it('een body die geen object is, wordt geweigerd', async () => {
    const app = await appKey((await createUser()).cookie);
    const post = (body: string) => call('/api/app/weblogin', { method: 'POST', auth: `Bearer ${app.key}`, body, headers: { 'content-type': 'application/json' } });
    // Vier, want de rem (vijf per minuut per sleutel) telt ook een geweigerde aanvraag.
    for (const body of ['', 'geen json', '[]', 'null']) expect((await post(body)).status, body).toBe(400);
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM web_logins WHERE key_id = ?').bind(app.id).first()).toEqual({ n: 0 });
  });

  it('is geremd zoals inloggen, per sleutel', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const other = await appKey(u.cookie);
    const all = await untilRateLimited(() => askLink(app.key));
    expect(await json(all.at(-1)!)).toMatchObject({ key: 'err.too_many_attempts' });
    // De andere telefoon van dezelfde persoon heeft er geen last van.
    expect((await askLink(other.key)).status).toBe(201);
  });

  it('een nieuwe aanvraag ruimt verlopen links op, in dezelfde schrijfactie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    await env.DB.prepare('INSERT INTO web_logins (hash, user_id, key_id, path, expires_at) VALUES (?, ?, ?, ?, ?), (?, ?, ?, ?, ?)')
      .bind('oud-' + crypto.randomUUID(), u.id, app.id, '/', '2000-01-01T00:00:00.000Z',
        'vers-' + crypto.randomUUID(), u.id, app.id, '/', new Date(Date.now() + 30_000).toISOString()).run();
    expect((await askLink(app.key)).status).toBe(201);
    const { results } = await env.DB.prepare('SELECT hash FROM web_logins WHERE user_id = ?').bind(u.id).all<{ hash: string }>();
    expect(results.map((r) => r.hash.slice(0, 4)).sort()).not.toContain('oud-');
    expect(results).toHaveLength(2);
  });
});

describe('de link openen (GET /app-login/<token>)', () => {
  it('zet de sessiecookie en stuurt door naar het gevraagde pad; niet in een cache, zonder Referer', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { res, cookie, location } = await webSession(app.key, '/?settings=data&app=native&theme=dark');
    expect(location).toBe('/?settings=data&app=native&theme=dark');
    expect(res.headers.get('cache-control')).toBe('no-store');
    expect(res.headers.get('referrer-policy')).toBe('no-referrer');
    expect(await res.text()).not.toContain('tick_');
    const set = res.headers.get('set-cookie')!;
    expect(set).toMatch(/^tick_session=[^;]+; Path=\/; Max-Age=43200; HttpOnly; Secure; SameSite=Lax$/);
    // exp.userId.versie.sid.sleutel.hmac: de sessie hangt aan de sleutel en leeft twaalf uur.
    const parts = cookie.slice('tick_session='.length).split('.');
    expect(parts).toHaveLength(6);
    expect(parts[1]).toBe(u.id);
    expect(parts[4]).toBe(app.id);
    expect(Number(parts[0]) - Date.now()).toBeLessThanOrEqual(12 * 3_600_000);
    expect(Number(parts[0]) - Date.now()).toBeGreaterThan(11.9 * 3_600_000);

    // Met die cookie werkt wat alleen een sessie mag, als deze persoon.
    expect(await json(await callAs(cookie, '/api/account'))).toMatchObject({ id: u.id, email: u.email });
    expect((await callAs(cookie, '/api/settings')).status).toBe(200);
    expect((await callAs(cookie, '/api/export')).status).toBe(200);
    expect(await (await callAs(cookie, '/config.js')).text()).toContain('"nativeSession":true');
    // Andere pagina's houden de gewone Referer-regel.
    expect((await callAs(cookie, '/api/account')).headers.get('referrer-policy')).toBe('same-origin');
  });

  it('een gewone sessie is geen websessie van de app', async () => {
    const u = await createUser();
    expect(await (await callAs(u.cookie, '/config.js')).text()).toContain('"nativeSession":false');
    expect(u.cookie.slice('tick_session='.length).split('.')).toHaveLength(5);
  });

  it('werkt één keer', async () => {
    const app = await appKey((await createUser()).cookie);
    const first = await webSession(app.key);
    const again = await open(first.url);
    expect(again.status).toBe(302);
    expect(again.headers.get('location')).toBe('/login');
    expect(again.headers.get('set-cookie')).toBeNull();
    expect(again.headers.get('cache-control')).toBe('no-store');
    // Ook tegelijk: van tien pogingen slaagt er precies één.
    const { url } = await json<{ url: string }>(await askLink(app.key));
    const many = await Promise.all(Array.from({ length: 10 }, () => open(url)));
    expect(many.filter((r) => r.headers.get('set-cookie')).length).toBe(1);
    expect(many.filter((r) => r.headers.get('location') === '/login').length).toBe(9);
  });

  it('verloopt na een minuut', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    await env.DB.prepare('UPDATE web_logins SET expires_at = ? WHERE user_id = ?').bind(new Date(Date.now() - 1000).toISOString(), u.id).run();
    const res = await open(url);
    expect(res.headers.get('location')).toBe('/login');
    expect(res.headers.get('set-cookie')).toBeNull();
  });

  it('een verzonnen, verminkte of lege link geeft de inlogpagina, geen foutmelding', async () => {
    const app = await appKey((await createUser()).cookie);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    const token = url.split('/').pop()!;
    const tries = ['A'.repeat(43), token.slice(0, 42), token + 'A', token.toUpperCase() === token ? token.toLowerCase() : token.toUpperCase(),
      encodeURIComponent(token + '\n'), 'tick_' + token, "'%20OR%201=1--", 'x'.repeat(5000)];
    for (const t of tries) {
      const res = await open(`/app-login/${t}`);
      expect(res.status, t.slice(0, 20)).toBe(302);
      expect(res.headers.get('location')).toBe('/login');
      expect(res.headers.get('set-cookie')).toBeNull();
      expect(await res.text()).not.toMatch(/error|stack|sql/i);
    }
    // De hash zelf (wat in de database staat) is geen link.
    expect((await open(`/app-login/${await hashKey(token)}`)).headers.get('location')).toBe('/login');
    // De echte link werkt daarna nog: een mislukte gok verbruikt hem niet.
    expect(cookieOf(await open(url))).toMatch(/^tick_session=/);
  });

  it('alleen het webvenster van de app: zonder zijn header of vanaf een andere site gebeurt er niets', async () => {
    const app = await appKey((await createUser()).cookie);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    const refused: Record<string, string>[] = [
      {}, // een gewone link of een doorverwijzing: die kan geen eigen header meesturen
      { 'x-tick-app': 'android' },
      { 'x-tick-app': 'native', 'sec-fetch-site': 'cross-site' },
      { 'x-tick-app': 'native', 'sec-fetch-site': 'same-site' },
    ];
    for (const headers of refused) {
      const res = await open(url, headers);
      expect(res.status).toBe(302);
      expect(res.headers.get('location')).toBe('/login');
      expect(res.headers.get('set-cookie')).toBeNull();
      expect(res.headers.get('cache-control')).toBe('no-store');
    }
    // De link is daardoor niet verbruikt: de app zelf kan hem nog openen.
    expect(cookieOf(await open(url, { 'x-tick-app': 'native', 'sec-fetch-site': 'none' }))).toMatch(/^tick_session=/);
  });

  it('alleen GET', async () => {
    const app = await appKey((await createUser()).cookie);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    const res = await call(url.replace(BASE, ''), { method: 'POST', auth: null, headers: { 'x-tick-app': 'native' } });
    expect(res.headers.get('set-cookie')).toBeNull();
    expect(res.status).toBeGreaterThanOrEqual(400);
  });

  it('de link van een geschorst account geeft geen sessie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    await env.DB.prepare('UPDATE users SET suspended_at = ? WHERE id = ?').bind(new Date().toISOString(), u.id).run();
    const res = await open(url);
    expect(res.headers.get('location')).toBe('/login');
    expect(res.headers.get('set-cookie')).toBeNull();
  });
});

describe('waar een link heen mag', () => {
  const good = ['/', '/?settings=account&app=native', '/?settings=data&app=native&theme=dark', '/admin/reports', '/#/settings', '/a/b?c=d#e', '/cal'];
  const bad: unknown[] = [
    '//evil.example', '//evil.example/', '///evil.example', '/\\evil.example', '/\\/evil.example', '\\\\evil.example', '\\/evil.example',
    'https://evil.example', 'https:evil.example', 'http://evil.example', 'HTTPS://evil.example', 'javascript:alert(1)', 'data:text/html,x',
    'intent://evil#Intent;end', 'evil.example', 'evil.example/pad', '', ' /', '/ /evil.example', '/\t/evil.example', '/\n/evil.example',
    '\t//evil.example', '/\r\nSet-Cookie: x=1', '/pad\\evil', '/a\\..\\b', '/@evil.example\\', '/%2f%2fevil.example', '/%2F/evil.example', '/%5cevil.example',
    '/%5C%5Cevil.example', '/%252f%252fevil.example', '/%2e%2e/%2e%2e//evil.example', '/.//evil.example', '/..//evil.example', '/a/..//evil.example',
    '/./\\evil.example', '/\u0000', '/pad\u0000', '/\u00a0/evil', '/évil', '/' + 'a'.repeat(500),
    null, undefined, 7, true, ['/'], { path: '/' },
  ];

  it('een pad op deze Tick blijft zoals het is', () => {
    for (const p of good) expect(safePath(p), p).toBe(p);
  });

  it('al het andere wordt de startpagina', () => {
    for (const p of bad) expect(safePath(p), JSON.stringify(p)).toBe('/');
  });

  it('wat eruit komt, is voor een browser altijd dezelfde site', () => {
    for (const p of [...good, ...bad]) {
      const out = safePath(p);
      expect(out.startsWith('/') && !out.startsWith('//') && !out.includes('\\'), JSON.stringify(p)).toBe(true);
      expect(new URL(out, BASE).origin, JSON.stringify(p)).toBe(BASE);
    }
  });

  it('ook via de route: een vreemd adres komt nooit in de doorverwijzing', async () => {
    const app = await appKey((await createUser()).cookie);
    // Hooguit vijf aanvragen per minuut per sleutel: vier vreemde vormen en één goede.
    for (const path of ['//evil.example', '/\\evil.example', 'https://evil.example', '/%2f%2fevil.example']) {
      const { location } = await webSession(app.key, path);
      expect(location, path).toBe('/');
    }
    const other = await appKey((await createUser()).cookie);
    expect((await webSession(other.key, '/?settings=account&app=native')).location).toBe('/?settings=account&app=native');
    // Zonder pad: de startpagina.
    const res = await call('/api/app/weblogin', { method: 'POST', auth: `Bearer ${other.key}`, json: {} });
    expect((await open((await json<{ url: string }>(res)).url)).headers.get('location')).toBe('/');
  });

  it('een pad dat pas in de database vreemd werd, wordt bij het openen opnieuw bekeken', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    await env.DB.prepare('UPDATE web_logins SET path = ? WHERE user_id = ?').bind('//evil.example', u.id).run();
    expect((await open(url)).headers.get('location')).toBe('/');
  });
});

describe('de websessie hangt aan de sleutel', () => {
  it('sleutel verwijderd (telefoon weggehaald): de sessie is meteen weg, en een link die nog klaarstond ook', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { cookie } = await webSession(app.key);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    expect((await callAs(cookie, '/api/account')).status).toBe(200);

    expect((await callAs(u.cookie, `/api/keys/${app.id}`, { method: 'DELETE' })).status).toBe(200);

    expect((await callAs(cookie, '/api/account')).status).toBe(401);
    expect((await callAs(cookie, '/api/tasks')).status).toBe(401);
    // Een pagina vragen stuurt naar de inlogpagina, zoals bij elke verlopen sessie.
    const page = await callAs(cookie, '/', { headers: { accept: 'text/html' } });
    expect(page.status).toBe(302);
    expect(page.headers.get('location')).toBe('/login');
    const late = await open(url);
    expect(late.headers.get('location')).toBe('/login');
    expect(late.headers.get('set-cookie')).toBeNull();
    // De gewone sessie van dezelfde persoon blijft.
    expect((await callAs(u.cookie, '/api/account')).status).toBe(200);
  });

  it('opnieuw koppelen (de oude sleutel vervalt): de oude websessie is weg, de nieuwe sleutel krijgt een eigen', async () => {
    const u = await createUser();
    const old = await appKey(u.cookie);
    const { cookie } = await webSession(old.key);
    const fresh = await appKey(u.cookie, { old_key: old.key });
    expect((await callAs(cookie, '/api/account')).status).toBe(401);
    expect((await callAs((await webSession(fresh.key)).cookie, '/api/account')).status).toBe(200);
  });

  it('account verwijderd: sessie, sleutel en klaarstaande links zijn weg', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { cookie } = await webSession(app.key);
    const { url } = await json<{ url: string }>(await askLink(app.key));
    // Verwijderen vanaf de webpagina in de app zelf, met het wachtwoord.
    const res = await callAs(cookie, '/api/account/delete', { method: 'POST', json: { password: u.password } });
    expect(res.status).toBe(200);
    expect(res.headers.get('set-cookie')).toMatch(/^tick_session=;/);
    expect((await callAs(cookie, '/api/account')).status).toBe(401);
    expect((await call('/api/tasks', { auth: `Bearer ${app.key}` })).status).toBe(401);
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM web_logins WHERE user_id = ?').bind(u.id).first()).toEqual({ n: 0 });
    expect((await open(url)).headers.get('location')).toBe('/login');
  });

  it('wachtwoord wijzigen vanaf de webpagina: de verse cookie hangt nog steeds aan de sleutel', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { cookie } = await webSession(app.key);
    const res = await callAs(cookie, '/api/account/password', { method: 'POST', json: { current: u.password, next: 'nieuw-wachtwoord-1' } });
    expect(res.status).toBe(200);
    const next = cookieOf(res)!;
    expect(next.slice('tick_session='.length).split('.')).toHaveLength(6);
    expect(next.split('.')[4]).toBe(app.id);
    expect(res.headers.get('set-cookie')).toContain('Max-Age=43200');
    // De oude cookies (deze en de gewone sessie) zijn weg; de nieuwe werkt.
    expect((await callAs(cookie, '/api/account')).status).toBe(401);
    expect((await callAs(u.cookie, '/api/account')).status).toBe(401);
    expect((await callAs(next, '/api/account')).status).toBe(200);
    // En hij vervalt nog steeds met de sleutel.
    await env.DB.prepare('DELETE FROM api_keys WHERE id = ?').bind(app.id).run();
    expect((await callAs(next, '/api/account')).status).toBe(401);
  });

  it('"Elders uitloggen" vanaf de webpagina: ook die verse cookie hangt aan de sleutel', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { cookie } = await webSession(app.key);
    const res = await callAs(cookie, '/api/account/logout-others', { method: 'POST', json: {} });
    const next = cookieOf(res)!;
    expect(next.slice('tick_session='.length).split('.')).toHaveLength(6);
    expect((await callAs(u.cookie, '/api/account')).status).toBe(401);
    expect((await callAs(next, '/api/account')).status).toBe(200);
    await env.DB.prepare('DELETE FROM api_keys WHERE id = ?').bind(app.id).run();
    expect((await callAs(next, '/api/account')).status).toBe(401);
  });

  it('een wachtwoordwijziging elders beëindigt de websessie (zoals elke sessie)', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { cookie } = await webSession(app.key);
    expect((await callAs(u.cookie, '/api/account/password', { method: 'POST', json: { current: u.password, next: 'nieuw-wachtwoord-2' } })).status).toBe(200);
    expect((await callAs(cookie, '/api/account')).status).toBe(401);
  });

  it('POST /logout vanuit het webvenster beëindigt alleen die ene sessie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const one = await webSession(app.key);
    const two = await webSession(app.key);
    const out = await callAs(one.cookie, '/logout', { method: 'POST' });
    expect(out.status).toBe(200);
    expect(out.headers.get('set-cookie')).toMatch(/^tick_session=;/);
    expect((await callAs(one.cookie, '/api/account')).status).toBe(401);
    expect((await callAs(two.cookie, '/api/account')).status).toBe(200); // een ander venster van dezelfde app
    expect((await callAs(u.cookie, '/api/account')).status).toBe(200); // de browser op de computer
    expect((await call('/api/tasks', { auth: `Bearer ${app.key}` })).status).toBe(200); // de app zelf blijft ingelogd
  });

  it('wordt niet verlengd: ook vlak voor het einde komt er geen nieuwe cookie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const { cookie } = await webSession(app.key);
    const res = await callAs(cookie, '/api/account');
    expect(res.status).toBe(200);
    expect(res.headers.get('set-cookie')).toBeNull();
    // Een gewone sessie met dezelfde resterende tijd (12 uur van de 30 dagen) wordt wél verlengd: het verschil is de sleutel.
    const user = (await env.DB.prepare('SELECT id, session_version FROM users WHERE id = ?').bind(u.id).first<{ id: string; session_version: number }>())!;
    const realNow = Date.now;
    let plain = '';
    try {
      Date.now = () => realNow() - 29.5 * 86_400_000; // gemaakt 29,5 dag geleden: nog een halve dag te gaan
      plain = (await sessionCookie(env as unknown as Env, user)).split(';')[0];
    } finally {
      Date.now = realNow;
    }
    expect((await callAs(plain, '/api/account')).headers.get('set-cookie')).toMatch(/^tick_session=[^;]+; Path=\/; Max-Age=2592000;/);
  });

  it('een cookie die aan een andere of gewone sleutel hangt, is niets waard', async () => {
    const u = await createUser();
    const other = await createUser();
    const app = await appKey(u.cookie);
    const theirs = await appKey(other.cookie);
    const full = await json<{ id: string }>(await callAs(u.cookie, '/api/keys', { method: 'POST', json: { name: 'Vol', kind: 'full' } }));
    const user = (await env.DB.prepare('SELECT id, session_version FROM users WHERE id = ?').bind(u.id).first<{ id: string; session_version: number }>())!;
    const make = async (keyId: string) => (await sessionCookie(env as unknown as Env, user, undefined, keyId)).split(';')[0];
    // De eigen app-sleutel: zo ziet een echte websessie eruit.
    expect((await callAs(await make(app.id), '/api/account')).status).toBe(200);
    // Een gewone sleutel, de app-sleutel van iemand anders, een sleutel die niet bestaat.
    for (const keyId of [full.id, theirs.id, crypto.randomUUID(), 'env-api']) {
      expect((await callAs(await make(keyId), '/api/account')).status, keyId).toBe(401);
    }
    // Geknoei met een echte cookie: de sleutel eruit of een andere erin.
    const real = (await webSession(app.key)).cookie;
    const parts = real.split('.');
    expect((await callAs([...parts.slice(0, 4), parts[5]].join('.'), '/api/account')).status).toBe(401);
    expect((await callAs([...parts.slice(0, 4), theirs.id, parts[5]].join('.'), '/api/account')).status).toBe(401);
    expect((await callAs([...parts.slice(0, 5), 'extra', parts[5]].join('.'), '/api/account')).status).toBe(401);
  });

  it('de sleutel van de beheerder opent geen beheer: accounts en meldingen blijven dicht', async () => {
    const admin = await session();
    const app = await appKey(admin);
    const { cookie } = await webSession(app.key);
    expect(await json(await callAs(cookie, '/api/account'))).toMatchObject({ id: ADMIN_ID, role: 'admin' });
    expect((await callAs(admin, '/api/users')).status).toBe(200);
    const users = await callAs(cookie, '/api/users');
    expect(users.status).toBe(403);
    expect(await json(users)).toMatchObject({ key: 'err.forbidden' });
    expect((await callAs(cookie, '/api/users/invite', { method: 'POST', json: {} })).status).toBe(403);
    const u = await createUser();
    expect((await callAs(cookie, `/api/users/${u.id}/reset`, { method: 'POST', json: {} })).status).toBe(403);
    expect((await callAs(cookie, `/api/users/${u.id}`, { method: 'DELETE' })).status).toBe(403);
    await callAs(admin, `/api/keys/${app.id}`, { method: 'DELETE' });
  });

  it('ook de knoppen voor de hele Tick blijven dicht, en de pagina toont ze niet', async () => {
    const admin = await session();
    const app = await appKey(admin);
    const { cookie } = await webSession(app.key);
    // De standaardtaal van de hele Tick: de beheerder mag het met een gewone sessie, niet via de sleutel op een telefoon.
    const settings = await json<{ defaultLocale: string; weekStart: string }>(await callAs(admin, '/api/settings'));
    const before = settings.defaultLocale;
    const lang = await callAs(cookie, '/api/settings', { method: 'PATCH', json: { defaultLocale: before === 'nl' ? 'en' : 'nl' } });
    expect(lang.status).toBe(403);
    expect(await json(lang)).toMatchObject({ key: 'err.forbidden' });
    expect((await json<{ defaultLocale: string }>(await callAs(admin, '/api/settings'))).defaultLocale).toBe(before);
    // De sleutels uit de secrets: niet te zien en niet aan of uit te zetten.
    expect((await json<{ env: { id: string }[] }>(await callAs(admin, '/api/keys'))).env.map((k) => k.id)).toContain('env-api');
    expect((await json<{ env: unknown[] }>(await callAs(cookie, '/api/keys'))).env).toEqual([]);
    const off = await callAs(cookie, '/api/keys/env-api', { method: 'PATCH', json: { off: true } });
    expect(off.status).toBe(403);
    expect(await json(off)).toMatchObject({ key: 'err.forbidden' });
    // Een eigen instelling mag wel, en de pagina weet dat ze geen beheer toont.
    expect((await callAs(cookie, '/api/settings', { method: 'PATCH', json: { weekStart: settings.weekStart } })).status).toBe(200);
    expect(await (await callAs(cookie, '/config.js')).text()).toMatch(/"isAdmin":false/);
    expect(await (await callAs(admin, '/config.js')).text()).toMatch(/"isAdmin":true/);
    await callAs(admin, `/api/keys/${app.id}`, { method: 'DELETE' });
  });
});

describe('het vaste adres waarop het venster sluit (/app-done)', () => {
  it('is een kleine pagina zonder inlog en zonder script van zichzelf', async () => {
    const res = await call('/app-done?why=closed', { auth: null, headers: { 'accept-language': 'nl' } });
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toContain('text/html');
    expect(res.headers.get('cache-control')).toBe('no-store');
    const html = await res.text();
    expect(html).toContain('<html lang="nl">');
    expect(html).toContain('Je kunt deze pagina sluiten.');
    expect(html).not.toContain('closed'); // wat er achter het adres staat, komt niet in de pagina
    expect(html.match(/<script/g)).toHaveLength(1); // alleen theme.js (licht of donker)
    expect((await call('/app-done', { auth: null })).status).toBe(200);
  });

  it('inloggen met het wachtwoord blijft gewoon werken en geeft een gewone sessie', async () => {
    const res = await login('test-wachtwoord');
    expect(res.status).toBe(200);
    expect(cookieOf(res)!.slice('tick_session='.length).split('.')).toHaveLength(5);
    expect(res.headers.get('set-cookie')).toContain('Max-Age=2592000');
  });
});
