import { Hono } from 'hono';
import type { AppEnv } from './index';
import { boundKey, type Auth } from './auth';
import { confirmPassword } from './confirm';
import { HttpError } from './errors';
import { sessionOnly, sessionOrApp } from './guards';
import { settingStmt, userSettingStmt, validCelebration, validDay, type Prefs } from './prefs';
import { postWebhook } from './push';
import { shiftWallClock } from './time';
import { translate } from '../public/i18n.js';
import { DAY_RESET } from '../public/lapse.js';

export const settingsApi = new Hono<AppEnv>();
// Q-95: de instellingen lezen en wijzigen mag ook met de sleutel van de native app (die heeft er eigen schermen voor).
// Al het andere onder /api/settings blijft alleen voor een sessie; een andere sleutel krijgt overal 403.
settingsApi.use('*', (c, next) =>
  ((c.req.method === 'GET' || c.req.method === 'PATCH') && c.req.path === '/api/settings' ? sessionOrApp : sessionOnly)(c, next));

const MAX_WEBHOOK = 2000;

/** Het antwoord van de API; de URL uit FALLBACK_WEBHOOK is een secret en gaat nooit mee (alleen dat hij er is). */
function view(p: Prefs) {
  const { timeZone, reminderTime, overdueTime, dayReset, weekStart, defaultLocale, fallbackFromEnv, fallbackOverride, fallbackEnvSet, background, driveMode, tickmanager, reviewNewDays, reviewSeenDays, celebration, newsSeen } = p;
  const fallbackWebhook = fallbackFromEnv ? null : p.fallbackWebhook;
  return { timeZone, reminderTime, overdueTime, dayReset, weekStart, defaultLocale, fallbackWebhook, fallbackFromEnv, fallbackOverride, fallbackEnvSet, background, driveMode, tickmanager, reviewNewDays, reviewSeenDays, celebration, newsSeen };
}

const validZone = (tz: unknown): tz is string => {
  if (typeof tz !== 'string' || !tz) return false;
  try {
    new Intl.DateTimeFormat('en', { timeZone: tz });
    return true;
  } catch {
    return false;
  }
};

export function validWebhook(v: unknown): v is string {
  if (typeof v !== 'string' || v.length > MAX_WEBHOOK || !v.startsWith('https://')) return false;
  try {
    return new URL(v).protocol === 'https:';
  } catch {
    return false;
  }
}

/**
 * Statements die de open taken van één gebruiker omzetten naar een andere zone met dezelfde wandklok; afgeronde taken en taken zonder
 * moment blijven staan. Ze gaan in dezelfde batch als de instelling, zodat het alles of niets is.
 */
async function timeZoneShift(db: D1Database, userId: string, from: string, to: string): Promise<D1PreparedStatement[]> {
  const rows = (await db.prepare('SELECT id, remind_at, repeat_start, repeat_at FROM tasks WHERE done = 0 AND user_id = ?').bind(userId).all<{
    id: string; remind_at: string | null; repeat_start: string | null; repeat_at: string | null;
  }>()).results;
  const shift = (v: string | null) => (v === null ? null : shiftWallClock(v, from, to));
  const changed = rows
    .filter((r) => r.remind_at !== null || r.repeat_start !== null || r.repeat_at !== null)
    .map((r) => [r.id, shift(r.remind_at), shift(r.repeat_start), shift(r.repeat_at)]);
  // Eén UPDATE per SHIFT_CHUNK taken (de nieuwe waarden als JSON), zodat de batch klein blijft, hoeveel taken er ook zijn.
  const stmts: D1PreparedStatement[] = [];
  for (let i = 0; i < changed.length; i += SHIFT_CHUNK) {
    stmts.push(db.prepare(
      "UPDATE tasks SET remind_at = json_extract(j.value, '$[1]'), repeat_start = json_extract(j.value, '$[2]'), " +
      "repeat_at = json_extract(j.value, '$[3]'), repeat_prev = NULL FROM json_each(?2) AS j WHERE tasks.id = json_extract(j.value, '$[0]') AND tasks.user_id = ?1",
    ).bind(userId, JSON.stringify(changed.slice(i, i + SHIFT_CHUNK))));
  }
  return stmts;
}

