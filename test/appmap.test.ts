import { describe, expect, it } from 'vitest';
import { call, callAs, createUser, json, session } from './helpers';
import { translate } from '../public/i18n.js';
import { MAX_OTHERS, RADIUS, othersOf, placeOf, pointOf, radiusOf, startOf } from '../public/appmap.js';
import { MAX_PLACES, RADIUS_DEFAULT, RADIUS_MAX, RADIUS_MIN } from '../src/location';

// Q-130: de kaart van de native app (/app-map), zonder inlog. Hier: wat er open en dicht is zonder sessie, dat er geen
// cookie heen of weer gaat, en de controles van window.tickMap. De kaart zelf is in een echte browser bekeken.

const html = { accept: 'text/html' };
const open = (path: string, headers: Record<string, string> = {}) => call(path, { auth: null, headers });

/** Alles in public/ dat zonder inlog te laden is. Komt hier iets bij, dan is dat een bewuste keuze. */
const OPEN = [
  '/accountlink.js', '/demo.js', '/forgot.js', '/icon.svg', '/login.css', '/login.js', '/next.js', '/signup.js', '/theme.js',
  '/pwreveal.js', // Q-132: het oogje bij het wachtwoord, ook op de inlogpagina's
  '/appmap.css', '/appmap.js', '/leaflet.css', '/leaflet.js',
].sort();
const PUBLIC = Object.keys(import.meta.glob('../public/**/*')).map((p) => p.replace('../public', ''));

describe('zonder sessie: alleen de kaart en wat al open was', () => {
  it('elk bestand in public/ is dicht, behalve de lijst hierboven', async () => {
    expect(PUBLIC.length).toBeGreaterThan(100);
    const status = await Promise.all(PUBLIC.map(async (path) => [path, (await open(path)).status] as const));
    expect(status.filter(([, s]) => s === 200).map(([p]) => p).sort()).toEqual(OPEN);
    expect(status.filter(([, s]) => s !== 200 && s !== 401)).toEqual([]);
  });

  it('ook met Accept: text/html geen bestand van de app, maar de weg naar inloggen', async () => {
    for (const path of ['/', '/index.html', '/app.js', '/map.js', '/config.js', '/settings.js', '/app-map/', '/app-map/x', '/app-mapx', '/?map=1']) {
      const res = await open(path, html);
      expect(res.status, path).toBe(302);
      expect(res.headers.get('location'), path).toMatch(/^\/login/);
    }
  });

  it('de API blijft dicht', async () => {
    for (const path of ['/api/tasks', '/api/lists', '/api/places', '/api/geocode?q=dam', '/api/settings', '/api/config', '/api/background', '/api/account', '/api/keys', '/api/devices', '/api/export', '/mcp']) {
      expect((await open(path)).status, path).toBe(401);
    }
    for (const path of ['/app-map', '/appmap.js', '/leaflet.js']) expect((await call(path, { method: 'POST', auth: null })).status, path).toBe(401);
  });

  it('/api/hello zegt dat de kaart er is', async () => {
    expect(await json(await open('/api/hello'))).toMatchObject({ app: 'tick', openMap: true });
  });
});

