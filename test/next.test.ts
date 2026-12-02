import { describe, expect, it } from 'vitest';
import { afterLogin, pairNonceFrom, safeNext } from '../public/next.js';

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
