import { afterEach, describe, expect, it } from 'vitest';
import { DONE_PATH, NATIVE_SECTIONS, doneUrl, isNative, leaveNative, nativeSection } from '../public/native.js';
import { call } from './helpers';

// Q-95: Tick als webpagina in de native app (?app=native). De stand zelf zet theme.js (vóór de stijl); hier wat de
// modules ermee doen. Het geheel is in een echte browser nagekeken (zie ARCHITECTURE.md, "Web pages in the app").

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
    expect(NATIVE_SECTIONS).toEqual(['account', 'data']);
    for (const s of NATIVE_SECTIONS) expect(nativeSection(new URLSearchParams(`settings=${s}&app=native`))).toBe(s);
    for (const q of ['', 'app=native', 'settings=', 'settings=calendar', 'settings=accounts', 'settings=Account', 'settings=account%20',
      'settings=constructor', 'settings=__proto__', 'settings=0', 'settings=data/../account']) {
      expect(nativeSection(new URLSearchParams(q)), q).toBeNull();
    }
    // Bij twee waarden telt de eerste (zoals URLSearchParams.get).
    expect(nativeSection(new URLSearchParams('settings=evil&settings=account'))).toBeNull();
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
