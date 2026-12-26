// Golden fixtures for the native Android app (docs/native-plan.md, "Logic parity").
//
// The rules Tick shares between the PWA, the server and the app live in pure JavaScript modules in public/. The app has
// a Kotlin port of each in android/logic. This script runs the JavaScript originals over a fixed set of inputs and
// writes inputs + answers to android/logic/src/test/resources/golden/<module>.json (committed). The Kotlin tests read
// those files and must give the same answers; test/golden.test.ts fails when the committed files are stale.
//
//   node tools/golden.mjs           write the fixtures
//   node tools/golden.mjs --check   exit 1 when a committed fixture differs from what the JavaScript gives now
//   node tools/golden.mjs --collation   write the table of the Kotlin text order again (see "Intl.Collator" below)
//
// Adding a module: write a function like today() below that returns { cases… }, add it to MODULES, run the script,
// and read the file in a Kotlin test with Golden.load("<module>") (android/logic/src/test/.../Golden.kt).
//
// Dates for clock changes are well in the past on purpose, so that Node, the Workers runtime (vitest) and Java agree on
// the time zone rules: each carries its own copy of the tz database, and a rule for a recent or coming date can differ
// between copies (tzdata 2026f moved Cuba's clock change of November 2026 after the fact; Node still had 2026e).

import { KeyedError, STRINGS, getLocale, setLocale } from '../public/i18n.js';
import { BADGE_OFF_KEY, badgeLabel, dueCount, dueTasks, faviconSvg } from '../public/badge.js';
import { agenda, dayKey, monthGrid, parseTime, pickerDefault, quickDays, startOfDay, taskMoments, tasksByDay } from '../public/calendar.js';
import { DAY_RESET, LAPSE_GAP_MS, lapseAt, openAfter, validReset } from '../public/lapse.js';
import { applyListOp, findList, listColor, mergeLists, normName, pillTarget, sameName } from '../public/lists.js';
import { countTasks, parseMarkdown, plainText, safeHref, toggleTask } from '../public/markdown.js';
import { createClock, msToNextMinute } from '../public/clock.js';
import { findDate } from '../public/quickdate.js';
import { MAX_DAYS, PAGE_DAYS, allDayTitles, dayEvents, daySlots, gridDays, openHour, tipSet, todayAgenda } from '../public/agendagrid.js';
import { EVENT_MS, eventMs, googleCalendarUrl } from '../public/ics.js';
import { DAY as REVIEW_DAY, isStale, nextIndex, reviewPrefsOf, staleDays, staleTasks, topOf } from '../public/review.js';
import {
  buildRule, chipDays, customState, describeRule, formatRule, fromWallInput, getDefaultTime, getTimeZone, isSubDay, nextOccurrence,
  normalizeRule, occurrencesBetween, parseRule, quickRules, setDefaultTime, setTimeZone, setWeekStart, toWallInput, untilOf, wallToUtc,
  weekdayOrder, withUntil, zonedParts, zonedToUtc,
} from '../public/repeat.js';
import { BIG_MIN, KINDS, SMALL_MAX, countKinds, kindOf, kindsPresent } from '../public/aisort.js';
import { slotTarget, todayDefault, todaySections } from '../public/today.js';

/** Where the fixtures live, from the repo root. */
export const FIXTURE_DIR = 'android/logic/src/test/resources/golden';

/** Run `fn` with Tick's time zone set to `zone` (the JavaScript keeps it in a global), then put the old one back. */
function inZone(zone, fn) {
  const before = getTimeZone();
  if (setTimeZone(zone) !== zone) throw new Error(`unknown time zone ${zone}`);
  try { return fn(); } finally { setTimeZone(before); }
}

const iso = (ms) => new Date(ms).toISOString();

/** A task as the API gives it, with only the fields the module reads. */
const task = (id, remind_at, extra = {}) => ({ id, remind_at, done: 0, parent_id: null, deleted_at: null, cond_wait: false, ...extra });

const AMS = 'Europe/Amsterdam';

// public/today.js → nl.detussenpartij.tick.logic.Today
function today() {
  const basic = [
    task('tonight', '2026-10-21T20:00:00Z'),
    task('overdue', '2026-10-19T08:00:00Z'),
    task('morning', '2026-10-21T06:00:00Z'),
    task('tomorrow', '2026-10-22T07:00:00Z'),
    task('no-time', null),
    task('subtask', '2026-10-21T06:00:00Z', { parent_id: 'x' }),
    task('done', '2026-10-21T06:00:00Z', { done: 1 }),
    task('trashed', '2026-10-21T06:30:00Z', { deleted_at: '2026-10-20T10:00:00Z' }),
  ];
  const sections = [
    { name: 'overdue and today, earliest first', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: [], tasks: basic },
    { name: 'a just ticked task stays, also a repeat that moved to tomorrow', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: ['done', 'tomorrow'], tasks: basic },
    { name: 'a just ticked task without a time comes last', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: ['no-time'],
      tasks: [task('overdue', '2026-10-19T08:00:00Z'), task('morning', '2026-10-21T06:00:00Z'), task('no-time', null, { done: 1 })] },
    { name: 'a just ticked subtask or trashed task never shows', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: ['subtask', 'trashed'], tasks: basic },
    { name: 'the same time keeps the given order', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: [],
      tasks: [task('b', '2026-10-21T12:00:00Z'), task('a', '2026-10-21T12:00:00Z'), task('first', '2026-10-21T11:59:59Z'), task('c', '2026-10-21T12:00:00.000Z')] },
    { name: 'the day follows the time zone: 00:30 tomorrow in Amsterdam', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: [],
      tasks: [task('late-evening', '2026-10-21T22:30:00Z')] },
    { name: 'the day follows the time zone: the same task in UTC', zone: 'UTC', now: '2026-10-21T10:00:00Z', justDone: [],
      tasks: [task('late-evening', '2026-10-21T22:30:00Z')] },
    { name: 'edges of the day in UTC', zone: 'UTC', now: '2026-10-21T00:00:00Z', justDone: [],
      tasks: [task('last-ms-yesterday', '2026-10-20T23:59:59.999Z'), task('midnight', '2026-10-21T00:00:00Z'),
        task('last-ms-today', '2026-10-21T23:59:59.999Z'), task('next-midnight', '2026-10-22T00:00:00Z')] },
    { name: 'waiting for a place after its time is not overdue (condall)', zone: AMS, now: '2026-10-21T10:00:00Z', justDone: [],
      tasks: [task('waits', '2026-10-19T08:00:00Z', { cond_wait: true }), task('plain', '2026-10-19T09:00:00Z'),
        task('waits-from-now', '2026-10-21T10:00:00Z', { cond_wait: true }), task('waits-later', '2026-10-21T10:00:01Z', { cond_wait: true })] },
    // Clock changes: the day is 23 or 25 hours long.
    { name: 'Amsterdam, the night the clock goes forward (23 hours)', zone: AMS, now: '2026-03-29T00:30:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2026-03-28T22:59:59Z'), task('00:00', '2026-03-28T23:00:00Z'), task('03:00 summer time', '2026-03-29T01:00:00Z'),
        task('23:59 today', '2026-03-29T21:59:59Z'), task('00:00 tomorrow', '2026-03-29T22:00:00Z')] },
    { name: 'Amsterdam, the night the clock goes back (25 hours)', zone: AMS, now: '2026-10-25T00:30:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2026-10-24T21:59:59Z'), task('00:00', '2026-10-24T22:00:00Z'), task('second 02:30', '2026-10-25T01:30:00Z'),
        task('23:59 today', '2026-10-25T22:59:59Z'), task('00:00 tomorrow', '2026-10-25T23:00:00Z')] },
    { name: 'New York, the night the clock goes back', zone: 'America/New_York', now: '2026-11-01T05:30:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2026-11-01T03:59:59Z'), task('00:00', '2026-11-01T04:00:00Z'), task('23:59 today', '2026-11-02T04:59:59Z'), task('00:00 tomorrow', '2026-11-02T05:00:00Z')] },
    { name: 'New York, evening while it is already tomorrow in UTC', zone: 'America/New_York', now: '2026-07-04T02:00:00Z', justDone: [],
      tasks: [task('this morning', '2026-07-03T13:00:00Z'), task('yesterday', '2026-07-03T03:59:59Z'), task('tomorrow in New York', '2026-07-04T04:00:00Z')] },
    { name: 'Kolkata, half-hour zone, just after midnight', zone: 'Asia/Kolkata', now: '2026-10-21T19:00:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2026-10-21T18:29:59Z'), task('00:00', '2026-10-21T18:30:00Z'), task('23:59 today', '2026-10-22T18:29:59Z'), task('00:00 tomorrow', '2026-10-22T18:30:00Z')] },
    { name: 'Auckland, the night the clock goes forward', zone: 'Pacific/Auckland', now: '2026-09-26T13:30:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2026-09-26T11:59:59Z'), task('00:00', '2026-09-26T12:00:00Z'), task('23:59 today', '2026-09-27T10:59:59Z'), task('00:00 tomorrow', '2026-09-27T11:00:00Z')] },
    { name: 'Kiritimati, 14 hours ahead', zone: 'Pacific/Kiritimati', now: '2026-10-21T10:30:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2026-10-21T09:59:59Z'), task('00:00', '2026-10-21T10:00:00Z'), task('00:00 tomorrow', '2026-10-22T10:00:00Z')] },
    // Midnight itself does not exist or exists twice.
    { name: 'Cairo, midnight does not exist (clock forward at 00:00)', zone: 'Africa/Cairo', now: '2025-04-25T06:00:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2025-04-24T21:59:59Z'), task('01:00 summer time', '2025-04-24T22:00:00Z'), task('23:59 today', '2025-04-25T20:59:59Z'), task('00:00 tomorrow', '2025-04-25T21:00:00Z')] },
    { name: 'Cairo, the day the clock goes back at midnight', zone: 'Africa/Cairo', now: '2025-10-30T12:00:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2025-10-29T20:59:59Z'), task('00:00', '2025-10-29T21:00:00Z'), task('first 23:30', '2025-10-30T20:30:00Z'),
        task('second 23:30', '2025-10-30T21:30:00Z'), task('00:00 tomorrow', '2025-10-30T22:00:00Z')] },
    { name: 'Havana, midnight does not exist (clock forward at 00:00)', zone: 'America/Havana', now: '2025-03-09T15:00:00Z', justDone: [],
      tasks: [task('22:59 yesterday', '2025-03-09T03:59:59Z'), task('23:00 yesterday', '2025-03-09T04:00:00Z'), task('01:00 summer time', '2025-03-09T05:00:00Z'),
        task('23:59 today', '2025-03-10T03:59:59Z'), task('00:00 tomorrow', '2025-03-10T04:00:00Z')] },
    { name: 'Havana, midnight exists twice (clock back at 01:00)', zone: 'America/Havana', now: '2025-11-02T15:00:00Z', justDone: [],
      tasks: [task('23:59 yesterday', '2025-11-02T03:59:59Z'), task('first 00:30', '2025-11-02T04:30:00Z'), task('second 00:30', '2025-11-02T05:30:00Z'),
        task('23:59 today', '2025-11-03T04:59:59Z'), task('00:00 tomorrow', '2025-11-03T05:00:00Z')] },
  ].map((c) => inZone(c.zone, () => {
    const { late, today: rest, start } = todaySections(c.tasks, new Map(c.justDone.map((id) => [id, {}])), Date.parse(c.now));
    return { ...c, expect: { late: late.map((t) => t.id), today: rest.map((t) => t.id), dayStart: iso(start) } };
  }));

  const defaults = [
    { name: 'the next full hour', zone: AMS, now: '2026-10-21T10:00:00Z' },
    { name: 'one minute before the hour', zone: AMS, now: '2026-10-21T10:59:00Z' },
    { name: '22:59 gives 23:00', zone: AMS, now: '2026-10-21T20:59:59Z' },
    { name: 'after 23:00 not tomorrow but 23:59', zone: AMS, now: '2026-10-21T21:30:00Z' },
    { name: '23:59 stays 23:59', zone: AMS, now: '2026-10-21T21:59:59Z' },
    { name: 'just after midnight', zone: AMS, now: '2026-10-21T22:00:00Z' },
    { name: 'UTC', zone: 'UTC', now: '2026-10-21T10:00:00Z' },
    { name: 'half-hour zone', zone: 'Asia/Kolkata', now: '2026-10-21T10:10:00Z' },
    { name: 'the hour that is skipped when the clock goes forward', zone: AMS, now: '2026-03-29T00:30:00Z' },
    { name: 'the hour that comes twice when the clock goes back', zone: AMS, now: '2026-10-25T00:30:00Z' },
    { name: 'end of the month', zone: 'America/New_York', now: '2026-12-01T04:30:00Z' },
    { name: 'end of the year', zone: 'Pacific/Auckland', now: '2026-12-31T10:15:00Z' },
  ].map((c) => inZone(c.zone, () => ({ ...c, expect: todayDefault(Date.parse(c.now)) })));

  const slots = [[false, false], [false, true], [true, false], [true, true]]
    .map(([page, isToday]) => ({ page, today: isToday, expect: slotTarget({ page, today: isToday }) }));

  return { sections, defaults, slots };
}

// ── Shared by repeat() and lapse() ──────────────────────────────────────────────────────────────────────────────────

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const pad = (n, w = 2) => String(n).padStart(w, '0');

/** A wall-clock time [y, m, d, h, mi] as 'YYYY-MM-DDTHH:MM'. */
const wallText = ([y, m, d, h, mi]) => `${pad(y, 4)}-${pad(m)}-${pad(d)}T${pad(h)}:${pad(mi)}`;

/** The wall-clock time `min` minutes after another one, by the calendar alone (no time zone). */
function wallPlus([y, m, d, h, mi], min) {
  const t = new Date(Date.UTC(y, m - 1, d, h, mi + min));
  return [t.getUTCFullYear(), t.getUTCMonth() + 1, t.getUTCDate(), t.getUTCHours(), t.getUTCMinutes()];
}

/** The UTC moment (ISO) of a wall-clock time in the zone that is set now. */
const at = (wall) => iso(zonedToUtc(...wall));

/**
 * The answer of `fn`, or the error repeat.js threw: the key and value of a KeyedError (`err.invalid_rule`), or the
 * message of "no next occurrence found". Any other error is a mistake in this script and stops it.
 */
function outcome(fn) {
  try { return fn(); } catch (e) {
    if (e instanceof KeyedError) return { error: { key: e.key, value: e.vars.value } };
    if (e instanceof Error && e.message.startsWith('no next occurrence found')) return { error: e.message };
    throw e;
  }
}

/** Run `fn` without the console.error that setTimeZone gives for a zone it does not know. */
function quiet(fn) {
  const keep = console.error;
  console.error = () => {};
  try { return fn(); } finally { console.error = keep; }
}

/**
 * The nights the clock changes: `skipped` is a wall-clock time that does not exist that night, `twice` one that comes
 * twice. East and west of UTC, both hemispheres, whole and half hours, and a change at midnight. Settled years (see the
 * note at the top).
 */
const CHANGES = [
  { zone: AMS, skipped: [2021, 3, 28, 2, 30], twice: [2021, 10, 31, 2, 30] },
  { zone: 'Europe/London', skipped: [2021, 3, 28, 1, 30], twice: [2021, 10, 31, 1, 30] }, // UTC itself in winter
  { zone: 'America/New_York', skipped: [2021, 3, 14, 2, 30], twice: [2021, 11, 7, 1, 30] },
  { zone: 'America/St_Johns', skipped: [2021, 3, 14, 2, 30], twice: [2021, 11, 7, 1, 30] }, // UTC-03:30
  { zone: 'America/Sao_Paulo', skipped: [2018, 11, 4, 0, 30], twice: [2019, 2, 16, 23, 30] }, // southern, at midnight
  { zone: 'Pacific/Auckland', skipped: [2021, 9, 26, 2, 30], twice: [2021, 4, 4, 2, 30] }, // southern, UTC+12 and +13
  { zone: 'Australia/Lord_Howe', skipped: [2021, 10, 3, 2, 15], twice: [2021, 4, 4, 1, 45] }, // half an hour
  { zone: 'Pacific/Chatham', skipped: [2021, 9, 26, 3, 0], twice: [2021, 4, 4, 3, 0] }, // UTC+12:45, at 02:45
];
const changeOf = (zone) => CHANGES.find((c) => c.zone === zone);

/** Zones without clock changes: UTC, quarter and half hours, the far east and the far west. */
const STEADY = ['UTC', 'Asia/Kolkata', 'Asia/Kathmandu', 'Pacific/Kiritimati', 'Pacific/Honolulu'];

/** Stop when a time in CHANGES is not what it says, for example because this runtime has other time zone rules. */
function checkChanges() {
  for (const c of CHANGES) inZone(c.zone, () => {
    if (toWallInput(at(c.skipped)) === wallText(c.skipped)) throw new Error(`${c.zone}: ${wallText(c.skipped)} exists`);
    const first = wallToUtc(...c.twice);
    if (![HOUR / 2, HOUR].some((gap) => toWallInput(iso(first + gap)) === wallText(c.twice))) throw new Error(`${c.zone}: ${wallText(c.twice)} comes once`);
  });
}

// ── public/repeat.js ────────────────────────────────────────────────────────────────────────────────────────────────
// → nl.detussenpartij.tick.logic: WallClock (time zones), RepeatRule (the text of a rule), Repeat (occurrences, the
// choices of the picker and what a label is made of), WeekStart and DefaultTime (settings).

/** setTimeZone, setDefaultTime, setWeekStart, weekdayOrder, chipDays: a setting as text → what Tick calculates with. */
function settingCases() {
  // What the wall clock says at noon UTC in winter and in summer once the zone is set (an unknown zone is UTC).
  const zones = [null, '', 'UTC', 'utc', 'Etc/UTC', 'GMT', AMS, 'europe/amsterdam', 'EUROPE/AMSTERDAM', 'America/Argentina/Buenos_Aires',
    'Asia/Calcutta', 'Asia/Kathmandu', 'Pacific/Kiritimati', 'America/St_Johns', 'Europe/Amsterdm', ' Europe/Amsterdam', 'Amsterdam', 'CEST',
    'UTC+2', 'GMT+2', 'Z', '+02:00', '-05:30', '+0200', '+02', '+2', '+25:00', '+02:60', '-00:00', 'Japan', 'US/Pacific', 'Etc/GMT+5', 'nonsense',
    // The old three-letter names: java.time knows them only through ZoneId.SHORT_IDS, so every one of that list is here.
    ...'ACT AET AGT ART AST BET BST CAT CNT CST CTT EAT ECT EST HST IET IST JST MIT MST NET NST PLT PNT PRT PST SST VST'.split(' '), 'pst']
    .map((name) => inZone('UTC', () => {
      quiet(() => setTimeZone(name));
      return { name, expect: { winter: toWallInput('2021-01-15T12:00:00Z'), summer: toWallInput('2021-07-15T12:00:00Z') } };
    }));

  const before = getDefaultTime();
  const defaultTimes = [null, '', '09:00', '07:30', '00:00', '23:59', '19:05', '24:00', '7:30', '07:60', '0730', ' 07:30', '07:30 ', '07:30:00', '12:5', 'ab:cd', '19:05\n']
    .map((value) => { setDefaultTime(value); return { value, expect: getDefaultTime() }; });
  setDefaultTime(`${pad(before.h)}:${pad(before.mi)}`);

  const week = chipDays()[0] === 6 ? 'sun' : 'mon';
  const weekStarts = [null, '', 'mon', 'sun', 'Sun', 'SUN', 'sunday', 'sat', ' sun']
    .map((value) => { setWeekStart(value); return { value, expect: { weekdayOrder: weekdayOrder(value), chipDays: chipDays(value), setWeekStart: chipDays() } }; });
  setWeekStart(week);

  return { zones, defaultTimes, weekStarts };
}

/** zonedParts, zonedToUtc, wallToUtc, toWallInput, fromWallInput. */
function clockCases() {
  const parts = [], toUtc = [], picked = [], wallInputs = [], fromWallInputs = [];
  const partsAt = (zone, ms) => { const p = zonedParts(ms); parts.push({ zone, at: iso(ms), expect: { wall: wallText([p.y, p.m, p.d, p.h, p.mi]), wd: p.wd } }); };
  const wall = (zone, w) => {
    toUtc.push({ zone, wall: wallText(w), expect: iso(zonedToUtc(...w)) });
    picked.push({ zone, wall: wallText(w), expect: iso(wallToUtc(...w)) });
  };

  // Every quarter of an hour from two hours before to two hours after a time that is skipped or comes twice.
  for (const c of CHANGES) inZone(c.zone, () => {
    for (const around of [c.skipped, c.twice]) {
      for (let min = -120; min <= 120; min += 15) wall(c.zone, wallPlus(around, min));
      const from = zonedToUtc(...wallPlus(around, -150));
      for (let i = 0; i < 10; i++) partsAt(c.zone, from + i * HOUR / 2 + (i % 3) * 20_999); // also with seconds
    }
  });
  for (const zone of STEADY) inZone(zone, () => {
    for (const w of [[2023, 1, 1, 0, 0], [2023, 6, 15, 12, 34], [2024, 2, 29, 23, 59], [2022, 12, 31, 23, 59]]) wall(zone, w);
    for (const s of ['2023-01-01T00:00:00.000Z', '2023-06-15T12:34:56.789Z', '2024-02-29T23:59:59.999Z', '2022-12-31T10:00:00.000Z']) partsAt(zone, Date.parse(s));
  });
  // Samoa skipped 30 December 2011 when it moved across the date line.
  inZone('Pacific/Apia', () => {
    for (const w of [[2011, 12, 29, 12, 0], [2011, 12, 29, 23, 59], [2011, 12, 30, 0, 0], [2011, 12, 30, 12, 0], [2011, 12, 30, 23, 59], [2011, 12, 31, 0, 0], [2011, 12, 31, 12, 0]]) wall('Pacific/Apia', w);
    for (const s of ['2011-12-30T09:59:00.000Z', '2011-12-30T10:00:00.000Z', '2011-12-30T22:00:00.000Z']) partsAt('Pacific/Apia', Date.parse(s));
  });
  inZone('UTC', () => {
    for (const s of ['1969-12-31T23:59:59.999Z', '1970-01-01T00:00:00.000Z', '2000-02-29T12:00:00.000Z', '2100-03-01T00:00:00.000Z']) partsAt('UTC', Date.parse(s));
  });

  for (const zone of [AMS, 'America/New_York', 'Asia/Kathmandu', 'Pacific/Kiritimati']) inZone(zone, () => {
    for (const s of [null, '', '2026-11-09T19:00:00.000Z', '2021-03-28T00:30:00.000Z', '2021-03-28T01:30:00.000Z', '2021-10-31T00:30:00.000Z',
      '2021-10-31T01:30:00.000Z', '2024-02-29T23:59:59.999Z', '2022-12-31T23:30:00.000Z']) wallInputs.push({ zone, at: s, expect: toWallInput(s) });
  });
  // The year is written as it is, without leading zeros.
  inZone('UTC', () => {
    for (const s of ['0999-06-01T12:00:00.000Z', '+010000-01-01T00:00:00.000Z']) wallInputs.push({ zone: 'UTC', at: s, expect: toWallInput(s) });
  });

  for (const zone of [AMS, 'America/New_York', 'Australia/Lord_Howe']) inZone(zone, () => {
    const c = changeOf(zone);
    for (const around of [c.skipped, c.twice]) {
      for (const min of [-60, -30, 0, 30, 60]) { const value = wallText(wallPlus(around, min)); fromWallInputs.push({ zone, value, expect: fromWallInput(value) }); }
    }
  });
  inZone(AMS, () => {
    // Only the start has to fit; numbers that are too large run over into the next month, day or hour.
    for (const value of [null, '', 'geen datum', '2026-11-09', '2026-11-09T20:00', '2026-11-09T20:00:59', '2026-11-09T20:00Z', '2026-11-09T20:00+09:00',
      '2026-11-09 20:00', ' 2026-11-09T20:00', '2026-11-09t20:00', '2026-11-09T20:0', '20261109T2000', '2026-11-9T20:00', '2026-13-45T25:61', '2026-00-00T00:00',
      '2026-02-30T12:00', '2026-11-09T24:00', '٢٠٢٦-11-09T20:00']) fromWallInputs.push({ zone: AMS, value, expect: fromWallInput(value) });
  });
  // Years 0-99 are 1900-1999, as in Date.UTC.
  inZone('UTC', () => { for (const value of ['0050-06-01T12:00', '0099-12-31T23:59', '0100-01-01T00:00']) fromWallInputs.push({ zone: 'UTC', value, expect: fromWallInput(value) }); });

  return { parts, toUtc, picked, wallInputs, fromWallInputs };
}

