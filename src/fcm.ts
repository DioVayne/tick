import { Hono } from 'hono';
import type { AppEnv, Env } from './index';
import { boundKey } from './auth';
import { confirmPassword } from './confirm';
import { HttpError } from './errors';
import { seal, toB64url, validSealKeys, type SealKeys } from './fcmseal';

/**
 * Push naar de native Android-app via Firebase Cloud Messaging (FCM). Een browser krijgt een web push (src/push.ts);
 * de native app heeft geen browser en meldt hier zijn adres bij FCM. `sendToAll` stuurt elk adres van iemand dezelfde
 * inhoud als de web push, als data-bericht: de app bouwt er zelf de melding van.
 *
 * Google kan die inhoud niet lezen (Q-123): `sendFcm` versleutelt hem voor de telefoon (src/fcmseal.ts) en is de enige
 * plek die iets naar FCM stuurt. Een telefoon zonder gemelde sleutel krijgt niets; leesbaar versturen bestaat niet.
 *
 * Het adres ("token" in de tabel en de route) is een installatie-ID van Firebase (FID, `kind: 'fid'`): daar gaat FCM
 * naartoe, registratietokens zijn verouderd. Een registratietoken (`kind: 'token'`) werkt ook nog; het soort bepaalt
 * in welk veld het adres naar FCM gaat.
 *
 * Alles staat uit tot de eigenaar het instelt: zonder FCM_PROJECT_ID, FCM_SENDER_ID, FCM_API_KEY, FCM_APPS en het
 * geheim FCM_PUSH_ACCOUNT bestaat `fcm` niet in GET /api/config, geeft POST /api/push/fcm een 404 en leest of
 * verstuurt niets hier iets. De stappen staan in ARCHITECTURE.md ("Firebase setup (owner)").
 */

/**
 * Wat de app nodig heeft om Firebase te starten (`fcm` in GET /api/config). Geen geheimen: het staat ook in elke APK.
 * `enc: 1`: deze Tick verstuurt alleen versleuteld; zonder dat meldt de app zich niet aan (een oudere server stuurde leesbaar).
 */
export type FcmConfig = { enc: 1; projectId: string; senderId: string; apiKey: string; apps: Record<string, string> };
type ServiceAccount = { clientEmail: string; privateKey: string; keyId: string | null; tokenUri: string };
export type FcmSetup = { config: FcmConfig; account: ServiceAccount };
/** Het soort adres: een installatie-ID van Firebase (veld `fid` bij FCM) of een registratietoken (veld `token`). */
export type FcmKind = 'fid' | 'token';
/** Een gemeld adres met zijn soort, de taal van die app en de sleutels van die telefoon. */
export type FcmToken = { token: string; locale: string | null; kind: FcmKind } & SealKeys;

/** Hoogstens zoveel tokens per persoon (de oudste vervallen): een mens heeft een paar telefoons. */
export const MAX_FCM_TOKENS = 10;
const TOKEN_URI = 'https://oauth2.googleapis.com/token';
const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
const SEND_TIMEOUT_MS = 10_000;
/** Zo lang vóór het verlopen vragen we al een nieuw toegangstoken. */
const EXPIRY_MARGIN_MS = 5 * 60_000;
/** Na een mislukte aanvraag van een toegangstoken zo lang niet opnieuw proberen (anders één mislukte aanvraag per melding). */
const TOKEN_RETRY_MS = 60_000;

const PACKAGE = /^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$/;

/** FCM_APPS: JSON (of al een object) van Android-package naar de app-id van Firebase; null als er geen geldige in staat. */
export function parseFcmApps(raw: unknown): Record<string, string> | null {
  let value = raw;
  if (typeof raw === 'string') {
    try { value = JSON.parse(raw.trim()); } catch { return null; }
  }
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
  const apps: Record<string, string> = {};
  for (const [pkg, id] of Object.entries(value)) {
    if (PACKAGE.test(pkg) && pkg.length <= 200 && typeof id === 'string' && /^\S{1,200}$/.test(id)) apps[pkg] = id;
  }
  return Object.keys(apps).length ? apps : null;
}

/** Het service-account uit het geheim (de JSON die Google als sleutelbestand geeft); null als het niet bruikbaar is. */
export function parseServiceAccount(raw: string | undefined): ServiceAccount | null {
  try {
    const a: unknown = JSON.parse((raw ?? '').trim()); // trim() haalt ook een BOM weg (zoals bij VAPID_PRIVATE_KEY)
    if (!a || typeof a !== 'object' || Array.isArray(a)) return null;
    const { client_email: clientEmail, private_key: privateKey, private_key_id: keyId, token_uri: tokenUri } = a as Record<string, unknown>;
    if (typeof clientEmail !== 'string' || !clientEmail || typeof privateKey !== 'string' || !privateKey.includes('PRIVATE KEY')) return null;
    return {
      clientEmail, privateKey,
      keyId: typeof keyId === 'string' && keyId ? keyId : null,
      tokenUri: typeof tokenUri === 'string' && /^https:\/\/\S+$/.test(tokenUri) ? tokenUri : TOKEN_URI,
    };
  } catch {
    return null;
  }
}

