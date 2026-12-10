import type { Env } from './index';
import { loadUserPrefs } from './prefs';
import { inZone } from './time';
import { stampSql } from './fieldtime';
import { ROW_HELD, ROW_TASKS, waitingTasks } from './condall';
import { nextOccurrence } from '../public/repeat.js';
import { LAPSE_GAP_MS, lapseAt, openAfter } from '../public/lapse.js';

/**
 * Q-50: een gemiste dag vervalt. Een herhalende hoofdtaak in de stand "alles" (tijd én plek of trigger; src/condall.ts)
 * wacht na zijn tijd op de rest (`cond_wait`, Q-48). Gebeurde die rest niet vóór de dagwissel van de eigenaar
 * (instelling `day_reset`, standaard 04:00, in zijn zone; public/lapse.js: de eerste dagwissel minstens LAPSE_GAP_MS na
 * de keer), dan schuift de taak door naar de volgende keer, zoals afvinken het zou doen maar zonder af te vinken:
 * geen done_at, geen melding "afgevinkt", subtaken blijven zoals ze zijn, geen ongedaan-maakstand. Wie thuiskomt op dag
 * 4 om 10:00 krijgt zo pas een melding om 18:00 (als hij dan thuis is), niet meteen voor de keer van dag 1.
 *
 * - Alleen taken die nog wachten: meldde de taak deze keer al (plek gemeld, trigger afgegaan), dan is het een gewone
 *   herinnering die rood wordt en blijft staan tot je hem afvinkt. Gewone herhalende taken (alleen een tijd) en taken
 *   zonder ritme blijven zoals ze zijn.
 * - De volgende keer is de eerste na de huidige waarvan de eigen dagwissel nog niet voorbij is; die kan al begonnen zijn
 *   (een keer om 02:00 verloopt pas de ochtend erna om 04:00, dus de keer van vandaag 02:00 staat dan nog open).
 * - Verzet je de tijd zelf naar later (remind_at na repeat_at), dan telt die latere tijd.
 * - Geen volgende keer (voorbij de einddatum): de taak blijft wachten.
 * - Telefoon: de app hoort de nieuwe remind_at bij de volgende sync (~15 minuten) en zet de geofence pas weer op die
 *   tijd. Gaat de oude geofence in die tussentijd nog af, dan negeert de server die `location_notified` (zie
 *   staleLocNotified in src/condall.ts), zodat de nieuwe keer blijft wachten.
 */

/** Zoveel taken per ronde; wie niet past, komt de volgende ronde aan de beurt (oudste eerst). */
export const MAX_LAPSE = 100;

type Row = {
  id: string; user_id: string; parent_id: string | null; remind_at: string | null; repeat_at: string; repeat_rule: string; repeat_start: string;
  loc_lat: number | null; loc_notified: number;
};

/** De rijen `timezone`, `reminder_time` en `day_reset` van deze mensen, als instellingen (met de standaarden). */
async function zonesOf(env: Env, userIds: string[]) {
  const { results } = await env.DB.prepare(
    "SELECT user_id, key, value FROM user_settings WHERE key IN ('timezone', 'reminder_time', 'day_reset') AND user_id IN (SELECT value FROM json_each(?))",
  ).bind(JSON.stringify(userIds)).all<{ user_id: string; key: string; value: string }>();
  return new Map(await Promise.all(userIds.map(async (id) =>
    [id, await loadUserPrefs(env, { id, role: 'member' }, Promise.resolve(results.filter((r) => r.user_id === id)))] as const)));
}

/**
 * De volgende keer na `cur` (ms) die op `now` nog niet vervallen is (zijn dagwissel valt na `now`), of null als het ritme
 * ophoudt. Eén stap, ook voor een ritme per uur of minuut: zie openAfter. Rekent in de zone die inZone gezet heeft.
 */
export function nextOpen(rule: string, start: string, cur: number, reset: string, now: number): string | null {
  return nextOccurrence(rule, start, Math.max(cur, openAfter(now, reset)));
}

