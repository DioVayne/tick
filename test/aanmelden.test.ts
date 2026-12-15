import { env } from 'cloudflare:workers';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { callWith, createUser, openEnv, randomIp, untilRateLimited } from './helpers';
import type { Env } from '../src/index';
import { translate } from '../public/i18n.js';
import { MIN_PASSWORD } from '../src/account';

const err = (key: string, vars: Record<string, string | number> = {}) => ({ error: translate('en', key, vars), key, vars });

const html = { accept: 'text/html' };
const signup = (body: unknown, e: Env = openEnv, ip = randomIp()) => callWith(e, '/signup', { method: 'POST', json: body, ip });
const fresh = () => `nieuw-${crypto.randomUUID()}@Ex.test`;

// Resend nabootsen: aanmelden stuurt op de achtergrond een bevestigingsmail.
beforeEach(() => { vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('{"id":"x"}', { status: 200 })); });
afterEach(() => vi.restoreAllMocks());

describe('zonder OPEN_SIGNUP', () => {
  it('geen knop op de inlogpagina en /signup bestaat niet', async () => {
    expect(await (await callWith(env, '/login', html)).text()).not.toContain('href="/signup"');
    expect((await callWith(env, '/signup', html)).status).toBe(404);
    expect((await signup({ name: 'A', email: fresh(), password: 'lang-genoeg-1' }, env)).status).toBe(404);
  });
});

describe('inlogpagina: zichtbare veldnamen (Q-81)', () => {
  it('e-mail en wachtwoord hebben een gekoppeld label; besloten Tick zegt bij wie je toegang vraagt', async () => {
    const page = await (await callWith(env, '/login', { ...html, lang: 'nl' })).text();
    expect(page).toMatch(/<label for="email">E-mailadres<\/label><input type="email" id="email"/);
    expect(page).toMatch(/<label for="pw">Wachtwoord<\/label><input type="password" id="pw"/);
    expect(page).toContain('autocomplete="username"');
    expect(page).toContain('autocomplete="current-password"');
    expect(page).not.toContain('placeholder=');
    expect(page).toContain(translate('nl', 'login.closed_signup'));
    expect(page).toContain(translate('nl', 'login.empty_email_hint')); // de overgang voor een beheerder zonder adres blijft
  });

  it('openbare Tick: Account aanmaken in plaats van de besloten zin; ook de aanmeldpagina heeft labels', async () => {
    const page = await (await callWith(openEnv, '/login', html)).text();
    expect(page).not.toContain(translate('en', 'login.closed_signup'));
    expect(page).toContain('<label for="email">');
    const su = await (await callWith(openEnv, '/signup', html)).text();
    for (const id of ['name', 'email', 'pw']) expect(su).toContain(`<label for="${id}">`);
  });
});

describe('met OPEN_SIGNUP', () => {
  it('welkomstscherm: logo en Account aanmaken', async () => {
    const page = await (await callWith(openEnv, '/login', html)).text();
    expect(page).toContain('href="/signup"');
    expect(page).toContain('/icon.svg');
    expect((await callWith(openEnv, '/icon.svg')).status).toBe(200);
  });

  it('geen beheerdershint op het welkomstscherm (wel op een gewone Tick zonder beheerdersadres)', async () => {
    const hint = translate('en', 'login.empty_email_hint');
    expect(await (await callWith(env, '/login', html)).text()).toContain(hint);
    expect(await (await callWith(openEnv, '/login', html)).text()).not.toContain(hint);
  });

  it('de aanmeldpagina met script en link naar de privacypagina', async () => {
    const res = await callWith(openEnv, '/signup', { ...html, lang: 'nl' });
    expect(res.status).toBe(200);
    const page = await res.text();
    expect(page).toContain('src="/signup.js"');
    expect(page).toContain('href="/privacy"');
    expect((await callWith(openEnv, '/signup.js')).status).toBe(200);
  });

  it('aanmelden maakt een onbevestigd lid en logt in', async () => {
    const email = fresh();
    const res = await signup({ name: ' An ', email: ` ${email} `, password: 'lang-genoeg-1' });
    expect(res.status).toBe(201);
    const cookie = res.headers.get('set-cookie')!.split(';')[0];
    expect(cookie).toMatch(/^tick_session=/);
    const row = await env.DB.prepare('SELECT name, email, role, email_verified_at FROM users WHERE email = ?').bind(email).first();
    expect(row).toEqual({ name: 'An', email, role: 'member', email_verified_at: null });
    const me = await callWith(openEnv, '/api/account', { cookie });
    expect(me.status).toBe(200);
  });

  it('bestaand adres (ook in andere hoofdletters) → 409 en geen tweede account', async () => {
    const u = await createUser();
    const res = await signup({ name: 'B', email: u.email.toUpperCase(), password: 'lang-genoeg-1' });
    expect(res.status).toBe(409);
    expect(await res.json()).toEqual(err('err.email_taken'));
    expect(res.headers.get('set-cookie')).toBeNull();
    const n = await env.DB.prepare('SELECT COUNT(*) AS n FROM users WHERE email = ?').bind(u.email).first<{ n: number }>();
    expect(n!.n).toBe(1);
  });

  it('te kort wachtwoord en ongeldig adres', async () => {
    expect(await (await signup({ name: 'C', email: fresh(), password: 'kort' })).json()).toEqual(err('err.password_short', { min: MIN_PASSWORD }));
    expect(await (await signup({ name: 'C', email: 'geen-adres', password: 'lang-genoeg-1' })).json()).toEqual(err('err.invalid_email'));
  });

  it('geen vaste daggrens: ook na 120 aanmeldingen op één dag (verschillende IP-sleutels) geeft een aanmelding 201', async () => {
    // 120 echte aanmeldingen zijn te traag (elk hasht een wachtwoord): 120 rijen `signup` van vandaag klaarzetten.
    const now = new Date().toISOString();
    await env.DB.batch(Array.from({ length: 120 }, () => env.DB.prepare("INSERT INTO mail_log (id, kind, user_id, sent_at) VALUES (?, 'signup', NULL, ?)").bind(crypto.randomUUID(), now)));
    for (let i = 0; i < 2; i++) expect((await signup({ name: 'D', email: fresh(), password: 'lang-genoeg-1' })).status).toBe(201);
  });

  it('een aanmelding die geen account maakt (bestaand adres) laat geen rij achter', async () => {
    const u = await createUser();
    const count = async () => (await env.DB.prepare("SELECT COUNT(*) AS n FROM mail_log WHERE kind = 'signup'").first<{ n: number }>())!.n;
    const before = await count();
    expect((await signup({ name: 'D', email: u.email, password: 'lang-genoeg-1' })).status).toBe(409);
    expect(await count()).toBe(before);
  });

  it('rem per IP', async () => {
    const ip = randomIp();
    const out = await untilRateLimited(() => signup({ name: 'E', email: 'geen-adres', password: 'x' }, openEnv, ip));
    expect(out.at(-1)!.status).toBe(429);
  });
});
