import { Hono, type Context } from 'hono';
import type { AppEnv } from './index';
import { sessionCookie } from './auth';
import { HttpError } from './errors';
import { hashKey, newKey } from './keys';
import type { User } from './users';
import { normLocale, translate } from '../public/i18n.js';

/**
 * "Een webpagina in de app" (Q-95). De native Android-app toont weinig gebruikte schermen als pagina van de PWA in een
 * eigen venster (een WebView). Die pagina moet ingelogd zijn, maar de app heeft alleen een sleutel, en de sleutel zelf
 * hoort niet in een webvenster. Daarom twee stappen:
 *
 * 1. `POST /api/app/weblogin {path}` met de sleutel van de app (alleen een app-sleutel, `api_keys.app`): geeft een
 *    eenmalige link `/app-login/<token>` die een minuut geldt.
 * 2. `GET /app-login/<token>` (zonder login, in het webvenster): wisselt de link in voor een sessiecookie en stuurt
 *    door naar `path`. Die sessie hangt aan de sleutel (zie `sessionCookie` en `session` in src/auth.ts).
 *
 * Van het token staat alleen de SHA-256 in `web_logins`; inwisselen wist de rij.
 */

const TTL_MS = 60_000;
const MAX_PATH = 500;
/** De app stuurt deze header mee bij het openen van de link (`WebView.loadUrl` met extra headers). */
export const APP_HEADER = 'x-tick-app';
const ORIGIN = 'https://tick.invalid';

/**
 * Waar een weblink heen mag: alleen een pad op deze Tick zelf. Alles wat daar niet zeker aan voldoet, wordt `/`
 * (geen fout: de app komt dan gewoon op de startpagina uit).
 */
