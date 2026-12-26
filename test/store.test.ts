import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
// De Workers-runtime heeft geen IndexedDB: db.js valt dan terug op geheugen, en dat lezen we hier uit.
import { nextOccurrence } from '../public/repeat.js';
import * as db from '../public/db.js';
import { addTask, claim, createList, deleteList, doneInList, ensureOwner, init, load, markReviewed, on, refreshInvites, renameList, sharedOf, skippedLists, staleNow, state, toHttp, sync, toggleDone, update } from '../public/store.js';

describe('store: lijst-ops', () => {
  it('een nieuwe lege lijst gaat via de outbox naar de server, en hernoemen en verwijderen gaan mee', async () => {
    const clear = async () => { for (const op of await db.outboxAll()) await db.outboxDelete(op.seq); };
    await clear();
    state.extraLists = [];
    expect(createList('Nieuw ')).toBe('Nieuw');
    expect(state.extraLists).toEqual(['Nieuw']);
    expect(createList('nieuw')).toBe('Nieuw'); // bestaande schrijfwijze wint, geen tweede op
    await renameList('Nieuw', 'Anders');
    expect(state.extraLists).toEqual(['Anders']);
    await deleteList('Anders', 'inbox');
    expect(state.extraLists).toEqual([]);
    expect((await db.outboxAll()).map((op: { type: string }) => op.type)).toEqual(['list-create', 'list-rename', 'list-delete']);
    await clear();
  });

  it('een lege lijst die alleen de server kent, blijft bij hernoemen bestaan onder de nieuwe naam', async () => {
    const clear = async () => { for (const op of await db.outboxAll()) await db.outboxDelete(op.seq); };
    await clear();
    state.extraLists = [];
    state.serverLists = [{ name: 'Inbox', open: 0 }, { name: 'Leeg', open: 0 }] as any;
    await renameList('Leeg', 'Ander');
    expect(state.serverLists.map((l: { name: string }) => l.name)).toEqual(['Inbox']);
    expect(state.extraLists).toEqual(['Ander']);
    state.serverLists = [];
    state.extraLists = [];
    await clear();
  });
});

