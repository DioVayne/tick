// Texts for the native Android app (docs/native-plan.md, "Texts").
//
// public/i18n.js stays the only source of every text. The app lists the keys it uses in android/tick/i18n-keys.txt
// (one key per line, # starts a comment) and this script turns them into Android resources:
//
//   android/tick/src/main/res/values/strings.xml      English (the default)
//   android/tick/src/main/res/values-nl/strings.xml   Dutch
//   android/tick/src/main/kotlin/…/ServerTexts.kt      which text belongs to which error key of the server
//
// The files are generated and committed (the Gradle build needs no Node); test/i18n-android.test.ts fails when
// they are stale. Never edit them by hand.
//
//   node tools/i18n-android.mjs           write the files
//   node tools/i18n-android.mjs --check   exit 1 when a committed file differs from what the keys give now
//
// The rules:
// - Name: the key with every dot replaced by an underscore: `today.open_count` is `R.string.today_open_count`.
//   Keys only have a-z, 0-9, dots and underscores. The script refuses a key whose name would be the name of another
//   key in i18n.js (`a.b_c` next to `a_b.c`), so a name always means one key.
// - Variables: `{name}` becomes `%1$s`, `%2$s`, … numbered in the order the names first appear in the ENGLISH text;
//   Dutch uses the same numbers, whatever the word order. The names are in a comment above the string. Pass the
//   values in that order: `stringResource(R.string.today_open_count_late, n, late)`. A text with variables gets
//   `%%` for a literal percent sign.
// - A line `err.*` means every key that starts with `err.`: the server answers an error with one of those keys, and the
//   app says it in its own language (`errorText` in i18n.js). A new one in i18n.js comes along by itself.
// - Plurals: i18n.js has no plural forms, it has two keys (`x_one` for exactly 1 next to `x` or `x_many`) and the
//   code picks one with `n === 1`. The app does the same; each key is an ordinary <string>.
// - Everything else is escaped for a strings.xml (quotes, apostrophes, line breaks, &, <, leading or double spaces).
// - It fails on a key that is not in i18n.js in both languages, a key listed twice, or a text whose variables differ
//   between the languages.

import { STRINGS } from '../public/i18n.js';

/** The key list and the generated files, from the repo root. */
export const KEYS_FILE = 'android/tick/i18n-keys.txt';
export const OUTPUT = { en: 'android/tick/src/main/res/values/strings.xml', nl: 'android/tick/src/main/res/values-nl/strings.xml',
  kt: 'android/tick/src/main/kotlin/nl/detussenpartij/tick/ServerTexts.kt' };

const JAVA_WORDS = new Set(['abstract', 'assert', 'boolean', 'break', 'byte', 'case', 'catch', 'char', 'class', 'const', 'continue',
  'default', 'do', 'double', 'else', 'enum', 'extends', 'final', 'finally', 'float', 'for', 'goto', 'if', 'implements', 'import',
  'instanceof', 'int', 'interface', 'long', 'native', 'new', 'package', 'private', 'protected', 'public', 'return', 'short', 'static',
  'strictfp', 'super', 'switch', 'synchronized', 'this', 'throw', 'throws', 'transient', 'try', 'void', 'volatile', 'while',
  'true', 'false', 'null']);

/**
 * The Android resource name of an i18n key.
 * @param {string} key
 * @returns {string}
 */
export function resourceName(key) {
  if (!/^[a-z][a-z0-9_]*(\.[a-z0-9_]+)*$/.test(key)) throw new Error(`key "${key}": only a-z, 0-9, dots and underscores, starting with a letter`);
  const name = key.replaceAll('.', '_');
  if (JAVA_WORDS.has(name)) throw new Error(`key "${key}": "${name}" is a reserved word in Java`);
  return name;
}

/**
 * The keys in a key list file, in order; `x.*` becomes every key of `strings` that starts with `x.`.
 * @param {string} text
 * @param {{ en: Record<string, string> }} [strings] defaults to public/i18n.js
 * @returns {string[]}
 */
