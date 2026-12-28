import { describe, expect, it } from 'vitest';
import { readySign } from '../public/setready.js';

const src = import.meta.glob<string>('../public/*.js', { query: '?raw', import: 'default', eager: true });
const html = Object.values(import.meta.glob<string>('../public/index.html', { query: '?raw', import: 'default', eager: true }))[0];

// Q-119. Instellingen zegt zelf wanneer het open blok klaar is.
describe('data-ready op Instellingen', () => {
  function setup() {
    const root = { dataset: {} as Record<string, string | undefined> };
    const open = new Set<string>();
    let queue: (() => void)[] = [];
    const sign = readySign(root, (p) => p === 'page' || open.has(p), () => open.size > 0, (fn) => queue.push(fn));
    /** Lopende beloftes en daarna de uitgestelde controles. */
    const settle = async () => { await new Promise((r) => setTimeout(r, 0)); const q = queue; queue = []; q.forEach((f) => f()); };
    const job = () => { let ok = () => {}, fail = () => {}; const p = new Promise<void>((a, b) => { ok = a; fail = () => b(new Error('x')); }); return { p, ok, fail }; };
    return { root, open, sign, settle, job };
  }

  it('pas als alles in het open blok er is, en weer weg bij opnieuw laden', async () => {
    const { root, open, sign, settle, job } = setup();
    const page = job(), keys = job(), again = job();
    open.add('keys');
    sign.track('page', page.p);
    sign.track('keys', keys.p);
    page.ok(); await settle();
    expect(root.dataset.ready).toBeUndefined();
    keys.ok(); await settle();
    expect(root.dataset.ready).toBe('1');
    sign.track('keys', again.p);
    expect(root.dataset.ready).toBeUndefined();
    again.ok(); await settle();
    expect(root.dataset.ready).toBe('1');
  });

  it('een mislukt verzoek is ook klaar; twee keer hetzelfde deel wacht op allebei', async () => {
    const { root, open, sign, settle, job } = setup();
    const a = job(), b = job();
    open.add('calendar');
    sign.track('calendar', a.p).catch(() => {});
    sign.track('calendar', b.p);
    a.fail(); await settle();
    expect(root.dataset.ready).toBeUndefined();
    b.ok(); await settle();
    expect(root.dataset.ready).toBe('1');
  });

  it('een dicht blok telt niet mee; een ander blok openen haalt het teken eerst weg', async () => {
    const { root, open, sign, settle, job } = setup();
    const slow = job();
    sign.track('data', slow.p);
    sign.check(); await settle();
    expect(root.dataset.ready).toBeUndefined(); // niets open
    open.add('hatrigger'); sign.check(); await settle();
    expect(root.dataset.ready).toBe('1');
    open.add('data'); sign.check();
    expect(root.dataset.ready).toBeUndefined();
    await settle();
    expect(root.dataset.ready).toBeUndefined();
    slow.ok(); await settle();
    expect(root.dataset.ready).toBe('1');
  });
});

it('de regel Wordt opgeslagen staat vast in de kopbalk, niet boven de lijst', () => {
  const header = html.slice(html.indexOf('<header id="topbar">'), html.indexOf('</header>'));
  expect(header).toContain('<p id="net" class="net" role="status"></p>');
  expect(html.match(/id="net"/g)).toHaveLength(1);
});

it('een gelukte actie geeft geen rode melding', () => {
  const all = Object.values(src).join('\n');
  for (const key of ['detail.duplicated', 'app.connected', 'map.add_place_hint', 'set.saved', 'set.copied']) {
    const calls = all.match(new RegExp(`toast\\(tr?\\('${key.replace('.', '\\.')}'\\)[^;]*;`, 'g')) ?? [];
    expect(calls.length, key).toBeGreaterThan(0);
    for (const c of calls) expect(c).toContain("'ok'");
  }
});
