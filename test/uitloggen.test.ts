import { afterEach, describe, expect, it, vi } from 'vitest';
import { logoutFlow, phoneLogout } from '../public/logout.js';

// Q-100: uitloggen gooide onverstuurde wijzigingen stil weg (7), en zette zonder verbinding de meldingen uit (8).
const run = async (over: Record<string, unknown> = {}) => {
  const order: string[] = [];
  const step = (name: string, value?: unknown) => vi.fn(async () => { order.push(name); return value; });
  const io = { send: step('send', 0), confirm: step('confirm', false), end: step('end'), cleanup: step('cleanup'), failed: vi.fn(), ...over } as any;
  return { out: await logoutFlow(io), order, io };
};

describe('uitloggen', () => {
  it('alles verstuurd: geen vraag, eerst de sessie en dan pas opruimen', async () => {
    const { out, order } = await run();
    expect(out).toBe(true);
    expect(order).toEqual(['send', 'end', 'cleanup']);
  });
  it('blijft er iets over, dan eerst vragen; nee is ingelogd blijven met alles erop en eraan', async () => {
    const { out, order, io } = await run({ send: async () => 2 });
    expect(io.confirm).toHaveBeenCalledWith(2);
    expect(out).toBe(false);
    expect(order).toEqual(['confirm']);
  });
  it('toch uitloggen kan', async () => {
    const { out, order } = await run({ send: async () => 1, confirm: async () => true });
    expect(out).toBe(true);
    expect(order).toEqual(['end', 'cleanup']);
  });
  it('mislukt uitloggen (offline), dan blijft alles staan: meldingen, kopie en wachtrij', async () => {
    const { out, order, io } = await run({ end: async () => { throw new Error('offline'); } });
    expect(out).toBe(false);
    expect(io.failed).toHaveBeenCalledTimes(1);
    expect(order).toEqual(['send']);
  });
});

// Q-111: in de Android-app ook de widget en de meldingen van deze telefoon.
describe('de telefoon uitloggen', () => {
  it('kort na de tik gaat het meteen', async () => {
    const io = { fresh: () => true, again: vi.fn(), open: vi.fn() };
    await phoneLogout(io);
    expect(io.again).not.toHaveBeenCalled();
    expect(io.open).toHaveBeenCalledTimes(1);
  });
  it('duurde het te lang, dan pas na nog een tik; de vraag wegklikken is geen antwoord', async () => {
    const io = { fresh: () => false, again: vi.fn().mockResolvedValueOnce(false).mockImplementationOnce(async () => { expect(io.open).not.toHaveBeenCalled(); return true; }), open: vi.fn() };
    await phoneLogout(io);
    expect(io.again).toHaveBeenCalledTimes(2);
    expect(io.open).toHaveBeenCalledTimes(1);
  });
});

// Een nakijkronde (zoals het koppelen) die na het uitloggen 401 krijgt, haalde de vraag "Nog een tik" weg: de widget bleef
// dan stil gekoppeld.
describe('401 tijdens het uitloggen van de telefoon', () => {
  afterEach(() => { vi.unstubAllGlobals(); vi.resetModules(); });
  const get = async (hold: boolean) => {
    const api = await import('../public/api.js');
    const loc = { href: '/' };
    vi.stubGlobal('location', loc);
    vi.stubGlobal('fetch', async () => new Response('{}', { status: 401 }));
    if (hold) api.holdLogin();
    await expect(api.request('GET', '/api/pair/x')).rejects.toMatchObject({ status: 401 });
    return loc.href;
  };
  it('gaat anders naar het inlogscherm', async () => { expect(await get(false)).toBe('/login'); });
  it('laat de pagina dan staan', async () => { expect(await get(true)).toBe('/'); });
});
