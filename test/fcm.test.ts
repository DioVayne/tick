import { env } from 'cloudflare:workers';
import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import worker, { type Env } from '../src/index';
import { MAX_FCM_TOKENS, accessToken, clearFcmTokenCache, fcmSetup, parseFcmApps, parseServiceAccount, sendFcm, serviceJwt } from '../src/fcm';
import { loadInstallPrefs, userSettingStmt } from '../src/prefs';
import { failedTexts, notifyUser, pushRound, reminderPayload, runReminders, sendToAll } from '../src/push';
import { ADMIN_ID, BASE, TOKEN, call, createUser, json, randomIp, session } from './helpers';
import { b64url, newPhone, open, registerPhone, unb64url, type Phone } from './telefoon';

// Push naar de native Android-app via Firebase Cloud Messaging (src/fcm.ts). Firebase zelf is nagebootst: fetch is
// vervangen, en het service-account krijgt een sleutelpaar dat de test zelf maakt (er staat nergens een sleutel).

const PROJECT = 'tick-test-project';
const APP = 'com.example.tick.next';
const APPS = { [APP]: '1:1234567890:android:abcdef0123456789' };
const TOKEN_URL = 'https://oauth2.googleapis.com/token';
const SEND_URL = `https://fcm.googleapis.com/v1/projects/${PROJECT}/messages:send`;

let serviceAccount = '';
let servicePublic: CryptoKey;
let fcmEnv: Env;
let phone: Phone;
/** De sleutels van die telefoon, zoals de app ze bij het aanmelden meestuurt. */
let keys: { p256dh: string; auth: string };

beforeAll(async () => {
  phone = await newPhone();
  keys = { p256dh: phone.p256dh, auth: phone.auth };
  const pair = (await crypto.subtle.generateKey(
    { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify'],
  )) as CryptoKeyPair;
  servicePublic = pair.publicKey;
  const der = btoa(String.fromCharCode(...new Uint8Array((await crypto.subtle.exportKey('pkcs8', pair.privateKey)) as ArrayBuffer)));
  const pem = `-----BEGIN PRIVATE KEY-----\n${der.match(/.{1,64}/g)!.join('\n')}\n-----END PRIVATE KEY-----\n`;
  serviceAccount = JSON.stringify({
    type: 'service_account', project_id: PROJECT, private_key_id: 'key-1', private_key: pem,
    client_email: `firebase-adminsdk@${PROJECT}.iam.gserviceaccount.com`, token_uri: TOKEN_URL,
  });
  fcmEnv = { ...env, FCM_PROJECT_ID: PROJECT, FCM_SENDER_ID: '1234567890', FCM_API_KEY: 'test-api-key', FCM_APPS: JSON.stringify(APPS), FCM_PUSH_ACCOUNT: serviceAccount };
});

beforeEach(() => clearFcmTokenCache());

afterEach(async () => {
  vi.restoreAllMocks();
  await env.DB.batch(['fcm_tokens', 'push_subscriptions', 'devices', 'api_keys', 'reminder_sent', 'tasks'].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
  await env.DB.prepare('DELETE FROM user_settings WHERE user_id = ?').bind(ADMIN_ID).run();
});

/** Request naar de Worker met een eigen env; `auth` is een Bearer-sleutel, `cookie` een sessie. */
async function callFcm(e: Env, path: string, o: { method?: string; json?: unknown; auth?: string; cookie?: string } = {}) {
  const headers = new Headers({ 'cf-connecting-ip': randomIp() });
  if (o.cookie) headers.set('cookie', o.cookie);
  else headers.set('authorization', `Bearer ${o.auth ?? TOKEN}`);
  if (o.json !== undefined) headers.set('content-type', 'application/json');
  const ctx = createExecutionContext();
  const res = await worker.fetch(new Request(BASE + path, { method: o.method ?? 'GET', headers, body: o.json === undefined ? undefined : JSON.stringify(o.json) }), e, ctx);
  await waitOnExecutionContext(ctx);
  return res;
}

const token = (name: string) => `fcm-token-${name}-${'x'.repeat(120)}`;
const rows = async () => (await env.DB.prepare('SELECT token, user_id, key_id, app, locale FROM fcm_tokens ORDER BY token').all<{ token: string; user_id: string; key_id: string | null; app: string; locale: string | null }>()).results;
const addToken = (userId: string, name: string, locale: string | null = 'nl', at = new Date().toISOString()) =>
  registerPhone(userId, token(name), phone, { app: APP, locale, at });
/** Wat de telefoon in een bericht aan FCM leest. */
const read = async (message: any) => JSON.parse((await open(phone, message.data.enc)).text);

type Seen = { tokenRequests: string[]; sends: { bearer: string | null; message: any }[]; web: { url: string; headers: Headers; body: ArrayBuffer }[] };

/**
 * Nep-Google en nep-pushdienst. `fcmStatus(token)`: het antwoord van FCM per token (standaard 200); `tokenStatus`:
 * het antwoord op de aanvraag van een toegangstoken.
 */
function fakeGoogle(o: { fcm?: (token: string) => Response | Promise<Response>; tokenStatus?: number; expiresIn?: number } = {}): Seen {
  const seen: Seen = { tokenRequests: [], sends: [], web: [] };
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, init?: any) => {
    const url = String(input);
    if (url === TOKEN_URL) {
      seen.tokenRequests.push(String(init.body));
      if (o.tokenStatus && o.tokenStatus !== 200) return new Response('{"error":"invalid_grant"}', { status: o.tokenStatus });
      return Response.json({ access_token: `access-${seen.tokenRequests.length}`, expires_in: o.expiresIn ?? 3600, token_type: 'Bearer' });
    }
    if (url.startsWith('https://fcm.googleapis.com/')) {
      expect(url).toBe(SEND_URL);
      const message = JSON.parse(String(init.body)).message;
      seen.sends.push({ bearer: new Headers(init.headers).get('authorization'), message });
      return o.fcm ? o.fcm(message.token ?? message.fid) : Response.json({ name: `projects/${PROJECT}/messages/1` });
    }
    seen.web.push({ url, headers: new Headers(init.headers), body: init.body as ArrayBuffer });
    return new Response(null, { status: 201 });
  });
  return seen;
}

