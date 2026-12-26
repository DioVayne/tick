import { afterEach, describe, expect, it, vi } from 'vitest';

// Q-100 (9): een HEIC-foto (Safari) hield zijn locatiegegevens, want alleen jpeg, png en webp gingen opnieuw door een canvas.
let out: Blob | null = null;
const canvas = { getContext: () => ({ fillRect() {}, drawImage() {} }), toBlob: (cb: (b: Blob | null) => void) => cb(out) };
vi.mock('../public/render.js', () => ({ el: () => canvas, toast() {} }));
vi.mock('../public/dialog.js', () => ({ ask: async () => null }));
vi.mock('../public/icons.js', () => ({ icon() {} }));
vi.mock('../public/settings.js', () => ({ default: {} }));
vi.mock('../public/store.js', () => ({ load() {}, state: {} }));
vi.mock('../public/report.js', () => ({ openReportDialog() {}, reportableAttachment() {} }));
vi.stubGlobal('window', { addEventListener() {} });
const { prepare } = await import('../public/attachments.js');

const readable = (width = 1000, height = 800) => vi.stubGlobal('createImageBitmap', async () => ({ width, height, close() {} }));
afterEach(() => vi.unstubAllGlobals());
const photo = (type: string, size: number, name = 'IMG_1.HEIC') => new File([new Uint8Array(size)], name, { type });

describe('foto voorbereiden', () => {
  it('HEIC en HEIF worden altijd een jpeg, ook klein en ook als de jpeg groter uitvalt', async () => {
    readable();
    out = new Blob([new Uint8Array(500)], { type: 'image/jpeg' });
    for (const type of ['image/heic', 'image/heif']) {
      const r = await prepare(photo(type, 100));
      expect(r.blob).toBe(out);
      expect(r).toMatchObject({ name: 'IMG_1.jpg', width: 1000, height: 800 });
    }
  });
  it('een kleine png die als jpeg groter wordt, blijft het origineel', async () => {
    readable(4000, 100);
    out = new Blob([new Uint8Array(500)], { type: 'image/jpeg' });
    const small = photo('image/png', 100, 'a.png');
    readable();
    expect((await prepare(small)).blob).toBe(small);
  });
  it('kan de browser hem niet lezen, dan gaat hij ongewijzigd', async () => {
    vi.stubGlobal('createImageBitmap', async () => { throw new Error('nee'); });
    const f = photo('image/heic', 100);
    expect((await prepare(f)).blob).toBe(f);
  });
});
