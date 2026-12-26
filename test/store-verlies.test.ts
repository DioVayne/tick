import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { NepIdb } from './nep-idb';

// Q-100: wijzigingen die verloren gingen. Elke `tab()` is een eigen kopie van store.js en db.js op dezelfde nep-IndexedDB.
const reply = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
const html = (status: number) => new Response('<html>even wachten</html>', { status, headers: { 'content-type': 'text/html' } });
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

describe('tijdelijke weigering (3)', () => {
  for (const [name, res] of [
    ['429', () => reply({ error: 'x' }, 429)], ['408', () => html(408)], ['425', () => html(425)],
    ['403 zonder Tick-fout', () => html(403)], ['404 zonder Tick-fout', () => html(404)],
  ] as const) {
    it(`${name}: niets vervalt; de volgende ronde stuurt alles op volgorde`, async () => {
      const { store, db, errors } = await tab();
      await store.init('u1');
      const online = answer;
      answer = (m, p, b) => (m === 'PATCH' ? res() : online(m, p, b));
      await store.update('a', { title: '1' });
      await store.update('b', { title: '2' });
      expect(await db.outboxAll()).toHaveLength(2);
      expect(errors).toEqual([]);
      answer = online;
      calls = [];
      await store.load();
      expect(sent('PATCH').map((c) => c.body.title)).toEqual(['1', '2']);
      expect(await db.outboxAll()).toEqual([]);
    });
  }

  it('een 403 of 404 van Tick zelf (met key) vervalt nog steeds', async () => {
    const { store, db, errors } = await tab();
    await store.init('u1');
    const online = answer;
    answer = (m, p, b) => (m === 'PATCH' ? reply({ error: 'x', key: p.endsWith('a') ? 'err.claimed' : 'err.not_found' }, p.endsWith('a') ? 403 : 404) : online(m, p, b));
    await store.update('a', { title: '1' });
    await store.update('b', { title: '2' });
    expect(await db.outboxAll()).toEqual([]);
    expect(errors).toHaveLength(1); // de 404 vervalt stil
  });
});

describe('een tweede tabblad na een accountwissel (4)', () => {
  it('stuurt, haalt en bewaart niets meer, en laadt opnieuw', async () => {
    const one = await tab();
    await one.store.init('a');
    const two = await tab();
    await two.store.init('b'); // het andere tabblad: a uit, b in
    calls = [];
    await one.store.load();
    expect(calls).toEqual([]);
    await one.store.update('a', { title: 'van a' });
    await one.store.sync();
    await one.store.refreshInvites();
    expect(calls).toEqual([]);
    expect(await two.db.outboxAll()).toEqual([]);
    expect((globalThis as any).location.reload).toHaveBeenCalled();
    await two.store.load(); // het tabblad van b werkt gewoon door
    expect(sent('GET').map((c) => c.path)).toContain('/api/tasks');
  });

  it('wisselt het account terwijl een ronde loopt, dan komt het antwoord niet in beeld of in de kopie', async () => {
    const one = await tab();
    await one.store.init('a');
    const two = await tab();
    const online = answer;
    let switched: Promise<unknown> | undefined;
    vi.mocked(fetch).mockImplementation(async (input: any, opts: any) => {
      await (switched ??= (async () => { await two.db.clearAll(); await two.db.kvSet('owner', 'b'); })());
      return String(input) === '/api/tasks' ? reply([task('van-b')]) : online(opts?.method ?? 'GET', String(input), null);
    });
    await one.store.load();
    expect(one.store.state.open.map((t: any) => t.id)).toEqual(['a', 'b']);
    expect(await two.db.kvGet('open')).toBeUndefined();
  });
});

describe('uitloggen: eerst versturen (7)', () => {
  it('sendAll stuurt ook een wijziging die net gemaakt is, en geeft hoeveel er overblijft', async () => {
    const { store } = await tab();
    await store.init('u1');
    store.update('a', { title: 'net getypt' });
    expect(await store.sendAll()).toBe(0);
    expect(sent('PATCH')).toHaveLength(1);
    const online = answer;
    answer = (m, p, b) => (m === 'PATCH' ? reply({ error: 'stuk' }, 500) : online(m, p, b));
    store.update('a', { title: 'x' });
    expect(await store.sendAll()).toBe(1);
  });
  it('een server die niet antwoordt, houdt uitloggen niet eindeloos op', async () => {
    const { store } = await tab();
    await store.init('u1');
    vi.mocked(fetch).mockImplementation(() => new Promise(() => {}));
    store.update('a', { title: 'x' });
    expect(await store.sendAll(30)).toBe(1);
  });
});

