import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PUSH_ON_KEY, PUSH_OFF_KEY, forgetPush, restorePush } from '../public/push.js';

// Q-100 (11): Safari trekt het abonnement in na een paar pushes zonder zichtbare melding.
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148';
const CHROME = 'Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36';

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

describe('een achterhaalde herinnering', () => {
  const push = async (userAgent: string, state: object) => {
    vi.useFakeTimers();
    vi.resetModules();
    const on: Record<string, (e: any) => void> = {};
    const shown: { title: string; opts: any }[] = [];
    const closed = vi.fn();
    const sw: any = {
      addEventListener: (n: string, f: any) => { on[n] = f; }, location: { origin: 'https://t' }, clients: { matchAll: async () => [] },
      registration: {
        showNotification: async (title: string, opts: any) => { shown.push({ title, opts }); },
        getNotifications: async () => shown.map((s) => ({ tag: s.opts.tag, data: {}, close: closed })),
      },
    };
    vi.stubGlobal('self', sw);
    vi.stubGlobal('importScripts', () => {});
    vi.stubGlobal('navigator', { userAgent });
    // @ts-expect-error klassiek script
    await import('../public/swcheck.js');
    sw.tickTaskState = async () => state;
    // @ts-expect-error klassiek script
    await import('../public/sw.js');
    let done!: Promise<unknown>;
    on.push({
      data: { json: () => ({ title: 'Bellen', body: 'nu', taskId: 't1', check: true, to: 'u', remindAt: '2030-01-01T09:00:00Z', actions: [] }) },
      waitUntil: (p: Promise<unknown>) => { done = p; },
    });
    await vi.advanceTimersByTimeAsync(10_000);
    await done;
    return { shown, closed };
  };

  it('op de iPhone komt er een stille melding, die vanzelf weer weggaat', async () => {
    const { shown, closed } = await push(IPHONE, { user: 'u', open: false, remind_at: null });
    expect(shown).toHaveLength(1);
    expect(shown[0]).toMatchObject({ title: 'Bellen', opts: { body: '✓', silent: true, tag: 't1' } });
    expect(closed).toHaveBeenCalled();
  });
  it('verzet in plaats van afgevinkt: dan staat de nieuwe tijd er, geen vinkje', async () => {
    const { shown } = await push(IPHONE, { user: 'u', open: true, remind_at: '2030-01-02T09:00:00Z' });
    expect(shown[0].opts.body).toMatch(/^→ .*\d/);
  });
  it('in andere browsers blijft het helemaal stil', async () => {
    expect((await push(CHROME, { user: 'u', open: false, remind_at: null })).shown).toEqual([]);
  });
});

describe('abonnement kwijt, terwijl meldingen aan hoorden te staan', () => {
  let saved: Map<string, string>;
  const subscribe = vi.fn();
  const setup = (permission: string, sub: object | null) => {
    const browserSub = { endpoint: 'e', toJSON: () => ({ endpoint: 'e' }), unsubscribe: async () => true };
    subscribe.mockReset().mockResolvedValue(browserSub);
    vi.stubGlobal('localStorage', { getItem: (k: string) => saved.get(k) ?? null, setItem: (k: string, v: string) => saved.set(k, v), removeItem: (k: string) => saved.delete(k) });
    vi.stubGlobal('Notification', { permission, requestPermission: async () => permission });
    vi.stubGlobal('window', { PushManager: {}, Notification: {}, matchMedia: () => ({ matches: true }) });
    vi.stubGlobal('navigator', { userAgent: IPHONE });
    vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ vapidPublicKey: 'AAAA' }), { headers: { 'content-type': 'application/json' } }));
    return { pushManager: { getSubscription: async () => (sub ? browserSub : null), subscribe } } as any;
  };
  beforeEach(() => { saved = new Map(); });

  it('stond het aan en is het abonnement weg, dan vanzelf opnieuw aanmelden', async () => {
    await restorePush(setup('granted', {})); // aangemeld gezien: onthouden
    expect(subscribe).not.toHaveBeenCalled();
    expect(saved.get(PUSH_ON_KEY)).toBe('1');
    await restorePush(setup('granted', null));
    expect(subscribe).toHaveBeenCalledTimes(1);
  });
  it('nooit aangezet, zelf uitgezet, uitgelogd of toestemming ingetrokken: niets doen', async () => {
    await restorePush(setup('granted', null));
    expect(subscribe).not.toHaveBeenCalled();
    saved.set(PUSH_ON_KEY, '1'); saved.set(PUSH_OFF_KEY, '1');
    await restorePush(setup('granted', null));
    expect(subscribe).not.toHaveBeenCalled();
    saved.delete(PUSH_OFF_KEY);
    await restorePush(setup('denied', null));
    expect(subscribe).not.toHaveBeenCalled();
    await forgetPush(setup('granted', {}));
    expect(saved.has(PUSH_ON_KEY)).toBe(false);
  });
});