describe('store: herhalende taken', () => {
  const rep = (at: string) => ({ rule: 'FREQ=WEEKLY', start: at, at });
  const setup = (at: string, id = 'r1') => {
    state.open = [{ id, title: 'Plant water', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: at, notified: true, location: null, location_notified: false, repeat: rep(at) }] as any;
    state.done = [];
    state.justDone.clear();
  };

  it('afvinken van een herhalende taak schuift lokaal door en zet occurrence en een actie-id in de outbox', async () => {
    const oudeAt = '2030-01-07T09:00:00.000Z';
    setup(oudeAt);
    for (const op of await db.outboxAll()) await db.outboxDelete(op.seq);
    await toggleDone(state.open[0]);
    const t = state.open[0] as any;
    expect(t.done).toBe(false);
    expect(t.remind_at).toBe('2030-01-14T09:00:00.000Z');
    expect(t.repeat.at).toBe('2030-01-14T09:00:00.000Z');
    expect(t.notified).toBe(false);
    const body = (await db.outboxAll())[0].body;
    expect(body).toEqual({ done: true, occurrence: oudeAt, action: expect.any(String), at: expect.any(String) });
    expect(state.justDone.get('r1')!.action).toBe(body.action);
    // Het moment van de tik, zodat de server (als het pas later aankomt) vanaf dan doorschuift, zoals hier lokaal.
    expect(Math.abs(Date.parse(body.at) - Date.now())).toBeLessThan(5000);
    expect(t).not.toHaveProperty('at');
  });

  it('een subtaak van een herhalende taak stuurt de keer van de parent mee, ook bij ongedaan maken', async () => {
    const at = '2030-01-07T09:00:00.000Z';
    setup(at, 'p1');
    (state.open as any[]).push({ id: 'k1', title: 'Sub', list: 'Inbox', parent_id: 'p1', position: 0, done: false, done_at: null, remind_at: null, notified: false, location: null, location_notified: false, repeat: null } as any);
    for (const op of await db.outboxAll()) await db.outboxDelete(op.seq);
    await toggleDone(state.open[1]);
    await toggleDone((state.open as any[]).find((x) => x.id === 'k1'));
    expect((await db.outboxAll()).map((op: { body: any }) => op.body)).toEqual([{ done: true, occurrence: at }, { done: false, occurrence: at }]);
    for (const op of await db.outboxAll()) await db.outboxDelete(op.seq);
  });

  it('een subtaak-tik voor een andere keer van de parent (uit de outbox, na verversen) doet lokaal niets', async () => {
    setup('2030-01-14T09:00:00.000Z', 'p2');
    (state.open as any[]).push({ id: 'k2', title: 'Sub', list: 'Inbox', parent_id: 'p2', position: 0, done: false, done_at: null, remind_at: null, notified: false, location: null, location_notified: false, repeat: null } as any);
    await update('k2', { done: true, occurrence: '2030-01-07T09:00:00.000Z' });
    expect((state.open.find((x: any) => x.id === 'k2') as any)?.done).toBe(false);
    await update('k2', { done: true, occurrence: '2030-01-14T09:00:00.000Z' });
    expect(([...state.open, ...state.done] as any[]).find((x) => x.id === 'k2')?.done).toBe(true);
    for (const op of await db.outboxAll()) await db.outboxDelete(op.seq);
  });

  it('nogmaals tikken binnen het venster zet de oude stand terug', async () => {
    const oudeAt = '2030-01-07T09:00:00.000Z';
    setup(oudeAt, 'r2');
    await toggleDone(state.open[0]);
    await toggleDone(state.open[0]);
    const t = state.open[0] as any;
    expect(t.remind_at).toBe(oudeAt);
    expect(t.repeat.at).toBe(oudeAt);
    expect(t.notified).toBe(true);
  });

  it('twee keer doorschuiven en dan ongedaan maken zet de laatste stap terug, met het actie-id van die stap in de outbox', async () => {
    const oudeAt = '2030-01-07T09:00:00.000Z';
    setup(oudeAt, 'r5');
    await toggleDone(state.open[0]);
    // Het venster van 3 s is voorbij: de volgende tik is een nieuwe stap.
    clearTimeout(state.justDone.get('r5')!.timer);
    state.justDone.clear();
    await toggleDone(state.open[0]);
    const t = state.open[0] as any;
    expect(t.repeat.at).toBe('2030-01-21T09:00:00.000Z');
    for (const op of await db.outboxAll()) await db.outboxDelete(op.seq);
    const action = state.justDone.get('r5')!.action;
    await toggleDone(state.open[0]);
    expect(t.repeat.at).toBe('2030-01-14T09:00:00.000Z');
    expect(t.remind_at).toBe('2030-01-14T09:00:00.000Z');
    expect((await db.outboxAll())[0].body).toEqual({ done: false, undo: action });
  });

  it('remind_at null wist het ritme, ook als er tegelijk een repeat-regel staat', async () => {
    setup('2030-01-07T09:00:00.000Z', 'r3');
    await update('r3', { remind_at: null, repeat: 'FREQ=DAILY' });
    const t = state.open[0] as any;
    expect(t.repeat).toBeNull();
    expect(t.remind_at).toBeNull();
  });

  it('een lokaal gekozen ritme rekent start en at uit met de engine', async () => {
    const start = '2030-01-07T09:00:00.000Z';
    state.open = [{ id: 'r4', title: 'X', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: start, notified: true, location: null, location_notified: false, repeat: null }] as any;
    await update('r4', { repeat: 'FREQ=WEEKLY;INTERVAL=1' });
    const t = state.open[0] as any;
    expect(t.repeat.rule).toBe('FREQ=WEEKLY');
    expect(t.repeat.start).toBe(start);
    expect(t.repeat.at).toBe(nextOccurrence('FREQ=WEEKLY', start, Date.now() - 1));
    expect(t.remind_at).toBe(t.repeat.at);
    expect(t.notified).toBe(false);
  });

  it('een ritme zonder tijd: de start die hier gekozen is (vandaag op de standaardtijd) gaat mee naar de server', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));
    await db.clearAll();
    state.open = [];
    const id = addTask('planten', null, 'Inbox', { repeat: 'FREQ=WEEKLY' });
    const made = state.open[0] as any;
    expect(made.repeat.start).toEqual(expect.any(String));
    await vi.waitFor(async () => expect(await db.outboxAll()).toHaveLength(1));
    expect(((await db.outboxAll()) as any[])[0].body).toMatchObject({ id, repeat: 'FREQ=WEEKLY', remind_at: made.repeat.start });
    state.open = [{ id: 'r5', title: 'X', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: null, notified: false, location: null, location_notified: false, repeat: null }] as any;
    await update('r5', { repeat: 'FREQ=DAILY' });
    expect(((await db.outboxAll()) as any[]).at(-1).body).toEqual({ repeat: 'FREQ=DAILY', remind_at: (state.open[0] as any).repeat.start });
    // De taak van een ander: de server neemt diens standaardtijd en zone, die hier niet bekend zijn. Dus geen start mee.
    state.open.push({ id: 'r6', title: 'Y', user_id: 'iemand-anders', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, remind_at: null, repeat: null } as never);
    await update('r6', { repeat: 'FREQ=DAILY' });
    expect(((await db.outboxAll()) as any[]).at(-1).body).toEqual({ repeat: 'FREQ=DAILY' });
    // Met een tijd, of bij uitzetten, blijft de wijziging zoals hij was.
    await update('r5', { repeat: 'FREQ=WEEKLY' });
    expect(((await db.outboxAll()) as any[]).at(-1).body).toEqual({ repeat: 'FREQ=WEEKLY' });
    await update('r5', { repeat: null });
    expect(((await db.outboxAll()) as any[]).at(-1).body).toEqual({ repeat: null });
    spy.mockRestore();
    await db.clearAll();
    state.open = [];
  });
});

