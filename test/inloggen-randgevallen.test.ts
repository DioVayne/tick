import { env } from 'cloudflare:workers';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { call, callWith, createUser, openEnv, randomIp } from './helpers';
import { buildQueued, type QueueRow } from '../src/mailqueue';
import { translate } from '../public/i18n.js';
import type { Env } from '../src/index';

// Randgevallen rond inloggen en accounts (Q-25): overnemen via "wachtwoord vergeten", de bevestigingslink, links na
// een adreswijziging, uitloggen tegenover verlengen, en een geschorst account.
type Mail = { to: string[]; subject: string; text: string };

const DAY = 86_400_000;
const uniq = () => crypto.randomUUID().slice(0, 8);
let sent: () => Mail[];
beforeEach(() => {
  const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('{"id":"x"}', { status: 200 }));
  sent = () => spy.mock.calls.filter(([url]) => String(url) === 'https://api.resend.com/emails')
    .map(([, init]) => JSON.parse(String((init as RequestInit).body)) as Mail);
});
afterEach(() => vi.restoreAllMocks());

const linkIn = (text: string, kind: string) => new RegExp(`https://tick\\.test(/${kind}/[A-Za-z0-9_-]+)`).exec(text)![1];
const verified = async (id: string) => (await env.DB.prepare('SELECT email_verified_at AS v FROM users WHERE id = ?').bind(id).first<{ v: string | null }>())!.v;
const count = async (table: string, id: string) => (await env.DB.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE user_id = ?`).bind(id).first<{ n: number }>())!.n;
const html = { accept: 'text/html' };
const withKey = (key: string) => call('/api/tasks', { auth: `Bearer ${key}` });
const withCookie = (cookie: string, e: Env = env) => callWith(e, '/api/tasks', { cookie });
const sessionOf = (res: Response) => res.headers.getSetCookie().filter((h) => h.startsWith('tick_session=')).at(-1)?.split(';')[0];

async function signUp(email = `s-${uniq()}@ex.test`) {
  const res = await callWith(openEnv, '/signup', { method: 'POST', json: { name: 'Sam', email, password: 'lang-genoeg-1' } });
  expect(res.status).toBe(201);
  const id = (await env.DB.prepare('SELECT id FROM users WHERE email = ?').bind(email).first<{ id: string }>())!.id;
  return { cookie: res.headers.get('set-cookie')!.split(';')[0], id, email, password: 'lang-genoeg-1' };
}

/** Een sleutel, een push-abonnement, een koppelcode en een apparaatstatus in het account. */
async function giveAccess(u: { id: string; cookie: string }) {
  const res = await callWith(openEnv, '/api/keys', { method: 'POST', cookie: u.cookie, json: { name: 'Script', kind: 'full' } });
  expect(res.status).toBe(201);
  const { id: keyId, key } = (await res.json()) as { id: string; key: string };
  const now = new Date().toISOString();
  await env.DB.batch([
    env.DB.prepare('INSERT INTO push_subscriptions (endpoint, p256dh, auth, user_agent, created_at, user_id) VALUES (?, ?, ?, ?, ?, ?)')
      .bind(`https://push.example/${uniq()}`, 'p', 'a', 'test', now, u.id),
    env.DB.prepare('INSERT INTO pair_codes (id, hash, expires_at, user_id) VALUES (?, ?, ?, ?)')
      .bind(crypto.randomUUID(), crypto.randomUUID(), new Date(Date.now() + 600_000).toISOString(), u.id),
    env.DB.prepare("INSERT INTO devices (key_id, name, notifications, location, seen_at) VALUES (?, 'Telefoon', 1, 'off', ?)").bind(keyId, now),
  ]);
  expect((await withKey(key)).status).toBe(200);
  return { keyId, key };
}

async function resetVia(email: string, e: Env = openEnv) {
  await callWith(e, '/forgot', { method: 'POST', json: { email } });
  return linkIn(sent().filter((m) => m.to[0] === email).at(-1)!.text, 'reset');
}

