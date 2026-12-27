import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { NepIdb } from './nep-idb';

// Q-114: afvinken, ongedaan maken en snel weer afvinken bij een trage server. De nep-server hieronder volgt de regels
// van src/index.ts (occurrence, action, undo). Een antwoord op GET /api/tasks is de stand van het moment van vragen,
// en komt pas binnen als de test hem loslaat (`hold` en `release`).
const D1 = '2030-01-07T09:00:00.000Z';
const D2 = '2030-01-14T09:00:00.000Z';
const D3 = '2030-01-21T09:00:00.000Z';
const NEXT: Record<string, string> = { [D1]: D2, [D2]: D3, [D3]: '2030-01-28T09:00:00.000Z' };
const reply = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
const plain = (id: string, extra: Record<string, unknown> = {}) => ({
  id, title: id, description: '', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: null, notified: false,
  location: null, location_notified: false, repeat: null, ...extra,
});
const weekly = (id: string) => plain(id, { remind_at: D1, notified: true, repeat: { rule: 'FREQ=WEEKLY', start: D1, at: D1 } });

let idb: NepIdb;
let rows: any[];
let ticks: string[]; // de tikken die op de server telden: "taak datum"
let patches: any[];
let prev: Map<string, any>;
let offline: boolean;
let holding: boolean;
let held: (() => void)[];

/** Een afvinktik op de herhalende taak `t`, door wie dan ook. */
function roll(t: any, action?: string) {
  const kids = rows.filter((k) => k.parent_id === t.id && k.done);
  prev.set(t.id, { action, at: t.repeat.at, next: NEXT[t.repeat.at], kids: kids.map((k) => [k, k.done_at]) });
  ticks.push(`${t.id} ${t.repeat.at}`);
  for (const k of kids) { k.done = false; k.done_at = null; }
  t.repeat = { ...t.repeat, at: NEXT[t.repeat.at] };
  t.remind_at = t.repeat.at;
}

function patch(id: string, b: any) {
  patches.push(b);
  const t = rows.find((r) => r.id === id);
  if (!t) return reply({ error: 'weg', key: 'err.not_found' }, 404);
  if (b.done === undefined) Object.assign(t, b);
  else if (t.repeat && b.done) {
    if (b.occurrence === t.repeat.at) roll(t, b.action);
  } else if (t.repeat) {
    const p = prev.get(id);
    if (p?.next === t.repeat.at && p.action === b.undo) {
      ticks.splice(ticks.lastIndexOf(`${id} ${p.at}`), 1);
      t.repeat = { ...t.repeat, at: p.at };
      t.remind_at = p.at;
      for (const [k, at] of p.kids) { k.done = true; k.done_at = at; }
      prev.delete(id);
    }
  } else {
    const parent = rows.find((r) => r.id === t.parent_id);
    if (parent?.repeat && b.occurrence !== undefined && b.occurrence !== parent.repeat.at) return reply(t);
    if (b.done && !t.done) ticks.push(id);
    else if (!b.done && t.done) ticks.splice(ticks.lastIndexOf(id), 1);
    t.done = b.done;
    t.done_at = b.done ? b.at : null;
  }
  return reply(t);
}

async function tab() {
  vi.resetModules();
  const store = await import('../public/store.js');
  const db = await import('../public/db.js');
  const at = (id = 'plant') => (store.state.open.find((t: any) => t.id === id) as any)?.repeat?.at;
  const tap = (id = 'plant') => { store.toggleDone(store.taskById(id)); };
  return { store, db, at, tap };
}
const quiet = () => new Promise((r) => { setTimeout(r, 40); });
/** Laat het oudste antwoord op GET /api/tasks binnenkomen dat nog onderweg is. */
const release = async () => {
  await vi.waitFor(() => expect(held.length).toBeGreaterThan(0));
  held.shift()!();
  await quiet();
};
const releaseAll = async () => {
  holding = false;
  for (let i = 0; i < 6; i++) { held.splice(0).forEach((go) => go()); await quiet(); }
};