describe('store: lokale gegevens per gebruiker', () => {
  it('een andere gebruiker dan in de cache: cache en outbox eerst wissen', async () => {
    await db.kvSet('owner', 'user-a'); await db.kvSet('open', [{ id: 'x' }]); await db.outboxAdd({ type: 'update', id: 'x', body: {} });
    expect(await ensureOwner('user-b')).toBe(true);
    expect(await db.kvGet('open')).toBeUndefined(); expect(await db.outboxAll()).toEqual([]); expect(await db.kvGet('owner')).toBe('user-b');
    expect(await ensureOwner('user-b')).toBe(false);
  });

  it('een cache van vóór de update (zonder eigenaar) wordt gewist', async () => {
    await db.clearAll(); await db.kvSet('open', [{ id: 'y' }]);
    expect(await ensureOwner('user-a')).toBe(true); expect(await db.kvGet('open')).toBeUndefined();
  });

  it('sync tijdens init wacht op de eigenaarscontrole: de outbox van de vorige gebruiker gaat nooit naar de server', async () => {
    await db.clearAll(); await db.kvSet('owner', 'user-y'); await db.kvSet('open', [{ id: 'oud' }]);
    await db.outboxAdd({ type: 'update', id: 'oud', body: { title: 'van y' } });
    const calls: string[] = [];
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
      calls.push(`${opts?.method ?? 'GET'} ${String(input)}`);
      return new Response('[]', { status: 200, headers: { 'content-type': 'application/json' } });
    });
    try {
      await Promise.all([init('user-z'), sync()]);
    } finally { spy.mockRestore(); }
    expect(calls.filter((c) => !c.startsWith('GET'))).toEqual([]);
    expect(await db.outboxAll()).toEqual([]);
    expect(state.open).toEqual([]);
    expect(await db.kvGet('owner')).toBe('user-z');
  });
});

describe('store: push-abonnement bij een eigenaarwissel', () => {
  // Stubt navigator.serviceWorker met een abonnement waarvan we unsubscribe tellen.
  const stubPush = () => {
    const unsubscribe = vi.fn(async () => true);
    const subscription = { unsubscribe };
    vi.stubGlobal('navigator', {
      serviceWorker: { ready: Promise.resolve({ pushManager: { getSubscription: async () => subscription } }) },
    });
    return unsubscribe;
  };
  afterEach(() => { vi.unstubAllGlobals(); });

  it('een wissel van user-a naar user-b meldt het push-abonnement van de browser af', async () => {
    const unsubscribe = stubPush();
    await db.clearAll(); await db.kvSet('owner', 'user-a');
    expect(await ensureOwner('user-b')).toBe(true);
    expect(unsubscribe).toHaveBeenCalledTimes(1);
  });

  it('zonder vorige eigenaar (cache van vóór de update) blijft het abonnement staan', async () => {
    const unsubscribe = stubPush();
    await db.clearAll();
    expect(await ensureOwner('user-a')).toBe(true);
    expect(unsubscribe).not.toHaveBeenCalled();
  });

  it('dezelfde eigenaar: het abonnement blijft staan', async () => {
    const unsubscribe = stubPush();
    await db.clearAll(); await db.kvSet('owner', 'user-a');
    expect(await ensureOwner('user-a')).toBe(false);
    expect(unsubscribe).not.toHaveBeenCalled();
  });

  it('een service worker die nooit klaar is, houdt de wissel niet tegen', async () => {
    vi.stubGlobal('navigator', { serviceWorker: { ready: new Promise(() => {}) } });
    await db.clearAll(); await db.kvSet('owner', 'user-a');
    expect(await ensureOwner('user-b')).toBe(true);
    expect(await db.kvGet('owner')).toBe('user-b');
  });
});

