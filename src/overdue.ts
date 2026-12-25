import type { Env } from './index';
import { loadUserPrefs, userSettingStmt, type InstallPrefs, type UserPrefs } from './prefs';
import { overduePayload, postWebhook, pushRound, stillDue, type Sender } from './push';
import { inZone, type Zone } from './time';
import { zonedParts, zonedToUtc } from '../public/repeat.js';
import { waitingTasks } from './condall';

/** Hoogstens zoveel meldingen per persoon per dag; de oudste verlopen taken eerst. */
export const MAX_OVERDUE = 10;

/**
 * Hoogstens zoveel mensen per ronde (elke minuut). Per persoon kost een ronde een paar D1-queries per melding; wie
 * niet past, is de volgende minuut aan de beurt.
 */
export const MAX_OVERDUE_USERS = 10;

/** De rijen van `user_settings` die deze ronde gebruikt (zone en standaardtijd, tijd, dag, voortgang, webhook). */
const OVERDUE_KEYS = ['timezone', 'reminder_time', 'overdue_time', 'overdue_day', 'overdue_sent', 'fallback_webhook'];

const pad = (n: number) => String(n).padStart(2, '0');
const ymd = (y: number, m: number, d: number) => {
  const t = new Date(Date.UTC(y, m - 1, d)); // rekent een dag over de maandgrens goed door
  return `${t.getUTCFullYear()}-${pad(t.getUTCMonth() + 1)}-${pad(t.getUTCDate())}`;
};

/** De lokale datum, de klok (HH:MM) en het begin van vandaag (UTC) in de zone van `z`. */
export function localNow(z: Zone, ms: number): { day: string; tomorrow: string; clock: string; startOfDay: string } {
  return inZone(z, () => {
    const p = zonedParts(ms);
    return {
      day: ymd(p.y, p.m, p.d),
      tomorrow: ymd(p.y, p.m, p.d + 1),
      clock: `${pad(p.h)}:${pad(p.mi)}`,
      startOfDay: new Date(zonedToUtc(p.y, p.m, p.d, 0, 0)).toISOString(),
    };
  });
}

type Row = { id: string; title: string; description: string; repeat_at: string | null; remind_at: string; user_id: string; parent_id: string | null; loc_lat: number | null; loc_notified: number };

/** Waarde van `overdue_next` voor iemand die de ronde uit heeft: komt nooit aan de beurt (tot hij hem weer aanzet). */
export const NEVER = '9999';
/** Hoeveel mensen met een bereikt `overdue_next` één ronde hoogstens bekijkt (de meesten krijgen alleen een nieuw moment). */
const MAX_CANDIDATES = 100;

/** Het UTC-moment (ISO) van `clock` (HH:MM) op dag `day` (YYYY-MM-DD) in de zone van `z`. */
function momentOn(z: Zone, day: string, clock: string): string {
  const [y, m, d] = day.split('-').map(Number);
  const [h, mi] = clock.split(':').map(Number);
  return inZone(z, () => new Date(zonedToUtc(y, m, d, h, mi)).toISOString());
}

/** Zo lang is iemand geclaimd door een ronde; breekt die af, dan probeert een volgende ronde het daarna opnieuw. */
const LEASE_MS = 15 * 60_000;
/** Zo vaak begint een ronde hoogstens opnieuw voor wie een melding door een fout miste. */
const MAX_TRIES = 15;

/** Hoe ver de ronde van `day` kwam (rij `overdue_sent`, alleen zolang hij niet klaar is): de taken die al gemeld zijn. */
type Progress = { day: string; ids: string[]; tries: number };
function progressOf(raw: string | undefined, day: string): Progress {
  try {
    const p = JSON.parse(raw ?? '') as Progress;
    if (p.day === day && Array.isArray(p.ids)) return { day, ids: p.ids, tries: Number(p.tries) || 0 };
  } catch { /* geen of een kapotte rij: opnieuw beginnen */ }
  return { day, ids: [], tries: 0 };
}

