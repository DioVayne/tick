import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Q-133: vier reparaties aan de wachtwoordschermen van Q-132, gevonden in de WebView van de Android-app
// (Android 12 = WebView 91, en Android 16). Met een mini-DOM; in een echte (headless) browser los nagekeken.
//  A. een tik op het oogje laat focus, toetsenbord en cursor staan;
//  B. de verstuurknop is niet het oogje: twee keer snel versturen geeft één verzoek (inloggen, aanmelden, uitnodiging, reset);
//  C. de melding "niet hetzelfde" komt in beeld, ook als het toetsenbord pas na de focus opengaat;
//  D. wachtwoord wijzigen in Instellingen: de knop is uit tijdens het verzoek.

const SCRIPTS = import.meta.glob<string>('../public/settingsview.js', { query: '?raw', import: 'default', eager: true });

vi.mock('../public/next.js', () => ({
  afterLogin: () => '/', forgetCachedConfig: async () => {}, inAndroidApp: () => false, keepWindow() {}, rememberPairNonce() {},
}));

type Ev = { type: string; prevented: boolean; preventDefault(): void };
class El {
  attrs: Record<string, string> = {};
  kids: El[] = [];
  parentNode: El | null = null;
  on: Record<string, ((e: Ev) => unknown)[]> = {};
  dataset: Record<string, string> = {};
  id = ''; className = ''; title = ''; value = ''; textContent = ''; hidden = false; disabled = false;
  selectionStart: number | null = null; selectionEnd: number | null = null; scrolled = 0;
  private kind = '';
  constructor(readonly tag: string, type = '') { this.kind = type; }
  // Zoals een echte browser: een ander type zet de cursor vooraan.
  get type() { return this.kind; }
  set type(v: string) { this.kind = v; if (this.selectionStart !== null) this.selectionStart = this.selectionEnd = 0; }
  setAttribute(k: string, v: string) { this.attrs[k] = v; }
  getAttribute(k: string) { return this.attrs[k] ?? null; }
  removeAttribute(k: string) { delete this.attrs[k]; }
  appendChild(n: El) { n.parentNode = this; this.kids.push(n); return n; }
  append(...ns: El[]) { for (const n of ns) this.appendChild(n); }
  replaceChildren(...ns: El[]) { this.kids = []; this.append(...ns); }
  replaceChild(n: El, old: El) { this.kids[this.kids.indexOf(old)] = n; n.parentNode = this; old.parentNode = null; }
  addEventListener(name: string, fn: (e: Ev) => unknown) { (this.on[name] ??= []).push(fn); }
  removeEventListener(name: string, fn: (e: Ev) => unknown) { this.on[name] = (this.on[name] ?? []).filter((f) => f !== fn); }
  async fire(name: string) {
    const ev: Ev = { type: name, prevented: false, preventDefault() { this.prevented = true; } };
    for (const fn of this.on[name] ?? []) await fn(ev);
    return ev;
  }
  focus() { doc.activeElement = this; }
  setSelectionRange(a: number, b: number) { this.selectionStart = a; this.selectionEnd = b; }
  scrollIntoView() { this.scrolled++; }
  all(): El[] { return [this, ...this.kids.flatMap((k) => k.all())]; }
  // Alleen de selectors die de pagina's gebruiken. 'button' geeft de eerste knop in de boom: dat is het oogje.
  querySelector(sel: string) { return this.querySelectorAll(sel)[0] ?? null; }
  querySelectorAll(sel: string) {
    const all = this.all();
    if (sel === 'button') return all.filter((n) => n.tag === 'button');
    if (sel === 'button:not(.pw-eye)') return all.filter((n) => n.tag === 'button' && n.className !== 'pw-eye');
    if (sel === '.pw-eye') return all.filter((n) => n.className === 'pw-eye');
    if (sel === 'input[type="password"]') return all.filter((n) => n.tag === 'input' && n.type === 'password');
    throw new Error(`selector ${sel}`);
  }
}