/** Cron-stap (src/index.ts, cronSteps): laat de gemiste keren van wachtende herhalende "én"-taken vervallen. */
export async function runLapse(env: Env, now = Date.now()): Promise<number> {
  // Kandidaten: herhalende open hoofdtaken in `condall:tasks` waarvan de keer minstens LAPSE_GAP_MS voorbij is en die
  // nog niet meldden (met een plek: loc_notified = 0; zonder plek, tijd + trigger: geen hatrigger_fired voor deze keer).
  // waitingTasks hieronder beslist precies.
  const { results } = await env.DB.prepare(
    `SELECT t.id, t.user_id, t.parent_id, t.remind_at, t.repeat_at, t.repeat_rule, t.repeat_start, t.loc_lat, t.loc_notified
     FROM user_settings s
     JOIN json_each(CASE WHEN json_valid(s.value) THEN s.value ELSE '{}' END) j
     JOIN tasks t ON t.id = j.key AND t.user_id = s.user_id
     WHERE s.key = ? AND j.type = 'true'
       AND t.done = 0 AND t.deleted_at IS NULL AND t.parent_id IS NULL
       AND t.repeat_rule IS NOT NULL AND t.repeat_start IS NOT NULL AND t.repeat_at IS NOT NULL AND t.remind_at IS NOT NULL
       AND MAX(t.repeat_at, t.remind_at) <= ?
       AND (CASE WHEN t.loc_lat IS NOT NULL THEN t.loc_notified = 0
            ELSE NOT EXISTS (SELECT 1 FROM hatrigger_fired f WHERE f.task_id = t.id AND f.rep IS t.repeat_at) END)
     ORDER BY t.repeat_at LIMIT ?`,
  ).bind(ROW_TASKS, new Date(now - LAPSE_GAP_MS).toISOString(), MAX_LAPSE).all<Row>();
  if (!results.length) return 0;
  const waiting = await waitingTasks(env, results.map((r) => ({ ...r, repeat_at: r.repeat_at })));
  const rows = results.filter((r) => waiting.has(r.id));
  if (!rows.length) return 0;
  const prefs = await zonesOf(env, [...new Set(rows.map((r) => r.user_id))]);
  const ts = new Date(now).toISOString();
  const stmts: D1PreparedStatement[] = [];
  let moved = 0;
  for (const t of rows) {
    const p = prefs.get(t.user_id)!;
    const occ = Math.max(Date.parse(t.repeat_at), Date.parse(t.remind_at!));
    const next = inZone(p, () => (lapseAt(occ, p.dayReset) <= now ? nextOpen(t.repeat_rule, t.repeat_start, occ, p.dayReset, now) : null));
    if (next === null) continue;
    moved++;
    stmts.push(
      // Alleen als hij nog precies zo staat (niet intussen afgevinkt, verzet of gemeld).
      env.DB.prepare('UPDATE tasks SET remind_at = ?1, repeat_at = ?1, notified = 0, loc_notified = 0, repeat_prev = NULL, updated_at = ?2' +
        `${stampSql(['remind'], ts)} WHERE id = ?3 AND done = 0 AND deleted_at IS NULL AND repeat_at = ?4 AND remind_at = ?5 AND loc_notified = ?6`)
        .bind(next, ts, t.id, t.repeat_at, t.remind_at, t.loc_notified),
      // De volgende keer meldt de plek weer bij iedereen die de taak deelt.
      env.DB.prepare('UPDATE task_shares SET loc_notified = 0 WHERE task_id = ? AND loc_notified = 1 AND EXISTS (SELECT 1 FROM tasks WHERE id = ? AND repeat_at = ? AND updated_at = ?)')
        .bind(t.id, t.id, next, ts),
      // Een onthouden trigger van de vervallen keer telt al niet meer (andere `rep`): opruimen, maar alleen die.
      env.DB.prepare(`UPDATE user_settings SET value = json_remove(value, '$."' || ?3 || '"') WHERE user_id = ?1 AND key = ?2 AND json_valid(value)`
        + ` AND json_extract(value, '$."' || ?3 || '".rep') IS ?4`).bind(t.user_id, ROW_HELD, t.id, t.repeat_at),
    );
  }
  if (stmts.length) await env.DB.batch(stmts);
  return moved;
}