/** Zet `overdue_next` alleen als er nog `from` staat: een andere tijd of zone (triggers) of een andere ronde gaat voor. */
const moveNextStmt = (db: D1Database, userId: string, from: string, to: string) =>
  db.prepare("UPDATE user_settings SET value = ?3 WHERE user_id = ?1 AND key = 'overdue_next' AND value = ?2 RETURNING user_id").bind(userId, from, to);

/**
 * Dagelijkse ronde: wie zijn tijd (`overdue_time`, standaard 09:00) vandaag gepasseerd heeft en nog niet aan de beurt
 * was, krijgt per verlopen taak een melding (eigen taken en geaccepteerde gedeelde). Verlopen = een moment vóór het
 * begin van vandaag in zijn zone. `overdue_day` onthoudt de dag; ook zonder verlopen taken. Neemt geen apparaat de
 * melding aan, dan is er geen tweede poging: morgen komt de volgende ronde.
 *
 * Wie aan de beurt is, staat in `overdue_next` (migratie 0037): het volgende moment in UTC. De ronde draait elke minuut
 * maar leest via de index alleen wie dat moment bereikt heeft; meestal niemand, en dan is het één query die niets
 * leest. Een nieuw account of een andere tijd of tijdzone zet hem (via triggers) op '' = meteen kijken; deze ronde
 * rekent het moment dan uit.
 *
 * Vóór het versturen claimt de ronde iemand door `overdue_next` even vooruit te zetten, zodat twee rondes door elkaar
 * niet dubbel melden. Breekt de ronde af, dan verloopt de claim; `overdue_sent` weet welke taken al gemeld zijn.
 */
export async function runOverdue(env: Env, install: InstallPrefs, send: Sender = pushRound(), now = Date.now()): Promise<void> {
  const db = env.DB;
  const { results: due } = await db.prepare(
    "SELECT user_id, value FROM user_settings WHERE key = 'overdue_next' AND value <= ? ORDER BY value, user_id LIMIT ?",
  ).bind(new Date(now).toISOString(), MAX_CANDIDATES).all<{ user_id: string; value: string }>();
  if (!due.length) return;
  const { results } = await db.prepare(
    `SELECT u.id, u.role, s.key, s.value FROM users u LEFT JOIN user_settings s ON s.user_id = u.id AND s.key IN (${OVERDUE_KEYS.map(() => '?').join(', ')}) ` +
    'WHERE u.id IN (SELECT value FROM json_each(?))',
  ).bind(...OVERDUE_KEYS, JSON.stringify(due.map((r) => r.user_id))).all<{ id: string; role: 'admin' | 'member'; key: string | null; value: string | null }>();
  const byUser = new Map<string, { user: { id: string; role: 'admin' | 'member' }; rows: { key: string; value: string }[] }>();
  for (const r of results) {
    let entry = byUser.get(r.id);
    if (!entry) byUser.set(r.id, (entry = { user: { id: r.id, role: r.role }, rows: [] }));
    if (r.key !== null && r.value !== null) entry.rows.push({ key: r.key, value: r.value });
  }
  let handled = 0;
  // In de volgorde van overdue_next: wie het langst wacht eerst.
  for (const { user_id: id, value: from } of due) {
    const entry = byUser.get(id);
    if (!entry) continue; // de rij hoort bij een account dat net verdwijnt
    const { user, rows } = entry;
    const prefs = await loadUserPrefs(env, user, Promise.resolve(rows));
    if (!prefs.overdueTime) {
      await moveNextStmt(db, id, from, NEVER).run();
      continue;
    }
    const local = localNow(prefs, now);
    if (local.clock < prefs.overdueTime || prefs.overdueDay === local.day) {
      // Nog niet (vandaag later), of vandaag al geweest (dan morgen): alleen het moment onthouden.
      const day = prefs.overdueDay === local.day ? local.tomorrow : local.day;
      await moveNextStmt(db, id, from, momentOn(prefs, day, prefs.overdueTime)).run();
      continue;
    }
    // Hoogstens zoveel mensen per ronde (de limiet van D1 per aanroep); de rest blijft aan de beurt voor de volgende minuut.
    if (handled >= MAX_OVERDUE_USERS) break;
    handled++;
    const progress = progressOf(rows.find((r) => r.key === 'overdue_sent')?.value, local.day);
    await remindPerson(env, install, send, now, id, from, prefs, local, progress)
      .catch((e) => console.error('verlopen: ronde voor een persoon mislukt', (e as Error).message)); // de claim verloopt vanzelf
  }
}

