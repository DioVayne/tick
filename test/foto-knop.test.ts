import { expect, it } from 'vitest';
import { call } from './helpers';

/** De waarde van een eigenschap in de regel met precies deze selector. */
function prop(css: string, selector: string, name: string) {
  const at = css.indexOf(`\n${selector} {`);
  expect(at, selector).toBeGreaterThan(-1);
  const body = css.slice(css.indexOf('{', at) + 1, css.indexOf('}', at));
  return new RegExp(`(?:^|[;\\s])${name}:\\s*([^;]+)`).exec(body)?.[1].trim() ?? '';
}

function luminance(hex: string) {
  expect(hex, 'een vaste kleur, geen themakleur').toMatch(/^#([0-9a-f]{3}|[0-9a-f]{6})$/i);
  const h = hex.length === 4 ? [...hex.slice(1)].map((c) => c + c).join('') : hex.slice(1);
  const [r, g, b] = [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16) / 255).map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

const contrast = (a: string, b: string) => {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};

// Q-118. De grote foto staat in elk thema op donker; met --fill was Downloaden in het lichte thema wit op bijna wit.
it('de knoppen onder een grote foto zijn leesbaar, ook bij aanwijzen en focus', async () => {
  const css = await (await call('/style.css')).text();
  const grounds = [prop(css, '.att-bar .pill', 'background'), prop(css, '.att-bar .pill:hover, .att-bar .pill:focus-visible', 'background')];
  for (const bg of grounds) {
    for (const text of [prop(css, '.att-bar .pill', 'color'), prop(css, '.att-bar .att-viewer-del', 'color')]) {
      expect(contrast(text, bg), `${text} op ${bg}`).toBeGreaterThanOrEqual(4.5);
    }
  }
});
