import { afterEach, describe, expect, it, vi } from 'vitest';
import { uuid } from '../public/uuid.js';

afterEach(() => vi.unstubAllGlobals());
const V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

describe('uuid (Q-108)', () => {
  it('gebruikt crypto.randomUUID als die er is', () => {
    expect(uuid()).toMatch(V4);
  });

  it('oude browser zonder randomUUID: toch een geldige v4, elke keer een andere', () => {
    const real = crypto;
    vi.stubGlobal('crypto', { getRandomValues: (a: Uint8Array) => real.getRandomValues(a) });
    const ids = Array.from({ length: 500 }, uuid);
    for (const id of ids) expect(id).toMatch(V4);
    expect(new Set(ids).size).toBe(500);
  });

  it('versie en variant kloppen ook bij alleen nullen of alleen enen', () => {
    vi.stubGlobal('crypto', { getRandomValues: (a: Uint8Array) => a.fill(0) });
    expect(uuid()).toBe('00000000-0000-4000-8000-000000000000');
    vi.stubGlobal('crypto', { getRandomValues: (a: Uint8Array) => a.fill(255) });
    expect(uuid()).toBe('ffffffff-ffff-4fff-bfff-ffffffffffff');
  });
});
