// "What's new" for the native Android app (ARCHITECTURE.md, "Native app", What's new and Help).
//
// public/news.js stays the only list of what changed, and public/i18n.js the only source of its sentences. This
// script turns the newest versions into what the app compiles:
//
//   android/tick/src/main/res/values/news.xml                                  the sentences, English (the default)
//   android/tick/src/main/res/values-nl/news.xml                               the sentences, Dutch
//   android/tick/src/main/kotlin/nl/detussenpartij/tick/feature/news/NewsList.kt   the versions, newest first
//
// All three are generated and committed (the Gradle build needs no Node); test/news-android.test.ts fails when they
// are stale. Never edit them by hand.
//
//   node tools/news-android.mjs           write the files
//   node tools/news-android.mjs --check   exit 1 when a committed file differs from what news.js gives now
//
// The rules:
// - Which versions: the web app shows the newest SHOWN versions that have a sentence for this Tick. The app gets
//   every version down to the SHOWN-th one that has a sentence everybody sees, so it can show exactly what the web
//   app shows on any Tick, and no older sentence makes the app larger.
// - `when`: a sentence that only counts on a Tick with some setting has `when: (c) => !!c.calendarFeeds` in news.js.
//   The app knows those settings as the flags of the server (`ServerConfig.flag("calendarFeeds")`, read from
//   /config.js), so a `when` must be a plain test of one setting; the script tries it out and refuses anything else.
// - A sentence is a string named like its key (`news.20261222.save` is `R.string.news_20261222_save`), escaped as
//   tools/i18n-android.mjs does. The keys do not go into android/tick/i18n-keys.txt.

import { STRINGS } from '../public/i18n.js';
import { NEWS, SHOWN } from '../public/news.js';
import { androidText, parseKeys, resourceName, variables } from './i18n-android.mjs';

/** The generated files, from the repo root. */
export const OUTPUT = {
  en: 'android/tick/src/main/res/values/news.xml',
  nl: 'android/tick/src/main/res/values-nl/news.xml',
  kotlin: 'android/tick/src/main/kotlin/nl/detussenpartij/tick/feature/news/NewsList.kt',
};

/**
 * The setting a `when` tests, or an error when it is more than a plain test of one setting.
 * @param {string} key the sentence, for the message
 * @param {(config: Record<string, unknown>) => boolean} when
 * @returns {string}
 */
export function flagOf(key, when) {
  const read = new Set();
  const spy = new Proxy({}, { get: (_, name) => { if (typeof name === 'string') read.add(name); return undefined; } });
  let off;
  try { off = when(spy); } catch { off = null; }
  const [flag] = read;
  if (read.size !== 1 || off !== false || when({ [flag]: true }) !== true || when({ [flag]: false }) !== false) {
    throw new Error(`"${key}": its \`when\` must be a plain test of one setting, like (c) => !!c.calendarFeeds; the Android app cannot follow anything else`);
  }
  if (!/^[A-Za-z][A-Za-z0-9]*$/.test(flag)) throw new Error(`"${key}": "${flag}" is not the name of a setting`);
  return flag;
}

/**
 * The versions the app gets: newest first, each sentence with the setting it needs (or null).
 * @param {typeof NEWS} news
 * @param {number} shown
 * @returns {{ date: string, items: { key: string, flag: string | null }[] }[]}
 */
export function versions(news = NEWS, shown = SHOWN) {
  const out = [];
  let forAll = 0;
  for (const v of news) {
    if (forAll >= shown) break;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(v.date)) throw new Error(`version "${v.date}": a version is a date, YYYY-MM-DD`);
    const items = v.items.map((i) => (typeof i === 'string' ? { key: i, flag: null } : { key: i.key, flag: flagOf(i.key, i.when) }));
    out.push({ date: v.date, items });
    if (items.some((i) => i.flag === null)) forAll++;
  }
  return out;
}

