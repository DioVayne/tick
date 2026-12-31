import type { Env } from './index';
import type { User } from './users';
import { normLocale, parseAcceptLanguage, pickLocale } from '../public/i18n.js';
import { DAY_RESET } from '../public/lapse.js';

/** Instellingen van de hele installatie: een rij in `settings` gaat voor de config (wrangler.jsonc), die dient als terugval. */
export type InstallPrefs = {
  defaultLocale: 'en' | 'nl';
  envApiTokenOff: boolean;
  envInboxTokenOff: boolean;
  /** Wanneer de oude secrets voor het laatst werden gebruikt (hoogstens eens per uur bijgewerkt). */
  envApiTokenUsed: string | null;
  envInboxTokenUsed: string | null;
};

/** Instellingen van één persoon: een rij in `user_settings` gaat voor de config, die dient als terugval. */
export type UserPrefs = {
  timeZone: string;
  reminderTime: string;
  /** Tijd (HH:MM) voor de dagelijkse melding van verlopen taken; null = uit. */
  overdueTime: string | null;
  /**
   * Q-50: de dagwissel (HH:MM, standaard 04:00): een herhalende taak in de stand "alles" die nog wacht, verloopt dan en
   * schuift door naar de volgende keer (src/lapse.ts). Rij `day_reset`.
   */
  dayReset: string;
  /** Lokale datum (YYYY-MM-DD) waarop de verlopen taken voor het laatst zijn gemeld. */
  overdueDay: string | null;
  weekStart: 'mon' | 'sun';
  fallbackWebhook: string | null;
  fallbackFromEnv: boolean;
  /** Er staat een rij `fallback_webhook` (ook '' = uit): die gaat voor FALLBACK_WEBHOOK. */
  fallbackOverride: boolean;
  /** FALLBACK_WEBHOOK is gezet en geldt voor deze persoon (alleen de beheerder; alleen ja/nee, de URL is een secret). */
  fallbackEnvSet: boolean;
  /** Versie van de achtergrondfoto (zie background.ts), null als er geen is. */
  background: string | null;
  /** Rijmodus: groter scherm als de PWA merkt dat je rijdt (public/drive.js). Standaard aan; de rij `drive_mode` = 'off' zet hem uit. */
  driveMode: boolean;
  /** Tickmanager (de ronde langs oude taken): standaard aan; de rij `tickmanager` = 'off' zet hem uit. */
  tickmanager: boolean;
  /** Een nieuwe taak is "oud" na zoveel dagen (1-365, standaard 14); rij `review_new_days`. */
  reviewNewDays: number;
  /** Een al bekeken taak komt na zoveel dagen terug (1-365, standaard 30); rij `review_seen_days`. */
  reviewSeenDays: number;
  /**
   * Q-91: wat je ziet bij afvinken (public/celebrate.js): confetti (standaard, geen rij), diertjes, pixelpret of niets.
   * Rij `celebration` = 'animals' | 'pixel' | 'off'.
   */
  celebration: Celebration;
  /** Nieuwste versie van "Wat is er nieuw" (YYYY-MM-DD) die deze persoon zag (public/whatsnew.js); null = nog geen rij. */
  newsSeen: string | null;
};

export type Prefs = InstallPrefs & UserPrefs;

/** Q-91: de keuzes voor het feestje bij afvinken; 'confetti' is de standaard (geen rij). */
export const CELEBRATIONS = ['confetti', 'animals', 'pixel', 'off'] as const;
export type Celebration = typeof CELEBRATIONS[number];
export const validCelebration = (v: unknown): v is Celebration => typeof v === 'string' && (CELEBRATIONS as readonly string[]).includes(v);

/** Een termijn in hele dagen (1-365); alles anders (kapotte rij) geeft de standaard. */
const days = (v: string | undefined, def: number): number => {
  const n = Number(v);
  return v !== undefined && /^\d+$/.test(v) && n >= 1 && n <= 365 ? n : def;
};

export const validZone = (tz: string | undefined | null): tz is string => {
  if (!tz) return false;
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: tz });
    return true;
  } catch {
    return false;
  }
};

/** Een dag als YYYY-MM-DD. */
export const validDay = (s: string | undefined | null): s is string => !!s && /^\d{4}-\d{2}-\d{2}$/.test(s);

export const validTime = (s: string | undefined | null): s is string => !!s && /^([01]\d|2[0-3]):[0-5]\d$/.test(s);

/** Leest de instellingen van de installatie met één query en valideert wat er staat. */
export async function loadInstallPrefs(env: Env): Promise<InstallPrefs> {
  const { results } = await env.DB.prepare('SELECT key, value FROM settings').all<{ key: string; value: string }>();
  return installPrefsFrom(env, new Map(results.map((r) => [r.key, r.value])));
}

/** De instellingen van de installatie uit de rijen van `settings`; zonder rijen alleen wat de config zegt. */
export function installPrefsFrom(env: Pick<Env, 'LOCALE'>, row = new Map<string, string>()): InstallPrefs {
  return {
    defaultLocale: normLocale(row.get('default_locale') || env.LOCALE),
    envApiTokenOff: row.get('env_api_token_off') === '1',
    envInboxTokenOff: row.get('env_inbox_token_off') === '1',
    envApiTokenUsed: row.get('env_api_token_used') || null,
    envInboxTokenUsed: row.get('env_inbox_token_used') || null,
  };
}