/** parseRule, formatRule, normalizeRule, withUntil, untilOf, isSubDay. */
function ruleCases() {
  const texts = [];
  // Every frequency with every kind of addition: which go together and which do not.
  for (const freq of ['MINUTELY', 'HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY', 'SECONDLY']) {
    for (const more of ['', 'INTERVAL=1', 'INTERVAL=2', 'INTERVAL=99', 'BYDAY=MO', 'BYDAY=SU,MO,WE,MO', 'BYDAY=2TU', 'BYDAY=-1FR', 'BYDAY=5MO', 'BYDAY=1MO,2TU',
      'BYMONTHDAY=1', 'BYMONTHDAY=31', 'BYMONTHDAY=15;BYDAY=1MO', 'UNTIL=20261231', 'UNTIL=20261231T173000', 'INTERVAL=3;UNTIL=20240229', 'COUNT=3']) {
      texts.push(`FREQ=${freq}${more && ';'}${more}`);
    }
  }
  texts.push(
    // case, order, spaces
    '', '   ', 'freq=weekly;byday=su,mo;interval=2', 'until=20261101;freq=weekly;byday=su', 'Freq=Daily;Interval=10', 'FREQ=DAILY ', ' FREQ=DAILY', ' \t\nFREQ=DAILY\u00A0',
    '\uFEFFFREQ=DAILY', '\u001CFREQ=DAILY', 'FREQ=DAILY\n', 'FREQ =DAILY', 'FREQ= DAILY', 'FREQ=DAILY; INTERVAL=2', 'freq=daıly', 'freq=weekly;byday=ſu',
    // the parts
    'onzin', 'DAILY', 'FREQ', 'FREQ=', '=DAILY', 'FREQ==DAILY', 'FREQ=DAILY=WEEKLY', 'RRULE:FREQ=DAILY', 'INTERVAL=2', 'FREQ=DAILY;', ';FREQ=DAILY', 'FREQ=DAILY;;INTERVAL=2',
    'FREQ=DAILY;FREQ=DAILY', 'FREQ=DAILY;FREQ=WEEKLY', 'FREQ=DAILY;WKST=MO', 'FREQ=DAILY;BYSETPOS=1',
    // interval
    'FREQ=DAILY;INTERVAL=0', 'FREQ=DAILY;INTERVAL=00', 'FREQ=DAILY;INTERVAL=07', 'FREQ=DAILY;INTERVAL=100', 'FREQ=DAILY;INTERVAL=-1', 'FREQ=DAILY;INTERVAL=1.5',
    'FREQ=DAILY;INTERVAL= 2', 'FREQ=DAILY;INTERVAL=', 'FREQ=DAILY;INTERVAL=2;INTERVAL=2', 'FREQ=DAILY;INTERVAL=٢',
    // weekdays
    'FREQ=WEEKLY;BYDAY=', 'FREQ=WEEKLY;BYDAY=MO,', 'FREQ=WEEKLY;BYDAY=,MO', 'FREQ=WEEKLY;BYDAY=MO TU', 'FREQ=WEEKLY;BYDAY=MO, TU', 'FREQ=WEEKLY;BYDAY=XX', 'FREQ=WEEKLY;BYDAY=3SU',
    'FREQ=WEEKLY;BYDAY=su,SU,Su', 'FREQ=WEEKLY;BYDAY=SU,SA,FR,TH,WE,TU,MO', 'FREQ=WEEKLY;BYDAY=MON', 'FREQ=MONTHLY;BYDAY=SU', 'FREQ=MONTHLY;BYDAY=1SU,-1SU', 'FREQ=MONTHLY;BYDAY=1SU,1SU',
    'FREQ=MONTHLY;BYDAY=0SU', 'FREQ=MONTHLY;BYDAY=-2SU', 'FREQ=MONTHLY;BYDAY=+1SU', 'FREQ=MONTHLY;BYDAY=4SA', 'FREQ=MONTHLY;BYDAY=01SU', 'FREQ=MONTHLY;INTERVAL=6;BYDAY=-1mo',
    // day of the month
    'FREQ=MONTHLY;BYDAY=1SU;BYMONTHDAY=3', 'FREQ=MONTHLY;BYMONTHDAY=3;BYDAY=1SU', 'FREQ=MONTHLY;BYMONTHDAY=0', 'FREQ=MONTHLY;BYMONTHDAY=32', 'FREQ=MONTHLY;BYMONTHDAY=05',
    'FREQ=MONTHLY;BYMONTHDAY=-1', 'FREQ=MONTHLY;BYMONTHDAY=1,15', 'FREQ=MONTHLY;BYMONTHDAY=031',
    // the end: a day or a minute, on the wall clock
    'FREQ=DAILY;UNTIL=20260231', 'FREQ=DAILY;UNTIL=2026-11-01', 'FREQ=DAILY;UNTIL=20240229', 'FREQ=DAILY;UNTIL=20230229', 'FREQ=DAILY;UNTIL=20261301', 'FREQ=DAILY;UNTIL=20260001',
    'FREQ=DAILY;UNTIL=20260100', 'FREQ=DAILY;UNTIL=20260431', 'FREQ=DAILY;UNTIL=19000229', 'FREQ=DAILY;UNTIL=20000229', 'FREQ=DAILY;UNTIL=99991231', 'FREQ=DAILY;UNTIL=202612',
    'FREQ=DAILY;UNTIL=00000229', 'FREQ=DAILY;UNTIL=00000228', 'FREQ=DAILY;UNTIL=00040229', 'FREQ=DAILY;UNTIL=00500101', // years 0-99 count as 1900-1999 (Date.UTC)
    'FREQ=HOURLY;UNTIL=20261018T143000', 'FREQ=HOURLY;UNTIL=20261018t143000', 'FREQ=HOURLY;UNTIL=20261018T2400', 'FREQ=HOURLY;UNTIL=20261018T240000', 'FREQ=HOURLY;UNTIL=20261018T236000',
    'FREQ=HOURLY;UNTIL=20261018T143015', 'FREQ=HOURLY;UNTIL=20261018T1430', 'FREQ=HOURLY;UNTIL=20261018T000000', 'FREQ=HOURLY;UNTIL=20261018T235900', 'FREQ=HOURLY;UNTIL=20261018T143000Z',
    'FREQ=DAILY;UNTIL=20261018;UNTIL=20261019', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=TU,TH;UNTIL=20261018T090500',
  );
  const rules = texts.map((text) => ({ text, expect: outcome(() => { const rule = parseRule(text); return { rule, text: formatRule(rule), normalized: normalizeRule(text) }; }) }));

  // formatRule also gets rules that parseRule would never give: it sorts the weekdays and leaves the rest as it is.
  const rule = (freq, more = {}) => ({ freq, interval: 1, byday: [], bymonthday: null, until: null, ...more });
  const formats = [
    rule('DAILY'), rule('DAILY', { interval: 0 }), rule('DAILY', { interval: 2 }), rule('MINUTELY', { interval: 100 }),
    rule('WEEKLY', { byday: [{ wd: 6, n: null }, { wd: 0, n: null }, { wd: 3, n: null }] }), rule('WEEKLY', { byday: [{ wd: 2, n: null }, { wd: 2, n: null }] }),
    rule('MONTHLY', { byday: [{ wd: 4, n: -1 }] }), rule('MONTHLY', { interval: 3, byday: [{ wd: 0, n: 2 }], bymonthday: 31 }), rule('MONTHLY', { bymonthday: 7 }),
    rule('YEARLY', { until: { y: 2026, m: 3, d: 9 } }), rule('HOURLY', { until: { y: 2026, m: 12, d: 31, h: 0, mi: 5 } }), rule('DAILY', { until: { y: 987, m: 1, d: 2 } }),
  ].map((r) => ({ rule: r, expect: formatRule(r) }));

  const untilValues = [null, '', '2026-12-31', '2026-12-31T17:30', '2026-12-31T00:00', '2024-02-29', '2026-02-31', '2026-13-01', '2026-12-31T24:00', '2026-12-31T17:60',
    '2026-12-31T17:30:00', '20261231', '2026-12-31 17:30', '2026-12-31T1730', '0000-02-29', '0004-02-29'];
  const withUntils = ['FREQ=DAILY', 'FREQ=HOURLY;UNTIL=20261231T173000', 'freq=weekly;interval=2;byday=su,mo;until=20261101', 'FREQ=MONTHLY;BYMONTHDAY=31', 'onzin']
    .flatMap((r) => untilValues.map((until) => ({ rule: r, until, expect: outcome(() => withUntil(r, until)) })));

  const untils = [null, '', ' ', 'onzin', 'FREQ=DAILY', 'FREQ=DAILY;UNTIL=20261231', 'FREQ=HOURLY;UNTIL=20261231T173000', 'FREQ=HOURLY;UNTIL=20261231T000000',
    'freq=daily;until=20261231t090500', 'FREQ=DAILY;UNTIL=00040229', 'FREQ=DAILY;UNTIL=09870102', 'FREQ=DAILY;UNTIL=20260231', 'FREQ=WEEKLY;BYDAY=MO;UNTIL=20270101']
    .map((r) => ({ rule: r, expect: untilOf(r) }));

  const subDay = [null, '', 'onzin', 'FREQ=MINUTELY', 'FREQ=MINUTELY;INTERVAL=5', 'FREQ=HOURLY', 'freq=hourly;until=20261231', 'FREQ=DAILY', 'FREQ=WEEKLY', 'FREQ=MONTHLY',
    'FREQ=YEARLY', 'FREQ=HOURLY;BYDAY=MO', 'FREQ=SECONDLY']
    .map((r) => ({ rule: r, expect: isSubDay(r) }));

  return { rules, formats, withUntils, untils, subDay };
}

/** Rules per day, week, month and year: every kind, with intervals, weekdays and month ends. */
const DAY_RULES = [
  'FREQ=DAILY', 'FREQ=DAILY;INTERVAL=2', 'FREQ=DAILY;INTERVAL=7', 'FREQ=DAILY;INTERVAL=99',
  'FREQ=WEEKLY', 'FREQ=WEEKLY;INTERVAL=2', 'FREQ=WEEKLY;BYDAY=MO', 'FREQ=WEEKLY;BYDAY=MO,WE,FR', 'FREQ=WEEKLY;INTERVAL=3;BYDAY=TU,SU',
  'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR,SA,SU', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=SA,SU',
  'FREQ=MONTHLY', 'FREQ=MONTHLY;INTERVAL=2', 'FREQ=MONTHLY;BYMONTHDAY=31', 'FREQ=MONTHLY;BYMONTHDAY=30', 'FREQ=MONTHLY;BYMONTHDAY=29', 'FREQ=MONTHLY;BYMONTHDAY=1',
  'FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=15', 'FREQ=MONTHLY;BYDAY=1MO', 'FREQ=MONTHLY;BYDAY=2TU', 'FREQ=MONTHLY;BYDAY=4SU', 'FREQ=MONTHLY;BYDAY=-1FR',
  'FREQ=MONTHLY;INTERVAL=2;BYDAY=-1SU', 'FREQ=MONTHLY;INTERVAL=12;BYDAY=3WE',
  'FREQ=YEARLY', 'FREQ=YEARLY;INTERVAL=2', 'FREQ=YEARLY;INTERVAL=4',
];
/** Rules per hour and minute: fixed steps in real time. 23 and 24 hours reach the clock change three days later. */
const STEP_RULES = ['FREQ=HOURLY', 'FREQ=HOURLY;INTERVAL=5', 'FREQ=HOURLY;INTERVAL=23', 'FREQ=HOURLY;INTERVAL=24', 'FREQ=MINUTELY', 'FREQ=MINUTELY;INTERVAL=45', 'FREQ=MINUTELY;INTERVAL=90'];

/** Rules with an end that depends on the start: a last day, or a last minute just before, on or after a time. */
function endingRules(start) {
  const s = zonedParts(Date.parse(start));
  const moment = (days, min) => wallPlus([s.y, s.m, s.d + days, s.h, s.mi], min);
  const day = (days) => { const [y, m, d] = moment(days, 0); return pad(y, 4) + pad(m) + pad(d); };
  const minute = (days, min) => { const [y, m, d, h, mi] = moment(days, min); return `${pad(y, 4)}${pad(m)}${pad(d)}T${pad(h)}${pad(mi)}00`; };
  return [
    `FREQ=DAILY;UNTIL=${day(2)}`, `FREQ=DAILY;UNTIL=${minute(2, -1)}`, `FREQ=DAILY;UNTIL=${minute(2, 0)}`, `FREQ=WEEKLY;BYDAY=MO,TH;UNTIL=${day(9)}`,
    `FREQ=MONTHLY;BYMONTHDAY=31;UNTIL=${day(62)}`, `FREQ=YEARLY;UNTIL=${day(366)}`, `FREQ=HOURLY;INTERVAL=5;UNTIL=${day(0)}`,
    `FREQ=HOURLY;INTERVAL=7;UNTIL=${minute(1, 0)}`, `FREQ=MINUTELY;INTERVAL=25;UNTIL=${minute(0, 60)}`,
  ];
}

/** Starts in the zone that is set: three days before each clock change at a time that night skips or repeats, and month and year ends. */
function startsIn(zone) {
  const c = changeOf(zone);
  const ends = [at([2023, 1, 31, 9, 0]), at([2024, 2, 29, 23, 30]), at([2022, 12, 31, 0, 15]), '2023-05-17T12:34:56.789Z'];
  return c ? [at(wallPlus(c.skipped, -3 * 1440)), at(wallPlus(c.twice, -3 * 1440)), ...ends] : ends;
}

/** nextOccurrence, occurrencesBetween. */
function occurrenceCases() {
  const next = (rule, start, afterMs) => outcome(() => nextOccurrence(rule, start, afterMs));
  /** The first `count` times of a rule from the start (to the minute), each asked with the one before as "after"; stops at the end (null) or an error. */
  const follow = (rule, start, count) => {
    const out = [];
    let after = Math.floor(Date.parse(start) / 60_000) * 60_000 - 1;
    while (out.length < count) {
      const got = next(rule, start, after);
      out.push(got);
      if (typeof got !== 'string') break;
      after = Date.parse(got);
    }
    return out;
  };

  const series = [];
  const run = (zone, start, rule, count = 4) => series.push({ zone, rule, start, count, expect: follow(rule, start, count) });
  for (const zone of [AMS, 'America/New_York', 'Pacific/Auckland', 'Asia/Kolkata', 'Pacific/Kiritimati']) inZone(zone, () => {
    for (const start of startsIn(zone)) for (const rule of [...DAY_RULES, ...STEP_RULES, ...endingRules(start)]) run(zone, start, rule);
  });
  // The other clock changes: half hours, at midnight, UTC in winter.
  for (const zone of ['Europe/London', 'America/St_Johns', 'America/Sao_Paulo', 'Australia/Lord_Howe', 'Pacific/Chatham']) inZone(zone, () => {
    const c = changeOf(zone);
    for (const start of [at(wallPlus(c.skipped, -2 * 1440)), at(wallPlus(c.twice, -2 * 1440))]) for (const rule of ['FREQ=DAILY', 'FREQ=WEEKLY;BYDAY=SA,SU,MO', 'FREQ=HOURLY;INTERVAL=12']) run(zone, start, rule, 5);
  });
  // Samoa skipped 30 December 2011.
  inZone('Pacific/Apia', () => { for (const rule of ['FREQ=DAILY', 'FREQ=WEEKLY;BYDAY=TH,FR,SA', 'FREQ=MONTHLY;BYMONTHDAY=30', 'FREQ=HOURLY;INTERVAL=12']) run('Pacific/Apia', '2011-12-27T20:00:00.000Z', rule, 6); });
  inZone('UTC', () => {
    // Before 1970 the milliseconds are negative: the start still counts from the whole minute before it.
    for (const rule of ['FREQ=MINUTELY;INTERVAL=7', 'FREQ=DAILY', 'FREQ=WEEKLY;BYDAY=MO,SU', 'FREQ=MONTHLY;BYDAY=-1SU', 'FREQ=YEARLY']) run('UTC', '1969-11-30T23:59:30.500Z', rule, 5);
    // An end in the years 0-99 counts as 1900-1999 (Date.UTC).
    run('UTC', '1949-12-30T10:00:00.000Z', 'FREQ=DAILY;UNTIL=00500101', 5);
    run('UTC', '1949-12-30T10:00:00.000Z', 'FREQ=HOURLY;INTERVAL=12;UNTIL=00491231T220000', 5);
    for (const rule of ['onzin', 'FREQ=DAILY;COUNT=3', '']) run('UTC', '2023-05-17T12:00:00.000Z', rule);
  });

  // One question each: "after" before, on and after the start, in the same minute, and long after (ticked late).
  const nexts = [];
  const ask = (zone, rule, start, after, name) => nexts.push({ ...(name ? { name } : {}), zone, rule, start, after: iso(after), expect: next(rule, start, after) });
  for (const zone of [AMS, 'America/New_York', 'Pacific/Auckland']) inZone(zone, () => {
    for (const start of [at(wallPlus(changeOf(zone).twice, -3 * 1440)), at([2023, 1, 31, 9, 0])]) {
      const [until, untilMinute] = [endingRules(start)[3].replace(/^.*UNTIL=/, ''), endingRules(start)[7].replace(/^.*UNTIL=/, '')];
      const t = Date.parse(start);
      for (const rule of ['FREQ=DAILY', 'FREQ=DAILY;INTERVAL=3', 'FREQ=WEEKLY', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR', 'FREQ=MONTHLY;BYMONTHDAY=31', 'FREQ=MONTHLY;INTERVAL=2;BYDAY=-1SU',
        'FREQ=YEARLY', 'FREQ=HOURLY;INTERVAL=5', 'FREQ=MINUTELY;INTERVAL=45', `FREQ=DAILY;UNTIL=${until}`, `FREQ=HOURLY;INTERVAL=5;UNTIL=${untilMinute}`]) {
        for (const after of [t - 30 * DAY, t - 1, t, t + 30_000, t + 26 * HOUR, t + 3 * DAY - 1, t + 3 * DAY, t + 400 * DAY]) ask(zone, rule, start, after);
      }
    }
  });
  inZone(AMS, () => {
    const SUN = '2026-10-18T08:00:00.000Z'; // Sunday 18 October 2026, 10:00 summer time; the clock goes back on the 25th
    const ms = Date.parse;
    ask(AMS, 'FREQ=HOURLY', SUN, ms(SUN) - 1, 'hourly: the start itself');
    ask(AMS, 'FREQ=HOURLY;INTERVAL=3', SUN, ms('2026-10-18T13:30:00Z'), 'every 3 hours keeps the phase of the start');
    ask(AMS, 'FREQ=MINUTELY;INTERVAL=5', SUN, ms('2026-10-17T00:00:00Z'), 'never before the start');
    ask(AMS, 'FREQ=HOURLY;UNTIL=20261018T120000', SUN, ms('2026-10-18T09:00:00Z'), 'an end with a time: 12:00 still counts');
    ask(AMS, 'FREQ=HOURLY;UNTIL=20261018T120000', SUN, ms('2026-10-18T10:00:00Z'), 'an end with a time: 13:00 is too late');
    ask(AMS, 'FREQ=MINUTELY;INTERVAL=20;UNTIL=20261018T105900', SUN, ms('2026-10-18T08:40:00Z'), 'an end with a time: 11:00 is too late');
    ask(AMS, 'FREQ=DAILY;UNTIL=20261019T090000', SUN, ms(SUN), 'daily at 10:00 until the 19th 09:00: the 19th falls off');
    ask(AMS, 'FREQ=DAILY;UNTIL=20261019T100000', SUN, ms(SUN), 'daily at 10:00 until the 19th 10:00: the 19th counts');
    ask(AMS, 'FREQ=DAILY', '2026-10-18T08:00:00.312Z', ms('2026-10-18T07:00:00Z'), 'a start with milliseconds counts from the whole minute');
    ask(AMS, 'FREQ=WEEKLY;BYDAY=SU', '2026-10-18T08:00:42Z', ms('2026-10-18T07:00:00Z'), 'a start with seconds counts from the whole minute');
    ask(AMS, 'FREQ=HOURLY', '2026-10-24T23:00:00.000Z', ms('2026-10-25T00:00:00Z'), 'hourly over the night the clock goes back: real hours');
    ask(AMS, 'FREQ=HOURLY;INTERVAL=6;UNTIL=20261018', SUN, ms('2026-10-18T20:00:00Z'), 'hourly with a last day: 04:00 the next day is too late');
    ask(AMS, 'FREQ=WEEKLY;BYDAY=SU', SUN, ms(SUN), 'every Sunday 10:00 stays 10:00 in winter time');
    ask(AMS, 'FREQ=WEEKLY;INTERVAL=2;BYDAY=SU', SUN, ms('2026-10-28T12:00:00Z'), 'every 2 weeks keeps the phase of the start when ticked late');
    ask(AMS, 'FREQ=WEEKLY;BYDAY=MO,WE,FR', '2026-10-19T07:00:00.000Z', ms('2026-10-19T07:00:00Z'), 'several weekdays');
    ask(AMS, 'FREQ=MONTHLY;BYMONTHDAY=31', '2026-10-31T08:00:00.000Z', ms('2026-10-31T09:00:00Z'), 'the 31st is the last day in a short month');
    ask(AMS, 'FREQ=MONTHLY;BYDAY=-1SU', '2026-10-25T09:00:00.000Z', ms('2026-10-25T10:00:00Z'), 'the last Sunday of the month');
    ask(AMS, 'FREQ=YEARLY', '2028-02-29T08:00:00.000Z', ms('2028-03-01T00:00:00Z'), '29 February is 28 February in a common year');
    ask(AMS, 'FREQ=WEEKLY;BYDAY=SU;UNTIL=20261101', SUN, ms('2026-10-25T09:00:00Z'), 'the last day counts');
    ask(AMS, 'FREQ=WEEKLY;BYDAY=SU;UNTIL=20261101', SUN, ms('2026-11-01T09:00:00Z'), 'after the last day there is no next time');
    ask(AMS, 'onzin', SUN, ms(SUN), 'not a rule');
  });
  inZone('America/New_York', () => ask('America/New_York', 'FREQ=DAILY', '2026-01-15T14:00:00.000Z', Date.parse('2026-03-08T15:00:00Z'), '09:00 stays 09:00 over the change to summer time'));

  // The week number was a fraction once (days / 7), which rounded differently past week 2048 (April 2009) and 4096 (July
  // 2048) since 1970: a weekly rule that started before such a point found no next time after it (Q-96).
  inZone('UTC', () => {
    for (const day of ['1971-03-10', '1985-07-01', '1999-12-27', '2008-01-06', '2009-03-25', '2009-04-08', '2012-08-01', '2014-11-03', '2020-02-29', '2026-10-18',
      '2040-01-01', '2048-06-24', '2048-07-06', '2055-05-05', '2059-09-10', '2070-01-01', '2099-10-18']) {
      const start = `${day}T09:30:00.000Z`;
      const t = Date.parse(start);
      for (const rule of ['FREQ=WEEKLY', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH', 'FREQ=WEEKLY;BYDAY=SU']) {
        for (const after of [t - 1, t + 10 * DAY, t + 400 * DAY, t + 7000 * DAY]) ask('UTC', rule, start, after);
      }
    }
  });

  const between = [];
  const window = (zone, rule, start, from, to, more = {}) => between.push({
    ...(more.name ? { name: more.name } : {}), zone, rule, start, from: iso(from), to: iso(to), ...('cap' in more ? { cap: more.cap } : {}),
    expect: 'cap' in more ? occurrencesBetween(rule, start, from, to, more.cap) : occurrencesBetween(rule, start, from, to),
  });
  // A month of the calendar around a clock change.
  for (const zone of [AMS, 'Pacific/Auckland']) inZone(zone, () => {
    for (const start of [at(wallPlus(changeOf(zone).skipped, -3 * 1440)), at(wallPlus(changeOf(zone).twice, -3 * 1440))]) {
      const t = Date.parse(start);
      for (const rule of ['FREQ=DAILY;INTERVAL=3', 'FREQ=WEEKLY;BYDAY=MO,WE,FR', 'FREQ=MONTHLY;BYDAY=-1FR', 'FREQ=YEARLY', 'FREQ=HOURLY;INTERVAL=31', endingRules(start)[0]]) {
        window(zone, rule, start, t - 10 * DAY, t + 32 * DAY);
      }
    }
  });
  inZone(AMS, () => {
    const start = '2023-01-31T08:00:00.000Z';
    const t = Date.parse(start);
    window(AMS, 'FREQ=DAILY', start, t, t + 3 * DAY, { name: 'the start of the window counts, the end does not' });
    window(AMS, 'FREQ=DAILY', start, t + 1, t + 3 * DAY + 1, { name: 'one millisecond later' });
    window(AMS, 'FREQ=DAILY', start, t - 40 * DAY, t - DAY, { name: 'a window before the start is empty' });
    window(AMS, 'FREQ=DAILY', start, t + DAY, t + DAY, { name: 'an empty window' });
    window(AMS, 'FREQ=DAILY', start, t + 5 * DAY, t + DAY, { name: 'a window that ends before it begins' });
    window(AMS, 'FREQ=DAILY', start, t, t + 30 * DAY, { name: 'at most cap times', cap: 3 });
    window(AMS, 'FREQ=DAILY', start, t, t + 30 * DAY, { name: 'cap 1', cap: 1 });
    window(AMS, 'FREQ=DAILY', start, t, t + 30 * DAY, { name: 'cap 0', cap: 0 });
    window(AMS, 'FREQ=MINUTELY', start, t, t + 2 * DAY, { name: 'without a cap: 400 times' });
    window(AMS, 'FREQ=DAILY;UNTIL=20230203', start, t, t + 30 * DAY, { name: 'stops at the end of the rule' });
    window(AMS, 'onzin', start, t, t + 30 * DAY, { name: 'not a rule: nothing, no error' });
    window(AMS, 'FREQ=MONTHLY;BYMONTHDAY=31', start, t, t + 200 * DAY, { name: 'the 31st through the short months' });
  });
  inZone('UTC', () => window('UTC', 'FREQ=WEEKLY', '2008-01-06T09:00:00.000Z', Date.parse('2009-03-01T00:00:00Z'), Date.parse('2009-06-01T00:00:00Z'),
    { name: 'a weekly rule from before April 2009 goes on after it' }));

  return { series, nexts, between };
}

/**
 * Run `fn` while every text a rule label is made of says its own key and variables instead of words, for example
 * "rep.weekly_many(days=wd.short.0, wd.short.2,n=2)". The fixture then holds what a label is made of, not how it reads,
 * and stays the same when a text changes. An ordinal is its number, -1 for "last".
 * @template T
 * @param {() => T} fn
 * @returns {T}
 */
function asStructure(fn) {
  const locale = getLocale();
  const keys = Object.keys(STRINGS.en).filter((k) => /^(rep|wd|month)\./.test(k));
  const texts = keys.map((k) => [k, STRINGS.en[k], STRINGS.nl[k]]);
  const neutral = (v) => (typeof v === 'string' ? v.replace(/ord=(\d+)e\b/g, 'ord=$1').replace(/ord=rep\.last\b/g, 'ord=-1')
    : Array.isArray(v) ? v.map(neutral) : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, neutral(x)])) : v);
  try {
    for (const [k, en] of texts) {
      const vars = [...new Set([...en.matchAll(/\{(\w+)\}/g)].map((m) => m[1]))].sort();
      STRINGS.en[k] = STRINGS.nl[k] = vars.length ? `${k}(${vars.map((v) => `${v}={${v}}`).join(',')})` : k;
    }
    setLocale('nl'); // its ordinals are the number plus "e", which `neutral` takes off again
    return neutral(fn());
  } finally {
    for (const [k, en, nl] of texts) {
      STRINGS.en[k] = en;
      if (nl === undefined) delete STRINGS.nl[k]; else STRINGS.nl[k] = nl;
    }
    setLocale(locale);
  }
}