beforeEach(() => {
  idb = new NepIdb();
  rows = [weekly('plant')];
  ticks = [];
  patches = [];
  prev = new Map();
  offline = false;
  holding = false;
  held = [];
  vi.stubGlobal('indexedDB', idb.factory);
  vi.stubGlobal('location', { href: '', reload: vi.fn() });
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
    if (offline) throw new TypeError('offline');
    const path = String(input);
    if (opts?.method === 'PATCH') return patch(path.split('/').pop()!, JSON.parse(opts.body));
    if (path !== '/api/tasks') return reply([]);
    // Zoals de server: open hoofdtaken met al hun subtaken.
    const now = structuredClone(rows.filter((t) => (t.parent_id ? !rows.find((p) => p.id === t.parent_id)?.done : !t.done)));
    if (holding) await new Promise<void>((go) => { held.push(go); });
    return reply(now);
  });
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe('herhalende taak: afvinken, ongedaan maken en weer afvinken bij een trage server', () => {
  it('een lijst van voor het ongedaan maken zet de taak niet op de volgende dag, en de laatste tik telt', async () => {
    const { store, at, tap } = await tab();
    await store.init('u1');
    holding = true;
    tap();
    await vi.waitFor(() => expect(held.length).toBe(1)); // de server heeft de tik; de lijst (met D2) is onderweg
    expect(at()).toBe(D2);
    tap(); // ongedaan maken
    expect(at()).toBe(D1);
    await release();
    expect(at()).toBe(D1);
    tap();
    await releaseAll();
    expect(patches.filter((p) => p.done).map((p) => p.occurrence)).toEqual([D1, D1]);
    expect(ticks).toEqual([`plant ${D1}`]);
    expect(at()).toBe(D2);
  });

  it('ook als er nog zo een lijst binnenkomt terwijl het ongedaan maken wacht', async () => {
    const { store, at, tap } = await tab();
    await store.init('u1');
    holding = true;
    tap();
    await vi.waitFor(() => expect(held.length).toBe(1));
    tap();
    const real = vi.mocked(globalThis.fetch).getMockImplementation()!;
    let broken = true; // de server geeft op wijzigingen even een fout; lijsten geeft hij wel
    vi.mocked(globalThis.fetch).mockImplementation(async (i: any, o: any) => (broken && o?.method === 'PATCH' ? reply({}, 503) : real(i, o)));
    await release();
    expect(at()).toBe(D1);
    await release();
    expect(at()).toBe(D1);
    broken = false;
    tap();
    store.load();
    await releaseAll();
    expect(ticks).toEqual([`plant ${D1}`]);
    expect(at()).toBe(D2);
  });

  it('twee keer ongedaan maken achter elkaar', async () => {
    const { store, at, tap } = await tab();
    await store.init('u1');
    holding = true;
    tap();
    await vi.waitFor(() => expect(held.length).toBe(1));
    tap(); tap(); tap();
    expect(at()).toBe(D1);
    await release();
    expect(at()).toBe(D1);
    tap();
    await releaseAll();
    expect(ticks).toEqual([`plant ${D1}`]);
    expect(at()).toBe(D2);
  });

  it('ook als de lijst binnenkomt terwijl het ongedaan maken nog bewaard wordt', async () => {
    for (let wait = 0; wait < 12; wait++) {
      rows = [weekly('plant')];
      idb = new NepIdb();
      vi.stubGlobal('indexedDB', idb.factory);
      const { store, at, tap } = await tab();
      await store.init('u1');
      holding = true;
      tap();
      await vi.waitFor(() => expect(held.length).toBe(1));
      held.shift()!();
      for (let i = 0; i < wait; i++) await new Promise((r) => { setTimeout(r, 0); });
      tap();
      await quiet();
      expect([wait, at()]).toEqual([wait, D1]);
      await releaseAll();
    }
  });

  it('na herladen, offline: de wachtrij brengt de taak terug naar de oude dag', async () => {
    const a = await tab();
    await a.store.init('u1');
    a.tap();
    await quiet(); // de server en de lokale kopie staan op D2
    offline = true;
    a.tap();
    await quiet();
    const b = await tab();
    await b.store.init('u1');
    expect(b.at()).toBe(D1);
    b.tap();
    await quiet();
    offline = false;
    await b.store.load();
    expect(ticks).toEqual([`plant ${D1}`]);
    expect(b.at()).toBe(D2);
  });

  it('waar de taak naar terug gaat, blijft op het apparaat', async () => {
    const { store, db, tap } = await tab();
    await store.init('u1');
    tap();
    await quiet();
    offline = true;
    tap();
    await quiet();
    const [op] = await db.outboxAll();
    expect(op.step).toMatchObject({ at: D1, next: D2 });
    offline = false;
    await store.load();
    expect(Object.keys(patches[1]).sort()).toEqual(['at', 'done', 'sent', 'undo']);
  });

  it('een wachtrij van de vorige versie (zonder die stap) gaat gewoon naar de server', async () => {
    const a = await tab();
    await a.store.init('u1');
    a.tap();
    await quiet();
    await a.db.outboxAdd({ type: 'update', id: 'plant', body: { done: false, undo: patches[0].action }, at: new Date().toISOString() });
    const b = await tab();
    await b.store.init('u1');
    await quiet();
    expect(ticks).toEqual([]);
    expect(b.at()).toBe(D1);
  });

  it('een tweede tabblad dat tussendoor ververst, toont ook de oude dag', async () => {
    const a = await tab();
    await a.store.init('u1');
    a.tap();
    await quiet();
    const real = vi.mocked(globalThis.fetch).getMockImplementation()!;
    vi.mocked(globalThis.fetch).mockImplementation(async (i: any, o: any) => (o?.method === 'PATCH' ? reply({}, 503) : real(i, o)));
    a.tap();
    await quiet();
    const b = await tab();
    await b.store.init('u1');
    expect(b.at()).toBe(D1);
  });

  it('verstuurt een ander tabblad het ongedaan maken, dan telt een lijst van daarvoor niet meer', async () => {
    const a = await tab();
    const b = await tab();
    await a.store.init('u1');
    await b.store.init('u1');
    holding = true;
    a.tap();
    await vi.waitFor(() => expect(held.length).toBe(1));
    a.tap();
    await quiet();
    b.store.load();
    await vi.waitFor(() => expect(held.length).toBe(2));
    expect(ticks).toEqual([]); // b verstuurde het
    await release(); // de oude lijst van a
    expect(a.at()).toBe(D1);
    a.tap();
    await releaseAll();
    expect(ticks).toEqual([`plant ${D1}`]);
    expect(a.at()).toBe(D2);
  });

  it('een ander vinkte de gedeelde taak intussen af: zijn stap blijft staan', async () => {
    const { store, at, tap } = await tab();
    await store.init('u1');
    tap();
    await quiet();
    roll(rows[0], 'van-sam');
    holding = true;
    store.load();
    await vi.waitFor(() => expect(held.length).toBe(1));
    tap();
    await release();
    expect(at()).toBe(D3);
    await releaseAll();
    expect(at()).toBe(D3);
    expect(ticks).toEqual([`plant ${D1}`, `plant ${D2}`]);
  });

  it('een nieuwe tijd na het ongedaan maken blijft staan', async () => {
    const { store, tap } = await tab();
    await store.init('u1');
    holding = true;
    tap();
    await vi.waitFor(() => expect(held.length).toBe(1));
    tap();
    const later = '2030-02-01T10:00:00.000Z';
    store.update('plant', { remind_at: later });
    await release();
    expect((store.taskById('plant') as any).remind_at).toBe(later);
    await releaseAll();
    expect(rows[0].remind_at).toBe(later);
  });

  it('subtaken: wat al afgevinkt was, is het na ongedaan maken weer, ook na een oude lijst', async () => {
    rows.push(plain('water', { parent_id: 'plant', done: true, done_at: '2030-01-06T09:00:00.000Z' }), plain('mest', { parent_id: 'plant' }));
    const { store, at, tap } = await tab();
    await store.init('u1');
    holding = true;
    tap();
    await vi.waitFor(() => expect(held.length).toBe(1));
    tap();
    await release();
    expect(at()).toBe(D1);
    expect(store.taskById('water')).toMatchObject({ done: true, done_at: '2030-01-06T09:00:00.000Z' });
    tap('mest'); // een tik op een subtaak noemt de keer van de hoofdtaak
    await releaseAll();
    expect(ticks).toEqual(['mest']);
  });
});

describe('gewone taak: ongedaan maken bij een trage server', () => {
  it('verdwijnt niet van het scherm door een lijst van voor het ongedaan maken, met haar subtaken', async () => {
    rows = [plain('melk'), plain('vol', { parent_id: 'melk' })];
    const { store, tap } = await tab();
    await store.init('u1');
    holding = true;
    tap('melk');
    await vi.waitFor(() => expect(held.length).toBe(1));
    tap('melk');
    await release();
    expect(store.state.open.map((t: any) => [t.id, t.done])).toEqual([['melk', false], ['vol', false]]);
    tap('melk');
    await releaseAll();
    expect(ticks).toEqual(['melk']);
  });
});
