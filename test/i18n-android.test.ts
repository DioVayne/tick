import { describe, expect, it } from 'vitest';
import { STRINGS } from '../public/i18n.js';
// tools/i18n-android.mjs: the texts of the native Android app (android/tick), generated from public/i18n.js.
import { androidText, generate, parseKeys, resourceName, variables } from '../tools/i18n-android.mjs';

declare global {
  interface ImportMeta {
    glob<T = unknown>(pattern: string, options?: { query?: string; import?: string; eager?: boolean }): Record<string, T>;
  }
}

const KEYS = Object.values(import.meta.glob<string>('../android/tick/i18n-keys.txt', { query: '?raw', import: 'default', eager: true }))[0];
const xml = import.meta.glob<string>('../android/tick/src/main/res/values*/strings.xml', { query: '?raw', import: 'default', eager: true });
const EN = xml['../android/tick/src/main/res/values/strings.xml'];
const NL = xml['../android/tick/src/main/res/values-nl/strings.xml'];
const KT = Object.values(import.meta.glob<string>('../android/tick/src/main/kotlin/nl/detussenpartij/tick/ServerTexts.kt', { query: '?raw', import: 'default', eager: true }))[0];

describe('Android texts (tools/i18n-android.mjs)', () => {
  it('the committed files are what the key list gives now (else: node tools/i18n-android.mjs)', () => {
    const out = generate(KEYS);
    expect(EN, 'android/tick/src/main/res/values/strings.xml is stale').toBe(out.en);
    expect(NL, 'android/tick/src/main/res/values-nl/strings.xml is stale').toBe(out.nl);
    expect(KT, 'ServerTexts.kt is stale').toBe(out.kt);
  });

  it('every listed key exists in both languages and is in both files', () => {
    const keys = parseKeys(KEYS);
    expect(keys.length).toBeGreaterThan(0);
    for (const key of keys) {
      expect(STRINGS.en[key], `${key} (en)`).toBeTypeOf('string');
      expect(STRINGS.nl[key], `${key} (nl)`).toBeTypeOf('string');
      expect(EN).toContain(`<string name="${resourceName(key)}"`);
      expect(NL).toContain(`<string name="${resourceName(key)}"`);
    }
  });

  it('fails on a key that is missing in a language, listed twice or not a key', () => {
    const strings = { en: { 'a.b': 'A', 'only.en': 'x' }, nl: { 'a.b': 'A' } };
    expect(() => generate('a.b\nnot.there\n', strings)).toThrow('"not.there" is not in public/i18n.js (en)');
    expect(() => generate('only.en\n', strings)).toThrow('"only.en" is not in public/i18n.js (nl)');
    expect(() => generate('a.b\na.b\n', strings)).toThrow('listed twice');
    expect(() => generate('a.b extra\n', strings)).toThrow('one key per line');
  });

  it('reads the key list: one key per line, # starts a comment', () => {
    expect(parseKeys('# top\n\na.b\n  c.d_e  # why\r\n#x.y\n')).toEqual(['a.b', 'c.d_e']);
  });

  it('a line x.* means every key that starts with x.', () => {
    const strings = { en: { 'x.a': 'A', 'x.b_c': 'B', 'xy.a': 'C' }, nl: { 'x.a': 'A', 'x.b_c': 'B', 'xy.a': 'C' } };
    expect(parseKeys('xy.a\nx.*  # all\n', strings)).toEqual(['xy.a', 'x.a', 'x.b_c']);
    expect(() => parseKeys('x.a\nx.*\n', strings)).toThrow('"x.a" is listed twice');
    expect(() => parseKeys('z.*\n', strings)).toThrow('no key in public/i18n.js starts with "z."');
  });

  it('the app has a text of its own for every error of the server, with its variables in order', () => {
    const errors = Object.keys(STRINGS.en).filter((k) => k.startsWith('err.'));
    expect(errors.length).toBeGreaterThan(100);
    for (const key of errors) expect(KT).toContain(`    "${key}" to ServerSentence(R.string.${resourceName(key)}${variables(STRINGS.en[key]).map((v) => `, "${v}"`).join('')}),`);
  });

  it('names: dots become underscores, and a name means one key', () => {
    expect(resourceName('today.open_count_late')).toBe('today_open_count_late');
    expect(resourceName('news.20261122.help')).toBe('news_20261122_help');
    expect(() => resourceName('Today.title')).toThrow();
    expect(() => resourceName('a-b')).toThrow();
    expect(() => resourceName('new')).toThrow('reserved word');
    const twins = { en: { 'a.b_c': 'x', 'a_b.c': 'y' }, nl: { 'a.b_c': 'x', 'a_b.c': 'y' } };
    expect(() => generate('a.b_c\n', twins)).toThrow('"a_b_c" is also the name of "a_b.c"');
    // No two keys of the real file share a name, so any of them can be listed.
    const names = Object.keys(STRINGS.en).map(resourceName);
    expect(new Set(names).size).toBe(names.length);
  });

  it('variables are numbered in the order of the English text, the same in Dutch', () => {
    expect(variables('{n} of {total}, {n} left')).toEqual(['n', 'total']);
    const strings = { en: { 'x.y': 'Today: {n}, of which {late} overdue' }, nl: { 'x.y': '{late} te laat van de {n}' } };
    const out = generate('x.y\n', strings);
    expect(out.en).toContain('    <!-- {n}, {late} -->\n    <string name="x_y">Today: %1$s, of which %2$s overdue</string>');
    expect(out.nl).toContain('    <!-- {n}, {late} -->\n    <string name="x_y">%2$s te laat van de %1$s</string>');
    const differ = { en: { 'x.y': '{n} tasks' }, nl: { 'x.y': '{count} taken' } };
    expect(() => generate('x.y\n', differ)).toThrow('en has {n} and nl has {count}');
  });

  it('escapes what a strings.xml reads as something else', () => {
    expect(androidText(`It's "done" & <b>`, [])).toBe(`It\\'s \\"done\\" &amp; &lt;b&gt;`);
    expect(androidText('one\ntwo\\three', [])).toBe('one\\ntwo\\\\three');
    expect(androidText('@home', [])).toBe('\\@home');
    expect(androidText('?', [])).toBe('\\?');
    expect(androidText(' or ', [])).toBe('" or "');
    expect(androidText('a  b', [])).toBe('"a  b"');
    // A percent sign: doubled next to variables; alone the string is marked as not a format.
    expect(androidText('{pct}% left', ['pct'])).toBe('%1$s%% left');
    expect(androidText('100% done', [])).toBe('100% done');
    const out = generate('x.y\n', { en: { 'x.y': '100% done' }, nl: { 'x.y': '100% klaar' } });
    expect(out.en).toContain('<string name="x_y" formatted="false">100% done</string>');
    // Braces that are not a variable of this text stay as they are.
    expect(androidText('{title} {}', ['title'])).toBe('%1$s {}');
  });

  it('every text of public/i18n.js can be generated', () => {
    const all = Object.keys(STRINGS.en).join('\n');
    const out = generate(all);
    for (const file of [out.en, out.nl]) {
      expect(file.match(/<string name=/g)?.length).toBe(Object.keys(STRINGS.en).length);
      // What is left of a brace pair is never a variable that was missed.
      expect(file).not.toMatch(/<string[^>]*>[^<]*\{\w+\}[^<]*<\/string>/);
    }
  });
});