describe('store: verversen', () => {
  const fakeServer = (delayMs = 0) => {
    const calls: string[] = [];
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
      calls.push(`${opts?.method ?? 'GET'} ${String(input)}`);
      await new Promise((r) => setTimeout(r, delayMs));
      return new Response('[]', { status: 200, headers: { 'content-type': 'application/json' } });
    });
    return { calls, spy };
  };
  afterEach(() => vi.restoreAllMocks());
  // Echt ingelogd zijn: een store waarvan de lokale opslag van een ander is, doet niets (Q-100, stillOwner).
  beforeAll(async () => {
    const { spy } = fakeServer();
    await db.clearAll();
    try { await init('user-load'); } finally { spy.mockRestore(); }
  });

  it('een wijziging uit de outbox draagt at (gemaakt) en sent (verstuurd): de nieuwste wint op de server', async () => {
    state.open = [{ id: 'n1', title: 'n1', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null }] as any;
    const bodies: any[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input: any, opts: any) => {
      if (opts?.method === 'PATCH') bodies.push(JSON.parse(opts.body));
      return new Response('[]', { status: 200, headers: { 'content-type': 'application/json' } });
    });
    const before = Date.now();
    await update('n1', { remind_at: '2099-10-23T08:00:00.000Z' });
    expect(bodies).toHaveLength(1);
    expect(bodies[0].remind_at).toBe('2099-10-23T08:00:00.000Z');
    expect(Date.parse(bodies[0].at)).toBeGreaterThanOrEqual(before);
    expect(Date.parse(bodies[0].sent)).toBeGreaterThanOrEqual(Date.parse(bodies[0].at));
    // De outbox bewaart alleen de wijziging; at komt uit op.at, een eigen at (afvinktik) gaat voor.
    expect(toHttp({ type: 'update', id: 'n1', body: { title: 'x' }, at: '2026-12-03T10:00:00.000Z' }))
      .toEqual(['PATCH', '/api/tasks/n1', { title: 'x', at: '2026-12-03T10:00:00.000Z' }]);
    expect(toHttp({ type: 'update', id: 'n1', body: { done: true, at: '2026-12-03T09:00:00.000Z' }, at: '2026-12-03T10:00:00.000Z' })[2])
      .toEqual({ done: true, at: '2026-12-03T09:00:00.000Z' });
    state.open = [];
  });

  it('drie snelle zware wijzigingen geven hoogstens twee keer GET /api/tasks, en alle PATCHes gaan mee', async () => {
    await db.clearAll(); await ensureOwner('user-load');
    state.open = ['l1', 'l2', 'l3'].map((id, i) => ({ id, title: id, list: 'Inbox', parent_id: null, position: i, done: false, done_at: null })) as any;
    const { calls } = fakeServer(20);
    await Promise.all(['l1', 'l2', 'l3'].map((id) => update(id, { list: 'Werk' })));
    expect(calls.filter((c) => c === 'GET /api/tasks')).toHaveLength(2);
    expect(calls.filter((c) => c.startsWith('PATCH'))).toHaveLength(3);
    // Na een eigen wijziging niet de uitnodigingen (die haalt de poll en elke volledige ronde).
    expect(calls.filter((c) => c.includes('/incoming'))).toEqual([]);
    expect(await db.outboxAll()).toEqual([]);
  });

  it('een lichte wijziging (titel) haalt geen takenlijst op: het antwoord van de server gaat in de taak', async () => {
    await db.clearAll(); await ensureOwner('user-load');
    state.open = [{ id: 'k1', title: 'oud', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null, updated_at: 'x' }] as any;
    const calls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
      calls.push(`${opts?.method ?? 'GET'} ${String(input)}`);
      // De server zet de titel zoals hij hem bewaarde en vult zelf updated_at in.
      const body = opts?.method === 'PATCH' ? { ...(state.open[0] as any), title: 'nieuw (server)', updated_at: 'y' } : [];
      return new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } });
    });
    await Promise.all([update('k1', { title: 'nieuw' }), update('k1', { pinned: true })]);
    expect(calls.filter((c) => c.startsWith('GET'))).toEqual([]);
    expect(calls.filter((c) => c.startsWith('PATCH'))).toHaveLength(2);
    expect(state.open[0]).toMatchObject({ title: 'nieuw (server)', updated_at: 'y' });
    // De lokale kopie volgt (voor offline openen).
    expect((await db.kvGet('open'))[0]).toMatchObject({ title: 'nieuw (server)' });
  });

  it('mislukt een lichte wijziging, dan toch de hele takenlijst', async () => {
    await db.clearAll(); await ensureOwner('user-load');
    state.open = [{ id: 'k2', title: 'oud', list: 'Inbox', parent_id: null, position: 0, done: false, done_at: null }] as any;
    const calls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any, opts: any) => {
      calls.push(`${opts?.method ?? 'GET'} ${String(input)}`);
      if (opts?.method === 'PATCH') return new Response(JSON.stringify({ error: 'nee' }), { status: 400, headers: { 'content-type': 'application/json' } });
      return new Response('[]', { status: 200, headers: { 'content-type': 'application/json' } });
    });
    await update('k2', { title: 'nieuw' });
    expect(calls).toContain('GET /api/tasks');
    expect(state.open).toEqual([]); // de stand van de server
  });

  it('een mislukte ronde houdt de volgende rondes niet tegen', async () => {
    const { calls } = fakeServer(20);
    let fail = true;
    on('change', () => { if (fail) throw new Error('kapot'); });
    const first = load();
    const queued = load(); // wacht op de mislukte ronde
    await expect(first).rejects.toThrow('kapot');
    fail = false;
    await queued;
    const later = load();
    const after = load(); // tijdens een ronde: precies één nieuwe erachteraan
    await Promise.all([later, after]);
    expect(calls.filter((c) => c === 'GET /api/tasks')).toHaveLength(4);
  });

  it('de verzoeken van één ronde starten tegelijk', async () => {
    const { calls } = fakeServer(30);
    const done = load();
    await new Promise((r) => setTimeout(r, 10));
    expect(calls).toEqual(expect.arrayContaining(['GET /api/tasks', 'GET /api/lists', 'GET /api/shares/incoming']));
    await done;
  });
});

