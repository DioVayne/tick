// De inhoud van "Wat is er nieuw" (de weergave staat in whatsnew.js). Een versie heet naar de dag waarop hij live
// ging (YYYY-MM-DD): de web-app heeft geen versienummer, en een datum staat vanzelf op volgorde. Een nieuwe zichtbare
// wijziging = een zin erbij in de versie van vandaag, of een nieuwe versie bovenaan; hooguit MAX_ITEMS zinnen per versie.
// Elke zin is een sleutel in public/i18n.js (en + nl). Een zin kan `when` hebben: dan komt hij alleen op een Tick
// waar die functie aan staat (bijvoorbeeld de agenda). Geen imports: de tests lezen dit bestand direct.

/** @typedef {string | { key: string, when: (config: Record<string, unknown>) => boolean }} NewsItem */

/** Nieuwste eerst; hooguit MAX_ITEMS zinnen per versie (test/whatsnew.test.ts controleert dat). @type {{ date: string, items: NewsItem[] }[]} */
export const NEWS = [
  { date: '2027-01-01', items: ['news.20270101.password'] },
  { date: '2026-12-28', items: ['news.20261228.android', 'news.20261228.tidy_desc', 'news.20261228.undo_again', { key: 'news.20261228.share_email', when: (c) => !!c.openSignup }] },
  { date: '2026-12-27', items: ['news.20261227.android', 'news.20261227.logout', { key: 'news.20261227.clock', when: (c) => !!c.calendarFeeds }, 'news.20261227.old_browser'] },
  { date: '2026-12-26', items: ['news.20261226.android', 'news.20261226.safe', 'news.20261226.keeps', 'news.20261226.sharing'] },
  { date: '2026-12-25', items: ['news.20261225.newest'] },
  { date: '2026-12-22', items: ['news.20261222.celebrate', 'news.20261222.save'] },
  { date: '2026-12-21', items: ['news.20261221.gear', 'news.20261221.theme', 'news.20261221.update', 'news.20261221.badge'] },
  { date: '2026-12-20', items: ['news.20261220.search', 'news.20261220.first_task', 'news.20261220.tidy_up', 'news.20261220.login'] },
  { date: '2026-12-19', items: [{ key: 'news.20261219.android_colors', when: (c) => !!c.calendarFeeds }] },
  { date: '2026-12-18', items: [{ key: 'news.20261218.grid_colors', when: (c) => !!c.calendarFeeds }, { key: 'news.20261218.cal_return', when: (c) => !!c.calendarFeeds }, 'news.20261218.manager_grid', { key: 'news.20261218.cal_compact', when: (c) => !!c.calendarFeeds }] },
  { date: '2026-12-17', items: [{ key: 'news.20261217.phone_calendar', when: (c) => !!c.calendarFeeds }, { key: 'news.20261217.now_line', when: (c) => !!c.calendarFeeds }, { key: 'news.20261217.phone_button', when: (c) => !!c.calendarFeeds }, { key: 'news.20261217.android_grid', when: (c) => !!c.calendarFeeds }] },
  { date: '2026-12-16', items: [{ key: 'news.20261216.info_calendar', when: (c) => !!c.calendarFeeds }, { key: 'news.20261216.link_help', when: (c) => !!c.calendarFeeds }] },
  { date: '2026-12-15', items: [{ key: 'news.20261215.agenda', when: (c) => !!c.calendarFeeds }, { key: 'news.20261215.sources', when: (c) => !!c.calendarFeeds }, 'news.20261215.nth_weekday', 'news.20261215.remind'] },
  { date: '2026-12-13', items: ['news.20261213.duplicate'] },
  { date: '2026-12-10', items: ['news.20261210.combine', 'news.20261210.lapse', 'news.20261210.ha_icon'] },
  { date: '2026-12-07', items: ['news.20261207.switch', { key: 'news.20261207.agenda', when: (c) => !!c.calendarFeeds }, 'news.20261207.icon'] },
  { date: '2026-12-06', items: ['news.20261206.stale'] },
  { date: '2026-12-05', items: ['news.20261205.today', { key: 'news.20261205.not_busy', when: (c) => !!c.calendarFeeds }] },
  { date: '2026-12-04', items: [{ key: 'news.20261204.calendar_tip', when: (c) => !!c.calendarFeeds }] },
  { date: '2026-12-03', items: ['news.20261203.bottombar', 'news.20261203.newest', { key: 'news.20261203.confirm', when: (c) => !!c.openSignup }] },
  { date: '2026-12-02', items: ['news.20261202.offline', 'news.20261202.sharing'] },
  { date: '2026-11-28', items: ['news.20261128.snooze', 'news.20261128.taken', 'news.20261128.newpanel'] },
  { date: '2026-11-26', items: ['news.20261126.faster', 'news.20261126.design'] },
  { date: '2026-11-25', items: ['news.20261125.hatrigger_when'] },
  { date: '2026-11-24', items: ['news.20261124.hatrigger', 'news.20261124.hatrigger_add'] },
  { date: '2026-11-23', items: ['news.20261123.import', { key: 'news.20261123.agenda', when: (c) => !!c.calendarFeeds }, 'news.20261123.address', 'news.20261123.listpill'] },
  { date: '2026-11-22', items: ['news.20261122.whatsnew', 'news.20261122.welcome', 'news.20261122.pushbar', 'news.20261122.help'] },
  { date: '2026-11-20', items: ['news.20261120.quickdate', 'news.20261120.testpush', 'news.20261120.security', 'news.20261120.android'] },
  { date: '2026-11-19', items: ['news.20261119.repeat', 'news.20261119.repeat_end', 'news.20261119.share3'] },
  { date: '2026-11-12', items: ['news.20261112.remind', { key: 'news.20261112.clash', when: (c) => !!c.calendarFeeds }, 'news.20261112.row', 'news.20261112.settings'] },
];

export const MAX_ITEMS = 4;
/** Zoveel versies staan er in Instellingen. */
export const SHOWN = 4;

/**
 * De versies die op deze Tick iets te melden hebben (hooguit SHOWN), met alleen de zinnen die hier gelden.
 * @param {Record<string, unknown>} config CONFIG uit settings.js
 * @returns {{ date: string, items: string[] }[]}
 */
export function visibleNews(config) {
  return NEWS.map((v) => ({
    date: v.date,
    items: v.items.filter((i) => typeof i === 'string' || i.when(config)).map((i) => (typeof i === 'string' ? i : i.key)),
  })).filter((v) => v.items.length).slice(0, SHOWN);
}

/**
 * Is er een versie nieuwer dan `seen`?
 * @param {string | null | undefined} seen YYYY-MM-DD of niets
 * @param {Record<string, unknown>} config
 */
export function hasUnseen(seen, config) {
  const top = visibleNews(config)[0];
  return !!top && (!seen || seen < top.date);
}