describe('GET /app-map', () => {
  it('een vaste pagina met het gewone beveiligingsbeleid, die alleen zijn eigen bestanden laadt', async () => {
    const res = await open('/app-map', html);
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toMatch(/text\/html/);
    const csp = res.headers.get('content-security-policy');
    expect(csp).toBe((await open('/privacy', html)).headers.get('content-security-policy'));
    expect(csp).toContain("frame-ancestors 'none'");
    expect(csp).not.toContain('unsafe');
    expect(res.headers.get('referrer-policy')).toBe('same-origin');
    const page = await res.text();
    expect([...page.matchAll(/(?:src|href)="([^"]+)"/g)].map((m) => m[1]).sort()).toEqual(['/appmap.css', '/appmap.js', '/icon.svg', '/leaflet.css', '/leaflet.js']);
    expect(page).not.toMatch(/<script(?![^>]*\bsrc=)|<style|\sstyle=|\son\w+=/);
  });

  it('een query verandert niets en komt niet terug op de pagina', async () => {
    const plain = await (await open('/app-map', html)).text();
    const res = await open('/app-map?map=1&at=52.373,4.8925,500&theme=dark&app=native&q=%3Cscript%3E', html);
    expect(res.status).toBe(200);
    expect(await res.text()).toBe(plain);
  });

  it('de teksten in de taal van het verzoek', async () => {
    for (const lang of ['nl', 'en']) {
      const page = await (await open('/app-map', { ...html, 'accept-language': lang })).text();
      expect(page).toContain(`<html lang="${lang}">`);
      for (const key of ['map.area', 'map.zoom_in', 'map.zoom_out', 'map.could_not_load']) expect(page, key).toContain(translate(lang, key));
    }
  });

  it('zet en leest geen cookie, ook niet met een geldige, verlengbare of kapotte sessie', async () => {
    const paths = ['/app-map', '/appmap.js', '/appmap.css', '/leaflet.js', '/leaflet.css'];
    const plain = await (await open('/app-map', html)).text();
    const member = (await createUser()).cookie;
    for (const cookie of [undefined, await session(), member, 'tick_session=kapot', 'tick_lang=nl']) {
      for (const path of paths) {
        const res = cookie ? await callAs(cookie, path, { headers: html }) : await open(path, html);
        expect(res.status, `${path} ${cookie}`).toBe(200);
        expect(res.headers.get('set-cookie'), `${path} ${cookie}`).toBeNull();
        if (path === '/app-map') expect(await res.text()).toBe(plain); // ook de taalcookie telt niet
      }
    }
  });
});

describe('het script van de kaart', () => {
  const raw = import.meta.glob<string>('../public/appmap.js', { query: '?raw', import: 'default', eager: true })['../public/appmap.js'];
  const code = raw.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '').replace(/ \/\/ .*$/gm, '');

  it('leest geen adres, opslag of cookie, luistert niet naar berichten en haalt niets op', () => {
    expect(code).toContain('tickMap');
    expect(code).not.toMatch(/\blocation\b|localStorage|sessionStorage|indexedDB|cookie|postMessage|onmessage|['"]message['"]|hashchange|\bfetch\b|XMLHttpRequest|\bimport\b|\bopener\b|\bparent\b|innerHTML/);
  });

  it('maakt de kaart pas als de hele pagina geladen is, ook de stijlen (WebView 91 is anders soms te vroeg)', () => {
    expect(code).toMatch(/if \(document\.readyState === 'complete'\) go\(\);\s*else window\.addEventListener\('load', go, \{ once: true \}\);/);
    expect(code.match(/(?<!function )\bopen\(/g)).toHaveLength(1);
  });

  it('heeft dezelfde grenzen als de server', () => {
    expect(RADIUS).toEqual({ min: RADIUS_MIN, max: RADIUS_MAX, default: RADIUS_DEFAULT });
    expect(MAX_OTHERS).toBe(MAX_PLACES - 1);
  });
});

const BAD_NUMBERS = [NaN, Infinity, -Infinity, '52', null, undefined, {}, [], true, 5n];

describe('de controles van window.tickMap', () => {
  it('pointOf: twee getallen binnen de wereld', () => {
    expect(pointOf(52.373, 4.8925)).toEqual([52.373, 4.8925]);
    expect(pointOf(-90, 180)).toEqual([-90, 180]);
    expect(pointOf(0, 0)).toEqual([0, 0]);
    for (const [a, b] of [[90.1, 0], [-91, 0], [0, 180.1], [0, -181]]) expect(pointOf(a, b)).toBeNull();
    for (const bad of BAD_NUMBERS) {
      expect(pointOf(bad, 4)).toBeNull();
      expect(pointOf(52, bad)).toBeNull();
    }
  });

  it('radiusOf: hele meters binnen 200 en 2000', () => {
    expect([1, 200, 512.4, 2000, 99999, -5].map(radiusOf)).toEqual([200, 200, 512, 2000, 2000, 200]);
    for (const bad of BAD_NUMBERS) expect(radiusOf(bad)).toBeNull();
  });

  it('placeOf: precies drie getallen', () => {
    expect(placeOf([52, 4, 1])).toEqual([52, 4, 200]);
    for (const bad of [[52, 4], [52, 4, 500, 1], [52, 4, '500'], ['52', 4, 500], [91, 4, 500], '52,4,500', null, { 0: 52, 1: 4, 2: 500, length: 3 }]) expect(placeOf(bad)).toBeNull();
  });

  it('othersOf: wat niet klopt valt weg, hooguit negen; geen lijst is niets', () => {
    expect(othersOf([])).toEqual([]);
    expect(othersOf([[52, 4, 500], 'x', [1, 2], [51, 3, 5000]])).toEqual([[52, 4, 500], [51, 3, 2000]]);
    expect(othersOf(Array.from({ length: 30 }, (_, i) => [i, 4, 500]))).toHaveLength(9);
    for (const bad of [null, undefined, 'x', {}, 5]) expect(othersOf(bad)).toBeNull();
  });

  it('startOf: alles ingevuld, of null zodra er iets niet klopt', () => {
    expect(startOf({})).toEqual({ at: null, exit: false, others: [], dark: undefined, retro: undefined });
    expect(startOf({ at: null, exit: true, others: [], dark: true, retro: false })).toEqual({ at: null, exit: true, others: [], dark: true, retro: false });
    expect(startOf({ at: [52, 4, 500], exit: false, others: [[1, 2, 300]] })).toMatchObject({ at: [52, 4, 500], others: [[1, 2, 300]] });
    for (const bad of [null, undefined, 'x', 5, [], { at: '52,4,500' }, { at: 0 }, { at: false }, { at: [52, 4] }, { at: [NaN, 4, 500] }, { exit: 1 }, { dark: 'dark' }, { retro: 1 }, { others: 'x' }, { others: null }]) {
      expect(startOf(bad), JSON.stringify(bad)).toBeNull();
    }
  });
});