describe('1. overnemen via "wachtwoord vergeten"', () => {
  it('een herstel dat een onbevestigd adres bevestigt, trekt sleutels, apparaten, push en koppelcodes in', async () => {
    const s = await signUp(`alex-${uniq()}@ex.test`);
    const { keyId, key } = await giveAccess(s);
    const reset = await resetVia(s.email);
    expect((await callWith(openEnv, reset, { method: 'POST', json: { password: 'van-alex-123' } })).status).toBe(200);
    expect(await verified(s.id)).toBeTruthy();
    expect((await withKey(key)).status).toBe(401);
    for (const t of ['api_keys', 'push_subscriptions', 'pair_codes']) expect(await count(t, s.id)).toBe(0);
    expect(await env.DB.prepare('SELECT 1 FROM devices WHERE key_id = ?').bind(keyId).first()).toBeNull();
  });

  it('een herstel van een al bevestigd account laat sleutels en apparaten staan', async () => {
    const u = await createUser();
    const { key } = await giveAccess(u);
    const reset = await resetVia(u.email);
    expect((await callWith(openEnv, reset, { method: 'POST', json: { password: 'nieuw-wachtwoord-1' } })).status).toBe(200);
    expect((await withKey(key)).status).toBe(200);
    expect(await count('push_subscriptions', u.id)).toBe(1);
  });
});

describe('2. de bevestigingslink', () => {
  it('openen (GET) bevestigt niets; pas de knop (POST) bevestigt', async () => {
    const s = await signUp();
    const path = linkIn(sent().at(-1)!.text, 'verify');
    const page = await callWith(openEnv, path, html);
    expect(page.status).toBe(200);
    const body = await page.text();
    expect(body).toContain(translate('en', 'verify.confirm_button'));
    expect(body).toContain(`<form method="post" action="${path}"`);
    expect(body).not.toMatch(/<script(?![^>]*src=)/); // CSP: geen inline script
    expect(await verified(s.id)).toBeNull();
    // Nog een keer openen (een linkvoorbeeld, een scanner): nog steeds niets.
    await callWith(openEnv, path, html);
    expect(await verified(s.id)).toBeNull();

    const done = await callWith(openEnv, path, { method: 'POST', accept: 'text/html' });
    expect(done.status).toBe(200);
    expect(await done.text()).toContain(translate('en', 'verify.done_title'));
    expect(await verified(s.id)).toBeTruthy();
    // Gebruikt: openen en nog eens bevestigen geven de nette melding.
    expect(await (await callWith(openEnv, path, html)).text()).toContain(translate('en', 'verify.invalid'));
    expect(await (await callWith(openEnv, path, { method: 'POST' })).text()).toContain(translate('en', 'verify.invalid'));
  });

  it('een onbekende code toont meteen de melding, zonder knop', async () => {
    const body = await (await callWith(openEnv, '/verify/onzin', html)).text();
    expect(body).toContain(translate('en', 'verify.invalid'));
    expect(body).not.toContain(translate('en', 'verify.confirm_button'));
  });
});

/** Een rij uit de mailwachtrij zoals sendVerifyMail en sendResetMail hem maken. */
const queueRow = (kind: 'verify' | 'reset', userId: string): QueueRow => ({
  id: crypto.randomUUID(), kind, user_id: userId, ref: null, lang: 'en', origin: 'https://tick.test',
  created_at: new Date().toISOString(), next_try_at: new Date().toISOString(), attempts: 0, last_status: null,
});

