import { beforeAll, describe, expect, it } from 'vitest';
import { INBOX, TOKEN, call, callAs, createUser, json, randomIp, session } from './helpers';

type User = Awaited<ReturnType<typeof createUser>>;

const bytes = (n: number, fill = 7) => new Uint8Array(n).fill(fill);
const put = (cookie: string, body: BodyInit, type = 'image/jpeg') =>
  callAs(cookie, '/api/background', { method: 'PUT', body, headers: { 'content-type': type } });
const prefs = async (cookie: string) => (await json<{ background: string | null }>(await callAs(cookie, '/api/settings'))).background;

describe('achtergrondfoto', () => {
  let a: User;
  let b: User;
  beforeAll(async () => {
    a = await createUser({ name: 'Ada' });
    b = await createUser({ name: 'Bo' });
  });

  it('uploaden, ophalen, vervangen en verwijderen, per persoon', async () => {
    expect(await prefs(a.cookie)).toBeNull();
    expect((await callAs(a.cookie, '/api/background')).status).toBe(404);

    const res = await put(a.cookie, bytes(500));
    expect(res.status).toBe(200);
    const { version } = await json<{ version: string }>(res);
    expect(await prefs(a.cookie)).toBe(version);

    const get = await callAs(a.cookie, '/api/background');
    expect(get.status).toBe(200);
    expect(get.headers.get('content-type')).toBe('image/jpeg');
    expect(get.headers.get('cache-control')).toBe('private, no-cache');
    expect(get.headers.get('content-security-policy')).toMatch(/; sandbox$/);
    expect((await get.arrayBuffer()).byteLength).toBe(500);
    expect((await callAs(a.cookie, '/api/background', { headers: { 'if-none-match': get.headers.get('etag')! } })).status).toBe(304);

    // Een ander ziet de foto niet.
    expect((await callAs(b.cookie, '/api/background')).status).toBe(404);
    expect(await prefs(b.cookie)).toBeNull();

    // Vervangen.
    await put(a.cookie, bytes(300, 9), 'image/webp');
    const again = await callAs(a.cookie, '/api/background');
    expect(again.headers.get('content-type')).toBe('image/webp');
    expect((await again.arrayBuffer()).byteLength).toBe(300);

    expect((await callAs(a.cookie, '/api/background', { method: 'DELETE' })).status).toBe(200);
    expect((await callAs(a.cookie, '/api/background')).status).toBe(404);
    expect(await prefs(a.cookie)).toBeNull();
  });

  it('weigert iets dat geen afbeelding is of te groot is', async () => {
    expect((await put(b.cookie, bytes(10), 'text/html')).status).toBe(400);
    expect((await put(b.cookie, bytes(10), 'image/svg+xml')).status).toBe(400);
    const big = await put(b.cookie, bytes(11 * 1024 * 1024));
    expect(big.status).toBe(413);
    expect(await prefs(b.cookie)).toBeNull();
  });

  it('is alleen voor een sessie, niet voor het API-token', async () => {
    const { call } = await import('./helpers');
    expect((await call('/api/background')).status).toBe(403);
    expect((await session()).startsWith('tick_session=')).toBe(true);
  });
});

// Q-105: de native app toont de foto, maar kiezen en weghalen gaat op de webpagina van de instellingen.
describe('achtergrondfoto met een sleutel', () => {
  /** Logt in zoals de native app: een koppelcode voor een app-sleutel, ingewisseld met `kind: "app"`. */
  async function appKey(cookie: string): Promise<string> {
    const { code } = await json<{ code: string }>(await callAs(cookie, '/api/pair', { method: 'POST', json: { app: true } }));
    const res = await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code, name: 'Telefoon', kind: 'app' }, headers: { 'cf-connecting-ip': randomIp() } });
    const out = await json<{ key: string; kind: string }>(res);
    expect(out.kind).toBe('app');
    return `Bearer ${out.key}`;
  }

  async function madeKey(cookie: string, kind: 'full' | 'inbox'): Promise<string> {
    const { key } = await json<{ key: string }>(await callAs(cookie, '/api/keys', { method: 'POST', json: { name: `Sleutel ${kind}`, kind } }));
    return `Bearer ${key}`;
  }

  it('de sleutel van de app leest alleen de eigen foto', async () => {
    const u = await createUser();
    const other = await createUser();
    const auth = await appKey(u.cookie);
    // Een ander heeft een foto, deze persoon nog niet.
    await put(other.cookie, bytes(200, 3));
    expect((await call('/api/background', { auth })).status).toBe(404);

    await put(u.cookie, bytes(400, 5), 'image/webp');
    const res = await call('/api/background', { auth });
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toBe('image/webp');
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(bytes(400, 5));
    expect((await call('/api/background', { auth, headers: { 'if-none-match': res.headers.get('etag')! } })).status).toBe(304);
  });

  it('de sleutel van de app mag de foto niet vervangen of weghalen', async () => {
    const u = await createUser();
    const auth = await appKey(u.cookie);
    await put(u.cookie, bytes(400, 5));
    const version = await prefs(u.cookie);
    const tries = [
      await call('/api/background', { method: 'PUT', auth, body: bytes(10, 1), headers: { 'content-type': 'image/jpeg' } }),
      await call('/api/background', { method: 'DELETE', auth }),
    ];
    for (const res of tries) {
      expect(res.status).toBe(403);
      expect(await json(res)).toMatchObject({ key: 'err.forbidden' });
    }
    expect(await prefs(u.cookie)).toBe(version);
    expect((await (await callAs(u.cookie, '/api/background')).arrayBuffer()).byteLength).toBe(400);
  });

  it('elke andere sleutel krijgt 403, ook voor lezen', async () => {
    const u = await createUser();
    await put(u.cookie, bytes(400, 5));
    for (const auth of [await madeKey(u.cookie, 'full'), await madeKey(u.cookie, 'inbox'), `Bearer ${TOKEN}`, INBOX]) {
      for (const method of ['GET', 'DELETE']) {
        const res = await call('/api/background', { method, auth });
        expect(res.status).toBe(403);
        expect(await json(res)).toMatchObject({ key: 'err.forbidden' });
      }
    }
    expect((await call('/api/background', { auth: null })).status).toBe(401);
    expect((await callAs(u.cookie, '/api/background')).status).toBe(200);
  });

  it('een ingetrokken sleutel van de app leest niets meer', async () => {
    const u = await createUser();
    const auth = await appKey(u.cookie);
    await put(u.cookie, bytes(400, 5));
    expect((await call('/api/background', { auth })).status).toBe(200);
    expect((await call('/api/keys/self', { method: 'DELETE', auth })).status).toBe(200);
    expect((await call('/api/background', { auth })).status).toBe(401);
  });
});