/** quickRules, buildRule, customState, describeRule. */
function pickerCases() {
  const SUN = '2026-10-18T08:00:00.000Z'; // Sunday the 18th in Amsterdam
  const SAT_31 = '2026-10-31T08:00:00.000Z';
  const LATE = '2026-10-28T23:30:00.000Z'; // Thursday the 29th in Amsterdam, still Wednesday the 28th in New York
  const LEAP = '2024-02-29T12:00:00.000Z';

  const quick = [];
  for (const zone of [AMS, 'America/New_York', 'Pacific/Kiritimati']) inZone(zone, () => {
    const starts = [1, 7, 8, 14, 15, 21, 22, 28, 29, 30, 31].map((d) => `2026-12-${pad(d)}T08:00:00.000Z`);
    for (const start of [...starts, LATE, LEAP]) quick.push({ zone, start, expect: asStructure(() => quickRules(start)) });
  });

  const choices = [
    ...['minuut', 'uur', 'dag', 'week', 'maand', 'jaar'].flatMap((unit) => [1, 3].map((interval) => ({ interval, unit }))),
    ...[-3, 0, 2, 99, 100, 500].map((interval) => ({ interval, unit: 'dag' })),
    { interval: 1, unit: 'week', days: [] }, { interval: 2, unit: 'week', days: [6, 0] }, { interval: 1, unit: 'week', days: [0, 0, 3] },
    { interval: 1, unit: 'week', days: [2, 4, 1], monthMode: 'weekdag' }, { interval: 4, unit: 'week', days: [0, 1, 2, 3, 4, 5, 6] },
    { interval: 1, unit: 'maand', monthMode: 'dag' }, { interval: 1, unit: 'maand', monthMode: 'weekdag' }, { interval: 6, unit: 'maand', monthMode: 'weekdag', days: [1] },
    { interval: 2, unit: 'jaar', monthMode: 'weekdag', days: [1] }, { interval: 1, unit: 'uur', days: [1] },
  ];
  const customRules = [null, '', 'onzin', 'FREQ=DAILY', 'FREQ=DAILY;INTERVAL=3', 'FREQ=HOURLY;INTERVAL=3', 'FREQ=MINUTELY;INTERVAL=20', 'FREQ=WEEKLY', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU',
    'freq=weekly;byday=fr,tu', 'FREQ=MONTHLY', 'FREQ=MONTHLY;BYMONTHDAY=31', 'FREQ=MONTHLY;INTERVAL=2;BYDAY=3SU', 'FREQ=MONTHLY;BYDAY=-1FR', 'FREQ=YEARLY;INTERVAL=5',
    'FREQ=DAILY;UNTIL=20261231', 'FREQ=WEEKLY;BYDAY=XX', 'FREQ=WEEKLY;BYDAY=WE;UNTIL=20261231T120000'];
  const described = ['FREQ=MINUTELY', 'FREQ=MINUTELY;INTERVAL=30', 'FREQ=HOURLY', 'FREQ=HOURLY;INTERVAL=2', 'FREQ=DAILY', 'FREQ=DAILY;INTERVAL=3', 'FREQ=WEEKLY', 'FREQ=WEEKLY;INTERVAL=2',
    'FREQ=WEEKLY;BYDAY=SU', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=SU', 'FREQ=WEEKLY;BYDAY=MO,WE,FR', 'freq=weekly;byday=su,sa', 'FREQ=MONTHLY', 'FREQ=MONTHLY;INTERVAL=2', 'FREQ=MONTHLY;BYMONTHDAY=19',
    'FREQ=MONTHLY;BYMONTHDAY=31', 'FREQ=MONTHLY;BYDAY=-1SU', 'FREQ=MONTHLY;INTERVAL=3;BYDAY=2TU', 'FREQ=YEARLY', 'FREQ=YEARLY;INTERVAL=2', 'FREQ=DAILY;UNTIL=20261231',
    'FREQ=MINUTELY;INTERVAL=30;UNTIL=20261231', 'FREQ=HOURLY;UNTIL=20261231T170500', 'FREQ=HOURLY;INTERVAL=2;UNTIL=20261018T000000', 'FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20270101T2359',
    'FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20270101T235900', 'FREQ=MONTHLY;BYDAY=4FR;UNTIL=20270228', 'FREQ=YEARLY;UNTIL=09870102', 'onzin', 'FREQ=DAILY;COUNT=2'];

  const build = [], custom = [], describe = [];
  for (const [zone, start] of [[AMS, SUN], [AMS, SAT_31], [AMS, LATE], ['America/New_York', LATE], ['Pacific/Kiritimati', LEAP]]) inZone(zone, () => {
    for (const choice of choices) build.push({ zone, start, choice, expect: buildRule(choice, start) });
    for (const rule of customRules) custom.push({ zone, start, rule, expect: customState(rule, start) });
    for (const rule of described) describe.push({ zone, start, rule, expect: outcome(() => asStructure(() => describeRule(rule, start))) });
  });

  return { quick, build, custom, describe };
}

function repeat() {
  checkChanges();
  return { ...settingCases(), ...clockCases(), ...ruleCases(), ...occurrenceCases(), ...pickerCases() };
}

// ── public/lapse.js → nl.detussenpartij.tick.logic.Lapse ────────────────────────────────────────────────────────────
function lapse() {
  const constants = [{ name: 'DAY_RESET', expect: DAY_RESET }, { name: 'LAPSE_GAP_MS', expect: LAPSE_GAP_MS }];

  const valid = [null, '', '04:00', '00:00', '23:59', '19:05', '24:00', '4:00', '04:60', '0400', ' 04:00', '04:00 ', '04:00:00', '04.00', 'ab:cd', '04:00\n', '٠٤:٠٠']
    .map((value) => ({ value, expect: validReset(value) }));

  // Moments around both clock changes, the resets on the hour, in the hour that is skipped or repeated, and at the
  // edges of the day; and month and year ends, where "the day after" and "the day before" are in another month.
  const RESETS = [undefined, '00:00', '02:30', '14:00', '23:59'];
  const EDGES = ['2023-01-31T20:00:00.000Z', '2023-02-28T22:30:00.000Z', '2024-02-29T20:00:00.000Z', '2023-12-31T22:59:59.999Z', '2024-01-01T00:00:00.000Z', '2023-03-01T01:00:00.000Z'];
  const lapses = [], open = [];
  const both = (zone, reset, ms) => {
    const given = reset === undefined ? {} : { reset };
    lapses.push({ zone, ...given, occ: iso(ms), expect: iso(reset === undefined ? lapseAt(ms) : lapseAt(ms, reset)) });
    open.push({ zone, ...given, now: iso(ms), expect: iso(reset === undefined ? openAfter(ms) : openAfter(ms, reset)) });
  };
  for (const zone of [AMS, 'America/New_York', 'America/Sao_Paulo', 'Pacific/Auckland']) inZone(zone, () => {
    const c = changeOf(zone);
    for (const reset of RESETS) {
      for (const around of [c.skipped, c.twice]) {
        const from = zonedToUtc(...around) - 52 * HOUR;
        for (let i = 0; i < 8; i++) both(zone, reset, from + i * (13 * HOUR + 7 * 60_000) + i * 1_001);
      }
      for (const s of EDGES) both(zone, reset, Date.parse(s));
    }
  });
  for (const zone of ['UTC', 'Asia/Kolkata', 'Pacific/Kiritimati']) inZone(zone, () => {
    for (const reset of RESETS) for (const s of EDGES) both(zone, reset, Date.parse(s));
  });
  // A setting that is not a time counts as the default.
  inZone(AMS, () => { for (const reset of [null, '', '4:00', '24:00', 'x']) both(AMS, reset, Date.parse('2026-12-01T17:00:00.000Z')); });
  // The examples of test/lapse.test.ts.
  inZone(AMS, () => {
    for (const s of ['2026-12-01T17:00:00Z', '2026-12-01T23:00:00Z', '2026-12-02T01:00:00Z']) both(AMS, undefined, Date.parse(s));
    both(AMS, '07:30', Date.parse('2026-12-01T17:00:00Z'));
    both(AMS, '14:00', Date.parse('2026-12-01T08:00:00Z'));
  });

  return { constants, valid, lapses, open };
}

// ── Shared by the modules below ─────────────────────────────────────────────────────────────────────────────────────

/** Run `fn` with the settings the JavaScript keeps in globals (time zone, week start, default time), then put the old ones back. */
function withSettings({ zone = AMS, week = 'mon', def = '09:00' }, fn) {
  const weekBefore = chipDays()[0] === 6 ? 'sun' : 'mon';
  const defBefore = getDefaultTime();
  setWeekStart(week);
  setDefaultTime(def);
  try { return inZone(zone, fn); } finally {
    setWeekStart(weekBefore);
    setDefaultTime(`${pad(defBefore.h)}:${pad(defBefore.mi)}`);
  }
}

/** Numbers from 0 up to 1 that are the same on every run (mulberry32), for cases that are mixed by chance. */
function chance(seed) {
  let a = seed >>> 0;
  const next = () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  return { next, below: (n) => Math.floor(next() * n), pick: (list) => list[Math.floor(next() * list.length)] };
}

// ── public/quickdate.js → nl.detussenpartij.tick.logic.QuickDate ────────────────────────────────────────────────────
function quickdate() {
  /** The settings and the moment a text is read with; a case names one by its place in this list. */
  const contexts = [];
  const context = (now, more = {}) => {
    const c = { zone: AMS, now, week: 'mon', def: '09:00', ...more };
    const at = contexts.findIndex((x) => JSON.stringify(x) === JSON.stringify(c));
    return at >= 0 ? at : contexts.push(c) - 1;
  };
  const find = [];
  const seen = new Set();
  const ask = (ctx, text) => {
    if (seen.has(`${ctx}\n${text}`)) return;
    seen.add(`${ctx}\n${text}`);
    const c = contexts[ctx];
    find.push({ ctx, text, expect: withSettings(c, () => findDate(text, Date.parse(c.now))) });
  };

  const WED = context('2026-11-18T09:30:00.000Z'); // Wednesday 18 November 2026, 10:30 in Amsterdam (test/quickdate.test.ts)
  const all = (texts) => { for (const text of texts) ask(WED, text); };

  // The examples of test/quickdate.test.ts.
  all(['tandarts bellen morgen 15:00', 'ochtendgymnastiek morgen bespreken', 'call mom tomorrow at 3pm', 'goedemorgen zeggen', 'de morgens zijn koud', 'boodschappen',
    'vergadering om 1500', 'vergadering morgen 1500', '1500 flyers bestellen', 'bel om 2575', 'op vrijdag sporten', 'woensdag vergadering', 'volgende week opruimen',
    'volgende week vrijdag feest', 'overmorgen boodschappen', 'over 3 dagen terugbellen', 'over 2 uur oven uit', 'over een kwartier thee', 'check in 20 minutes',
    'verjaardag 24 nov', 'belasting 1 mei 2027 om 10:00', 'APK 3-2', 'party December 31st 8pm', 'iets op 31-2', 'bellen 15:00', 'bellen 9:00', 'koffie om 3 uur',
    'koffie om half 4', 'film vanavond', 'film vanavond om 9 uur', 'duurt 2 uur', 'bellen 25:00', 'vandaag stofzuigen']);
  ask(context('2026-11-18T06:00:00.000Z'), 'vandaag stofzuigen');

  // Every weekday word: alone, with what may stand before it, in another case, and inside another word.
  const WEEKDAYS = ['maandag', 'monday', 'dinsdag', 'tuesday', 'woensdag', 'wednesday', 'donderdag', 'thursday', 'vrijdag', 'friday', 'zaterdag', 'saturday', 'zondag', 'sunday'];
  for (const w of WEEKDAYS) {
    const cap = w[0].toUpperCase() + w.slice(1);
    all([w, `op ${w}`, `on ${w}`, `volgende ${w}`, `komende ${w}`, `aanstaande ${w}`, `next ${w}`, `this ${w}`, `volgende week ${w}`, `next week on ${w}`, `volgende week op ${w}`,
      `next  week\t${cap}`, `Sam bellen ${w.toUpperCase()}`, `${cap} Alex bellen`, `x${w}`, `${w}x`, `${w}s`, `${w}2`, `${w} 15:00`, `${w} om 3 uur`, `${w}, 1500`, `op ${w} om half 9 eten`,
      `volgende op ${w}`, `op volgende ${w}`, `this next ${w}`, `${w} ${w}`]);
  }
  // Every day of a week as "today", with the week starting on Monday and on Sunday, at three times of the day.
  const WEEK = ['2026-11-16', '2026-11-17', '2026-11-18', '2026-11-19', '2026-11-20', '2026-11-21', '2026-11-22'];
  const SOME_DAYS = ['maandag', 'tuesday', 'woensdag', 'thursday', 'vrijdag', 'saturday', 'zondag', 'din\u017Fdag', 'WEDNE\u017FDAY'];
  for (const day of WEEK) for (const week of ['mon', 'sun']) {
    const ctx = context(`${day}T11:15:00.000Z`, { week });
    for (const w of SOME_DAYS) for (const text of [w, `volgende week ${w}`, `next ${w} 8pm`]) ask(ctx, text);
    for (const text of ['volgende week', 'next week', 'volgende week 9 uur', 'vandaag', 'tomorrow', 'overmorgen', 'vanavond', 'over 1 week', 'in 10 days']) ask(ctx, text);
  }

  // Every month word: day first and month first, ordinals, a dot, a year, and days that do not exist.
  const MONTHS = ['januari', 'january', 'jan', 'februari', 'february', 'feb', 'maart', 'march', 'mrt', 'mar', 'april', 'apr', 'mei', 'may', 'juni', 'june', 'jun', 'juli', 'july', 'jul',
    'augustus', 'august', 'aug', 'september', 'sept', 'sep', 'oktober', 'october', 'okt', 'oct', 'november', 'nov', 'december', 'dec'];
  for (const m of MONTHS) {
    const cap = m[0].toUpperCase() + m.slice(1);
    all([`24 ${m}`, `1e ${m}`, `${m} 24`, `${cap} 3rd, 2027`, `31 ${m}`, `29 ${m}.`, `${m}. 5`, `op 2 ${m} 2028`, `on ${m.toUpperCase()} 1st`, `30${m}`, `${m} 30th 2027`,
      `18 ${m}`, `32 ${m}`, `7ste ${m} om 7 uur`, `x${m} 4`, `4 ${m}x`, `${m}`]);
  }
  // Day and month as numbers: the edges of every month, with and without a year.
  for (const sep of ['-', '/']) {
    for (const d of [0, 1, 9, 17, 18, 19, 28, 29, 30, 31, 32, 99]) for (const m of [0, 1, 2, 4, 11, 12, 13]) ask(WED, `x ${d}${sep}${m}`);
    for (const [d, m] of [[24, 11], [29, 2], [31, 12], [1, 1], [3, 2], [18, 11], [17, 11]]) {
      for (const y of ['27', '2027', '2028', '0099', '99', '00', '0000', '1999', '123', '12345', '2026', '9999']) ask(WED, `op ${d}${sep}${m}${sep}${y} x`);
    }
  }
  all(['2nd nov bellen', 'nov30', '17 nov', '19 nov 2026', '0 nov', 'nov 0', '24th nov', '24nd nov', '24de nov', '24 nov.', '24 nov. 2027', 'nov. 24, 2027', 'nov 24 , 2027', 'nov 24,2027', 'nov, 24']);
  all(['24-11/2027', '24/11-27', '1-1-1', '01-01', '001-01', '1-001', '24 - 11', '24- 11', '24.11', '24.11.2027', '2026-11-24', '2026-11-24T10:00', '24-11-2027 10:00', '06-12345678', 'bel 06-123',
    'pagina 3/4', '1/2 liter melk', '50/50', '3-2-1 start', 'A4-2', '4-2A', '24-11-', '-24-11', '24--11', '24-11.', '(24-11)', '24-11,25-11', '24-11 25-11', '31-4', '30-4', '29-2-2028', '29-2-2027']);

  // A moment from now: every way to say a number with every unit, with and without "half".
  const NUMS = ['0', '1', '2', '3', '7', '10', '15', '30', '45', '60', '90', '100', '168', '169', '336', '337', '366', '367', '999', '007', '1000',
    'een', '\u00e9\u00e9n', 'a', 'an', 'twee', 'two', 'drie', 'three', '\u00c9\u00c9N', 'Twee', 'vier', 'e\u0301e\u0301n'];
  const CLOCK_UNITS = ['uur', 'uren', 'hour', 'hours', 'minuten', 'minuut', 'minute', 'minutes', 'min', 'kwartier', 'Uur', 'MINUTES', '\u212Awartier', 'minute\u017F', 'kwartieren', 'u', 'm'];
  const DAY_UNITS = ['dagen', 'dag', 'day', 'days', 'weken', 'week', 'weeks', 'maanden', 'maand', 'month', 'months', 'DAGEN', 'Weeks', 'wee\u212A', 'week\u017F', 'day\u017F', 'month\u017F', 'jaar', 'years'];
  const word = (i) => (i % 2 ? 'over' : 'in');
  NUMS.forEach((n, i) => {
    for (const unit of ['uur', 'minutes', 'kwartier', 'min']) ask(WED, `${word(i)} ${n} ${unit} x`);
    for (const unit of ['dagen', 'weeks', 'maand']) ask(WED, `${word(i + 1)} ${n} ${unit} x`);
    ask(WED, `x ${i % 2 ? 'in' : 'Over'} ${n} half uur`);
  });
  CLOCK_UNITS.forEach((unit, i) => {
    for (const n of ['1', '2', 'een', 'an', '90']) ask(WED, `${word(i)} ${n} ${unit} x`);
    ask(WED, `x ${word(i)} 3 half ${unit}`);
  });
  DAY_UNITS.forEach((unit, i) => { for (const n of ['1', '2', 'een', 'a', '52']) ask(WED, `${word(i)} ${n} ${unit} x`); });
  all(['over een half uur', 'in half an hour', 'Over  een\thalf\nuur', 'IN HALF AN HOUR', 'in a half hour', 'over half uur', 'over een halfuur', 'over 2uur', 'over2 uur', 'overover 2 uur',
    'voorover 2 uur', 'in an hour', 'in a hour', 'in a minute', 'in a min', 'within 2 hours', 'in 2 hours time', 'over 1,5 uur', 'over 1.5 uur', 'over 2 a 3 uur', 'in two three days',
    'over twee\u00a0weken', 'in\u20032\u2003days', 'in\u200b2 days', 'in 2\ufeffdays', 'over 2\u2028dagen', 'over 2 dagen en 3 uur', 'over 3 uur en 2 dagen', 'in 2 days in 3 days', 'over 2 uur over 3 uur',
    'over 1 maand 2 weken', 'in 12 months', 'in 13 months', 'over 366 maanden', 'over 367 maanden', 'in 366 weeks', 'in 366 days']);

  // Times: every form, on the edges of the clock.
  const MINUTES = ['00', '05', '29', '30', '59', '60', '99'];
  for (let h = 0; h <= 25; h++) for (const mi of MINUTES) if ((h + MINUTES.indexOf(mi)) % 2 === 0 || h < 2 || h > 22) ask(WED, `x ${h}:${mi}`);
  for (const h of [0, 1, 9, 11, 12, 13]) {
    for (const s of ['am', 'pm', 'AM', 'PM', 'a.m.', 'p.m.', 'a.m', 'pm.', ' am', ' pm', '\u00a0PM', ' a. m.', 'a', 'p', 'm', 'pmx', 'am2', 'a,m']) {
      all([`x ${h}${s}`, `${h}:30${s} x`]);
    }
    all([`om ${h}:05`, `at ${h}:5`, `@${h}:00`, `@ ${h}:00`, `om${h}:00`, `OM ${h}:00`, `At ${h}pm`, `atom ${h}:00`, `${h}:00:30`, `1${h}:00`, `${h}:000`, `${h}h00`, `${h} : 00`, `${h}:00u`, `${h}:00 uur`]);
  }
  for (const h of [0, 3, 9, 15, 23, 24]) for (const mi of ['00', '30', '60', '5']) for (const before of ['', 'om ', 'at ', '@', '@ ', 'morgen ', 'morgen om ']) ask(WED, `${before}${h}.${mi}`);
  for (const digits of ['0000', '0730', '0900', '1500', '2359', '2400', '2575', '1260', '900', '15000', '0015']) {
    for (const before of ['', 'om ', 'at ', '@', 'morgen ', 'morgen, ', 'morgen om ', 'vanavond ']) ask(WED, `${before}${digits}`);
  }
  for (let h = 0; h <= 25; h++) {
    all([`om ${h} uur`, `om ${h}u`, `${h} uur`, `morgen ${h} uur`, `vanavond ${h} uur`, `at ${h}uur x`, `om half ${h}`, `half ${h}`, `morgen half ${h}`, `vanavond om half ${h}`, `tonight at ${h}`, `tonight ${h}:15`]);
  }
  all(['om 3 UUR', 'om 3 U', '3 uurtjes', '3 uren', 'om 3 uren', '3u30', '3 u 30', 'om half vier', 'om half  4', 'om half\t4', 'half4', 'om halfvier', 'anderhalf 4', 'half 04', 'half 004',
    'om kwart over 3', 'kwart voor 4', '15h', '15 h', '3 o\'clock', 'noon', 'midnight', "'s avonds 8 uur", '8 uur \'s avonds', 'om 8 uur vanavond', 'om 13 uur vanavond', 'tonight 8pm', 'tonight 8am',
    'vanavond 11:30', 'vanavond 12:30', 'vanavond 0:30', 'vanavond 3pm', 'tonight 12am', 'vanavond 0730', 'vanavond half 1', 'vanavond half 12', 'vanavond 12 uur', 'vanavond 11.59']);

  // The words for a day, with every kind of time after them.
  for (const day of ['vandaag', 'today', 'vanavond', 'tonight', 'morgen', 'tomorrow', 'overmorgen', 'day after tomorrow', 'the day after tomorrow', 'volgende week', 'next week', 'next week friday', '24 nov', '3-2']) {
    for (const time of ['', ' 15:00', ' om 9 uur', ' 9:00', ' at 8', ' 8pm', ' 0730', ' half 8', ' 11.30', ' 13 uur', ' 6u', ', 9.15', ' om 10:30 p.m.']) all([`x ${day}${time}`, `${time.trim()} ${day} y`.trim()]);
  }
  all(['Vandaag', 'TODAY', 'tOmOrRoW', 'MORGEN bellen', 'Overmorgen', 'THE DAY AFTER TOMORROW', 'the day  after\ttomorrow', 'theday after tomorrow', 'day after tomorrows', 'vanavonds', 'vannacht',
    'morgenochtend', 'morgen ochtend', 'morgenavond 8 uur', 'morgen avond 8 uur', 'gisteren', 'yesterday', 'eergisteren', 'vandaag of morgen', 'morgen of overmorgen', 'tomorrow today tonight',
    'vanavond morgen', 'morgen vanavond', 'next week next week', 'volgende week of de week erna', 'week', 'volgende', 'volgendeweek', 'volgende weekend', 'next weekend', 'next weeks', 'deze week', 'this week']);

  // What may stand between a date and a weak time (only spaces and commas), and which hit wins.
  for (const between of [' ', ',', ', ', ' , ', ',,', ' - ', ' en ', '; ', ': ', '. ', '\t', '\n', '\r\n', '\u00a0', '\u2003', '\u3000', '\ufeff', '\u200b', ' (', ' om ', ' at ', ' @', ' x ']) {
    all([`morgen${between}1500`, `1500${between}morgen`, `vrijdag${between}3 uur x`, `x half 4${between}24 nov`, `morgen${between}15:00`]);
  }
  all(['morgen 1500 1600', '1500 morgen 1600', '1500 1600 morgen', 'morgen 1500 om 1600', 'om 1500 morgen 1600', '15:00 16:00', '15:00 morgen 16:00', 'morgen overmorgen 9:00', 'vrijdag zaterdag',
    'vrijdag 24 nov', '24 nov vrijdag', 'vrijdag 24-11 om 3', '24 nov 2027', '24 nov 2027 2028', '24 nov 1500', '24 nov, 1500', '24 nov 15:00', 'nov 24 1500', 'nov 24, 2027 1500', 'nov 24 2027',
    'nov 2027', '2027 nov 24', '1 2 nov', '1-2 nov', '1/2 nov', '3 mrt 4 mrt', 'mei 5 mei', '5 mei 5', 'may 5 may', 'march 3rd 4th', '3rd march 4th', 'jan 1 2', 'dec 31 23:59', 'dec 31 2359',
    'over 2 uur morgen', 'morgen over 2 uur', 'over 2 uur om 15:00', 'om 15:00 over 2 uur', 'over 2 uur 1500', 'over 2 uur en 20 minuten', 'in 20 minutes or in 2 hours', 'over 3 dagen 3 uur',
    'over 3 dagen om 3 uur', 'over 2 weken op vrijdag', 'op vrijdag over 2 weken', 'in 2 days at 9', 'in 2 days at 9am', '9am in 2 days', 'at 9 tomorrow', 'at 9am tomorrow', 'om 9 morgen', 'om 9u morgen',
    '3 uur morgen', '3 uur, morgen', '3 uur en morgen', 'half 4 morgen', 'morgen half 4 half 5', 'half 4 half 5 morgen', 'om half 4 en half 5', '12:30 3pm', '3pm 12:30', '3 pm 4 pm', '3pm4pm', '3pm-4pm', '15:00-16:00',
    '15:00u', '10-12 uur', '10 - 12 uur', 'tussen 10 en 12 uur morgen', 'morgen tussen 10 en 12 uur', '24-11 10-12', '1-2 3-4', '3-4 1-2', '5 uur 5 uur', '8 uur vanavond 9 uur']);

  // Not a word inside another word: letters, digits and marks of every script before and after.
  for (const [before, after] of [['', ''], ['x', ''], ['', 'x'], ['\u00e9', ''], ['', '\u00e9'], ['7', ''], ['', '7'], ['\u0663', ''], ['', '\u0663'], ['\u00b2', ''], ['', '\u00b2'], ['\u2167', ''], ['', '\u2167'],
    ['\ud83c\udf89', ''], ['', '\ud83c\udf89'], ['\ud835\udc00', ''], ['', '\ud835\udc00'], ['\ud842\udfb7', ''], ['', '\ud842\udfb7'], ['\ud835\udfcf', ''], ['', '\ud835\udfcf'], ['\udc00', ''], ['', '\ud835'], ['\ud835', ''],
    ['_', '_'], ['-', '-'], ['.', '.'], ['(', ')'], ['"', '"'], ['\'', '\''], ['\u2019', 's'], ['\u0301', ''], ['', '\u0301'], ['\u200d', '\u200d'], ['\u4e2d', ''], ['', '\u4e2d'], ['\u00df', ''], ['#', '!'], ['@', ''], ['/', '/'],
    ['e-', '-e'], ['\u00a0', '\u00a0'], ['\u3000', '\u3000']]) {
    all([`a ${before}morgen${after} b`, `${before}15:00${after}`, `${before}over 2 uur${after}`, `a ${before}24 nov${after}`, `${before}om 3 uur${after} b`, `${before}3-2${after}`]);
  }
  // Letters that look or fold alike: only the Kelvin sign is a k and the long s an s; lower case they are k and ſ.
  all(['24 o\u212At', '24 O\u212ATOBER', 'o\u212At 24', '24 augu\u017Ftu\u017F', 'augu\u017Ft 24', '24 \u017Fep', '24 sep', 'in 2 wee\u212As', 'over 2 we\u212Aen', 'din\u017Fdag', 'DIN\u017FDAG', 'volgende week din\u017Fdag',
    'woen\u017Fdag 3 uur', '\u017Faturday', '\u017Funday', 'thur\u017Fday', 'over 2 minute\u017F', 'over 3 dagen ', 'vr\u0131jdag', 'VR\u0130JDAG', '\u0131n 2 days', '\u0130N 2 DAYS', 'vandaag\u0307', 'm\u00f6rgen', 'mo\u0308rgen', 'morge\u0144',
    '\uff4dorgen', '\u043corgen', 'morg\u0435n', '\uff11\uff15:\uff10\uff10', '\u0661\u0665:\u0660\u0660', '15\uff1a00', '15\u223600', 'om \u0663 uur', '3\u202fpm', '3\u2009p.m.', '\u00c9\u00c9n', 'over \u00c9\u00e9n uur', 'over E\u00c9N uur',
    'over e\u00e9n uur', 'in A week', 'in AN hour', 'IN THREE DAYS', 'Over Drie Weken', '\u24b6', 'stra\u00dfe morgen', 'morgen stra\u00dfe', 'MA\u017FANDAG', 'maan\u00addag', 'mor\u200bgen']);

  // The title that is left: spaces become one, and spaces, commas, semicolons, colons and hyphens go from the ends.
  all([', morgen: bellen', 'bellen - morgen', 'morgen; bellen', 'bellen (morgen)', '  morgen   bellen  ', 'a  morgen  b', 'a,morgen,b', 'morgen', ' morgen ', '-morgen-', ':morgen:', '\u2014morgen\u2014', '\u2013 morgen \u2013',
    'a\tb morgen\u00a0c\u2003d', 'a\nb\nmorgen\nc', 'a\r\nmorgen\r\nb', 'a \u200b morgen \u200b b', 'morgen!', 'morgen?', 'morgen.', '.morgen', '...morgen...', 'a; morgen ;b', 'a:morgen', 'morgen:a', 'a - b - morgen - c - d',
    '- [ ] morgen bellen', '* morgen', '# morgen', '"morgen"', '\u00abmorgen\u00bb', 'morgen 15:00, bellen', 'bellen, morgen, 15:00', 'bellen, morgen 15:00, Sam', '15:00 bellen morgen', '15:00 - morgen', 'Sam: morgen 15:00 - Alex',
    'morgen 15:00', 'om 15:00', '@15:00', 'x @ 15:00 y', 'mail naar sanne@example.com morgen', 'a@3pm', 'https://example.com/24-11 morgen', 'versie 1.50 morgen', 'versie 1.50', 'om 1.50', '\u20ac 15.00 morgen', '\u20ac15,00 morgen',
    '15% morgen', '15\u00b0 morgen', '', ' ', '\n', ',;:-', 'x', '\ud83c\udf89', 'morgen \ud83c\udf89 feest', '\ud83c\udf89 morgen 15:00 \ud83c\udf82', 'a'.repeat(60) + ' morgen', ('morgen ').repeat(6), ('1500 ').repeat(6) + 'morgen']);

  // The moment itself: before and after the default time, late in the evening, other default times, other zones,
  // month and year ends, a leap day, and the nights the clock changes (settled years, see the top).
  const MOMENTS = [
    context('2026-11-18T06:00:00.000Z'), context('2026-11-18T07:59:00.000Z'), context('2026-11-18T08:00:00.000Z'), context('2026-11-18T08:01:00.000Z'),
    context('2026-11-18T20:59:59.999Z'), context('2026-11-18T21:00:00.000Z'), context('2026-11-18T22:30:00.000Z'), context('2026-11-18T22:59:59.999Z'), context('2026-11-18T23:00:00.000Z'),
    context('2026-11-18T09:30:00.000Z', { def: '07:30' }), context('2026-11-18T09:30:00.000Z', { def: '23:59' }), context('2026-11-18T22:30:00.000Z', { def: '23:59' }),
    context('2026-11-18T09:30:00.000Z', { def: '00:00' }), context('2026-11-18T09:30:00.000Z', { def: '10:30' }), context('2026-11-18T09:30:00.000Z', { def: '10:31' }),
    context('2026-11-18T09:30:00.000Z', { week: 'sun', def: '18:00' }),
    context('2026-11-19T02:30:00.000Z', { zone: 'America/New_York' }), context('2026-11-18T19:00:00.000Z', { zone: 'Asia/Kolkata' }), context('2026-11-18T09:59:00.000Z', { zone: 'Pacific/Kiritimati' }),
    context('2026-11-18T23:45:00.000Z', { zone: 'UTC' }), context('2026-11-18T10:15:00.000Z', { zone: 'Asia/Kathmandu', week: 'sun' }),
    context('2027-01-31T10:00:00.000Z'), context('2027-02-28T10:00:00.000Z'), context('2028-02-29T10:00:00.000Z'), context('2027-12-31T22:30:00.000Z'), context('2027-12-31T23:30:00.000Z'),
    context('2026-03-01T10:00:00.000Z'), context('2026-02-03T10:00:00.000Z'), context('2026-08-31T21:59:00.000Z'),
    context('2021-03-27T23:30:00.000Z'), context('2021-03-28T00:59:00.000Z'), context('2021-10-30T23:30:00.000Z'), context('2021-10-31T00:59:00.000Z'), context('2021-10-31T01:30:00.000Z'),
    context('2021-03-14T06:30:00.000Z', { zone: 'America/New_York' }), context('2021-11-07T05:30:00.000Z', { zone: 'America/New_York' }),
    context('2021-09-25T13:30:00.000Z', { zone: 'Pacific/Auckland' }), context('2021-04-03T13:30:00.000Z', { zone: 'Australia/Lord_Howe' }),
  ];
  const BY_MOMENT = ['vandaag', 'x today y', 'vanavond', 'tonight 7', 'morgen', 'overmorgen', 'volgende week', 'next week friday', 'zondag', 'din\u017Fdag',
    'over 2 uur', 'in 90 minutes', 'over een kwartier', 'in half an hour', 'over 3 half uur', 'in 24 hours', 'over 168 uur', 'over 1 half minuut',
    'over 1 maand', 'over 12 maanden', 'in 13 months', 'in a week', 'over 366 dagen',
    '24 nov', '29 feb', '29-2', '31-12', '1 jan', '31 mrt', '28-2', '18 nov', '17-11',
    '9:00', '23:59', '0:00', '10:30', '10:31', '2:30', 'om 3 uur', 'om half 1', '12am', 'at 0900',
    'vandaag 9:00', 'today 0230', 'vrijdag 0230', 'bellen'];
  for (const ctx of MOMENTS) for (const text of BY_MOMENT) ask(ctx, text);

  // Texts mixed by chance from pieces that mean something and pieces that do not: which hits win together.
  const PIECES = [
    ['bellen', 'tandarts', 'Sam', 'Alex en Sanne', 'call', 'meeting', 'om', 'at', 'op', 'on', 'over', 'in', 'half', 'uur', 'week', 'volgende', 'next', 'the', 'caf\u00e9', 'eten', '\ud83c\udf89', 'x', '2', '15', '1500', '3', 'e', 'pm', 'a', 'een', 'th', '2027'],
    ['morgen', 'tomorrow', 'vandaag', 'today', 'vanavond', 'tonight', 'overmorgen', 'vrijdag', 'on friday', 'volgende week', 'next week monday', 'komende zondag', '24 nov', '1e mei', 'dec 31st', 'March 3rd, 2027', '3-2',
      '24/12/2027', '31-2', 'over 3 dagen', 'in 2 weeks', 'over een maand', 'in a month'],
    ['15:00', '9:00', '3pm', '3:30 p.m.', '12am', 'om 3 uur', '3 uur', '15u', 'om half 4', 'half 9', '1500', 'om 0900', '8.30', 'at 7.15', '25:00', '@ 8', '0:05'],
    ['over 2 uur', 'in 20 minutes', 'over een kwartier', 'in half an hour', 'over een half uur', 'over 3 half uur'],
  ];
  const BETWEEN = [' ', ' ', ' ', ' ', ', ', ',', ' - ', '; ', ': ', '  ', '\t', '\n', '\u00a0', '', '.', ' en ', ' (', ') '];
  const dice = chance(95);
  const mixed = () => {
    let text = '';
    const pieces = 2 + dice.below(4);
    for (let i = 0; i < pieces; i++) {
      const piece = dice.pick(PIECES[dice.pick([0, 0, 1, 1, 1, 2, 2, 3])]);
      const cased = dice.below(8) === 0 ? piece.toUpperCase() : dice.below(8) === 0 ? piece[0].toUpperCase() + piece.slice(1) : piece;
      text += (i ? dice.pick(BETWEEN) : '') + cased;
    }
    return text;
  };
  for (let i = 0; i < 700; i++) ask(WED, mixed());
  for (let i = 0; i < 300; i++) ask(dice.pick(MOMENTS), mixed());

  return { contexts, find };
}

