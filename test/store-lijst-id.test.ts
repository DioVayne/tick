import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as db from '../public/db.js';
import { addTask, clearDone, createList, deleteList, ensureOwner, load, on, renameList, shareList, state, sync, toHttp, update } from '../public/store.js';

// De webapp zegt bij elke wijziging met de vaste id welke lijst bedoeld is; een wachtrij kan ouder zijn dan de lijsten op
// de server (test/lijst-op-id.test.ts doet de serverkant).

type Op = { type: string; seq: number; listId?: string; body?: Record<string, unknown>; [k: string]: unknown };
const ops = async () => (await db.outboxAll()) as Op[];
const task = (id: string, over = {}) => ({ id, title: id, list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, ...over });
const reply = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
const LISTS = [{ name: 'Inbox', open: 0, id: '000000000000' }, { name: 'Werk', open: 0, id: 'aaaaaaaaaaaa' }];

beforeEach(async () => {
  await db.clearAll();
  await ensureOwner('user-lijst');
  state.open = []; state.done = []; state.extraLists = [];
  state.serverLists = structuredClone(LISTS) as any;
});
afterEach(async () => {
  vi.restoreAllMocks();
  await db.clearAll();
  state.open = []; state.serverLists = []; state.extraLists = [];
});
const offline = () => vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));

describe('store: lijsten op id', () => {
  it('taak maken en verplaatsen, lijst hernoemen en verwijderen dragen de id van het moment zelf', async () => {
    offline();
    addTask('nieuw', null, 'Werk');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(1));
    state.open.push(task('t1') as never);
    await update('t1', { list: 'Werk' });
    expect(state.open.find((t: any) => t.id === 't1')).not.toHaveProperty('list_id');
    await renameList('Werk', 'Klus');
    addTask('na hernoemen', null, 'Klus');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(4));
    await deleteList('Klus', 'inbox');
    const sent = (await ops()).map((op) => toHttp(op)[2]);
    expect(sent[0]).toMatchObject({ list: 'Werk', list_id: 'aaaaaaaaaaaa' });
    expect(sent[1]).toMatchObject({ list: 'Werk', list_id: 'aaaaaaaaaaaa' });
    expect(sent[2]).toEqual({ from: 'Werk', to: 'Klus', id: 'aaaaaaaaaaaa' });
    expect(sent[3]).toMatchObject({ list: 'Klus', list_id: 'aaaaaaaaaaaa' });
    expect(sent[4]).toEqual({ name: 'Klus', tasks: 'inbox', id: 'aaaaaaaaaaaa' });
  });

  it('een offline gemaakte lijst kiest zelf een id, en alles daarna noemt die', async () => {
    offline();
    createList('Nieuw');
    addTask('erin', null, 'Nieuw');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(2));
    await renameList('Nieuw', 'Anders');
    addTask('ook erin', null, 'Anders');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(4));
    const sent = (await ops()).map((op) => toHttp(op)[2] as Record<string, unknown>);
    const id = sent[0].id;
    expect(id).toMatch(/^[0-9a-f]{12}$/);
    expect(sent[0]).toEqual({ name: 'Nieuw', id });
    expect([sent[1].list_id, sent[2].id, sent[3].list_id]).toEqual([id, id, id]);
  });

  it('zonder bekende id, en voor Inbox, blijft het verzoek zoals het was; ook een wijziging van vóór de update', async () => {
    offline();
    addTask('a', null, 'Onbekend');
    addTask('b', null, 'Inbox');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(2));
    for (const op of await ops()) expect(toHttp(op)[2]).not.toHaveProperty('list_id');
    expect(toHttp({ type: 'list-delete', name: 'Werk', tasks: 'inbox' })[2]).toEqual({ name: 'Werk', tasks: 'inbox' });
    expect(toHttp({ type: 'list-rename', from: 'a', to: 'b' })[2]).toEqual({ from: 'a', to: 'b' });
    expect(toHttp({ type: 'list-create', name: 'a' })[2]).toEqual({ name: 'a' });
    expect(toHttp({ type: 'create', body: { title: 'x', list: 'a' } })[2]).toEqual({ title: 'x', list: 'a' });
  });

  it('is de naam nu van een gedeelde lijst (409), dan komt de nieuwe taak in Inbox, met een melding', async () => {
    const spy = offline();
    const id = addTask('geheim', null, 'Werk');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(1));
    await sync();
    const bodies: Record<string, unknown>[] = [];
    const errors: string[] = [];
    on('error', (m: string) => errors.push(m));
    spy.mockImplementation(async (input: any, opts: any) => {
      if (opts?.method !== 'POST') return reply(String(input).startsWith('/api/lists') ? LISTS : []);
      const b = JSON.parse(opts.body);
      bodies.push(b);
      return b.list === 'Inbox' ? reply(task(id, { title: 'geheim' }), 201) : reply({ error: 'x', key: 'err.list_changed' }, 409);
    });
    await load();
    expect(bodies.map((b) => [b.id, b.list, b.list_id])).toEqual([[id, 'Werk', 'aaaaaaaaaaaa'], [id, 'Inbox', undefined]]);
    expect(await ops()).toEqual([]);
    expect(errors).toHaveLength(1);
    expect(errors[0]).toContain('geheim');
    expect(errors[0]).toContain('Werk');
  });

  it('valt de verbinding weg vlak na die 409, dan wacht de taak verder voor Inbox', async () => {
    const spy = offline();
    addTask('geheim', null, 'Werk');
    await vi.waitFor(async () => expect(await ops()).toHaveLength(1));
    await sync();
    let n = 0;
    spy.mockImplementation(async () => {
      if (n++) throw new TypeError('offline');
      return reply({ error: 'x', key: 'err.list_changed' }, 409);
    });
    await sync();
    const [op] = await ops();
    expect(toHttp(op)[2]).toMatchObject({ list: 'Inbox' });
    expect(toHttp(op)[2]).not.toHaveProperty('list_id');
  });

  it('delen en afgevinkte taken opruimen noemen de id', async () => {
    const bodies: unknown[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
      if (opts?.method === 'POST') { bodies.push(JSON.parse(opts.body)); return reply({ deleted: 0 }); }
      return reply(String(input).startsWith('/api/lists') ? LISTS : []);
    });
    await shareList('Werk', { to: 'alex@example.test' });
    await clearDone('Werk', []);
    expect(bodies).toEqual([{ name: 'Werk', id: 'aaaaaaaaaaaa', to: 'alex@example.test' }, expect.objectContaining({ name: 'Werk', id: 'aaaaaaaaaaaa' })]);
  });
});