/**
 * The three files.
 * @param {{ news?: typeof NEWS, shown?: number, strings?: { en: Record<string, string>, nl: Record<string, string> }, listed?: string[] }} [input]
 *   `listed`: the keys of android/tick/i18n-keys.txt, to refuse a sentence that would be a string twice
 * @returns {{ en: string, nl: string, kotlin: string }}
 */
export function generate({ news = NEWS, shown = SHOWN, strings = STRINGS, listed = [] } = {}) {
  const list = versions(news, shown);
  const rows = list.flatMap((v) => v.items).map(({ key }) => {
    for (const lang of /** @type {const} */ (['en', 'nl'])) {
      if (typeof strings[lang][key] !== 'string') throw new Error(`"${key}" is not in public/i18n.js (${lang})`);
    }
    if (variables(strings.en[key]).length || variables(strings.nl[key]).length) throw new Error(`"${key}": a sentence of What's new has no {variables}`);
    if (listed.includes(key)) throw new Error(`"${key}" is also in android/tick/i18n-keys.txt; take it out there, this script makes its string`);
    return { key, name: resourceName(key) };
  });
  const xml = (/** @type {'en' | 'nl'} */ lang) => [
    '<?xml version="1.0" encoding="utf-8"?>',
    '<!-- Generated by tools/news-android.mjs from public/news.js and public/i18n.js. Do not edit:',
    '     change news.js and run: node tools/news-android.mjs -->',
    '<resources>',
    ...rows.map(({ key, name }) => `    <string name="${name}"${strings[lang][key].includes('%') ? ' formatted="false"' : ''}>${androidText(strings[lang][key], [])}</string>`),
    '</resources>',
    '',
  ].join('\n');
  const item = (/** @type {{ key: string, flag: string | null }} */ i) => `NewsItem(R.string.${resourceName(i.key)}${i.flag ? `, "${i.flag}"` : ''})`;
  const kotlin = [
    '// Generated by tools/news-android.mjs from public/news.js. Do not edit: change news.js and run: node tools/news-android.mjs',
    'package nl.detussenpartij.tick.feature.news',
    '',
    'import nl.detussenpartij.tick.R',
    'import nl.detussenpartij.tick.core.news.NewsItem',
    'import nl.detussenpartij.tick.core.news.NewsVersion',
    '',
    '/**',
    ' * "What\'s new" of the web app (public/news.js): the newest versions, newest first. A sentence with a second argument',
    ' * only counts on a Tick where the server has that setting on (`ServerConfig.flag`).',
    ' */',
    'internal object NewsList {',
    '    /** How many versions are shown at most (`SHOWN` in news.js). */',
    `    const val SHOWN = ${shown}`,
    '',
    '    val versions: List<NewsVersion> = listOf(',
    ...list.map((v) => `        NewsVersion("${v.date}", listOf(${v.items.map(item).join(', ')})),`),
    '    )',
    '}',
    '',
  ].join('\n');
  return { en: xml('en'), nl: xml('nl'), kotlin };
}

async function main() {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const { fileURLToPath } = await import('node:url');
  const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const check = process.argv.includes('--check');
  const out = generate({ listed: parseKeys(fs.readFileSync(path.join(root, 'android/tick/i18n-keys.txt'), 'utf8')) });
  let stale = 0;
  for (const kind of /** @type {const} */ (['en', 'nl', 'kotlin'])) {
    const file = path.join(root, OUTPUT[kind]);
    const old = fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : null;
    if (old === out[kind]) continue;
    stale++;
    if (check) { console.error(`stale: ${OUTPUT[kind]} (run: node tools/news-android.mjs)`); continue; }
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, out[kind]);
    console.log(`wrote ${OUTPUT[kind]}`);
  }
  if (check && stale) process.exit(1);
  if (!stale) console.log("Android's What's new is up to date");
}

if (typeof process !== 'undefined' && /news-android\.mjs$/.test(process.argv?.[1] ?? '')) {
  main().catch((err) => { console.error(err.message ?? err); process.exit(1); });
}