describe('kleine punten', () => {
  it('stuurde een ander tabblad mijn wijziging, dan haalt dit tabblad de lijst op', async () => {
    const one = await tab();
    await one.store.init('u1');
    const two = await tab();
    await two.store.init('u1');
    const online = answer;
    answer = () => { throw new TypeError('offline'); };
    await one.store.update('a', { title: 'van een' });
    answer = online;
    await two.store.load();
    expect(sent('PATCH').at(-1)!.body.title).toBe('van een');
    calls = [];
    await one.store.update('b', { title: 'ook' }); // een lichte wijziging: anders alleen het antwoord erop
    expect(sent('GET').map((c) => c.path)).toContain('/api/tasks');
    calls = [];
    await one.store.update('b', { title: 'nog een' });
    expect(sent('GET')).toEqual([]); // en daarna weer licht
  });

  it('een hier gemaakte lijst die elders verwijderd is, komt niet terug', async () => {
    const { store } = await tab();
    let lists = [{ name: 'Inbox' }];
    const base = answer;
    answer = (m, p, b) => (p === '/api/lists' && m === 'GET' ? reply(lists) : base(m, p, b));
    await store.init('u1');
    const online = answer;
    answer = () => { throw new TypeError('offline'); };
    store.createList('Vakantie');
    await store.load();
    answer = (m, p, b) => (p === '/api/lists' && m === 'POST' ? reply({ error: 'x' }, 500) : online(m, p, b));
    await store.load();
    expect(store.listNames()).toContain('Vakantie'); // nog niet bij de server: blijft in beeld
    lists = [{ name: 'Inbox' }, { name: 'Vakantie' }];
    answer = online;
    await store.load();
    expect(store.listNames()).toContain('Vakantie');
    lists = [{ name: 'Inbox' }];
    await store.load();
    expect(store.listNames()).not.toContain('Vakantie');
  });

  describe('een lijst op het scherm die elders verandert (Q-104)', () => {
    const inbox = { name: 'Inbox', id: '000000000000' };
    const werk = { name: 'Werk', id: 'aaaaaaaaaaaa' };
    let lists: unknown[];
    let open: unknown[];
    async function opened() {
      lists = [inbox, werk];
      open = [task('a'), task('w', { list: 'Werk' })];
      answer = (m, p, b) => {
        if (m === 'POST' && p === '/api/tasks') return reply({ ...task(b.id), ...b }, 201);
        if (m !== 'GET') return reply({});
        return reply(p === '/api/lists' ? lists : p === '/api/tasks' ? open : []);
      };
      const t = await tab();
      await t.store.init('u1');
      t.store.state.list = 'Werk' as never;
      const heard: unknown[] = [];
      t.store.on('lists', (nameNow: (n: string | null) => string | null) => { heard.push([nameNow('Werk'), nameNow('Inbox'), nameNow(null)]); });
      return { ...t, heard };
    }

    it('een nieuwe naam: het scherm gaat mee, ook na nog een ronde', async () => {
      const { store, heard } = await opened();
      store.state.done = [task('d', { list: 'Werk', done: true })] as never;
      lists = [inbox, { ...werk, name: 'Kantoor' }];
      open = [task('w', { list: 'Kantoor' })];
      await store.load();
      expect(store.state.list).toBe('Kantoor');
      expect(store.listNames()).toEqual(['Inbox', 'Kantoor']); // ook niet via een oude afgeronde taak
      expect(heard).toEqual([['Kantoor', 'Inbox', null]]);
      await store.load();
      expect(store.state.list).toBe('Kantoor');
      expect(heard).toHaveLength(1);
    });

    it('verwijderd: het scherm wordt Alle, en de lijst komt niet terug', async () => {
      const { store, heard } = await opened();
      store.state.done = [task('d', { list: 'Werk', done: true })] as never;
      lists = [inbox];
      open = [task('w')];
      await store.load();
      expect(store.state.list).toBeNull();
      expect(store.listNames()).toEqual(['Inbox']);
      expect(heard).toEqual([[null, 'Inbox', null]]);
    });

    it('kwamen de taken van vlak vóór het verwijderen, dan beslist de volgende ronde', async () => {
      const { store } = await opened();
      lists = [inbox];
      await store.load();
      expect(store.state.list).toBe('Werk');
      open = [task('w')];
      await store.load();
      expect(store.state.list).toBeNull();
    });

    it('ook in een lichte ronde: de taken gaan mee naar de nieuwe naam', async () => {
      const { store } = await opened();
      lists = [inbox, { ...werk, name: 'Kantoor' }];
      store.addTask('nieuw', null, 'Onbekend'); // vraagt alleen de lijsten op
      await vi.waitFor(() => expect(store.state.list).toBe('Kantoor'));
      expect(store.taskById('w').list).toBe('Kantoor');
    });

    it('een taak die offline wachtte, gaat met de id naar de server; de lijst die hij zo maakt, blijft op het scherm', async () => {
      const { store, db } = await opened();
      const online = answer;
      answer = () => { throw new TypeError('offline'); };
      store.addTask('onderweg', null, 'Werk');
      await vi.waitFor(async () => expect(await db.outboxAll()).toHaveLength(1));
      await store.load();
      expect(store.state.list).toBe('Werk');
      lists = [inbox, { name: 'Werk', id: 'bbbbbbbbbbbb' }]; // de server maakte hem op naam opnieuw
      open = [task('o', { title: 'onderweg', list: 'Werk' })];
      answer = online;
      await store.load();
      expect(sent('POST').at(-1)!.body).toMatchObject({ title: 'onderweg', list: 'Werk', list_id: 'aaaaaaaaaaaa' });
      expect(store.state.list).toBe('Werk');
    });

    it('een net gemaakte lijst en een eigen hernoeming die nog wacht, blijven staan', async () => {
      const { store } = await opened();
      const online = answer;
      answer = (m, p, b) => (m === 'POST' ? reply({ error: 'stuk' }, 500) : online(m, p, b));
      await store.renameList('Werk', 'Klus');
      await store.load();
      expect(store.state.list).toBe('Klus');
      store.state.list = store.createList('Vers') as never;
      await store.load();
      expect(store.state.list).toBe('Vers');
    });

    it('lijsten niet opgehaald, of een server zonder ids: niets verandert', async () => {
      const { store } = await opened();
      const online = answer;
      open = [];
      answer = (m, p, b) => (p === '/api/lists' ? reply({ error: 'stuk' }, 500) : online(m, p, b));
      await store.load();
      expect(store.state.list).toBe('Werk');
      lists = [{ name: 'Inbox' }];
      answer = online;
      await store.load();
      expect(store.state.list).toBe('Werk');
    });
  });
});
