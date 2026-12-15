import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

// Q-81: een update van de service worker is alles of niets. Ontbreekt één bestand (of stuurt de server naar de inlog),
// dan mislukt de installatie en blijft de vorige versie met haar cache werken. Opruimen raakt alleen tick-shell-caches.
const handlers = new Map<string, (e: any) => void>();
const stores = new Map<string, Map<string, Response>>();
let skipped = 0;

const fakeCaches = {
  open: async (name: string) => {
    if (!stores.has(name)) stores.set(name, new Map());
    const m = stores.get(name)!;
    return { put: async (k: string, r: Response) => { m.set(k, r); }, match: async (k: string) => m.get(k) };
  },
  keys: async () => [...stores.keys()],
  delete: async (name: string) => stores.delete(name),
};

beforeAll(async () => {
  vi.stubGlobal('importScripts', () => {});
  vi.stubGlobal('caches', fakeCaches);
  vi.stubGlobal('clients', { matchAll: async () => [], claim: async () => {} });
  vi.stubGlobal('skipWaiting', async () => { skipped++; });
  const add = vi.spyOn(globalThis, 'addEventListener').mockImplementation(((type: string, fn: any) => { handlers.set(type, fn); }) as any);
  try {
    // @ts-expect-error -- sw.js is een klassiek script zonder exports
    await import('../public/sw.js');
  } finally { add.mockRestore(); }
});

beforeEach(() => { stores.clear(); skipped = 0; });
afterEach(() => { vi.restoreAllMocks(); });

const ok = () => Object.assign(new Response('x', { status: 200 }), {});
function basic(res: Response, redirected = false) {
  Object.defineProperty(res, 'type', { value: 'basic' });
  Object.defineProperty(res, 'redirected', { value: redirected });
  return res;
}

async function run(type: string) {
  let wait: Promise<unknown> = Promise.resolve();
  handlers.get(type)!({ waitUntil: (p: Promise<unknown>) => { wait = p; } });
  return wait;
}

const current = () => [...stores.keys()].find((k) => k.startsWith('tick-shell-v') && k !== 'tick-shell-v1')!;

describe('service worker: veilige update (Q-81)', () => {
  it('alle bestanden binnen: de nieuwe cache is compleet en de worker neemt het over', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => basic(ok()));
    await run('install');
    expect(skipped).toBe(1);
    expect((await fakeCaches.open(current())).match('/store.js')).toBeTruthy();
  });

  it('één bestand ontbreekt: de installatie mislukt, zonder halve cache en zonder over te nemen', async () => {
    await fakeCaches.open('tick-shell-v1'); // de vorige, werkende versie
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (p) => (String(p) === '/store.js' ? basic(new Response('', { status: 503 })) : basic(ok())));
    await expect(run('install')).rejects.toThrow('/store.js');
    expect(skipped).toBe(0);
    expect([...stores.keys()]).toEqual(['tick-shell-v1']);
  });

  it('geen verbinding voor één bestand: ook dan mislukt de installatie', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (p) => {
      if (String(p) === '/render.js') throw new TypeError('Failed to fetch');
      return basic(ok());
    });
    await expect(run('install')).rejects.toThrow();
    expect(skipped).toBe(0);
  });

  it('een doorverwijzing naar de inlog telt als ontbrekend', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (p) => basic(ok(), String(p) === '/'));
    await expect(run('install')).rejects.toThrow();
  });

  it('na activeren: alleen oude tick-shell-caches weg, andere caches blijven', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => basic(ok()));
    await fakeCaches.open('tick-shell-v1');
    await fakeCaches.open('iets-anders');
    await run('install');
    await run('activate');
    expect([...stores.keys()].sort()).toEqual(['iets-anders', current()].sort());
  });
});