// ── Intl.Collator → nl.detussenpartij.tick.logic.Collation ─────────────────────────────────────────────────────────
// lists.js and calendar.js compare names and titles with Intl.Collator and localeCompare: the order of ICU, which for
// nl and en is the common order of CLDR with nothing added. Nothing the Kotlin port may use gives that order
// (java.text.Collator on a JVM skips spaces and hyphens, for one), so the port carries a table: for every character of
// COLLATION_RANGES its weights on three levels (the letter; accents; capitals and other variants). The table is not
// copied from the data of ICU. It is measured: collationModel() asks Intl.Collator how characters compare and works
// the weights out from the answers. The fixtures of collation() below then check the Kotlin side against Intl.Collator.
//
//   node tools/golden.mjs --collation   write CollationTable.kt again (after a change to COLLATION_RANGES, or to follow
//                                       a newer ICU: the header of the file says which one it was measured on)

/** Where the table is written, from the repo root. */
export const COLLATION_TABLE = 'android/logic/src/main/kotlin/nl/detussenpartij/tick/logic/CollationTable.kt';

/** The blocks of characters the table knows, as [first, last]. */
export const COLLATION_RANGES = [
  [0x0000, 0x036f], // Latin, with the letters of every European alphabet, spacing accents and the combining accents
  [0x0370, 0x03ff], [0x1f00, 0x1fff], // Greek
  [0x0400, 0x052f], // Cyrillic
  [0x1e00, 0x1eff], // more Latin letters with accents
  [0x2000, 0x206f], [0x20a0, 0x20c0], [0x20d0, 0x20ff], [0x2100, 0x23ff], [0x2460, 0x27bf], [0x2900, 0x297f], [0x2b00, 0x2bff], // punctuation, money, arrows, signs
  [0x3000, 0x303f], [0x3297, 0x3299], [0xfb00, 0xfb06], [0xfe00, 0xfe0f], [0xfeff, 0xfeff], [0xff01, 0xff5e], [0xfff9, 0xfffd], // signs and letters of full width, ligatures
  [0x1f000, 0x1faff], [0xe0020, 0xe007f], // emoji
];

/** How many places of the tertiary scale lie between two variants of a letter; a character that lies between two takes one. */
const T_STEP = 64;

/**
 * The weights of every character of COLLATION_RANGES, measured on Intl.Collator.
 * @returns {{ entries: Map<string, number[][]>, skipped: string[] }} per character (or two that count as one letter) its
 *   elements [primary, secondary, tertiary]; `skipped` are characters the measuring could not place
 */
export function collationModel() {
  const base = new Intl.Collator('nl', { sensitivity: 'base' });
  const accent = new Intl.Collator('nl', { sensitivity: 'accent' });
  const variant = new Intl.Collator('nl', { sensitivity: 'variant' });
  const isMark = (c) => /\p{M}/u.test(c);
  const HIGHEST = '\uffff'; // sorts after every character there is

  // 1. The units: characters that stay whole when a text is taken apart (NFD), and the few that come apart but are a
  //    letter of their own all the same (й is и with a breve, and not an и).
  const units = [];
  for (const [first, last] of COLLATION_RANGES) {
    for (let cp = first; cp <= last; cp++) {
      const c = String.fromCodePoint(cp);
      if (!/\P{Cn}/u.test(c) || (cp >= 0xd800 && cp <= 0xdfff)) continue;
      const apart = c.normalize('NFD');
      if (apart === c) units.push(c);
      else if (base.compare(c, [...apart].filter((x) => !isMark(x)).join('')) !== 0 && !units.includes(apart)) units.push(apart);
      // Two characters that together are one letter with something extra: "l·" is ŀ, and not an l and a dot. A scan
      // of every pair of characters of these ranges (ICU 77) found no others than the ones these two rules find.
      const wide = [...c.normalize('NFKD')];
      if (wide.length === 2 && wide.join('') !== apart && base.compare(wide.join(''), wide[0]) === 0 && base.compare(wide[1], '') !== 0 && !units.includes(wide.join(''))) units.push(wide.join(''));
    }
  }

  // 2. What a unit is: nothing at all, an accent (it counts from the second level on), or something with a place in the alphabet.
  /** @type {Map<string, any>} */
  const model = new Map();
  const skipped = [];
  const marks = [], prim = [];
  for (const u of units) {
    if (base.compare(u, '') !== 0) prim.push(u);
    else if (variant.compare(u, '') === 0) model.set(u, { ces: [] });
    else if (accent.compare(u, '') === 0) skipped.push(u);
    else marks.push(u);
  }

  // 3. Accents: their order on the second level, and within the same weight on the third.
  marks.sort((x, y) => accent.compare('a' + x, 'a' + y) || variant.compare('a' + x, 'a' + y));
  const markReps = []; // one accent per secondary weight, lightest first
  let t = 0;
  marks.forEach((m, i) => {
    const prev = marks[i - 1];
    if (i === 0 || accent.compare('a' + prev, 'a' + m) !== 0) { markReps.push(m); t = 0; } else if (variant.compare('a' + prev, 'a' + m) !== 0) t++;
    model.set(m, { ces: [[0, markReps.length, t * T_STEP]] });
  });

  // 4. Places in the alphabet. Sorted on the first level, a unit is the same letter as the one before it, a new letter,
  //    or several letters at once (æ is a and e): that one sorts before "the letter before it, then the highest character".
  prim.sort((x, y) => base.compare(x, y) || variant.compare(x, y) || (x < y ? -1 : 1));
  const atoms = []; // per primary weight the plainest unit that has it
  const several = [];
  for (const u of prim) {
    const last = atoms[atoms.length - 1];
    if (last !== undefined && base.compare(u, last) === 0) model.set(u, { atoms: [atoms.length - 1] });
    else if (last !== undefined && base.compare(u, last + HIGHEST) < 0) several.push(u);
    else { atoms.push(u); model.set(u, { atoms: [atoms.length - 1] }); }
  }
  for (const u of several) {
    let prefix = '';
    const ids = [];
    for (let depth = 0; depth < 20; depth++) {
      let lo = 0, hi = atoms.length - 1, best = -1;
      while (lo <= hi) { const mid = (lo + hi) >> 1; if (base.compare(prefix + atoms[mid], u) <= 0) { best = mid; lo = mid + 1; } else hi = mid - 1; }
      if (best < 0) break;
      prefix += atoms[best];
      ids.push(best);
      if (base.compare(prefix, u) === 0) { model.set(u, { atoms: ids }); break; }
      if (base.compare(u, prefix + HIGHEST) >= 0) break;
    }
    if (!model.has(u)) skipped.push(u);
  }
  const known = prim.filter((u) => model.has(u));
  const plain = (m) => m.atoms.map((a) => atoms[a]);

  // 5. A difference on the second level that is not a loose accent: ø is an o and something. Where that something
  //    stands (after which letter), and which accent it equals; when none does, it is a weight of its own (ß, æ, ‘).
  const own = []; // units with a weight of their own
  for (const u of known) {
    const m = model.get(u);
    const letters = plain(m);
    if (accent.compare(u, letters.join('')) === 0) continue;
    for (let slot = 1; slot <= letters.length && !m.tail; slot++) {
      const head = letters.slice(0, slot).join(''), rest = letters.slice(slot).join('');
      if (accent.compare(u, head + markReps[0] + rest) < 0) continue; // nothing after this letter
      let lo = 0, hi = markReps.length - 1, below = 0, same = -1;
      while (lo <= hi && same < 0) {
        const mid = (lo + hi) >> 1;
        const c = accent.compare(head + markReps[mid] + rest, u);
        if (c === 0) same = mid; else if (c < 0) { below = mid + 1; lo = mid + 1; } else hi = mid - 1;
      }
      if (same >= 0) m.tail = { slot, s: same + 1 };
      else if (below === markReps.length) { m.tail = { slot, s: 0 }; own.push(u); }
    }
    if (!m.tail) { model.delete(u); skipped.push(u); }
  }
  // Two weights of their own are the same, or in an order, when two texts can be made in which they meet in the same place.
  const meet = (u, v) => {
    const a = model.get(u), b = model.get(v);
    const la = plain(a), lb = plain(b);
    const beforeA = la.slice(0, a.tail.slot), beforeB = lb.slice(0, b.tail.slot), afterA = la.slice(a.tail.slot), afterB = lb.slice(b.tail.slot);
    const nb = Math.min(beforeA.length, beforeB.length), na = Math.min(afterA.length, afterB.length);
    if (beforeA.slice(beforeA.length - nb).join() !== beforeB.slice(beforeB.length - nb).join() || afterA.slice(0, na).join() !== afterB.slice(0, na).join()) return null;
    return accent.compare(beforeB.slice(0, beforeB.length - nb).join('') + u + afterB.slice(na).join(''), beforeA.slice(0, beforeA.length - nb).join('') + v + afterA.slice(na).join(''));
  };
  const ownGroups = [];
  for (const u of own) {
    const group = ownGroups.find((g) => meet(u, g[0]) === 0);
    if (group) { group.push(u); continue; }
    const at = ownGroups.findIndex((g) => (meet(u, g[0]) ?? 1) < 0);
    ownGroups.splice(at < 0 ? ownGroups.length : at, 0, [u]);
  }
  ownGroups.forEach((g, i) => { for (const u of g) model.get(u).tail.s = markReps.length + 1 + i; });
  for (const u of own) for (const v of own) { const c = meet(u, v); if (c !== null && Math.sign(c) !== Math.sign(model.get(u).tail.s - model.get(v).tail.s)) throw new Error(`collation: the weights of ${u} and ${v} do not fit`); }

  // 6. The third level. Units with the same letters and the same second level differ only here (a, A, ª, ａ): their
  //    order among each other is their weight.
  const classes = new Map();
  for (const u of known) {
    const m = model.get(u);
    if (!m) continue;
    const key = m.atoms.join('.') + '|' + (m.tail ? m.tail.slot + ':' + m.tail.s : '');
    if (!classes.has(key)) classes.set(key, []);
    classes.get(key).push(u);
  }
  for (const list of classes.values()) {
    for (const u of list) if (accent.compare(u, list[0]) !== 0) throw new Error(`collation: ${u} and ${list[0]} should be the same up to the second level`);
    list.sort((x, y) => variant.compare(x, y));
    let rank = 0;
    list.forEach((u, i) => { if (i && variant.compare(list[i - 1], u) !== 0) rank++; model.get(u).rank = rank; });
  }
  const variantsOf = (a) => classes.get(a + '|') ?? [atoms[a]];
  for (const u of known) {
    const m = model.get(u);
    if (!m) continue;
    m.ts = m.atoms.map(() => 0);
    const ownTail = m.tail && m.tail.s > markReps.length;
    if (m.atoms.length === 1 && !m.tail) { m.ts[0] = m.rank * T_STEP; continue; }
    // A weight of its own cannot be written with other characters: only its own variants can stand in its place.
    if (ownTail) { m.ts[0] = m.rank * T_STEP; continue; }
    // Several letters (ĳ, ½, ‼) or a letter with an accent built in (ø): per letter, the variant it is written with,
    // found by comparing with the text written out. When no variant fits, the letter lies between two.
    const spell = (xs) => xs.map((x, i) => x + (m.tail && m.tail.slot === i + 1 ? markReps[m.tail.s - 1] : '')).join('');
    const picks = plain(m);
    for (let i = 0; i < picks.length; i++) {
      const options = variantsOf(m.atoms[i]);
      for (const c of options) {
        const trial = picks.slice();
        trial[i] = c;
        if (variant.compare(spell(trial), u) > 0) break;
        picks[i] = c;
      }
      m.ts[i] = model.get(picks[i]).rank * T_STEP;
      const highest = picks.map((x, j) => (j > i ? variantsOf(m.atoms[j]).at(-1) : x));
      if (variant.compare(spell(highest), u) < 0) { m.ts[i] += T_STEP / 2 + Math.min(m.rank, T_STEP / 2 - 1); break; }
    }
  }

  // 7. The elements per unit.
  const entries = new Map();
  for (const u of units) {
    const m = model.get(u);
    if (!m) continue;
    if (m.ces) { entries.set(u, m.ces); continue; }
    const ces = [];
    m.atoms.forEach((a, i) => {
      ces.push([a + 1, 0, m.ts[i]]);
      if (m.tail && m.tail.slot === i + 1) ces.push([0, m.tail.s, 0]);
    });
    entries.set(u, ces);
  }
  return { entries, skipped };
}

/** Compare two texts with the table, the way Collation.kt does: `level` 1 letters, 2 accents too, 3 variants too. */
export function collationCompare(entries, x, y, level) {
  const elements = (text) => {
    const cps = [...text.normalize('NFD')];
    const out = [];
    for (let i = 0; i < cps.length; i++) {
      const two = i + 1 < cps.length ? entries.get(cps[i] + cps[i + 1]) : undefined;
      if (two) { out.push(...two); i++; continue; }
      const one = entries.get(cps[i]);
      if (!one) throw new Error(`collation: U+${cps[i].codePointAt(0).toString(16)} is not in the table`);
      out.push(...one);
    }
    return out;
  };
  const order = (a, b) => { for (let i = 0; i < Math.min(a.length, b.length); i++) if (a[i] !== b[i]) return a[i] < b[i] ? -1 : 1; return Math.sign(a.length - b.length); };
  const a = elements(x), b = elements(y);
  return order(a.map((e) => e[0]).filter(Boolean), b.map((e) => e[0]).filter(Boolean))
    || (level > 1 ? order(a.map((e) => e[1]), b.map((e) => e[1])) : 0)
    || (level > 2 ? order(a.map((e) => e[2]), b.map((e) => e[2])) : 0);
}

/**
 * CollationTable.kt as text. Per character `<code point in hex>=<elements>`, with `+` between the code points of two
 * that count as one; an element is `<primary>` or `-<secondary>` (an accent), with `~<tertiary>` when that is not 0;
 * numbers in base 36. `<first>..<last>=<primary>` is a row of characters with one element each, counting up; with
 * nothing after the `=` they have no element: they do not count at all.
 * @returns {string}
 */
export function collationTable() {
  const { entries, skipped } = collationModel();
  // Before it is written the table is tried on texts made by chance: it must give what Intl.Collator gives.
  const collators = ['base', 'accent', 'variant'].map((sensitivity) => new Intl.Collator('nl', { sensitivity }));
  const english = ['base', 'accent', 'variant'].map((sensitivity) => new Intl.Collator('en', { sensitivity }));
  const pool = [...entries.keys()];
  const dice = chance(77);
  const text = () => { let out = ''; for (let n = 1 + dice.below(4); n > 0; n--) out += dice.below(3) ? dice.pick([...'abcxyzABZ019 -_.,!(']) : dice.pick(pool); return out; };
  const capital = (c) => ([...c.toUpperCase().normalize('NFD')].every((k) => entries.has(k)) ? c.toUpperCase() : c);
  for (let i = 0; i < 200_000; i++) {
    const x = text();
    const y = dice.below(2) ? text() : [...x].map((c) => (dice.below(4) ? c : dice.below(2) ? capital(c) : dice.pick(pool))).join('');
    for (const level of [1, 2, 3]) {
      const icu = Math.sign(collators[level - 1].compare(x, y));
      if (icu !== Math.sign(english[level - 1].compare(x, y))) throw new Error(`collation: nl and en differ on ${JSON.stringify([x, y])}`);
      if (collationCompare(entries, x, y, level) !== icu) throw new Error(`collation: the table gives another answer than Intl.Collator for ${JSON.stringify([x, y])} on level ${level}`);
    }
  }

  const n = (v) => v.toString(36);
  const element = ([p, s, t]) => (p ? n(p) : '-' + n(s)) + (t ? '~' + n(t) : '');
  const rows = [];
  const singles = [...entries].filter(([u]) => [...u].length === 1).map(([u, ces]) => [u.codePointAt(0), ces]).sort((a, b) => a[0] - b[0]);
  for (let i = 0; i < singles.length; i++) {
    const [cp, ces] = singles[i];
    const plain = (k) => singles[k] && singles[k][1].length === 1 && singles[k][1][0][0] > 0 && singles[k][1][0][2] === 0;
    const nothing = (k) => singles[k] && singles[k][1].length === 0;
    let j = i;
    if (plain(i)) while (plain(j + 1) && singles[j + 1][0] === singles[j][0] + 1 && singles[j + 1][1][0][0] === singles[j][1][0][0] + 1) j++;
    if (nothing(i)) while (nothing(j + 1) && singles[j + 1][0] === singles[j][0] + 1) j++;
    if (j > i) { rows.push(`${cp.toString(16)}..${singles[j][0].toString(16)}=${ces.length ? n(ces[0][0]) : ''}`); i = j; continue; }
    rows.push(`${cp.toString(16)}=${ces.map(element).join(',')}`);
  }
  for (const [u, ces] of entries) if ([...u].length > 1) rows.push(`${[...u].map((c) => c.codePointAt(0).toString(16)).join('+')}=${ces.map(element).join(',')}`);
  const lines = [];
  let line = '';
  for (const row of rows) {
    if (line.length + row.length + 1 > 150) { lines.push(line); line = ''; }
    line += (line ? ' ' : '') + row;
  }
  if (line) lines.push(line);
  const ranges = COLLATION_RANGES.map(([a, b]) => `U+${a.toString(16).toUpperCase().padStart(4, '0')}-${b.toString(16).toUpperCase().padStart(4, '0')}`).join(', ');
  return `package nl.detussenpartij.tick.logic

/**
 * The weights of [Collation]: generated by \`node tools/golden.mjs --collation\`. Do not edit: change the script and run
 * it again.
 *
 * Measured on Intl.Collator for nl (ICU ${process.versions.icu}, Unicode ${process.versions.unicode}): ${entries.size} characters of
 * ${ranges}.
 * Not in it, though in those ranges (the measuring could not place them): ${skipped.map((u) => 'U+' + u.codePointAt(0).toString(16).toUpperCase()).join(', ') || 'none'}.
 *
 * Per character \`<code point in hex>=<elements>\`, with \`+\` between the code points of two that count as one. An
 * element is \`<primary>\` or \`-<secondary>\` (an accent), with \`~<tertiary>\` when that is not 0; numbers in base 36.
 * \`<first>..<last>=<primary>\` is a row of characters with one element each, counting up; with nothing after the
 * \`=\` they have no element: they do not count at all.
 */
internal object CollationTable {
    val ROWS: List<String> = listOf(
${lines.map((l) => `        "${l}",`).join('\n')}
    )
}
`;
}

/** Is every character of `text` one the table of the Kotlin text order knows? (The fixtures stay inside it; see Collation.kt for the rest.) */
function inCollationTable(text) {
  const out = new Set([0x1f240, 0x1f243, 0x1f244, 0x1f246, 0x1f247, 0x1f248, 0x3032, 0x3034]); // "Not in it" in CollationTable.kt
  return [...text.normalize('NFD')].every((c) => { const cp = c.codePointAt(0); return !out.has(cp) && COLLATION_RANGES.some(([a, b]) => cp >= a && cp <= b); });
}