describe('store: uitnodigingen pollen', () => {
  afterEach(() => vi.restoreAllMocks());
  const serve = (invites: unknown, listInvites: unknown) => {
    const calls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any) => {
      const url = String(input);
      calls.push(url);
      const body = url.includes('/api/shares/incoming') ? invites : url.includes('/api/shared-lists/incoming') ? listInvites : [];
      return new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } });
    });
    return calls;
  };

  it('haalt alleen de twee uitnodigingslijsten op en tekent opnieuw bij een nieuwe uitnodiging', async () => {
    state.invites = [];
    state.listInvites = [];
    const invite = { id: 's1', task_id: 't1', title: 'Samen boodschappen', from_name: 'Een' };
    const calls = serve([invite], []);
    let changes = 0;
    on('change', () => { changes++; });
    await refreshInvites();
    expect(calls).toHaveLength(2);
    expect(calls.every((u) => u.includes('/incoming'))).toBe(true);
    expect(state.invites).toEqual([invite]);
    expect(changes).toBe(1);
    await refreshInvites(); // niets nieuws: niet opnieuw tekenen
    expect(changes).toBe(1);
  });

  it('offline blijft de oude stand staan', async () => {
    const invite = { id: 's2' };
    state.invites = [invite] as any;
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    await refreshInvites();
    expect(state.invites).toEqual([invite]);
    state.invites = [];
  });
});