const text = (v: unknown) => (typeof v === 'string' ? v.trim() : typeof v === 'number' ? String(v) : '');

/**
 * De FCM-instellingen van deze Tick, of null zolang er iets ontbreekt of niet klopt: dan staat FCM helemaal uit.
 * Het geheim heette eerst FCM_SERVICE_ACCOUNT. De nieuwe naam is opzet: code van voor de versleuteling (na een
 * terugrol) vindt hem niet en stuurt dan niets, in plaats van leesbare tekst.
 */
export function fcmSetup(env: Env): FcmSetup | null {
  const projectId = text(env.FCM_PROJECT_ID);
  const senderId = text(env.FCM_SENDER_ID);
  const apiKey = text(env.FCM_API_KEY);
  if (!projectId || !senderId || !apiKey) return null;
  const apps = parseFcmApps(env.FCM_APPS);
  const account = apps && parseServiceAccount(env.FCM_PUSH_ACCOUNT);
  return apps && account ? { config: { enc: 1, projectId, senderId, apiKey, apps }, account } : null;
}

const b64urlJson = (value: unknown) => toB64url(new TextEncoder().encode(JSON.stringify(value)));

/** De sleutel uit het PEM-blok (PKCS#8); een geheim dat met letterlijke `\n` is geplakt, werkt ook. */
function pemToDer(pem: string): Uint8Array {
  const b64 = pem.replace(/-----[^-]+-----/g, '').replace(/\\n/g, '').replace(/\s+/g, '');
  return Uint8Array.from(atob(b64), (ch) => ch.charCodeAt(0));
}

/** Het ondertekende verzoek (JWT, RS256) waarmee het service-account een toegangstoken voor FCM vraagt. */
export async function serviceJwt(account: ServiceAccount, nowMs: number): Promise<string> {
  const key = await crypto.subtle.importKey('pkcs8', pemToDer(account.privateKey), { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
  const iat = Math.floor(nowMs / 1000);
  const head = b64urlJson({ alg: 'RS256', typ: 'JWT', ...(account.keyId ? { kid: account.keyId } : {}) });
  const claims = b64urlJson({ iss: account.clientEmail, scope: SCOPE, aud: account.tokenUri, iat, exp: iat + 3600 });
  const signature = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(`${head}.${claims}`));
  return `${head}.${claims}.${toB64url(signature)}`;
}

async function requestAccessToken(account: ServiceAccount, nowMs: number): Promise<{ token: string; expiresIn: number }> {
  const body = new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: await serviceJwt(account, nowMs) });
  const res = await fetch(account.tokenUri, {
    method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: body.toString(), signal: AbortSignal.timeout(SEND_TIMEOUT_MS),
  });
  if (!res.ok) {
    await res.body?.cancel().catch(() => {});
    throw new Error(`toegangstoken: ${res.status}`);
  }
  const data = await res.json<{ access_token?: unknown; expires_in?: unknown }>().catch(() => null);
  if (!data || typeof data.access_token !== 'string' || !data.access_token) throw new Error('toegangstoken: onleesbaar antwoord');
  return { token: data.access_token, expiresIn: typeof data.expires_in === 'number' && data.expires_in > 0 ? data.expires_in : 3600 };
}

/**
 * Toegangstokens per service-account, in het geheugen van deze Worker-instantie (niet in D1: geen schrijfactie per
 * melding, en een toegangstoken hoort niet in de database). Een token is een uur geldig; tot vlak daarvoor gaat elke
 * melding met hetzelfde. Een nieuwe instantie vraagt er één keer een aan.
 */
const accessTokens = new Map<string, { value: Promise<string>; until: number }>();

/** Voor tests: vergeet de bewaarde toegangstokens. */
export const clearFcmTokenCache = () => accessTokens.clear();