/** Names of lists and titles as people write them, in Dutch and English, with what makes sorting hard. */
const COLLATION_NAMES = ['Inbox', 'Werk', 'werk', 'WERK', 'Werken', 'werk ', ' Werk', 'Thuis', 'Thuis (gedeeld)', 'thuis', 'Boodschappen', 'boodschappen 2', 'Boodschappen-oud', 'Café', 'Cafe', 'CAFÉ', 'café',
  'Cafe\u0301', 'Ideeën', 'Ideeen', 'ideeën', 'Privé', 'Prive', 'privé', 'één', 'een', 'Eén', 'EEN', '2026', '2025 plannen', '10 dingen', '9 dingen', '1e lijst', '100', '#project', '@home', '@Home', '_archief',
  '-concept', '(oud)', '[test]', 'Vakantie – Italië', 'Vakantie - Italië', 'Vakantie — Italië', 'vakantie italië', 'IJsland', 'ijsland', 'Ĳsland', 'ĳsland', 'Ijsland', 'Zoë', 'Zoe', 'zoë', 'naïef', 'naief',
  'Über', 'Uber', 'Straße', 'Strasse', 'STRASSE', 'strasse', 'Ærø', 'Aero', 'Smørrebrød', 'Smorrebrod', 'Łódź', 'Lodz', 'Æther', 'Œuvre', 'Oeuvre', 'ångström', 'Angstrom', 'Niño', 'Nino', 'niño', 'façade',
  'facade', 'crème brûlée', 'creme brulee', 'Sam & Alex', 'Sam en Alex', 'Sam’s lijst', "Sam's lijst", 'Sam‘s lijst', '“Later”', '"Later"', 'Later…', 'Later...', 'To-do', 'Todo', 'To do', 'todo', 'TODO',
  '🏠 Huis', '🏡 Huis', 'Huis 🏠', 'Huis', '🛒 Boodschappen', '🎉 Feest', '❤️ Liefde', '❤ Liefde', '👍', '👍🏽', '🇳🇱 Nederland', '🇬🇧 Engels', '1️⃣ Eerst', '✅ Klaar', '✔ Klaar', '★ Favorieten', '☆ Favorieten',
  '👨‍👩‍👧 Gezin', '👨 Gezin', '€ Geld', '$ Geld', '£ Geld', '50%', '50 %', '½ liter', '1/2 liter', '1⁄2 liter', '²', '2', '№ 1', 'No 1', 'no 1', '™', 'TM', 'tm', 'Ελλάδα', 'ελλάδα', 'Ελλαδα', 'Москва',
  'москва', 'Ёлка', 'Елка', 'Йод', 'Иод', 'Й', 'И\u0306', 'и', '', ' ', '  ', '\t', 'a', 'A', 'á', 'Á', 'à', 'ä', 'â', 'ã', 'å', 'ā', 'ab', 'aB', 'Ab', 'AB', 'a b', 'a-b', 'a_b', 'a.b', 'a,b', 'a\u00a0b',
  'a\u00adb', 'a\u200bb', 'a\ufeffb', 'ab\u0301', 'a\u0301b', 'a\u0301\u0328', 'ą\u0301', 'col·lega', 'collega', 'col.lega', 'Col·lega', 'COL·LEGA', 'coŀlega', 'paral·lel', 'parallel', 'l·', 'l', 'L·', '·',
  'ｗｅｒｋ', 'Ｗｅｒｋ', 'ⓦerk', 'ﬁets', 'fiets', 'Fiets', 'ǆ', 'ǅ', 'Ǆ', 'dž', 'Dž', 'DŽ', 'dz', 'ſ', 's', 'S', 'ss', 'sS', 'Ss', 'SS', 'ß', 'ẞ', 'ı', 'i', 'İ', 'I', 'ð', 'đ', 'd', 'þ', 'th', 'Þ', 'ŋ', 'n', 'ñ',
  'bellen', 'Bellen', 'BELLEN', 'bellen met Sam', 'Bellen met Alex', 'bellen: Sanne', 'bellen; Sanne', 'bellen, Sanne', 'bellen. Sanne', 'bellen! Sanne', 'bellen? Sanne', 'bellen (Sanne)', 'bellen/mailen'];

// ── Intl.Collator, localeCompare → nl.detussenpartij.tick.logic.Collation ─────────────────────────────────────────
// How two texts compare on the three levels the PWA uses: sensitivity 'base' and 'accent' (lists.js) and 'variant',
// which is what localeCompare does (calendar.js).
function collation() {
  const levels = ['base', 'accent', 'variant'].map((sensitivity) => new Intl.Collator('nl', { sensitivity }));
  const english = ['base', 'accent', 'variant'].map((sensitivity) => new Intl.Collator('en', { sensitivity }));
  const signs = (a, b) => levels.map((c, i) => {
    const sign = Math.sign(c.compare(a, b));
    if (sign !== Math.sign(english[i].compare(a, b))) throw new Error(`collation: nl and en differ on ${JSON.stringify([a, b])}`);
    return sign;
  });
  /** The characters of a block that has been full for many versions of Unicode: every runtime knows them. */
  const chars = (first, last) => Array.from({ length: last - first + 1 }, (_, i) => String.fromCodePoint(first + i));
  const dice = chance(1234);

  const blocks = {
    'ASCII': chars(0x00, 0x7f),
    'Latin with accents': chars(0x80, 0x24f),
    'more Latin with accents': chars(0x1e00, 0x1eff),
    'an e with every accent': chars(0x300, 0x36f).flatMap((m, i, all) => ['e' + m, 'E' + m, ('o' + m + all[(i * 7 + 3) % all.length]).normalize('NFD')]),
    'Greek and Cyrillic': [...chars(0x386, 0x38a), ...chars(0x38e, 0x3a1), ...chars(0x3a3, 0x3ce), ...chars(0x400, 0x45f), 'ґ', 'Ґ', 'ә', 'Ә', 'ў', 'Ў'],
    'punctuation and signs': [...chars(0x2000, 0x2027), ...chars(0x2030, 0x205e), ...chars(0x20a0, 0x20ac), ...chars(0x2150, 0x217f), ...chars(0x2190, 0x21ff), ...chars(0x2460, 0x24ff), ...chars(0x2600, 0x26ff),
      ...chars(0x2701, 0x27bf), ...chars(0xfb00, 0xfb06), ...chars(0xff01, 0xff5e), '™', '№', '℃', 'Å', 'Ω', 'K', 'ℓ', '℮'],
    'emoji': [...chars(0x1f300, 0x1f5ff), ...chars(0x1f600, 0x1f64f), ...chars(0x1f680, 0x1f6c5), '🇳🇱', '🇧🇪', '🇬🇧', '🇺🇸', '1️⃣', '2️⃣', '#️⃣', '❤️', '❤', '☀️', '☀', '👍🏻', '👍🏿', '👨‍👩‍👧', '👩‍💻', '🏳️‍🌈'],
    'names and titles': COLLATION_NAMES,
  };
  const pool = Object.values(blocks).flat().filter((c) => [...c].length === 1);
  for (let k = 1; k <= 6; k++) {
    blocks[`texts made by chance ${k}`] = Array.from({ length: 220 }, () => {
      let text = '';
      for (let n = 1 + dice.below(4); n > 0; n--) text += dice.below(3) ? dice.pick([...'abcdeéEnorstzABZ019 -_.,!(']) : dice.pick(pool);
      return text;
    });
  }
  for (const [name, list] of Object.entries(blocks)) for (const text of list) if (!inCollationTable(text)) throw new Error(`collation: ${JSON.stringify(text)} in "${name}" is outside the table`);

  // Each block in order: two texts next to each other, and how they compare on every level. Together that is the
  // whole order of the block, on all three.
  const pairs = [];
  const seen = new Set();
  const pair = (a, b) => { const key = a + '\n' + b; if (a !== b && !seen.has(key)) { seen.add(key); pairs.push({ a, b, expect: signs(a, b) }); } };
  for (const list of Object.values(blocks)) {
    const sorted = [...new Set(list)].sort(levels[2].compare);
    for (let i = 1; i < sorted.length; i++) pair(sorted[i - 1], sorted[i]);
  }
  // Each character against the same thing written another way: taken apart, in capitals, in small letters.
  for (const c of new Set([...pool, ...COLLATION_NAMES])) {
    for (const other of [c.normalize('NFD'), c.normalize('NFKD'), c.normalize('NFKC'), c.toUpperCase(), c.toLowerCase(), c.normalize('NFKD').toLowerCase(), c + c]) if (inCollationTable(other)) pair(c, other);
  }
  for (const a of ['a', 'A', 'á', 'ab', 'a b', 'werk', 'Werk', 'é', 'ß', 'ĳ', 'й', '🏠', '1', '-', ' ', '']) for (const b of COLLATION_NAMES) pair(a, b);

  // Whole lists sorted (a stable sort): the place of every text of `list` in the sorted list.
  const sorts = [];
  for (const name of ['names and titles', 'texts made by chance 1', 'texts made by chance 2', 'ASCII']) {
    const list = blocks[name];
    const order = (c) => list.map((_, i) => i).sort((i, j) => c.compare(list[i], list[j]));
    sorts.push({ name, list, expect: { base: order(levels[0]), accent: order(levels[1]), variant: order(levels[2]) } });
  }
  return { pairs, sorts };
}

// ── public/lists.js → nl.detussenpartij.tick.logic.Lists ────────────────────────────────────────────────────────────
// The names come from COLLATION_NAMES: lists.js compares and sorts them with Intl.Collator (see collation() above).
function lists() {
  const dice = chance(31);
  const NAMES = COLLATION_NAMES;
  const SPACES = ['', '', ' ', '  ', '\t', '\n', '\u00a0', '\u3000', '\ufeff', ' \u2003 '];
  const spaced = (name) => dice.pick(SPACES) + name + dice.pick(SPACES);
  const some = (n, from = NAMES) => Array.from({ length: n }, () => dice.pick(from));

  // normName
  const norm = [null, undefined, '', ' ', '\t\n', '\u00a0', '\ufeff\u3000', '\u200b', 'Inbox', ' Inbox ', 'inbox', 'INBOX', 'Werk', '  Werk', 'Werk\t', 'We rk', '\u00a0Werk\u00a0', '0', ' é ', '🏠', '\u0085x']
    .map((name) => ({ name: name ?? null, expect: normName(name) }));

  // sameName: the examples of test/lists.test.ts, every name against a few others, and against itself with spaces and in capitals.
  const same = [];
  const seen = new Set();
  const isSame = (a, b) => { const key = a + '\n' + b; if (!seen.has(key)) { seen.add(key); same.push({ a, b, expect: sameName(a, b) }); } };
  isSame('werk ', 'Werk'); isSame('Werk', 'Werken'); isSame('Cafe', 'Café');
  const sorted = [...new Set(NAMES)].sort(new Intl.Collator('nl').compare);
  for (let i = 0; i < sorted.length; i++) {
    const name = sorted[i];
    if (i) { isSame(sorted[i - 1], name); isSame(name, sorted[i - 1]); }
    for (const other of [spaced(name), name.toUpperCase(), name.toLowerCase(), name.normalize('NFD'), ' ' + name + '\u00a0', name + ' x', dice.pick(NAMES), 'Inbox', '']) if (inCollationTable(other)) isSame(name, other);
  }
  for (const a of SPACES) for (const b of SPACES) isSame(a, b);

  // findList and pillTarget
  const find = [{ names: ['Inbox', 'Werk'], name: ' werk' }];
  const pill = [];
  const sidebar = ['Inbox', 'Werk', 'Thuis (gedeeld)'];
  for (const [name, view] of [['werk', { list: null }], ['Thuis (gedeeld)', { list: null }], ['Van een ander', { list: null }], ['Werk', { list: 'Werk' }], ['Werk', { list: 'Werk', showDone: true }],
    ['Werk', { list: 'Werk', showTrash: true }], ['Werk', { list: 'Werk', showToday: true }], ['Werk', { list: 'Inbox' }], ['Werk', { list: ' WERK ' }], ['werk', { list: 'Wérk' }], ['Inbox', { list: 'inbox' }], ['', { list: null }]]) {
    pill.push({ name, names: sidebar, view });
  }
  for (let i = 0; i < 260; i++) {
    const names = ['Inbox', ...some(dice.below(7))];
    const from = [...names, ...some(3)];
    const name = dice.pick([dice.pick(from), spaced(dice.pick(from)), dice.pick(from).toUpperCase(), dice.pick(from).toLowerCase()]);
    find.push({ names, name: inCollationTable(name) ? name : 'Werk' });
    const view = { list: dice.pick([null, null, dice.pick(from), spaced(dice.pick(from)), dice.pick(from).toLowerCase()]) };
    for (const flag of ['showDone', 'showTrash', 'showToday']) if (dice.below(7) === 0) view[flag] = dice.below(4) > 0;
    pill.push({ name: dice.pick(from), names, view });
  }
  for (const c of find) c.expect = findList(c.names, c.name) ?? null;
  for (const c of pill) c.expect = pillTarget(c.name, c.names, c.view);

  // mergeLists
  const t = (id, list, extra = {}) => ({ id, list, done: false, parent_id: null, ...extra });
  const shared = { id: 'L1', mine: true, owner: { id: 'u1', name: 'Sam' }, members: [], notify_done: false };
  const merge = [
    { name: 'Inbox first, counts from the tasks, lists with only finished tasks from the server, new lists too',
      server: [{ name: 'Archief', open: 0 }, { name: 'Werk', open: 9 }], tasks: [t('1', 'Werk'), t('2', 'Werk', { parent_id: '1' }), t('3', 'Inbox')], extra: ['Nieuw'] },
    { name: 'Werk and werk from old data are two lists', server: [], tasks: [t('1', 'Werk'), t('2', 'werk')], extra: [] },
    { name: 'shared from the server is kept, like the id', server: [{ name: 'Boodschappen', open: 0, id: 'L1', shared }, { name: 'Werk', open: 0, id: 'L2', shared: null }], tasks: [], extra: [] },
    { name: 'nothing at all', server: [], tasks: [], extra: [] },
    { name: 'the Inbox of the server keeps its id', server: [{ name: 'Inbox', open: 4, id: 'L0' }], tasks: [t('1', 'Inbox', { done: true }), t('2', 'Inbox')], extra: ['Inbox'] },
    { name: 'inbox in small letters is a list of its own', server: [], tasks: [t('1', 'inbox'), t('2', ' Inbox'), t('3', 'Inbox')], extra: ['INBOX'] },
    { name: 'the same name twice from the server: the last id', server: [{ name: 'Werk', open: 0, id: 'L1' }, { name: 'Werk', open: 0, id: 'L2', shared }, { name: 'Werk', open: 0, id: '' }], tasks: [], extra: ['Werk'] },
    { name: 'done as the API writes it: 0 and 1', server: [], tasks: [t('1', 'Werk', { done: 0 }), t('2', 'Werk', { done: 1 }), t('3', 'Thuis', { done: 1 })], extra: [] },
  ];
  for (let i = 0; i < 220; i++) {
    const names = some(2 + dice.below(8));
    merge.push({
      server: some(dice.below(6), names).map((name, k) => ({ name, open: dice.below(9), ...(dice.below(3) ? { id: `L${k}` } : {}), ...(dice.below(4) === 0 ? { shared: dice.pick([shared, null, { id: `S${k}`, mine: false }]) } : {}) })),
      tasks: Array.from({ length: dice.below(14) }, (_, k) => t(`t${k}`, dice.pick([...names, 'Inbox']), { done: dice.below(3) === 0 })),
      extra: some(dice.below(3), names),
    });
  }
  for (const c of merge) c.expect = mergeLists(c.server, c.tasks, c.extra);

  // applyListOp
  const ops = [
    { name: 'renaming touches only exactly that list', tasks: [t('1', 'Wekr'), t('2', 'wekr')], op: { type: 'list-rename', from: 'Wekr', to: 'Werk' } },
    { name: 'deleting: to the Inbox', tasks: [t('1', 'Thuis'), t('2', 'Thuis', { parent_id: '1' }), t('3', 'Werk')], op: { type: 'list-delete', name: 'Thuis', tasks: 'inbox' } },
    { name: 'deleting: gone, subtasks too', tasks: [t('1', 'Thuis'), t('2', 'Thuis', { parent_id: '1' }), t('3', 'Werk')], op: { type: 'list-delete', name: 'Thuis', tasks: 'delete' } },
    { name: 'a subtask in another list goes with its task, the subtask of that one stays',
      tasks: [t('1', 'Thuis'), t('2', 'Werk', { parent_id: '1' }), t('3', 'Werk', { parent_id: '2' }), t('4', 'Werk')], op: { type: 'list-delete', name: 'Thuis', tasks: 'delete' } },
    { name: 'a create in the old list before the renaming ends in the new list', tasks: [t('1', 'Wekr')], op: { type: 'list-rename', from: 'Wekr', to: 'Werk' } },
    { name: 'no tasks', tasks: [], op: { type: 'list-delete', name: 'Thuis', tasks: 'delete' } },
  ];
  for (let i = 0; i < 200; i++) {
    const names = ['Inbox', ...some(1 + dice.below(4))];
    const tasks = Array.from({ length: dice.below(12) }, (_, k) => t(`t${k}`, dice.pick(names), { parent_id: k && dice.below(3) === 0 ? `t${dice.below(k)}` : null }));
    const name = dice.pick([...names, dice.pick(names).toLowerCase(), 'Nergens']);
    ops.push({ tasks, op: dice.pick([{ type: 'list-rename', from: name, to: dice.pick([...names, 'Nieuw']) }, { type: 'list-delete', name, tasks: 'inbox' }, { type: 'list-delete', name, tasks: 'delete' }]) });
  }
  for (const c of ops) c.expect = applyListOp(c.tasks, c.op);

  // listColor: for every list of the sidebar, and for a name that is not in it.
  const colors = [];
  const color = (names) => colors.push({ names, expect: Object.fromEntries([...new Set([...names, 'Los', ' inbox ', 'Inbox ', ''])].map((name) => [name, listColor(name, names)])) });
  color([]); color(['Inbox']); color(['Inbox', 'Werk']); color(['Werk', 'werk', 'WERK', ' Werk ']); color(['Werk', 'Werk', 'Thuis', 'Werk']);
  color(['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n']); color(Array.from({ length: 40 }, (_, i) => `Lijst ${i + 1}`));
  color(['ΟΔΟΣ', 'οδος', 'İstanbul', 'istanbul', 'I', 'ı', 'ǅ', 'Straße', 'STRASSE', '🏠 Huis', '👨‍👩‍👧 Gezin', 'Ĳsland']);
  color(NAMES.slice(0, 13)); color(NAMES.slice(0, 14)); color(NAMES.slice(0, 15)); color(NAMES.slice(0, 29)); color(NAMES);
  for (let i = 0; i < 160; i++) color(some(dice.below(20)).map((name) => (dice.below(9) ? name : spaced(name))));

  return { norm, same, find, pill, merge, ops, colors };
}

// ── Shared by badge(), review() and calendar() ──────────────────────────────────────────────────────────────────────

/** Time zones with every kind of offset: whole and half hours, three quarters, east of the date line. */
const TASK_ZONES = [AMS, 'UTC', 'America/New_York', 'Asia/Kolkata', 'Pacific/Kiritimati', 'Pacific/Chatham', 'America/St_Johns'];

/** Moments to look from: around midnight here and there, and the nights the clock changes in Amsterdam and New York. */
const TASK_NOWS = ['2026-10-21T10:00:00Z', '2026-10-21T22:30:00Z', '2026-10-20T21:59:59.999Z', '2026-10-20T22:00:00Z', '2026-03-28T23:30:00Z', '2026-03-29T00:59:59.999Z', '2026-03-29T01:00:00Z', '2026-03-29T12:00:00Z',
  '2026-10-24T23:30:00Z', '2026-10-25T00:30:00Z', '2026-10-25T01:30:00Z', '2026-10-25T23:00:00Z', '2026-03-08T06:59:59Z', '2026-03-08T07:00:00Z', '2026-11-01T05:30:00Z', '2026-11-01T06:30:00Z', '2026-01-01T00:00:00Z',
  '2025-12-31T23:59:59Z', '2024-02-29T12:00:00Z', '2026-06-15T13:45:00Z'];

// ── public/badge.js → nl.detussenpartij.tick.logic.Badge ────────────────────────────────────────────────────────────
// dueCount, dueTasks, badgeLabel and faviconSvg. Drawing the number (startBadge, updateBadge, setBadgeOff, badgeOff) is the page's.
function badge() {
  const dice = chance(404);
  const t = (id, remind_at, extra = {}) => ({ id, remind_at, done: 0, parent_id: null, ...extra });
  const due = [
    { name: 'today and overdue count, tomorrow and no date do not', zone: AMS, now: '2026-10-21T10:00:00Z',
      tasks: [t('te laat', '2026-10-19T08:00:00Z'), t('vanochtend', '2026-10-21T06:00:00Z'), t('vanavond', '2026-10-21T20:00:00Z'), t('morgen', '2026-10-22T07:00:00Z'), t('zonder', null)] },
    { name: 'the day follows the time zone: 23:30 UTC is tomorrow in Amsterdam', zone: AMS, now: '2026-10-21T10:00:00Z', tasks: [t('laat', '2026-10-21T22:30:00Z')] },
    { name: 'the day follows the time zone: the same task in UTC', zone: 'UTC', now: '2026-10-21T10:00:00Z', tasks: [t('laat', '2026-10-21T22:30:00Z')] },
    { name: 'last night in Amsterdam is overdue', zone: AMS, now: '2026-10-21T10:00:00Z', tasks: [t('gisteravond', '2026-10-20T21:30:00Z')] },
    { name: 'subtasks, finished and deleted tasks do not count', zone: AMS, now: '2026-10-21T10:00:00Z',
      tasks: [t('sub', '2026-10-21T06:00:00Z', { parent_id: 'x' }), t('af', '2026-10-21T06:00:00Z', { done: 1 }), t('weg', '2026-10-21T06:00:00Z', { deleted_at: '2026-10-21T07:00:00Z' })] },
    { name: 'a task that waits for a place after its time counts, but is not overdue', zone: AMS, now: '2026-10-21T10:00:00Z',
      tasks: [t('wacht', '2026-10-19T08:00:00Z', { cond_wait: true }), t('wacht niet', '2026-10-19T09:00:00Z', { cond_wait: false }), t('wacht vandaag', '2026-10-21T08:00:00Z', { cond_wait: true })] },
    { name: 'the same moment keeps the given order', zone: AMS, now: '2026-10-21T10:00:00Z',
      tasks: [t('b', '2026-10-21T12:00:00Z'), t('a', '2026-10-21T12:00:00Z'), t('eerst', '2026-10-21T11:59:59Z'), t('c', '2026-10-21T12:00:00.000Z')] },
    { name: 'no tasks', zone: AMS, now: '2026-10-21T10:00:00Z', tasks: [] },
  ];
  for (const zone of TASK_ZONES) {
    for (const now of TASK_NOWS) {
      const nowMs = Date.parse(now);
      const [start, end] = inZone(zone, () => { const p = zonedParts(nowMs); return [startOfDay(p.y, p.m, p.d), startOfDay(p.y, p.m, p.d + 1)]; });
      // Around the edges of today, around now, and days away.
      const moments = [start - 1, start, start + 1, end - 1, end, end + 1, nowMs - 1, nowMs, nowMs + 1, start - DAY, end + DAY, start - 30 * DAY];
      for (let k = 0; k < 2; k++) {
        const tasks = Array.from({ length: 9 }, (_, i) => {
          const at = dice.below(3) ? dice.pick(moments) : nowMs + (dice.below(96) - 48) * HOUR + dice.below(60) * 60_000;
          return t(`t${i}`, dice.below(9) ? iso(at) : null, {
            ...(dice.below(7) === 0 ? { done: dice.pick([1, true]) } : dice.below(5) === 0 ? { done: false } : {}),
            ...(dice.below(9) === 0 ? { parent_id: 'p1' } : {}),
            ...(dice.below(9) === 0 ? { deleted_at: iso(nowMs - HOUR) } : dice.below(6) === 0 ? { deleted_at: null } : {}),
            ...(dice.below(4) === 0 ? { cond_wait: dice.below(3) > 0 } : {}),
          });
        });
        due.push({ zone, now, tasks });
      }
    }
  }
  for (const c of due) {
    const nowMs = Date.parse(c.now);
    c.expect = inZone(c.zone, () => { const d = dueTasks(c.tasks, nowMs); return { ...dueCount(c.tasks, nowMs), tasks: d.tasks.map((x) => x.id), today: iso(d.today) }; });
  }

  const labels = [-5, -1, 0, 1, 2, 9, 10, 11, 42, 98, 99, 100, 101, 140, 999, 1000, 123456].flatMap((n) => [false, true].map((late) => ({ n, late, expect: { label: badgeLabel(n), svg: faviconSvg(n, late) } })));
  return { offKey: BADGE_OFF_KEY, due, labels };
}

