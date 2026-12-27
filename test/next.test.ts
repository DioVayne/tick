import { afterEach, describe, expect, it } from 'vitest';
import { afterLogin, keepWindow, pairNonceFrom, rememberPairNonce, safeNext, unlinkSecret, unlinkSecretFrom } from '../public/next.js';

describe('safeNext', () => {
  it.each([null, '', 'https://evil.example', '//evil.example', '/\\evil.example', 'javascript:alert(1)', 'evil', '/\t/evil.example', '/\n/evil.example', '/\r/evil.example', '/ok\\x'])('%s wordt /', (v) =>
    expect(safeNext(v)).toBe('/'));
  it('een eigen pad met query blijft', () => expect(safeNext('/?app=android&pair=1')).toBe('/?app=android&pair=1'));
});

describe('afterLogin', () => {
  it('na inloggen in de app altijd opnieuw koppelen', () => {
    expect(afterLogin('/?task=x', true)).toBe('/?task=x&app=android&pair=1');
    expect(afterLogin(null, true)).toBe('/?app=android&pair=1');
    expect(afterLogin('/?app=android', false)).toBe('/?app=android&pair=1');
    expect(afterLogin('//evil.example', true)).toBe('/?app=android&pair=1');
  });

  it('een pad dat de URL-parser tot een andere host normaliseert, blijft op deze site', () => {
    for (const raw of ['/.//evil.example?app=android', '/a/..//evil.example?app=android', '/x/%2e%2e//evil.example?app=android']) {
      const out = afterLogin(raw, false);
      expect(out.startsWith('//'), out).toBe(false);
      expect(out).toBe('/?app=android&pair=1');
    }
    expect(afterLogin('/%2e//evil.example', true)).toBe('/?app=android&pair=1');
  });

  it('buiten de app verandert er niets', () => {
    expect(afterLogin('/?task=x', false)).toBe('/?task=x');
    expect(afterLogin(null, false)).toBe('/');
  });
});

describe('pairNonceFrom (koppelgeheim van de Android-app)', () => {
  const nonce = '0123456789abcdef0123456789abcdef';
  it('leest pairnonce uit de query', () => {
    expect(pairNonceFrom(`?app=android&pair=1&pairnonce=${nonce}`)).toBe(nonce);
  });
  it('leest pairnonce uit het next-pad van de loginpagina', () => {
    expect(pairNonceFrom(`?next=${encodeURIComponent(`/?app=android&pair=1&pairnonce=${nonce}`)}`)).toBe(nonce);
  });
  it('geen of een ongeldig geheim geeft null', () => {
    expect(pairNonceFrom('?app=android&pair=1')).toBe(null);
    expect(pairNonceFrom('?pairnonce=')).toBe(null);
    expect(pairNonceFrom('?pairnonce=kort')).toBe(null);
    expect(pairNonceFrom(`?pairnonce=${nonce}%3Cx%3E`)).toBe(null);
    expect(pairNonceFrom(`?next=${encodeURIComponent(`//evil.example/?pairnonce=${nonce}`)}`)).toBe(null);
  });
});

// Q-111: alleen het venster dat de app zelf opende, mag de telefoon uitloggen.
describe('het uitloggeheim van de Android-app', () => {
  const secret = 'fedcba9876543210fedcba9876543210';
  const g = globalThis as any;
  const stand = (session: Record<string, string>, referrer = '') => {
    g.sessionStorage = { getItem: (k: string) => session[k] ?? null, setItem: (k: string, v: string) => { session[k] = v; } };
    g.document = { referrer };
    return session;
  };
  afterEach(() => { delete g.sessionStorage; delete g.document; });

  it('komt uit het adres of uit het next-pad van de loginpagina', () => {
    expect(unlinkSecretFrom(`?app=android&unlink=${secret}&appv=54`)).toBe(secret);
    expect(unlinkSecretFrom(`?next=${encodeURIComponent(`/?app=android&pair=1&unlink=${secret}`)}`)).toBe(secret);
    expect(unlinkSecretFrom('?app=android')).toBe(null);
    expect(unlinkSecretFrom('?unlink=<script>')).toBe(null);
  });
  it('telt in de app, ook na het inloggen', () => {
    const session = stand({ 'tick.app': 'android' });
    rememberPairNonce(`?app=android&unlink=${secret}&appv=54`);
    expect(unlinkSecret()).toBe(secret);
    expect(session['tick.pairNonce']).toBeUndefined();
  });
  it('een oudere app geeft het niet mee: dan logt alleen Tick zelf uit, zoals eerst', () => {
    stand({ 'tick.app': 'android' });
    rememberPairNonce('?app=android&appv=53');
    expect(unlinkSecret()).toBe(null);
  });
  it('een gewone browser heeft het nooit', () => {
    stand({ 'tick.unlink': secret });
    expect(unlinkSecret()).toBe(null);
  });
});

// Q-111: Android ruimt Chrome op de achtergrond op; het herstelde venster heeft dan een lege sessionStorage.
describe('het venster van de app na het opruimen van Chrome', () => {
  const secret = 'fedcba9876543210fedcba9876543210';
  const chrome = () => {
    const h = { state: null as any, pushState(s: any) { h.state = s; }, replaceState(s: any) { h.state = s; } };
    return h;
  };
  const store = (m: Record<string, string> = {}) => ({ m, getItem: (k: string) => m[k] ?? null, setItem: (k: string, v: string) => { m[k] = v; } });
  const app = { 'tick.app': 'android', 'tick.appVersion': '54', 'tick.unlink': secret };

  it('kent het geheim weer, ook na een stap naar een andere pagina', () => {
    const h = chrome();
    keepWindow(h as any, store({ ...app }) as any);
    expect(h.state.tickApp).toBeTruthy();
    h.pushState({ settings: true });
    expect(h.state.settings).toBe(true);
    const back = { ...chrome(), state: h.state };
    const fresh = store();
    keepWindow(back as any, fresh as any);
    expect(fresh.m).toEqual(app);
  });
  it('wat dit venster zelf al weet, wint', () => {
    const h = chrome();
    h.state = { tickApp: { ...app, 'tick.unlink': 'oud' } };
    const s = store({ ...app });
    keepWindow(h as any, s as any);
    expect(s.m['tick.unlink']).toBe(secret);
  });
  it('in een gewone browser en een oudere app verandert er niets', () => {
    for (const m of [{}, { 'tick.app': 'android', 'tick.appVersion': '53' }] as Record<string, string>[]) {
      const h = chrome();
      keepWindow(h as any, store(m) as any);
      h.pushState({ settings: true });
      expect(h.state).toEqual({ settings: true });
    }
  });
});
