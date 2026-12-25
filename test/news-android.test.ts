import { describe, expect, it } from 'vitest';
import { STRINGS } from '../public/i18n.js';
import { NEWS, SHOWN, visibleNews } from '../public/news.js';
import { parseKeys } from '../tools/i18n-android.mjs';
// tools/news-android.mjs: "What's new" of the native Android app (android/tick), generated from public/news.js.
import { OUTPUT, flagOf, generate, versions } from '../tools/news-android.mjs';

declare global {
  interface ImportMeta {
    glob<T = unknown>(pattern: string, options?: { query?: string; import?: string; eager?: boolean }): Record<string, T>;
  }
}

// The options of a glob must be written out at each call (Vite reads them from the source).
const KEYS = Object.values(import.meta.glob<string>('../android/tick/i18n-keys.txt', { query: '?raw', import: 'default', eager: true }))[0];
const files = {
  ...import.meta.glob<string>('../android/tick/src/main/res/values*/news.xml', { query: '?raw', import: 'default', eager: true }),
  ...import.meta.glob<string>('../android/tick/src/main/kotlin/nl/detussenpartij/tick/feature/news/NewsList.kt', { query: '?raw', import: 'default', eager: true }),
};
const committed = (kind: keyof typeof OUTPUT) => files[`../${OUTPUT[kind]}`];

describe("Android's What's new (tools/news-android.mjs)", () => {
  it('the committed files are what public/news.js gives now (else: node tools/news-android.mjs)', () => {
    const out = generate({ listed: parseKeys(KEYS) });
    for (const kind of ['en', 'nl', 'kotlin'] as const) expect(committed(kind), `${OUTPUT[kind]} is stale: run node tools/news-android.mjs`).toBe(out[kind]);
  });

  it('the app gets every version the web app can show, on a Tick with every setting on or off', () => {
    const got = versions();
    const dates = got.map((v) => v.date);
    const flags = [...new Set(got.flatMap((v) => v.items).map((i) => i.flag).filter((f): f is string => f !== null))];
    // Every mix of the settings a sentence asks for.
    for (let mix = 0; mix < 1 << flags.length; mix++) {
      const config = Object.fromEntries(flags.map((f, i) => [f, (mix & (1 << i)) !== 0]));
      const web = visibleNews(config);
      for (const v of web) expect(dates, `${v.date} with ${JSON.stringify(config)}`).toContain(v.date);
      // And the app's own rule (visible sentences, at most SHOWN versions) gives the same list.
      const app = got.map((v) => ({ date: v.date, items: v.items.filter((i) => i.flag === null || config[i.flag]).map((i) => i.key) }))
        .filter((v) => v.items.length).slice(0, SHOWN);
      expect(app).toEqual(web);
    }
    // No more than needed: the oldest version it has is one the web app shows when every setting is off.
    expect(visibleNews({}).map((v) => v.date)).toContain(dates[dates.length - 1]);
    expect(dates.length).toBeLessThanOrEqual(NEWS.length);
  });

  it('a `when` is a plain test of one setting; anything else is refused', () => {
    expect(flagOf('k', (c) => !!c.calendarFeeds)).toBe('calendarFeeds');
    expect(flagOf('k', (c) => c.openSignup === true)).toBe('openSignup');
    expect(() => flagOf('k', (c) => !!c.a && !!c.b)).toThrow('plain test of one setting');
    expect(() => flagOf('k', (c) => !c.calendarFeeds)).toThrow('plain test of one setting');
    expect(() => flagOf('k', () => true)).toThrow('plain test of one setting');
  });

  it('writes a string per sentence in both languages and a row per version', () => {
    const news = [
      { date: '2026-02-02', items: ['news.b', { key: 'news.c', when: (c: Record<string, unknown>) => !!c.calendarFeeds }] },
      { date: '2026-01-01', items: ['news.a'] },
      { date: '2025-12-31', items: ['news.old'] },
    ];
    const strings = {
      en: { 'news.a': "It's new", 'news.b': '100% faster', 'news.c': 'Calendar', 'news.old': 'Old' },
      nl: { 'news.a': 'Het is nieuw', 'news.b': '100% sneller', 'news.c': 'Agenda', 'news.old': 'Oud' },
    };
    const out = generate({ news, shown: 2, strings });
    expect(out.en).toContain(`<string name="news_a">It\\'s new</string>`);
    expect(out.nl).toContain('<string name="news_b" formatted="false">100% sneller</string>');
    expect(out.en).not.toContain('news_old');
    expect(out.kotlin).toContain('const val SHOWN = 2');
    expect(out.kotlin).toContain('NewsVersion("2026-02-02", listOf(NewsItem(R.string.news_b), NewsItem(R.string.news_c, "calendarFeeds"))),');
    expect(out.kotlin).toContain('NewsVersion("2026-01-01", listOf(NewsItem(R.string.news_a))),');
    expect(out.kotlin).not.toContain('2025-12-31');
    expect(() => generate({ news, shown: 2, strings: { en: strings.en, nl: {} } })).toThrow('"news.b" is not in public/i18n.js (nl)');
    expect(() => generate({ news, shown: 2, strings, listed: ['news.a'] })).toThrow('also in android/tick/i18n-keys.txt');
  });

  it('every sentence of the real list is in both languages', () => {
    for (const v of versions()) for (const i of v.items) {
      expect(STRINGS.en[i.key as keyof typeof STRINGS.en], i.key).toBeTruthy();
      expect(STRINGS.nl[i.key as keyof typeof STRINGS.nl], i.key).toBeTruthy();
    }
  });
});
