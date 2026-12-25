import { describe, expect, it, vi } from 'vitest';
import { logoutFlow } from '../public/logout.js';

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