let doc: { activeElement: El | null; body: El; createElement(t: string): El; createElementNS(_: string, t: string): El; getElementById(id: string): El | null; querySelectorAll(s: string): El[] };
const g = globalThis as unknown as Record<string, unknown>;
const realFetch = globalThis.fetch;
let win: El;
beforeEach(() => {
  const body = new El('body');
  doc = {
    activeElement: body, body,
    createElement: (t) => new El(t), createElementNS: (_, t) => new El(t),
    getElementById: (id) => body.all().find((n) => n.id === id) ?? null,
    querySelectorAll: (s) => body.querySelectorAll(s),
  };
  win = new El('window');
  g.document = doc;
  g.window = win;
  g.location = { pathname: '/x', search: '', href: '' };
});
afterEach(() => {
  for (const k of ['document', 'window', 'location', 'visualViewport']) delete g[k];
  globalThis.fetch = realFetch;
  vi.resetModules();
});

const field = (id: string, type = 'text') => Object.assign(new El('input', type), { id });

// ---------- A en C: public/pwreveal.js ----------

describe('A. het oogje laat focus en cursor staan', () => {
  it('mousedown op het oogje gaat niet door (anders neemt de knop de focus en gaat het toetsenbord dicht)', async () => {
    const { reveal } = await import('../public/pwreveal.js');
    const pw = doc.body.appendChild(field('pw', 'password'));
    const eye = (reveal(pw as any, 'tonen', 'verbergen') as unknown as El).kids[1];
    expect((await eye.fire('mousedown')).prevented).toBe(true);
  });

  it('met focus in het veld: na het wisselen staat de cursor weer waar hij stond (na een setTimeout)', async () => {
    const { reveal } = await import('../public/pwreveal.js');
    const pw = doc.body.appendChild(field('pw', 'password'));
    const eye = (reveal(pw as any, 'tonen', 'verbergen') as unknown as El).kids[1];
    pw.value = 'geheim-12';
    pw.focus();
    pw.setSelectionRange(9, 9);
    await eye.fire('mousedown');
    await eye.fire('click');
    expect(pw.type).toBe('text');
    expect(pw.selectionStart).toBe(0); // zo laat de browser hem achter
    await new Promise((r) => setTimeout(r, 5));
    expect([pw.selectionStart, pw.selectionEnd]).toEqual([9, 9]);
    expect(doc.activeElement).toBe(pw);
    // Een stuk geselecteerd: blijft geselecteerd, ook terug naar verborgen.
    pw.setSelectionRange(2, 5);
    await eye.fire('click');
    await new Promise((r) => setTimeout(r, 5));
    expect([pw.type, pw.selectionStart, pw.selectionEnd]).toEqual(['password', 2, 5]);
  });

  it('met toetsen (focus op het oogje, geen mousedown) wisselt hij ook, en het veld krijgt de focus niet', async () => {
    const { reveal } = await import('../public/pwreveal.js');
    const pw = doc.body.appendChild(field('pw', 'password'));
    const eye = (reveal(pw as any, 'tonen', 'verbergen') as unknown as El).kids[1];
    pw.selectionStart = pw.selectionEnd = 4;
    eye.focus();
    const range = vi.spyOn(pw, 'setSelectionRange');
    await eye.fire('click');
    expect(pw.type).toBe('text');
    await new Promise((r) => setTimeout(r, 5));
    expect(range).not.toHaveBeenCalled();
    expect(doc.activeElement).toBe(eye);
  });
});

