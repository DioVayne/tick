import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { call } from './helpers';
import { translate } from '../public/i18n.js';
import { linkPage, loginAssets, loginPage, signupPage } from '../src/login';

// Q-132: een oogje bij elk wachtwoordveld en een nieuw wachtwoord twee keer. Hier: de pagina's, dat het script zonder
// inlog te laden is, en public/pwreveal.js met een mini-DOM. In een echte browser is het los nagekeken.

const SCRIPTS = import.meta.glob<string>('../public/{login,accountlink,signup,pwreveal,dialog,settingsview,demobar}.js', { query: '?raw', import: 'default', eager: true });
const src = (name: string) => SCRIPTS[`../public/${name}.js`];

describe('de pagina\'s', () => {
  it('inloggen: oogje-teksten op <body>, geen herhaalveld, het script laadt pwreveal', () => {
    for (const lang of ['en', 'nl'] as const) {
      const html = loginPage(lang);
      expect(html).toContain(`data-pw-show="${translate(lang, 'login.show_password')}"`);
      expect(html).toContain(`data-pw-hide="${translate(lang, 'login.hide_password')}"`);
      expect(html).not.toContain('id="pw2"');
      expect(html).toContain('autocomplete="current-password"');
    }
    expect(src('login')).toContain("from './pwreveal.js'");
  });

  it('aanmelden (ook via /join), uitnodiging en reset: twee velden new-password en een plek voor de melding', () => {
    const join = { code: 'c', email: 'sam@example.com', name: 'Alex', title: 'Boodschappen' };
    for (const lang of ['en', 'nl'] as const) {
      for (const html of [signupPage(lang, false), signupPage(lang, true, join), linkPage(lang, 'invite', true), linkPage(lang, 'reset', true)]) {
        expect(html.match(/type="password"[^>]*autocomplete="new-password"/g)).toHaveLength(2);
        expect(html).toContain(`<label for="pw2">${translate(lang, 'login.password_again')}</label>`);
        expect(html).toContain('<p class="pw-err" id="pw2-err" role="alert"></p>');
        expect(html).toContain(`data-pw-mismatch="${translate(lang, 'login.password_mismatch').replace(/'/g, '&#39;')}"`);
        expect(html).not.toMatch(/<script>|<style|style=/);
      }
      expect(signupPage(lang, true, join)).toContain('autocomplete="username"'); // de hint voor de wachtwoordbeheerder blijft
      expect(linkPage(lang, 'reset', false)).not.toContain('data-pw-');
      // Reset: de zin dat je in alle browsers uitgelogd bent; niet bij uitnodigen of aanmelden.
      const logout = translate(lang, 'link.reset_logout');
      expect(linkPage(lang, 'reset', true)).toContain(`<p class="hint">${logout}</p>`);
      for (const html of [linkPage(lang, 'invite', true), signupPage(lang, true), linkPage(lang, 'reset', false)]) expect(html).not.toContain(logout);
    }
    for (const name of ['signup', 'accountlink']) {
      expect(src(name)).toMatch(/if \(!same\(\)\) return;/);
      expect(src(name)).toContain('conceal(form)');
    }
  });

  it('pwreveal.js is zonder inlog te laden en importeert niets (anders 401 op de inlogpagina)', async () => {
    expect(loginAssets).toContain('/pwreveal.js');
    expect(src('pwreveal')).not.toMatch(/^import /m);
    const res = await call('/pwreveal.js', { auth: null });
    expect(res.status).toBe(200);
    expect((await call('/settingsview.js', { auth: null })).status).toBe(401);
  });

  it('in de app: Instellingen, de wachtwoorddialoog en de demo hebben het oogje; een nieuw wachtwoord twee keer', () => {
    const view = src('settingsview');
    expect(view.match(/pwField\(t\('set\.(pw_current|pw_new|pw_again|delete_account_password|email_password)'\)/g)).toHaveLength(5);
    expect(view).toContain("sameCheck(next, again, mismatch, t('set.pw_mismatch'))");
    // settingsview heeft al een eigen functie reveal (een sectie openen): daar heet het oogje revealPw.
    expect(view).toContain("import { conceal, reveal as revealPw, sameCheck } from './pwreveal.js';");
    expect(view.match(/^function reveal\(/gm)).toHaveLength(1);
    expect(src('dialog')).toContain("reveal(input, t('login.show_password'), t('login.hide_password'))");
    expect(src('demobar')).toContain("sameCheck(pw, pw2, mismatch, t('login.password_mismatch'))");
    // Geen wachtwoordveld meer zonder oogje: elk type 'password' in de app gaat door reveal of pwField.
    for (const name of ['settingsview', 'dialog', 'demobar']) expect(src(name)).toContain('reveal');
  });
});

// ---------- pwreveal.js met een mini-DOM ----------

class Node {
  attrs: Record<string, string> = {};
  kids: Node[] = [];
  parentNode: Node | null = null;
  on: Record<string, (() => void)[]> = {};
  id = ''; className = ''; type = ''; title = ''; value = ''; textContent = ''; focused = 0;
  constructor(readonly tag: string) {}
  setAttribute(k: string, v: string) { this.attrs[k] = v; }
  getAttribute(k: string) { return this.attrs[k] ?? null; }
  removeAttribute(k: string) { delete this.attrs[k]; }
  appendChild(n: Node) { n.parentNode = this; this.kids.push(n); return n; }
  append(...ns: Node[]) { for (const n of ns) this.appendChild(n); }
  replaceChildren(...ns: Node[]) { this.kids = []; this.append(...ns); }
  replaceChild(n: Node, old: Node) { this.kids[this.kids.indexOf(old)] = n; n.parentNode = this; old.parentNode = null; }
  addEventListener(name: string, fn: () => void) { (this.on[name] ??= []).push(fn); }
  fire(name: string) { for (const fn of this.on[name] ?? []) fn(); }
  focus() { this.focused++; }
  scrollIntoView() { /* Q-133: zie test/wachtwoord-knop.test.ts */ }
  all(): Node[] { return [this, ...this.kids.flatMap((k) => k.all())]; }
  querySelectorAll(sel: string) { return this.all().filter((n) => sel === '.pw-eye' && n.className === 'pw-eye'); }
}

const g = globalThis as unknown as Record<string, unknown>;
beforeEach(() => { g.document = { createElement: (t: string) => new Node(t), createElementNS: (_: string, t: string) => new Node(t) }; });
afterEach(() => { delete g.document; });

const input = (id: string) => Object.assign(new Node('input'), { id, type: 'password' });

describe('pwreveal', () => {
  it('een echte knop naast het veld; de naam wisselt mee en de knop verstuurt nooit', async () => {
    const { reveal } = await import('../public/pwreveal.js');
    const form = new Node('form');
    const pw = form.appendChild(input('pw'));
    const wrap = reveal(pw as any, 'Wachtwoord tonen', 'Wachtwoord verbergen') as unknown as Node;
    expect(form.kids[0]).toBe(wrap); // op de plek van het veld
    expect(wrap.className).toBe('pw-wrap');
    const [field, button] = wrap.kids;
    expect(field).toBe(pw);
    expect(button.tag).toBe('button');
    expect(button.type).toBe('button');
    expect(button.attrs).toMatchObject({ 'aria-label': 'Wachtwoord tonen', 'aria-controls': 'pw' });
    expect(button.attrs['aria-pressed']).toBeUndefined();
    expect(button.kids[0].attrs['aria-hidden']).toBe('true');
    button.fire('click');
    expect(pw.type).toBe('text');
    expect(button.attrs['aria-label']).toBe('Wachtwoord verbergen');
    button.fire('click');
    expect(pw.type).toBe('password');
    expect(button.attrs['aria-label']).toBe('Wachtwoord tonen');
  });

  it('conceal zet alles terug op verborgen, met de goede knopnaam', async () => {
    const { conceal, reveal } = await import('../public/pwreveal.js');
    const form = new Node('form');
    const a = form.appendChild(input('a'));
    const b = form.appendChild(input('b'));
    for (const x of [a, b]) reveal(x as any, 'show', 'hide');
    for (const x of [a, b]) x.parentNode!.kids[1].fire('click');
    expect([a.type, b.type]).toEqual(['text', 'text']);
    conceal(form as any);
    expect([a.type, b.type]).toEqual(['password', 'password']);
    expect(a.parentNode!.kids[1].attrs['aria-label']).toBe('show');
  });

  it('sameCheck: verschillend geeft een melding bij het tweede veld en houdt wat er staat; typen haalt hem weg', async () => {
    const { sameCheck } = await import('../public/pwreveal.js');
    const a = input('pw'); const b = input('pw2'); const msg = new Node('p');
    const same = sameCheck(a as any, b as any, msg as any, 'Niet gelijk');
    a.value = 'geheim-12'; b.value = 'geheim-13';
    expect(same()).toBe(false);
    expect(msg.textContent).toBe('Niet gelijk');
    expect(b.attrs).toMatchObject({ 'aria-invalid': 'true', 'aria-describedby': 'pw2-err' });
    expect(b.focused).toBe(1);
    expect([a.value, b.value]).toEqual(['geheim-12', 'geheim-13']);
    b.fire('input');
    expect(msg.textContent).toBe('');
    expect(b.attrs['aria-invalid']).toBeUndefined();
    b.value = 'geheim-12';
    expect(same()).toBe(true);
  });
});