type SettingRow = { key: string; value: string };

/** De rijen van `user_settings` van één persoon; los te starten, zodat de auth ze al kan ophalen terwijl hij de sessie controleert. */
export async function userSettingRows(db: D1Database, userId: string): Promise<SettingRow[]> {
  return (await db.prepare('SELECT key, value FROM user_settings WHERE user_id = ?').bind(userId).all<SettingRow>()).results;
}

/** De zone van een persoon uit de waarde van zijn rij `timezone`: die, anders de zone van deze Tick, anders UTC. */
export const zoneOf = (env: Env, row: string | undefined): string => (validZone(row) ? row : validZone(env.TIMEZONE) ? env.TIMEZONE : 'UTC');

/**
 * Leest de instellingen van één persoon met één query (of met `rows` als die al onderweg zijn). Volgorde: rij, dan config, dan de ingebouwde standaard.
 * FALLBACK_WEBHOOK hoort bij de beheerder: voor een lid telt hij nooit.
 */
export async function loadUserPrefs(env: Env, user: Pick<User, 'id' | 'role'>, rows?: Promise<SettingRow[]>): Promise<UserPrefs> {
  const results = await (rows ?? userSettingRows(env.DB, user.id));
  const row = new Map(results.map((r) => [r.key, r.value]));
  const zone = row.get('timezone');
  const time = row.get('reminder_time');
  const overdue = row.get('overdue_time');
  const envHook = user.role === 'admin' ? env.FALLBACK_WEBHOOK || null : null;
  // Een rij gaat voor de secret, ook een lege (= uit); zonder rij geldt FALLBACK_WEBHOOK (alleen voor de beheerder).
  const override = row.has('fallback_webhook');
  return {
    timeZone: zoneOf(env, zone),
    reminderTime: validTime(time) ? time : '09:00',
    overdueTime: overdue === 'off' ? null : validTime(overdue) ? overdue : '09:00',
    dayReset: validTime(row.get('day_reset')) ? row.get('day_reset')! : DAY_RESET,
    overdueDay: row.get('overdue_day') || null,
    weekStart: row.get('week_start') === 'sun' ? 'sun' : 'mon',
    fallbackWebhook: (override ? row.get('fallback_webhook') : envHook) || null,
    fallbackFromEnv: !override && !!envHook,
    fallbackOverride: override,
    fallbackEnvSet: !!envHook,
    background: env.FILES ? row.get('background') || null : null,
    driveMode: row.get('drive_mode') !== 'off',
    tickmanager: row.get('tickmanager') !== 'off',
    reviewNewDays: days(row.get('review_new_days'), 14),
    reviewSeenDays: days(row.get('review_seen_days'), 30),
    celebration: validCelebration(row.get('celebration')) ? row.get('celebration') as Celebration : 'confetti',
    newsSeen: validDay(row.get('news_seen')) ? row.get('news_seen')! : null,
  };
}

/** Statement voor een instelling van een persoon (voor een batch); `null` verwijdert de rij, zodat de config weer geldt. */
export function userSettingStmt(db: D1Database, userId: string, key: string, value: string | null): D1PreparedStatement {
  if (value === null) return db.prepare('DELETE FROM user_settings WHERE user_id = ? AND key = ?').bind(userId, key);
  return db.prepare('INSERT INTO user_settings (user_id, key, value) VALUES (?, ?, ?) ON CONFLICT(user_id, key) DO UPDATE SET value = excluded.value')
    .bind(userId, key, value);
}

/** Statement voor een instelling van de installatie (voor een batch); `null` verwijdert de rij, zodat de config weer geldt. */
export function settingStmt(db: D1Database, key: string, value: string | null): D1PreparedStatement {
  if (value === null) return db.prepare('DELETE FROM settings WHERE key = ?').bind(key);
  return db.prepare('INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value').bind(key, value);
}

/** Zet een instelling van de installatie; `null` verwijdert de rij, zodat de config weer geldt. */
export async function setSetting(db: D1Database, key: string, value: string | null): Promise<void> {
  await settingStmt(db, key, value).run();
}

/** Taal van een request: cookie `tick_lang` (en|nl), dan Accept-Language, dan de standaardtaal van de installatie. */
export function requestLocale(req: Request, defaultLocale: 'en' | 'nl'): 'en' | 'nl' {
  const cookie = /(?:^|;\s*)tick_lang=([^;]*)/.exec(req.headers.get('cookie') ?? '')?.[1];
  if (cookie === 'en' || cookie === 'nl') return cookie;
  return headerLocale(req, defaultLocale);
}

/** Alleen de taal die de browser vraagt, zonder een cookie te lezen (src/appmap.ts). */
export function headerLocale(req: Request, defaultLocale: 'en' | 'nl'): 'en' | 'nl' {
  return pickLocale(parseAcceptLanguage(req.headers.get('accept-language'))) ?? defaultLocale;
}
