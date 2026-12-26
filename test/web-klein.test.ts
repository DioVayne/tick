import { describe, expect, it } from 'vitest';
import { STRINGS } from '../public/i18n.js';

const render = Object.values(import.meta.glob<string>('../public/render.js', { query: '?raw', import: 'default', eager: true }))[0];
const android = import.meta.glob<string>('../android/app/src/main/res/values*/strings_voice.xml', { query: '?raw', import: 'default', eager: true });

// Q-104. De uitleg bij het inspreken noemt de knop waar je op moet tikken, zoals die heet.
describe('inspreken: de uitleg noemt de knop', () => {
  for (const [lang, tap] of [['en', 'Tap'], ['nl', 'Tik op']] as const) {
    it(`web, ${lang}`, () => {
      const s = STRINGS[lang] as Record<string, string>;
      expect(s['voice.hint']).toContain(`${tap} ${s['voice.stop']} `);
    });
  }
  it('Android, en en nl', () => {
    const files = Object.entries(android);
    expect(files).toHaveLength(2);
    for (const [path, xml] of files) {
      const text = (name: string) => new RegExp(`<string name="${name}">([^<]*)<`).exec(xml)![1];
      expect(text('voice_hint')).toContain(`${path.includes('values-nl') ? 'Tik op' : 'Tap'} ${text('voice_stop')} `);
    }
  });
});

// Een oude Android System WebView (91) kent deze niet; een fout in render() laat webpagina's in de app half leeg.
it('render.js gebruikt checkVisibility alleen met een terugval, en geen .at()', () => {
  expect(render.match(/checkVisibility\(/g)).toHaveLength(1);
  expect(render).toContain('e.checkVisibility ? e.checkVisibility() : ');
  expect(render).not.toMatch(/\.at\(/);
});