describe('3. een link hoort bij het adres waar hij heen ging', () => {
  it('een bevestigingslink die naar het oude adres ging, bevestigt het nieuwe adres niet (ook als hij na de wijziging gemaakt is)', async () => {
    const s = await signUp();
    // De mail wordt opgebouwd met het oude adres; daarna verandert het adres, zonder dat de link nog opgeruimd wordt
    // (de volgorde waarin de wachtrij en de adreswijziging door elkaar lopen).
    const [mail] = (await buildQueued(openEnv, queueRow('verify', s.id)))!;
    expect(mail.to).toBe(s.email);
    await env.DB.prepare('UPDATE users SET email = ? WHERE id = ?').bind(`nieuw-${uniq()}@ex.test`, s.id).run();
    const path = linkIn(mail.text, 'verify');
    expect(await (await callWith(openEnv, path, html)).text()).toContain(translate('en', 'verify.invalid'));
    await callWith(openEnv, path, { method: 'POST' });
    expect(await verified(s.id)).toBeNull();
  });

  it('een herstellink die naar het oude adres ging, werkt niet meer na een adreswijziging', async () => {
    const u = await createUser();
    const [mail] = (await buildQueued(openEnv, queueRow('reset', u.id)))!;
    await env.DB.prepare('UPDATE users SET email = ? WHERE id = ?').bind(`nieuw-${uniq()}@ex.test`, u.id).run();
    const path = linkIn(mail.text, 'reset');
    expect((await callWith(openEnv, path, { method: 'POST', json: { password: 'nieuw-wachtwoord-1' } })).status).toBe(400);
    // Het oude wachtwoord geldt nog.
    expect((await callWith(env, '/login', { method: 'POST', json: { email: (await env.DB.prepare('SELECT email FROM users WHERE id = ?').bind(u.id).first<{ email: string }>())!.email, password: u.password } })).status).toBe(200);
  });

  it('alleen andere hoofdletters: de link blijft werken', async () => {
    const s = await signUp();
    const path = linkIn(sent().at(-1)!.text, 'verify');
    await env.DB.prepare('UPDATE users SET email = ? WHERE id = ?').bind(s.email.toUpperCase(), s.id).run();
    await callWith(openEnv, path, { method: 'POST' });
    expect(await verified(s.id)).toBeTruthy();
  });

  it('ook op een Tick zonder openbare aanmelding (met mail) vervalt een open herstellink bij een ander adres', async () => {
    const mailEnv: Env = { ...env, RESEND_API_KEY: 'test-resend', MAIL_FROM: 'Tick <noreply@ticktodo.nl>' };
    const u = await createUser();
    await resetVia(u.email, mailEnv);
    const open = async () => (await env.DB.prepare("SELECT COUNT(*) AS n FROM account_links WHERE user_id = ? AND kind = 'reset' AND used_at IS NULL").bind(u.id).first<{ n: number }>())!.n;
    expect(await open()).toBe(1);
    const res = await callWith(mailEnv, '/api/account', { method: 'PATCH', cookie: u.cookie, json: { email: `ander-${uniq()}@ex.test`, password: u.password } });
    expect(res.status).toBe(200);
    expect(await open()).toBe(0);
  });
});

