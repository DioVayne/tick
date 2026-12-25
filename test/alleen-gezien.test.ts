import { env } from 'cloudflare:workers';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import * as db from '../public/db.js';
import { clearDone, emptyTrash, ensureOwner, state } from '../public/store.js';
import { callAs, createUser, json, type Task } from './helpers';

// Prullenbak legen en afgevinkte taken opruimen met `ids`: alleen de taken die de persoon zag toen hij bevestigde. Een
// taak die intussen teruggezet, heropend of pas daarna verwijderd is, blijft.

type User = Awaited<ReturnType<typeof createUser>>;
let sam: User; let alex: User;
beforeAll(async () => { sam = await createUser({ name: 'Sam' }); alex = await createUser({ name: 'Alex' }); });

const post = (u: User, path: string, body?: unknown) => callAs(u.cookie, path, { method: 'POST', ...(body === undefined ? {} : { json: body }) });
const add = async (u: User, body: Record<string, unknown> = {}) => json<Task>(await post(u, '/api/tasks', { title: 'x', ...body }));
const del = (u: User, id: string) => callAs(u.cookie, `/api/tasks/${id}`, { method: 'DELETE' });
const done = (u: User, id: string, on = true) => callAs(u.cookie, `/api/tasks/${id}`, { method: 'PATCH', json: { done: on } });
const row = (id: string) => env.DB.prepare('SELECT done, deleted_at FROM tasks WHERE id = ?').bind(id).first<{ done: number; deleted_at: string | null }>();

describe('prullenbak legen met ids', () => {
  it('wist alleen die taken (met hun subtaken); een teruggezette en een pas verwijderde taak blijven', async () => {
    const [a, back, later] = [await add(sam), await add(sam), await add(sam)];
    const kid = await add(sam, { parent_id: a.id });
    for (const t of [a, back]) await del(sam, t.id);
    await post(sam, `/api/tasks/${back.id}/restore`, {});
    await del(sam, later.id);
    const res = await post(sam, '/api/trash/empty', { ids: [a.id, back.id] });
    expect([res.status, await json(res)]).toEqual([200, { deleted: 2 }]);
    expect(await row(a.id)).toBeNull();
    expect(await row(kid.id)).toBeNull();
    expect((await row(back.id))!.deleted_at).toBeNull();
    expect((await row(later.id))!.deleted_at).not.toBeNull();
    // Opnieuw versturen kan geen kwaad.
    expect(await json(await post(sam, '/api/trash/empty', { ids: [a.id, back.id] }))).toEqual({ deleted: 0 });
  });

  it('een lege lijst wist niets; de taak van een ander ook niet', async () => {
    const mine = await add(sam); const theirs = await add(alex);
    await del(sam, mine.id); await del(alex, theirs.id);
    expect(await json(await post(sam, '/api/trash/empty', { ids: [] }))).toEqual({ deleted: 0 });
    expect(await json(await post(sam, '/api/trash/empty', { ids: [theirs.id] }))).toEqual({ deleted: 0 });
    expect(await row(mine.id)).not.toBeNull();
    expect(await row(theirs.id)).not.toBeNull();
  });

  it('een gedeelde taak in je prullenbak: alleen met zijn id stop je met delen', async () => {
    const t = await add(sam);
    const made = await post(sam, '/api/shares', { task_id: t.id, to_user: alex.id, mode: 'shared' });
    expect(made.status).toBe(201);
    const share = await json<{ id: string }>(made);
    expect((await post(alex, `/api/shares/${share.id}/accept`, {})).status).toBe(200);
    await del(sam, t.id);
    const shares = () => env.DB.prepare('SELECT count(*) AS n FROM task_shares WHERE task_id = ?').bind(t.id).first<number>('n');
    expect(await json(await post(alex, '/api/trash/empty', { ids: [crypto.randomUUID()] }))).toEqual({ deleted: 0 });
    expect(await shares()).toBe(1);
    expect(await json(await post(alex, '/api/trash/empty', { ids: [t.id] }))).toEqual({ deleted: 1 });
    expect(await shares()).toBe(0);
    expect(await row(t.id)).not.toBeNull();
  });

  it('zonder ids (ook zonder body) alles, zoals altijd; verkeerde ids zijn een 400 en wissen niets', async () => {
    const t = await add(sam);
    await del(sam, t.id);
    for (const ids of [null, 'x', { a: 1 }, [5], Array.from({ length: 1001 }, () => 'x')]) {
      expect((await post(sam, '/api/trash/empty', { ids })).status).toBe(400);
    }
    expect((await callAs(sam.cookie, '/api/trash/empty', { method: 'POST', body: '{"ids":[' })).status).toBe(400);
    expect(await row(t.id)).not.toBeNull();
    expect((await post(sam, '/api/trash/empty')).status).toBe(200);
    expect(await row(t.id)).toBeNull();
  });
});

describe('afgevinkte taken opruimen met ids', () => {
  it('alleen die taken, als ze nog afgevinkt zijn en in deze lijst staan', async () => {
    const list = `Klus ${crypto.randomUUID().slice(0, 8)}`;
    const [a, open, later] = [await add(sam, { list }), await add(sam, { list }), await add(sam, { list })];
    const elsewhere = await add(sam);
    for (const t of [a, open, later, elsewhere]) await done(sam, t.id);
    await done(sam, open.id, false);
    expect((await post(sam, '/api/lists/clear-done', { name: list, ids: null })).status).toBe(400);
    expect(await json(await post(sam, '/api/lists/clear-done', { name: list, ids: [] }))).toEqual({ deleted: 0 });
    expect(await json(await post(sam, '/api/lists/clear-done', { name: list, ids: [a.id, open.id, elsewhere.id] }))).toEqual({ deleted: 1 });
    expect((await row(a.id))!.deleted_at).not.toBeNull();
    for (const t of [open, later, elsewhere]) expect((await row(t.id))!.deleted_at).toBeNull();
    expect(await json(await post(sam, '/api/lists/clear-done', { name: list }))).toEqual({ deleted: 1 });
  });

  it('GET /api/config zegt dat deze Tick ids kent', async () => {
    expect(await json(await callAs(sam.cookie, '/api/config'))).toMatchObject({ seenIds: true });
  });
});

describe('de webapp stuurt wat er in beeld stond', () => {
  afterEach(async () => { vi.restoreAllMocks(); await db.clearAll(); state.trash = null; });

  it('prullenbak legen en opruimen met de ids van bij de bevestiging', async () => {
    await db.clearAll(); await ensureOwner('user-gezien');
    const bodies: unknown[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_i: any, opts: any) => {
      if (opts?.method === 'POST') bodies.push(JSON.parse(opts.body));
      return new Response(opts?.method === 'POST' ? '{"deleted":0}' : '[]', { status: 200, headers: { 'content-type': 'application/json' } });
    });
    await emptyTrash([{ id: 'a' }, { id: 'b' }]);
    await emptyTrash(Array.from({ length: 200 }, (_, i) => ({ id: String(i) }))); // niet alles is opgehaald: dan de hele prullenbak
    await clearDone('Klus', [{ id: 'c' }]);
    expect(bodies).toEqual([{ ids: ['a', 'b'] }, {}, { name: 'Klus', ids: ['c'] }]);
  });
});