/** Het foutantwoord van FCM voor een token dat niet meer bestaat. */
const unregistered = () => Response.json({
  error: { code: 404, message: 'Requested entity was not found.', status: 'NOT_FOUND', details: [{ '@type': 'type.googleapis.com/google.firebase.fcm.v1.FcmError', errorCode: 'UNREGISTERED' }] },
}, { status: 404 });

/** Een webpush-abonnement met echte sleutels, zodat de test de melding kan ontcijferen. */
async function subscribe(userId: string, endpoint: string, locale = 'nl') {
  const pair = (await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits'])) as CryptoKeyPair;
  const publicRaw = new Uint8Array((await crypto.subtle.exportKey('raw', pair.publicKey)) as ArrayBuffer);
  const auth = crypto.getRandomValues(new Uint8Array(16));
  await env.DB.prepare('INSERT INTO push_subscriptions (endpoint,p256dh,auth,user_agent,created_at,locale,user_id) VALUES (?,?,?,?,?,?,?)')
    .bind(endpoint, b64url(publicRaw), b64url(auth), '', new Date().toISOString(), locale, userId).run();
  return { privateKey: pair.privateKey, publicRaw, auth };
}

/** Ontcijfert een web push (Content-Encoding aesgcm) zoals de browser dat doet: wat de service worker te zien krijgt. */
async function readWebPush(sub: Awaited<ReturnType<typeof subscribe>>, sent: Seen['web'][number]): Promise<unknown> {
  const salt = unb64url(sent.headers.get('encryption')!.replace('salt=', ''));
  const senderRaw = unb64url(sent.headers.get('crypto-key')!.replace('dh=', ''));
  const sender = await crypto.subtle.importKey('raw', senderRaw, { name: 'ECDH', namedCurve: 'P-256' }, true, []);
  const shared = await crypto.subtle.deriveBits({ name: 'ECDH', public: sender } as any, sub.privateKey, 256);
  const hkdf = async (ikm: ArrayBuffer, saltBytes: Uint8Array, info: Uint8Array, bytes: number) =>
    crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: saltBytes, info }, await crypto.subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']), bytes * 8);
  const text = (s: string) => new TextEncoder().encode(s);
  const join = (...parts: Uint8Array[]) => {
    const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
    let at = 0;
    for (const p of parts) { out.set(p, at); at += p.length; }
    return out;
  };
  const prk = await hkdf(shared, sub.auth, text('Content-Encoding: auth\0'), 32);
  const context = join(text('P-256\0'), new Uint8Array([0, 65]), sub.publicRaw, new Uint8Array([0, 65]), senderRaw);
  const nonce = await hkdf(prk, salt, join(text('Content-Encoding: nonce\0'), context), 12);
  const cek = await hkdf(prk, salt, join(text('Content-Encoding: aesgcm\0'), context), 16);
  const key = await crypto.subtle.importKey('raw', cek, 'AES-GCM', false, ['decrypt']);
  const plain = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: nonce }, key, sent.body));
  const padding = new DataView(plain.buffer).getUint16(0);
  return JSON.parse(new TextDecoder().decode(plain.slice(2 + padding)));
}