export function parseKeys(text, strings = STRINGS) {
  const keys = [];
  for (const [i, raw] of text.split(/\r?\n/).entries()) {
    const line = raw.replace(/#.*/, '').trim();
    if (!line) continue;
    if (/\s/.test(line)) throw new Error(`${KEYS_FILE}:${i + 1}: one key per line, got "${line}"`);
    const named = line.endsWith('.*') ? Object.keys(strings.en).filter((k) => k.startsWith(line.slice(0, -1))) : [line];
    if (!named.length) throw new Error(`${KEYS_FILE}:${i + 1}: no key in public/i18n.js starts with "${line.slice(0, -1)}"`);
    for (const key of named) {
      if (keys.includes(key)) throw new Error(`${KEYS_FILE}:${i + 1}: "${key}" is listed twice`);
      keys.push(key);
    }
  }
  return keys;
}

/**
 * The variable names in a text, in order of first appearance.
 * @param {string} text
 * @returns {string[]}
 */
export function variables(text) {
  return [...new Set([...text.matchAll(/\{(\w+)\}/g)].map((m) => m[1]))];
}

/**
 * A text as the content of a <string> element.
 * @param {string} text
 * @param {string[]} vars the variable names in argument order (from the English text); empty when it has none
 * @returns {string}
 */
export function androidText(text, vars) {
  let s = '';
  // Split into literal pieces and {name} variables, so escaping never touches a format argument.
  for (const part of text.split(/(\{\w+\})/)) {
    const m = /^\{(\w+)\}$/.exec(part);
    if (m && vars.includes(m[1])) { s += `%${vars.indexOf(m[1]) + 1}$s`; continue; }
    let lit = part
      .replaceAll('\\', '\\\\')
      .replaceAll("'", "\\'")
      .replaceAll('"', '\\"')
      .replaceAll('\n', '\\n')
      .replaceAll('\t', '\\t')
      .replaceAll('&', '&amp;')
      .replaceAll('<', '&lt;')
      .replaceAll('>', '&gt;');
    if (vars.length) lit = lit.replaceAll('%', '%%');
    s += lit;
  }
  // Android reads a leading @ or ? as a reference.
  if (/^[@?]/.test(s)) s = `\\${s}`;
  // Android drops spaces at the ends and folds double ones, unless the whole text is quoted.
  if (/^\s|\s$|\s{2}/.test(text)) s = `"${s}"`;
  return s;
}

/**
 * strings.xml for both languages, and the Kotlin table with the texts of the server's errors.
 * @param {string} keysText the content of the key list file
 * @param {{ en: Record<string, string>, nl: Record<string, string> }} [strings] defaults to public/i18n.js
 * @returns {{ en: string, nl: string, kt: string }}
 */
export function generate(keysText, strings = STRINGS) {
  const keys = parseKeys(keysText, strings);
  // A name must mean one key, also next to keys the app does not use (yet).
  const owner = new Map();
  for (const k of new Set([...Object.keys(strings.en), ...Object.keys(strings.nl)])) {
    const name = k.replaceAll('.', '_');
    owner.set(name, [...(owner.get(name) ?? []), k]);
  }
  const rows = keys.map((key) => {
    for (const lang of /** @type {const} */ (['en', 'nl'])) {
      if (typeof strings[lang][key] !== 'string') throw new Error(`key "${key}" is not in public/i18n.js (${lang})`);
    }
    const name = resourceName(key);
    const same = (owner.get(name) ?? []).filter((k) => k !== key);
    if (same.length) throw new Error(`key "${key}": "${name}" is also the name of "${same[0]}"; rename one of them`);
    const vars = variables(strings.en[key]);
    const nlVars = variables(strings.nl[key]);
    if ([...vars].sort().join() !== [...nlVars].sort().join()) {
      throw new Error(`key "${key}": en has {${vars.join('}, {')}} and nl has {${nlVars.join('}, {')}}`);
    }
    return { key, name, vars };
  });
  const file = (/** @type {'en' | 'nl'} */ lang) => {
    const lines = [
      '<?xml version="1.0" encoding="utf-8"?>',
      '<!-- Generated by tools/i18n-android.mjs from public/i18n.js and android/tick/i18n-keys.txt. Do not edit:',
      '     add the key to i18n-keys.txt and run: node tools/i18n-android.mjs -->',
      '<resources>',
    ];
    for (const { key, name, vars } of rows) {
      const text = strings[lang][key];
      if (vars.length) lines.push(`    <!-- ${vars.map((v) => `{${v}}`).join(', ')} -->`);
      // Without arguments Android does not format the text, but the build still wants to hear that a % is just a %.
      const plain = !vars.length && text.includes('%') ? ' formatted="false"' : '';
      lines.push(`    <string name="${name}"${plain}>${androidText(text, vars)}</string>`);
    }
    lines.push('</resources>', '');
    return lines.join('\n');
  };
  return { en: file('en'), nl: file('nl'), kt: serverTexts(rows.filter((r) => r.key.startsWith('err.'))) };
}

/**
 * The Kotlin table from an error key of the server to the app's own text, with the variables in argument order.
 * @param {{ key: string, name: string, vars: string[] }[]} rows
 * @returns {string}
 */
function serverTexts(rows) {
  return `// Generated by tools/i18n-android.mjs from public/i18n.js and android/tick/i18n-keys.txt. Do not edit:
// run node tools/i18n-android.mjs
package nl.detussenpartij.tick

/** The app's own text for every error key of the server; see [ServerText]. */
internal val SERVER_TEXTS: Map<String, ServerSentence> = mapOf(
${rows.map(({ key, name, vars }) => `    "${key}" to ServerSentence(${[`R.string.${name}`, ...vars.map((v) => `"${v}"`)].join(', ')}),`).join('\n')}
)
`;
}

async function main() {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const { fileURLToPath } = await import('node:url');
  const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const check = process.argv.includes('--check');
  const out = generate(fs.readFileSync(path.join(root, KEYS_FILE), 'utf8'));
  let stale = 0;
  for (const lang of /** @type {const} */ (['en', 'nl', 'kt'])) {
    const file = path.join(root, OUTPUT[lang]);
    const old = fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : null;
    if (old === out[lang]) continue;
    stale++;
    if (check) { console.error(`stale: ${OUTPUT[lang]} (run: node tools/i18n-android.mjs)`); continue; }
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, out[lang]);
    console.log(`wrote ${OUTPUT[lang]}`);
  }
  if (check && stale) process.exit(1);
  if (!stale) console.log('Android texts are up to date');
}

if (typeof process !== 'undefined' && /i18n-android\.mjs$/.test(process.argv?.[1] ?? '')) {
  main().catch((err) => { console.error(err.message ?? err); process.exit(1); });
}