// ── public/review.js → nl.detussenpartij.tick.logic.Review ──────────────────────────────────────────────────────────
function review() {
  const dice = chance(2611);
  const NOW = Date.parse('2026-11-03T12:00:00Z');
  const P = { on: true, newDays: 14, seenDays: 30 };
  let n = 0;
  const t = (o = {}) => ({ id: `t${++n}`, list: 'Werk', parent_id: null, done: false, pinned: false, repeat: null, remind_at: null, created_at: iso(NOW - 100 * DAY), reviewed_at: null, position: 5_000_000, ...o });

  const prefs = [{}, { tickmanager: false }, { tickmanager: true }, { tickmanager: null }, { reviewNewDays: 7, reviewSeenDays: 60 }, { reviewNewDays: 0, reviewSeenDays: 0 }, { reviewNewDays: null, reviewSeenDays: 1 },
    { tickmanager: false, reviewNewDays: 3 }, { reviewSeenDays: 365 }].map((config) => ({ config, expect: reviewPrefsOf(config) }));

  // isStale, staleTasks and staleDays: the examples of test/review.test.ts, then tasks around every limit.
  const stale = [
    { name: 'never looked at: old from exactly 14 days', tasks: [t({ created_at: iso(NOW - 14 * DAY) }), t({ created_at: iso(NOW - 14 * DAY + 1) })] },
    { name: 'looked at: old from exactly 30 days, also when it was made long ago', tasks: [t({ reviewed_at: iso(NOW - 30 * DAY) }), t({ reviewed_at: iso(NOW - 29 * DAY) })] },
    { name: 'other limits follow the settings', prefs: { on: true, newDays: 3, seenDays: 3 }, tasks: [t({ created_at: iso(NOW - 3 * DAY) }), t({ reviewed_at: iso(NOW - 3 * DAY) })] },
    { name: 'these never count', skipped: ['Thuis'],
      tasks: [t({ pinned: true }), t({ repeat: { rule: 'FREQ=DAILY' } }), t({ remind_at: iso(NOW + 60_000) }), t({ parent_id: 'x' }), t({ done: true }), t({ list: 'Thuis' }), t({ list: 'thuis' })] },
    { name: 'a reminder that has passed counts', tasks: [t({ remind_at: iso(NOW - 60_000) }), t({ remind_at: iso(NOW) }), t({ remind_at: iso(NOW + 1) })] },
    { name: 'a shared list: looked at by someone else counts too', tasks: [t({ share: { with: 'x' }, reviewed_at: iso(NOW - 2 * DAY) })] },
    { name: 'oldest first, by id at the same moment, what is not old drops out',
      tasks: [t({ id: 'e', created_at: iso(NOW - 50 * DAY) }), t({ id: 'a', created_at: iso(NOW - 50 * DAY) }), t({ id: 'd', created_at: iso(NOW - DAY) }),
        t({ id: 'c', created_at: iso(NOW - 99 * DAY), reviewed_at: iso(NOW - 40 * DAY) }), t({ id: 'b', created_at: iso(NOW - 90 * DAY) })] },
    { name: 'days are rounded down, also for a task from the future', tasks: [t({ created_at: iso(NOW - 20.9 * DAY) }), t({ reviewed_at: iso(NOW - 3 * DAY) }), t({ created_at: iso(NOW + 1) }), t({ created_at: iso(NOW + 3 * DAY) })] },
    { name: 'the id decides in the order of its characters', tasks: ['b', 'B', 'a10', 'a9', 'é', 'z', '🏠', '\uffee', ''].map((id) => t({ id })) },
    { name: 'the Tickmanager off changes nothing here', prefs: { on: false, newDays: 14, seenDays: 30 }, tasks: [t(), t({ created_at: iso(NOW - DAY) })] },
    { name: 'no tasks', tasks: [] },
  ];
  for (let i = 0; i < 150; i++) {
    const now = NOW + dice.below(400) * DAY + dice.below(DAY);
    const p = { on: true, newDays: dice.pick([14, 14, 7, 1, 0, 30, 90]), seenDays: dice.pick([30, 30, 14, 1, 0, 60, 365]) };
    const edge = (days) => now - days * DAY + dice.pick([-1, 0, 0, 1, 1000, -1000, dice.below(DAY) - DAY / 2]);
    const lists = ['Werk', 'Thuis', 'Inbox', 'werk'];
    const tasks = Array.from({ length: 8 }, (_, k) => {
      const seen = dice.below(3) === 0;
      return t({
        id: dice.below(12) ? `t${k}` : dice.pick(['A', 'a', 'Z', 'é']),
        list: dice.pick(lists),
        created_at: iso(seen ? now - (p.newDays + 5 + dice.below(300)) * DAY : dice.below(4) ? edge(p.newDays) : now - dice.below(120) * DAY),
        reviewed_at: seen ? iso(dice.below(4) ? edge(p.seenDays) : now - dice.below(120) * DAY) : null,
        ...(dice.below(10) === 0 ? { done: dice.pick([true, 1]) } : {}),
        ...(dice.below(12) === 0 ? { parent_id: 'p' } : {}),
        ...(dice.below(12) === 0 ? { pinned: dice.pick([true, 1]) } : {}),
        ...(dice.below(12) === 0 ? { repeat: { rule: 'FREQ=WEEKLY' } } : {}),
        ...(dice.below(5) === 0 ? { remind_at: iso(now + dice.pick([-DAY, -1, 0, 1, DAY])) } : {}),
      });
    });
    stale.push({ now: iso(now), prefs: p, skipped: dice.below(3) === 0 ? [dice.pick(lists)] : [], tasks });
  }
  for (const c of stale) {
    c.now ??= iso(NOW); c.prefs ??= P; c.skipped ??= [];
    const now = Date.parse(c.now), skipped = new Set(c.skipped);
    c.expect = { order: staleTasks(c.tasks, c.prefs, skipped, now).map((x) => x.id), stale: c.tasks.map((x) => isStale(x, c.prefs, skipped, now)), days: c.tasks.map((x) => staleDays(x, now)) };
  }

  // topOf
  const me = t({ id: 'me', position: 9_000_000 });
  const top = [
    { name: 'the lowest position of the others minus a million', task: me, tasks: [t({ position: 5_000_000 }), t({ position: 7_000_000 }), me] },
    { name: 'pinned tasks, other lists, subtasks and finished tasks do not count', task: me,
      tasks: [t({ position: 1_000_000, pinned: true }), t({ position: 2_000_000, list: 'Thuis' }), t({ position: 2_000_000, parent_id: 'x' }), t({ position: 2_000_000, done: true }), t({ position: 6_000_000 }), me] },
    { name: 'only a pinned one: its own position', task: me, tasks: [t({ position: 1_000_000, pinned: true }), me] },
    { name: 'no others: its own position', task: me, tasks: [me] },
    { name: 'already at the top: its own position', task: me, tasks: [t({ position: 9_500_000 }), me] },
    { name: 'shares the top with another: it moves up', task: me, tasks: [t({ position: 9_000_000 }), me] },
    { name: 'not in the list of tasks itself', task: me, tasks: [t({ position: 3.5 })] },
    { name: 'positions below zero and with a fraction', task: t({ id: 'x', position: 0.25 }), tasks: [t({ position: -2_500_000.5 }), t({ position: 0.125 })] },
  ];
  for (let i = 0; i < 140; i++) {
    const tasks = Array.from({ length: dice.below(8) }, (_, k) => t({
      id: `o${k}`, list: dice.pick(['Werk', 'Werk', 'Thuis']), position: dice.pick([dice.below(20) * 1_000_000, dice.below(2000) / 8 - 100, -dice.below(5) * 1_000_000]),
      ...(dice.below(6) === 0 ? { done: true } : {}), ...(dice.below(6) === 0 ? { pinned: true } : {}), ...(dice.below(8) === 0 ? { parent_id: 'p' } : {}),
    }));
    const own = dice.below(4) && tasks.length ? dice.pick(tasks) : t({ id: 'me', position: dice.below(20) * 1_000_000 });
    top.push({ task: own, tasks: dice.below(2) ? [...tasks, own] : tasks });
  }
  for (const c of top) c.expect = topOf(c.task, c.tasks);

  // nextIndex
  const next = [
    { ids: ['a', 'b', 'c'], from: 1, open: ['a', 'c'] }, { ids: ['a', 'b', 'c'], from: 3, open: ['a', 'c'] }, { ids: ['a', 'b', 'c'], from: 0, open: [] },
    { ids: ['a', 'b', 'c'], from: -2, open: ['b'] }, { ids: ['a', 'b', 'c'], from: -1, open: [] }, { ids: ['a', 'b', 'c'], from: 7, open: ['a'] }, { ids: [], from: 0, open: ['a'] }, { ids: [], from: 2, open: [] },
  ];
  for (let i = 0; i < 150; i++) {
    const ids = Array.from({ length: dice.below(7) }, (_, k) => `t${k}`);
    next.push({ ids, from: dice.below(ids.length + 4) - 1, open: ids.filter(() => dice.below(3) === 0) });
  }
  for (const c of next) c.expect = nextIndex(c.ids, c.from, new Set(c.open));

  return { day: REVIEW_DAY, prefs, stale, top, next };
}

// ── public/clock.js → nl.detussenpartij.tick.logic.MinuteClock ──────────────────────────────────────────────────────
// msToNextMinute and createClock. The clock of the app (clock, startClock, onMinute) is the page's: it listens to the
// tab becoming visible.

/**
 * Runs a clock with time and timer in our own hand, step by step, and tells after every step who was called (with what),
 * how many listeners failed and when the timer is due. The steps:
 *   start, stop, check
 *   advance ms   time goes on; the timer runs when its moment has come, or at once when that has passed (as in a browser)
 *   sleep ms     time goes on (or back) without the timer running: the computer slept, or the clock was set
 *   on id        subscribes listener `id` (the same one when it was there before); it can fail (`throws`), unsubscribe
 *                another one while it is called (`drops`) or subscribe a new one once (`adds`)
 *   off id       unsubscribes with what `on` gave back
 *   zone zone    the time zone setting changes
 */
function runClock({ zone, start, steps }) {
  let t = Date.parse(start);
  let pending = null;
  let events = [];
  let errors = 0;
  const fns = new Map();
  const offs = new Map();
  return inZone(zone, () => {
    const c = createClock({ now: () => t, setTimer: (fn, ms) => { pending = { fn, at: t + ms }; return 1; }, clearTimer: () => { pending = null; } });
    const subscribe = (s) => {
      const fn = fns.get(s.id) ?? ((info) => {
        events.push([s.id, iso(info.now), info.newDay]);
        if (s.drops) offs.get(s.drops)?.();
        if (s.adds && !offs.has(s.adds)) subscribe({ id: s.adds });
        if (s.throws) throw new Error('broken');
      });
      fns.set(s.id, fn);
      offs.set(s.id, c.onMinute(fn));
    };
    const consoleError = console.error;
    console.error = () => { errors++; };
    try {
      return steps.map((s) => {
        events = [];
        errors = 0;
        if (s.do === 'start') c.start();
        else if (s.do === 'stop') c.stop();
        else if (s.do === 'check') c.check();
        else if (s.do === 'advance') {
          const end = t + s.ms;
          while (pending && pending.at <= end) { const p = pending; pending = null; t = Math.max(t, p.at); p.fn(); } // a timer that is overdue after a sleep runs now
          t = end;
        } else if (s.do === 'sleep') t += s.ms;
        else if (s.do === 'on') subscribe(s);
        else if (s.do === 'off') offs.get(s.id)?.();
        else if (s.do === 'zone') setTimeZone(s.zone);
        else throw new Error(`unknown step ${s.do}`);
        return { events, errors, timerAt: pending ? iso(pending.at) : null };
      });
    } finally { console.error = consoleError; }
  });
}

function clock() {
  const dice = chance(6500);
  const MIN = 60_000;
  const on = (id, extra = {}) => ({ do: 'on', id, ...extra });
  const off = (id) => ({ do: 'off', id });
  const advance = (ms) => ({ do: 'advance', ms });
  const sleep = (ms) => ({ do: 'sleep', ms });
  const START = { do: 'start' }, STOP = { do: 'stop' }, CHECK = { do: 'check' };

  const next = [Date.parse('2026-12-15T13:50:00Z'), Date.parse('2026-12-15T13:50:45Z'), 0, 1, 59_999, 60_000, 60_001, 119_950, -1, -59_999, -60_000, -60_001, -90_000, 1_800_000_000_000, 1_800_000_030_500, 253_402_300_799_999]
    .map((ms) => ({ ms, expect: msToNextMinute(ms) }));

  const runs = [
    { name: 'ticks on every whole minute, not in between', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), START, advance(20_000), advance(15_000), advance(3 * MIN)] },
    { name: 'after midnight in Amsterdam: a new day', zone: AMS, start: '2026-12-15T22:58:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'after sleeping: up to date at once on coming back, the day too', zone: AMS, start: '2026-12-15T13:50:00Z', steps: [on('a'), START, sleep(20 * 60 * MIN), CHECK, CHECK] },
    { name: 'unsubscribing works, and a listener that fails does not stop the others', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), on('b', { throws: true }), on('c'), START, advance(MIN), off('a'), advance(MIN)] },
    { name: 'never started: nothing ticks, until a check starts it', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), advance(5 * MIN), CHECK, advance(2 * MIN)] },
    { name: 'stopped: nothing ticks, until a check starts it again', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), START, advance(MIN), STOP, advance(3 * MIN), STOP, CHECK, advance(MIN)] },
    { name: 'started twice: one timer', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), START, advance(10_000), START, advance(MIN)] },
    { name: 'starts on a whole minute; the timer runs just past the minute', zone: AMS, start: '2026-12-15T13:50:00Z', steps: [on('a'), START, advance(MIN), advance(49), advance(1), advance(59_999), advance(1)] },
    { name: 'starts just before the minute', zone: AMS, start: '2026-12-15T13:50:59.960Z', steps: [on('a'), START, advance(89), advance(1), advance(MIN)] },
    { name: 'a check within the same minute does nothing, in the next minute it ticks', zone: AMS, start: '2026-12-15T13:50:10Z', steps: [on('a'), START, sleep(40_000), CHECK, sleep(10_000), CHECK, advance(MIN)] },
    { name: 'no listeners', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [START, advance(2 * MIN), on('a'), advance(MIN)] },
    { name: 'the same listener twice is called once and is gone after one unsubscribe', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), on('b'), on('a'), START, advance(MIN), off('a'), advance(MIN)] },
    { name: 'unsubscribed and subscribed again: at the back', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), on('b'), off('a'), on('a'), START, advance(MIN), off('b'), off('b'), advance(MIN)] },
    { name: 'who is unsubscribed during the tick is still called this time', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a', { drops: 'b' }), on('b'), on('c'), START, advance(MIN), advance(MIN)] },
    { name: 'who subscribes during the tick is called from the next one', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a', { adds: 'new' }), on('b', { throws: true, drops: 'b' }), START, advance(MIN), advance(MIN), advance(MIN)] },
    { name: 'the clock goes forward in Amsterdam: no new day', zone: AMS, start: '2026-03-29T00:58:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'the clock goes back in Amsterdam: no new day', zone: AMS, start: '2026-10-25T00:58:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'midnight on the night the clock goes forward', zone: AMS, start: '2026-03-28T22:59:30Z', steps: [on('a'), START, advance(2 * MIN)] },
    { name: 'midnight in Kolkata', zone: 'Asia/Kolkata', start: '2026-12-15T18:28:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'midnight on Kiritimati', zone: 'Pacific/Kiritimati', start: '2026-12-15T09:58:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'midnight on the Chatham Islands', zone: 'Pacific/Chatham', start: '2026-12-15T10:13:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'midnight in St. John\'s', zone: 'America/St_Johns', start: '2026-12-15T03:28:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'midnight in UTC is not midnight in New York', zone: 'America/New_York', start: '2026-12-15T23:58:30Z', steps: [on('a'), START, advance(3 * MIN)] },
    { name: 'the time zone setting changes: a new day when the date is another one there', zone: AMS, start: '2026-12-15T13:50:30Z',
      steps: [on('a'), START, advance(MIN), { do: 'zone', zone: 'Pacific/Kiritimati' }, advance(MIN), advance(MIN), { do: 'zone', zone: 'America/New_York' }, advance(MIN), { do: 'zone', zone: 'UTC' }, advance(MIN)] },
    { name: 'the clock of the device is set back', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), START, advance(MIN), sleep(-26 * 60 * MIN), CHECK, advance(MIN), sleep(-30_000), CHECK, sleep(-MIN), advance(3 * MIN)] },
    { name: 'days later', zone: AMS, start: '2026-12-15T13:50:30Z', steps: [on('a'), START, sleep(9 * 24 * 60 * MIN), advance(MIN), sleep(1), CHECK] },
    { name: 'before 1970 the timer skips a minute', zone: 'UTC', start: '1969-12-31T23:57:30Z', steps: [on('a'), START, advance(MIN), advance(MIN), advance(MIN), advance(MIN)] },
  ];
  // Runs put together by chance.
  const ids = ['a', 'b', 'c', 'd'];
  for (let i = 0; i < 160; i++) {
    const zone = dice.pick(TASK_ZONES);
    const base = dice.pick(TASK_NOWS.map((x) => Date.parse(x)));
    // Often close to midnight there, so that days change.
    const start = dice.below(2) ? inZone(zone, () => { const p = zonedParts(base); return startOfDay(p.y, p.m, p.d + 1); }) - dice.below(4 * MIN) : base + dice.below(MIN);
    const steps = [on('a'), ...(dice.below(4) ? [START] : [])];
    for (let k = dice.below(10) + 4; k > 0; k--) {
      const r = dice.below(20);
      if (r < 8) steps.push(advance(dice.pick([1, 49, 50, 51, 10_000, 30_000, 59_950, MIN, MIN + 50, 2 * MIN, 5 * MIN, dice.below(3 * MIN)])));
      else if (r < 11) steps.push(sleep(dice.pick([1000, 59_000, MIN, 90_000, 61 * MIN, 8 * 60 * MIN, 25 * 60 * MIN, -MIN, -30_000, dice.below(4 * 60 * MIN)])));
      else if (r < 13) steps.push(CHECK);
      else if (r < 14) steps.push(STOP);
      else if (r < 15) steps.push(START);
      else if (r < 18) steps.push(on(dice.pick(ids), dice.below(4) ? {} : dice.pick([{ throws: true }, { drops: dice.pick(ids) }, { adds: 'new' }, { throws: true, drops: dice.pick(ids) }])));
      else if (r < 19) steps.push(off(dice.pick(ids)));
      else steps.push({ do: 'zone', zone: dice.pick(TASK_ZONES) });
    }
    runs.push({ zone, start: iso(start), steps });
  }
  for (const c of runs) c.expect = runClock(c);
  return { next, runs };
}

// ── public/calendar.js → nl.detussenpartij.tick.logic.TaskCalendar ──────────────────────────────────────────────────
// dayKey, startOfDay (WallClock.startOfDay), quickDays, pickerDefault, monthGrid, parseTime and taskMoments here;
// tasksByDay and agenda in agenda() below (their own file, to keep both small).

/** A task as the calendar reads it. */
const calTask = (id, remind_at, extra = {}) => ({ id, title: id, remind_at, done: 0, ...extra });

/** Zones for the calendar: clock changes at night and at midnight (São Paulo, until 2018), half and quarter hours. */
const CAL_ZONES = [AMS, 'America/New_York', 'Asia/Kolkata', 'Pacific/Chatham', 'America/Sao_Paulo', 'UTC'];

function calendar() {
  const dice = chance(1582);
  const ymd = (text) => { const [y, m, d] = text.split('-').map(Number); return { y, m, d }; };

  // dayKey
  const keys = [];
  for (const zone of TASK_ZONES) for (const now of [...TASK_NOWS, '2026-10-19T23:30:00Z', '1969-12-31T23:59:59.999Z', '1970-01-01T00:00:00Z']) keys.push({ zone, at: now, expect: inZone(zone, () => dayKey(Date.parse(now))) });
  // The year is written as it is, not filled up to four digits. (Not the years 0-99: zonedParts reads them as 1900-1999, WallClock does not.)
  for (const now of ['0999-12-31T12:00:00Z', '0100-06-15T12:00:00Z', '1000-01-01T00:00:00Z', '9999-12-31T23:59:59Z']) keys.push({ zone: 'UTC', at: now, expect: inZone('UTC', () => dayKey(Date.parse(now))) });

  // startOfDay; the day may run outside the month.
  const starts = [];
  for (const zone of [...TASK_ZONES, 'America/Sao_Paulo', 'Pacific/Apia', 'Australia/Lord_Howe']) inZone(zone, () => {
    const days = [[2026, 10, 25], [2026, 10, 26], [2026, 3, 29], [2026, 3, 30], [2026, 10, 0], [2026, 10, 32], [2026, 1, -1], [2026, 12, 60], [2024, 2, 29], [2025, 2, 29], [2024, 1, 366], [2018, 11, 4], [2018, 11, 5], [2019, 2, 17],
      [2011, 12, 30], [2011, 12, 31], [2021, 3, 14], [2021, 11, 7], [2021, 4, 4], [2021, 10, 3], [1970, 1, 1], [1969, 12, 31]];
    for (const [y, m, d] of days) starts.push({ zone, y, m, d, expect: iso(startOfDay(y, m, d)) });
  });

  // quickDays
  const quick = [];
  const someDays = [...Array.from({ length: 15 }, (_, i) => `2026-${i < 13 ? 10 : 11}-${pad(i < 13 ? 19 + i : i - 12)}`), '2026-12-31', '2027-01-01', '2024-02-28', '2024-02-29', '2025-02-28', '1999-12-31', '2000-02-29', '2028-12-25'];
  for (const day of someDays) for (const week of ['mon', 'sun']) quick.push({ day, week, expect: quickDays(ymd(day), week) });

  // pickerDefault
  const picker = [];
  for (const day of ['2026-10-21', '2026-12-31', '2024-02-28', '2024-02-29', '2025-02-28', '2026-10-31']) {
    for (const h of [0, 1, 8, 9, 12, 14, 21, 22, 23]) {
      for (const def of h === 23 ? ['09:00', '08:30', '00:00', '23:59', '12:05'] : ['09:00', '23:59']) {
        const [dh, dmi] = def.split(':').map(Number);
        picker.push({ now: `${day}T${pad(h)}:${pad(dice.below(60))}`, def, expect: pickerDefault({ ...ymd(day), h }, { h: dh, mi: dmi }) });
      }
    }
  }

  // monthGrid: every cell as "key/weekday/in the month", weekday 0 = Monday.
  const grids = [];
  const months = [];
  for (let year = 2024; year <= 2028; year++) for (let month = 1; month <= 12; month++) months.push([year, month]);
  months.push([2015, 2], [2021, 2], [2026, 2], [2027, 2], [1900, 2], [2000, 2], [1999, 12], [2000, 1], [1970, 1], [2100, 2], [2038, 1]);
  for (const [year, month] of months) {
    for (const week of ['mon', 'sun']) {
      const weeks = monthGrid(year, month, week);
      for (const c of weeks.flat()) if (c.key !== `${c.y}-${pad(c.m)}-${pad(c.d)}`) throw new Error(`monthGrid: ${c.key} is not ${c.y}-${c.m}-${c.d}`);
      grids.push({ year, month, week, expect: weeks.map((w) => w.map((c) => `${c.key}/${c.wd}/${c.inMonth ? 1 : 0}`)) });
    }
  }

  // parseTime
  const texts = new Set(['7', '07', '715', '7.15', '7:15', '1915', '19:15', ' 23:59 ', '0', '', '24', '2400', '760', '7:5:1', 'acht', '12345',
    '１９:１５', '１９１５', '٧', '७:१५', ' 7 ', '\ufeff7', '7\u2028', '\u00a07:15\u3000', '7 :15', '7: 15', '7 15', '7  15', '.715', '715.', ':7', '7:', '7.', ':', '.', ' ', '+7', '-7', '7e1', '0x10', '1 2 3', '12 34', '1234 ', '00000',
    '0000', '000', '00', '2359', '2360', '2459', '0959', '959', '60', '59', '23', '1:5', '7:5', '9:5', '2:3', '0:05', '0:5', '00:5', '1.5', '2 3', 'null', 'undefined', 'NaN', '7\n15', '7\r\n15', '7\t15', '19h15', '19u15', '7pm',
    'half 8', '7:15 uur', '19:15:00', '19.15.00', '7,15', '7;15', '7·15', '7：15', '7\u200b15', '7\u180e15', '7\u008515', '7\u001c15', '\u001c7', '７', '7²', '1²3', 'Ⅶ']);
  for (const h of [0, 1, 7, 10, 19, 23, 24]) {
    for (const m of [0, 5, 15, 59, 60]) {
      for (const sep of ['', ':', '.', ' ', '\t', '\u00a0', '\u2009', '-', '::', ': ']) for (const text of [`${h}${sep}${m}`, `${h}${sep}${pad(m)}`, `${pad(h)}${sep}${pad(m)}`]) texts.add(text);
    }
  }
  const times = [...texts].map((text) => ({ text, expect: parseTime(text) }));

  // taskMoments
  const moments = [];
  const moment = (zone, task, from, to, name) => moments.push({ ...(name ? { name } : {}), zone, task, from: iso(from), to: iso(to), expect: inZone(zone, () => taskMoments(task, from, to).map(iso)) });
  inZone(AMS, () => {
    const from = startOfDay(2026, 10, 1), to = startOfDay(2026, 11, 1);
    const sundays = { rule: 'FREQ=WEEKLY;BYDAY=SU', start: '2026-10-04T08:00:00Z', at: '2026-10-11T08:00:00Z' };
    moment(AMS, calTask('a', null), from, to, 'no date');
    moment(AMS, calTask('b', '2026-10-05T08:00:00Z', { done: 1 }), from, to, 'finished');
    moment(AMS, calTask('c', '2026-10-05T08:00:00Z', { deleted_at: 'x' }), from, to, 'deleted');
    moment(AMS, calTask('d', 'geen datum'), from, to, 'a date that cannot be read');
    moment(AMS, calTask('e', '2026-10-05T08:00:00Z'), from, to, 'one time');
    moment(AMS, calTask('f', iso(from)), from, to, 'on the first moment');
    moment(AMS, calTask('g', iso(to)), from, to, 'on the end: outside');
    moment(AMS, calTask('h', iso(from - 1)), from, to, 'just before');
    moment(AMS, calTask('r', '2026-10-11T08:00:00Z', { repeat: sundays }), from, to, 'every Sunday from the time it is at, not earlier');
    moment(AMS, calTask('w', '2026-10-14T08:00:00Z', { repeat: sundays }), from, to, 'moved to Wednesday: that day, then the Sundays after the time of the rhythm');
    moment(AMS, calTask('v', '2026-10-08T08:00:00Z', { repeat: sundays }), from, to, 'moved earlier: that day, then the Sunday after the time of the rhythm');
    moment(AMS, calTask('s', '2026-10-11T10:00:00Z', { repeat: sundays }), from, to, 'snoozed on the same day: the new time, not the old one too');
    const five = { rule: 'FREQ=MINUTELY;INTERVAL=5', start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' };
    moment(AMS, calTask('m', '2026-10-05T08:00:00Z', { repeat: five }), Date.parse('2026-10-05T00:00:00Z'), Date.parse('2026-10-07T22:00:00Z'), 'per minute: once a day (the first), not hundreds');
    moment(AMS, calTask('h', '2026-10-05T08:00:00Z', { repeat: { ...five, rule: 'FREQ=HOURLY;UNTIL=20261006' } }), from, to, 'per hour with an end');
    moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { ...five, rule: 'ONZIN' } }), from, to, 'a rule that is not one: the one time');
    moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { ...five, rule: '' } }), from, to, 'an empty rule');
    moment(AMS, calTask('x', '2026-12-05T08:00:00Z', { repeat: { ...five, rule: 'ONZIN' } }), from, to, 'a rule that is not one, outside');
    for (const rule of ['FREQ=DAILY', 'FREQ=HOURLY']) {
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: 'x', at: '2026-10-05T08:00:00Z' } }), from, to, `${rule}: a start that cannot be read`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, at: '2026-10-05T08:00:00Z' } }), from, to, `${rule}: no start`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: '2026-10-05T08:00:00Z', at: 'x' } }), from, to, `${rule}: a rhythm time that cannot be read counts as the reminder`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: '2026-10-05T08:00:00Z' } }), from, to, `${rule}: no rhythm time`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: '2026-10-05T08:00:00Z', at: '2026-10-20T08:00:00Z' } }), from, to, `${rule}: the rhythm is ahead of the reminder`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: '2026-10-25T08:00:00Z', at: '2026-10-05T08:00:00Z' } }), from, to, `${rule}: the series starts later`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' } }), from, startOfDay(2028, 6, 1), `${rule}: at most 400`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { repeat: { rule, start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' } }), to, from, `${rule}: the end before the beginning`);
      moment(AMS, calTask('x', '2026-10-05T08:00:00Z', { done: 1, repeat: { rule, start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' } }), from, to, `${rule}: finished`);
    }
    // Somebody else's task: its rhythm is counted in the zone of its owner, the days are the viewer's.
    for (const [day, name] of [['2025-03-28', 'summer time begins'], ['2025-10-24', 'winter time begins']]) {
      const start = `${day}T${day < '2025-06' ? '08' : '07'}:00:00Z`;
      const span = [Date.parse(start) - 1, Date.parse(start) + 10 * DAY];
      for (const rule of ['FREQ=DAILY', 'FREQ=WEEKLY;BYDAY=FR,SU', 'FREQ=HOURLY;INTERVAL=7']) for (const zone of [AMS, undefined, 'No/Such_Zone']) {
        moment('UTC', calTask('z', start, { repeat: { rule, start, at: start, ...(zone ? { zone } : {}) } }), ...span, `${rule}, ${name} for the owner in ${zone}, seen in UTC`);
      }
    }
    // The first time of a day is at midnight, and midnight is skipped (São Paulo) or the day has 25 hours.
    moment('America/Sao_Paulo', calTask('sp', '2018-11-02T15:00:00Z', { repeat: { rule: 'FREQ=MINUTELY;INTERVAL=20', start: '2018-11-02T15:00:00Z', at: '2018-11-02T15:00:00Z' } }), Date.parse('2018-11-01T03:00:00Z'), Date.parse('2018-11-07T03:00:00Z'));
    moment('America/Sao_Paulo', calTask('sp', '2019-02-15T15:00:00Z', { repeat: { rule: 'FREQ=HOURLY;INTERVAL=7', start: '2019-02-15T15:00:00Z', at: '2019-02-15T15:00:00Z' } }), Date.parse('2019-02-14T03:00:00Z'), Date.parse('2019-02-20T03:00:00Z'));
    moment('Pacific/Apia', calTask('apia', '2011-12-28T20:00:00Z', { repeat: { rule: 'FREQ=HOURLY;INTERVAL=5', start: '2011-12-28T20:00:00Z', at: '2011-12-28T20:00:00Z' } }), Date.parse('2011-12-28T00:00:00Z'), Date.parse('2012-01-03T00:00:00Z'));
  });
  // Every kind of rule, where the series starts, where it is now and what is looked at.
  for (const zone of CAL_ZONES) inZone(zone, () => {
    for (const start of startsIn(zone)) {
      for (const rule of [...DAY_RULES, ...STEP_RULES, ...endingRules(start)]) {
        const sub = /HOURLY|MINUTELY/.test(rule);
        // The time of the rhythm the task is at: the start, or a few times on.
        let rhythm = Date.parse(start);
        for (let k = dice.pick([0, 0, 1, 3]); k > 0; k--) { const next = outcome(() => nextOccurrence(rule, start, rhythm)); if (typeof next === 'string') rhythm = Date.parse(next); }
        // The reminder: on the rhythm, snoozed, moved to a later or an earlier day.
        const remind = rhythm + dice.pick([0, 0, 0, 2 * HOUR, 3 * DAY, -2 * DAY, 40 * DAY, 90 * 60_000]);
        const p = zonedParts(remind);
        const day = startOfDay(p.y, p.m, p.d);
        const span = (sub ? 4 : /DAILY$|DAILY;INTERVAL=2|BYDAY=MO,TU/.test(rule) ? 9 : /YEARLY/.test(rule) ? 800 : /MONTHLY/.test(rule) ? 100 : 24) * DAY;
        const [from, to] = dice.pick([[day - 2 * DAY, day + span], [day - 2 * DAY, day + span], [day, startOfDay(p.y, p.m, p.d + 1)], [remind + 1, remind + span], [day - span, remind], [remind, remind + 1], [remind, remind], [day + span, day + 2 * span]]);
        const repeat = { rule, start, at: iso(rhythm), ...dice.pick([{}, {}, {}, {}, {}, { at: undefined }, { start: iso(Date.parse(start) + 30_500) }]) };
        moment(zone, calTask('t', iso(remind), { repeat }), from, to);
      }
    }
  });

  return { keys, starts, quick, picker, grids, times, moments };
}

