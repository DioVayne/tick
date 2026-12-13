import { afterEach, describe, expect, it, vi } from 'vitest';
// De Workers-runtime heeft geen IndexedDB: db.js valt terug op geheugen.
import * as db from '../public/db.js';
import { duplicateTask, state } from '../public/store.js';

const clear = async () => { for (const op of await db.outboxAll()) await db.outboxDelete(op.seq); };
const base = { notified: false, location_notified: false, pinned: false, done_at: null, description: '', location: null, remind_at: null };

afterEach(() => {
  vi.restoreAllMocks();
});

describe('store: taak dupliceren', () => {
  it('maakt een open kopie met omschrijving, ritme, plek en alle subtaken in volgorde, en stuurt ze na elkaar', async () => {
    await clear();
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));
    const at = '2030-01-07T09:00:00.000Z';
    const loc = { name: 'Thuis', lat: 52, lng: 5, radius: 100, trigger: 'enter' };
    const parent = { ...base, id: 'p1', title: 'Boodschappen', list: 'Huis', parent_id: null, position: 0, done: true, description: 'Lijstje', remind_at: at, location: loc, repeat: { rule: 'FREQ=WEEKLY', start: at, at } };
    state.open = [{ ...base, id: 'k2', title: 'Brood', list: 'Huis', parent_id: 'p1', position: 2, done: false }] as any;
    state.done = [parent, { ...base, id: 'k1', title: 'Melk', list: 'Huis', parent_id: 'p1', position: 1, done: true }] as any;
    state.sharedDone = [];

    const id = await duplicateTask(parent);
    expect(id).not.toBe('p1');
    const ops = (await db.outboxAll()).map((op: any) => op.body);
    expect(ops[0]).toMatchObject({ id, title: 'Boodschappen', list: 'Huis', description: 'Lijstje', remind_at: at, repeat: 'FREQ=WEEKLY', location: loc });
    expect(ops.slice(1)).toEqual([
      { id: expect.any(String), title: 'Melk', parent_id: id },
      { id: expect.any(String), title: 'Brood', parent_id: id },
    ]);
    const copy = state.open.find((t: any) => t.id === id) as any;
    expect(copy.done).toBe(false);
    await clear();
  });

  it('laat een reminder die al voorbij is weg als de taak niet herhaalt', async () => {
    await clear();
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));
    state.open = [{ ...base, id: 'p2', title: 'Bellen', list: 'Inbox', parent_id: null, position: 0, done: false, remind_at: '2020-01-01T09:00:00.000Z' }] as any;
    state.done = [];
    state.sharedDone = [];
    await duplicateTask(state.open[0]);
    const [body] = (await db.outboxAll()).map((op: any) => op.body);
    expect(body.title).toBe('Bellen');
    expect(body.remind_at).toBeNull();
    await clear();
  });
});
