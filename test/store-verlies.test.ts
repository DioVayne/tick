import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { NepIdb } from './nep-idb';

// Q-100: wijzigingen die verloren gingen. Elke `tab()` is een eigen kopie van store.js en db.js op dezelfde nep-IndexedDB.
const reply = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
const task = (id: string, extra: Record<string, unknown> = {}) => ({
  id, title: id, description: '', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: null, repeat: null, ...extra,
});

let idb: NepIdb;
let calls: { method: string; path: string; body: any }[];
let answer: (method: string, path: string, body: any) => Response;
const sent = (method: string) => calls.filter((c) => c.method === method);

async function tab() {
  vi.resetModules();
  const store = await import('../public/store.js');
  const db = await import('../public/db.js');
  const errors: string[] = [];
  store.on('error', (m: string) => { errors.push(m); });
  return { store, db, errors };
}

beforeEach(() => {
  idb = new NepIdb();
  calls = [];
  answer = (_, path) => reply(path === '/api/tasks' ? [task('a'), task('b')] : []);
  vi.stubGlobal('indexedDB', idb.factory);
  vi.stubGlobal('location', { href: '', reload: vi.fn() });
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
    const c = { method: opts?.method ?? 'GET', path: String(input), body: opts?.body ? JSON.parse(opts.body) : null };
    calls.push(c);
    return answer(c.method, c.path, c.body);
  });
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe('opslag vol (2)', () => {
  it('online gaat een wijziging toch naar de server, zonder foutmelding', async () => {
    const { store, db, errors } = await tab();
    await store.init('u1');
    idb.full = true;
    await store.update('a', { title: 'nieuw' });
    expect(sent('PATCH').map((c) => [c.path, c.body.title])).toEqual([['/api/tasks/a', 'nieuw']]);
    expect(await db.outboxAll()).toEqual([]);
    expect(errors).toEqual([]);
  });

  it('offline blijven ze op volgorde in het geheugen staan, met één melding; daarna gaan ze alsnog, na wat al bewaard was', async () => {
    const { store, db, errors } = await tab();
    await store.init('u1');
    const online = answer;
    answer = () => { throw new TypeError('offline'); };
    await store.update('a', { title: '1' });
    idb.full = true;
    await store.update('a', { title: '2' });
    idb.full = false; // er is weer ruimte: de volgende mag de vorige niet inhalen
    await store.update('a', { title: '3' });
    expect((await db.outboxAll()).map((o: any) => o.body.title)).toEqual(['1', '2', '3']);
    expect(store.state.pending).toBe(3);
    expect(errors).toHaveLength(1);
    await store.load();
    expect(errors).toHaveLength(1); // niet bij elke ronde opnieuw
    answer = online;
    calls = [];
    await store.load();
    expect(sent('PATCH').map((c) => c.body.title)).toEqual(['1', '2', '3']);
    expect(await db.outboxAll()).toEqual([]);
  });
});