/** tasksByDay and agenda of public/calendar.js. */
function agendas() {
  const dice = chance(1752);
  const titles = COLLATION_NAMES.filter((name) => inCollationTable(name));
  const RULES = ['FREQ=DAILY', 'FREQ=DAILY;INTERVAL=3', 'FREQ=WEEKLY', 'FREQ=WEEKLY;BYDAY=MO,TH', 'FREQ=MONTHLY', 'FREQ=HOURLY;INTERVAL=5', 'FREQ=MINUTELY;INTERVAL=45', 'ONZIN'];
  /** Tasks around `nowMs`: often at the same moment (the title decides then), some finished, deleted, waiting or repeating. */
  const someTasks = (nowMs, n) => Array.from({ length: n }, (_, i) => {
    const at = nowMs + dice.pick([-3 * DAY, -DAY, -DAY, -HOUR, 0, HOUR, HOUR, 6 * HOUR, DAY, DAY, 2 * DAY, 5 * DAY]) + (dice.below(3) ? 0 : dice.below(48) * 30 * 60_000);
    const moved = dice.pick([0, 0, 2 * HOUR, 2 * DAY, -DAY]);
    return calTask(`t${i}`, dice.below(8) === 0 ? null : iso(at), {
      title: dice.below(3) ? dice.pick(['bellen', 'Bellen', 'bellen met Sam', 'Boodschappen', 'boodschappen 2', 'Café', 'Cafe']) : dice.pick(titles),
      ...(dice.below(9) === 0 ? { done: 1 } : {}),
      ...(dice.below(12) === 0 ? { deleted_at: iso(nowMs) } : {}),
      ...(dice.below(5) === 0 ? { cond_wait: dice.below(4) > 0 } : {}),
      ...(dice.below(10) === 0 ? { parent_id: 'p' } : {}),
      ...(dice.below(4) === 0 ? { repeat: { rule: dice.pick(RULES), start: iso(at - moved - dice.pick([0, 7 * DAY, 28 * DAY])), at: iso(at - moved) } } : {}),
    });
  });
  const pairs = (items) => items.map((i) => [i.task.id, iso(i.ms)]);

  // tasksByDay: the days in the order of the Map, per day the tasks in order.
  const byDay = [];
  const days = (zone, tasks, from, to, name) => byDay.push({ ...(name ? { name } : {}), zone, tasks, from: iso(from), to: iso(to), expect: inZone(zone, () => [...tasksByDay(tasks, from, to).entries()].map(([key, items]) => [key, pairs(items)])) });
  inZone(AMS, () => {
    const from = startOfDay(2026, 10, 1), to = startOfDay(2026, 11, 1);
    days(AMS, [calTask('a', null), calTask('b', '2026-10-05T08:00:00Z', { done: 1 }), calTask('c', '2026-10-05T08:00:00Z', { deleted_at: 'x' })], from, to, 'no date, finished and deleted are left out');
    days(AMS, [calTask('laat', '2026-10-05T15:00:00Z'), calTask('vroeg', '2026-10-05T07:00:00Z')], from, to, 'per day in order of time');
    days(AMS, [calTask('r', '2026-10-11T08:00:00Z', { repeat: { rule: 'FREQ=WEEKLY;BYDAY=SU', start: '2026-10-04T08:00:00Z', at: '2026-10-11T08:00:00Z' } })], from, to, 'every Sunday from the time it is at');
    days(AMS, [calTask('h', '2026-10-05T08:00:00Z', { repeat: { rule: 'FREQ=HOURLY;UNTIL=20261006', start: '2026-10-05T08:00:00Z', at: '2026-10-05T08:00:00Z' } })], from, to, 'per hour: once a day');
    days(AMS, [calTask('z', '2026-10-06T08:00:00Z'), calTask('a', '2026-10-05T08:00:00Z'), calTask('m', '2026-10-06T07:00:00Z')], from, to, 'the days in the order the tasks bring them');
    days(AMS, ['werk', 'Werk', 'WERK', 'Café', 'Cafe', 'cafe', 'café', '🏠 Huis', 'Huis', '10 dingen', '9 dingen', 'werk'].map((title, i) => calTask(`t${i}`, '2026-10-05T08:00:00Z', { title })), from, to, 'at the same moment in order of title; the same title keeps its place');
    days(AMS, [calTask('late', '2026-10-05T21:59:59.999Z'), calTask('next', '2026-10-05T22:00:00Z')], from, to, 'midnight in Amsterdam splits the days');
    days(AMS, [], from, to, 'no tasks');
  });
  for (const zone of CAL_ZONES) {
    for (const now of TASK_NOWS.slice(0, 12)) {
      const nowMs = Date.parse(now);
      const [from, to] = inZone(zone, () => { const p = zonedParts(nowMs); return [startOfDay(p.y, p.m, p.d - dice.below(3)), startOfDay(p.y, p.m, p.d + 1 + dice.below(8))]; });
      days(zone, someTasks(nowMs, 9), from, to);
    }
  }

  // agenda
  const list = [];
  const one = (zone, tasks, now, ahead, name) => list.push({ ...(name ? { name } : {}), zone, tasks, now, days: ahead, expect: inZone(zone, () => {
    const a = agenda(tasks, Date.parse(now), ahead);
    return { overdue: pairs(a.overdue), days: a.days.map((d) => ({ key: d.key, at: iso(d.ms), items: pairs(d.items) })) };
  }) });
  const NOW = '2026-10-19T10:00:00Z';
  one(AMS, [calTask('oud', '2026-10-10T08:00:00Z'), calTask('nu', '2026-10-19T12:00:00Z'), calTask('later', '2026-10-22T08:00:00Z')], NOW, 30, 'overdue apart, empty days left out');
  one(AMS, [calTask('wacht', '2026-10-10T08:00:00Z', { cond_wait: true }), calTask('oud', '2026-10-12T08:00:00Z')], NOW, 30, 'a task that waits for a place stands with today, also when today has nothing else');
  one(AMS, [calTask('vandaag', '2026-10-19T06:00:00Z'), calTask('wacht 2', '2026-10-12T08:00:00Z', { cond_wait: true }), calTask('wacht 1', '2026-10-10T08:00:00Z', { cond_wait: true }), calTask('morgen', '2026-10-20T06:00:00Z')], NOW, 30, 'waiting tasks before today\'s own, earliest first');
  one(AMS, [calTask('wacht nog niet', '2026-10-19T11:00:00Z', { cond_wait: true }), calTask('wacht vandaag', '2026-10-19T07:00:00Z', { cond_wait: true }), calTask('vals', '2026-10-10T08:00:00Z', { cond_wait: false })], NOW, 30, 'waiting today is an ordinary task of today');
  one(AMS, [calTask('b', '2026-10-10T08:00:00Z'), calTask('a', '2026-10-10T08:00:00Z'), calTask('eerst', '2026-10-09T08:00:00Z')], NOW, 30, 'overdue: earliest first, the same moment keeps the given order');
  one(AMS, [calTask('sub', '2026-10-10T08:00:00Z', { parent_id: 'x' }), calTask('af', '2026-10-10T08:00:00Z', { done: 1 }), calTask('weg', '2026-10-10T08:00:00Z', { deleted_at: 'x' }), calTask('zonder', null), calTask('stuk', 'geen datum')], NOW, 30, 'subtasks count; finished, deleted and undated tasks do not');
  one(AMS, [calTask('elke dag', '2026-10-15T08:00:00Z', { repeat: { rule: 'FREQ=DAILY', start: '2026-10-01T08:00:00Z', at: '2026-10-15T08:00:00Z' } })], NOW, 4, 'a repeating task that is overdue also stands at its next times');
  one(AMS, [calTask('elk uur', '2026-10-15T08:00:00Z', { cond_wait: true, repeat: { rule: 'FREQ=HOURLY', start: '2026-10-01T08:00:00Z', at: '2026-10-15T08:00:00Z' } })], NOW, 3, 'waiting and repeating per hour');
  one(AMS, [calTask('nu', '2026-10-19T12:00:00Z'), calTask('morgen', '2026-10-20T12:00:00Z'), calTask('oud', '2026-10-18T12:00:00Z')], NOW, 1, 'one day: today alone');
  one(AMS, [calTask('nu', '2026-10-19T12:00:00Z'), calTask('oud', '2026-10-18T12:00:00Z'), calTask('wacht', '2026-10-18T13:00:00Z', { cond_wait: true })], NOW, 0, 'no days: what is overdue, and what waits');
  one(AMS, [calTask('nu', '2026-10-19T12:00:00Z'), calTask('oud', '2026-10-18T12:00:00Z')], NOW, -3, 'days back: nothing but what is overdue');
  one(AMS, [calTask('begin', '2026-10-18T22:00:00Z'), calTask('net ervoor', '2026-10-18T21:59:59.999Z'), calTask('eind', '2026-11-17T22:59:59.999Z'), calTask('net erna', '2026-11-17T23:00:00Z')], NOW, 30, 'the edges: the start of today and the end of the last day');
  one(AMS, [], NOW, 30, 'no tasks');
  one('America/Sao_Paulo', [calTask('nacht', '2018-11-04T03:30:00Z'), calTask('gisteren', '2018-11-04T02:30:00Z'), calTask('wacht', '2018-11-03T12:00:00Z', { cond_wait: true })], '2018-11-04T15:00:00Z', 3, 'a day whose midnight is skipped');
  one('Pacific/Apia', [calTask('voor', '2011-12-30T09:00:00Z'), calTask('na', '2011-12-31T12:00:00Z'), calTask('wacht', '2011-12-29T12:00:00Z', { cond_wait: true })], '2011-12-30T08:00:00Z', 4, 'a day that is skipped (Samoa, 30 December 2011)');
  for (const zone of CAL_ZONES) {
    for (const now of TASK_NOWS) one(zone, someTasks(Date.parse(now), 9), now, dice.pick([1, 3, 7, 7, 14, 30]));
  }

  return { byDay, agendas: list };
}

