import { env } from 'cloudflare:workers';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Env } from '../src/index';
import { clearFcmTokenCache, fcmSetup, sendFcm } from '../src/fcm';
import { MAX_JSON_BYTES, fitPayload, pad, seal, sealWith, toB64url } from '../src/fcmseal';
import { notifyClashes } from '../src/clash';
import { runOverdue } from '../src/overdue';
import { loadInstallPrefs, userSettingStmt } from '../src/prefs';
import { notifyUser, runReminders, sendToAll } from '../src/push';
import { testOwner } from '../src/telegram';
import { ADMIN_ID, callWith, createUser, json } from './helpers';
import { b64url, newPhone, open, pairOf, registerPhone, unb64url, type Phone } from './telefoon';
import shared from './fixtures/fcm-sealed.json';
import fromServer from './fixtures/fcm-sealed-server.json';

// Q-123: Google bezorgt de meldingen van de native app maar kan ze niet lezen (src/fcmseal.ts, src/fcm.ts).

const utf8 = (s: string) => new TextEncoder().encode(s);
const APP = 'com.example.tick.next';
const FCM_MAX = 4096;
let fcmEnv: Env;

beforeAll(async () => {
  const pair = (await crypto.subtle.generateKey(
    { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify'])) as CryptoKeyPair;
  const der = btoa(String.fromCharCode(...new Uint8Array((await crypto.subtle.exportKey('pkcs8', pair.privateKey)) as ArrayBuffer)));
  fcmEnv = {
    ...env, FCM_PROJECT_ID: 'p', FCM_SENDER_ID: '1', FCM_API_KEY: 'k', FCM_APPS: JSON.stringify({ [APP]: '1:1:android:a' }),
    FCM_PUSH_ACCOUNT: JSON.stringify({ client_email: 'a@example.test', private_key: `-----BEGIN PRIVATE KEY-----\n${der}\n-----END PRIVATE KEY-----\n` }),
  };
});
beforeEach(() => clearFcmTokenCache());
afterEach(async () => {
  vi.restoreAllMocks();
  await env.DB.batch(['fcm_tokens', 'reminder_sent', 'tasks'].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
});

type Sent = { url: string; raw: string; headers: string };
/** Alles wat de Worker naar buiten stuurt; naar Google gaan alleen het toegangstoken en de berichten. */
function outside(): { sent: Sent[]; messages: () => any[] } {
  const sent: Sent[] = [];
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, init?: any) => {
    const url = String(input);
    sent.push({ url, raw: String(init?.body), headers: JSON.stringify([...new Headers(init?.headers)]) });
    return Response.json(url.startsWith('https://oauth2.') ? { access_token: 'toegang', expires_in: 3600 } : { name: 'ok' });
  });
  return { sent, messages: () => sent.filter((s) => s.url.startsWith('https://fcm.')).map((s) => JSON.parse(s.raw).message) };
}

describe('versleutelen: de voorbeelden', () => {
  it('RFC 8291 bijlage A: byte voor byte hetzelfde bericht', async () => {
    const v = shared.rfc8291;
    const body = await sealWith({ p256dh: v.uaPub, auth: v.auth }, new Uint8Array([...utf8(v.text), 2]), await pairOf(b64url(unb64url(v.body).slice(21, 86)), v.asPriv), unb64url(v.salt));
    expect(toB64url(body)).toBe(v.body);
  });

  it('het gedeelde Tick-bericht van server en app: byte voor byte hetzelfde, en leesbaar voor de telefoon', async () => {
    const v = shared.tick;
    const sender = b64url(unb64url(v.data.enc).slice(21, 86));
    const body = await sealWith(v, pad(utf8(v.json)), await pairOf(sender, v.asPriv), unb64url(v.salt));
    expect(toB64url(body)).toBe(v.data.enc);
    const phone = { p256dh: v.p256dh, auth: v.auth, privateKey: (await pairOf(v.p256dh, v.uaPriv)).privateKey };
    expect(await open(phone, v.data.enc)).toMatchObject({ text: v.json, padded: v.padded });
  });

  it('het bericht dat de server zelf maakte (de grootste maat, ingekort) opent met de sleutel uit het voorbeeld', async () => {
    const v = fromServer;
    const phone = { p256dh: v.p256dh, auth: v.auth, privateKey: (await pairOf(v.p256dh, v.uaPriv)).privateKey };
    expect(await open(phone, v.data.enc)).toMatchObject({ text: v.json, padded: 2967 });
    expect(JSON.stringify(fitPayload(v.input))).toBe(v.json);
  });
});

describe('versleutelen: elk bericht', () => {
  it('een vers sleutelpaar en salt per bericht, ook met dezelfde inhoud', async () => {
    const phone = await newPhone();
    const all = await Promise.all(Array.from({ length: 5 }, async () => open(phone, await seal(phone, { title: 'x', body: '' }))));
    expect(new Set(all.map((m) => m.salt)).size).toBe(5);
    expect(new Set(all.map((m) => m.sender)).size).toBe(5);
    await expect(open(await newPhone(), await seal(phone, { title: 'x' }))).rejects.toThrow(); // een andere telefoon leest niets
  });

  it('de lengte gaat in stappen van 512, en de grootste past precies in FCM', async () => {
    const phone = await newPhone();
    const withSize = (n: number) => ({ title: 'a'.repeat(n - JSON.stringify({ title: '' }).length) });
    for (const [size, padded] of [[20, 512], [511, 512], [512, 1024], [2559, 2560], [2560, 2967], [MAX_JSON_BYTES, 2967]]) {
      const enc = await seal(phone, withSize(size));
      expect((await open(phone, enc)).padded, String(size)).toBe(padded);
      expect('enc'.length + enc.length).toBeLessThanOrEqual(FCM_MAX);
    }
    expect(MAX_JSON_BYTES).toBe(2966);
  });

  it('te lang: eerst body korter, dan title, op hele tekens; de rest blijft heel', async () => {
    const rest = { url: '/?task=1', taskId: '1', tag: 't', check: true, to: 'u', actions: [{ action: 'done', title: 'Klaar' }] };
    const size = (p: object) => utf8(JSON.stringify(p)).length;
    const short = { title: 'Kort', body: 'Ook kort', ...rest };
    expect(fitPayload(short)).toBe(short);
    const a = fitPayload({ title: 'Titel', body: '🌱"\n'.repeat(2000), ...rest });
    expect(a).toMatchObject({ title: 'Titel', ...rest });
    expect(a.body).toMatch(/^(🌱"\n)+(🌱"?)?…$/u);
    expect(size(a)).toBeLessThanOrEqual(MAX_JSON_BYTES);
    expect(size(a)).toBeGreaterThan(MAX_JSON_BYTES - 12); // niet korter dan nodig
    const b = fitPayload({ title: '👨‍👩‍👧é'.repeat(1000), body: 'lang'.repeat(1000), ...rest });
    expect(b).toMatchObject({ body: '', ...rest });
    expect(b.title.endsWith('…')).toBe(true);
    expect(size(b)).toBeLessThanOrEqual(MAX_JSON_BYTES);
    const phone = await newPhone();
    expect(JSON.parse((await open(phone, await seal(phone, { title: '\u0001'.repeat(500), body: '\ud800'.repeat(140) }))).text).title).toHaveLength(491); // 490 tekens van 6 bytes, en …
  });

  it('kan het niet versleuteld, dan gaat er niets uit, en het logboek noemt geen sleutel of tekst', async () => {
    const good = await newPhone();
    const { sent } = outside();
    const logs = (['log', 'warn', 'error', 'info', 'debug'] as const).map((m) => vi.spyOn(console, m).mockImplementation(() => {}));
    const setup = fcmSetup(fcmEnv)!;
    const offCurve = b64url(new Uint8Array([4, ...new Uint8Array(64).fill(7)]));
    for (const keys of [{ p256dh: offCurve, auth: good.auth }, { p256dh: good.p256dh, auth: 'kort' }, { p256dh: '', auth: '' }, { p256dh: null, auth: null }] as Phone[]) {
      expect(await sendFcm(setup, { token: 'x'.repeat(30), kind: 'fid', ...keys }, { title: 'GEHEIM' }, 60)).toBe('failed');
    }
    // Zelfs met de andere velden te groot om in te korten: niets leesbaars, geen fout naar boven.
    expect(await sendFcm(setup, { token: 'x'.repeat(30), kind: 'fid', ...good }, { title: 'GEHEIM', url: 'u'.repeat(5000) }, 60)).toBe('failed');
    expect(sent).toEqual([]);
    const said = JSON.stringify(logs.flatMap((l) => l.mock.calls));
    expect(said).toContain('versleutelen mislukt');
    for (const secret of ['GEHEIM', offCurve, good.p256dh, good.auth]) expect(said).not.toContain(secret);
  });
});

describe('aanmelden met sleutel', () => {
  const token = 'dGhpc0lzQW5JbnN0YWxsSWQ';
  const post = (cookie: string, body: object) => callWith(fcmEnv, '/api/push/fcm', { method: 'POST', cookie, json: { token, app: APP, kind: 'fid', ...body } });
  const row = () => env.DB.prepare('SELECT user_id, p256dh, auth, created_at FROM fcm_tokens').first<any>();

  it('zonder (goede) sleutels een 400 en niets opgeslagen', async () => {
    const u = await createUser();
    const { p256dh, auth } = await newPhone();
    const offCurve = b64url(new Uint8Array([4, ...new Uint8Array(64).fill(7)]));
    for (const body of [{}, { p256dh }, { auth }, { p256dh, auth: '' }, { p256dh, auth: auth.slice(1) }, { p256dh: `${p256dh}=`, auth }, { p256dh: p256dh.slice(0, 44), auth },
      { p256dh: offCurve, auth }, { p256dh: b64url(new Uint8Array(65)), auth }, { p256dh: 5, auth: [] }, { p256dh, auth: `${auth.slice(1)}+` }, { p256dh, auth: `${'A'.repeat(21)}B` }]) {
      const res = await post(u.cookie, body);
      expect(res.status, JSON.stringify(body)).toBe(400);
      expect((await json<any>(res)).key).toBe('err.invalid_fcm_token');
    }
    expect(await row()).toBeNull();
  });

  it('een nieuwe sleutel voor hetzelfde adres overschrijft de oude; dezelfde nog eens schrijft niets', async () => {
    const u = await createUser();
    const [a, b] = [await newPhone(), await newPhone()];
    const keys = (p: Phone) => ({ p256dh: p.p256dh, auth: p.auth });
    // Een rij van voor migratie 0047 krijgt zo ook zijn sleutel.
    await registerPhone(u.id, token, null, { kind: 'fid', at: '2026-01-01T00:00:00.000Z' });
    expect((await post(u.cookie, keys(a))).status).toBe(200);
    const first = await row();
    expect(first).toMatchObject(keys(a));
    await new Promise((r) => setTimeout(r, 5));
    await post(u.cookie, keys(a));
    expect(await row()).toEqual(first);
    await post(u.cookie, keys(b));
    expect(await row()).toMatchObject(keys(b));
  });
});

describe('een telefoon zonder sleutel (rij van voor migratie 0047)', () => {
  it('krijgt niets, telt niet als adres, en de fallback-webhook doet het werk', async () => {
    const u = await createUser();
    await registerPhone(u.id, 'oud'.repeat(10), null);
    const { sent } = outside();
    expect(await sendToAll(fcmEnv, u.id, () => ({ title: 'GEHEIM', body: '' }), 'nl')).toEqual({ ok: 0, total: 0 });
    expect(await notifyUser(fcmEnv, u.id, () => ({ title: 'GEHEIM', body: '' }), 'nl')).toBe('none');
    expect(sent).toEqual([]);
    await userSettingStmt(env.DB, u.id, 'fallback_webhook', 'https://hook.invalid/x').run();
    await callWith(fcmEnv, '/api/tasks', { method: 'POST', cookie: u.cookie, json: { title: 'Vuilnis', remind_at: new Date(Date.now() - 60_000).toISOString() } });
    await runReminders(fcmEnv, await loadInstallPrefs(fcmEnv));
    expect(sent.map((s) => s.url)).toEqual(['https://hook.invalid/x']);
    // Naast een telefoon met sleutel telt alleen die.
    await registerPhone(u.id, 'nieuw'.repeat(6), await newPhone());
    expect(await sendToAll(fcmEnv, u.id, () => ({ title: 'GEHEIM', body: '' }), 'nl')).toEqual({ ok: 1, total: 1 });
  });
});

describe('Google leest niets, bij elke soort melding', () => {
  // Elke tekst van een mens draagt dit merk; het mag nergens in wat naar Google gaat.
  const MARK = 'GEHEIM';

  it('de code heeft één plek die naar FCM stuurt, en die versleutelt', () => {
    const src = import.meta.glob<string>('../src/**/*.ts', { query: '?raw', import: 'default', eager: true });
    const having = (re: RegExp) => Object.entries(src).filter(([, text]) => re.test(text)).map(([path]) => path.split('/').pop()).sort();
    expect(having(/fcm\.googleapis\.com/)).toEqual(['fcm.ts']);
    expect(having(/\bsendFcm\(/)).toEqual(['fcm.ts', 'push.ts']);
    expect(src['../src/fcm.ts'].match(/fcm\.googleapis\.com/g)).toHaveLength(1);
  });

  it('herinnering, verlopen, delen, kopie, lijst, trigger, voorwaarden, botsing, beheerder en test', async () => {
    const sam = await createUser({ name: `${MARK}-Sam` });
    const alex = await createUser({ name: `${MARK}-Alex` });
    const phones: Record<string, Phone> = {};
    const owner: Record<string, string> = {};
    for (const id of [sam.id, alex.id, ADMIN_ID]) {
      const address = `adres-${id}`.padEnd(40, 'x');
      phones[address] = await newPhone();
      owner[address] = id;
      await registerPhone(id, address, phones[address], { kind: 'fid' });
    }
    const { sent, messages } = outside();
    const req = async (u: typeof sam, path: string, method = 'GET', body?: unknown) => {
      const res = await callWith(fcmEnv, path, { method, cookie: u.cookie, json: body });
      expect(res.status, `${method} ${path}`).toBeLessThan(300);
      return json<any>(res);
    };
    const task = (u: typeof sam, extra: object = {}) => req(u, '/api/tasks', 'POST', { title: `${MARK}-taak`, description: `${MARK}-omschrijving`, ...extra });
    const install = await loadInstallPrefs(fcmEnv);
    const minutes = (m: number) => new Date(Date.now() + m * 60_000).toISOString();

    /** Voert één soort uit en leest wat de telefoons ervan kregen. */
    const kinds: string[] = [];
    let at = 0;
    const kind = async (name: string, to: string[], run: () => Promise<unknown>) => {
      const result = await run();
      const got = await Promise.all(messages().slice(at).map(async (m) => {
        // Precies dit gaat naar Google: het adres, de versleutelde tekst en hoe te bezorgen.
        expect(Object.keys(m).sort(), name).toEqual(['android', 'data', 'fid']);
        expect(Object.keys(m.data), name).toEqual(['enc']);
        expect(m.data.enc, name).toMatch(/^[A-Za-z0-9_-]+$/);
        expect('enc'.length + m.data.enc.length, name).toBeLessThanOrEqual(FCM_MAX);
        expect(Object.keys(m.android).sort(), name).toEqual(['priority', 'ttl']);
        const payload = JSON.parse((await open(phones[m.fid], m.data.enc)).text);
        expect(payload.to, name).toBe(owner[m.fid]); // voor wie, bij elke soort
        return payload;
      }));
      at = messages().length;
      expect(got.map((p) => p.to).sort(), name).toEqual([...to].sort());
      kinds.push(name);
      return { result: result as any, got };
    };

    // Van Sam zelf.
    await task(sam, { remind_at: minutes(-1) });
    const reminder = await kind('herinnering', [sam.id], () => runReminders(fcmEnv, install));
    expect(reminder.got[0]).toMatchObject({ title: `${MARK}-taak`, body: `${MARK}-omschrijving`, check: true });
    await env.DB.prepare('DELETE FROM tasks').run();

    await task(sam, { remind_at: '2030-06-14T10:00:00Z' });
    const overdue = await kind('verlopen', [sam.id], () => runOverdue(fcmEnv, install, sendToAll, Date.parse('2030-06-15T08:00:00Z')));
    expect(overdue.got[0].tag).toMatch(/^overdue-/);
    await env.DB.prepare('DELETE FROM tasks').run();

    // Een gedeelde taak.
    const t = await task(sam);
    const share = await kind('uitnodiging voor een taak', [alex.id], () => req(sam, '/api/shares', 'POST', { task_id: t.id, to: alex.email, mode: 'shared' }));
    expect(share.got[0]).toMatchObject({ body: `${MARK}-taak`, shareId: share.result.id });
    await req(alex, `/api/shares/${share.result.id}/accept`, 'POST', {});
    const place = await kind('gedeelde plek', [alex.id], () => req(sam, `/api/tasks/${t.id}`, 'PATCH', { location: { name: `${MARK}-plek`, lat: 52.09, lng: 5.12, radius: 500, trigger: 'enter' } }));
    expect(place.got[0].tag).toBe(`share-loc-${t.id}`);
    await kind('gedeelde taak afgevinkt', [sam.id], () => req(alex, `/api/tasks/${t.id}/done`, 'POST'));

    // Een kopie.
    const c = await task(sam);
    const copy = await kind('kopie gestuurd', [alex.id], () => req(sam, '/api/shares', 'POST', { task_id: c.id, to: alex.email, mode: 'copy' }));
    await req(alex, `/api/shares/${copy.result.id}/accept`, 'POST', {});
    const copyDone = await kind('kopie afgevinkt', [alex.id], () => req(sam, `/api/tasks/${c.id}/done`, 'POST'));
    expect(copyDone.got[0].tag).toMatch(/^copy-/);

    // Een gedeelde lijst.
    await task(sam, { list: `${MARK}-lijst` });
    const list = await kind('uitnodiging voor een lijst', [alex.id], () => req(sam, '/api/shared-lists', 'POST', { name: `${MARK}-lijst`, to: alex.email }));
    expect(list.got[0].title).toContain(`${MARK}-lijst`);
    await req(alex, `/api/shared-lists/${list.result.id}/accept`, 'POST', {});
    await req(alex, `/api/shared-lists/${list.result.id}/me`, 'PATCH', { notify_done: true });
    const inList = await task(sam, { list: `${MARK}-lijst` });
    await kind('afgevinkt in een lijst', [alex.id], () => req(sam, `/api/tasks/${inList.id}/done`, 'POST'));

    // Home Assistant, terwijl Sam en Alex samen een lijst hebben.
    await req(sam, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'deur', name: `${MARK}-deur` }] });
    const shareTrigger = await kind('trigger gedeeld', [alex.id], () => req(sam, '/api/hatrigger/share', 'PUT', { all: true }));
    expect(shareTrigger.got[0].tag).toBe(`hatrigger-share-${sam.id}`);
    const h = await task(sam);
    await req(sam, `/api/hatrigger/tasks/${h.id}`, 'PUT', { ids: ['deur'] });
    const fired = await kind('trigger ging af', [sam.id], () => req(sam, '/api/hatrigger/fire', 'POST', { id: 'deur' }));
    expect(fired.got[0].body).toContain(`${MARK}-deur`);
    const both = await task(sam, { remind_at: minutes(60) });
    await req(sam, `/api/hatrigger/tasks/${both.id}`, 'PUT', { ids: ['deur'] });
    await req(sam, `/api/condall/tasks/${both.id}`, 'PUT', { all: true });
    await req(sam, '/api/hatrigger/fire', 'POST', { id: 'deur' });
    await env.DB.prepare('UPDATE tasks SET remind_at = ?, notified = 0 WHERE id = ?').bind(minutes(-1), both.id).run();
    const gate = await kind('pas als alles klopt', [sam.id], () => runReminders(fcmEnv, install));
    expect(gate.got[0]).toMatchObject({ taskId: both.id, tag: `hatrigger-${both.id}` });

    await kind('van een lijst gehaald', [alex.id], () => req(sam, `/api/shared-lists/${list.result.id}/members/${alex.id}`, 'DELETE'));

    // Een nieuwe afspraak op het moment van een taak.
    const soon = Date.now() + 5 * 3_600_000;
    await task(sam, { remind_at: new Date(soon).toISOString() });
    const clash = await kind('botsing met de agenda', [sam.id], () => notifyClashes(fcmEnv, sam.id, new Date().toISOString(), [],
      [{ title: `${MARK}-afspraak`, start: soon - 60_000, end: soon + 60_000, allDay: false }], 'UTC'));
    expect(clash.got[0].body).toContain(`${MARK}-afspraak`);

    await kind('bericht aan de beheerder', [ADMIN_ID], () => testOwner(fcmEnv));
    await kind('testmelding', [sam.id], () => req(sam, '/api/push/test', 'POST'));

    expect(kinds).toHaveLength(16);
    // Alles wat naar buiten ging, ging naar Google; nergens een naam, tekst, id van een persoon of taak, of adres in Tick.
    expect(sent.every((s) => /^https:\/\/(oauth2|fcm)\.googleapis\.com\//.test(s.url))).toBe(true);
    for (const s of sent) {
      const raw = s.url + s.headers + s.raw.replace(/adres-[\w-]+x*/g, ''); // het verzonnen adres van de test bevat het id zelf
      for (const secret of [MARK, sam.id, alex.id, t.id, h.id, '?task=', 'payload', 'title']) expect(raw).not.toContain(secret);
    }
  });
});
