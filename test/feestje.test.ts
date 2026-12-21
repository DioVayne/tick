// Q-91: het feestje bij afvinken (confetti, Diertjes, Pixelpret of niets): de instelling, de plaatjes en de service worker.
import { env } from 'cloudflare:workers';
import { afterEach, describe, expect, it } from 'vitest';
import { ADMIN_ID, call, json, session } from './helpers';

const raw = import.meta.glob<string>('../public/{celebrate,sw}.js', { query: '?raw', import: 'default', eager: true });
const celebrateSrc = raw['../public/celebrate.js'];
const swSrc = raw['../public/sw.js'];
const ROOT = '../public/feest/';
const files = Object.keys(import.meta.glob('../public/feest/**/*')).map((p) => p.slice(ROOT.length));
const svgs = import.meta.glob<string>('../public/feest/diertjes/*.svg', { query: '?raw', import: 'default', eager: true });

/** De namen van een set uit celebrate.js (de module zelf heeft een browser nodig). */
const names = (kind: string) => {
  const m = celebrateSrc.match(new RegExp(`${kind}: \\{ dir: '([^']+)', ext: '([^']+)'[^\\[]*\\[([^\\]]*)\\]`))!;
  return { dir: m[1], ext: m[2], names: [...m[3].matchAll(/'([^']+)'/g)].map((x) => x[1]) };
};

afterEach(async () => {
  await env.DB.prepare('DELETE FROM user_settings WHERE user_id = ?').bind(ADMIN_ID).run();
});

const patch = async (body: unknown) => {
  const cookie = await session();
  return call('/api/settings', { method: 'PATCH', auth: null, headers: { cookie }, json: body });
};

describe('feestje bij afvinken: instelling', () => {
  it('standaard confetti, zonder rij', async () => {
    const cookie = await session();
    expect(await json(await call('/api/settings', { auth: null, headers: { cookie } }))).toMatchObject({ celebration: 'confetti' });
    expect(await (await call('/config.js', { auth: null, headers: { cookie } })).text()).toContain('"celebration":"confetti"');
  });

  it('bewaart Diertjes, Pixelpret en Niets; confetti haalt de rij weg', async () => {
    const cookie = await session();
    const row = env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'celebration'").bind(ADMIN_ID);
    for (const v of ['animals', 'pixel', 'off']) {
      expect(await json(await patch({ celebration: v }))).toMatchObject({ celebration: v });
      expect((await row.first<{ value: string }>())?.value).toBe(v);
      expect(await (await call('/config.js', { auth: null, headers: { cookie } })).text()).toContain(`"celebration":"${v}"`);
    }
    expect(await json(await patch({ celebration: 'confetti' }))).toMatchObject({ celebration: 'confetti' });
    expect(await row.first()).toBeNull();
  });

  it.each([['hearts'], [''], [true], [null]])('weigert %o met 400', async (v) => {
    expect((await patch({ celebration: v })).status).toBe(400);
  });
});

describe('feestje bij afvinken: plaatjes', () => {
  it.each(['animals', 'pixel'])('elke naam van %s heeft een bestand en elk bestand een naam (150)', (kind) => {
    const set = names(kind);
    expect(set.names).toHaveLength(150);
    const folder = set.dir.replace('/feest/', '');
    const onDisk = files.filter((f) => f.startsWith(folder)).map((f) => f.slice(folder.length));
    expect(onDisk.sort()).toEqual(set.names.map((n) => n + set.ext).sort());
  });

  it('de muntjes bevatten geen scripts of verwijzingen naar buiten', () => {
    for (const [path, svg] of Object.entries(svgs)) {
      expect(svg, path).not.toMatch(/<script|\son\w+\s*=|javascript:|<foreignObject|<image|@import|url\(\s*['"]?(?!#)/i);
      expect(svg, path).not.toMatch(/href="(?!#)/);
    }
  });

  it('worden geserveerd', async () => {
    const cookie = await session();
    const res = await call('/feest/diertjes/abbi.svg', { auth: null, headers: { cookie } });
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toContain('image/svg+xml');
    expect((await call('/feest/pixelpret/confetti.gif', { auth: null, headers: { cookie } })).status).toBe(200);
  });

  it('staan niet in de shell, wel in een eigen cache die bij gebruik vult', () => {
    const shell = swSrc.match(/const SHELL = (\[[^\]]+\])/)![1];
    expect(shell).not.toContain('/feest/');
    expect(shell).toContain("'/celebrate.js'");
    expect(swSrc).toMatch(/startsWith\('\/feest\/'\)\) event\.respondWith\(cacheFirst/);
  });
});