async function vapid(e: Env): Promise<Env> {
  const pair = (await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify'])) as CryptoKeyPair;
  return { ...e, VAPID_PRIVATE_KEY: JSON.stringify(await crypto.subtle.exportKey('jwk', pair.privateKey)) };
}

const task = { id: 'taak-1', title: 'Planten water geven', description: 'Ook de varen', remind_at: '2026-12-01T08:00:00.000Z', repeat_at: '2026-12-01T08:00:00.000Z' };

describe('FCM: instellingen', () => {
  it('zonder instellingen bestaat fcm niet: geen veld in /api/config, geen route, niets gelezen of verstuurd', async () => {
    expect(fcmSetup(env)).toBeNull();
    const config = await json<any>(await call('/api/config'));
    expect(config).not.toHaveProperty('fcm');
    expect(config.vapidPublicKey).toBe(env.VAPID_PUBLIC_KEY); // de rest van het antwoord is er gewoon
    expect((await call('/api/push/fcm', { method: 'POST', json: { token: token('a'), app: APP, ...keys } })).status).toBe(404);
    // Een token dat er nog staat (FCM later uitgezet) telt niet mee en krijgt niets.
    await addToken(ADMIN_ID, 'oud');
    const seen = fakeGoogle();
    expect(await sendToAll(env, ADMIN_ID, (l) => reminderPayload(task, l), 'nl')).toEqual({ ok: 0, total: 0 });
    expect(seen.tokenRequests).toHaveLength(0);
    expect(seen.sends).toHaveLength(0);
    // Afmelden mag altijd.
    expect((await call('/api/push/fcm', { method: 'DELETE', json: { token: token('oud') } })).status).toBe(200);
    expect(await rows()).toEqual([]);
  });

  it('met alle vijf instellingen geeft /api/config wat de app nodig heeft, en nooit het service-account', async () => {
    const res = await callFcm(fcmEnv, '/api/config');
    const body = await res.text();
    expect(JSON.parse(body).fcm).toEqual({ enc: 1, projectId: PROJECT, senderId: '1234567890', apiKey: 'test-api-key', apps: APPS });
    expect(body).not.toContain('PRIVATE KEY');
    expect(body).not.toContain('client_email');
  });

  it('zolang er één ontbreekt of niet klopt, staat alles uit', async () => {
    for (const broken of [
      { FCM_PROJECT_ID: '' }, { FCM_SENDER_ID: undefined }, { FCM_API_KEY: ' ' }, { FCM_APPS: '' }, { FCM_APPS: '{"geen package":"1:2:android:3"}' },
      { FCM_APPS: 'geen json' }, { FCM_PUSH_ACCOUNT: undefined }, { FCM_PUSH_ACCOUNT: '{"client_email":"x@example.com"}' }, { FCM_PUSH_ACCOUNT: 'kapot' },
    ] as Partial<Env>[]) {
      const e = { ...fcmEnv, ...broken };
      expect(fcmSetup(e), JSON.stringify(Object.keys(broken))).toBeNull();
      expect(await json<any>(await callFcm(e, '/api/config'))).not.toHaveProperty('fcm');
    }
  });

  it('FCM_APPS mag JSON-tekst of een object zijn; alleen geldige packages tellen', () => {
    expect(parseFcmApps(JSON.stringify(APPS))).toEqual(APPS);
    expect(parseFcmApps(APPS)).toEqual(APPS);
    expect(parseFcmApps({ ...APPS, 'nopackage': '1:2:android:3', 'a.b': '', 'c.d': 5 })).toEqual(APPS);
    expect(parseFcmApps('[]')).toBeNull();
    expect(parseFcmApps(undefined)).toBeNull();
  });

  it('het service-account: met BOM en regeleinden van Windows, en zonder token_uri het adres van Google', () => {
    const a = JSON.parse(serviceAccount);
    delete a.token_uri;
    const parsed = parseServiceAccount(`\uFEFF${JSON.stringify(a)}\r\n`)!;
    expect(parsed.clientEmail).toBe(a.client_email);
    expect(parsed.tokenUri).toBe(TOKEN_URL);
    expect(parseServiceAccount(JSON.stringify({ ...a, token_uri: 'http://onveilig.example/token' }))!.tokenUri).toBe(TOKEN_URL);
    expect(parseServiceAccount('[]')).toBeNull();
  });
});

describe('FCM: token melden en afmelden', () => {
  it('met een sleutel: het token hoort bij de persoon en bij die sleutel, met de taal', async () => {
    const cookie = await session();
    const key = await json<any>(await call('/api/keys', { auth: null, headers: { cookie }, method: 'POST', json: { name: 'Telefoon', kind: 'full' } }));
    const res = await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', auth: key.key, json: { token: token('a'), app: APP, ...keys, locale: 'nl' } });
    expect(res.status).toBe(200);
    expect(await rows()).toEqual([{ token: token('a'), user_id: ADMIN_ID, key_id: key.id, app: APP, locale: 'nl' }]);
  });

  it('met een sessie kan het ook (zonder sleutel), en het inbox-token mag het niet', async () => {
    const u = await createUser({ name: 'Sam' });
    expect((await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', cookie: u.cookie, json: { token: token('s'), app: APP, ...keys } })).status).toBe(200);
    expect(await rows()).toEqual([{ token: token('s'), user_id: u.id, key_id: null, app: APP, locale: null }]);
    expect((await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', auth: 'test-inbox-token', json: { token: token('i'), app: APP } })).status).toBe(403);
    expect((await worker.fetch(new Request(`${BASE}/api/push/fcm`, { method: 'POST', body: '{}' }), fcmEnv, createExecutionContext())).status).toBe(401);
  });

  it('weigert een ongeldig token en een app die niet bij dit Firebase-project hoort', async () => {
    const post = (body: unknown) => callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', json: body });
    for (const body of [{ app: APP }, { token: 'kort', app: APP }, { token: `met spatie ${'x'.repeat(40)}`, app: APP }, { token: 'x'.repeat(5000), app: APP },
      { token: token('a') }, { token: token('a'), app: 'com.example.other' }, { token: 5, app: APP }]) {
      const res = await post(body);
      expect(res.status, JSON.stringify(body).slice(0, 60)).toBe(400);
      expect((await json<any>(res)).key).toBe('err.invalid_fcm_token');
    }
    expect((await post([])).status).toBe(400);
    expect(await rows()).toEqual([]);
  });

  it('een nieuw token van dezelfde sleutel vervangt het vorige; opnieuw hetzelfde melden verandert niets', async () => {
    const cookie = await session();
    const key = await json<any>(await call('/api/keys', { auth: null, headers: { cookie }, method: 'POST', json: { name: 'Telefoon', kind: 'full' } }));
    const post = (name: string, locale?: string) => callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', auth: key.key, json: { token: token(name), app: APP, ...keys, locale } });
    await post('eerste', 'nl');
    const at = () => env.DB.prepare('SELECT created_at FROM fcm_tokens WHERE token = ?').bind(token('eerste')).first<{ created_at: string }>();
    const first = (await at())!.created_at;
    await new Promise((r) => setTimeout(r, 5));
    await post('eerste', 'nl');
    await post('eerste'); // zonder taal: de bewaarde taal blijft
    expect((await at())!.created_at).toBe(first);
    expect((await rows()).map((r) => [r.token, r.locale])).toEqual([[token('eerste'), 'nl']]);
    await post('eerste', 'en');
    expect((await rows())[0].locale).toBe('en');
    await post('tweede', 'en');
    expect((await rows()).map((r) => r.token)).toEqual([token('tweede')]);
  });

  it('API_TOKEN kan op meer telefoons staan: daar blijven de tokens naast elkaar, tot de grens per persoon', async () => {
    const post = (name: string) => callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', json: { token: token(name), app: APP, ...keys } });
    await post('a');
    await post('b');
    expect((await rows()).map((r) => [r.token, r.key_id])).toEqual([[token('a'), 'env-api'], [token('b'), 'env-api']]);
    // Tien tokens van over een jaar (ten opzichte van de echte klok, geen vast jaar: dat werd vanzelf verleden tijd).
    const later = Date.now() + 365 * 86_400_000;
    for (let i = 0; i < MAX_FCM_TOKENS; i++) await addToken(ADMIN_ID, `vol-${String(i).padStart(2, '0')}`, 'nl', new Date(later + i * 1000).toISOString());
    await post('c'); // schrijft niets nieuws weg dat ouder is dan de tien van later, en ruimt de oudste op
    const left = await rows();
    expect(left).toHaveLength(MAX_FCM_TOKENS);
    expect(left.map((r) => r.token)).not.toContain(token('a'));
  });

  it('het soort adres: een installatie-ID (fid) of een registratietoken; zonder soort een token', async () => {
    const kinds = async () => (await env.DB.prepare('SELECT token, kind FROM fcm_tokens ORDER BY token').all<{ token: string; kind: string }>()).results.map((r) => [r.token, r.kind]);
    const post = (body: Record<string, unknown>) => callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', json: { app: APP, ...keys, ...body } });
    const fid = 'dGhpc0lzQW5JbnN0YWxsSWQ'; // 22 tekens, zoals een installatie-ID van Firebase
    expect((await post({ token: fid, kind: 'fid' })).status).toBe(200);
    expect((await post({ token: token('oud') })).status).toBe(200);
    expect((await post({ token: token('ook'), kind: 'token' })).status).toBe(200);
    expect(await kinds()).toEqual([[fid, 'fid'], [token('ook'), 'token'], [token('oud'), 'token']]);
    for (const kind of ['FID', 'apns', '', 5, null]) {
      const res = await post({ token: token('fout'), kind });
      expect(res.status, String(kind)).toBe(400);
      expect((await json<any>(res)).key).toBe('err.invalid_fcm_token');
    }
    // Hetzelfde adres met een ander soort wordt bijgewerkt; nog eens hetzelfde schrijft niets.
    const at = () => env.DB.prepare('SELECT created_at FROM fcm_tokens WHERE token = ?').bind(token('oud')).first<{ created_at: string }>();
    const first = (await at())!.created_at;
    await new Promise((r) => setTimeout(r, 5));
    await post({ token: token('oud') });
    expect((await at())!.created_at).toBe(first);
    await post({ token: token('oud'), kind: 'fid' });
    expect((await at())!.created_at).not.toBe(first);
    expect(await kinds()).toContainEqual([token('oud'), 'fid']);
  });

  it('een token verhuist mee naar wie het als laatste meldt (één telefoon, één account)', async () => {
    const sam = await createUser({ name: 'Sam' });
    const alex = await createUser({ name: 'Alex' });
    await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', cookie: sam.cookie, json: { token: token('t'), app: APP, ...keys } });
    await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', cookie: alex.cookie, json: { token: token('t'), app: APP, ...keys } });
    expect((await rows()).map((r) => r.user_id)).toEqual([alex.id]);
  });

  it('afmelden haalt alleen je eigen token weg', async () => {
    const sam = await createUser({ name: 'Sam' });
    const alex = await createUser({ name: 'Alex' });
    await addToken(sam.id, 'sam');
    await addToken(alex.id, 'alex');
    expect((await callFcm(fcmEnv, '/api/push/fcm', { method: 'DELETE', cookie: sam.cookie, json: { token: token('alex') } })).status).toBe(200);
    expect(await rows()).toHaveLength(2);
    expect((await callFcm(fcmEnv, '/api/push/fcm', { method: 'DELETE', cookie: sam.cookie, json: { token: token('sam') } })).status).toBe(200);
    expect((await rows()).map((r) => r.user_id)).toEqual([alex.id]);
    expect((await callFcm(fcmEnv, '/api/push/fcm', { method: 'DELETE', cookie: sam.cookie, json: {} })).status).toBe(400);
  });

  it('een ingetrokken sleutel verliest zijn token: verwijderen, opnieuw koppelen en API_TOKEN uitzetten', async () => {
    const cookie = await session();
    const make = async (name: string) => json<any>(await call('/api/keys', { auth: null, headers: { cookie }, method: 'POST', json: { name, kind: 'full' } }));
    const [a, b] = [await make('A'), await make('B')];
    await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', auth: a.key, json: { token: token('a'), app: APP, ...keys } });
    await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', auth: b.key, json: { token: token('b'), app: APP, ...keys } });
    await callFcm(fcmEnv, '/api/push/fcm', { method: 'POST', json: { token: token('env'), app: APP, ...keys } });
    expect(await rows()).toHaveLength(3);
    // 1. De sleutel verwijderen in Instellingen.
    expect((await call(`/api/keys/${a.id}`, { auth: null, headers: { cookie }, method: 'DELETE' })).status).toBe(200);
    expect((await rows()).map((r) => r.token)).toEqual([token('b'), token('env')]);
    // 2. Opnieuw koppelen met de oude sleutel erbij: de oude sleutel en zijn token vervallen.
    const { code } = await json<any>(await call('/api/pair', { auth: null, headers: { cookie }, method: 'POST' }));
    const redeemed = await call('/api/pair/redeem', { auth: null, method: 'POST', json: { code, name: 'B opnieuw', old_key: b.key } });
    expect(redeemed.status).toBe(201);
    expect((await rows()).map((r) => r.token)).toEqual([token('env')]);
    // 3. API_TOKEN uitzetten.
    expect((await call('/api/keys/env-api', { auth: null, headers: { cookie }, method: 'PATCH', json: { off: true } })).status).toBe(200);
    expect(await rows()).toEqual([]);
    await call('/api/keys/env-api', { auth: null, headers: { cookie }, method: 'PATCH', json: { off: false } });
  });

  it('een verwijderd account neemt zijn tokens mee', async () => {
    const sam = await createUser({ name: 'Sam' });
    await addToken(sam.id, 'sam');
    await addToken(ADMIN_ID, 'beheer');
    const res = await call('/api/account/delete', { auth: null, headers: { cookie: sam.cookie, 'cf-connecting-ip': randomIp() }, method: 'POST', json: { password: sam.password } });
    expect(res.status).toBe(200);
    expect((await rows()).map((r) => r.user_id)).toEqual([ADMIN_ID]);
  });
});

describe('FCM: versturen', () => {
  it('het token krijgt precies wat de web push krijgt, als data-bericht met hoge prioriteit', async () => {
    const e = await vapid(fcmEnv);
    const sub = await subscribe(ADMIN_ID, 'https://push.invalid/browser', 'nl');
    await addToken(ADMIN_ID, 'telefoon', 'nl');
    const seen = fakeGoogle();
    const r = await sendToAll(e, ADMIN_ID, (locale) => reminderPayload(task, locale), 'en');
    expect(r).toEqual({ ok: 2, total: 2 });
    expect(seen.web).toHaveLength(1);
    expect(seen.sends).toHaveLength(1);
    const { message, bearer } = seen.sends[0];
    expect(bearer).toBe('Bearer access-1');
    expect(message.token).toBe(token('telefoon'));
    expect(message.android).toEqual({ priority: 'HIGH', ttl: '3600s' });
    expect(message).not.toHaveProperty('notification'); // alleen data: de app bouwt de melding zelf
    expect(Object.keys(message.data)).toEqual(['enc']);
    const native = await read(message);
    const web = await readWebPush(sub, seen.web[0]);
    expect(native).toEqual(web);
    expect(native).toEqual({ ...reminderPayload(task, 'nl'), failed: failedTexts('nl'), to: ADMIN_ID });
    expect(native).toMatchObject({ taskId: 'taak-1', check: true, remindAt: task.remind_at, occurrence: task.repeat_at, actions: [{ action: 'done', title: 'Klaar' }, { action: 'snooze', title: 'Over 1 uur' }] });
  });

  it('een installatie-ID gaat in het veld fid, een registratietoken in token; een afgemeld ID wordt gewist', async () => {
    const fid = 'dGhpc0lzQW5JbnN0YWxsSWQ';
    await registerPhone(ADMIN_ID, fid, phone, { app: APP, kind: 'fid' });
    await addToken(ADMIN_ID, 'oud', 'nl', '2020-01-01T00:00:00.000Z');
    let seen = fakeGoogle();
    expect(await sendToAll(fcmEnv, ADMIN_ID, (locale) => reminderPayload(task, locale), 'nl')).toEqual({ ok: 2, total: 2 });
    const byFid = seen.sends.find((s) => s.message.fid)!.message;
    const byToken = seen.sends.find((s) => s.message.token)!.message;
    expect(byFid.fid).toBe(fid);
    expect(byFid).not.toHaveProperty('token');
    expect(byToken.token).toBe(token('oud'));
    expect(byToken).not.toHaveProperty('fid');
    expect(await read(byFid)).toEqual(await read(byToken));
    expect(byFid.data.enc).not.toBe(byToken.data.enc);
    expect(byFid.android).toEqual({ priority: 'HIGH', ttl: '3600s' });

    vi.restoreAllMocks();
    seen = fakeGoogle({ fcm: (address) => (address === fid ? unregistered() : Response.json({ name: 'ok' })) });
    expect(await sendToAll(fcmEnv, ADMIN_ID, (locale) => reminderPayload(task, locale), 'nl')).toEqual({ ok: 1, total: 2 });
    expect((await rows()).map((r) => r.token)).toEqual([token('oud')]);
    vi.restoreAllMocks();
    seen = fakeGoogle();
    await sendFcm(fcmSetup(fcmEnv)!, { token: token('a'), kind: 'token', ...keys }, {}, 60);
    await sendFcm(fcmSetup(fcmEnv)!, { token: fid, kind: 'fid', ...keys }, {}, 60);
    expect(seen.sends.map((s) => Object.keys(s.message)[0])).toEqual(['token', 'fid']);
  });

  it('elk token in zijn eigen taal, zonder taal de standaardtaal; ttl uit de opties', async () => {
    await addToken(ADMIN_ID, 'nl', 'nl');
    await addToken(ADMIN_ID, 'en', 'en');
    await addToken(ADMIN_ID, 'geen', null);
    const seen = fakeGoogle();
    const r = await sendToAll(fcmEnv, ADMIN_ID, (locale) => reminderPayload(task, locale), 'nl', { ttl: 120 });
    expect(r).toEqual({ ok: 3, total: 3 });
    const done = Object.fromEntries(await Promise.all(seen.sends.map(async (s) => [s.message.token, (await read(s.message)).actions[0].title])));
    expect(done).toEqual({ [token('nl')]: 'Klaar', [token('en')]: 'Done', [token('geen')]: 'Klaar' });
    expect(seen.sends.every((s) => s.message.android.ttl === '120s')).toBe(true);
    expect(seen.tokenRequests).toHaveLength(1); // drie berichten tegelijk, één toegangstoken
  });

  it('alleen een native token telt als bereikbaar: geen fallback-webhook, en de testmelding komt aan', async () => {
    await addToken(ADMIN_ID, 'telefoon');
    await userSettingStmt(env.DB, ADMIN_ID, 'fallback_webhook', 'https://hook.invalid/x').run();
    const seen = fakeGoogle();
    expect(await notifyUser(fcmEnv, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl')).toBe('ok');
    expect(seen.web).toHaveLength(0); // niets naar de webhook
    const res = await callFcm(fcmEnv, '/api/push/test', { method: 'POST' });
    expect(await json(res)).toEqual({ ok: 1, total: 1 });
    expect(await read(seen.sends.at(-1)!.message)).toEqual({ title: 'Tick', body: 'Testmelding: push werkt.', url: '/', to: ADMIN_ID });
  });

  it('een token dat FCM niet meer kent, wordt gewist; een andere fout laat het staan', async () => {
    await addToken(ADMIN_ID, 'weg');
    await addToken(ADMIN_ID, 'storing');
    await addToken(ADMIN_ID, 'goed');
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    fakeGoogle({ fcm: (t) => (t === token('weg') ? unregistered() : t === token('storing') ? new Response('{"error":{"status":"UNAVAILABLE"}}', { status: 503 }) : Response.json({ name: 'ok' })) });
    expect(await sendToAll(fcmEnv, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl')).toEqual({ ok: 1, total: 3 });
    expect((await rows()).map((r) => r.token)).toEqual([token('goed'), token('storing')]);
  });

  it('een token van een ander Firebase-project (SENDER_ID_MISMATCH) gaat ook weg', async () => {
    await addToken(ADMIN_ID, 'ander');
    fakeGoogle({ fcm: () => Response.json({ error: { status: 'PERMISSION_DENIED', details: [{ errorCode: 'SENDER_ID_MISMATCH' }] } }, { status: 403 }) });
    expect(await sendToAll(fcmEnv, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl')).toEqual({ ok: 0, total: 1 });
    expect(await rows()).toEqual([]);
  });

  it('pushRound leest de tokens één keer per ronde en slaat een gewist token daarna over', async () => {
    await addToken(ADMIN_ID, 'weg');
    await addToken(ADMIN_ID, 'goed');
    const seen = fakeGoogle({ fcm: (t) => (t === token('weg') ? unregistered() : Response.json({ name: 'ok' })) });
    const select = vi.spyOn(env.DB, 'prepare');
    const send = pushRound();
    const make = () => ({ title: 'Tick', body: 'x' });
    expect(await send(fcmEnv, ADMIN_ID, make, 'nl')).toEqual({ ok: 1, total: 2 });
    expect(await send(fcmEnv, ADMIN_ID, make, 'nl')).toEqual({ ok: 1, total: 1 });
    expect(select.mock.calls.filter((c) => String(c[0]).includes('FROM fcm_tokens WHERE user_id'))).toHaveLength(1);
    expect(seen.sends.map((s) => s.message.token).sort()).toEqual([token('goed'), token('goed'), token('weg')].sort());
  });

  it('een storing bij Google breekt de web push niet, en ook de cron niet', async () => {
    const e = await vapid(fcmEnv);
    await subscribe(ADMIN_ID, 'https://push.invalid/browser');
    await addToken(ADMIN_ID, 'telefoon');
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    // 1. Geen toegangstoken te krijgen.
    let seen = fakeGoogle({ tokenStatus: 500 });
    expect(await sendToAll(e, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl')).toEqual({ ok: 1, total: 2 });
    expect(seen.web).toHaveLength(1);
    expect(seen.sends).toHaveLength(0);
    // Een minuut lang geen nieuwe aanvraag: anders één mislukte aanvraag per melding.
    await sendToAll(e, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl');
    expect(seen.tokenRequests).toHaveLength(1);
    // 2. FCM zelf is onbereikbaar.
    vi.restoreAllMocks();
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    clearFcmTokenCache();
    seen = fakeGoogle({ fcm: () => { throw new Error('netwerk weg'); } });
    expect(await sendToAll(e, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl')).toEqual({ ok: 1, total: 2 });
    expect(await rows()).toHaveLength(1); // het token blijft staan
    // 3. Het service-account heeft een sleutel die geen sleutel is.
    vi.restoreAllMocks();
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    clearFcmTokenCache();
    seen = fakeGoogle();
    const broken = { ...e, FCM_PUSH_ACCOUNT: JSON.stringify({ ...JSON.parse(serviceAccount), private_key: '-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n' }) };
    expect(await sendToAll(broken, ADMIN_ID, () => ({ title: 'Tick', body: 'x' }), 'nl')).toEqual({ ok: 1, total: 2 });
    expect(seen.web).toHaveLength(1);
  });

  it('runReminders: iemand met alleen de native app krijgt de herinnering en de taak telt als gemeld', async () => {
    await addToken(ADMIN_ID, 'telefoon');
    await userSettingStmt(env.DB, ADMIN_ID, 'fallback_webhook', 'https://hook.invalid/x').run();
    const past = new Date(Date.now() - 60_000).toISOString();
    const created = await json<any>(await call('/api/tasks', { method: 'POST', json: { title: 'Vuilnis buiten', remind_at: past } }));
    const seen = fakeGoogle();
    await runReminders(fcmEnv, await loadInstallPrefs(fcmEnv));
    expect(seen.sends).toHaveLength(1);
    const payload = await read(seen.sends[0].message);
    expect(payload).toMatchObject({ title: 'Vuilnis buiten', taskId: created.id, check: true, remindAt: past, to: ADMIN_ID });
    expect(seen.web).toHaveLength(0); // de fallback-webhook is niet nodig: er is een adres en het kwam aan
    const row = await env.DB.prepare('SELECT notified FROM tasks WHERE id = ?').bind(created.id).first<{ notified: number }>();
    expect(row!.notified).toBe(1);
    // De volgende ronde stuurt niets meer.
    await runReminders(fcmEnv, await loadInstallPrefs(fcmEnv));
    expect(seen.sends).toHaveLength(1);
  });
});

describe('FCM: toegangstoken van het service-account', () => {
  it('het verzoek is een geldig ondertekende JWT (RS256) voor FCM, een uur geldig', async () => {
    const account = fcmSetup(fcmEnv)!.account;
    const now = Date.parse('2026-12-01T10:00:00.000Z');
    const [head, claims, signature] = (await serviceJwt(account, now)).split('.');
    expect(JSON.parse(new TextDecoder().decode(unb64url(head)))).toEqual({ alg: 'RS256', typ: 'JWT', kid: 'key-1' });
    expect(JSON.parse(new TextDecoder().decode(unb64url(claims)))).toEqual({
      iss: `firebase-adminsdk@${PROJECT}.iam.gserviceaccount.com`, scope: 'https://www.googleapis.com/auth/firebase.messaging',
      aud: TOKEN_URL, iat: now / 1000, exp: now / 1000 + 3600,
    });
    expect(await crypto.subtle.verify('RSASSA-PKCS1-v1_5', servicePublic, unb64url(signature), new TextEncoder().encode(`${head}.${claims}`))).toBe(true);
  });

  it('de aanvraag bij Google draagt die JWT, en het antwoord wordt het Bearer-token van de melding', async () => {
    const seen = fakeGoogle();
    expect(await sendFcm(fcmSetup(fcmEnv)!, { token: token('a'), kind: 'token', ...keys }, { title: 'x' }, 60)).toBe('ok');
    const form = new URLSearchParams(seen.tokenRequests[0]);
    expect(form.get('grant_type')).toBe('urn:ietf:params:oauth:grant-type:jwt-bearer');
    const [head, claims, signature] = form.get('assertion')!.split('.');
    expect(await crypto.subtle.verify('RSASSA-PKCS1-v1_5', servicePublic, unb64url(signature), new TextEncoder().encode(`${head}.${claims}`))).toBe(true);
    expect(seen.sends[0].bearer).toBe('Bearer access-1');
  });

  it('het toegangstoken wordt bewaard tot vlak voor het verloopt; daarna komt er een nieuw', async () => {
    const setup = fcmSetup(fcmEnv)!;
    const seen = fakeGoogle({ expiresIn: 3600 });
    const start = Date.now();
    const clock = vi.spyOn(Date, 'now').mockReturnValue(start);
    for (let i = 0; i < 5; i++) expect(await sendFcm(setup, { token: token('a'), kind: 'token', ...keys }, { n: i }, 60)).toBe('ok');
    expect(seen.tokenRequests).toHaveLength(1);
    clock.mockReturnValue(start + 54 * 60_000); // nog 6 minuten geldig
    await sendFcm(setup, { token: token('a'), kind: 'token', ...keys }, {}, 60);
    expect(seen.tokenRequests).toHaveLength(1);
    clock.mockReturnValue(start + 56 * 60_000); // binnen de marge van 5 minuten: vernieuwen
    await sendFcm(setup, { token: token('a'), kind: 'token', ...keys }, {}, 60);
    expect(seen.tokenRequests).toHaveLength(2);
    expect(seen.sends.at(-1)!.bearer).toBe('Bearer access-2');
  });

  it('wie tegelijk vraagt, wacht op dezelfde aanvraag', async () => {
    const seen = fakeGoogle();
    const account = fcmSetup(fcmEnv)!.account;
    const all = await Promise.all(Array.from({ length: 8 }, () => accessToken(account)));
    expect(new Set(all)).toEqual(new Set(['access-1']));
    expect(seen.tokenRequests).toHaveLength(1);
  });

  it('een geweigerd toegangstoken (401) wordt vergeten, zodat de volgende melding een nieuw vraagt', async () => {
    const setup = fcmSetup(fcmEnv)!;
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    let refuse = true;
    const seen = fakeGoogle({ fcm: () => (refuse ? new Response('{"error":{"status":"UNAUTHENTICATED"}}', { status: 401 }) : Response.json({ name: 'ok' })) });
    expect(await sendFcm(setup, { token: token('a'), kind: 'token', ...keys }, {}, 60)).toBe('failed');
    refuse = false;
    expect(await sendFcm(setup, { token: token('a'), kind: 'token', ...keys }, {}, 60)).toBe('ok');
    expect(seen.tokenRequests).toHaveLength(2);
  });
});