// ── public/markdown.js → nl.detussenpartij.tick.logic.Markdown ──────────────────────────────────────────────────────
// parseMarkdown (the tree), plainText, countTasks, toggleTask and safeHref; renderMarkdown builds the page and is not ported.
function markdown() {
  /** A description: its tree, its plain text and its checklist count. */
  const read = (src) => ({ src, expect: { blocks: parseMarkdown(src), plain: plainText(src), tasks: countTasks(src) } });
  const seen = new Set();
  const once = (list, src) => { if (!seen.has(src)) { seen.add(src); list.push(read(src)); } };

  // One line: marks, code, links.
  const lines = [];
  const line = (...texts) => { for (const text of texts) once(lines, text); };
  // The examples of test/markdown.test.ts.
  line('**a** *b* _c_ ~~d~~ `e`', '[site](https://a.nl) en https://b.nl/x', '[x](javascript:alert(1))', 'zie https://a.nl.', 'bel snake_case_naam op', '**open en * los', '<script>x</script>');
  for (const end of ['!', '?', "'", '"', '*', ').', '!?', '.', ',', ';', ':', ')', '...', '*.', '**', '_', '~', '`', ']', '>', '<', '/', '/.', '#', '?x=1', '?x=1.', '&amp;', '\u00a0x', '\u3002', '\u2026', '\ud83c\udf89']) line(`https://a.nl/x${end}`, `(zie https://a.nl/x${end}`);
  // Marks: what opens, what closes, what stays text.
  for (const m of ['*', '**', '_', '__', '~', '~~', '`', '``', '***', '*_', '_*', '~~*', '**_']) {
    const w = [...m].reverse().join('');
    line(`${m}a${w}`, `x ${m}a${w} y`, `x${m}a${w}y`, `${m}a b${w}`, `${m} a${w}`, `${m}a ${w}`, `${m}a`, `a${w}`, `${m}${w}`, `${m}`, `${m}a${w}${m}b${w}`, `${m}a${m}`, `${m}\u00e9${w}\u00e9`, `\u00e9${m}a${w}`,
      `1${m}a${w}`, `${m}a${w}1`, `\ud835\udc00${m}a${w}`, `${m}a${w}\ud835\udc00`, `${m}a\u00a0${w}`, `${m}\u00a0a${w}`, `${m}a\tb${w}`, `(${m}a${w})`, `${m}a${w}.`, `${m}a ${m}b${w} c${w}`, `${m}a\ud83c\udf89${w}`);
  }
  line('*a **b** c*', '**a *b* c**', '**a _b_ c**', '_a *b* c_', '~~a **b** c~~', '**a ~~b~~ c**', '*a _b ~~c~~ d_ e*', '***a***', '**a*', '*a**', '**a** b**', '* a *', '*a *b* c', 'a * b * c', '2*3*4', '2 * 3 * 4',
    '*a\\*b*', '\\*a\\*', 'a*b*c', 'a_b_c', 'a~~b~~c', '_a_b_', '_a_ b_', '_a b_c d_', '__a__', '_ _', '_a__b_', '**a****b**', '****', '** **', '*****', '~~~~', '~~ ~~', '~a~', '~~a~', '~a~~', 'a ~ b ~~ c ~~ d',
    'snake_case en _cursief_', '_cursief_ en snake_case', '_a_b', 'a_b_', '\u00e9_a_', '_a_\u00e9', '1_a_', '_a_1', '\u4e2d_a_', '_a_\u4e2d', '\ud83c\udf89_a_', '_a_\ud83c\udf89', '\ud835\udc00_a_', '_a_\ud835\udc00', '_a_.', '._a_', '(_a_)',
    '`a', 'a`', '``', '` `', '`a`b`', '`a``b`', '`*a*`', '*`a`*', '*a`b*c`', '`a*b`c*', '`[x](https://a.nl)`', '`https://a.nl`', 'a `b` c `d` e', '`\u00a0`', '`a\tb`');
  // Links.
  line('[a](https://a.nl)', '[a](http://a.nl)', '[a](mailto:sam@example.com)', '[a](HTTPS://A.NL)', '[a](ftp://a.nl)', '[a](data:text/html,x)', '[a](//a.nl)', '[a](/pad)', '[a](a.nl)', '[a]()', '[](https://a.nl)', '[ ](https://a.nl)',
    '[a] (https://a.nl)', '[a](https://a.nl', '[a](https://a.nl )', '[a]( https://a.nl)', '[a](https://a.nl "titel")', '[a](https://a.nl/x(y))', '[a](https://a.nl/x(y)z)', '[a](https://a.nl/x(y)(z))', '[a](https://a.nl/x(y(z)))',
    '[a](https://a.nl/x(y)', '[a](https://a.nl/x)y)', '[a](https://a.nl/()', '[a](https://a.nl/())', '[a](())', '[a](()https://a.nl)', '[a]((https://a.nl))', '[a](javascript:alert(1))', '[a](JaVaScRiPt:alert(1))', '[a](javascript:alert(1)) en [b](https://b.nl)',
    '[a][b](https://a.nl)', '[a]b](https://a.nl)', '[[a]](https://a.nl)', '[a[b](https://a.nl)', '[**a**](https://a.nl)', '[*a* _b_ `c`](https://a.nl)', '**[a](https://a.nl)**', '*[a](https://a.nl)*', '[a *b](https://a.nl) c*', '[[x](https://x.nl)](https://a.nl)',
    '[https://b.nl](https://a.nl)', '[a https://b.nl c](https://a.nl)', '[a](https://a.nl)[b](https://b.nl)', '[a](https://a.nl) [b](javascript:x) [c](mailto:c@example.com)', '[a]\u00a0(https://a.nl)', '[a](https://a.nl/\u00e9\ud83c\udf89)', '[\ud83c\udf89](https://a.nl)',
    '[a](https://a.nl/x\u00a0y)', '[a](https://a.nl/x\u200by)', '[a](https://a.nl/x\ty)', '[a](http://)', '[a](https://)', '[a](http://a.nl:99999)', '[a](http://[::1])', '[a](http://[::1)', '[a](mailto:)', '[a](mailto)', '[a](http:a.nl)', '[a](\u0001https://a.nl)',
    '![a](https://a.nl/x.png)', '[x] geen link', '- [x] geen lijst', '[a]: https://a.nl', '<https://a.nl>', '<a href="https://a.nl">a</a>', '&lt;b&gt;', 'a < b > c', 'a\\[b](https://a.nl)');
  // Bare addresses.
  line('https://a.nl', 'http://a.nl', 'HTTPS://a.nl', 'Https://a.nl', 'ftp://a.nl', 'www.a.nl', 'a.nl', 'mailto:sam@example.com', 'sam@example.com', 'xhttps://a.nl', '1https://a.nl', '\u00e9https://a.nl', '_https://a.nl', '-https://a.nl', '(https://a.nl)',
    '"https://a.nl"', '\ud835\udc00https://a.nl', '\ud83c\udf89https://a.nl', 'https://a.nl/x_y_z', 'https://a.nl/*x*', 'https://a.nl/x*y', '*https://a.nl*', '**https://a.nl**', '_https://a.nl_', '~~https://a.nl~~', '`https://a.nl`', 'https://a.nl<b>', 'https://a.nl\u00a0x',
    'https://a.nl\u200bx', 'https://a.nl\tx', 'https://a.nl,https://b.nl', 'https://a.nl https://b.nl', 'https://a.nl/https://b.nl', 'https://', 'https://.', 'http://...', 'https:// a.nl', 'https:/a.nl', 'https:a.nl', 'http://a', 'http://a.', 'http://a:80', 'http://a:8a', 'http://a:99999',
    'http://[::1]/x', 'http://[::1', 'http://1.2.3.4.5/', 'http://a.nl/\u00e9', 'http://\u00e9.nl', 'https://m\u00fcnchen.de/x', 'http://a b', 'http://a%20b', 'http://a.nl/a%20b', 'http://a.nl/(x)', 'http://a.nl/(x).', 'http://a.nl/x).', 'h', 'ht', 'http', 'http:', 'http:/', 'hhttps://a.nl',
    'h https://a.nl', 'ah', 'hallo https://a.nl hallo http://b.nl.', 'zie:https://a.nl', 'zie[https://a.nl]', 'zie [https://a.nl]', 'https://a.nl/[x](https://b.nl)', 'https://a.nl?q=**x**', 'https://a.nl/_x_ en _y_');

  // Lines mixed by chance from the pieces that mean something.
  const dice = chance(950);
  const BITS = ['*', '*', '**', '**', '_', '_', '~', '~~', '~~', '`', '`', '[', ']', '(', ')', ' ', ' ', ' ', ' ', 'a', 'b', 'c d', '\u00e9', '1', 'h', 'https://a.nl', 'http://b.nl/x', 'https://', '.', ',', '!', '<', '>', '\\', '\ud83c\udf89', '\u00a0', '\t',
    '\ud835\udc00', '](', '](https://a.nl)', '[x]', '[a', 'javascript:alert(1)', 'mailto:sam@example.com', '_x_', '**b**', '#', '-', '\r', '\u2028'];
  for (let i = 0; i < 1100; i++) {
    let text = '';
    for (let n = 1 + dice.below(11); n > 0; n--) text += dice.pick(BITS);
    line(text);
  }

  // Whole descriptions: blocks.
  const docs = [];
  const doc = (...texts) => { for (const text of texts) once(docs, text); };
  docs.push({ name: 'no text', ...read(null) });
  // The examples of test/markdown.test.ts.
  doc('# Titel\nregel 1\nregel 2\n\n---', 'intro\r\n\r\n- [ ] a\r\n- [x] b', '1. een\n   - sub\n2. twee\n\n> citaat\n\n```\n**geen vet**\n```', 'voor\n\n```\n**a**\nb', '> - [ ] a', '- [ ] a\n- [x] b\n- c',
    '# Agenda\n- [ ] **lunch** bestellen\n> [site](https://a.nl)', 'Bellen met Sam\nnummer 06-123', '# Kop\r\nregel\r\n- [ ] taak', '>'.repeat(300) + ' x', '>'.repeat(19) + ' - [ ] a', '>'.repeat(20) + ' - [ ] a', '>'.repeat(21) + ' - [ ] a', '> '.repeat(25) + 'x');
  doc('', ' ', '\n', '\n\n\n', '\r\n', '\r', 'a', 'a\n', '\na', 'a\n\nb', 'a\n \nb', 'a\n\u00a0\nb', 'a\n\u200b\nb', 'a\r\nb', 'a\rb', 'a\r\n\r\nb', 'a\n\rb', 'a\u2028b', 'a  \nb  ', '  a\n\tb', 'a\u00a0\nb\u3000', 'a\ufeff\n\ufeffb');
  // Headings.
  doc('# a', '## a', '### a', '#### a', '#a', '# ', '#', '#  a  ', '# a #', ' # a', '#\ta', '# **a** _b_', '# a\nb', 'a\n# b', 'a\n#b', '# a\n# b', '# a\n\n## b\n\n### c', '# a\r', '# a\rb', '# a\u2028b', '# a\u0085b', '#\u00a0a', '# \u00a0', '# a\u00a0', '#  ', '# [a](https://a.nl)',
    '# - a', '# > a', '# ```', '#1', '# 1. a', '\ufeff# a');
  // Lines.
  doc('---', '***', '----', '*****', '--', '**', '___', '- - -', '* * *', '---a', '--- ', '---\t', '---\u00a0', ' ---', '---\n---', 'a\n---', 'a\n---\nb', '---\r', '-*-', '--*', '***a***', '*** a');
  // Code blocks.
  doc('```\na\n```', '```js\na\n```', '```\n```', '```', '```\n', '```\na', '```\n\n\na\n\n```', '```\n# a\n- [ ] b\n> c\n```', '```\na\n```\nb', 'a\n```\nb\n```', '```a```', '```\na\n``` b\nc', ' ```\na\n```', '```\na\n ```\nb', '````\na\n````', '``\na\n``',
    '```\n```\n```', '```\n```\n```\n```', '```\r\na\r\n```\r\n', '```\na\rb\n```', '> ```\n> a\n> ```', '> ```\na\n```', '- ```\na\n```', '```\n  a\n\tb\n```', '```\n\u00a0\n```');
  // Lists.
  for (const m of ['-', '*', '+', '1.', '2.', '10.', '0.', '007.', '1)', '\u2022', '1', '-.', '1..', '\u0661.']) {
    doc(`${m} a`, `${m}a`, `${m} `, `${m}`, `${m}  a`, ` ${m} a`, `  ${m} a`, `${m} a\n${m} b`, `${m} a\n  ${m} b`, `${m} a\n ${m} b`, `${m} a\n    ${m} b\n      ${m} c`, `${m} a\n\n${m} b`, `${m} a\nb`, `a\n${m} b`, `${m} [ ] a`, `${m} [x] a`, `${m} a\r`, `${m} a\u2028b`, `${m}\ta`);
  }
  doc('- a\n* b\n+ c', '- a\n1. b', '1. a\n- b', '1. a\n2. b\n3. c', '1. a\n1. b', '3. a\n1. b', '- a\n  1. b\n  - c\n- d', '1. a\n   - b\n   2. c', '  - a\n- b\n    - c', '  - a\n  - b', '  - a\n   - b', '  - a\n    - b', '    - a\n  - b\n- c',
    '- a\n  - b\n  - c\n- d\n  - e', '  - a', '- a\n  b', '- a\n\n  - b', '- a\n  - b\n\n  - c', '- **a** _b_\n- `c` [d](https://a.nl)\n- https://a.nl.', '- a  \n- b\t', '-  a', '- \u00a0a', '-\u00a0a', '- a\n -b', '- - a', '- * a', '- 1. a', '1. - a', '- # a', '- > a', '- ---', '- ```',
    '- a\n---\n- b', '- a\n# b\n- c', '- a\n> b\n- c', '- a\n```\n- b\n```', '-', '- ', '-\n- a', '1.\n1. a', '- a\n-\n- b', '9999999999. a', '1.a', '1 . a', 'a. b', '-a', '--a', '- a\n    \n- b');
  // Checklists.
  doc('- [ ] a', '- [x] a', '- [X] a', '- [] a', '- [  ] a', '- [y] a', '- [ ]a', '- [x]a', '- [ ]', '- [x]', '- [ ] ', '- [x]  ', '- [ ]  a  ', '- [ ]\ta', '- [ ]\u00a0a', '-  [ ] a', '- [ ] [ ] a', '- [ ] [x](https://a.nl)', '- [x] ~~a~~', '- [ ] **a**\n- [x] _b_',
    '* [ ] a', '+ [x] a', '1. [ ] a', '2. [x] b', '- [ ] a\n  - [x] b\n  - [ ] c\n- [x] d', '- a\n  - [x] b', '- [ ] a\n    - [x] b\n      - [x] c', '> - [ ] a\n> - [x] b', '> > - [x] a', '>- [x] a', '>  - [x] a', '> 1. [x] a\n> 2. [ ] b', '- [ ] a\n> - [x] b\n- [x] c',
    '```\n- [ ] a\n```\n- [x] b', '[ ] a', '[x] a', '# [x] a', 'a\n- [x] b\n\nc\n\n- [ ] d\n- [ ] e', '- [ ] a\r\n- [x] b\r\n', '- [ ] a\r', '- [x] a\rb', '\n\n- [x] a\n\n\n- [ ] b', '- [x] a\n1. [x] b\n- [ ] c', '- [x]\n- [ ]\n- [X]');
  // Quotes.
  doc('> a', '>a', '>', '> ', '>  a', '> > a', '>> a', '> >a', '>>>a', '> a\n> b', '> a\nb', 'a\n> b', '> a\n\n> b', '> a\n>\n> b', '> # a\n> b', '> - a\n> - b', '> 1. a', '> ```\n> a\n> ```', '> ---', '> > a\n> b\n> > c', '>> a\n> b', '> a\n>> b\n>>> c', ' > a', '\\> a',
    '> a\r\n> b', '> a\r', '>\u00a0a', '> **a** [b](https://a.nl)', '> a\n> \n> b', '>\n>\n>', '> > > > > a', '>'.repeat(40), '> '.repeat(21) + '# a', '>'.repeat(20) + '# a', '>'.repeat(20) + ' # a', '>'.repeat(20) + '> a\n' + '>'.repeat(20) + '- b');
  // Paragraphs next to other blocks.
  doc('a\n# b', 'a\n- b', 'a\n> b', 'a\n---', 'a\n```\nb', 'a\n1. b', 'a\n*b*', 'a\n**', 'a\n#b\n-c\n>d', 'a  \n  b\n\tc', 'a\n\nb\n\n\nc', 'a\n \t \nb', 'tekst met een [link](https://a.nl) en `code`\nen een tweede regel met **vet**\n\n- [x] klaar\n- [ ] nog doen\n  - sub\n\n> citaat\n\n```\ncode\n```\n\n---\nslot');

  // Descriptions mixed by chance from lines of every kind.
  const ROWS = ['', '', ' ', '# Kop', '## Kop 2', '### Kop 3', '#### geen kop', '#geen', '- a', '- b', '* c', '+ d', '1. een', '2. twee', '10. tien', '  - sub', '    - diep', '   1. sub', '- [ ] taak', '- [x] klaar', '- [X] KLAAR', '- [ ]', '- [x]geen',
    '1. [ ] genummerd', '  - [x] sub klaar', '> citaat', '>zonder spatie', '> - [ ] in citaat', '> - [x] in citaat klaar', '> > dubbel', '> # kop in citaat', '>', '```', '```', '```js', 'code regel', '---', '***', '----', '- - -', '--', 'tekst', 'tekst  ',
    'nog een regel', '\ttab', '  twee spaties', 'a\rb', '# kop\r', '- item\u2028x', '**vet** en _cursief_', 'zie https://a.nl.', '[link](https://a.nl)', '[x](javascript:alert(1))', '`code`', '~~weg~~', '\u00a0', '\ud83c\udf89 feest', '> ```', '- ```', '1.', '-'];
  for (let i = 0; i < 650; i++) {
    const end = dice.pick(['\n', '\n', '\n', '\n', '\r\n']);
    let text = '';
    for (let n = 1 + dice.below(8); n > 0; n--) text += dice.pick(ROWS) + (n > 1 ? (dice.below(12) === 0 ? dice.pick(['\n', '\r\n', '\r']) : end) : dice.pick(['', '', end]));
    doc(text);
  }

  // toggleTask: every line of a description, and one before and one after.
  const toggles = [];
  const toggle = (src, at) => toggles.push({ src, line: at, expect: toggleTask(src, at) });
  const everyLine = (src) => { for (let at = -1; at <= src.split('\n').length; at++) toggle(src, at); };
  for (const src of ['- [ ] a\r\n- [ ] b', '- [X] a', 'geen taak', '> - [ ] a', 'intro\r\n\r\n- [ ] a\r\n- [x] b', '- [ ] a\n  - [x] b\n> - [ ] c\n> > 1. [X] d\n```\n- [ ] e\n```\n', '', '\n', '- [ ]', '- [x]\n', '\n- [x]']) everyLine(src);
  for (const row of ['- [ ] a', '- [x] a', '- [X] a', '* [ ] a', '+ [x] a', '1. [ ] a', '12. [x] a', '1) [ ] a', '. [ ] a', '1 [ ] a', '- [] a', '- [  ] a', '- [y] a', '-[ ] a', '-  [ ] a', '- [ ]a', '- [x]a', '- [x', '- [x]', '- [ ] [ ] a', ' - [ ] a', '   - [x] a',
    '\t- [ ] a', '\u00a0- [ ] a', '\u3000- [x] a', '\ufeff- [ ] a', '\u200b- [ ] a', '- [ ] a\r', '> - [ ] a', '>- [x] a', '>> - [ ] a', '> > - [x] a', ' > > - [ ] a', '>\t>\u00a0- [x] a', '> >- [ ] a', '>>>'.repeat(10) + ' - [ ] a', '> a - [ ] b', '>\n', 'a - [ ] b', '# - [ ] a',
    '- - [ ] a', '- a [ ] b', '-\t[ ] a', '-\u00a0[ ] a', '- [ ] - [ ] a', '\u0661. [ ] a', '1.2. [ ] a', '1.. [ ] a', '> 1. [ ] a', '>1. [X] a', '--- [ ] a', '*** [x] a', '- [x] \ud83c\udf89', '\ud83c\udf89 - [x] a', '']) {
    toggle(row, 0);
    toggle(`a\n${row}\r\nb`, 1);
  }
  toggle('- [ ] a', 1.5 | 0);
  for (const d of docs.filter((c) => c.src && c.src.split('\n').length <= 6 && c.expect.tasks.total > 0).slice(0, 120)) everyLine(d.src);

  // safeHref: only an address that URL reads, with http, https or mailto.
  const hrefs = [];
  const asked = new Set();
  const href = (...urls) => { for (const url of urls) if (!asked.has(url)) { asked.add(url); hrefs.push({ url, expect: safeHref(url) }); } };
  href('javascript:alert(1)', 'mailto:a@b.nl', 'https://a.nl', 'https://b.nl/x', 'http://a.nl', 'HTTP://A.NL', 'hTtPs://a.nl/X', 'MAILTO:Sam@Example.com', 'mailto:', 'mailto', 'mailto:?subject=x', 'mailto:a b', 'mailto:\u00e9', 'mailto:/a', 'mailto://a', 'mailto://a b',
    'mailto://', 'mailto://:80', 'mailto://a:80', 'mailto://a:x', 'mailto://a:65536', 'mailto://[::1]', 'mailto://[::1', 'mailto://a%20b', 'mailto://a^b', 'mailto://a@', 'mailto://@a', 'mailto:///a b', 'mailto:\\\\a b', 'mailto:#', 'mailto:a\u0000b',
    '', ' ', 'a', 'a.nl', 'www.a.nl', '//a.nl', '/pad', './pad', '?q', '#f', ':', ':a', 'http', 'http:', 'https:', 'http:/', 'http://', 'http:///', 'http:////', 'https://?', 'https://#', 'https:///a.nl', 'https:////a.nl/x', 'http:a.nl', 'http:/a.nl', 'https:\\\\a.nl', 'https:/\\a.nl',
    'http:\\a.nl\\x', 'https://a.nl\\@b.nl', ' https://a.nl', 'https://a.nl ', '\thttps://a.nl\n', '\u0000https://a.nl\u001f', '\u00a0https://a.nl', 'https://a.nl\u00a0', '\ufeffhttps://a.nl', 'ht\ttps://a.nl', 'https://a\n.nl', 'h ttps://a.nl', 'https ://a.nl', 'https:// a.nl',
    'https://a .nl', 'https://a.nl/a b', 'https://a.nl/\u00e9\ud83c\udf89', 'https://a.nl/\ud83c', 'https://a.nl?\u0000', 'https://a.nl#\u0000', 'https://a.nl/%zz', 'https://a.nl/<>"{}|\\^`',
    'ftp://a.nl', 'file:///etc/passwd', 'file:', 'data:text/html,<script>alert(1)</script>', 'vbscript:x', 'tel:+31612345678', 'sms:1', 'ws://a.nl', 'wss://a.nl', 'blob:https://a.nl/x', 'about:blank', 'view-source:https://a.nl', 'intent://a.nl#Intent;scheme=https;end',
    'javascript:https://a.nl', 'JAVASCRIPT:alert(1)', 'java\tscript:alert(1)', ' javascript:alert(1)', 'jav&#x61;script:alert(1)', 'https+x://a.nl', 'http.s://a.nl', 'http-s://a.nl', '1http://a.nl', '+http://a.nl', 'h1://a.nl', 'https\u00a0://a.nl', 'https\u0131://a.nl', 'http\u017f://a.nl',
    'https://m\u00fcnchen.de', 'https://M\u00dcNCHEN.de/x', 'https://\u4f8b\u3048.jp', 'https://a.nl/m\u00fcnchen', 'https://sam:geheim@a.nl', 'https://sam@a.nl', 'https://@a.nl', 'https://:@a.nl', 'https://sam@', 'https://sam:@', 'https://a@b@c.nl', 'https://a@b@', 'https://a:b:c@d.nl',
    'https://a b@c.nl', 'https://a@b c.nl', 'https://%20@a.nl', 'https://a.nl@', 'https://a.nl@/x', 'https://[::1]@a.nl', 'https://a@[::1]', 'https://a@[::1]:80');
  // The host: what it may hold, numbers, brackets, ports.
  const HOSTS = ['a.nl', 'example.com', 'A.NL', 'localhost', 'a', 'a.', '.', '..', '.a', 'a..b', 'a.b.', 'a.b..', '1.2.3.4', '1.2.3', '1.2', '1', '0', '1.', '1.2.3.4.', '1.2.3.4..', '256.1.1.1', '1.2.3.4.5', '1.2.3.256', '1.2.65536', '1.2.65535', '1.16777216', '1.16777215',
    '4294967295', '4294967296', '99999999999999999999', '0x7f.1', '0x', '0X', '0x.', '0xg', '0x7F000001', '0x100000000', '09', '08.1', '010.1', '0', '00', '000000000000000000000', '0.0.0.0', '1.2.3.0x', 'a.1', 'a.0x1', 'a.0x', 'a.09', '1.a', '1.2.3.a', 'a.1.', 'a.1.b', '1e3', '1.2e3',
    '0b1', '-1', '+1', '1 ', '1,2', '[::1]', '[::1', '::1]', '::1', '[1:2:3:4:5:6:7:8]', '[1:2:3:4:5:6:7:8:9]', '[1:2:3:4:5:6:7]', '[::1.2.3.4]', '[::1.2.3]', '[::1.2.3.4.5]', '[::1.2.3.256]', '[::01.2.3.4]', '[::1.2.3.4:5]', '[1::2::3]', '[g::1]', '[]', '[:]', '[::]', '[:::]',
    '[1:2:3:4:5:6:7::]', '[::1:2:3:4:5:6:7]', '[1::2:3:4:5:6:7:8]', '[::ffff:1.2.3.4]', '[1:2:3:4:5:6:1.2.3.4]', '[1:2:3:4:5:6:7:1.2.3.4]', '[1:2:3:4:5:1.2.3.4]', '[12345::]', '[1:]', '[:1]', '[1::]', '[::1]x', 'x[::1]', '[::1].nl', '[::1%eth0]', '[::FFFF:A:b]', '[.1.2.3.4]', '[1.2.3.4]',
    '[::1.]', '[::.1]', '[::1..2]', '[ ::1]', '[::1 ]', '[::\uff11]', 'a b', 'a%20b', '%41.nl', '%2e', '%2E%2e', '%zz', 'a%', 'a%4', '%', '%00', '%2f', '%3a', '%40', '%5b', '%7f', '%25', '%2541', '%31.%32.%33.%34', '%31.%32.%33.%34.%35', 'a^b', 'a|b', 'a<b', 'a>b', 'a[b', 'a]b', 'a"b',
    "a'b", 'a{b', 'a}b', 'a`b', 'a~b', 'a_b', 'a-b', '-a', 'a-', '--', 'a!b', 'a$b', 'a&b', 'a(b)', 'a*b', 'a+b', 'a,b', 'a;b', 'a=b', 'a\u0001b', 'a\u001fb', 'a\u007fb', 'a\u0000b', 'a\tb', 'a\nb', 'a'.repeat(300), 'a.'.repeat(150) + 'nl'];
  const PORTS = ['', ':', ':80', ':0', ':65535', ':65536', ':00000080', ':000000000000000065535', ':99999999999', ':8a', ':-1', ': 80', ':80:80', ':\uff18\uff10', ':80 '];
  const TAILS = ['', '/', '/p', '?q', '#f', '/p?q#f', '\\p', '/\u00fc', '/a b', '?', '#'];
  for (const host of HOSTS) {
    href(`https://${host}`, `http://${host}/x`, `https://${host}:8080`, `https://sam@${host}?q`, `mailto://${host}`, `mailto:${host}`);
  }
  // A host outside ASCII: white space of any kind is refused (U+FEFF is dropped), and so is half a character or
  // bytes that are not UTF-8. What else the tables for international names (UTS #46) refuse is not in the Kotlin port
  // and so not here: see Href.kt.
  for (const c of ['\u00a0', '\u1680', '\u2000', '\u2001', '\u2005', '\u200a', '\u2028', '\u2029', '\u202f', '\u205f', '\u3000', '\ufeff', '\ufffd', '\ud83c', '\udf89', '\ud83c\udf89', '\u00e9', '\u00df', '\u4e2d']) {
    href(`https://a${c}b.nl`, `https://a.nl${c}`, `https://${c}.nl/x`, `http://sam@a${c}:80/`, `mailto://a${c}b`);
  }
  href('https://a%C2%A0b', 'https://a%E3%80%80b', 'https://%C3%A9.nl', 'https://%c3%a9.nl', 'https://%FF.nl', 'https://%C3.nl', 'https://%ED%A0%BC.nl', 'https://a%EF%BF%BDb', 'https://%F0%9F%8E%89.nl', 'mailto://%FF', 'mailto://a%C2%A0b');
  for (const port of PORTS) for (const tail of TAILS) href(`https://a.nl${port}${tail}`);
  for (const port of PORTS) href(`http://[::1]${port}`, `http://1.2.3.4${port}/x`, `mailto://a.nl${port}`, `https://sam:x@a.nl${port}`);
  // Addresses mixed by chance from those parts.
  const SCHEMES = ['http:', 'https:', 'https:', 'mailto:', 'HTTP:', 'hTtPs:', 'http', 'javascript:', 'ftp:', ''];
  const SLASHES = ['//', '//', '//', '/', '', '///', '\\\\', '/\\'];
  const NAMES = ['', '', '', 'a@', 'a:b@', '@', 'a@b@', ':@'];
  const WRAP = ['', '', '', '', '', ' ', '\t', '\n', '\u0000', '\u001f', '\u00a0'];
  for (let i = 0; i < 600; i++) {
    href(dice.pick(WRAP) + dice.pick(SCHEMES) + dice.pick(SLASHES) + dice.pick(NAMES) + dice.pick(HOSTS.slice(0, -2)) + dice.pick(PORTS) + dice.pick(TAILS) + dice.pick(WRAP));
  }

  return { lines, docs, toggles, hrefs };
}

// `compact` writes one case per line: a module with thousands of cases stays small, and a diff shows the cases that changed.
// ── ics.js: a task as a calendar event (the part the app needs: how long it lasts and the Google Calendar link) ────

function ics() {
  const events = [
    { name: 'a plain task lasts half an hour', title: 'Call the dentist', remind_at: '2026-10-21T13:00:00.000Z' },
    { name: 'a duration in minutes', title: 'Team meeting', remind_at: '2026-10-21T13:00:00.000Z', duration_min: 90 },
    { name: 'a duration of zero is no duration', title: 'x', remind_at: '2026-10-21T13:00:00.000Z', duration_min: 0 },
    { name: 'a negative duration is no duration', title: 'x', remind_at: '2026-10-21T13:00:00.000Z', duration_min: -5 },
    { name: 'no duration given', title: 'x', remind_at: '2026-10-21T13:00:00.000Z', duration_min: null },
    { name: 'half a minute', title: 'x', remind_at: '2026-10-21T13:00:00.000Z', duration_min: 0.5 },
    { name: 'over midnight and the end of the year', title: 'Fireworks', remind_at: '2026-12-31T23:45:00.000Z', duration_min: 45 },
    { name: 'seconds and milliseconds are dropped from the text, not rounded', title: 'x', remind_at: '2026-03-29T00:59:59.999Z' },
    { name: 'spaces become plus signs', title: 'Pay the energy bill', remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'signs that mean something in a link', title: 'A&B = C? 100% #1 + more/less; a,b: "x" <y>', remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'signs a link may keep', title: "it's (ok)! *star* a-b_c.d ~e", remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'accents and other scripts', title: 'Café crème, naïve über 東京 привет', remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'an emoji', title: 'Party \u{1F389} at 8', remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'half an emoji', title: 'broken \ud83c end', remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'a line break and a tab', title: 'one\ntwo\tthree', remind_at: '2026-01-05T08:00:00.000Z' },
    { name: 'an empty title', title: '', remind_at: '2026-01-05T08:00:00.000Z' },
  ].map((c) => ({ ...c, expect: { minutes: eventMs(c) / 60_000, url: googleCalendarUrl(c) } }));
  return { eventMinutes: EVENT_MS / 60_000, events };
}

// ── agendagrid.js and the part of planner.js it uses → nl.detussenpartij.tick.logic.WeekGrid ─────────────────────────

/**
 * Days on which the clock changes are left out, except a spring night in Amsterdam for the half hours: the app puts an
 * appointment at its time on the clock there and takes the first of an hour that comes twice (see WeekGrid.kt).
 */
function weekgrid() {
  const dice = chance(5407);
  const between = (from, to) => from + dice.below(to - from + 1);
  const HALF = 30 * 60_000;
  const TITLES = ['Dentist', 'Standup', 'Lunch with Alex', 'Workshop', 'Call Sam', ''];

  /** Appointments around `now`: short and long ones, over midnight, whole days, free and for information. */
  const someEvents = (now, n) => Array.from({ length: n }, () => {
    const start = now + between(-2 * 48, 16 * 48) * HALF + (between(0, 3) ? 0 : between(-14, 14) * 60_000);
    const allDay = between(0, 9) === 0;
    const end = start + (allDay ? 86_400_000 : dice.pick([15, 30, 30, 45, 60, 60, 90, 120, 480, 1500, 0]) * 60_000);
    const info = between(0, 6) === 0;
    return { title: dice.pick(TITLES), start, end, allDay, free: info || between(0, 7) === 0, info };
  });
  const text = (e) => ({ title: e.title, start: iso(e.start), end: iso(e.end), allDay: e.allDay, free: e.free, info: e.info });
  const block = (e) => [e.title, Math.round(e.top * HALF), Math.round(e.len * HALF), e.lane, e.lanes, !!e.info];

  const days = [];
  const grids = [];
  const opens = [];
  const todays = [];
  const nows = ['2026-01-12T09:07:00Z', '2026-01-16T17:50:00Z', '2025-06-14T21:59:30Z', '2025-06-10T03:30:00Z', '2025-12-31T23:20:00Z'];
  for (const zone of CAL_ZONES) {
    for (const at of nows) {
      const now = Date.parse(at);
      inZone(zone, () => {
        days.push({ zone, now: at, count: 3, expect: gridDays(now, 3).map((d) => [d.key, d.wd >= 5, iso(d.start), iso(d.end)]) });
        for (const picked of [null, now + 5 * HALF, now + 13 * 48 * HALF, now + 20 * 48 * HALF, now + 80 * 48 * HALF, now - 48 * HALF]) {
          let count = PAGE_DAYS;
          if (picked != null) while (count < MAX_DAYS && picked >= gridDays(now, count).at(-1).end) count += PAGE_DAYS;
          opens.push({ zone, now: at, picked: picked == null ? null : iso(picked), expect: { hour: openHour(picked, now), count } });
        }
        const busy = someEvents(now, dice.pick([0, 6, 40, 90]));
        const tasks = Array.from({ length: 12 }, (_, i) => ({ at: now + between(0, 5 * 48) * HALF + between(0, 29) * 60_000, title: `task ${i}` }));
        const tips = tipSet(busy, now);
        grids.push({
          zone, now: at, events: busy.map(text), tasks: tasks.map((x) => ({ at: iso(x.at), title: x.title })),
          expect: {
            tips: [...tips].map(iso),
            days: gridDays(now, 5).map((day) => {
              const slots = daySlots(day, { busy, tasks, now, tips });
              return {
                past: slots.filter((s) => s.past).length,
                from: iso(slots[0].at),
                slots: slots.map((s, i) => [i, s.busy ? s.busy.title : null, s.tip, s.task]).filter(([, b, tip, x]) => b !== null || tip || x !== null),
                events: dayEvents(day, busy).map(block),
                above: allDayTitles(day, busy),
              };
            }),
          },
        });
        // The appointments of today beside a list: which hours it shows, what has been, and where the line of now is.
        const seen = todayAgenda(busy, now);
        todays.push({
          zone, now: at, events: busy.map(text),
          expect: {
            date: seen.day.key, from: seen.from, to: seen.to, now: seen.nowAt == null ? null : Math.round(seen.nowAt * HALF), notes: seen.notes,
            events: seen.events.map((e) => [...block(e), e.past]),
          },
        });
      });
    }
  }
  // The night the clock goes forward: 02:00 and 02:30 are 03:00 and 03:30.
  const spring = [{ zone: AMS, now: '2026-03-28T09:00:00Z', expect: inZone(AMS, () => gridDays(Date.parse('2026-03-28T09:00:00Z'), 3).map((d) => daySlots(d, { now: 0 }).map((s) => iso(s.at)))) }];
  const none = [{ zone: AMS, now: '2026-01-12T09:07:00Z', expect: [...tipSet(null, Date.parse('2026-01-12T09:07:00Z'))] }];
  return { days, opens, grids, todays, spring, none };
}

// ── public/aisort.js → nl.detussenpartij.tick.logic.AiSort ─────────────────────────────────────────────────────────
// kindOf, kindsPresent and countKinds, for every length around the limits, every source, and with and without "unclear".
function aisort() {
  const minutes = [undefined, null, 0, -5, 1, 5, 14, 15, 16, 30, 59, 60, 61, 120, 1440];
  const kinds = minutes.flatMap((m) => [undefined, null, 'ai', 'user'].flatMap((source) => [false, true].map((vague) => {
    const task = { id: 'a', ...(m === undefined ? {} : { duration_min: m }), ...(source === undefined ? {} : { duration_source: source }) };
    const unclear = vague ? ['x', 'a'] : ['x'];
    return { task, unclear, expect: kindOf(task, new Set(unclear)) };
  })));
  const dice = chance(87);
  const counts = Array.from({ length: 40 }, (_, k) => {
    const tasks = Array.from({ length: k % 8 }, (_, i) => ({ id: `t${i}`, duration_min: dice.pick(minutes) ?? null, duration_source: dice.pick([null, 'ai', 'ai', 'user']) }));
    const unclear = tasks.filter(() => dice.below(3) === 0).map((x) => x.id);
    const set = new Set(unclear);
    const present = kindsPresent(tasks, set);
    return { tasks, unclear, expect: { ...countKinds(tasks, set), present: KINDS.filter((x) => present.has(x)) } };
  });
  return { smallMax: SMALL_MAX, bigMin: BIG_MIN, order: KINDS, kinds, counts };
}

const MODULES = {
  today: { source: 'public/today.js', build: today },
  repeat: { source: 'public/repeat.js', build: repeat, compact: true },
  lapse: { source: 'public/lapse.js', build: lapse, compact: true },
  quickdate: { source: 'public/quickdate.js', build: quickdate, compact: true },
  markdown: { source: 'public/markdown.js', build: markdown, compact: true },
  lists: { source: 'public/lists.js', build: lists, compact: true },
  badge: { source: 'public/badge.js', build: badge, compact: true },
  review: { source: 'public/review.js', build: review, compact: true },
  clock: { source: 'public/clock.js', build: clock, compact: true },
  calendar: { source: 'public/calendar.js', build: calendar, compact: true },
  agenda: { source: 'public/calendar.js', build: agendas, compact: true },
  weekgrid: { source: 'public/agendagrid.js and public/planner.js', build: weekgrid, compact: true },
  ics: { source: 'public/ics.js', build: ics, compact: true },
  aisort: { source: 'public/aisort.js', build: aisort, compact: true },
  collation: { source: 'Intl.Collator and localeCompare, as public/lists.js and public/calendar.js use them', build: collation, compact: true },
};

/**
 * A fixture as text with one case per line. Everything outside ASCII is written as \uXXXX, so that a no-break space or
 * a byte order mark in an input can be seen.
 * @param {Record<string, unknown>} file
 * @returns {string}
 */
function compactText(file) {
  const one = (v) => JSON.stringify(v).replace(/[\u007f-\uffff]/g, (ch) => '\\u' + ch.charCodeAt(0).toString(16).padStart(4, '0'));
  const entry = ([key, value]) => `  ${one(key)}: ${Array.isArray(value) ? `[\n${value.map((c) => '    ' + one(c)).join(',\n')}\n  ]` : one(value)}`;
  return `{\n${Object.entries(file).map(entry).join(',\n')}\n}\n`;
}

/**
 * Every fixture, by module name, as the text of its file.
 * @returns {Record<string, string>}
 */
export function fixtures() {
  /** @type {Record<string, string>} */
  const out = {};
  for (const [name, m] of Object.entries(MODULES)) {
    const note = `Generated by tools/golden.mjs from ${m.source}. Do not edit: change the script and run it again.`;
    const file = { note, source: m.source, ...m.build() };
    out[name] = m.compact ? compactText(file) : JSON.stringify(file, null, 2) + '\n';
  }
  return out;
}

async function main() {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const { fileURLToPath } = await import('node:url');
  if (process.argv.includes('--collation')) {
    const file = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', COLLATION_TABLE);
    fs.writeFileSync(file, collationTable());
    console.log(`wrote ${path.relative(process.cwd(), file)}`);
    return;
  }
  const dir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', FIXTURE_DIR);
  const check = process.argv.includes('--check');
  let stale = 0;
  for (const [name, text] of Object.entries(fixtures())) {
    const file = path.join(dir, `${name}.json`);
    const old = fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : null;
    if (old === text) continue;
    stale++;
    if (check) { console.error(`stale: ${path.relative(process.cwd(), file)} (run: node tools/golden.mjs)`); continue; }
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(file, text);
    console.log(`wrote ${path.relative(process.cwd(), file)}`);
  }
  if (check && stale) process.exit(1);
  if (!stale) console.log('golden fixtures are up to date');
}

if (typeof process !== 'undefined' && /golden\.mjs$/.test(process.argv?.[1] ?? '')) {
  main().catch((err) => { console.error(err); process.exit(1); });
}
