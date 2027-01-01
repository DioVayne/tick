import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Q-95: de dialoog die het wachtwoord vraagt (askPassword in public/dialog.js), met een mini-DOM. In een echte browser
// is hij los nagekeken. En: de pagina vraagt het alleen in een websessie van de native app.

type Kid = FakeEl | string | null;
class FakeEl {
  value = ''; textContent = ''; disabled = false; readOnly = false; open = false; removed = false; focused = 0;
  on: Record<string, ((e: any) => unknown)[]> = {};
  constructor(readonly tag: string, readonly props: Record<string, any> = {}, readonly kids: Kid[] = []) {
    for (const [k, v] of Object.entries(props)) if (k.startsWith('on')) this.addEventListener(k.slice(2), v);
  }
  addEventListener(name: string, fn: (e: any) => unknown) { (this.on[name] ??= []).push(fn); }
  async fire(name: string, e: Record<string, unknown> = {}) {
    const ev = { target: this, prevented: false, preventDefault() { this.prevented = true; }, stopPropagation() {}, ...e };
    for (const fn of this.on[name] ?? []) await fn(ev);
    return ev;
  }
  focus() { this.focused++; }
  showModal() { this.open = true; }
  close() { this.open = false; }
  remove() { this.removed = true; }
  all(): FakeEl[] { return [this, ...this.kids.flatMap((k) => (k instanceof FakeEl ? k.all() : []))]; }
}
// Het oogje (Q-132, test/wachtwoord-zien.test.ts) laat het veld hier zoals het is.
vi.mock('../public/pwreveal.js', () => ({ reveal: (input: unknown) => input, conceal: () => {} }));
vi.mock('../public/render.js', () => ({ el: (tag: string, props = {}, ...kids: Kid[]) => new FakeEl(tag, props, kids.flat()) }));

const g = globalThis as unknown as Record<string, unknown>;
let shown: FakeEl[] = [];
beforeEach(() => { shown = []; g.document = { body: { append: (d: FakeEl) => shown.push(d) } }; });
afterEach(() => { delete g.document; });

async function open(run: (password: string) => Promise<unknown>) {
  const { askPassword } = await import('../public/dialog.js');
  const result = askPassword({ title: 'T', text: 'x', label: 'Wachtwoord', confirm: 'Verder', cancel: 'Annuleren', run });
  const dialog = shown.at(-1)!;
  const by = (tag: string) => dialog.all().filter((e) => e.tag === tag);
  const [ok, no] = by('button');
  return { result, dialog, input: by('input')[0], form: by('form')[0], ok, no, error: dialog.all().find((e) => e.props.role === 'alert')! };
}
const fail = (message: string, status?: number) => Object.assign(new Error(message), { status });

describe('askPassword', () => {
  it('een wachtwoordveld dat de telefoon kan invullen; het goede wachtwoord doet de stap en sluit', async () => {
    const run = vi.fn(async (p: string) => ({ key: 'k', p }));
    const d = await open(run);
    expect(d.input.props).toMatchObject({ type: 'password', autocomplete: 'current-password' });
    await d.form.fire('submit');
    expect(run).not.toHaveBeenCalled(); // leeg: niets versturen
    d.input.value = 'geheim-1';
    await d.form.fire('submit');
    expect(await d.result).toEqual({ key: 'k', p: 'geheim-1' });
    expect(d.dialog.removed).toBe(true);
    expect(d.input.value).toBe(''); // blijft nergens staan
  });

  it('een fout wachtwoord houdt de dialoog open met de melding; daarna kan het alsnog', async () => {
    const run = vi.fn().mockRejectedValueOnce(fail('Onjuist wachtwoord.', 403)).mockRejectedValueOnce(fail('Te veel pogingen.', 429)).mockResolvedValueOnce('ok');
    const d = await open(run);
    d.input.value = 'fout';
    await d.form.fire('submit');
    expect(d.dialog.open).toBe(true);
    expect(d.error.textContent).toBe('Onjuist wachtwoord.');
    expect(d.input.value).toBe('');
    expect(d.ok.disabled).toBe(false);
    d.input.value = 'goed';
    await d.form.fire('submit');
    expect(d.error.textContent).toBe('Te veel pogingen.');
    expect(d.input.value).toBe('goed'); // geen fout wachtwoord: niet opnieuw hoeven typen
    await d.form.fire('submit');
    expect(await d.result).toBe('ok');
  });

  it('annuleren geeft null; tijdens het verzoek sluit hij niet en gaat er maar één verzoek', async () => {
    const a = await open(async () => 'x');
    await a.no.fire('click');
    expect(await a.result).toBeNull();
    let done = (_: unknown) => {};
    const run = vi.fn(() => new Promise((r) => { done = r; }));
    const b = await open(run);
    b.input.value = 'p';
    const busy = b.form.fire('submit');
    await b.form.fire('submit');
    expect(run).toHaveBeenCalledTimes(1);
    expect(b.no.disabled).toBe(true);
    await b.dialog.fire('click');
    expect((await b.dialog.fire('cancel')).prevented).toBe(true);
    expect(b.dialog.open).toBe(true);
    done('klaar');
    await busy;
    expect(await b.result).toBe('klaar');
  });
});

describe('de pagina vraagt het alleen in de native app', () => {
  const VIEW = Object.values(import.meta.glob<string>('../public/settingsview.js', { query: '?raw', import: 'default', eager: true }))[0];
  it('withPassword doet in een browser alleen het verzoek', () => {
    expect(VIEW).toMatch(/async function withPassword\(run\) \{\s*if \(!CONFIG\.nativeSession\) return run\(\);/);
    expect(VIEW.match(/askPassword\(/g)).toHaveLength(1); // nergens anders
  });
  it('sleutel, verhuiscode, webhook en verhuizen met een webhook gaan erlangs', () => {
    expect(VIEW.match(/withPassword\(\(extra\) =>/g)).toHaveLength(4);
    expect(VIEW).not.toMatch(/request\('POST', '\/api\/(keys|move\/code)'(, \{ name, kind \})?\)/);
  });
});
