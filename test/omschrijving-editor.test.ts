import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createEditor } from '../public/editor.js';

// De omschrijving openen en sluiten zonder te typen mag een nieuwere tekst (van een ander, of van een ander apparaat) niet
// overschrijven. De Workers-runtime heeft geen DOM: een klein nagemaakt document met net genoeg voor editor.js.

class FakeElement {
  tag: string; value = ''; textContent = ''; style: Record<string, string> = {}; children: FakeElement[] = [];
  listeners: Record<string, ((e: any) => void)[]> = {};
  className = ''; tabIndex = 0; placeholder = ''; maxLength = 0;
  constructor(tag: string) { this.tag = tag; }
  setAttribute() {}
  addEventListener(type: string, fn: (e: any) => void) { (this.listeners[type] ??= []).push(fn); }
  fire(type: string, e: Record<string, unknown> = {}) { for (const fn of this.listeners[type] ?? []) fn({ target: this, preventDefault() {}, stopPropagation() {}, ...e }); }
  append(...kids: FakeElement[]) { this.children.push(...kids); }
  replaceChildren(...kids: FakeElement[]) { this.children = kids; }
  getClientRects() { return []; }
  setSelectionRange() {}
  closest() { return null; }
  remove() {}
  focus() {}
  /** Alle tekst eronder. */
  text(): string { return this.textContent + this.children.map((k) => (typeof k === 'string' ? k : k.text())).join(''); }
}

let box: FakeElement; let ed: ReturnType<typeof createEditor>;
const onChange = vi.fn(); const onCommit = vi.fn();
const area = () => box.children[0];
const type = (text: string) => { area().value = text; area().fire('input'); };
const EXITS: [string, () => void][] = [['wegklikken', () => area().fire('blur')], ['Esc', () => area().fire('keydown', { key: 'Escape' })]];

beforeEach(() => {
  vi.stubGlobal('Element', FakeElement);
  vi.stubGlobal('document', {
    createElement: (tag: string) => new FakeElement(tag), createElementNS: (_: string, tag: string) => new FakeElement(tag),
    createTextNode: (v: string) => Object.assign(new FakeElement('#text'), { textContent: v }), createDocumentFragment: () => new FakeElement('#frag'),
  });
  onChange.mockReset(); onCommit.mockReset();
  box = new FakeElement('div');
  ed = createEditor(box as any, { value: 'tekst A', onChange, onCommit, placeholder: 'leeg' });
  ed.focus();
  expect(area().value).toBe('tekst A');
});
afterEach(() => vi.unstubAllGlobals());

describe.each(EXITS)('omschrijving sluiten met %s', (_name, leave) => {
  it('zonder typen: niets opslaan, en een intussen nieuwere tekst staat er', () => {
    ed.setValue('tekst B');
    expect(area().value).toBe('tekst A'); // niets onder de cursor vervangen
    leave();
    expect(onCommit).not.toHaveBeenCalled();
    expect(box.text()).toBe('tekst B');
  });

  it('zonder typen en zonder nieuwere tekst: niets opslaan, dezelfde tekst', () => {
    leave();
    expect(onCommit).not.toHaveBeenCalled();
    expect(box.text()).toBe('tekst A');
  });

  it('getypt en al tussentijds opgeslagen: daarna sluiten slaat niet nog eens op', () => {
    type('tekst A2');
    expect(onChange).toHaveBeenCalledWith('tekst A2');
    ed.setValue('tekst A2'); // de wachttijd is om: opgeslagen, het paneel geeft de stand van de taak door
    ed.setValue('tekst B');
    leave();
    expect(onCommit).not.toHaveBeenCalled();
    expect(box.text()).toBe('tekst B');
  });

  it('getypt en nog niet opgeslagen: die tekst wordt opgeslagen', () => {
    ed.setValue('tekst B');
    type('tekst A2');
    leave();
    expect(onCommit.mock.calls).toEqual([['tekst A2']]);
    expect(box.text()).toBe('tekst A2');
  });

  it('een wijziging zonder input-event telt ook', () => {
    area().value = 'gedicteerd';
    leave();
    expect(onCommit.mock.calls).toEqual([['gedicteerd']]);
  });

  it('opnieuw openen begint met de nieuwste tekst', () => {
    ed.setValue('tekst B');
    leave();
    ed.focus();
    expect(area().value).toBe('tekst B');
  });
});

it('dezelfde tekst nog eens doorgeven bouwt de leesweergave niet opnieuw op (een tik erop zou verloren gaan)', () => {
  area().fire('blur');
  const view = area();
  ed.setValue('tekst A');
  expect(area()).toBe(view);
  ed.setValue('tekst B');
  expect(box.text()).toBe('tekst B');
});
