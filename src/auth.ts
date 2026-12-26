import type { Env } from './index';
import { hashKey } from './keys';
import { hashPassword, verifyPassword } from './password';
import { setSetting, type InstallPrefs } from './prefs';
import { ADMIN_ID, type User } from './users';

const enc = new TextEncoder();
const DAY_MS = 86_400_000;
export const SESSION_DAYS = 30;
/**
 * Een websessie die de native app met zijn sleutel opende (src/weblogin.ts) leeft kort en wordt niet verlengd: de app
 * vraagt bij elke pagina een nieuwe.
 */
export const APP_SESSION_HOURS = 12;
export const COOKIE = 'tick_session';

function safeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

async function hmac(secret: string, msg: string): Promise<string> {
  const key = await crypto.subtle.importKey('raw', enc.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const sig = new Uint8Array(await crypto.subtle.sign('HMAC', key, enc.encode(msg)));
  return [...sig].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Een in de app gezet wachtwoord (hash) gaat voor. Zonder hash geldt LOGIN_PASSWORD, maar alleen voor de beheerder
 * (ook de noodroute); een lid zonder wachtwoord kan niet inloggen.
 */
export async function passwordOk(env: Env, user: Pick<User, 'role' | 'password_hash'>, password: string): Promise<boolean> {
  if (user.password_hash) return verifyPassword(password, user.password_hash);
  // Zonder hash toch één PBKDF2, zodat de responstijd niet verraadt welk account een hash heeft.
  await dummyVerify(password);
  if (user.role !== 'admin' || !env.LOGIN_PASSWORD) return false; // fail closed
  // Vergelijk via hash zodat lengte niet uitlekt.
  const [a, b] = await Promise.all([hmac('pw', password), hmac('pw', env.LOGIN_PASSWORD)]);
  return safeEqual(a, b);
}

/** Heeft dit account een wachtwoord om te vragen: een eigen, of (alleen de beheerder) LOGIN_PASSWORD? Zie passwordOk. */
export const hasPassword = (env: Env, user: Pick<User, 'role' | 'password_hash'>): boolean =>
  !!user.password_hash || (user.role === 'admin' && !!env.LOGIN_PASSWORD);

let dummyHash: Promise<string> | undefined;

/**
 * Controleert het wachtwoord tegen een vaste dummy-hash (één keer per isolate gemaakt) en geeft altijd false.
 * Voor een onbekend e-mailadres: dan kost een poging even lang als bij een bestaand account.
 */
export async function dummyVerify(password: string): Promise<false> {
  dummyHash ??= hashPassword('tick-dummy-wachtwoord');
  await verifyPassword(password, await dummyHash);
  return false;
}

/** Statement dat de sessieversie van een gebruiker ophoogt (voor een batch). */
export function bumpSessionVersionStmt(db: D1Database, userId: string): D1PreparedStatement {
  return db.prepare('UPDATE users SET session_version = session_version + 1 WHERE id = ?').bind(userId);
}

/** Hoogt de sessieversie van een gebruiker op: logt al zijn bestaande sessies uit. */
export async function bumpSessionVersion(db: D1Database, userId: string): Promise<void> {
  await bumpSessionVersionStmt(db, userId).run();
}

/** Nieuw sessie-id: 16 willekeurige bytes als hex. */
function newSid(): string {
  return [...crypto.getRandomValues(new Uint8Array(16))].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Sessiecookie `exp.userId.version.sid.hmac`; `version` is `users.session_version`, `sid` het sessie-id. Inloggen geeft
 * een nieuw id; verlengen houdt het id (`sid`), zodat "Uitloggen" ook een verlenging die nog onderweg was beëindigt.
 *
 * Met `keyId` (Q-95, een websessie van de native app): `exp.userId.version.sid.keyId.hmac`. Die sessie hangt aan de
 * sleutel waarmee ze gevraagd is (zie `session`), leeft `APP_SESSION_HOURS` en wordt nooit verlengd. Een route die
 * een bestaande sessie een verse cookie geeft (wachtwoord gewijzigd, elders uitgelogd), geeft `boundKey(auth)` mee:
 * anders zou zo'n sessie daar een gewone worden, die blijft werken als de telefoon is verwijderd.
 */
export async function sessionCookie(env: Env, user: Pick<User, 'id' | 'session_version'>, sid = newSid(), keyId?: string): Promise<string> {
  const life = keyId ? APP_SESSION_HOURS * 3_600_000 : SESSION_DAYS * DAY_MS;
  const payload = `${Date.now() + life}.${user.id}.${user.session_version}.${sid}${keyId ? `.${keyId}` : ''}`;
  const token = `${payload}.${await hmac(env.SESSION_SECRET, payload)}`;
  return `${COOKIE}=${token}; Path=/; Max-Age=${life / 1000}; HttpOnly; Secure; SameSite=Lax`;
}

export const clearCookie = `${COOKIE}=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Lax`;

/**
 * Wie de request doet. `inbox` mag alleen POST /api/inbox; `renew` vraagt om een verse sessiecookie (met hetzelfde `sid`).
 * Q-95: `app` bij een sleutel is de sleutel van de native app zelf (`api_keys.app`): die mag alles wat een volledige
 * sleutel mag, en daarnaast een weblink vragen (src/weblogin.ts). `keyId` bij een sessie: de websessie uit zo'n link.
 */
export type Auth =
  | { kind: 'dev'; userId: string }
  | { kind: 'token'; keyId: string; userId: string; app?: true }
  | { kind: 'inbox'; keyId: string; userId: string }
  | { kind: 'session'; userId: string; renew: boolean; sid: string; keyId?: string };

/** De sleutel waar deze sessie aan hangt (een websessie van de native app), anders niets. */
export const boundKey = (auth: Auth | undefined): string | undefined => (auth?.kind === 'session' ? auth.keyId : undefined);

/** Uitkomst van `authorize`; bij een sessie zit de al gelezen gebruiker erbij, zodat de middleware niet opnieuw leest. */
export type Authorized = Auth & { user?: User };

type Cookie = { exp: number; userId: string; version: string; sid: string; keyId?: string };

/**
 * De sessiecookie uit het verzoek, als hij goed ondertekend en niet verlopen is (nog zonder databasecontrole). Cookies
 * van vóór het sessie-id (`exp.userId.version.hmac`) gelden nog; hun id is een stuk van de handtekening, en een
 * verlenging neemt dat over.
 */
async function readCookie(req: Request, env: Env): Promise<Cookie | null> {
  if (!env.SESSION_SECRET) return null;
  const token = req.headers.get('cookie')?.match(new RegExp(`(?:^|; )${COOKIE}=([^;]+)`))?.[1];
  if (!token) return null;
  // Nog oudere cookies (`exp.version.hmac`, zonder gebruiker) hebben een deel te weinig en zijn ongeldig.
  // Zes delen: een websessie van de native app, met de sleutel waar ze aan hangt (zie sessionCookie).
  const parts = token.split('.');
  if (parts.length < 4 || parts.length > 6) return null;
  const sig = parts.pop()!;
  const [exp, userId, version, sid, keyId] = parts;
  if (!exp || !userId || !version || !sig || (parts.length >= 4 && !sid) || (parts.length === 5 && !keyId)) return null;
  if (!(Number(exp) - Date.now() > 0)) return null;
  if (!safeEqual(sig, await hmac(env.SESSION_SECRET, parts.join('.')))) return null;
  return { exp: Number(exp), userId, version, sid: sid ?? `v0${sig.slice(0, 30)}`, ...(keyId ? { keyId } : {}) };
}

/** Is dit sessie-id uitgelogd? Als subquery naast de gebruiker, zodat het geen extra ronde naar D1 kost. */
const ENDED = 'EXISTS (SELECT 1 FROM ended_sessions WHERE sid = ?2) AS session_ended';

/**
 * Bestaat de sleutel van een websessie nog, bij deze gebruiker en als app-sleutel? Ook als subquery naast de gebruiker.
 * Is de sleutel weg (telefoon verwijderd, opnieuw gekoppeld, account opgeruimd), dan is de sessie dat ook.
 */
const KEY_ALIVE = 'EXISTS (SELECT 1 FROM api_keys WHERE id = ?3 AND user_id = ?1 AND app = 1) AS key_alive';

async function session(req: Request, env: Env): Promise<Authorized | null> {
  const cookie = await readCookie(req, env);
  if (!cookie) return null;
  // Een gewone sessie krijgt precies de query van altijd; alleen een websessie van de app kijkt ook naar haar sleutel.
  const row = cookie.keyId
    ? await env.DB.prepare(`SELECT *, ${ENDED}, ${KEY_ALIVE} FROM users WHERE id = ?1`).bind(cookie.userId, cookie.sid, cookie.keyId)
      .first<User & { session_ended: number; key_alive?: number }>()
    : await env.DB.prepare(`SELECT *, ${ENDED} FROM users WHERE id = ?1`).bind(cookie.userId, cookie.sid)
      .first<User & { session_ended: number; key_alive?: number }>();
  if (!row || row.session_ended || String(row.session_version) !== cookie.version) return null;
  if (cookie.keyId && !row.key_alive) return null;
  const { session_ended: _, key_alive: __, ...user } = row;
  if (cookie.keyId) return { kind: 'session', userId: cookie.userId, renew: false, sid: cookie.sid, keyId: cookie.keyId, user };
  // Sliding renewal: na de helft van de looptijd krijgt de browser een nieuwe cookie.
  return { kind: 'session', userId: cookie.userId, renew: cookie.exp - Date.now() < (SESSION_DAYS * DAY_MS) / 2, sid: cookie.sid, user };
}

/**
 * Mag een sessie nog verlengd worden? Vlak vóór het verlengen opnieuw gelezen: is intussen het wachtwoord gewijzigd
 * (andere sessieversie) of is er uitgelogd, dan geen nieuwe cookie (die zou een uitlog ongedaan maken of de verse
 * cookie overschrijven met een oude).
 */
export async function sessionStillCurrent(db: D1Database, userId: string, version: number, sid: string): Promise<boolean> {
  const row = await db.prepare(`SELECT session_version, ${ENDED} FROM users WHERE id = ?1`).bind(userId, sid)
    .first<{ session_version: number; session_ended: number }>();
  return !!row && !row.session_ended && row.session_version === version;
}

/**
 * "Uitloggen" op de server: het sessie-id van de cookie in het verzoek vervalt (ook voor een verlenging die nog onderweg
 * is), tot de langst mogelijke looptijd voorbij is. Andere apparaten blijven ingelogd (geen nieuwe sessieversie).
 */
export async function endSession(req: Request, env: Env): Promise<void> {
  const cookie = await readCookie(req, env);
  if (!cookie) return;
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare('DELETE FROM ended_sessions WHERE expires_at < ?').bind(new Date(now).toISOString()),
    env.DB.prepare('INSERT INTO ended_sessions (sid, user_id, expires_at) VALUES (?, ?, ?) ON CONFLICT (sid) DO UPDATE SET expires_at = excluded.expires_at')
      .bind(cookie.sid, cookie.userId, new Date(now + (SESSION_DAYS + 1) * DAY_MS).toISOString()), // ruim: ook een verlenging van vlak erna
  ]);
}

const USED_EVERY_MS = 3_600_000;

/** Zoekt een sleutel uit de app op zijn hash (unieke index) en markeert hem hoogstens eens per uur als gebruikt. */
async function keyFromDb(env: Env, key: string): Promise<Auth | null> {
  // `SELECT *` en niet de kolommen bij naam: `app` (migratie 0046) mag ontbreken. Dan is geen sleutel een app-sleutel
  // en werkt elke bestaande sleutel gewoon door, ook als de code eerder live staat dan de migratie.
  const row = await env.DB.prepare('SELECT * FROM api_keys WHERE hash = ?').bind(await hashKey(key))
    .first<{ id: string; kind: 'full' | 'inbox'; last_used_at: string | null; user_id: string; app?: number }>();
  if (!row) return null;
  // Alleen schrijven als het nodig is: anders kost elke request met een sleutel een D1-schrijfactie.
  if (!(Date.parse(row.last_used_at ?? '') >= Date.now() - USED_EVERY_MS)) {
    try {
      await env.DB.prepare('UPDATE api_keys SET last_used_at = ? WHERE id = ?').bind(new Date().toISOString(), row.id).run();
    } catch (e) {
      console.warn('last_used_at bijwerken mislukt', e);
    }
  }
  if (row.kind === 'inbox') return { kind: 'inbox', keyId: row.id, userId: row.user_id };
  // Een app-sleutel is een volledige sleutel met `app = 1`; een inbox-sleutel is nooit een app-sleutel.
  return row.app === 1 ? { kind: 'token', keyId: row.id, userId: row.user_id, app: true } : { kind: 'token', keyId: row.id, userId: row.user_id };
}

/** Gebruik van een oude secret staat in `settings`; een mislukte schrijfactie mag het verzoek niet breken. */
async function touchEnv(env: Env, key: string, last: string | null): Promise<void> {
  if (last && Date.parse(last) > Date.now() - USED_EVERY_MS) return;
  try {
    await setSetting(env.DB, key, new Date().toISOString());
  } catch (e) {
    console.warn('gebruik van oude sleutel bijwerken mislukt', e);
  }
}

const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1']);

export async function authorize(req: Request, env: Env, prefs: InstallPrefs): Promise<Authorized | null> {
  // Alleen lokaal: op een echte host doet DEV_AUTH_BYPASS niets, ook als hij per ongeluk gezet is.
  if (env.DEV_AUTH_BYPASS === '1' && LOCAL_HOSTS.has(new URL(req.url).hostname)) return { kind: 'dev', userId: ADMIN_ID };
  const bearer = req.headers.get('authorization')?.match(/^Bearer (.+)$/i)?.[1];
  if (bearer) {
    // Sleutels uit de app beginnen met tick_; oude secrets niet, die slaan de query over.
    if (bearer.startsWith('tick_')) {
      const found = await keyFromDb(env, bearer);
      if (found) return found;
    }
    if (env.API_TOKEN && !prefs.envApiTokenOff && safeEqual(bearer, env.API_TOKEN)) {
      await touchEnv(env, 'env_api_token_used', prefs.envApiTokenUsed);
      return { kind: 'token', keyId: 'env-api', userId: ADMIN_ID };
    }
    if (env.INBOX_TOKEN && !prefs.envInboxTokenOff && safeEqual(bearer, env.INBOX_TOKEN)) {
      await touchEnv(env, 'env_inbox_token_used', prefs.envInboxTokenUsed);
      return { kind: 'inbox', keyId: 'env-inbox', userId: ADMIN_ID };
    }
  }
  return session(req, env);
}
