import { afterEach, describe, expect, it, vi } from 'vitest';
import { DONE_PATH, NATIVE_SECTIONS, doneUrl, foldKeyboard, isNative, leaveNative, linkedSection, mapRequest, nativeSection, placeUrl, workerReg } from '../public/native.js';
import { withoutAppParams } from '../public/applink.js';
import { firstRoute } from '../public/route.js';
import { call } from './helpers';

// Q-95: Tick als webpagina in de native app (?app=native). De stand zelf zet theme.js (vóór de stijl); hier wat de
// modules ermee doen. Het geheel is in een echte browser nagekeken (zie ARCHITECTURE.md, "Web pages in the app").

const APP = Object.values(import.meta.glob<string>('../public/app.js', { query: '?raw', import: 'default', eager: true }))[0];
const MAP = Object.values(import.meta.glob<string>('../public/map.js', { query: '?raw', import: 'default', eager: true }))[0];

const g = globalThis as unknown as Record<string, unknown>;

/** Een <html> met klassen en data-attributen, en de twee opslagen van een browser. */
function fakeBrowser(classes: string[], local: Record<string, string> = {}, session: Record<string, string> = {}) {
  const set = new Set(classes);
  const root = {
    classList: { contains: (c: string) => set.has(c), remove: (c: string) => set.delete(c), add: (c: string) => set.add(c) },
    dataset: {} as Record<string, string>,
  };
  const store = (data: Record<string, string>) => ({
    getItem: (k: string) => (k in data ? data[k] : null),
    setItem: (k: string, v: string) => { data[k] = v; },
    removeItem: (k: string) => { delete data[k]; },
  });
  g.document = { documentElement: root };
  g.localStorage = store(local);
  g.sessionStorage = store(session);
  return { root, set, local, session };
}

afterEach(() => {
  delete g.document;
  delete g.localStorage;
  delete g.sessionStorage;
});

describe('als webpagina in de native app (native.js)', () => {
  it('alleen de vaste blokken van Instellingen zijn een pagina', () => {
    // Wat de app zelf als scherm heeft (plekken, apparaten, weergave, meldingen, taal en tijd) en de accountpagina van
    // de beheerder staan er niet in.
    expect(NATIVE_SECTIONS).toEqual(['account', 'data', 'calendar', 'hatrigger', 'advanced', 'ai']);
    for (const s of NATIVE_SECTIONS) expect(nativeSection(new URLSearchParams(`settings=${s}&app=native`))).toBe(s);
    for (const q of ['', 'app=native', 'settings=', 'settings=places', 'settings=devices', 'settings=accounts', 'settings=update', 'settings=Account', 'settings=account%20',
      'settings=constructor', 'settings=__proto__', 'settings=0', 'settings=data/../account']) {
      expect(nativeSection(new URLSearchParams(q)), q).toBeNull();
    }
    // Bij twee waarden telt de eerste (zoals URLSearchParams.get).
    expect(nativeSection(new URLSearchParams('settings=evil&settings=account'))).toBeNull();
  });

  it('de korte link /cal opent in een browser de hele Instellingen, in de app alleen het blok', () => {
    const q = new URLSearchParams('settings=calendar&app=native&theme=dark');
    fakeBrowser([]);
    expect(linkedSection(new URLSearchParams('settings=calendar'))).toBe('calendar');
    expect(linkedSection(q)).toBe('calendar'); // een gewone browser met de parameter in het adres
    expect(linkedSection(new URLSearchParams('settings=account'))).toBeNull();
    // In de app hoort dit adres bij nativeSection: anders ging de hele pagina Instellingen open.
    fakeBrowser(['app-native']);
    expect(linkedSection(q)).toBeNull();
    expect(nativeSection(q)).toBe('calendar');
  });

  it('een pagina die klaar is, gaat naar het vaste adres op deze Tick', () => {
    expect(DONE_PATH).toBe('/app-done');
    expect(doneUrl('closed')).toBe('/app-done?why=closed');
    expect(doneUrl('deleted')).toBe('/app-done?why=deleted');
    // Wat er ook als reden komt: het blijft één pad met een gecodeerde waarde.
    expect(doneUrl('x&y=//evil.example#z' as 'closed')).toBe('/app-done?why=x%26y%3D%2F%2Fevil.example%23z');
  });

  it('de stand is de klasse op <html>', () => {
    fakeBrowser([]);
    expect(isNative()).toBe(false);
    fakeBrowser(['app-native']);
    expect(isNative()).toBe(true);
  });

  it('een gewone browser met ?app=native in het adres krijgt alles terug zoals het was', () => {
    const b = fakeBrowser(['app-native'], { 'tick.theme': 'dark', 'tick.font': 'l' }, { 'tick.native': '1', 'tick.nativeTheme': 'light', 'tick.app': 'android' });
    b.root.dataset.theme = 'light'; // het thema dat het adres vroeg
    leaveNative();
    expect(isNative()).toBe(false);
    expect(b.session).toEqual({ 'tick.app': 'android' }); // wat van de oude Android-app is, blijft
    expect(b.local).toEqual({ 'tick.theme': 'dark', 'tick.font': 'l' }); // de keuze van dit apparaat is niet aangeraakt
    expect(b.root.dataset.theme).toBe('dark');
    // Zonder eigen keuze volgt het thema weer het systeem.
    const c = fakeBrowser(['app-native'], {}, { 'tick.native': '1', 'tick.nativeTheme': 'dark' });
    c.root.dataset.theme = 'dark';
    leaveNative();
    expect('theme' in c.root.dataset).toBe(false);
  });
});