describe('C. de melding "niet hetzelfde" komt in beeld', () => {
  /** Een sameCheck met twee verschillende wachtwoorden, met nep-klok; geeft de check, de velden en visualViewport. */
  async function mismatch() {
    vi.useFakeTimers();
    const vv = new El('visualViewport');
    g.visualViewport = vv;
    const { sameCheck } = await import('../public/pwreveal.js');
    const a = field('pw', 'password'); const b = field('pw2', 'password'); const msg = new El('p');
    const same = sameCheck(a as any, b as any, msg as any, 'Niet gelijk');
    a.value = 'geheim-12'; b.value = 'geheim-13';
    return { same, a, b, msg, vv };
  }
  afterEach(() => { vi.useRealTimers(); });

  it('meteen, en bij elke stap van het toetsenbord opnieuw (Q-134: het komt in 3 tot 13 resizes)', async () => {
    const { same, b, msg, vv } = await mismatch();
    expect(same()).toBe(false);
    expect(doc.activeElement).toBe(b);
    expect(msg.textContent).toBe('Niet gelijk');
    expect(msg.scrolled).toBe(1);
    expect(vv.on.resize).toHaveLength(1);
    for (let i = 1; i <= 8; i++) { // om de ~80 ms een stap, samen 0,6 s
      vi.advanceTimersByTime(80);
      await vv.fire('resize');
      expect(msg.scrolled).toBe(1 + i);
    }
    expect(vv.on.resize).toHaveLength(1);
    vi.advanceTimersByTime(999); // nog geen seconde stil: hij luistert nog
    expect(vv.on.resize).toHaveLength(1);
    vi.advanceTimersByTime(1); // een seconde stil: klaar
    expect(vv.on.resize).toHaveLength(0);
    await vv.fire('resize');
    expect(msg.scrolled).toBe(9);
  });

  it('de eerste resize mag tot 3 s duren (Android start het toetsenbord nog); daarna niets meer', async () => {
    const { same, msg, vv } = await mismatch();
    same();
    vi.advanceTimersByTime(1600);
    expect(vv.on.resize).toHaveLength(1);
    await vv.fire('resize');
    expect(msg.scrolled).toBe(2);
    vi.advanceTimersByTime(1000);
    expect(vv.on.resize).toHaveLength(0);

    same();
    vi.advanceTimersByTime(2999);
    expect(vv.on.resize).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(vv.on.resize).toHaveLength(0);
    expect(msg.scrolled).toBe(3);
  });

  it('geen resize (een computer): na 3 s gaat de luisteraar weg, de pagina springt later niet', async () => {
    const { same, msg, vv } = await mismatch();
    same();
    vi.advanceTimersByTime(3000);
    expect(vv.on.resize).toHaveLength(0);
    await vv.fire('resize');
    expect(msg.scrolled).toBe(1);
  });

  it('melding weg (er wordt getypt): bij de volgende resize stopt hij zonder te scrollen', async () => {
    const { same, a, msg, vv } = await mismatch();
    same();
    await vv.fire('resize');
    expect(msg.scrolled).toBe(2);
    await a.fire('input');
    expect(msg.textContent).toBe('');
    await vv.fire('resize');
    expect(msg.scrolled).toBe(2);
    expect(vv.on.resize).toHaveLength(0);
  });

  it('focus naar een ander veld: bij de volgende resize stopt hij zonder te scrollen', async () => {
    const { same, a, msg, vv } = await mismatch();
    same();
    await vv.fire('resize');
    a.focus();
    await vv.fire('resize');
    expect(msg.scrolled).toBe(2);
    expect(vv.on.resize).toHaveLength(0);
  });

  it('een tweede keer versturen terwijl de eerste nog luistert: één luisteraar, één klok, die opnieuw 3 s wacht', async () => {
    const { same, msg, vv } = await mismatch();
    same();
    await vv.fire('resize');
    vi.advanceTimersByTime(500);
    same();
    expect(msg.scrolled).toBe(3);
    expect(vv.on.resize).toHaveLength(1);
    expect(vi.getTimerCount()).toBe(1);
    await vv.fire('resize');
    expect(msg.scrolled).toBe(4); // één scroll per resize, niet twee
    vi.advanceTimersByTime(1000);
    expect(vv.on.resize).toHaveLength(0);
    expect(vi.getTimerCount()).toBe(0);
    same(); same();
    expect(vv.on.resize).toHaveLength(1);
    vi.advanceTimersByTime(2999);
    expect(vv.on.resize).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(vv.on.resize).toHaveLength(0);
  });

  it('zonder visualViewport (oude browser): alleen scrollIntoView', async () => {
    const { sameCheck } = await import('../public/pwreveal.js');
    const a = field('pw', 'password'); const b = field('pw2', 'password'); const msg = new El('p');
    a.value = 'a'; b.value = 'b';
    expect(sameCheck(a as any, b as any, msg as any, 'x')()).toBe(false);
    expect(msg.scrolled).toBe(1);
  });
});