/** De ronde van één persoon: claimen, per verlopen taak een melding, en het volgende moment vastleggen. */
async function remindPerson(env: Env, install: InstallPrefs, send: Sender, now: number, userId: string, from: string, prefs: UserPrefs,
  local: ReturnType<typeof localNow>, progress: Progress): Promise<void> {
  const db = env.DB;
  const lease = new Date(now + LEASE_MS).toISOString();
  if (!(await moveNextStmt(db, userId, from, lease).all()).results.length) return; // een andere ronde is met hem bezig
  const { results } = await db.prepare(
    'SELECT id, title, description, repeat_at, remind_at, user_id, parent_id, loc_lat, loc_notified FROM tasks WHERE done = 0 AND deleted_at IS NULL AND remind_at IS NOT NULL AND remind_at < ? ' +
    "AND (user_id = ? OR COALESCE(parent_id, id) IN (SELECT task_id FROM task_shares WHERE to_user = ? AND status = 'accepted')) " +
    'ORDER BY remind_at LIMIT ?',
  ).bind(local.startOfDay, userId, userId, MAX_OVERDUE).all<Row>();
  const waiting = await waitingTasks(env, results); // condall: wacht na de tijd nog op een plek of trigger (Q-48)
  const seen = new Set(progress.ids);
  // Wat al gemeld is, telt mee voor het maximum per dag (een afgevinkte taak maakt geen plek voor een elfde).
  const tasks = results.filter((t) => !waiting.has(t.id) && !seen.has(t.id)).slice(0, Math.max(0, MAX_OVERDUE - seen.size));
  const save = () => userSettingStmt(db, userId, 'overdue_sent', JSON.stringify({ ...progress, ids: [...seen] })).run();
  let saved = seen.size > 0 || progress.tries > 0;
  let failed = false;
  for (const [i, t] of tasks.entries()) {
    try {
      // Intussen afgevinkt, weg of verzet (een vorige melding van deze ronde kan even duren): overslaan.
      if (!(await stillDue(env, t.id, t.remind_at))) continue;
      const { ok } = await send(env, userId, (locale) => overduePayload(t, locale), install.defaultLocale);
      if (!ok && prefs.fallbackWebhook) await postWebhook(prefs.fallbackWebhook, overduePayload(t, install.defaultLocale));
      seen.add(t.id);
      // Onthouden voor als de ronde hierna afbreekt; na de laatste is hij klaar.
      if (i < tasks.length - 1) { saved = true; await save(); }
    } catch (e) {
      failed = true;
      console.error('verlopen melden mislukt', (e as Error).message);
    }
  }
  if (failed && progress.tries < MAX_TRIES) {
    progress.tries++;
    await save();
    await moveNextStmt(db, userId, lease, new Date(now).toISOString()).run(); // de volgende minuut opnieuw, alleen wat miste
    return;
  }
  await db.batch([
    userSettingStmt(db, userId, 'overdue_day', local.day),
    moveNextStmt(db, userId, lease, momentOn(prefs, local.tomorrow, prefs.overdueTime!)),
    ...(saved ? [db.prepare("DELETE FROM user_settings WHERE user_id = ? AND key = 'overdue_sent'").bind(userId)] : []),
  ]);
}
