import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { call } from './helpers';

// Q-100 (6): alle modules van één pagina komen uit dezelfde versie. sw.js draait hier met een nep-cache en een nep-server.
type Handler = (e: any) => void;
let on: Record<string, Handler>;
let store: Map<string, string>; // de shell-cache
let server: (path: string, search: string) => Promise<Response>;
let mark = '';

const page = (version: string) => `<html><meta name="tick-shell" content="${version}">`;
/** Een echte browser geeft `type: 'basic'`; een zelfgemaakte Response niet. */
const res = (body: string) => { const r = new Response(body); Object.defineProperty(r, 'type', { value: 'basic' }); return r; };
const slow = () => new Promise<Response>(() => {});

beforeEach(async () => {
  on = {};
  store = new Map();
  vi.useFakeTimers();
  vi.resetModules();
  const cache = {
    match: async (k: string) => (store.has(k) ? res(store.get(k)!) : undefined),
    put: async (k: string, r: Response) => { store.set(k, await r.text()); },
  };
  vi.stubGlobal('self', { addEventListener: (n: string, f: Handler) => { on[n] = f; }, location: { origin: 'https://t' }, clients: {}, registration: {} });
  vi.stubGlobal('importScripts', () => {});
  vi.stubGlobal('caches', { open: async (name: string) => { mark ||= name.replace('tick-shell-', ''); return cache; } });
  vi.stubGlobal('fetch', (r: any) => { const u = new URL(r.url ?? r, 'https://t'); return server(u.pathname, u.search); });
  // @ts-expect-error sw.js is een klassiek script zonder exports
  await import('../public/sw.js');
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

const get = async (path: string, client: string, navigate = false) => {
  let out!: Promise<Response>;
  on.fetch({
    request: { url: 'https://t' + path, method: 'GET', mode: navigate ? 'navigate' : 'cors' },
    clientId: navigate ? '' : client, resultingClientId: navigate ? client : '',
    respondWith: (p: Promise<Response>) => { out = p; },
  });
  let r: Response | undefined;
  out.then((x) => { r = x; }, () => {});
  await vi.advanceTimersByTimeAsync(4100);
  return r && (r.type === 'error' ? 'fout' : await r.text());
};
const versionOf = async () => { server = async () => res(''); await get('/', 'start', true); store.clear(); return mark; };

describe('service worker: één versie per pagina', () => {
  it('nieuwe versie op de server en één traag bestand: wachten op het nieuwe, nooit het oude erbij', async () => {
    await versionOf();
    store.set('/', page(mark)).set('/app.js', 'oud').set('/store.js', 'oud').set('/config.js', 'mijn config');
    server = async (p) => (p === '/' ? res(page('v9999')) : p === '/store.js' || p === '/config.js' ? slow() : res('nieuw'));
    expect(await get('/', 'p1', true)).toContain('v9999');
    expect(await get('/app.js', 'p1')).toBe('nieuw');
    expect(await get('/store.js', 'p1')).toBeUndefined(); // wacht nog
    expect(await get('/config.js', 'p1')).toBe('mijn config'); // geen code: mag uit de cache
    // En de bewaarde versie blijft heel, voor offline.
    expect([store.get('/'), store.get('/app.js'), store.get('/store.js')]).toEqual([page(mark), 'oud', 'oud']);
  });

  it('nieuwe versie, en een bestand mislukt één keer: opnieuw proberen, niet terugvallen op het oude', async () => {
    await versionOf();
    store.set('/', page(mark)).set('/app.js', 'oud');
    let tries = 0;
    server = async (p) => { if (p === '/') return res(page('v9999')); if (!tries++) throw new TypeError('weg'); return res('nieuw'); };
    await get('/', 'p1', true);
    expect(await get('/app.js', 'p1')).toBe('nieuw');
  });

  it('komt de pagina uit de cache (traag of offline), dan alle modules ook, ook als de verbinding terugkomt', async () => {
    await versionOf();
    store.set('/', page(mark)).set('/app.js', 'oud').set('/news.js', 'oud nieuws');
    server = slow;
    expect(await get('/', 'p1', true)).toBe(page(mark));
    server = async () => res('nieuw');
    expect(await get('/app.js', 'p1')).toBe('oud');
    expect(await get('/news.js?fresh=1', 'p1')).toBe('nieuw'); // Controleer op updates vraagt echt de server
    expect(store.get('/news.js')).toBe('oud nieuws');
  });

  it('zelfde versie: een bestand dat traag is of mislukt mag uit de cache', async () => {
    await versionOf();
    store.set('/app.js', 'zelfde').set('/store.js', 'zelfde');
    server = async (p) => { if (p === '/') return res(page(mark)); if (p === '/app.js') return slow(); throw new TypeError('weg'); };
    await get('/', 'p1', true);
    expect(await get('/app.js', 'p1')).toBe('zelfde');
    expect(await get('/store.js', 'p1')).toBe('zelfde');
    expect(store.get('/')).toBe(page(mark)); // de pagina zelf (met de taal) ververst in de cache
  });

  it('index.html noemt dezelfde versie als CACHE in sw.js', async () => {
    const cache = (await (await call('/sw.js')).text()).match(/const CACHE = 'tick-shell-(v\d+)'/)![1];
    expect(await (await call('/')).text()).toContain(`<meta name="tick-shell" content="${cache}">`);
  });
});