describe('store: gedeelde lijsten', () => {
  const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } });
  const task = (id: string, extra: Record<string, unknown> = {}) => ({
    id, title: id, list: 'Boodschappen', parent_id: null, position: 0, done: false, done_at: null, shared_list: 'L1', claimed_by: null, done_by: null, watch: false, ...extra,
  });
  // Een server die niets terugzet: zo blijft de lokale stand staan en kunnen we hem bekijken.
  const quiet = () => vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('', { status: 503 }));
  const clear = async () => { for (const op of await db.outboxAll()) await db.outboxDelete(op.seq); };
  afterEach(() => vi.restoreAllMocks());
  // Elke test op zichzelf: eerst inloggen als 'me' (Ik), tegen een server zonder gegevens.
  beforeEach(async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => json([]));
    try { await init('me', 'Ik'); } finally { spy.mockRestore(); }
  });

  it('init kent de ingelogde gebruiker; sharedDone en listInvites komen van de server en sharedDone gaat in de cache', async () => {
    await db.clearAll();
    const shared = { id: 'L1', mine: true, owner: { id: 'me', name: 'Ik' }, members: [], notify_done: false };
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input: any) => {
      const url = String(input);
      if (url === '/api/tasks?shared_done=1') return json([task('sd1', { done: true, done_at: '2030-01-01T10:00:00.000Z' })]);
      if (url === '/api/shared-lists/incoming') return json([{ id: 'L9', name: 'Klus', from: { name: 'Bob' }, open: 2 }]);
      if (url === '/api/lists') return json([{ name: 'Inbox', open: 0 }, { name: 'Boodschappen', open: 0, id: 'L1', shared }]);
      return json([]);
    });
    await init('me', 'Ik');
    expect(state.sharedDone.map((t: any) => t.id)).toEqual(['sd1']);
    expect(state.listInvites).toEqual([{ id: 'L9', name: 'Klus', from: { name: 'Bob' }, open: 2 }]);
    expect(sharedOf('Boodschappen')).toEqual(shared);
    expect(sharedOf('Inbox')).toBeNull();
    expect((await db.kvGet('sharedDone')).map((t: any) => t.id)).toEqual(['sd1']);
  });

  it('doneInList combineert zonder dubbelen en sorteert op done_at', () => {
    state.justDone.clear();
    state.sharedDone = [
      task('a', { done: true, done_at: '2030-01-01T10:00:00.000Z' }),
      task('b', { done: true, done_at: '2030-01-03T10:00:00.000Z' }),
      task('weer-open', { done: true, done_at: '2030-01-05T10:00:00.000Z' }),
      task('elders', { list: 'Klus', done: true, done_at: '2030-01-06T10:00:00.000Z' }),
    ] as any;
    state.done = [task('b', { done: true, done_at: '2030-01-03T10:00:00.000Z' }), task('c', { done: true, done_at: '2030-01-02T10:00:00.000Z' })] as any;
    state.open = [
      task('d', { done: true, done_at: '2030-01-04T10:00:00.000Z' }), // lokaal afgevinkt
      task('e', { done: true, done_at: '2030-01-07T10:00:00.000Z' }), // net afgevinkt: nog in justDone
      task('sub', { parent_id: 'd', done: true, done_at: '2030-01-04T10:00:00.000Z' }),
      task('weer-open'), // lokaal heropend: niet meer afgevinkt
      task('f'),
    ] as any;
    state.justDone.set('e', { timer: 0, task: state.open[1] } as any);
    expect(doneInList('Boodschappen').map((t: any) => t.id)).toEqual(['d', 'b', 'c', 'a']);
    state.justDone.clear();
  });

  it('claim zet claimed_by lokaal en staat in de outbox', async () => {
    await clear();
    state.open = [task('c1')] as any;
    state.done = [];
    quiet();
    await claim('c1', true);
    expect((state.open[0] as any).claimed_by).toEqual({ id: 'me', name: 'Ik' });
    expect((await db.outboxAll()).map((op: any) => op.body)).toEqual([{ claimed: true }]);
    await claim('c1', false);
    expect((state.open[0] as any).claimed_by).toBeNull();
    await clear();
  });

  it('lokaal afvinken in een gedeelde lijst zet done_by', async () => {
    await clear();
    state.justDone.clear();
    state.open = [task('k1'), task('k1s', { parent_id: 'k1' })] as any;
    state.done = [];
    quiet();
    await toggleDone(state.open[0]);
    expect(state.open.map((t: any) => t.done_by)).toEqual([{ id: 'me', name: 'Ik' }, { id: 'me', name: 'Ik' }]);
    await toggleDone(state.open[0]); // ongedaan maken
    expect(state.open.map((t: any) => t.done_by)).toEqual([null, null]);
    await clear();
  });

  it('toggleDone op andermans taak op naam doet niets', async () => {
    await clear();
    state.justDone.clear();
    const bob = { id: 'bob', name: 'Bob' };
    state.open = [task('o1', { claimed_by: bob }), task('o1s', { parent_id: 'o1' })] as any;
    state.done = [];
    quiet();
    await toggleDone(state.open[0]);
    await toggleDone(state.open[1]); // subtaak: de ouder staat op naam van een ander
    expect(state.open.map((t: any) => t.done)).toEqual([false, false]);
    expect(state.justDone.size).toBe(0);
    expect(await db.outboxAll()).toEqual([]);
  });

  it('een lijst hernoemen past ook sharedDone aan', async () => {
    await clear();
    state.open = [];
    state.done = [];
    state.sharedDone = [task('h1', { done: true, done_at: '2030-01-01T10:00:00.000Z' })] as any;
    quiet();
    await renameList('Boodschappen', 'Winkel');
    expect(state.sharedDone.map((t: any) => t.list)).toEqual(['Winkel']);
    state.sharedDone = [];
    await clear();
  });

  it('een taak die een ander afvinkte (alleen in sharedDone) heropent meteen lokaal', async () => {
    await clear();
    state.justDone.clear();
    state.open = [];
    state.done = [];
    const bob = { id: 'bob', name: 'Bob' };
    state.sharedDone = [task('x1', { done: true, done_at: '2030-01-01T10:00:00.000Z', done_by: bob })] as any;
    quiet();
    expect(doneInList('Boodschappen').map((t: any) => t.id)).toEqual(['x1']);
    await toggleDone(state.sharedDone[0]);
    expect(doneInList('Boodschappen')).toEqual([]);
    expect(state.sharedDone).toEqual([]);
    expect(state.open.map((t: any) => [t.id, t.done, t.done_by])).toEqual([['x1', false, null]]);
    expect((await db.outboxAll()).map((op: any) => [op.id, op.body])).toEqual([['x1', { done: false }]]);
    state.open = [];
    await clear();
  });
});

