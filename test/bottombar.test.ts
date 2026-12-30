import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { call, callWith, createUser } from './helpers';
import { testFeature } from '../src/features';

// De balk onderin op de telefoon (Q-31, sinds Q-36 een gewone functie). Alleen in de PWA; deze tests bewaken de bedrading:
// geen schakelaar meer, de bestanden in de shell en dat de knoppen van de balk naar knoppen wijzen die er echt zijn.
describe('balk onderin (bottombar)', () => {
  it('is geen testfeature meer: de naam zet niets aan en de module kijkt niet naar een schakelaar', async () => {
    expect(testFeature({ TEST_FEATURES: 'bottombar' }, 'bottombar')).toBe(false);
    const u = await createUser();
    const cfg = await (await callWith({ ...env, TEST_FEATURES: 'bottombar' }, '/config.js', { cookie: u.cookie })).text();
    expect(cfg).toContain('"testFeatures":[]');
    const js = await (await call('/bottombar.js')).text();
    expect(js).not.toContain('testFeatures');
    expect(js).toMatch(/export function initBottomBar\(\) \{\r?\n\s+document\.documentElement\.dataset\.bottombar = '';/);
    const app = await (await call('/app.js')).text();
    expect(app).toMatch(/^initBottomBar\(\);/m);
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

  // Q-128: zonder Opruimen bleef het vierde vak leeg.
  it('zonder Opruimen vult Meer de rechterkant, en de + blijft in de middelste kolom', async () => {
    const css = (await (await call('/bottombar.css')).text()).replace(/\/\*[\s\S]*?\*\//g, '');
    expect(css).toContain('grid-template-columns: 1fr 1fr 72px 1fr 1fr');
    expect(css).toMatch(/#bottombar \.bb-new \{ grid-column: 3;/);
    const own = css.indexOf('#bottombar .bb-more { grid-column: 5; }');
    const alone = css.indexOf('#bottombar:has(.bb-manager[hidden]) .bb-more { grid-column: 4 / span 2; }');
    expect(own).toBeGreaterThan(0);
    expect(alone).toBeGreaterThan(own);
    const js = await (await call('/bottombar.js')).text();
    expect(js).toContain('mgr.hidden = !reviewPrefsOf(CONFIG).on;');
    expect(js).toContain("const mgr = item('manager', ");
    expect(js).toContain('class: `bb-item bb-${key}`');
  });

  // Q-34: na terug (Android) is het toetsenbord dicht maar staat de cursor nog in het veld; dan hoort de balk terug.
  it('verdwijnt op het toetsenbord, niet op de focus, en het invoerveld is een eigen stap', async () => {
    const css = await (await call('/bottombar.css')).text();
    const rules = css.replace(/\/\*[\s\S]*?\*\//g, '');
    expect(rules).toContain('html[data-bottombar][data-keyboard] #bottombar');
    expect(rules).not.toMatch(/:focus/);
    // Een eigen vlak met een lijn, ook in het donker (daar liep de balk in de taken over).
    expect(rules).toContain('html[data-bottombar][data-theme="dark"] #bottombar { --bb-surface');
    const js = await (await call('/bottombar.js')).text();
    expect(js).toContain("toggleAttribute('data-keyboard'");
    expect(js).toContain('history.pushState({ ...history.state, compose: true }');
    expect(js).toContain("addEventListener('popstate'");
    const html = await (await call('/')).text();
    for (const id of ['add', 'add-title', 'add-cancel']) expect(html, id).toContain(`id="${id}"`);
  });

  it('module en opmaak zitten in de shell van de service worker', async () => {
    const sw = await (await call('/sw.js')).text();
    expect(sw).toContain("'/bottombar.js'");
    expect(sw).toContain("'/bottombar.css'");
  });
});
