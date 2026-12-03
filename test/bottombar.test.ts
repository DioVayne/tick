import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { call, callWith, createUser } from './helpers';
import { testFeature } from '../src/features';

// Testfeature "bottombar" (Q-31): de balk onderin op de telefoon. Alleen in de PWA; deze tests bewaken de bedrading:
// de schakelaar, de bestanden in de shell en dat de knoppen van de balk naar knoppen wijzen die er echt zijn.
describe('testfeature bottombar', () => {
  it('staat alleen aan met zijn naam, en /config.js geeft het door', async () => {
    expect(testFeature({ TEST_FEATURES: '' }, 'bottombar')).toBe(false);
    expect(testFeature({ TEST_FEATURES: 'condall, BottomBar' }, 'bottombar')).toBe(true);
    const u = await createUser();
    const cfg = await (await callWith({ ...env, TEST_FEATURES: 'bottombar' }, '/config.js', { cookie: u.cookie })).text();
    expect(cfg).toContain('"testFeatures":["bottombar"]');
  });

  it('de module kijkt naar de schakelaar en zet alleen dan iets aan', async () => {
    const js = await (await call('/bottombar.js')).text();
    expect(js).toContain("CONFIG.testFeatures.includes('bottombar')");
    expect(js).toMatch(/if \(!bottomBarOn\(\)\) return;/);
  });

  it('elke knop van de balk wijst naar een knop die in index.html staat', async () => {
    const js = await (await call('/bottombar.js')).text();
    const html = await (await call('/')).text();
    const ids = [...js.matchAll(/\$\('#([\w-]+)'\)/g)].map((m) => m[1]);
    expect(ids).toEqual(expect.arrayContaining(['fab', 'mgr-fab', 'btn-menu', 'btn-calendar', 'btn-search', 'search', 'app']));
    for (const id of new Set(ids)) expect(html, id).toContain(`id="${id}"`);
    expect(html).toContain('<link rel="stylesheet" href="/bottombar.css">');
  });

  it('de opmaak doet alleen iets met html[data-bottombar], en alleen op een smal scherm in de staande stand', async () => {
    const css = await (await call('/bottombar.css')).text();
    const media = css.indexOf('@media (max-width: 599.98px) and (orientation: portrait)');
    expect(media).toBeGreaterThan(0);
    // Buiten de media-query alleen het verbergen van de balk zelf.
    expect(css.slice(0, media).replace(/\/\*[\s\S]*?\*\//g, '').trim()).toBe('#bottombar { display: none; }');
    // Wat iets van de bestaande app verbergt of verschuift, hangt aan het attribuut.
    for (const sel of ['#fab', '#mgr-fab', '#btn-menu', '#topbar', '#main', '.toast', 'ul.tray', '.appbar']) {
      const lines = css.slice(media).split('\n').filter((l) => l.includes(sel) && l.includes('{'));
      expect(lines.length, sel).toBeGreaterThan(0);
      for (const l of lines) expect(l, sel).toContain('html[data-bottombar]');
    }
  });

  it('module en opmaak zitten in de shell van de service worker', async () => {
    const sw = await (await call('/sw.js')).text();
    expect(sw).toContain("'/bottombar.js'");
    expect(sw).toContain("'/bottombar.css'");
  });
});