describe('wachten op de service worker (Q-112)', () => {
  const never = new Promise<never>(() => {});
  const worker = (reg: unknown, ready: Promise<unknown> = never) => {
    const getRegistration = vi.fn(async () => reg);
    return { getRegistration, container: { getRegistration, ready } as unknown as Parameters<typeof workerReg>[0] };
  };
  afterEach(() => { vi.useRealTimers(); });

  it('in de native app start hij nooit: meteen null, zonder iets te vragen', async () => {
    fakeBrowser(['app-native']);
    vi.useFakeTimers();
    const { getRegistration, container } = worker(undefined);
    let out: unknown = 'wacht';
    void workerReg(container).then((r) => { out = r; });
    await vi.advanceTimersByTimeAsync(0);
    expect(out).toBeNull();
    expect(getRegistration).not.toHaveBeenCalled();
  });

  it('in een gewone browser blijft het zoals het was: de registratie, en anders hooguit vijf seconden wachten', async () => {
    fakeBrowser([]);
    vi.useFakeTimers();
    const reg = { scope: '/' };
    expect(await workerReg(worker(reg).container)).toBe(reg);
    expect(await workerReg(worker(undefined, Promise.resolve(reg)).container)).toBe(reg);
    let out: unknown = 'wacht';
    void workerReg(worker(undefined).container).then((r) => { out = r; });
    await vi.advanceTimersByTimeAsync(4999);
    expect(out).toBe('wacht');
    await vi.advanceTimersByTimeAsync(1);
    expect(out).toBeNull();
    // Een browser zonder service workers, en een die het vragen weigert.
    expect(await workerReg(undefined)).toBeNull();
    expect(await workerReg({ getRegistration: () => Promise.reject(new Error('nee')), ready: never } as unknown as Parameters<typeof workerReg>[0])).toBeNull();
  });

  it('Instellingen gebruikt hem', async () => {
    expect(await (await call('/settingsview.js')).text()).toContain('const getReg = () => workerReg(navigator.serviceWorker);');
  });
});

describe('het toetsenbord na het zoeken op de kaart', () => {
  it('gaat in de app weg, en blijft in een browser zoals het was', () => {
    let weg = 0;
    const veld = { blur: () => { weg++; } };
    fakeBrowser([]);
    foldKeyboard(veld);
    expect(weg).toBe(0);
    fakeBrowser(['app-native']);
    foldKeyboard(veld);
    expect(weg).toBe(1);
  });
  it('de kaart doet het zodra er resultaten zijn', () => {
    expect(MAP).toMatch(/results\.hidden = false;\s*foldKeyboard\(query\);/);
  });
});