describe('store: Tickmanager', () => {
  const clear = async () => { for (const op of await db.outboxAll()) await db.outboxDelete(op.seq); };
  const task = (id: string, list: string, created_at: string) => ({ id, title: id, list, parent_id: null, position: 0, done: false, done_at: null, remind_at: null, pinned: false, repeat: null, created_at, reviewed_at: null }) as any;

  it('markReviewed zet reviewed_at meteen en stuurt POST …/reviewed', async () => {
    await clear();
    state.open = [task('r1', 'Inbox', '2020-01-01T00:00:00.000Z')] as any;
    state.offline = true;
    await markReviewed('r1');
    expect((state.open[0] as any).reviewed_at).toBeTruthy();
    const ops = await db.outboxAll();
    expect(ops.map((o: { type: string; id: string }) => [o.type, o.id])).toEqual([['reviewed', 'r1']]);
    expect(toHttp(ops[0])).toEqual(['POST', '/api/tasks/r1/reviewed', {}]);
    state.offline = false;
    state.open = [];
    await clear();
  });

  it('staleNow slaat lijsten met review: false over', () => {
    state.open = [task('a', 'Ooit', '2020-01-01T00:00:00.000Z'), task('b', 'Inbox', '2020-01-01T00:00:00.000Z')] as any;
    state.serverLists = [{ name: 'Ooit', id: 'x', review: false, open: 1 }] as any;
    expect([...skippedLists()]).toEqual(['Ooit']);
    const prefs = { on: true, newDays: 14, seenDays: 30 };
    expect(staleNow(prefs).map((t: { id: string }) => t.id)).toEqual(['b']);
    expect(staleNow({ ...prefs, on: false })).toEqual([]);
    state.open = [];
    state.serverLists = [];
  });
});
