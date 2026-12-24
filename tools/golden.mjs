// Golden fixtures for the native Android app (docs/native-plan.md, "Logic parity").
//
// The rules Tick shares between the PWA, the server and the app live in pure JavaScript modules in public/. The app has
// a Kotlin port of each in android/logic. This script runs the JavaScript originals over a fixed set of inputs and
// writes inputs + answers to android/logic/src/test/resources/golden/<module>.json (committed). The Kotlin tests read
// those files and must give the same answers; test/golden.test.ts fails when the committed files are stale.
//
//   node tools/golden.mjs           write the fixtures
//   node tools/golden.mjs --check   exit 1 when a committed fixture differs from what the JavaScript gives now
//
// Adding a module: write a function like today() below that returns { cases… }, add it to MODULES, run the script,
// and read the file in a Kotlin test with Golden.load("<module>") (android/logic/src/test/.../Golden.kt).
//
// Dates for clock changes are well in the past on purpose, so that Node, the Workers runtime (vitest) and Java agree on
// the time zone rules: each carries its own copy of the tz database, and a rule for a recent or coming date can differ
// between copies (tzdata 2026f moved Cuba's clock change of November 2026 after the fact; Node still had 2026e).

import { getTimeZone, setTimeZone } from '../public/repeat.js';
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

// public/today.js → nl.detussenpartij.tick.logic.Today
function today() {
  const AMS = 'Europe/Amsterdam';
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

const MODULES = { today: { source: 'public/today.js', build: today } };

/**
 * Every fixture, by module name, as the text of its file.
 * @returns {Record<string, string>}
 */
export function fixtures() {
  /** @type {Record<string, string>} */
  const out = {};
  for (const [name, m] of Object.entries(MODULES)) {
    const note = `Generated by tools/golden.mjs from ${m.source}. Do not edit: change the script and run it again.`;
    out[name] = JSON.stringify({ note, source: m.source, ...m.build() }, null, 2) + '\n';
  }
  return out;
}

async function main() {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const { fileURLToPath } = await import('node:url');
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