describe('de kaart van de plekkiezer als pagina (/?map=1)', () => {
  const ask = (q: string) => mapRequest(new URLSearchParams(q));

  it('zonder map=1 is het geen kaartpagina', () => {
    for (const q of ['', 'app=native', 'map=', 'map=0', 'map=true', 'map=2', 'settings=account', 'at=52.1,5.3,500']) expect(ask(q), q).toBeNull();
  });

  it('leest de plek in de hand, vertrek en de andere plekken', () => {
    expect(ask('map=1')).toEqual({ at: null, exit: false, others: [] });
    expect(ask('map=1&at=52.370216,4.895168,500&app=native&theme=dark')).toEqual({ at: { lat: 52.370216, lng: 4.895168, radius: 500 }, exit: false, others: [] });
    expect(ask('map=1&at=-33.9,-70.6,200&exit=1&others=52.1,5.3,300;51.9,4.5,2000')).toEqual({
      at: { lat: -33.9, lng: -70.6, radius: 200 }, exit: true,
      others: [{ lat: 52.1, lng: 5.3, radius: 300 }, { lat: 51.9, lng: 4.5, radius: 2000 }],
    });
    // exit is alleen "1".
    for (const v of ['0', 'true', 'yes', '']) expect(ask(`map=1&exit=${v}`)!.exit, v).toBe(false);
  });

  it('wat geen plek is, valt weg; de straal komt binnen de grenzen', () => {
    for (const at of ['', 'x', '52.1', '52.1,5.3', '52.1,5.3,', '52.1,5.3,500,7', '91,5.3,500', '-90.1,5,500', '52,180.5,500', '52,-181,500', '1e2,5,500',
      '52.1,5.3,5e2', '52.1,5.3,-500', '52.1,5.3,500.5', ' 52.1,5.3,500', '52.1, 5.3,500', '0x10,5,500', 'NaN,5,500', 'Infinity,5,500', '52.12345678,5,500',
      '52.1,5.3,123456', '<script>,5,500', '52.1;5.3;500']) {
      expect(ask(`map=1&at=${encodeURIComponent(at)}`)!.at, at).toBeNull();
    }
    expect(ask('map=1&at=52.1,5.3,1')!.at!.radius).toBe(200);
    expect(ask('map=1&at=52.1,5.3,99999')!.at!.radius).toBe(2000);
    expect(ask('map=1&at=90,-180,200')!.at).toEqual({ lat: 90, lng: -180, radius: 200 });
    // Een kapotte plek tussen de andere valt eruit, de rest blijft; hooguit negen (een taak heeft er tien).
    expect(ask('map=1&others=52.1,5.3,300;evil;51.9,4.5,400;')!.others).toEqual([{ lat: 52.1, lng: 5.3, radius: 300 }, { lat: 51.9, lng: 4.5, radius: 400 }]);
    expect(ask(`map=1&others=${Array.from({ length: 30 }, (_, i) => `52.${i},5,300`).join(';')}`)!.others).toHaveLength(9);
  });

  it('een gekozen plek gaat terug als het vaste adres met precies vier waarden', () => {
    expect(placeUrl({ lat: 52.370216, lng: 4.895168, radius: 500, name: 'Dorpsstraat 38' })).toBe('/app-done?why=place&lat=52.370216&lng=4.895168&radius=500&name=Dorpsstraat%2038');
    expect(placeUrl({ lat: -33.9, lng: -70.6, radius: 200 })).toBe('/app-done?why=place&lat=-33.9&lng=-70.6&radius=200&name=');
    // Een naam kan het adres niet breken of er iets aan toevoegen, en is hooguit 100 tekens.
    const url = placeUrl({ lat: 1, lng: 2, radius: 300, name: 'Café & Zn #1?why=deleted&lat=9//evil.example' });
    expect(url).toBe('/app-done?why=place&lat=1&lng=2&radius=300&name=Caf%C3%A9%20%26%20Zn%20%231%3Fwhy%3Ddeleted%26lat%3D9%2F%2Fevil.example');
    expect(new URLSearchParams(url.split('?')[1]).getAll('why')).toEqual(['place']);
    expect(new URLSearchParams(placeUrl({ lat: 1, lng: 2, radius: 300, name: 'x'.repeat(300) }).split('?')[1]).get('name')).toHaveLength(100);
  });

  it('de kaartpagina: alleen in de native stand, zonder locatieknop en zonder vraag om je locatie', async () => {
    const app = await (await call('/app.js')).text();
    expect(app).toContain('const nativeMap = isNative() ? mapRequest(params) : null;');
    expect(app).toContain("pickOnMap(nativeMap).then((spot) => (spot ? finishPlace(spot) : finishNative('closed')));");
    // De hele pagina is dan de kaart: de app erachter is niet te zien.
    expect(await (await call('/style.css')).text()).toContain('html.app-native.app-map #app { display: none !important; }');
    // Op een telefoon op zijn kant past "Gebruik deze plek" alleen met een lagere kaart.
    expect(await (await call('/style.css')).text()).toMatch(/@media \(max-height: 420px\) \{\s*html\.app-native\.app-map \.mapwrap \{ min-height: 90px; \}/);
    const map = await (await call('/map.js')).text();
    expect(map).toContain('const noGps = !!picking || isNative();');
    expect(map).toContain("const myLoc = noGps ? null : el('button'");
    expect(map).toContain('if (!loc && !noGps && navigator.geolocation) {');
    // Elke vraag aan de browser om de locatie zit achter die knop of achter noGps.
    expect(map.match(/navigator\.geolocation\.getCurrentPosition/g)).toHaveLength(2);
    expect(map).toContain("myLoc?.addEventListener('click'");
    // Alleen de kaart haalt geen favorieten op, heeft geen eigen stap in de geschiedenis en geeft alleen de pin terug.
    expect(map).toContain('if (!managing && !picking) refreshPlaces();');
    expect(map).toContain("if (!picking) history.pushState({ tickMap: true }, '');");
    expect(map).toContain('if (picking) { close({ ...(held && nearCenter(held) ? held : center()), radius, name: autoName }); return; }');
    // De tegels komen van OpenStreetMap; het beveiligingsbeleid van de pagina laat alleen die plaatjes van buiten toe.
    expect(map).toContain("const TILES = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png';");
    const csp = (await call('/')).headers.get('content-security-policy')!;
    expect(csp).toContain("img-src 'self' data: https://tile.openstreetmap.org");
    expect(csp).toContain("default-src 'self'");
    expect(csp).not.toMatch(/frame-src [^;]*https?:/);
  });

  it('een blok dat er voor deze persoon niet is, toont nooit de hele pagina Instellingen', async () => {
    const view = await (await call('/settingsview.js')).text();
    expect(view).toContain("if (only && section && !single(section)) { finish('closed'); return; }");
  });
});

describe('de pagina zelf', () => {
  it('theme.js zet de stand alleen met ?app=native of in een venster dat al zo begon', async () => {
    const code = await (await call('/theme.js', { auth: null })).text();
    expect(code).toContain("q.get('app') === 'native'");
    expect(code).toContain("sessionStorage.getItem('tick.native') === '1'");
    expect(code).not.toContain("localStorage.setItem"); // de keuze van het apparaat wordt hier nooit geschreven
  });

  it('de app start geen web push en geen meldingenvraag als webpagina in de app', async () => {
    const app = await (await call('/app.js')).text();
    expect(app).toContain("if ('serviceWorker' in navigator && !isNative()) navigator.serviceWorker.register('/sw.js')");
    expect(app).toContain('if (!isNative()) startPushNudge();');
    // ?app=native telt alleen in een websessie die de app zelf opende.
    expect(app).toContain('if (isNative() && !CONFIG.nativeSession) leaveNative();');
  });

  it('de stijl verbergt de eigen balken alleen onder html.app-native', async () => {
    const css = await (await call('/style.css')).text();
    const rules = css.split('\n').filter((l) => /#topbar|#side\b|#bottombar|#fab/.test(l) && l.includes('display: none !important'));
    expect(rules.length).toBeGreaterThan(0);
    for (const line of css.split('\n').filter((l) => l.includes('app-native') && l.includes('{'))) {
      for (const sel of line.split('{')[0].split(',')) expect(sel.trim().startsWith('html.app-native'), sel).toBe(true);
    }
  });
});

describe('het adres na een nieuw venster (draaien van het scherm)', () => {
  it('het ene blok gaat voor op #/settings, dat de pagina zelf achter het adres schreef', () => {
    const url = new URL('https://tick.example/?settings=hatrigger&app=native#/settings');
    const page = nativeSection(url.searchParams);
    expect(page).toBe('hatrigger');
    expect(firstRoute(url.hash, !!page)).toBeNull();
    // In de browser telt de bladwijzer, zoals het was.
    expect(firstRoute('#/settings', false)).toEqual({ page: 'settings' });
    expect(firstRoute('', false)).toBeNull();
    // De bladwijzer wordt pas gelezen als bekend is of er één blok gevraagd is.
    expect(APP).toContain('firstRoute(location.hash, !!(openList || openTask || nativePage))');
  });
  it('houdt app=native in de native app, zodat dezelfde pagina terugkomt', () => {
    expect(withoutAppParams('https://t.example/?map=1&app=native&theme=light', true)).toBeNull();
    expect(withoutAppParams('https://t.example/?settings=account&app=native&appv=3', true)).toBe('/?settings=account&app=native');
  });
  it('haalt alles weg in een gewone browser en in de oude app', () => {
    expect(withoutAppParams('https://t.example/?map=1&app=native', false)).toBe('/?map=1');
    expect(withoutAppParams('https://t.example/?app=android&appv=50&pair=1&pairnonce=x&unlink=y&list=Werk#/list/a', false)).toBe('/?list=Werk#/list/a');
    expect(withoutAppParams('https://t.example/?app=android', true)).toBe('/');
    expect(withoutAppParams('https://t.example/?list=Werk', false)).toBeNull();
  });
});