/** Een geldig toegangstoken voor FCM: bewaard, of nieuw aangevraagd. Wie tegelijk vraagt, wacht op dezelfde aanvraag. */
export function accessToken(account: ServiceAccount): Promise<string> {
  const id = `${account.tokenUri}\n${account.clientEmail}\n${account.privateKey}`;
  const now = Date.now();
  const hit = accessTokens.get(id);
  if (hit && hit.until > now) return hit.value;
  const entry = { value: Promise.resolve(''), until: Infinity }; // loopt nog: iedereen wacht op deze
  entry.value = requestAccessToken(account, now).then(
    ({ token, expiresIn }) => {
      entry.until = now + expiresIn * 1000 - EXPIRY_MARGIN_MS;
      return token;
    },
    (e) => {
      entry.until = Date.now() + TOKEN_RETRY_MS;
      throw e;
    },
  );
  entry.value.catch(() => {}); // wie niet wacht, laat geen onafgehandelde fout achter
  accessTokens.set(id, entry);
  return entry.value;
}

/** De foutcode van FCM uit een foutantwoord (`UNREGISTERED`, `SENDER_ID_MISMATCH`, …), of anders de status; '' als die er niet is. */
function fcmErrorCode(body: string): string {
  try {
    const error = (JSON.parse(body) as { error?: { status?: unknown; details?: unknown } } | null)?.error;
    const details = Array.isArray(error?.details) ? (error.details as { errorCode?: unknown }[]) : [];
    const code = details.find((d) => typeof d?.errorCode === 'string')?.errorCode;
    return typeof code === 'string' ? code : typeof error?.status === 'string' ? error.status : '';
  } catch {
    return '';
  }
}

/**
 * Stuurt één data-bericht naar één adres (FCM HTTP v1), met hoge prioriteit zodat een slapende telefoon het meteen
 * krijgt. `payload` gaat versleuteld in het enige veld `enc`; lukt dat niet, dan gaat er niets uit (`failed`). `ttl`
 * (seconden): zo lang bewaart FCM het voor een telefoon die offline is. `to.kind`: een installatie-ID gaat in het veld
 * `fid`, een registratietoken in `token` (`fid` neemt alleen installatie-ID's aan).
 *
 * `ok` = aangenomen; `gone` = dit adres bestaat niet meer (app verwijderd of afgemeld, of het hoort bij een ander
 * Firebase-project) en kan weg; `failed` = nu niet gelukt. Gooit nooit.
 */
export async function sendFcm(setup: FcmSetup, to: Omit<FcmToken, 'locale'>, payload: object, ttl: number): Promise<'ok' | 'gone' | 'failed'> {
  let enc: string;
  try {
    enc = await seal(to, payload);
  } catch {
    console.warn('fcm: versleutelen mislukt'); // met opzet zonder details: geen sleutel of tekst in het logboek
    return 'failed';
  }
  try {
    const bearer = await accessToken(setup.account);
    const res = await fetch(`https://fcm.googleapis.com/v1/projects/${encodeURIComponent(setup.config.projectId)}/messages:send`, {
      method: 'POST',
      headers: { authorization: `Bearer ${bearer}`, 'content-type': 'application/json' },
      body: JSON.stringify({ message: { [to.kind === 'fid' ? 'fid' : 'token']: to.token, data: { enc }, android: { priority: 'HIGH', ttl: `${Math.max(0, Math.round(ttl))}s` } } }),
      signal: AbortSignal.timeout(SEND_TIMEOUT_MS),
    });
    if (res.ok) {
      await res.body?.cancel().catch(() => {});
      return 'ok';
    }
    const code = fcmErrorCode((await res.text().catch(() => '')).slice(0, 4000));
    if (code === 'UNREGISTERED' || code === 'SENDER_ID_MISMATCH') return 'gone';
    // Toegangstoken geweigerd (ingetrokken sleutel, klok): de volgende melding vraagt een nieuw aan.
    if (res.status === 401) accessTokens.clear();
    console.warn('fcm', res.status, code);
  } catch (e) {
    console.warn('fcm error', (e as Error).message);
  }
  return 'failed';
}

/** De adressen van één persoon waar een melding heen kan (met sleutel), de nieuwste eerst. */
export const fcmTokensOf = async (env: Env, userId: string): Promise<FcmToken[]> =>
  (await env.DB.prepare('SELECT token, locale, kind, p256dh, auth FROM fcm_tokens WHERE user_id = ? AND p256dh IS NOT NULL AND auth IS NOT NULL ORDER BY created_at DESC, token LIMIT ?').bind(userId, MAX_FCM_TOKENS).all<FcmToken>()).results;

/** Het token is weg bij FCM: ook hier weg. */
export const dropFcmToken = (env: Env, token: string) => env.DB.prepare('DELETE FROM fcm_tokens WHERE token = ?').bind(token).run();

/** Een sleutel wordt ingetrokken: de tokens die ermee gemeld zijn, gaan mee. `keyCondition`: een `?` of een subquery op api_keys. */
export const dropKeyFcmTokens = (db: D1Database, keyCondition: string, ...args: unknown[]) =>
  db.prepare(`DELETE FROM fcm_tokens WHERE key_id IN (${keyCondition})`).bind(...args);