/** Zoveel taken per UPDATE bij een andere tijdzone (ruim binnen de grootte van een parameter in D1). */
const SHIFT_CHUNK = 500;

// Q-95: het adres van de webhook gaat niet mee naar een sleutel; de app toont en wijzigt hem niet.
const viewFor = (auth: Auth, p: Prefs) => (auth.kind === 'token' ? { ...view(p), fallbackWebhook: null } : view(p));

settingsApi.get('/', (c) => c.json(viewFor(c.get('auth'), c.get('prefs'))));

settingsApi.patch('/', async (c) => {
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'err.invalid_json');
  const prefs = c.get('prefs');
  const auth = c.get('auth');
  const userId = auth.userId;
  // Q-95: de sleutel van de native app (sessionOrApp hierboven) wijzigt alleen de instellingen van het eigen account.
  const byKey = auth.kind === 'token';
  const next = { ...prefs };
  // Instellingen van de gebruiker (user_settings) en van de installatie (settings, alleen de beheerder).
  const writes: [string, string | null][] = [];
  const installWrites: [string, string | null][] = [];

  if ('timeZone' in body) {
    if (!validZone(body.timeZone)) throw new HttpError(400, 'err.invalid_timezone');
    next.timeZone = body.timeZone;
    writes.push(['timezone', body.timeZone]);
  }
  if ('reminderTime' in body) {
    if (typeof body.reminderTime !== 'string' || !/^([01]\d|2[0-3]):[0-5]\d$/.test(body.reminderTime)) throw new HttpError(400, 'err.invalid_time');
    next.reminderTime = body.reminderTime;
    writes.push(['reminder_time', body.reminderTime]);
  }
  if ('overdueTime' in body) {
    // null = uit; een tijd (HH:MM) = elke dag op die tijd de verlopen taken melden.
    const v = body.overdueTime as string | null;
    if (v !== null && (typeof v !== 'string' || !/^([01]\d|2[0-3]):[0-5]\d$/.test(v))) throw new HttpError(400, 'err.invalid_time');
    next.overdueTime = v;
    writes.push(['overdue_time', v ?? 'off']);
  }
  if ('dayReset' in body) {
    // Q-50: wanneer een wachtende herhalende "én"-taak verloopt (HH:MM in de eigen zone).
    if (typeof body.dayReset !== 'string' || !/^([01]\d|2[0-3]):[0-5]\d$/.test(body.dayReset)) throw new HttpError(400, 'err.invalid_time');
    next.dayReset = body.dayReset;
    writes.push(['day_reset', body.dayReset === DAY_RESET ? null : body.dayReset]); // de standaard = geen rij
  }
  if ('weekStart' in body) {
    if (body.weekStart !== 'mon' && body.weekStart !== 'sun') throw new HttpError(400, 'err.invalid_week_start');
    next.weekStart = body.weekStart;
    writes.push(['week_start', body.weekStart]);
  }
  if ('driveMode' in body) {
    if (typeof body.driveMode !== 'boolean') throw new HttpError(400, 'err.invalid_drive_mode');
    next.driveMode = body.driveMode;
    writes.push(['drive_mode', body.driveMode ? null : 'off']); // aan = geen rij, de standaard
  }
  if ('tickmanager' in body) {
    if (typeof body.tickmanager !== 'boolean') throw new HttpError(400, 'err.invalid_tickmanager');
    next.tickmanager = body.tickmanager;
    writes.push(['tickmanager', body.tickmanager ? null : 'off']); // aan = geen rij, de standaard
  }
  for (const [field, key] of [['reviewNewDays', 'review_new_days'], ['reviewSeenDays', 'review_seen_days']] as const) {
    if (!(field in body)) continue;
    const v = body[field];
    if (typeof v !== 'number' || !Number.isInteger(v) || v < 1 || v > 365) throw new HttpError(400, 'err.invalid_review_days');
    next[field] = v;
    writes.push([key, String(v)]);
  }
  if ('celebration' in body) {
    // Q-91: het feestje bij afvinken; confetti is de standaard = geen rij.
    if (!validCelebration(body.celebration)) throw new HttpError(400, 'err.invalid_celebration');
    next.celebration = body.celebration;
    writes.push(['celebration', body.celebration === 'confetti' ? null : body.celebration]);
  }
  if ('newsSeen' in body) {
    // "Wat is er nieuw" gezien (public/whatsnew.js): de datum van de nieuwste versie.
    if (typeof body.newsSeen !== 'string' || !validDay(body.newsSeen)) throw new HttpError(400, 'err.invalid_news_seen');
    next.newsSeen = body.newsSeen;
    writes.push(['news_seen', body.newsSeen]);
  }
  if ('defaultLocale' in body) {
    if (c.get('user').role !== 'admin') throw new HttpError(403, 'err.admin_only');
    // Q-95: niet met een websessie van de native app (zie adminOnly in src/guards.ts) en niet met de sleutel van de
    // app zelf: dit geldt voor de hele Tick.
    if (byKey || boundKey(auth)) throw new HttpError(403, 'err.forbidden');
    if (body.defaultLocale !== 'en' && body.defaultLocale !== 'nl') throw new HttpError(400, 'err.invalid_locale');
    next.defaultLocale = body.defaultLocale;
    installWrites.push(['default_locale', body.defaultLocale]);
  }
  if ('fallbackWebhook' in body) {
    // Q-95: niet met een sleutel: wie de webhook wijzigt, stuurt de meldingen van dit account ergens anders heen.
    if (byKey) throw new HttpError(403, 'err.forbidden');
    // Een geplakte URL kan witruimte of een BOM (U+FEFF, uit Windows) meekrijgen; trim() haalt beide weg.
    const v = typeof body.fallbackWebhook === 'string' ? body.fallbackWebhook.trim() : body.fallbackWebhook;
    if (v !== null && v !== '' && !validWebhook(v)) throw new HttpError(400, 'err.invalid_webhook');
    // Een adres zetten vraagt vanuit de native app het wachtwoord: het blijft staan als de telefoon is verwijderd.
    // Uitzetten of herstellen niet: dan gaat er niets naar een nieuw adres.
    if (v) await confirmPassword(c, body.password);
    writes.push(['fallback_webhook', v as string | null]);
    // null wist de rij (de secret geldt weer); '' is een rij die hem uitzet.
    next.fallbackOverride = v !== null;
    next.fallbackFromEnv = v === null && next.fallbackEnvSet;
    // FALLBACK_WEBHOOK telt alleen voor de beheerder; voor een lid is fallbackEnvSet altijd false.
    next.fallbackWebhook = v === null ? (next.fallbackEnvSet && c.env.FALLBACK_WEBHOOK) || null : (v as string) || null;
  }

  // Taken omzetten en instellingen schrijven in één batch: alles of niets. Dezelfde zone nog eens kiezen verschuift niets.
  const db = c.env.DB;
  const stmts = next.timeZone !== prefs.timeZone ? await timeZoneShift(db, userId, prefs.timeZone, next.timeZone) : [];
  for (const [key, value] of writes) stmts.push(userSettingStmt(db, userId, key, value));
  for (const [key, value] of installWrites) stmts.push(settingStmt(db, key, value));
  if (stmts.length) await db.batch(stmts);
  c.set('prefs', next);
  return c.json(viewFor(auth, next));
});

settingsApi.post('/webhook-test', async (c) => {
  const url = c.get('prefs').fallbackWebhook;
  if (!url) throw new HttpError(400, 'err.no_webhook');
  const ok = await postWebhook(url, { title: 'Tick', body: translate(c.get('lang'), 'push.test_body'), url: '/' });
  return c.json({ ok });
});