// ---------- B: de inlogpagina's ----------

/** Bouwt de pagina na zoals src/login.ts hem maakt (velden, dan de verstuurknop zonder type) en laadt het script. */
async function page(script: 'login' | 'signup' | 'accountlink', kind = '') {
  const form = Object.assign(new El('form'), { id: 'f' });
  const ids = script === 'login' ? ['email'] : script === 'signup' || kind === 'invite' ? ['name', 'email'] : [];
  for (const id of ids) form.appendChild(field(id));
  form.appendChild(field('pw', 'password'));
  if (script !== 'login') form.append(field('pw2', 'password'), Object.assign(new El('p'), { id: 'pw2-err' }));
  const submit = form.appendChild(new El('button')); // geen type: een verstuurknop
  doc.body.append(form, Object.assign(new El('p'), { id: 'err' }));
  Object.assign(doc.body.dataset, { pwShow: 'tonen', pwHide: 'verbergen', pwMismatch: 'niet gelijk', short: 'te kort', offline: 'offline', kind });
  for (const [id, v] of [['name', 'Sam'], ['email', 'sam@example.com'], ['pw', 'geheim-12'], ['pw2', 'geheim-12']]) {
    const f = doc.getElementById(id);
    if (f) f.value = v;
  }
  const answers: ((r: Response | null) => void)[] = [];
  const fetchMock = vi.fn(() => new Promise<Response | null>((r) => { answers.push(r); }));
  globalThis.fetch = fetchMock as unknown as typeof fetch;
  await import(`../public/${script}.js`);
  return { form, submit, fetchMock, answers, eyes: form.querySelectorAll('.pw-eye') };
}

describe('B. twee keer snel versturen geeft één verzoek', () => {
  for (const [script, kind] of [['login', ''], ['signup', ''], ['accountlink', 'invite'], ['accountlink', 'reset']] as const) {
    it(`${script}${kind ? ` (${kind})` : ''}: de verstuurknop gaat uit, het oogje niet; na een fout en na terug weer aan`, async () => {
      const p = await page(script, kind);
      expect(p.eyes.length).toBeGreaterThan(0);
      expect(p.form.querySelector('button')).toBe(p.eyes[0]); // de oude zoekopdracht vond het oogje
      p.form.fire('submit');
      await Promise.resolve();
      if (!p.submit.disabled) p.form.fire('submit'); // tweede tik: alleen als de knop nog aan staat
      await new Promise((r) => setTimeout(r, 5));
      expect(p.fetchMock).toHaveBeenCalledTimes(1);
      expect(p.submit.disabled).toBe(true);
      for (const eye of p.eyes) expect(eye.disabled).toBe(false);
      // Een fout: de knop kan weer.
      p.answers[0](new Response(JSON.stringify({ error: 'nee' }), { status: 400 }));
      await new Promise((r) => setTimeout(r, 5));
      expect(p.submit.disabled).toBe(false);
      expect(doc.getElementById('err')!.textContent).toBe('nee');
      // Terug uit de back-forward cache: weer aan.
      p.submit.disabled = true;
      await win.fire('pageshow');
      expect(p.submit.disabled).toBe(false);
    });
  }
});

// ---------- D: wachtwoord wijzigen in Instellingen ----------

describe('D. wachtwoord wijzigen: de knop is uit tijdens het verzoek', () => {
  it('uit vóór request, weer aan in finally (ook na een fout)', () => {
    const view = SCRIPTS['../public/settingsview.js'];
    const form = view.slice(view.indexOf('function passwordForm('), view.indexOf('const logoutFailed'));
    expect(form).toContain("const save = /** @type {HTMLButtonElement} */ (el('button', { type: 'submit', class: 'set-btn tint' }, t('set.save')));");
    const off = form.indexOf('save.disabled = true;');
    const req = form.indexOf("await request('POST', '/api/account/password'");
    expect(off).toBeGreaterThan(form.indexOf('if (!same()) return;'));
    expect(off).toBeLessThan(req);
    expect(form).toMatch(/finally \{ save\.disabled = false; \}/);
  });
});