/** Een adres bij Firebase (installatie-ID of registratietoken): tekst zonder witruimte, niet te lang. */
const validFcmToken = (raw: unknown): raw is string => typeof raw === 'string' && /^[\x21-\x7e]{20,4096}$/.test(raw);

/**
 * De native app meldt zijn token (POST) of meldt het af (DELETE, bij uitloggen). Met een sleutel of een sessie; het
 * inbox-token komt hier niet (zie de auth in src/index.ts).
 */
export const fcmApi = new Hono<AppEnv>();

fcmApi.post('/', async (c) => {
  const setup = fcmSetup(c.env);
  if (!setup) throw new HttpError(404, 'err.not_found'); // niet ingesteld: de route bestaat niet
  const b = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!b || typeof b !== 'object' || Array.isArray(b)) throw new HttpError(400, 'err.invalid_json');
  // Alleen een app die bij dit Firebase-project hoort: een token van een andere app kan FCM hier niet bezorgen.
  if (!validFcmToken(b.token) || typeof b.app !== 'string' || !Object.hasOwn(setup.config.apps, b.app)) throw new HttpError(400, 'err.invalid_fcm_token');
  // Het soort adres; zonder is het een registratietoken (het veld `token` van FCM neemt voorlopig beide aan).
  const kind = b.kind === undefined ? 'token' : b.kind;
  if (kind !== 'fid' && kind !== 'token') throw new HttpError(400, 'err.invalid_fcm_token');
  // De sleutels waarmee de server voor deze telefoon versleutelt; zonder kan er niets naartoe.
  if (!(await validSealKeys(b.p256dh, b.auth))) throw new HttpError(400, 'err.invalid_fcm_token');
  const auth = c.get('auth');
  // De app meldt zich met zijn sleutel, en dan gaat het adres met die sleutel weg. Vanuit een websessie van de app zou
  // het nergens aan hangen en blijven als de telefoon is verwijderd: dat kan alleen met het wachtwoord.
  if (boundKey(auth)) await confirmPassword(c, b.password);
  const userId = auth.userId;
  const keyId = auth.kind === 'token' ? auth.keyId : null;
  const locale = b.locale === 'en' || b.locale === 'nl' ? b.locale : null;
  const db = c.env.DB;
  await db.batch([
    // Ongewijzigd opnieuw gemeld (de app start, het token is hetzelfde): geen schrijfactie.
    db.prepare(
      'INSERT INTO fcm_tokens (token, user_id, key_id, app, locale, created_at, kind, p256dh, auth) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ' +
      'ON CONFLICT(token) DO UPDATE SET user_id = excluded.user_id, key_id = excluded.key_id, app = excluded.app, ' +
      'locale = COALESCE(excluded.locale, locale), created_at = excluded.created_at, kind = excluded.kind, ' +
      'p256dh = excluded.p256dh, auth = excluded.auth ' +
      'WHERE user_id IS NOT excluded.user_id OR key_id IS NOT excluded.key_id OR app IS NOT excluded.app ' +
      'OR kind IS NOT excluded.kind OR p256dh IS NOT excluded.p256dh OR auth IS NOT excluded.auth OR (excluded.locale IS NOT NULL AND locale IS NOT excluded.locale)',
    ).bind(b.token, userId, keyId, b.app, locale, new Date().toISOString(), kind, b.p256dh, b.auth),
    // Een eigen sleutel is één installatie van de app: een nieuw token vervangt het vorige. (API_TOKEN, 'env-api',
    // kan op meer telefoons staan; daar geldt alleen de grens per persoon.)
    ...(keyId && !keyId.startsWith('env-') ? [db.prepare('DELETE FROM fcm_tokens WHERE key_id = ? AND token != ?').bind(keyId, b.token)] : []),
    db.prepare('DELETE FROM fcm_tokens WHERE user_id = ?1 AND token NOT IN ' +
      '(SELECT token FROM fcm_tokens WHERE user_id = ?1 ORDER BY created_at DESC, token LIMIT ?2)').bind(userId, MAX_FCM_TOKENS),
  ]);
  return c.json({ ok: true });
});

// Afmelden werkt ook als FCM intussen is uitgezet: opruimen mag altijd.
fcmApi.delete('/', async (c) => {
  const b = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!b || typeof b.token !== 'string' || !b.token) throw new HttpError(400, 'err.invalid_fcm_token');
  await c.env.DB.prepare('DELETE FROM fcm_tokens WHERE token = ? AND user_id = ?').bind(b.token, c.get('auth').userId).run();
  return c.json({ ok: true });
});