export function safePath(raw: unknown): string {
  if (typeof raw !== 'string' || raw.length > MAX_PATH) return '/';
  // Eén schuine streep vooraan, daarna geen tweede en geen backslash: `//host` en `/\host` zijn voor een browser een
  // andere site. Alleen zichtbare ASCII: een browser haalt tab en regeleinden uit een adres (`/<tab>/host` wordt dan
  // alsnog `//host`), en een backslash telt daar als schuine streep, waar hij ook staat.
  if (!/^\/(?![/\\])[\x21-\x7e]*$/.test(raw) || raw.includes('\\')) return '/';
  // Gecodeerde schuine strepen, backslashes, punten en procenttekens in het pad: geen pagina van Tick heeft ze, en
  // iets onderweg dat ze decodeert, maakt er een ander pad van.
  if (/%(?:2f|5c|2e|25)/i.test(raw.split(/[?#]/, 1)[0])) return '/';
  let url: URL;
  try {
    url = new URL(raw, ORIGIN);
  } catch {
    return '/';
  }
  if (url.origin !== ORIGIN) return '/';
  // De parser werkt `.` en `..` weg (`/.//host` wordt `//host`): daarom het resultaat opnieuw bekijken.
  const out = url.pathname + url.search + url.hash;
  return /^\/(?![/\\])/.test(out) ? out : '/';
}

/**
 * Het vaste adres waar een webpagina in de app heen gaat als ze klaar is (gesloten, uitgelogd, account verwijderd;
 * public/native.js). De app herkent het adres en sluit het venster; deze pagina zie je dus alleen als dat niet lukt.
 * Zonder inlog (na uitloggen is er geen sessie meer) en zonder script.
 */
export function appDonePage(locale: string | undefined): string {
  const lang = normLocale(locale);
  const t = (key: string) => translate(lang, key);
  return `<!doctype html>
<html lang="${lang}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>${t('appweb.done_title')}</title><meta name="theme-color" content="#ffffff">
<script src="/theme.js"></script><link rel="stylesheet" href="/login.css">
</head><body><div id="f"><img class="logo" src="/icon.svg" alt="" width="64" height="64"><h1>${t('appweb.done_title')}</h1>
<p class="intro">${t('appweb.done_text')}</p></div></body></html>`;
}

export const webLoginApi = new Hono<AppEnv>();

webLoginApi.post('/weblogin', async (c) => {
  const auth = c.get('auth');
  // Alleen de sleutel van de native app zelf: geen sessie, geen gewone of inbox-sleutel, niet de oude API_TOKEN.
  if (auth.kind !== 'token' || !auth.app) throw new HttpError(403, 'err.app_key_only');
  // Zelfde rem als inloggen, per sleutel: zo houdt één telefoon het inloggen van anderen niet tegen.
  const { success } = await c.env.LOGIN_LIMITER.limit({ key: 'weblogin:' + auth.keyId });
  if (!success) throw new HttpError(429, 'err.too_many_attempts');
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'err.invalid_json');
  const path = safePath(body.path);
  const token = newKey().slice('tick_'.length); // 32 willekeurige bytes
  const now = Date.now();
  const expires_at = new Date(now + TTL_MS).toISOString();
  // Verlopen rijen ruimen we hier op, in dezelfde batch (zoals pair_codes): geen schrijfactie op een ander pad.
  await c.env.DB.batch([
    c.env.DB.prepare('DELETE FROM web_logins WHERE expires_at < ?').bind(new Date(now).toISOString()),
    c.env.DB.prepare('INSERT INTO web_logins (hash, user_id, key_id, path, expires_at) VALUES (?, ?, ?, ?, ?)')
      .bind(await hashKey(token), auth.userId, auth.keyId, path, expires_at),
  ]);
  // `link` is het pad alleen: de app plakt het achter het adres waar hij zelf op ingelogd is en vertrouwt dus niet op
  // hoe deze server zijn eigen adres ziet (achter een proxy of lokaal kan dat afwijken). `url` is hetzelfde, volledig.
  const link = `/app-login/${token}`;
  return c.json({ url: new URL(c.req.url).origin + link, link, expires_at }, 201, { 'cache-control': 'no-store' });
});

/**
 * Zonder login: wisselt een weblink eenmalig in voor een sessie en stuurt door. Alles wat niet klopt (een gebruikte,
 * verlopen of verzonnen link, een verwijderde sleutel) eindigt op de inlogpagina, zonder uitleg. Geen rem per IP:
 * het token is 256 bits (raden heeft geen zin) en aanvragen is al geremd, per sleutel.
 *
 * Dit is een GET die inlogt; twee dingen houden een vreemde pagina tegen die je browser hierheen stuurt om je in
 * andermans account te zetten (zoals `crossSite` in src/index.ts dat voor POST /login doet): de header `x-tick-app`,
 * die een link of een doorverwijzing niet kan meegeven, en `Sec-Fetch-Site`, dat bij zo'n pagina `cross-site` is.
 */
export async function redeemWebLogin(c: Context<AppEnv>): Promise<Response> {
  // Nooit in een cache, en het adres (met het token) gaat niet als Referer mee naar de volgende pagina.
  c.header('Cache-Control', 'no-store');
  c.header('Referrer-Policy', 'no-referrer');
  const toLogin = () => c.redirect('/login', 302);
  const site = c.req.header('sec-fetch-site');
  if (c.req.header(APP_HEADER) !== 'native' || (site !== undefined && site !== 'none' && site !== 'same-origin')) return toLogin();
  const token = c.req.param('token') ?? '';
  if (!/^[A-Za-z0-9_-]{43}$/.test(token)) return toLogin();
  try {
    const now = new Date().toISOString();
    // Verbruiken in één statement, zodat dezelfde link nooit twee sessies oplevert.
    const link = await c.env.DB.prepare('DELETE FROM web_logins WHERE hash = ? AND expires_at > ? RETURNING user_id, key_id, path')
      .bind(await hashKey(token), now).first<{ user_id: string; key_id: string; path: string }>();
    if (!link) return toLogin();
    // De sleutel moet er nog zijn, van deze persoon en als app-sleutel; een geschorst account krijgt geen sessie.
    const user = await c.env.DB.prepare('SELECT u.* FROM users u JOIN api_keys k ON k.user_id = u.id WHERE u.id = ?1 AND k.id = ?2 AND k.app = 1')
      .bind(link.user_id, link.key_id).first<User>();
    if (!user || user.suspended_at) return toLogin();
    c.header('Set-Cookie', await sessionCookie(c.env, user, undefined, link.key_id));
    return c.redirect(safePath(link.path), 302);
  } catch (e) {
    console.error('weblink inwisselen mislukt', (e as Error)?.name);
    return toLogin();
  }
}