/** Een geldig ondertekende sessiecookie met eigen payload (zoals src/auth.ts hem maakt). */
async function signed(payload: string) {
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey('raw', enc.encode('test-sessie-geheim'), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const sig = new Uint8Array(await crypto.subtle.sign('HMAC', key, enc.encode(payload)));
  return `tick_session=${payload}.${[...sig].map((b) => b.toString(16).padStart(2, '0')).join('')}`;
}
const version = async (id: string) => (await env.DB.prepare('SELECT session_version AS v FROM users WHERE id = ?').bind(id).first<{ v: number }>())!.v;
/** Nog 10 dagen geldig: de middleware verlengt hem. Het oude formaat (zonder sessie-id) blijft geldig. */
const renewable = async (id: string, sid?: string) => {
  const exp = Date.now() + 10 * DAY;
  return signed(sid ? `${exp}.${id}.${await version(id)}.${sid}` : `${exp}.${id}.${await version(id)}`);
};
const logout = (cookie: string) => callWith(env, '/logout', { method: 'POST', cookie });

describe('4. uitloggen en verlengen', () => {
  it('uitloggen beëindigt die sessie op de server; een ander apparaat blijft ingelogd', async () => {
    const u = await createUser();
    const other = (await callWith(env, '/login', { method: 'POST', json: { email: u.email, password: u.password }, ip: randomIp() })).headers.get('set-cookie')!.split(';')[0];
    expect((await withCookie(u.cookie)).status).toBe(200);
    const out = await logout(u.cookie);
    expect(out.status).toBe(200);
    expect(out.headers.get('set-cookie')).toMatch(/Max-Age=0/);
    expect((await withCookie(u.cookie)).status).toBe(401);
    expect((await withCookie(other)).status).toBe(200);
  });

  it('een verlenging die onderweg was tijdens het uitloggen, geeft geen werkende sessie', async () => {
    const u = await createUser();
    for (const old of [await renewable(u.id), await renewable(u.id, 'eigen-sessie-id-123')]) {
      // Het verzoek dat onderweg was: zijn antwoord (met de verlengde cookie) komt pas na het uitloggen aan.
      const inFlight = await withCookie(old);
      const renewed = sessionOf(inFlight)!;
      expect(renewed).toBeTruthy();
      expect((await logout(old)).status).toBe(200);
      expect((await withCookie(renewed)).status).toBe(401);
      expect((await withCookie(old)).status).toBe(401);
    }
    expect((await withCookie(u.cookie)).status).toBe(200);
  });

  it('geen verlenging met een oude versie als de sessieversie tijdens het verzoek omhoog ging', async () => {
    const u = await createUser();
    const marker = `versie-omhoog-${uniq()}`;
    // Bootst na dat elders het wachtwoord gewijzigd wordt terwijl dit verzoek loopt.
    await env.DB.prepare(`CREATE TRIGGER test_versie_omhoog AFTER INSERT ON tasks WHEN NEW.title = '${marker}' BEGIN UPDATE users SET session_version = session_version + 1 WHERE id = NEW.user_id; END`).run();
    try {
      const res = await callWith(env, '/api/tasks', { method: 'POST', cookie: await renewable(u.id), json: { title: marker } });
      expect(res.status).toBe(201);
      expect(sessionOf(res)).toBeUndefined();
    } finally {
      await env.DB.prepare('DROP TRIGGER test_versie_omhoog').run();
    }
  });
});

describe('5. geschorst account', () => {
  it('/join met de cookie van een geschorst account zet de uitnodiging niet om', async () => {
    const a = await createUser();
    const b = await createUser();
    const email = `uitgenodigd-${uniq()}@ex.test`;
    const t = (await (await callWith(openEnv, '/api/tasks', { method: 'POST', cookie: a.cookie, json: { title: `T ${uniq()}` } })).json()) as { id: string };
    expect((await callWith(openEnv, '/api/shares', { method: 'POST', cookie: a.cookie, json: { task_id: t.id, mode: 'shared', to: email } })).status).toBe(201);
    const path = /https:\/\/tick\.test(\/join\/[A-Za-z0-9_-]+)/.exec(sent().filter((m) => m.to[0] === email).at(-1)!.text)![1];
    await env.DB.prepare('UPDATE users SET suspended_at = ? WHERE id = ?').bind(new Date().toISOString(), b.id).run();
    const res = await callWith(openEnv, path, { cookie: b.cookie, accept: 'text/html' });
    expect(res.status).toBe(302);
    expect(res.headers.get('location')).toBe('/login');
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM email_invites WHERE email = ?').bind(email).first<{ n: number }>()).toEqual({ n: 1 });
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM task_shares WHERE to_user = ?').bind(b.id).first<{ n: number }>()).toEqual({ n: 0 });
  });

  it('herstellen geeft een geschorst account geen sessiecookie', async () => {
    const u = await createUser();
    await env.DB.prepare('UPDATE users SET suspended_at = ? WHERE id = ?').bind(new Date().toISOString(), u.id).run();
    const reset = await resetVia(u.email);
    const res = await callWith(openEnv, reset, { method: 'POST', json: { password: 'nieuw-wachtwoord-1' } });
    expect(res.status).toBe(200);
    expect(sessionOf(res)).toBeUndefined();
  });
});
