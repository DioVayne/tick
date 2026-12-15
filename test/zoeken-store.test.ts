import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as db from '../public/db.js';
import { addTask, init, load, searchDone, state, wantDoneHits } from '../public/store.js';

// Q-81 punt 1, 2 en 7: de zoekbalk buiten Afgerond vraagt alleen de afgeronde treffers op (geen hele laadronde), met
// de gekozen lijst, en onthoudt of dat lukte. Een antwoord op een oudere zoekvraag telt niet.
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
const task = (id: string, extra: Record<string, unknown> = {}) => ({
  id, title: id, list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: null, repeat: null, ...extra,
});
const calls: string[] = [];
function server(handler: (url: string) => Response | Promise<Response>) {
  calls.length = 0;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any) => { calls.push(String(input)); return handler(String(input)); });
}

afterEach(() => { vi.restoreAllMocks(); vi.useRealTimers(); state.query = ''; state.list = null; state.doneHits = null; });

describe('zoeken in afgeronde taken (Q-81)', () => {
  it('één gericht verzoek, met de gekozen lijst; geen hele laadronde', async () => {
    await db.clearAll();
    server(() => json([]));
    await init('zoek-1');
    state.query = 'melk';
    state.list = 'Werk' as any;
    server((u) => json(u.startsWith('/api/tasks?done=1') ? [task('oud', { done: true, list: 'Werk' })] : []));
    await searchDone();
    expect(calls).toEqual(['/api/tasks?done=1&limit=50&offset=0&q=melk&list=Werk']);
    expect(state.doneHits).toMatchObject({ q: 'melk', list: 'Werk', status: 'ok', more: false });
    expect(state.doneHits!.tasks.map((t: any) => t.id)).toEqual(['oud']);
  });

  it('een 503 geeft status error, geen lege "niets gevonden"-uitkomst', async () => {
    state.query = 'melk';
    server(() => new Response('', { status: 503 }));
    await searchDone();
    expect(state.doneHits).toMatchObject({ q: 'melk', status: 'error', tasks: [] });
  });

  it('offline: status offline', async () => {
    state.query = 'melk';
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    await searchDone();
    expect(state.doneHits?.status).toBe('offline');
  });

  it('een trage oude vraag zet geen treffers over de nieuwe heen', async () => {
    let release!: (r: Response) => void;
    server((u) => (u.includes('q=me&') || u.endsWith('q=me') ? new Promise<Response>((r) => { release = r; }) : json([])));
    state.query = 'me';
    const slow = searchDone();
    state.query = 'melk';
    await searchDone();
    release(json([task('fout', { done: true })]));
    await slow;
    expect(state.doneHits).toMatchObject({ q: 'melk', status: 'ok', tasks: [] });
  });

  it('50 treffers: er is meer; Meer resultaten haalt de volgende pagina met offset', async () => {
    state.query = 'x';
    server((u) => json(u.includes('offset=0') ? Array.from({ length: 50 }, (_, i) => task(`p${i}`, { done: true })) : [task('laatste', { done: true })]));
    await searchDone();
    expect(state.doneHits?.more).toBe(true);
    await searchDone({ more: true });
    expect(calls.at(-1)).toContain('offset=50');
    expect(state.doneHits?.tasks).toHaveLength(51);
    expect(state.doneHits?.more).toBe(false);
  });

  it('wantDoneHits wacht op het typen: met 400 ms tussen letters één verzoek per letter, en alleen dat verzoek', async () => {
    vi.useFakeTimers();
    server(() => json([]));
    for (const q of ['m', 'me', 'mel', 'melk']) {
      state.query = q;
      expect(wantDoneHits()).toBeNull(); // nog geen antwoord voor deze zoekterm: render toont "bezig"
      await vi.advanceTimersByTimeAsync(400);
    }
    expect(calls).toHaveLength(4);
    expect(calls.every((u) => u.startsWith('/api/tasks?done=1&limit=50'))).toBe(true);
    expect(wantDoneHits()).toMatchObject({ q: 'melk', status: 'ok' });
  });

  it('een gewone verversing tijdens het zoeken ververst ook de afgeronde treffers', async () => {
    state.query = 'melk';
    server(() => json([]));
    await searchDone();
    server((u) => json(u === '/api/tasks' ? [task('open')] : u.startsWith('/api/tasks?done=1&limit=50') ? [task('elders', { done: true })] : []));
    await load();
    await vi.waitFor(() => expect(state.doneHits?.tasks.map((t: any) => t.id)).toEqual(['elders']));
  });
});

describe('eerste gebruik (Q-81)', () => {
  const mem = new Map<string, string>();
  vi.stubGlobal('localStorage', { getItem: (k: string) => mem.get(k) ?? null, setItem: (k: string, v: string) => { mem.set(k, v); } });
  beforeEach(() => { state.open = []; state.done = []; state.sharedDone = []; });

  it('leeg account na een geslaagde ronde: beginner; de eerste taak geeft één keer de tip', async () => {
    await db.clearAll();
    server(() => json([]));
    await init('nieuw-1');
    await vi.waitFor(() => expect(state.firstUse).toBe('beginner'));
    addTask('Melk kopen', null, 'Inbox');
    expect(state.firstUse).toBe('known');
    expect(state.tipOpenTask).toBe(true);
  });

  it('een account met alleen afgeronde taken is geen beginner', async () => {
    await db.clearAll();
    server((u) => json(u === '/api/tasks?done=1&limit=1' ? [task('klaar', { done: true })] : []));
    await init('oud-1');
    await vi.waitFor(() => expect(state.firstUse).toBe('known'));
  });

  it('mislukt laden: nog geen begintip', async () => {
    await db.clearAll();
    server(() => new Response('', { status: 503 }));
    await init('kapot-1');
    expect(state.firstUse).toBe('unknown');
  });
});
