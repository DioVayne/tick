import { adminPages } from './admin';
import { blocksApi } from './blocks';
import { reportsApi } from './reports';
import { Hono, type Context } from 'hono';
import { keysApi } from './keys';
import { pairApi, redeem } from './pair';
import { moveApi, moveInApi, moveOut } from './move';
import { authorize, type Auth, boundKey, clearCookie, COOKIE, dummyVerify, endSession, hasPassword, passwordOk, sessionCookie, sessionStillCurrent } from './auth';
import { assetLinks } from './assetlinks';
import { appMapAssets, appMapPage } from './appmap';
import { contactEmail, deleteAccountPage, loginAssets, loginPage, privacyPage, termsPage } from './login';
import { confirmPassword } from './confirm';
import { badRequest, errorBody, HttpError } from './errors';
import { normLocale, translate } from '../public/i18n.js';
import { cleanLocation, cleanPlace, locColumns, locFromRow, moreSpots, type Place } from './location';
import { repeatColumns, repeatFromRow, todayDefaultIso } from './repeat';
import { nextOccurrence } from '../public/repeat.js';
import { installPrefsFrom, loadInstallPrefs, loadUserPrefs, requestLocale, headerLocale, type InstallPrefs, type Prefs, userSettingRows, zoneOf } from './prefs';
import { findLoginUser, getUser, touchLastSeen, type User } from './users';
import { inZone, localToUtcIso, type Zone } from './time';
import { alreadyTicked, clientTime, dropOlder, groupsIn, type Op, parseOp, stampSql, stampTime, unchangedSql } from './fieldtime';
import { MAX_PUSH_SUBS, inBackground, runReminders, sendToAll, validPushEndpoint } from './push';
import { localNow, runOverdue } from './overdue';
import { settingsApi } from './settings-api';
import { markReviewed, reviewApi } from './review';
import { accountApi } from './account';
import { usersApi } from './users-api';
import { linkPages } from './links';
import { openSignup, purgeUnverified, signupPages, verifyBy } from './signup';
import { forgotPages } from './forgot';
import { mailEnabled, mailProviders } from './mail';
import { deliverQueued, mailBacklog } from './mailqueue';
import { deviceApi, devicesApi } from './devices';
import { fcmApi, fcmSetup } from './fcm'; // Q-95: push naar de native app
import { exportApi, importApi } from './data';
import { importerApi } from './importer';
import { purgeTrash, wipeStmts } from './trash';
import { type Access, anyShared, getAccess, overlay, shareInfo, type ShareInfo, STEP, topMin, topOrder, visibleTasks } from './access';
import { leaveShareStmts, notifyShareDone, notifyShareLocation, sharesApi } from './shares';
import {
  assertMayTick, attachStmts, detachStmts, dissolveStmts, listById, listNames, listOf, listPush, type ListRef, listSharing, nameOf, notifyListDone, rejoinStmt, sharedListsApi,
} from './sharedlists';
import { listByIdOrName, proposedListId, resolveList } from './listref';
import { anyCopies, type Copies, copiesFor, notifyCopyDone } from './copies';
import { backgroundApi } from './background';
import { type Attachment, attachmentsApi, attachmentsFor, maxAccount, maxUpload, sweepAttachments } from './attachments';
import { mcpApi } from './mcp';
import { calendarApi, calendarOn, refreshStaleFeeds } from './calendar';
import { firstFree, futureBusy } from './clash';
import { testFeatures } from './features';
import { demoAllowed, demoApi, demoEnded, demoGate, demoPages, demoSettings, purgeDemos } from './demo';
import { haTriggerApi } from './hatrigger';
import { mayUseVoice, voiceAvailable, voiceApi } from './voicetasks'; // voicetasks
import { makeSmallerApi, mayMakeSmaller } from './makesmaller'; // makesmaller
import { cleanDuration, estimateTask, mayEstimate, rejudgeTask } from './aiduration'; // aiduration
import { aiManagerApi, mayAiManager } from './aimanager'; // aimanager
import { appUpdateApi } from './appupdate'; // Q-88
import { appDonePage, redeemWebLogin, webLoginApi } from './weblogin'; // Q-95: een webpagina in de app
import { aiUsage, pruneAiUsage } from './ai'; // voicetasks, makesmaller, aiduration: het AI-dagbudget
import { condAllApi, markConditions, staleLocNotified } from './condall'; // voorwaarden combineren ("én")
import { runLapse } from './lapse'; // Q-50: gemiste keer van een wachtende herhalende "én"-taak vervalt
import { taskIcs } from '../public/ics.js';

export type Env = {
  DB: D1Database;
  ASSETS: Fetcher;
  VAPID_PUBLIC_KEY: string;
  VAPID_PRIVATE_KEY: string;
  ADMIN_CONTACT: string;
  /** Wie deze Tick draait (persoon of organisatie), voor de privacypagina /privacy. Optioneel. */
  OPERATOR_NAME?: string;
  /** Adres van wie deze Tick draait, voor de voorwaarden (/terms, /voorwaarden) op een openbare Tick. Optioneel. */
  OPERATOR_ADDRESS?: string;
  /** KvK-nummer van wie deze Tick draait, voor de voorwaarden op een openbare Tick. Optioneel. */
  OPERATOR_KVK?: string;
  LOGIN_PASSWORD: string;
  SESSION_SECRET: string;
  API_TOKEN?: string;
  /** Alleen voor POST /api/inbox: een token dat niets anders mag dan taken aanmaken (voor automations). */
  INBOX_TOKEN?: string;
  LOGIN_LIMITER: RateLimit;
  GEOCODE_LIMITER: RateLimit;
  /** Optioneel: adres zoeken per persoon (lager dan GEOCODE_LIMITER), zodat één persoon niet alles opmaakt. */
  GEOCODE_USER_LIMITER?: RateLimit;
  FALLBACK_WEBHOOK?: string;
  DEV_AUTH_BYPASS?: string;
  /** IANA-tijdzone voor reminders zonder zone en voor ritmes, bijvoorbeeld Europe/Amsterdam. Standaard UTC. */
  TIMEZONE?: string;
  /** Taal van de app: en (standaard) of nl. */
  LOCALE?: string;
  /** applicationId van een eigen Android-build (optioneel); de officiële app (OFFICIAL_APP) kent Tick zelf al. */
  ANDROID_PACKAGE?: string;
  /** SHA-256-vingerafdruk(ken) van de ondertekeningssleutel, gescheiden door komma's; nodig voor assetlinks.json. */
  ANDROID_CERT_SHA256?: string;
  /** R2-bucket voor bijlagen; zonder deze binding bestaan de bijlagen niet. */
  FILES?: R2Bucket;
  /** Grootste bijlage in MB (standaard 10, hoogstens 100). */
  MAX_UPLOAD_MB?: string;
  /** Opslag aan bijlagen per account in MB (optioneel); leeg of 0 is geen grens. */
  MAX_ACCOUNT_MB?: string;
  /** Resend-sleutel (secret) voor e-mail, zoals de herstellink bij "wachtwoord vergeten"; zonder deze geen mail. */
  RESEND_API_KEY?: string;
  /** Afzender van mail, bijv. `Tick <noreply@ticktodo.nl>` (een domein dat in Resend geverifieerd is). */
  MAIL_FROM?: string;
  /** Maildiensten in volgorde van proberen: `resend` (standaard), `cloudflare` of een lijst met komma (`cloudflare,resend`). */
  MAIL_PROVIDERS?: string;
  /** Telegram-bot (secret) voor berichten aan de eigenaar bij mailproblemen; samen met `TELEGRAM_CHAT_ID`. Zonder: een pushmelding aan de beheerder. */
  TELEGRAM_BOT_TOKEN?: string;
  /** Chat-id van de eigenaar voor die berichten. */
  TELEGRAM_CHAT_ID?: string;
  /** Bij zoveel mails op één dag een bericht aan de eigenaar (geheel getal van minstens 1; standaard 70). */
  MAIL_WARN_AT?: string;
  /** Hoogstens zoveel mails per 24 uur voor heel Tick (standaard 90; "0" = geen grens), zie reserveMail in src/mail.ts. */
  MAIL_DAILY_MAX?: string;
  /** Binding `send_email` (Cloudflare Email Service) voor `MAIL_PROVIDERS=cloudflare`; optioneel. */
  EMAIL?: { send(m: { from: string; to: string; subject: string; text: string; html: string }): Promise<{ messageId: string }> };
  /** "true" = openbare Tick: iedereen kan zelf een account maken en accounts zien elkaar niet (standaard uit). */
  OPEN_SIGNUP?: string;
  /** Link naar de app in Google Play, voor de uitnodigingsmail op een openbare Tick (optioneel). */
  PLAY_STORE_URL?: string;
  /** Openbare Tick, gratis versie: met hoeveel verschillende mensen je hoogstens deelt (standaard 1; de beheerder onbeperkt). */
  FREE_SHARE_PEOPLE?: string;
  /** Agenda's koppelen via geheime iCal-adressen (src/calendar.ts). Alles behalve "false" is aan. */
  CALENDAR_FEEDS?: string;
  /** Testfeatures die op deze Tick aanstaan, komma's ertussen (src/features.ts); leeg = geen. */
  TEST_FEATURES?: string;
  /** "true" = demo zonder account op /demo (src/demo.ts); standaard uit. De beheerder zet hem daarnaast aan/uit in Instellingen. */
  DEMO?: string;
  /** Hoogstens zoveel demo's tegelijk (standaard 200). */
  DEMO_MAX?: string;
  /** Workers AI-binding (`"ai": { "binding": "AI" }`), voor de testfeatures voicetasks en makesmaller (src/ai.ts); optioneel. */
  AI?: { run(model: string, input: Record<string, unknown>): Promise<unknown> };
  /** Dagbudget per persoon in tokens voor alle AI-functies samen (src/ai.ts; standaard 100000). */
  AI_DAILY_TOKENS?: string;
  /**
   * Push naar de native Android-app via Firebase Cloud Messaging (src/fcm.ts). Alle vijf nodig, anders staat FCM uit:
   * project-id, afzendernummer (sender id) en de Android-API-sleutel van het Firebase-project.
   */
  FCM_PROJECT_ID?: string;
  FCM_SENDER_ID?: string;
  FCM_API_KEY?: string;
  /** JSON van Android-package naar de app-id van Firebase, bijv. `{"com.example.tick.next":"1:123:android:abc"}`. */
  FCM_APPS?: string | Record<string, string>;
  /** Secret: het sleutelbestand (JSON) van een service-account dat via FCM mag versturen (heette FCM_SERVICE_ACCOUNT, zie fcmSetup). */
  FCM_PUSH_ACCOUNT?: string;
};

export type TaskRow = {
  id: string; user_id: string; title: string; description: string; list: string; parent_id: string | null;
  position: number; remind_at: string | null; notified: number; done: number; done_at: string | null;
  source: string; created_at: string; updated_at: string;
  loc_name: string | null; loc_lat: number | null; loc_lng: number | null; loc_radius: number | null;
  loc_trigger: string | null; loc_notified: number;
  /** De extra plekken als JSON (`[{name, lat, lng, radius}]`), of null bij één plek of geen. */
  loc_more: string | null;
  repeat_rule: string | null; repeat_start: string | null; repeat_at: string | null; repeat_prev: string | null;
  deleted_at: string | null; copy_group: string | null; pinned: number;
  /** Wanneer elk veld het laatst veranderde, als JSON (src/fieldtime.ts); blijft op de server. */
  field_at?: string | null;
  /** Wie deze kopie stuurde (alleen op de hoofdtaak van een geaccepteerde kopie); blijft op de server, de app krijgt `copies.from`. */
  copied_from: string | null;
  /** Wanneer de taak voor het laatst in de Tickmanager bekeken is (null = nooit). */
  reviewed_at: string | null;
  /** De gedeelde lijst van een hoofdtaak; wie hem afvinkte; op wiens naam hij staat (alleen in een gedeelde lijst). */
  shared_list: string | null; done_by: string | null; claimed_by: string | null;
  /** Wie de hoofdtaak in de gedeelde lijst zette (voor melden); null = onbekend of geen gedeelde lijst. */
  added_by: string | null;
  /** Duur in minuten (null = de standaard van 30) en waar hij vandaan komt: 'ai' of 'user' (testfeature aiduration). */
  duration_min?: number | null; duration_source?: string | null;
};

export type AppEnv = {
  Bindings: Env;
  /** `install` staat er altijd (vóór de auth); `prefs` (installatie plus de gebruiker) en `user` alleen na de auth. */
  Variables: { install: InstallPrefs; prefs: Prefs; lang: 'en' | 'nl'; auth: Auth; user: User; asset: boolean };
};

const app = new Hono<AppEnv>();

/** Bestanden die de Worker zelf maakt of bewerkt: die hebben de instellingen wel nodig. */
const EDITED = new Set(['/config.js', '/manifest.webmanifest']);

/**
 * Een gewoon statisch bestand (script, stijl, icoon) met alleen een cookie: dat heeft alleen de inlogcontrole nodig,
 * niet de instellingen. Zo kost het één query in plaats van drie; bij het eerste laden zijn dat er zo'n vijftig.
 * Met een Bearer-sleutel wel de instellingen: die zeggen of de oude secrets nog gelden.
 */
function plainAsset(c: Context<AppEnv>): boolean {
  const path = c.req.path;
  return c.req.method === 'GET' && /\.[a-z0-9]+$/i.test(path) && !path.startsWith('/api/') && !path.startsWith('/mcp')
    && !EDITED.has(path) && !c.req.header('authorization');
}

// Eerst de instellingen van de installatie: de taal van het verzoek en de schakelaars van de oude secrets.
app.use('*', async (c, next) => {
  const asset = plainAsset(c);
  const install = asset ? installPrefsFrom(c.env) : await loadInstallPrefs(c.env);
  c.set('asset', asset);
  c.set('install', install);
  c.set('lang', requestLocale(c.req.raw, install.defaultLocale));
  await next();
});

// Strikte CSP: alleen eigen scripts en stijlen, geen inline code. Stijlen via element.style (CSSOM) blijven werken.
const SECURITY_HEADERS: Record<string, string> = {
  'Content-Security-Policy': [
    "default-src 'self'", "script-src 'self'", "style-src 'self'", "img-src 'self' data: https://tile.openstreetmap.org", "connect-src 'self'",
    "worker-src 'self'", "manifest-src 'self'", "object-src 'none'", "base-uri 'none'", "form-action 'self'", "frame-ancestors 'none'",
  ].join('; '),
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'same-origin',
  'Permissions-Policy': 'camera=(), microphone=(), geolocation=(self), payment=(), usb=(), interest-cohort=()',
};

app.use('*', async (c, next) => {
  await next();
  for (const [k, v0] of Object.entries(SECURITY_HEADERS)) {
    // voicetasks: de microfoon mag dan op de eigen site (ingesproken taken).
    const v = k === 'Permissions-Policy' && voiceAvailable(c.env) ? v0.replace('microphone=()', 'microphone=(self)') : v0;
    // Een route mag de Referer helemaal uitzetten (de weblink van de app, src/weblogin.ts): strenger blijft staan.
    if (k === 'Referrer-Policy' && c.res.headers.get(k) === 'no-referrer') continue;
    // Een eigen CSP van de route (een bijlage: sandbox) komt erbij, en vervangt de strikte niet.
    const own = k === 'Content-Security-Policy' ? c.res.headers.get(k) : null;
    c.res.headers.set(k, own ? `${v}; ${own}` : v);
  }
});

/**
 * Geen schrijfverzoek vanaf een andere site (CSRF), ook niet zonder cookie: anders kan een vreemde pagina je browser
 * laten inloggen op het account van een ander (POST /login, /signup, /reset, /invite). Zonder Origin-header (de
 * Android-app, Home Assistant, curl) mag het wel: zo'n verzoek komt niet uit een browser met jouw cookie.
 */
export function crossSite(method: string, origin: string | undefined, fetchSite: string | undefined, own: string): boolean {
  if (method === 'GET' || method === 'HEAD' || method === 'OPTIONS') return false;
  return (!!origin && origin !== own) || fetchSite === 'cross-site';
}

app.use('*', async (c, next) => {
  if (crossSite(c.req.method, c.req.header('origin'), c.req.header('sec-fetch-site'), new URL(c.req.url).origin)) throw new HttpError(403, 'err.forbidden');
  await next();
});

/** Statisch bestand; als kopie, want headers van een fetch-response zijn onveranderbaar. */
async function asset(c: Context<AppEnv>) {
  const res = await c.env.ASSETS.fetch(c.req.raw);
  return new Response(res.body, res);
}

// Zonder inlog: de Android-app kijkt hiermee of het ingetypte adres een Tick is. Q-95: de native app leest er ook uit wat
// deze Tick vóór het inloggen aanbiedt (account maken, wachtwoord vergeten, de demo), onder dezelfde voorwaarden als
// de pagina's /signup, /forgot en /demo zelf (die anders 404 geven). Een oudere app leest alleen `app`.
app.get('/api/hello', async (c) => c.json({
  app: 'tick',
  signup: openSignup(c.env),
  forgot: mailEnabled(c.env),
  demo: demoAllowed(c.env) && (await demoSettings(c.env.DB)).on,
  openMap: true, // Q-130: deze Tick heeft de kaart zonder inlog (/app-map)
}));
app.get('/.well-known/assetlinks.json', (c) => c.json(assetLinks(c.env.ANDROID_PACKAGE, c.env.ANDROID_CERT_SHA256)));
app.get('/login', async (c) => {
  // De overgang: zolang de beheerder geen e-mailadres heeft, zegt de pagina dat het veld leeg mag (verraadt één bit).
  const hint = !!(await c.env.DB.prepare("SELECT 1 FROM users WHERE role = 'admin' AND email IS NULL").first());
  // Op een openbare Tick geen hint voor de beheerder: gebruikers zien daar geen beheerder.
  return c.html(loginPage(c.get('lang'), hint && !openSignup(c.env), c.req.query('deleted') === '1', mailEnabled(c.env), openSignup(c.env)));
});
// Zonder inlog: uitleg over je account verwijderen, voor de link die Google Play vraagt.
app.get('/delete-account', (c) => c.html(deleteAccountPage(c.get('lang'), contactEmail(c.env.ADMIN_CONTACT), mailEnabled(c.env), openSignup(c.env))));
app.get('/privacy', (c) => c.html(privacyPage(c.get('lang'), contactEmail(c.env.ADMIN_CONTACT), c.env.OPERATOR_NAME, mailProviders(c.env), openSignup(c.env), calendarOn(c.env))));
// Zonder inlog, alleen op een openbare Tick: de algemene voorwaarden, met een vaste taal per adres.
for (const [path, lang] of [['/terms', 'en'], ['/voorwaarden', 'nl']] as const) {
  app.get(path, (c) => {
    if (!openSignup(c.env)) return c.notFound();
    const op = { name: c.env.OPERATOR_NAME, address: c.env.OPERATOR_ADDRESS, kvk: c.env.OPERATOR_KVK };
    return c.html(termsPage(lang, new URL(c.req.url).host, contactEmail(c.env.ADMIN_CONTACT), op));
  });
}
// Q-130, zonder inlog: de kaart van de native app (src/appmap.ts). Het adres telt niet mee en een cookie wordt niet gelezen.
app.get('/app-map', (c) => c.html(appMapPage(headerLocale(c.req.raw, c.get('install').defaultLocale)), 200, { 'cache-control': 'no-cache', vary: 'Accept-Language' }));
app.route('/', linkPages);
app.route('/', forgotPages);
app.route('/', signupPages);
app.route('/', demoPages);
for (const path of [...loginAssets, ...appMapAssets]) app.get(path, asset);

app.post('/login', async (c) => {
  // Per IP; de binding telt per Cloudflare-locatie, wat voor brute force ruim genoeg is.
  const { success } = await c.env.LOGIN_LIMITER.limit({ key: c.req.header('cf-connecting-ip') ?? 'onbekend' });
  if (!success) throw new HttpError(429, 'err.too_many_attempts');
  const body = await c.req.json<{ email?: unknown; password?: unknown }>().catch(() => null);
  const email = typeof body?.email === 'string' ? body.email.trim() : '';
  const password = typeof body?.password === 'string' ? body.password : '';
  const user = await findLoginUser(c.env.DB, email);
  // Onbekend adres en fout wachtwoord geven dezelfde fout, en ook zonder gebruiker volgt één PBKDF2 (dummyVerify):
  // zo verraden melding noch responstijd welke adressen bestaan.
  const ok = user ? await passwordOk(c.env, user, password) : await dummyVerify(password);
  if (!user || !ok) {
    await new Promise((r) => setTimeout(r, 1500)); // rem op gokken
    throw new HttpError(401, 'err.login_failed');
  }
  // Geschorst (na een melding): dat hoort alleen wie het juiste wachtwoord heeft.
  if (user.suspended_at) {
    const contact = contactEmail(c.env.ADMIN_CONTACT);
    throw contact ? new HttpError(403, 'err.account_suspended', { email: contact }) : new HttpError(403, 'err.account_suspended_plain');
  }
  await touchLastSeen(c.env.DB, user);
  c.header('Set-Cookie', await sessionCookie(c.env, user));
  return c.json({ ok: true });
});

app.post('/api/pair/redeem', redeem);
// Q-95, zonder inlog: de native app opent hiermee een webpagina in zijn eigen venster (src/weblogin.ts). De eerste
// wisselt een eenmalige link in voor een sessie; de tweede is het vaste adres waarop dat venster weer sluit.
app.get('/app-login/:token', redeemWebLogin);
app.get('/app-done', (c) => c.html(appDonePage(c.get('lang')), 200, { 'cache-control': 'no-store' }));
// Zonder inlog: een andere Tick haalt met een verhuiscode je gegevens op (src/move.ts).
app.route('/api/move/out', moveOut);

app.post('/logout', async (c) => {
  // Ook op de server: deze sessie (en een verlenging die nog onderweg is) vervalt; andere apparaten blijven ingelogd.
  // Lukt dat niet, dan toch de cookie wissen: uitloggen moet altijd werken.
  await endSession(c.req.raw, c.env).catch((e) => console.error('uitloggen: sessie beëindigen mislukt', (e as Error)?.name));
  c.header('Set-Cookie', clearCookie);
  return c.json({ ok: true });
});

/** De userId uit het sessiecookie, nog niet gecontroleerd: alleen om alvast de instellingen op te halen. */
function cookieUserId(req: Request): string | null {
  const token = req.headers.get('cookie')?.match(new RegExp(`(?:^|; )${COOKIE}=([^;]+)`))?.[1];
  return token?.split('.')[1] || null;
}

app.use('*', async (c, next) => {
  // Tegelijk met de sessiecontrole al de instellingen van die gebruiker: dat scheelt een ronde naar D1. Ze tellen pas
  // als de sessie geldig blijkt en bij dezelfde gebruiker hoort; anders vervalt de prefetch.
  const asset = c.get('asset');
  const guess = asset ? null : cookieUserId(c.req.raw);
  const prefetch = guess ? userSettingRows(c.env.DB, guess) : null;
  prefetch?.catch(() => {}); // niet gebruikt of mislukt: geen onafgehandelde rejection
  const found = await authorize(c.req.raw, c.env, c.get('install'));
  // Een verlopen demo die nog niet is opgeruimd, is uitgelogd: een pagina gaat dan naar inloggen.
  const ended = !!found?.user && demoEnded(found.user);
  if (found && !ended) {
    const { user: known, ...auth } = found;
    // Een sleutel van een verwijderd account (of een cookie van een verdwenen gebruiker) geeft geen toegang.
    const user = known ?? await getUser(c.env.DB, auth.userId);
    // Een geschorst account (src/admin.ts) kan niets meer, ook niet met een sleutel.
    if (!user || user.suspended_at) throw new HttpError(401, 'err.unauthorized');
    const isInbox = c.req.path === '/api/inbox';
    // Het inbox-token mag alleen taken in de inbox zetten, en de inbox is alleen voor het inbox-token.
    if (auth.kind === 'inbox' && !(isInbox && c.req.method === 'POST')) throw new HttpError(403, 'err.forbidden');
    if (auth.kind === 'token' && isInbox) throw new HttpError(403, 'err.forbidden');
    await touchLastSeen(c.env.DB, user);
    c.set('auth', auth);
    c.set('user', user);
    // Een demo-account (src/demo.ts) mag alleen taken en lijsten; verlopen = uitgelogd.
    if (user.demo_until || user.demo_of) await demoGate(c, user);
    if (asset) {
      await next();
      return;
    }
    const rows = prefetch && guess === user.id ? prefetch : undefined;
    const prefs: Prefs = { ...c.get('install'), ...await loadUserPrefs(c.env, user, rows) };
    // Tijdberekeningen krijgen prefs (timeZone, reminderTime) per aanroep mee; geen globale zone over een await.
    c.set('prefs', prefs);
    await next();
    // Geen verlenging als de route zelf al een sessiecookie zet (wachtwoord wijzigen, elders uitloggen): die heeft
    // de nieuwe versie, en een verlenging met de oude gebruiker zou hem overschrijven.
    const fresh = c.res.headers.getSetCookie().some((h) => h.startsWith(`${COOKIE}=`));
    // Vlak ervoor opnieuw kijken: is intussen uitgelogd of het wachtwoord gewijzigd, dan niet verlengen.
    if (auth.kind === 'session' && auth.renew && !fresh && await sessionStillCurrent(c.env.DB, user.id, user.session_version, auth.sid).catch(() => false)) {
      c.res.headers.append('Set-Cookie', await sessionCookie(c.env, user, auth.sid));
    }
    return;
  }
  const wantsPage = c.req.method === 'GET' && !c.req.path.startsWith('/api/') && c.req.header('accept')?.includes('text/html');
  if (!wantsPage) throw new HttpError(401, 'err.unauthorized');
  if (ended) c.header('Set-Cookie', clearCookie);
  // Na het inloggen terug naar de opgevraagde pagina, met query (de Android-app opent /?app=android&pair=1).
  const target = new URL(c.req.url);
  const back = target.pathname + target.search;
  return c.redirect(back === '/' ? '/login' : '/login?next=' + encodeURIComponent(back));
});

app.route('/api/settings', settingsApi);
app.route('/api/review', reviewApi);
app.route('/api/keys', keysApi);
app.route('/api/pair', pairApi);
app.route('/api/account', accountApi);
app.route('/api/users', usersApi);
app.route('/api/device', deviceApi);
app.route('/api/devices', devicesApi);
app.route('/api/export', exportApi);
app.route('/api/import', importApi);
app.route('/api/import', importerApi);
app.route('/api/move', moveApi);
app.route('/api/move', moveInApi);
app.route('/api/shares', sharesApi);
app.route('/api/shared-lists', sharedListsApi);
app.route('/api/blocks', blocksApi);
app.route('/api/reports', reportsApi);
app.route('/admin', adminPages);
app.route('/api', attachmentsApi);
app.route('/api/background', backgroundApi);
app.route('/api/calendar', calendarApi);
app.route('/api/demo', demoApi);
app.route('/api/hatrigger', haTriggerApi); // Home Assistant-triggers
app.route('/api/condall', condAllApi); // voorwaarden combineren ("én")
app.route('/api/voice', voiceApi); // voicetasks: ingesproken taken
app.route('/api/makesmaller', makeSmallerApi); // makesmaller: Maak kleiner
app.route('/api/aimanager', aiManagerApi); // aimanager: Tickmanager met AI-hulp
app.route('/api/app', appUpdateApi); // Q-88: nieuwste Android-app (Instellingen › Tick bijwerken)
app.route('/api/app', webLoginApi); // Q-95: een weblink voor de native app (alleen met een app-sleutel)
app.route('/api/push/fcm', fcmApi); // Q-95: de native app meldt zijn FCM-token
// De MCP-tools roepen deze app zelf aan (met dezelfde sleutel); pas bij een request, dus alle routes staan er dan.
app.route('/mcp', mcpApi((req, env, ctx) => Promise.resolve(app.fetch(req, env, ctx))));

const now = () => new Date().toISOString();
/** Taak als JSON voor de client: 0/1 wordt boolean, de loc_*-kolommen worden één location-object en de repeat_*-kolommen één repeat-object (repeat_prev, copy_group, copied_from en field_at blijven op de server). */
function asBool(t: TaskRow) {
  const { loc_name, loc_lat, loc_lng, loc_radius, loc_trigger, loc_more, loc_notified, repeat_rule, repeat_start, repeat_at, repeat_prev, copy_group, copied_from, field_at, ...rest } = t;
  return {
    ...rest,
    done: !!t.done,
    notified: !!t.notified,
    pinned: !!t.pinned,
    location: locFromRow(t),
    location_notified: !!loc_notified,
    repeat: repeatFromRow(t),
  };
}

/** Volgorde van open taken: vastgepind eerst, daarna de positie. */
const byPin = (a: { pinned: boolean; position: number }, b: { pinned: boolean; position: number }) =>
  Number(b.pinned) - Number(a.pinned) || a.position - b.position;

/**
 * Taken voor de client zoals `userId` ze ziet: lijst en volgorde uit zijn deelrij, en `share` op de hoofdtaak
 * (null op subtaken en op taken die met niemand gedeeld zijn), en `copies` uit `copiesFor` (null zonder kopiegroep).
 * `done_by` en `claimed_by` worden `{ id, name }` met de naam uit `names` (een verwijderd account geeft null);
 * `watch` zegt of `userId` een melding bij afvinken van deze taak heeft (`watched`). Een hoofdtaak heeft `sub_done`, het
 * aantal afgeronde subtaken (de open staan zelf in de lijst). `zones`: bij de taak van een ander staat diens zone in
 * `repeat.zone`, want daarin rekent het ritme.
 */
function present(rows: Access[], userId: string, info: Map<string, ShareInfo>, copies: Map<string, Copies>, files = new Map<string, Attachment[]>(),
  names = new Map<string, string>(), watched = new Set<string>(), zones = new Map<string, string>()) {
  const person = (id: string | null) => {
    const name = id === null ? undefined : names.get(id);
    return name === undefined ? null : { id: id!, name };
  };
  return rows.map((r) => {
    const { share_id, share_list, share_position, share_pinned, share_loc_notified, has_share, has_copy_invite, sub_done, ...t } = overlay(r);
    const s = t.parent_id ? undefined : info.get(t.id);
    const base = asBool(t);
    const zone = base.repeat && zones.get(t.user_id);
    return {
      ...base, ...(zone ? { repeat: { ...base.repeat!, zone } } : {}), ...(t.parent_id ? {} : { sub_done }), done_by: person(t.done_by), claimed_by: person(t.claimed_by), watch: watched.has(t.id),
      share: s ? { ...s, mine: s.owner.id === userId } : null, copies: (!t.parent_id && copies.get(t.id)) || null,
      attachments: files.get(t.id) ?? [],
    };
  });
}

/** De namen voor `done_by` en `claimed_by`: één query op alleen die gebruikers, alleen als een rij er een heeft. */
async function personNames(db: D1Database, rows: TaskRow[]): Promise<Map<string, string>> {
  const ids = [...new Set(rows.flatMap((r) => [r.done_by, r.claimed_by].filter((id): id is string => !!id)))];
  if (!ids.length) return new Map();
  const { results } = await db.prepare('SELECT id, name FROM users WHERE id IN (SELECT value FROM json_each(?))')
    .bind(JSON.stringify(ids)).all<{ id: string; name: string }>();
  return new Map(results.map((u) => [u.id, u.name]));
}

/** De zone van de eigenaar van elke herhalende taak van een ander; één query, alleen als er zo'n taak bij is. */
async function ownerZones(env: Env, userId: string, rows: TaskRow[]): Promise<Map<string, string>> {
  const ids = [...new Set(rows.filter((r) => r.repeat_rule !== null && r.user_id !== userId).map((r) => r.user_id))];
  if (!ids.length) return new Map();
  const { results } = await env.DB.prepare("SELECT user_id, value FROM user_settings WHERE key = 'timezone' AND user_id IN (SELECT value FROM json_each(?))")
    .bind(JSON.stringify(ids)).all<{ user_id: string; value: string }>();
  const own = new Map(results.map((r) => [r.user_id, r.value]));
  return new Map(ids.map((id) => [id, zoneOf(env, own.get(id))]));
}

/** De taken waarbij `userId` een melding bij afvinken heeft; alleen opgezocht als er een taak uit een gedeelde lijst bij is. */
async function watchedBy(db: D1Database, userId: string, rows: TaskRow[]): Promise<Set<string>> {
  if (!rows.some((r) => r.shared_list)) return new Set();
  const { results } = await db.prepare('SELECT task_id FROM task_watch WHERE user_id = ?').bind(userId).all<{ task_id: string }>();
  return new Set(results.map((r) => r.task_id));
}

/** Deelinformatie, kopiegroepen, bijlagen, namen en meldingen voor deze rijen; alleen opgezocht als er iets te vinden is. */
async function extras(env: Env, userId: string, rows: Access[]) {
  return Promise.all([
    anyShared(rows) ? shareInfo(env.DB, userId, undefined, openSignup(env)) : new Map<string, ShareInfo>(),
    anyCopies(rows, userId) ? copiesFor(env.DB, userId, rows, openSignup(env)) : new Map<string, Copies>(),
    attachmentsFor(env, rows.map((r) => r.id)),
    personNames(env.DB, rows),
    watchedBy(env.DB, userId, rows),
    ownerZones(env, userId, rows),
  ]);
}

/** Eén taak voor de client, na een wijziging; met `row` als die al net gelezen is. */
async function presentOne(env: Env, userId: string, id: string, row?: Access | null) {
  const db = env.DB;
  const t = row ?? await getAccess(db, userId, id);
  if (!t) throw new HttpError(404, 'err.not_found');
  // Een subtaak krijgt share: null, en zonder deelrijen is er niets op te zoeken.
  const [info, copies, files, names, watched, zones] = await Promise.all([
    !t.parent_id && anyShared([t]) ? shareInfo(db, userId, t.id, openSignup(env)) : new Map<string, ShareInfo>(),
    anyCopies([t], userId) ? copiesFor(db, userId, [t], openSignup(env)) : new Map<string, Copies>(),
    attachmentsFor(env, [t.id]),
    personNames(db, [t]),
    watchedBy(db, userId, [t]),
    ownerZones(env, userId, [t]),
  ]);
  const out = present([t], userId, info, copies, files, names, watched, zones)[0];
  await markConditions(env, [out]); // condall: ook na een wijziging (Q-48: cond_wait)
  return out;
}

const MAX_TITLE = 500;
const MAX_DESCRIPTION = 10_000;
const MAX_QUERY = 200;
const MAX_LIST = 100;
/** Kleiner gat tussen buren: dan raken de float-posities op en verdelen we de groep opnieuw. */
const MIN_GAP = 1e-6;
const MAX_SNOOZE_MIN = 30 * 24 * 60;

/** De JSON-body als gewoon object; iets anders (null, tekst, getal, array) of onleesbare JSON is een 400. */
async function body<T = Record<string, unknown>>(c: Context): Promise<T> {
  let v: unknown;
  try {
    v = await c.req.json<unknown>();
  } catch {
    throw new HttpError(400, 'err.invalid_json');
  }
  if (!v || typeof v !== 'object' || Array.isArray(v)) throw new HttpError(400, 'err.invalid_json');
  return v as T;
}

function cleanTitle(v: unknown): string {
  const title = String(v ?? '').trim();
  if (!title) throw new HttpError(400, 'err.required', { field: 'title' });
  if (title.length > MAX_TITLE) throw new HttpError(400, 'err.too_long', { field: 'title', max: MAX_TITLE });
  return title;
}

function cleanDescription(v: unknown): string {
  const description = String(v ?? '');
  if (description.length > MAX_DESCRIPTION) throw new HttpError(400, 'err.too_long', { field: 'description', max: MAX_DESCRIPTION });
  return description;
}

/** Lijstnaam: getrimd, leeg wordt Inbox. */
function cleanList(v: unknown): string {
  const list = String(v ?? '').trim();
  if (list.length > MAX_LIST) throw new HttpError(400, 'err.too_long', { field: 'list', max: MAX_LIST });
  return list || 'Inbox';
}

/** Bestaande lijstnaam voor de lijstroutes: onveranderd, want oude data kan ongetrimde namen bevatten. */
function existingListName(v: unknown, field: string): string {
  const name = String(v ?? '');
  if (!name.trim()) throw new HttpError(400, 'err.required', { field });
  return name;
}

/** Nieuwe lijstnaam voor de lijstroutes: verplicht, getrimd en niet te lang. */
function listName(v: unknown, field: string): string {
  const name = String(v ?? '').trim();
  if (!name) throw new HttpError(400, 'err.required', { field });
  if (name.length > MAX_LIST) throw new HttpError(400, 'err.too_long', { field, max: MAX_LIST });
  return name;
}

/** Geheel getal uit de query, binnen [min, max]; leeg of ongeldig geeft de standaardwaarde. */
function intParam(v: string | undefined, fallback: number, min: number, max: number): number {
  const n = v === undefined || v === '' ? NaN : Math.trunc(Number(v));
  return Number.isFinite(n) ? Math.min(Math.max(n, min), max) : fallback;
}

/** De taak als je er toegang toe hebt (eigenaar of geaccepteerde deelnemer), buiten de prullenbak. */
const getTask = getAccess;

/**
 * Controleert een parent_id: bestaat voor deze gebruiker (zonder toegang telt hij als niet bestaand), is niet de taak
 * zelf en is zelf geen subtaak (één niveau). Een bestaande taak kan alleen onder een ouder met dezelfde eigenaar, en een
 * gedeelde hoofdtaak kan geen subtaak worden: deelnames horen bij een hoofdtaak.
 */
async function checkParent(db: D1Database, userId: string, v: unknown, self?: TaskRow): Promise<Access | null> {
  if (v === null || v === undefined || v === '') return null;
  const id = String(v);
  if (self && id === self.id) throw new HttpError(400, 'err.own_parent');
  const parent = await getTask(db, userId, id);
  if (!parent) throw new HttpError(400, 'err.parent_missing');
  if (parent.parent_id) throw new HttpError(400, 'err.subtask_no_children');
  if (self) {
    if (parent.user_id !== self.user_id) throw new HttpError(400, 'err.parent_missing');
    const kids = await db.prepare('SELECT 1 FROM tasks WHERE parent_id = ? AND user_id = ? LIMIT 1').bind(self.id, self.user_id).first();
    if (kids) throw new HttpError(400, 'err.has_children');
    if (self.shared_list || await db.prepare('SELECT 1 FROM task_shares WHERE task_id = ? LIMIT 1').bind(self.id).first()) throw new HttpError(400, 'err.share_is_shared');
  }
  return parent;
}

/** Nieuwe hoofdtaak bovenaan in jouw volgorde; nieuwe subtaak onderaan bij haar broers en zussen (van de eigenaar). */
async function newPosition(db: D1Database, userId: string, parent: TaskRow | null): Promise<number> {
  if (parent) {
    const r = await db.prepare('SELECT MAX(position) AS p FROM tasks WHERE parent_id = ? AND user_id = ? AND done = 0 AND deleted_at IS NULL')
      .bind(parent.id, parent.user_id).first<{ p: number | null }>();
    return r?.p == null ? 0 : r.p + STEP;
  }
  return ((await topMin(db, userId)) ?? 0) - STEP;
}

/**
 * Verdeelt de open taken naast `t` opnieuw zodra twee buren dichter dan MIN_GAP bij elkaar liggen. Voor een hoofdtaak
 * is dat de volgorde van `userId`: zijn eigen hoofdtaken plus zijn deelnames (posities in zijn deelrijen).
 */
async function rebalanceIfNeeded(db: D1Database, t: TaskRow, userId: string): Promise<void> {
  const rows: { id: string; share_id: string | null; position: number }[] = t.parent_id
    ? (await db.prepare('SELECT id, NULL AS share_id, position FROM tasks WHERE parent_id = ? AND user_id = ? AND done = 0 AND deleted_at IS NULL ORDER BY position')
      .bind(t.parent_id, t.user_id).all<{ id: string; share_id: null; position: number }>()).results
    : await topOrder(db, userId);
  if (!rows.some((r, i) => i > 0 && r.position - rows[i - 1].position < MIN_GAP)) return;
  const own = db.prepare('UPDATE tasks SET position = ? WHERE id = ?');
  const shared = db.prepare('UPDATE task_shares SET position = ? WHERE id = ?');
  await db.batch(rows.map((r, i) => r.share_id ? shared.bind((i + 1) * STEP, r.share_id) : own.bind((i + 1) * STEP, r.id)));
}

/** Zo lang na het doorschuiven kan een herhalende taak nog terug naar de vorige keer. */
const UNDO_LIMIT_MS = 15 * 60_000;
type RepeatPrev = {
  remind_at: string | null; repeat_at: string; next: string; kids: { id: string; done_at: string | null; done_by?: string | null }[]; at: string;
  notified: number; loc_notified: number;
  /** Deelrijen die de plek al gemeld hadden; ontbreekt in een stand van vóór migratie 0015. */
  shares_loc?: string[];
  /** Id van de afvinkactie die deze stap zette (van de client); ongedaan maken met `undo` moet hetzelfde id noemen. */
  action?: string;
};

/** Een actie-id van de client (`action`/`undo`): een korte string, anders undefined. */
const actionId = (v: unknown): string | undefined => (typeof v === 'string' && v.length > 0 && v.length <= 100 ? v : undefined);

/**
 * Mag een afvink- of heropenverzoek een herhalende taak laten doorschuiven of terugdraaien? `occurrence` (indien
 * meegestuurd) moet de huidige keer zijn: zo schuift een herhaald of verouderd afvinken (een oud widgetitem) niet nog
 * een keer door. Heropenen met `undo` draait alleen de stap van die afvinkactie terug, welke datum de server daarbij
 * ook berekende; zonder `undo` geldt `occurrence`, zoals bij oudere clients.
 */
function rollAllowed(t: TaskRow, b: Record<string, unknown>, done: boolean): boolean {
  const sameAt = !('occurrence' in b) || Date.parse(String(b.occurrence)) === Date.parse(t.repeat_at!);
  if (done) return sameAt;
  const prev = undoable(t, actionId(b.undo));
  if (!prev) return false;
  if ('undo' in b) return !!prev.action && prev.action === actionId(b.undo);
  return sameAt;
}

/**
 * Is dit een herhaling van een afvinktik zonder `occurrence` die al verwerkt is (het antwoord ging verloren)? Zonder de
 * keer erbij is dat alleen te zien aan het volgnummer van de outbox (`x-tick-op`), of anders aan de `action` van de
 * laatste stap. Een client die geen van beide stuurt, schuift bij elk verzoek door, zoals altijd.
 */
function repeatedTick(t: TaskRow, b: Record<string, unknown>, op: Op | null): boolean {
  if ('occurrence' in b) return false;
  const action = actionId(b.action);
  return alreadyTicked(t.field_at, op) || (!!action && !!t.repeat_prev && (JSON.parse(t.repeat_prev) as RepeatPrev).action === action);
}

/** Open hoofdtaak met ritme: afvinken schuift door in plaats van af te ronden. */
const rolls = (t: TaskRow) => !!t.repeat_rule && !t.parent_id && !t.done;

/**
 * De ongedaan-maakstand, alleen als die nog bij de huidige keer hoort en binnen het venster valt. Noemt `undo` precies
 * de afvinkactie van die stap, dan telt het venster niet: de client maakte het binnen zijn eigen venster ongedaan, maar
 * kon het (na een verloren antwoord en offline) pas later sturen. Een nieuwere stap overschrijft de stand, dus dan
 * past het id niet meer.
 */
function undoable(t: TaskRow, undo?: string): RepeatPrev | null {
  if (!t.repeat_prev) return null;
  const prev = JSON.parse(t.repeat_prev) as RepeatPrev;
  if (prev.next !== t.repeat_at) return null;
  if (undo && prev.action === undo) return prev;
  return Date.now() - Date.parse(prev.at) <= UNDO_LIMIT_MS ? prev : null;
}

/**
 * Vanaf welk moment een herhalende taak doorschuift: nu, of het moment van de tik (`at`, van de client) als die
 * eerder was. Een offline afgevinkte taak die pas later aankomt, slaat zo de keer erna niet over (de client rekende
 * lokaal ook vanaf de tik). Begrensd door clientTime (src/fieldtime.ts): nooit in de toekomst, hooguit 7 dagen terug;
 * zonder (geldige) `at`: nu.
 */
const tickBase = (b: Record<string, unknown>): number => clientTime(b) ?? Date.now();

/**
 * Herhalende taak afvinken: naar de volgende keer na nu (of na de tik, `b.at`: tickBase) én na de huidige keer, met de
 * afgevinkte subtaken weer open. `b` is de body van het verzoek (`action`, `undo`, `at`).
 * Heropenen draait dat terug zolang undoable() het toestaat. Beide in één batch; de WHERE op repeat_at/repeat_prev
 * zorgt dat een gelijktijdig verzoek niets half of dubbel doet.
 */
async function rollRepeat(db: D1Database, t: TaskRow, done: boolean, z: Zone, actorId: string, b: Record<string, unknown>, op: Op | null): Promise<Ticked> {
  const ts = now();
  // Doorschuiven verandert de tijd en het afvinken: allebei nieuwer dan een offline wijziging van vóór deze tik.
  // Een tik zonder de keer erbij onthoudt zijn volgnummer, zodat hij opnieuw verstuurd niet nog eens telt (repeatedTick).
  const both = stampSql(['remind', 'done'], stampTime(b), op, done && !('occurrence' in b));
  const kidDone = stampSql(['done'], stampTime(b), op);
  if (done) {
    const action = actionId(b.action);
    const same = doneUnchanged(t, b);
    const next = inZone(z, () => nextOccurrence(t.repeat_rule!, t.repeat_start!, Math.max(tickBase(b), Date.parse(t.repeat_at!))));
    if (next === null) return plainDone(db, t, true, actorId, b, op); // voorbij de einddatum: de laatste keer rondt de taak gewoon af
    const { results: kids } = await db.prepare('SELECT id, done_at, done_by FROM tasks WHERE parent_id = ? AND +user_id = ? AND done = 1 AND deleted_at IS NULL')
      .bind(t.id, t.user_id).all<{ id: string; done_at: string | null; done_by: string | null }>();
    const { results: sharesLoc } = await db.prepare('SELECT id FROM task_shares WHERE task_id = ? AND loc_notified = 1').bind(t.id).all<{ id: string }>();
    // Elke stap overschrijft de stand: ongedaan maken draait altijd de laatste stap terug.
    const prev = JSON.stringify({
      remind_at: t.remind_at, repeat_at: t.repeat_at!, next, kids, at: ts, notified: t.notified, loc_notified: t.loc_notified,
      shares_loc: sharesLoc.map((r) => r.id), ...(action ? { action } : {}),
    } satisfies RepeatPrev);
    const [res] = await db.batch([
      db.prepare('UPDATE tasks SET remind_at = ?, repeat_at = ?, notified = 0, loc_notified = CASE WHEN loc_lat IS NULL THEN loc_notified ELSE 0 END, ' +
        `repeat_prev = ?, updated_at = ?${both} WHERE id = ? AND done = 0 AND repeat_at = ?${same.sql}`).bind(next, next, prev, ts, t.id, t.repeat_at, ...same.binds),
      // Alleen als de parent hierboven echt is doorgeschoven (repeat_at en updated_at van deze stap).
      db.prepare(`UPDATE tasks SET done = 0, done_at = NULL, done_by = NULL, updated_at = ?${kidDone} WHERE parent_id = ? AND +user_id = ? AND done = 1 AND id IN (SELECT value FROM json_each(?)) ` +
        'AND EXISTS (SELECT 1 FROM tasks WHERE id = ? AND repeat_at = ? AND updated_at = ?)').bind(ts, t.id, t.user_id, JSON.stringify(kids.map((k) => k.id)), t.id, next, ts),
      // De volgende keer meldt de plek weer bij iedereen die de taak deelt.
      db.prepare('UPDATE task_shares SET loc_notified = 0 WHERE task_id = ? AND loc_notified = 1 ' +
        'AND EXISTS (SELECT 1 FROM tasks WHERE id = ? AND loc_lat IS NOT NULL AND repeat_at = ? AND updated_at = ?)').bind(t.id, t.id, next, ts),
    ]);
    return res.meta.changes > 0 ? 'done' : 'missed';
  }
  const prev = undoable(t, actionId(b.undo));
  if (!prev) return 'reopened';
  await db.batch([
    // Eerst de subtaken, zolang repeat_prev nog als bewijs in de parent staat.
    ...prev.kids.map((k) => db.prepare(`UPDATE tasks SET done = 1, done_at = ?, done_by = ?, updated_at = ?${kidDone} WHERE id = ? AND parent_id = ? AND user_id = ? AND done = 0 ` +
      'AND EXISTS (SELECT 1 FROM tasks WHERE id = ? AND repeat_prev = ?)').bind(k.done_at, k.done_by ?? null, ts, k.id, t.id, t.user_id, t.id, t.repeat_prev)),
    db.prepare('UPDATE task_shares SET loc_notified = 1 WHERE task_id = ? AND id IN (SELECT value FROM json_each(?)) ' +
      'AND EXISTS (SELECT 1 FROM tasks WHERE id = ? AND repeat_prev = ?)').bind(t.id, JSON.stringify(prev.shares_loc ?? []), t.id, t.repeat_prev),
    db.prepare(`UPDATE tasks SET remind_at = ?, repeat_at = ?, notified = ?, loc_notified = ?, repeat_prev = NULL, updated_at = ?${both} WHERE id = ? AND repeat_prev = ?`)
      .bind(prev.remind_at, prev.repeat_at, prev.notified, prev.loc_notified, ts, t.id, t.repeat_prev),
  ]);
  return 'reopened';
}

/**
 * Wat er met een tik gebeurde: echt van open naar klaar of doorgeschoven (`done`), heropend of teruggedraaid
 * (`reopened`), of niets, omdat een ander verzoek er net tussen kwam (`missed`: opnieuw lezen en beslissen, zie tick).
 */
type Ticked = 'done' | 'reopened' | 'missed';

/** De voorwaarde dat het afvinken sinds het lezen van `t` niet veranderde; alleen bij een tik met `at` (nieuwste wint). */
const doneUnchanged = (t: TaskRow, b: Record<string, unknown>) => unchangedSql(clientTime(b) === null ? [] : ['done'], t.field_at);

/**
 * Vinkt een taak af of heropent haar. Afvinken neemt open subtaken mee (met hetzelfde done_at);
 * heropenen zet precies die subtaken weer open, en een heropende subtaak opent ook haar parent.
 * Een open herhalende hoofdtaak gaat via rollRepeat. `actorId` is wie afvinkt (`done_by`); `b` de body van het verzoek,
 * `op` het volgnummer uit de outbox (x-tick-op).
 */
async function setDone(db: D1Database, t: TaskRow, done: boolean, z: Zone, actorId: string, b: Record<string, unknown>, op: Op | null): Promise<Ticked> {
  return rolls(t) ? rollRepeat(db, t, done, z, actorId, b, op) : plainDone(db, t, done, actorId, b, op);
}

/** Zo vaak leest en beslist een wijziging opnieuw als er steeds een ander verzoek tussen komt; daarna 503 (opnieuw sturen kan). */
const MAX_TRIES = 5;

/**
 * Afvinken of heropenen uit een verzoek (PATCH `done`, POST /done en /reopen) van taak `t`, met de meldingen erna. Een
 * herhalende taak staat altijd open: rollAllowed beslist of dit verzoek over de huidige stap gaat. De beslissing en het
 * schrijven horen bij dezelfde stand: kwam er een ander verzoek tussen, dan opnieuw lezen en beslissen (nieuwste wint).
 * Is een herhalende taak intussen al verder, dan ging deze tik over een keer die voorbij is en gebeurt er niets.
 */
async function tick(c: Context<AppEnv>, t: Access, done: boolean, b: Record<string, unknown>): Promise<void> {
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const edit = clientTime(b);
  const op = tickOp(c);
  for (let cur: Access | null = t, i = 0; cur; i++) {
    if (i >= MAX_TRIES) throw new HttpError(503, 'err.busy');
    if (i && (cur.repeat_at !== t.repeat_at || await overtaken(c, t.id))) return;
    if (edit !== null && !dropOlder({ done }, cur.field_at, edit, op).left) return;
    const act = rolls(cur) ? rollAllowed(cur, b, done) && !(done && repeatedTick(cur, b, op)) : !!cur.done !== done && await kidOfCurrent(db, cur, b);
    if (!act) return;
    const res = await setDone(db, cur, done, await ownerZone(c, cur), userId, b, op);
    if (res === 'done') await copyDone(c, cur);
    if (res !== 'missed') return;
    cur = await getTask(db, userId, t.id);
  }
}

/**
 * Afvinken of heropenen van een subtaak met `occurrence` (de keer van haar herhalende parent, van de client): alleen
 * als de parent nog op die keer staat. Zo komt een offline tik op een subtaak niet op de volgende keer terecht als de
 * parent intussen elders is afgevinkt. Zonder `occurrence` (oudere client) of zonder ritme: gewoon toegestaan.
 */
async function kidOfCurrent(db: D1Database, t: TaskRow, b: Record<string, unknown>): Promise<boolean> {
  if (!t.parent_id || !('occurrence' in b)) return true;
  const p = await db.prepare('SELECT repeat_at FROM tasks WHERE id = ?').bind(t.parent_id).first<{ repeat_at: string | null }>();
  return !p?.repeat_at || Date.parse(String(b.occurrence)) === Date.parse(p.repeat_at);
}

/**
 * De tijd van deze wijziging (stampTime) wordt de veldtijd `done` van de taak en van de subtaken die meegaan. Komt er bij
 * een tik met `at` een andere tussen het lezen en deze batch, dan verandert er niets: de taak zelf niet (doneUnchanged) en
 * haar subtaken of ouder ook niet (`mine`). Die laatste kijkt SQLite pas na (en één keer) als er zo'n rij is: de CASE
 * hangt aan de rij, anders zou elke afvinktik er een gelezen rij bij krijgen. De + voor user_id (ook in rollRepeat) houdt
 * SQLite bij de index op parent_id; anders kiest het die op (user_id, done) en leest elke tik al je open of afgeronde taken.
 */
async function plainDone(db: D1Database, t: TaskRow, done: boolean, actorId: string, b: Record<string, unknown>, op: Op | null): Promise<Ticked> {
  const ts = now();
  const st = stampSql(['done'], stampTime(b), op);
  const same = doneUnchanged(t, b);
  const mine = same.sql ? { sql: ` AND CASE WHEN done = ${done ? 0 : 1} THEN EXISTS (SELECT 1 FROM tasks x WHERE x.id = ? AND x.done = ${done ? 1 : 0} AND x.updated_at = ?) END`, binds: [t.id, ts] }
    : { sql: '', binds: [] };
  const stmts = [db.prepare(`UPDATE tasks SET done = ?, done_at = ?, done_by = ?, updated_at = ?${st} WHERE id = ?${done ? ' AND done = 0' : ''}${same.sql}`)
    .bind(done ? 1 : 0, done ? ts : null, done ? actorId : null, ts, t.id, ...same.binds)];
  if (done) {
    stmts.push(db.prepare(`UPDATE tasks SET done = 1, done_at = ?, done_by = ?, updated_at = ?${st} WHERE parent_id = ? AND done = 0 AND +user_id = ? AND deleted_at IS NULL${mine.sql}`)
      .bind(ts, actorId, ts, t.id, t.user_id, ...mine.binds));
  } else {
    if (t.done && t.done_at) {
      stmts.push(db.prepare(`UPDATE tasks SET done = 0, done_at = NULL, done_by = NULL, updated_at = ?${st} WHERE parent_id = ? AND done = 1 AND done_at = ? AND +user_id = ? AND deleted_at IS NULL${mine.sql}`)
        .bind(ts, t.id, t.done_at, t.user_id, ...mine.binds));
    }
    if (t.parent_id) {
      stmts.push(db.prepare(`UPDATE tasks SET done = 0, done_at = NULL, done_by = NULL, updated_at = ?${st} WHERE id = ? AND done = 1 AND user_id = ?${mine.sql}`).bind(ts, t.parent_id, t.user_id, ...mine.binds));
    }
  }
  const [res] = await db.batch(stmts);
  if (!res.meta.changes) return 'missed';
  return done ? 'done' : 'reopened';
}

/**
 * Nieuwe of andere plek op een gedeelde hoofdtaak: melding aan de anderen die hem delen, op de achtergrond. In een
 * gedeelde lijst niet aan de leden (daar meldt Tick alleen afvinken, en alleen aan wie dat aanzette); een deelnemer
 * per taak die geen lid is, krijgt hem wel (`notifyShareLocation` slaat de leden over).
 */
async function placeShared(c: Context<AppEnv>, t: TaskRow) {
  if (t.parent_id) return;
  await inBackground(c, notifyShareLocation(c.env, t, c.get('auth').userId, c.get('user').name, c.get('install').defaultLocale, listPush.send),
    'plek op gedeelde taak');
}

/**
 * Na echt afvinken van een hoofdtaak: melding aan de andere leden van de kopiegroep en aan de anderen die de taak
 * delen, op de achtergrond. In een gedeelde lijst krijgen de leden hem alleen als ze dat aanzetten
 * (`notifyListDone`); een deelnemer per taak die geen lid is, krijgt hem zoals altijd (`notifyShareDone`).
 */
async function copyDone(c: Context<AppEnv>, t: TaskRow) {
  if (t.parent_id) return;
  const user = c.get('user'), locale = c.get('install').defaultLocale, actorId = c.get('auth').userId;
  await Promise.all([
    t.copy_group && inBackground(c, notifyCopyDone(c.env, t, { id: actorId, name: user.name }, locale), 'kopie klaar'),
    inBackground(c, Promise.all([
      t.shared_list && notifyListDone(c.env, t, actorId, user.name, locale, listPush.send),
      notifyShareDone(c.env, t, actorId, user.name, locale, listPush.send),
    ]), 'gedeelde taak klaar'),
  ]);
}

/**
 * De zone waarin het ritme van `t` rekent: die van de eigenaar. Een deelnemer met een andere zone laat een gedeelde
 * taak zo niet naar zijn eigen wandklok verspringen.
 */
async function ownerZone(c: Context<AppEnv>, t: TaskRow): Promise<Zone> {
  if (t.user_id === c.get('auth').userId) return c.get('prefs');
  const owner = await getUser(c.env.DB, t.user_id);
  return owner ? { ...c.get('install'), ...await loadUserPrefs(c.env, owner) } : c.get('prefs');
}

function normRemind(v: unknown, z: Zone): string | null {
  if (v === null || v === undefined || v === '') return null;
  try {
    return localToUtcIso(String(v), z);
  } catch (e) {
    throw badRequest(e, 'err.invalid_date', { value: String(v) });
  }
}

// testFeatures ook voor de Android-app (Features.java), die /config.js niet leest.
app.get('/api/config', (c) => c.json({ vapidPublicKey: c.env.VAPID_PUBLIC_KEY, testFeatures: testFeatures(c.env),
  voiceTasks: mayUseVoice(c.env, c.get('user')), // voicetasks
  makeSmaller: mayMakeSmaller(c.env, c.get('user')), // makesmaller
  aiDuration: mayEstimate(c.env, c.get('user')), // aiduration
  aiManager: mayAiManager(c.env, c.get('user')), // aimanager
  // Q-95: waarmee de native app Firebase start (src/fcm.ts); ontbreekt zolang FCM niet is ingesteld.
  fcm: fcmSetup(c.env)?.config,
  // Q-95: deze Tick kent "een webpagina in de app" (POST /api/app/weblogin, src/weblogin.ts).
  webLogin: true,
  // Q-95: `list_id` en `id` bij taken en lijsten (src/listref.ts); een oudere server negeert ze en kijkt alleen naar de naam.
  listIds: true,
  // Q-95: `ids` bij prullenbak legen en afgevinkte taken opruimen; een oudere server negeert ze en neemt alles.
  seenIds: true,
  // Q-95: deze Tick laat de sleutel van de native app de instellingen van het account lezen en wijzigen
  // (sessionOrApp in src/guards.ts); zonder dit toont de app ze alleen.
  appSettings: true }));

// voicetasks, makesmaller, aiduration: het AI-verbruik van vandaag voor de balk in Instellingen (src/ai.ts). Alleen voor
// wie minstens één AI-functie heeft; anders bestaat de route niet.
app.get('/api/ai/usage', async (c) => {
  const user = c.get('user');
  if (!(mayUseVoice(c.env, user) || mayMakeSmaller(c.env, user) || mayEstimate(c.env, user))) throw new HttpError(404, 'err.not_found');
  return c.json(await aiUsage(c.env, c.get('auth').userId, c.get('prefs')));
});

/** PLAY_STORE_URL als het een https-link is, anders null (dan toont de app geen link). */
const playStoreUrl = (env: Env): string | null => {
  const url = env.PLAY_STORE_URL?.trim() ?? '';
  return /^https:\/\/\S+$/.test(url) ? url : null;
};

// Instellingen voor de PWA als module, zodat de service worker ze met de shell cachet (offline de juiste taal en zone).
app.get('/config.js', async (c) => {
  const { timeZone, reminderTime, dayReset, weekStart, defaultLocale, driveMode, tickmanager, reviewNewDays, reviewSeenDays, celebration, newsSeen } = c.get('prefs');
  const user = c.get('user');
  const config = {
    // Wat is er nieuw: zonder rij telt de dag van aanmelden, zodat een nieuw account geen stipje krijgt voor oudere versies.
    newsSeen: newsSeen ?? (user.created_at ? user.created_at.slice(0, 10) : null),
    locale: c.get('lang'), defaultLocale, timeZone, reminderTime, dayReset, weekStart, driveMode, tickmanager, reviewNewDays, reviewSeenDays, celebration, androidPackage: c.env.ANDROID_PACKAGE || null,
    // Q-95: in een websessie van de native app geen beheerdersknoppen: de server weigert ze daar toch (src/guards.ts).
    userId: user.id, userName: user.name, isAdmin: user.role === 'admin' && !boundKey(c.get('auth')),
    attachments: !!c.env.FILES, maxUploadMb: maxUpload(c.env) / 1024 / 1024,
    maxAccountMb: c.env.FILES && maxAccount(c.env) !== null ? maxAccount(c.env)! / 1024 / 1024 : null,
    calendarFeeds: calendarOn(c.env), testFeatures: testFeatures(c.env),
    // Q-129: deze Tick laat de native app een stille agenda van een ander toestel weghalen ("Voortaan van deze telefoon").
    calendarUnlink: calendarOn(c.env),
    voiceTasks: mayUseVoice(c.env, user), // voicetasks: de microfoonknop in de invoerkaart
    makeSmaller: mayMakeSmaller(c.env, user), // makesmaller: de knop Maak kleiner bij de subtaken
    aiDuration: mayEstimate(c.env, user), // aiduration: de geschatte duur bij een taak
    aiManager: mayAiManager(c.env, user), // aimanager: de Tickmanager met AI-hulp
    // Link naar Google Play in de plekdialoog buiten de Android-app; alleen een https-link, anders niets.
    playStoreUrl: playStoreUrl(c.env),
    openSignup: openSignup(c.env), emailVerified: !!user.email_verified_at, verifyBy: verifyBy(c.env, user),
    // Wachttekst bij de bevestigingsbalk: alleen op een openbare Tick, en alleen als er mails wachten.
    // Demo zonder account (src/demo.ts): de demobalk, en voor de beheerder het blok in Instellingen.
    demo: !!user.demo_until, demoAdmin: user.role === 'admin' && !boundKey(c.get('auth')) && demoAllowed(c.env),
    // Q-95: deze sessie is een webpagina in de native app (uit een weblink, src/weblogin.ts); alleen dan telt ?app=native.
    nativeSession: !!boundKey(c.get('auth')),
    // Alleen daar: of er een wachtwoord is om te vragen (src/confirm.ts); zo niet, dan zegt de pagina waar het wel kan.
    ...(boundKey(c.get('auth')) ? { hasPassword: hasPassword(c.env, user) } : {}),
    mailDelayed: openSignup(c.env) && !user.email_verified_at ? await mailBacklog(c.env.DB).catch(() => false) : false,
  };
  return c.body(`export default ${JSON.stringify(config)};
`, 200, { 'content-type': 'text/javascript; charset=utf-8', 'cache-control': 'no-cache' });
});

/**
 * Statisch bestand dat de Worker bewerkt: zonder de conditionele headers van de browser (anders een 304 op het
 * onbewerkte bestand) en zonder diens ETag, die na een andere taal of vertaling nog steeds zou passen.
 */
async function rawAsset(c: Context<AppEnv>): Promise<Response> {
  return c.env.ASSETS.fetch(new Request(c.req.url));
}

function editedHeaders(res: Response): Headers {
  const headers = new Headers(res.headers);
  for (const h of ['etag', 'last-modified', 'content-length']) headers.delete(h);
  headers.set('cache-control', 'no-cache');
  return headers;
}

// Q-62: de korte link uit "Doe dit op je computer" (Instellingen › Agenda's op de telefoon). Zonder sessie gaat hij
// eerst langs het inloggen (next=/cal) en komt daarna hier weer uit.
app.get('/cal', (c) => c.redirect('/?settings=calendar', 302));

// De shell wordt in de taal van het apparaat geserveerd: data-i18n zet de tekst, data-i18n-attr (attr:sleutel;…)
// de attributen. De attributen blijven staan zodat de client de taal opnieuw kan toepassen; de vertaalde versie
// staat in de cache van de service worker.
app.get('/', async (c) => {
  const res = await rawAsset(c);
  if (!res.ok || !res.headers.get('content-type')?.includes('text/html')) return new Response(res.body, res);
  const lang = c.get('lang');
  const out = new HTMLRewriter()
    .on('html', { element: (e) => { e.setAttribute('lang', lang); } })
    .on('[data-i18n]', { element: (e) => { e.setInnerContent(translate(lang, e.getAttribute('data-i18n')!)); } })
    .on('[data-i18n-attr]', {
      element: (e) => {
        for (const pair of e.getAttribute('data-i18n-attr')!.split(';')) {
          const [attr, key] = pair.split(':');
          e.setAttribute(attr, translate(lang, key));
        }
      },
    })
    .transform(res);
  return new Response(out.body, { status: 200, headers: editedHeaders(res) });
});

app.get('/manifest.webmanifest', async (c) => {
  const res = await rawAsset(c);
  if (!res.ok) return new Response(res.body, res);
  const lang = c.get('lang');
  const manifest = await res.json<{ lang: string; shortcuts?: { name: string }[] }>();
  manifest.lang = lang;
  for (const s of manifest.shortcuts ?? []) s.name = translate(lang, 'ui.new_task');
  const headers = editedHeaders(res);
  headers.set('content-type', 'application/manifest+json');
  return new Response(JSON.stringify(manifest), { status: 200, headers });
});

/** Zoekfilter op titel en omschrijving (LIKE, hoofdletterongevoelig voor ASCII); % en _ tellen letterlijk. */
function searchFilter(q: string | undefined): { sql: string; binds: string[] } {
  const term = q?.trim();
  if (!term) return { sql: '', binds: [] };
  if (term.length > MAX_QUERY) throw new HttpError(400, 'err.too_long', { field: 'q', max: MAX_QUERY });
  const pattern = `%${term.replace(/[\\%_]/g, (m) => '\\' + m)}%`;
  return { sql: " AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')", binds: [pattern, pattern] };
}

app.get('/api/tasks', async (c) => {
  const userId = c.get('auth').userId;
  const db = c.env.DB;
  const done = c.req.query('done');
  const search = searchFilter(c.req.query('q'));
  const limit = intParam(c.req.query('limit'), 100, 1, 500);
  const offset = intParam(c.req.query('offset'), 0, 0, Number.MAX_SAFE_INTEGER);
  if (c.req.query('deleted')) {
    // Prullenbak, nieuwste eerst. Een subtaak die samen met haar ouder verwijderd werd, hoort bij die ouder.
    // Ook gedeelde taken waar je (nog) deelnemer van bent, voor iedereen in de prullenbak.
    const rows = await visibleTasks(db, userId, 't.deleted_at IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tasks p WHERE p.id = t.parent_id AND p.deleted_at = t.deleted_at)',
      [limit, offset], 'ORDER BY t.deleted_at DESC LIMIT ? OFFSET ?');
    // In de prullenbak telt een exemplaar niet als lid, dus ook copies: null.
    const [info, names] = await Promise.all([anyShared(rows) ? shareInfo(db, userId, undefined, openSignup(c.env)) : new Map<string, ShareInfo>(), personNames(db, rows)]);
    return c.json(present(rows, userId, info, new Map(), undefined, names));
  }
  if (c.req.query('shared_done')) {
    // Het blok "Afgevinkt" van de gedeelde lijsten: de afgevinkte hoofdtaken erin, met jouw lijstnaam.
    const rows = await visibleTasks(db, userId, 't.done = 1 AND t.deleted_at IS NULL AND t.parent_id IS NULL AND t.shared_list IS NOT NULL', [],
      'ORDER BY t.done_at DESC LIMIT 500');
    return c.json(present(rows, userId, ...await extras(c.env, userId, rows)));
  }
  if (done) {
    // ?list=<naam>: alleen die lijst, zoals jij hem ziet (een gedeelde taak met de lijst uit jouw deelrij), vóór de
    // limiet; anders kunnen nieuwere treffers uit andere lijsten een oudere uit deze lijst wegdrukken.
    const list = c.req.query('list')?.trim();
    if (list && list.length > MAX_LIST) throw new HttpError(400, 'err.too_long', { field: 'list', max: MAX_LIST });
    const inList = list ? { sql: ' AND COALESCE(s.list, t.list) = ?', binds: [list] } : { sql: '', binds: [] };
    const rows = await visibleTasks(db, userId, `t.done = 1 AND t.deleted_at IS NULL${search.sql}${inList.sql}`, [...search.binds, ...inList.binds, limit, offset], 'ORDER BY t.done_at DESC LIMIT ? OFFSET ?');
    return c.json(present(rows, userId, ...await extras(c.env, userId, rows)));
  }
  // Sorteren na overlay: een deelnemer heeft zijn eigen positie in zijn deelrij.
  const rows = await visibleTasks(db, userId, `t.done = 0 AND t.deleted_at IS NULL${search.sql}`, search.binds);
  const out = present(rows, userId, ...await extras(c.env, userId, rows)).sort(byPin);
  await markConditions(c.env, out); // condall: conditions "all" voor de Android-app
  return c.json(out);
});

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Optioneel id van de client (offline aangemaakt); anders een nieuw id. */
function clientId(v: unknown): string | null {
  if (v === undefined || v === null || v === '') return null;
  if (typeof v !== 'string' || !UUID.test(v)) throw new HttpError(400, 'err.id_uuid');
  return v.toLowerCase();
}

// Idempotent: een id dat al bestaat geeft de bestaande taak terug (200), zodat de offline-wachtrij veilig opnieuw kan sturen.
app.post('/api/tasks', async (c) => {
  const b = await body(c);
  const id = clientId(b.id);
  const userId = c.get('auth').userId;
  if (id) {
    // Ook een eigen taak in de prullenbak telt als bestaand: opnieuw versturen haalt hem er niet uit.
    if (await getTask(c.env.DB, userId, id)) return c.json(await presentOne(c.env, userId, id), 200);
    const trashed = await getTask(c.env.DB, userId, id, { deleted: true });
    if (trashed) return c.json(present([trashed], userId, new Map(), new Map())[0], 200);
  }
  // Een id dat bij een ander account hoort mag niets overschrijven en lekt niets.
  if (id && await c.env.DB.prepare('SELECT 1 FROM tasks WHERE id = ?').bind(id).first()) throw new HttpError(409, 'err.id_taken');
  const created = await createTask(c.env, userId, c.get('prefs'), b, 'app', id ?? undefined);
  estimateLater(c, created.id); // aiduration
  return c.json(created, 201);
});

/** aiduration: de duur van een nieuwe of hernoemde taak op de achtergrond laten schatten (het antwoord wacht niet). */
function estimateLater(c: Context<AppEnv>, taskId: string): void {
  if (!mayEstimate(c.env, c.get('user'))) return;
  later(c, estimateTask(c.env, c.get('user'), c.get('prefs'), taskId));
}

/** Werk dat na het antwoord doorloopt (aiduration, aimanager). */
function later(c: Context<AppEnv>, job: Promise<void>): void {
  try { c.executionCtx.waitUntil(job); } catch { /* geen executionCtx: hij loopt gewoon door */ }
}

export async function createTask(env: Env, userId: string, z: Zone, b: Record<string, unknown>, source: string, id: string = crypto.randomUUID()) {
  const title = cleanTitle(b.title);
  const description = cleanDescription(b.description);
  const parent = await checkParent(env.DB, userId, b.parent_id);
  const loc = locColumns('location' in b ? cleanLocation(b.location) : null);
  // Een ritme bepaalt de eerste reminder: die wordt `at`, ook als de body een andere remind_at had.
  const rule = typeof b.repeat === 'string' && !b.repeat.trim() ? null : b.repeat ?? null; // leeg = geen ritme
  if (rule !== null && parent) throw new HttpError(400, 'err.only_parents_repeat');
  const remindIso = normRemind(b.remind_at, z);
  const rep = repeatColumns(rule as string | null, remindIso, z);
  const remindAt = (rep.repeat_at as string | null) ?? remindIso;
  const ts = now();
  const position = typeof b.position === 'number' && Number.isFinite(b.position) ? b.position : await newPosition(env.DB, userId, parent);
  // Een subtaak hoort altijd in de lijst van haar parent, en bij de eigenaar van haar parent (ook bij een gedeelde taak).
  // Met `list_id` telt de lijst die de client bedoelde, ook als die intussen anders heet (src/listref.ts).
  const ref = parent ? { name: parent.list, gone: false } : await resolveList(env.DB, userId, cleanList(b.list), b.list_id);
  const list = ref.name;
  const owner = parent ? parent.user_id : userId;
  const shared = parent ? null : await listOf(env.DB, userId, list);
  // Zijn lijst is weg en de naam is nu van een gedeelde lijst: dan nooit stil bij anderen neerzetten.
  if (shared && ref.gone) throw new HttpError(409, 'err.list_changed');
  const insert = (tail: string) => env.DB.prepare(
    'INSERT INTO tasks (id,user_id,title,description,list,parent_id,position,remind_at,source,created_at,updated_at,loc_name,loc_lat,loc_lng,loc_radius,loc_trigger,loc_more,repeat_rule,repeat_start,repeat_at,repeat_prev) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)' + tail,
  ).bind(id, owner, title, description, list, parent?.id ?? null, position, remindAt, source, ts, ts,
    loc.loc_name, loc.loc_lat, loc.loc_lng, loc.loc_radius, loc.loc_trigger, loc.loc_more,
    rep.repeat_rule, rep.repeat_start, rep.repeat_at, rep.repeat_prev);
  if (shared) {
    // In een gedeelde lijst: eerst als eigen taak, dan in dezelfde batch de lijst in (van de eigenaar, met deelrijen).
    // Zonder ON CONFLICT: bestaat het id intussen toch, dan faalt de hele batch en blijft andermans taak onaangeroerd.
    try {
      await env.DB.batch([insert(''), ...await attachStmts(env.DB, { id }, shared, userId, position)]);
    } catch (e) {
      if (!/UNIQUE constraint failed/.test((e as Error).message)) throw e;
    }
  } else {
    // ON CONFLICT: twee gelijktijdige pogingen met hetzelfde client-id geven geen fout.
    await insert(' ON CONFLICT(id) DO NOTHING').run();
  }
  // Alleen null als een ander account dit id net gelijktijdig kreeg (ON CONFLICT DO NOTHING).
  const created = await getTask(env.DB, userId, id);
  if (!created) throw new HttpError(409, 'err.id_taken');
  return presentOne(env, userId, id, created);
}

app.patch('/api/tasks/:id', async (c) => {
  const id = c.req.param('id');
  const b = await body(c);
  if (await staleOp(c, id)) {
    // Verouderd: niets wijzigen, wel de taak zoals hij nu is (de outbox gaat gewoon door).
    const t = await getTask(c.env.DB, c.get('auth').userId, id);
    if (!t) throw new HttpError(404, 'err.not_found');
    return c.json(await presentOne(c.env, c.get('auth').userId, id, t));
  }
  return patchTask(c, id, b);
});

/**
 * Wijzigingen uit de outbox van de webapp dragen `x-tick-op: <apparaat>:<volgnummer>`; binnen één browser loopt dat
 * volgnummer op. Kwam er voor deze taak al een hoger volgnummer van hetzelfde apparaat binnen, dan is dit een vertraagd
 * ouder verzoek (bijvoorbeeld uit een tweede tabblad) en geeft dit true: het mag de nieuwere wijziging niet overschrijven.
 * Hetzelfde volgnummer nog eens (opnieuw geprobeerd na een fout) telt niet als verouderd. Zonder header: altijd false.
 */
async function staleOp(c: Context<AppEnv>, taskId: string): Promise<boolean> {
  const op = tickOp(c);
  if (!op) return false;
  const res = await c.env.DB.prepare(
    'INSERT INTO op_seen (user_id, device, task_id, seq, at) VALUES (?, ?, ?, ?, ?) ' +
    'ON CONFLICT (user_id, device, task_id) DO UPDATE SET seq = excluded.seq, at = excluded.at WHERE excluded.seq >= op_seen.seq',
  ).bind(c.get('auth').userId, op.device, taskId, op.seq, now()).run();
  return res.meta.changes === 0;
}

/** Het apparaat en volgnummer uit `x-tick-op`, of null zonder (geldige) header. */
const tickOp = (c: Context<AppEnv>): Op | null => parseOp(c.req.header('x-tick-op'));

/**
 * Kwam er ná staleOp van dit verzoek een nieuwere wijziging van hetzelfde apparaat binnen? Alleen gevraagd als er echt een
 * wijziging tussen het lezen en het schrijven kwam: hun tijden kunnen te dicht op elkaar liggen (NEWER_BY_MS) om het aan
 * `at` te zien.
 */
async function overtaken(c: Context<AppEnv>, taskId: string): Promise<boolean> {
  const op = tickOp(c);
  return !!op && !!(await c.env.DB.prepare('SELECT 1 FROM op_seen WHERE user_id = ? AND device = ? AND task_id = ? AND seq > ?')
    .bind(c.get('auth').userId, op.device, taskId, op.seq).first());
}

/**
 * Wat een nieuwe `list` met het lidmaatschap van een hoofdtaak in een gedeelde lijst doet: null als dat niet
 * verandert, anders of hij eerst los moet (`detach`) en in welke lijst hij daarna komt (`attach`). Voor een
 * deelnemer per taak die geen lid van de lijst is (`outsider`) verandert het nooit: hij past alleen zijn eigen deelrij aan.
 */
async function listMove(db: D1Database, t: Access, userId: string, list: string, outsider: boolean): Promise<{ detach: boolean; attach: ListRef | null } | null> {
  const dest = await listOf(db, userId, list);
  if (outsider) {
    if (dest) throw new HttpError(400, 'err.shared_task_to_list');
    return null;
  }
  if ((t.shared_list ?? null) === (dest?.id ?? null)) return null;
  // Erin slepen kan alleen met een eigen taak die nog met niemand per taak gedeeld is.
  if (!t.shared_list && (t.user_id !== userId || t.has_share)) throw new HttpError(400, 'err.shared_task_to_list');
  return { detach: !!t.shared_list, attach: dest };
}

/**
 * Een hoofdtaak in een gedeelde lijst op je naam zetten (alleen als niemand hem heeft) of loslaten (alleen als jij
 * hem hebt). Heeft een ander hem, dan 409 `err.claimed`; loslaten wat niemand heeft, doet niets. Zonder melding.
 */
async function claim(db: D1Database, t: TaskRow, userId: string, on: boolean): Promise<void> {
  const res = await (on
    ? db.prepare('UPDATE tasks SET claimed_by = ?1, updated_at = ?2 WHERE id = ?3 AND claimed_by IS NULL')
    : db.prepare('UPDATE tasks SET claimed_by = NULL, updated_at = ?2 WHERE id = ?3 AND claimed_by = ?1')).bind(userId, now(), t.id).run();
  if (res.meta.changes) return;
  const by = (await db.prepare('SELECT claimed_by FROM tasks WHERE id = ?').bind(t.id).first<{ claimed_by: string | null }>())?.claimed_by;
  if (by && by !== userId) throw new HttpError(409, 'err.claimed', { name: await nameOf(db, by) });
}

/**
 * `moved`: deze aanroep is de rest van een wijziging die de taak net een gedeelde lijst in of uit verhuisde. Blijft er dan
 * niets te wijzigen over (alleen `at`, `sent` en dergelijke), dan is dat geen fout: de verhuizing is gelukt.
 * `tries`: zo vaak kwam er al een ander verzoek tussen het lezen en het schrijven; dan begint het hier opnieuw.
 */
async function patchTask(c: Context<AppEnv>, id: string, b: Record<string, unknown>, moved = false, tries = 0): Promise<Response> {
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const z = c.get('prefs');
  const t = await getTask(db, userId, id);
  if (!t) throw new HttpError(404, 'err.not_found');
  if (tries && await overtaken(c, id)) return c.json(await presentOne(c.env, userId, id, t));
  const given = b;
  // Nieuwste wint (src/fieldtime.ts): een wijziging met `at` (uit een offline wachtrij) slaat de velden over die op de
  // server na dat moment veranderden. Blijft er niets over, dan de taak zoals hij is (de outbox gaat gewoon door).
  const edit = clientTime(b);
  if (edit !== null) {
    const older = dropOlder(b, t.field_at, edit, tickOp(c));
    if (!older.left) return c.json(await presentOne(c.env, userId, id, t));
    b = older.body;
  }
  // Al per taak gedeeld voordat de lijst gedeeld werd, maar geen lid: voor hem is het een gewone gedeelde taak.
  const outsider = !!t.shared_list && !!t.share_id && !(await listById(db, userId, t.shared_list));
  const sets: string[] = [];
  const vals: unknown[] = [];
  const set = (col: string, v: unknown) => { sets.push(`${col} = ?`); vals.push(v); };
  if ('title' in b) set('title', cleanTitle(b.title));
  if ('description' in b) set('description', cleanDescription(b.description));
  // aiduration: een duur met de hand (wint altijd) of null (terug naar automatisch: opnieuw schatten); een nieuwe titel
  // wist een AI-schatting en laat opnieuw schatten. Zonder de testfeature bestaat het veld niet. duration_source komt
  // nooit van de client (de PWA stuurt hem mee voor haar eigen kopie).
  let estimate = false;
  delete b.duration_source;
  if (!mayEstimate(c.env, c.get('user'))) delete b.duration_min;
  if ('duration_min' in b) {
    const d = cleanDuration(b.duration_min);
    set('duration_min', d);
    set('duration_source', d === null ? null : 'user');
    estimate = d === null;
  } else if ('title' in b && t.duration_source !== 'user' && cleanTitle(b.title) !== t.title && mayEstimate(c.env, c.get('user'))) {
    set('duration_min', null);
    set('duration_source', null);
    estimate = true;
  }
  // Met `list_id` telt de lijst die de client bedoelde, ook als die intussen anders heet (src/listref.ts).
  const ref = 'list' in b ? await resolveList(db, userId, cleanList(b.list), b.list_id) : null;
  let list = ref?.name ?? null;
  let parentId = t.parent_id;
  if ('parent_id' in b) {
    // Een deelnemer verhangt geen subtaken: losmaken zou er een hoofdtaak van de eigenaar van maken.
    if (t.share_id && (b.parent_id ?? null) !== (t.parent_id ?? null)) throw new HttpError(400, 'err.parent_missing');
    const parent = await checkParent(db, userId, b.parent_id, t);
    set('parent_id', parent?.id ?? null);
    parentId = parent?.id ?? null;
    if (parent) list = parent.list;
    if (parent && !('pinned' in b)) set('pinned', 0); // een subtaak pint niet
  } else if (t.parent_id) {
    // Een subtaak blijft in de lijst van haar ouder, ook voor de eigenaar (net als bij een deelnemer hieronder).
    list = null;
  }
  // Een losgemaakte subtaak houdt haar lijst; is dat een gedeelde lijst, dan moet de nieuwe hoofdtaak er ook in.
  const target = list ?? (t.parent_id && !parentId ? overlay(t).list : null);
  const move = target !== null && !parentId ? await listMove(db, t, userId, target, outsider) : null;
  // Zijn lijst is weg en de naam is nu van een gedeelde lijst: dan nooit stil bij anderen neerzetten.
  if (move?.attach && ref?.gone && list !== null) throw new HttpError(409, 'err.list_changed');
  // Een deelnemer heeft lijst en volgorde van de hoofdtaak in zijn eigen deelrij; bij zijn subtaken volgt de lijst de ouder.
  const member = !!t.share_id;
  const shareSets: [string, unknown][] = [];
  if (list !== null && member) {
    if (!t.parent_id) shareSets.push(['list', list]);
    list = null;
  }
  if (list !== null) set('list', list);
  if ('position' in b) {
    const p = Number(b.position);
    if (!Number.isFinite(p)) throw new HttpError(400, 'err.must_be_number', { field: 'position' });
    if (member && !t.parent_id) shareSets.push(['position', p]);
    else set('position', p);
  }
  if ('pinned' in b) {
    if (typeof b.pinned !== 'boolean') throw new HttpError(400, 'err.must_be_bool', { field: 'pinned' });
    if (b.pinned && parentId) throw new HttpError(400, 'err.only_parents_pin');
    if (member && !t.parent_id) shareSets.push(['pinned', b.pinned ? 1 : 0]);
    else set('pinned', b.pinned ? 1 : 0);
  }
  // Ritme: instellen zet remind_at op de eerste keer; uitzetten, de reminder wissen of een subtaak worden wist het.
  // Alleen de reminder verzetten laat repeat_* staan. Elke wijziging van remind_at of repeat wist repeat_prev.
  const newRemind = 'remind_at' in b ? normRemind(b.remind_at, z) : undefined;
  const noRepeat = b.repeat === null || b.repeat === undefined || (typeof b.repeat === 'string' && !b.repeat.trim());
  const setRepeat = 'repeat' in b && !noRepeat && newRemind !== null;
  if (setRepeat && parentId) throw new HttpError(400, 'err.only_parents_repeat');
  if (setRepeat) {
    const oz = await ownerZone(c, t);
    const rep = repeatColumns(b.repeat as string, newRemind ?? t.remind_at ?? todayDefaultIso(oz), oz);
    for (const [col, v] of Object.entries(rep)) set(col, v);
    set('remind_at', rep.repeat_at);
    set('notified', 0);
  } else {
    if (newRemind !== undefined) { set('remind_at', newRemind); set('notified', 0); }
    const clear = ('repeat' in b && noRepeat) || newRemind === null || ('parent_id' in b && parentId !== null);
    if (clear) for (const [col, v] of Object.entries(repeatColumns(null, null, z))) set(col, v);
    else if (newRemind !== undefined) set('repeat_prev', null);
  }
  // Elke nieuwe locatie telt weer als nog niet gemeld, voor de eigenaar en voor elke deelnemer.
  let newPlace = false;
  let resetShares = false;
  if ('location' in b) {
    const cols = locColumns(cleanLocation(b.location));
    for (const [col, v] of Object.entries(cols)) set(col, v);
    set('loc_notified', 0);
    resetShares = !t.parent_id;
    // Alleen een echt andere plek (niet een nieuwe naam) is een melding aan de anderen waard.
    newPlace = cols.loc_lat !== null && (['loc_lat', 'loc_lng', 'loc_radius', 'loc_trigger'].some((col) => (t as Record<string, unknown>)[col] !== cols[col])
      || moreSpots(t.loc_more, t.loc_trigger) !== moreSpots(cols.loc_more, cols.loc_trigger));
  }
  let staleLoc = false;
  if ('location_notified' in b) {
    if (typeof b.location_notified !== 'boolean') throw new HttpError(400, 'err.must_be_bool', { field: 'location_notified' });
    // Q-50: een te late melding van de telefoon voor een keer die al vervallen is, geldt niet voor de nieuwe keer.
    staleLoc = b.location_notified && !('location' in b) && await staleLocNotified(c.env, t);
    // Gemeld is per persoon: een deelnemer houdt het op een gedeelde hoofdtaak bij in zijn deelrij.
    if (staleLoc) { /* geen wijziging */ } else if (member && !t.parent_id) shareSets.push(['loc_notified', b.location_notified ? 1 : 0]);
    else set('loc_notified', b.location_notified ? 1 : 0);
  }
  // Op naam en een melding per taak: alleen bij een hoofdtaak in een gedeelde lijst, zoals hij na een verhuizing is,
  // en alleen voor de leden.
  const inSharedList = !parentId && (move ? !!move.attach : !!t.shared_list && !outsider);
  if ('claimed' in b) {
    if (typeof b.claimed !== 'boolean') throw new HttpError(400, 'err.must_be_bool', { field: 'claimed' });
    if (!inSharedList || (b.claimed && t.done)) throw new HttpError(400, 'err.claim_shared_list');
  }
  if ('watch' in b) {
    if (typeof b.watch !== 'boolean') throw new HttpError(400, 'err.must_be_bool', { field: 'watch' });
    if (!inSharedList) throw new HttpError(400, 'err.watch_shared_list');
  }
  if ('done' in b) await assertMayTick(db, t, userId);
  if (!sets.length && !shareSets.length && !['done', 'claimed', 'watch'].some((k) => k in b)) {
    // Q-50: alleen een genegeerde te late plekmelding: gewoon de taak, zodat de telefoon hem als doorgegeven vergeet.
    if (staleLoc || moved) return c.json(await presentOne(c.env, userId, id, t));
    throw new HttpError(400, 'err.nothing_to_change');
  }
  if (move) {
    // Pas nu alles gecontroleerd is: eerst los uit de oude gedeelde lijst en/of vast in de nieuwe, met de positie in
    // jouw volgorde. De rest van de wijziging hoort daarna bij de taak zoals hij dan is (andere eigenaar, deelrij).
    const position = 'position' in b ? Number(b.position) : overlay(t).position;
    // Blijft de taak van de eigenaar (die sleept hem uit zijn lijst, of naar een andere lijst van hemzelf), dan houdt
    // wie hem per taak gedeeld kreeg hem; komt hij bij een ander, dan niet.
    const keepOutsiders = t.user_id === userId && (!move.attach || move.attach.owner_id === userId);
    await db.batch([
      ...(move.detach ? detachStmts(db, t, userId, target!, position, keepOutsiders) : []),
      ...(move.attach ? await attachStmts(db, t, move.attach, userId, position) : []),
    ]);
    if ('position' in b) await rebalanceIfNeeded(db, (await getTask(db, userId, id))!, userId);
    const { list: _list, list_id: _listId, position: _position, ...rest } = b;
    return Object.keys(rest).length ? patchTask(c, id, rest, true) : c.json(await presentOne(c.env, userId, id));
  }
  // Eerst op naam: heeft een ander hem al, dan is dat een 409 voordat er iets anders verandert.
  if ('claimed' in b) await claim(db, t, userId, !!b.claimed);
  if ('watch' in b) {
    await (b.watch
      ? db.prepare('INSERT OR IGNORE INTO task_watch (task_id, user_id) VALUES (?, ?)')
      : db.prepare('DELETE FROM task_watch WHERE task_id = ? AND user_id = ?')).bind(id, userId).run();
  }
  if (sets.length) {
    set('updated_at', now());
    // De veldtijden van wat deze wijziging zet (afvinken stempelt setDone zelf).
    const groups = groupsIn(b, 'done');
    const st = stampSql(groups, stampTime(b), tickOp(c));
    // Met `at` hoort de keuze hierboven (dropOlder) bij de veldtijden zoals ze gelezen zijn. Kwam er intussen een andere
    // wijziging van zo'n veld, of ging de taak naar een andere eigenaar, dan opnieuw lezen en beslissen. Daarom staat dit
    // vóór de deelrijen: tot hier is alles veilig nog eens te doen.
    const same = unchangedSql(edit === null ? [] : groups, t.field_at);
    const res = await db.prepare(`UPDATE tasks SET ${sets.join(', ')}${st} WHERE id = ? AND user_id = ?${same.sql}`).bind(...vals, id, t.user_id, ...same.binds).run();
    if (!res.meta.changes) {
      if (tries + 1 >= MAX_TRIES) throw new HttpError(503, 'err.busy');
      return patchTask(c, id, given, moved, tries + 1);
    }
  }
  // Vóór de eigen deelrij, zodat een location_notified in dezelfde PATCH het laatste woord heeft.
  if (resetShares) await db.prepare('UPDATE task_shares SET loc_notified = 0 WHERE task_id = ?').bind(id).run();
  if (shareSets.length) {
    await db.prepare(`UPDATE task_shares SET ${shareSets.map(([col]) => `${col} = ?`).join(', ')} WHERE id = ?`)
      .bind(...shareSets.map(([, v]) => v), t.share_id).run();
  }
  // Subtaken verhuizen mee naar de nieuwe lijst van hun parent.
  if (list !== null && list !== t.list) {
    await db.prepare('UPDATE tasks SET list = ?, updated_at = ? WHERE parent_id = ? AND user_id = ?').bind(list, now(), id, t.user_id).run();
  }
  if ('done' in b) {
    // Opnieuw lezen: dezelfde PATCH kan net remind_at of repeat gezet hebben.
    const cur = sets.length ? await getTask(db, userId, id) : t;
    if (cur) await tick(c, cur, !!b.done, b);
  }
  const updated = await getTask(db, userId, id);
  if (estimate && updated) estimateLater(c, id); // aiduration
  // aimanager: alleen een andere omschrijving: een onduidelijke taak kan nu duidelijk zijn (andere taken: geen AI).
  else if (updated && 'description' in b && (updated.description ?? '') !== (t.description ?? '') && t.duration_source !== 'user' && mayAiManager(c.env, c.get('user'))) {
    later(c, rejudgeTask(c.env, c.get('user'), c.get('prefs'), id, updated.description ?? ''));
  }
  if (newPlace && updated) await placeShared(c, updated);
  if ('position' in b && updated) {
    await rebalanceIfNeeded(db, updated, userId);
    return c.json(await presentOne(c.env, userId, id));
  }
  return c.json(await presentOne(c.env, userId, id, updated));
}

app.delete('/api/tasks/:id', async (c) => {
  const userId = c.get('auth').userId;
  const id = c.req.param('id');
  const db = c.env.DB;
  if (c.req.query('purge')) {
    // Definitief, alleen vanuit de prullenbak.
    // Een deelnemer haalt hem alleen uit zijn eigen prullenbak (hij stopt met delen); de eigenaar kan hem nog terugzetten.
    const t = await getTask(db, userId, id, { deleted: true });
    if (!t) throw new HttpError(404, 'err.not_found');
    // Een subtaak van andermans taak laat hij staan: zijn deelrij hoort bij de hele taak, niet bij de subtaak.
    if (t.user_id === userId) await db.batch(wipeStmts(db, 'id = ?', [id]));
    else if (!t.parent_id) await db.batch(leaveShareStmts(db, t.share_id!, t.id, userId));
    return c.json({ ok: true });
  }
  const t = await getTask(db, userId, id);
  if (!t) throw new HttpError(404, 'err.not_found');
  await db.batch(trashStmts(db, t));
  return c.json({ ok: true });
});

/** Naar de prullenbak: de taak en haar subtaken met hetzelfde tijdstempel, zodat terugzetten ze samen terugzet. */
function trashStmts(db: D1Database, t: TaskRow): D1PreparedStatement[] {
  const ts = now();
  return [db.prepare('UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE (id = ? OR parent_id = ?) AND user_id = ? AND deleted_at IS NULL')
    .bind(ts, ts, t.id, t.id, t.user_id)];
}

/**
 * Uit de prullenbak: de taak met de subtaken die samen met haar verwijderd werden. Staat de ouder van een subtaak ook
 * in de prullenbak, dan gaat die eerst terug. Een herinnering die intussen voorbij is, telt als gemeld.
 */
app.post('/api/tasks/:id/restore', async (c) => {
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const trashed = (id: string) => getTask(db, userId, id, { deleted: true });
  const t = await trashed(c.req.param('id'));
  if (!t) throw new HttpError(404, 'err.not_found');
  const parent = t.parent_id ? await trashed(t.parent_id) : null;
  // Een hoofdtaak uit een gedeelde lijst die intussen is opgeheven, haalt alleen de eigenaar terug: als zijn eigen
  // taak in zijn Inbox, zonder deelrijen (dezelfde stappen als eruit slepen).
  const head = parent ?? (t.parent_id ? null : t);
  const orphan = !!head?.shared_list && !(await db.prepare('SELECT 1 FROM shared_lists WHERE id = ?').bind(head.shared_list).first());
  if (orphan && head!.user_id !== userId) throw new HttpError(403, 'err.shared_list_owner_only');
  // Lag de hoofdtaak in de prullenbak toen zijn lijst gedeeld werd, dan heeft hij de naam van een gedeelde lijst van
  // zijn eigenaar maar hoort hij er niet bij (de leden zien hem niet): terugzetten maakt hem deel van de lijst. Alleen
  // in een lijst van de eigenaar zelf: heet de gedeelde lijst van een ander toevallig zo, dan gaat hij naar de Inbox.
  const named = head && !head.shared_list ? await listOf(db, head.user_id, head.list) : null;
  const join = named && named.owner_id === head!.user_id ? named : null;
  const toInbox = !!named && !join;
  const ts = now();
  const back = (r: TaskRow) => db.prepare(
    'UPDATE tasks SET deleted_at = NULL, notified = CASE WHEN remind_at IS NOT NULL AND remind_at <= ? THEN 1 ELSE notified END, updated_at = ? ' +
    'WHERE user_id = ? AND deleted_at = ? AND (id = ? OR parent_id = ?)').bind(ts, ts, r.user_id, r.deleted_at, r.id, r.id);
  await db.batch([
    ...(parent ? [back(parent)] : []), back(t),
    ...(orphan ? detachStmts(db, head!, userId, 'Inbox', ((await topMin(db, userId)) ?? 0) - STEP) : []),
    ...(join ? await attachStmts(db, head!, join, head!.user_id, head!.position) : []),
    ...(toInbox ? [db.prepare("UPDATE tasks SET list = 'Inbox' WHERE (id = ?1 OR parent_id = ?1) AND user_id = ?2").bind(head!.id, head!.user_id)] : []),
    // Nog in een bestaande gedeelde lijst: wie intussen lid werd of zijn prullenbak leegde, krijgt zijn deelrij terug.
    ...(head?.shared_list && !orphan ? [rejoinStmt(db, head.id, head.shared_list)] : []),
  ]);
  return c.json({ ok: true });
});

const MAX_SEEN = 1000;
/**
 * De taken die de persoon zag toen hij bevestigde (`ids`, voor prullenbak legen en afgevinkte taken opruimen), als JSON
 * voor json_each, of null zonder het veld: dan alles. Een veld dat niet klopt is een fout, nooit "alles".
 */
function seenIds(b: Record<string, unknown>): string | null {
  if (!('ids' in b)) return null;
  if (!Array.isArray(b.ids) || b.ids.length > MAX_SEEN || !b.ids.every((id) => typeof id === 'string')) {
    throw new HttpError(400, 'err.invalid_ids', { max: MAX_SEEN });
  }
  return JSON.stringify(b.ids);
}

app.post('/api/trash/empty', async (c) => {
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  // De body mag ontbreken (oudere clients); staat er wel iets, dan moet het kloppen: hier wordt definitief gewist.
  const ids = seenIds((await c.req.text()).trim() ? await body(c) : {});
  // Met `ids` alleen wat de persoon zag en wat er nu nog in ligt; een teruggezette of later verwijderde taak blijft.
  const seen = ids ? [ids] : [];
  const only = (col: string, mark: string) => (ids ? ` AND ${col} IN (SELECT value FROM json_each(${mark}))` : '');
  // Andermans gedeelde taken in jouw prullenbak: net als één keer definitief verwijderen stop je met delen.
  const theirs = "SELECT task_id FROM task_shares WHERE to_user = ?1 AND status = 'accepted' " +
    `AND task_id IN (SELECT id FROM tasks WHERE deleted_at IS NOT NULL AND user_id != ?1)${only('task_id', '?2')}`;
  const res = await db.batch([
    db.prepare(`DELETE FROM reminder_sent WHERE user_id = ?1 AND (task_id IN (${theirs}) OR task_id IN (SELECT id FROM tasks WHERE parent_id IN (${theirs})))`).bind(userId, ...seen),
    db.prepare(`DELETE FROM task_shares WHERE to_user = ?1 AND task_id IN (${theirs})`).bind(userId, ...seen),
    ...wipeStmts(db, `user_id = ? AND deleted_at IS NOT NULL${only('id', '?')}`, [userId, ...seen]),
  ]);
  return c.json({ deleted: res[1].meta.changes + res[4].meta.changes + res[5].meta.changes });
});

// Lijsten bestaan als `list`-kolom van taken; de tabel `lists` houdt alleen zelf aangemaakte (lege) lijsten vast.
app.get('/api/lists', async (c) => {
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  // Een gedeelde taak telt mee in de lijst van de deelnemer (zijn deelrij); subtaken in de lijst van hun ouder bij hem.
  const [{ results }, made] = await db.batch<{ name: string; open: number }>([
    db.prepare('SELECT COALESCE(s.list, t.list) AS name, SUM(t.done = 0) AS open FROM tasks t ' +
      "LEFT JOIN task_shares s ON s.task_id = COALESCE(t.parent_id, t.id) AND s.to_user = ?1 AND s.status = 'accepted' " +
      'WHERE (t.user_id = ?1 OR t.id IN (SELECT task_id FROM task_shares WHERE to_user = ?1 AND status = \'accepted\') ' +
      'OR t.parent_id IN (SELECT task_id FROM task_shares WHERE to_user = ?1 AND status = \'accepted\')) AND t.deleted_at IS NULL GROUP BY 1')
      .bind(userId),
    db.prepare('SELECT name, 0 AS open FROM lists WHERE user_id = ?').bind(userId),
  ]);
  const lists = results.map((r) => ({ name: r.name, open: r.open }));
  // Een aangemaakte lijst met taken staat er al: dan niet nog eens.
  for (const r of made.results) if (!lists.some((l) => l.name === r.name)) lists.push({ name: r.name, open: 0 });
  // Een gedeelde lijst waar je lid van bent, staat er ook zonder taken.
  const sharing = await listSharing(db, userId, openSignup(c.env));
  for (const name of sharing.keys()) if (!lists.some((l) => l.name === name)) lists.push({ name, open: 0 });
  // Inbox is vast en moet er ook zijn zonder taken.
  if (!lists.some((l) => l.name === 'Inbox')) lists.push({ name: 'Inbox', open: 0 });
  lists.sort((a, b) => a.name.localeCompare(b.name, c.get('lang'), { sensitivity: 'base' }));
  const ids = await listIds(db, userId, lists.map((l) => l.name));
  // Tickmanager: lijsten die je van de ronde hebt uitgezonderd.
  const skip = new Set((await db.prepare('SELECT list_id FROM review_skip_lists WHERE user_id = ?').bind(userId).all<{ list_id: string }>())
    .results.map((r) => r.list_id));
  return c.json(lists.map((l) => ({ ...l, id: ids.get(l.name), shared: sharing.get(l.name) ?? null, review: !skip.has(ids.get(l.name)!) })));
});

/** De vaste id van elke naam (voor bladwijzers); een naam die er nog geen heeft, krijgt er nu een. */
async function listIds(db: D1Database, userId: string, names: string[]): Promise<Map<string, string>> {
  const read = async () => new Map((await db.prepare('SELECT name, id FROM list_ids WHERE user_id = ?').bind(userId)
    .all<{ name: string; id: string }>()).results.map((r) => [r.name, r.id]));
  const ids = await read();
  const missing = names.filter((n) => !ids.has(n));
  if (!missing.length) return ids;
  const newId = () => [...crypto.getRandomValues(new Uint8Array(6))].map((b) => b.toString(16).padStart(2, '0')).join('');
  // OR IGNORE: een gelijktijdig verzoek kan hem net hebben aangemaakt; daarom daarna opnieuw lezen.
  await db.batch(missing.map((n) => db.prepare('INSERT OR IGNORE INTO list_ids (user_id, name, id) VALUES (?, ?, ?)').bind(userId, n, newId())));
  return read();
}

/** Een nieuwe, lege lijst bewaren (bestaat hij al, dan verandert er niets). */
app.post('/api/lists', async (c) => {
  const b = await body(c);
  const name = listName(b.name, 'name');
  const id = proposedListId(b.id);
  if (name === 'Inbox') return c.json({ name }, 201);
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  if (id) {
    // Al gemaakt (het antwoord ging verloren), misschien intussen hernoemd: dan niet nog een lijst.
    const known = await resolveList(db, userId, name, id);
    if (!known.gone) return c.json({ name: known.name, id }, 201);
  }
  await db.prepare('INSERT INTO lists (user_id, name, created_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING')
    .bind(userId, name, now()).run();
  if (!id) return c.json({ name }, 201);
  // Bestaat de naam al, dan houdt die lijst haar id; is het voorstel van een ander account, dan kiest de server er een.
  await db.prepare('INSERT OR IGNORE INTO list_ids (user_id, name, id) VALUES (?, ?, ?)').bind(userId, name, id).run();
  return c.json({ name, id: (await listIds(db, userId, [name])).get(name) }, 201);
});

app.post('/api/lists/rename', async (c) => {
  const b = await body(c);
  const given = existingListName(b.from, 'from');
  const to = listName(b.to, 'to');
  if (given === 'Inbox') throw new HttpError(400, 'err.inbox_rename');
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const from = await listByIdOrName(db, userId, given, b.id);
  if (from === 'Inbox') throw new HttpError(400, 'err.inbox_rename');
  if (from === to) return c.json({ moved: 0 });
  // Subtaken staan in dezelfde lijst als hun parent, dus één UPDATE dekt alles; plus je deelnames in die lijst.
  // Een gedeelde lijst voegt niet samen met een andere lijst: de taken zouden dan half gedeeld zijn.
  const [shared, into] = await Promise.all([listOf(db, userId, from), listOf(db, userId, to)]);
  // Staat `to` alleen nog in list_ids (een lijst die leegliep en verdween), dan is dat geen samenvoegen: die oude id
  // vervalt en de lijst neemt haar eigen id mee. Anders zou de oude id ineens deze (misschien gedeelde) lijst aanwijzen.
  const merge = shared || await db.prepare('SELECT 1 FROM list_ids WHERE user_id = ? AND name = ?').bind(userId, to).first()
    ? (await listNames(db, userId)).has(to) : false;
  if (into || (shared && merge)) throw new HttpError(400, 'err.list_shared_merge');
  const res = await db.batch([
    db.prepare('UPDATE tasks SET list = ?, updated_at = ? WHERE list = ? AND user_id = ?').bind(to, now(), from, userId),
    db.prepare("UPDATE task_shares SET list = ? WHERE list = ? AND to_user = ? AND status = 'accepted'").bind(to, from, userId),
    // De bewaarde lijst gaat mee; bestaat de nieuwe naam al (samenvoegen), dan vervalt de oude rij.
    db.prepare('UPDATE OR IGNORE lists SET name = ? WHERE name = ? AND user_id = ?').bind(to, from, userId),
    db.prepare('DELETE FROM lists WHERE name = ? AND user_id = ?').bind(from, userId),
    // De id gaat ook mee, zodat een bladwijzer blijft werken; bij samenvoegen houdt de bestaande lijst de zijne.
    ...(merge ? [] : [db.prepare('DELETE FROM list_ids WHERE name = ? AND user_id = ?').bind(to, userId)]),
    db.prepare('UPDATE OR IGNORE list_ids SET name = ? WHERE name = ? AND user_id = ?').bind(to, from, userId),
    db.prepare('DELETE FROM list_ids WHERE name = ? AND user_id = ?').bind(from, userId),
    // Je naam van een gedeelde lijst is je eigen; die van de eigenaar geldt ook voor wie nog uitgenodigd is.
    ...(shared ? [
      db.prepare("UPDATE list_members SET name = ? WHERE list_id = ? AND user_id = ? AND status = 'accepted'").bind(to, shared.id, userId),
      ...(shared.role === 'owner' ? [db.prepare("UPDATE list_members SET name = ? WHERE list_id = ? AND status = 'pending'").bind(to, shared.id)] : []),
    ] : []),
  ]);
  return c.json({ moved: res[0].meta.changes + res[1].meta.changes });
});

app.post('/api/lists/delete', async (c) => {
  const b = await body(c);
  const given = existingListName(b.name, 'name');
  if (given === 'Inbox') throw new HttpError(400, 'err.inbox_delete');
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  if (b.tasks !== 'inbox' && b.tasks !== 'delete') throw new HttpError(400, 'err.tasks_option');
  const { name, gone } = await resolveList(db, userId, given, b.id);
  // Die lijst is er niet meer (meestal: al verwijderd, maar het antwoord ging verloren). Wat nu zo heet, is een andere.
  if (gone) return c.json({ [b.tasks === 'inbox' ? 'moved' : 'deleted']: 0, already: true });
  if (name === 'Inbox') throw new HttpError(400, 'err.inbox_delete');
  // Een gedeelde lijst verwijdert alleen de eigenaar, en dan voor iedereen; een lid vertrekt.
  const shared = await listOf(db, userId, name);
  if (shared && shared.role !== 'owner') throw new HttpError(400, 'err.shared_list_leave');
  // De bewaarde lijst (als die er is) gaat altijd weg, ook als hij geen taken had.
  // De id ook: komt de naam later terug, dan is dat een nieuwe lijst.
  const forget = [
    db.prepare('DELETE FROM review_skip_lists WHERE user_id = ? AND list_id = (SELECT id FROM list_ids WHERE user_id = ? AND name = ?)').bind(userId, userId, name),
    db.prepare('DELETE FROM lists WHERE name = ? AND user_id = ?').bind(name, userId),
    db.prepare('DELETE FROM list_ids WHERE name = ? AND user_id = ?').bind(name, userId),
  ];
  if (b.tasks === 'inbox') {
    const res = await db.batch([
      db.prepare("UPDATE tasks SET list = 'Inbox', updated_at = ? WHERE list = ? AND user_id = ?").bind(now(), name, userId),
      db.prepare("UPDATE task_shares SET list = 'Inbox' WHERE list = ? AND to_user = ? AND status = 'accepted'").bind(name, userId),
      ...forget,
      // De eigenaar houdt de taken als zijn eigen; de leden zijn ze kwijt.
      ...(shared ? dissolveStmts(db, shared.id, userId) : []),
    ]);
    return c.json({ moved: res[0].meta.changes + res[1].meta.changes });
  }
  if (b.tasks === 'delete') {
    // Naar de prullenbak, zoals één taak verwijderen; subtaken staan in de lijst van hun ouder en gaan mee.
    const ts = now();
    // Ook gedeelde taken in jouw lijst, dus voor iedereen (terug te zetten).
    const mine = "SELECT task_id FROM task_shares WHERE list = ? AND to_user = ? AND status = 'accepted'";
    const res = await db.batch([
      db.prepare('UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE list = ? AND user_id = ? AND deleted_at IS NULL').bind(ts, ts, name, userId),
      db.prepare(`UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE (id IN (${mine}) OR parent_id IN (${mine})) AND deleted_at IS NULL`)
        .bind(ts, ts, name, userId, name, userId),
      ...forget,
      // De deelrijen blijven, zodat de leden de taken in hun prullenbak zien; terugzetten kan dan alleen de eigenaar.
      ...(shared ? [db.prepare('DELETE FROM shared_lists WHERE id = ?').bind(shared.id)] : []),
    ]);
    return c.json({ deleted: res[0].meta.changes + res[1].meta.changes });
  }
});

/** De afgevinkte hoofdtaken die jij in lijst `name` ziet naar de prullenbak; in een gedeelde lijst voor iedereen. */
app.post('/api/lists/clear-done', async (c) => {
  const b = await body(c);
  const db = c.env.DB;
  const userId = c.get('auth').userId;
  const name = await listByIdOrName(db, userId, existingListName(b.name, 'name'), b.id);
  const seen = seenIds(b);
  const all = await visibleTasks(db, userId, 't.done = 1 AND t.deleted_at IS NULL AND t.parent_id IS NULL AND COALESCE(s.list, t.list) = ?', [name]);
  const only = seen && new Set(JSON.parse(seen) as string[]);
  const rows = only ? all.filter((r) => only.has(r.id)) : all;
  if (!rows.length) return c.json({ deleted: 0 });
  // Zoals trashStmts, maar in één statement voor alle taken: D1 telt elk statement als query.
  const ts = now();
  const ids = JSON.stringify(rows.map((r) => r.id));
  await db.prepare('UPDATE tasks SET deleted_at = ?1, updated_at = ?1 WHERE (id IN (SELECT value FROM json_each(?2)) OR parent_id IN (SELECT value FROM json_each(?2))) ' +
    'AND deleted_at IS NULL').bind(ts, ids).run();
  return c.json({ deleted: rows.length });
});

// Simpele variant voor clients zonder PATCH (Android-widget); werkt net als PATCH {done}, ook met `occurrence`,
// `action`, `undo` en `at` in de (optionele) body.
for (const [path, done] of [['done', true], ['reopen', false]] as const) {
  app.post(`/api/tasks/:id/${path}`, async (c) => {
    const raw = await c.req.json<unknown>().catch(() => ({}));
    const b = raw && typeof raw === 'object' && !Array.isArray(raw) ? raw as Record<string, unknown> : {};
    const t = await getTask(c.env.DB, c.get('auth').userId, c.req.param('id'));
    if (!t) throw new HttpError(404, 'err.not_found');
    await assertMayTick(c.env.DB, t, c.get('auth').userId);
    // Nieuwste wint (src/fieldtime.ts): een tik uit de wachtrij van vóór een nieuwere afvink/heropen elders doet niets.
    await tick(c, t, done, b);
    return c.json({ ok: true });
  });
}

// Tickmanager: "bekeken" zet de taak voor de ronde weer even opzij; bij een gedeelde taak voor iedereen.
app.post('/api/tasks/:id/reviewed', async (c) => {
  const t = await getTask(c.env.DB, c.get('auth').userId, c.req.param('id'));
  if (!t) throw new HttpError(404, 'err.not_found');
  return c.json({ ok: true, reviewed_at: await markReviewed(c.env.DB, t.id) });
});

app.post('/api/tasks/:id/snooze', async (c) => {
  // Zonder (leesbare) body: de standaard van 60 minuten; een body die geen object is, is een 400.
  const raw = await c.req.json<unknown>().catch(() => ({}));
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) throw new HttpError(400, 'err.invalid_json');
  const { minutes } = raw as { minutes?: unknown };
  const m = minutes === undefined || minutes === null ? 60 : Number(minutes);
  if (!Number.isFinite(m)) throw new HttpError(400, 'err.must_be_number', { field: 'minutes' });
  const at = new Date(Date.now() + Math.min(Math.max(m, 1), MAX_SNOOZE_MIN) * 60_000).toISOString();
  // Het ritme (repeat_at) blijft staan; zoals elke schrijver van remind_at wist snoozen de ongedaan-maakstand.
  // Bij een gedeelde taak verzet het de herinnering voor iedereen.
  const t = await getTask(c.env.DB, c.get('auth').userId, c.req.param('id'));
  if (!t) throw new HttpError(404, 'err.not_found');
  await c.env.DB.prepare(`UPDATE tasks SET remind_at = ?, notified = 0, repeat_prev = NULL, updated_at = ?${stampSql(['remind'], now())} WHERE id = ?`).bind(at, now(), t.id).run();
  return c.json({ ok: true, remind_at: at });
});

// Naar vrij moment (knop in de melding als een nieuwe afspraak in je agenda op de taak valt, src/clash.ts): het eerste
// vrije halfuur in de agenda's van wie tikt, vanaf de herinnering. Net als snoozen blijft het ritme staan.
app.post('/api/tasks/:id/free', async (c) => {
  if (!calendarOn(c.env)) throw new HttpError(404, 'err.not_found');
  const userId = c.get('auth').userId;
  const t = await getTask(c.env.DB, userId, c.req.param('id'));
  if (!t) throw new HttpError(404, 'err.not_found');
  const ms = Date.now();
  const free = firstFree(await futureBusy(c.env.DB, userId, ms), t.remind_at ? Date.parse(t.remind_at) : ms, ms, c.get('prefs'));
  if (free === null) throw new HttpError(409, 'err.calendar_no_free');
  const at = new Date(free).toISOString();
  await c.env.DB.prepare(`UPDATE tasks SET remind_at = ?, notified = 0, repeat_prev = NULL, updated_at = ?${stampSql(['remind'], now())} WHERE id = ?`).bind(at, now(), t.id).run();
  return c.json({ ok: true, remind_at: at });
});

// Naar morgen (knop in de melding van een verlopen taak): morgen in de zone van de eigenaar, op diens standaardtijd.
// Net als snoozen blijft het ritme staan en verzet het de herinnering voor iedereen.
app.post('/api/tasks/:id/tomorrow', async (c) => {
  const t = await getTask(c.env.DB, c.get('auth').userId, c.req.param('id'));
  if (!t) throw new HttpError(404, 'err.not_found');
  const z = await ownerZone(c, t);
  const at = localToUtcIso(localNow(z, Date.now()).tomorrow, z);
  await c.env.DB.prepare(`UPDATE tasks SET remind_at = ?, notified = 0, repeat_prev = NULL, updated_at = ?${stampSql(['remind'], now())} WHERE id = ?`).bind(at, now(), t.id).run();
  return c.json({ ok: true, remind_at: at });
});

// Voor de service worker, vlak voor het tonen van een herinnering (Payload.check in src/push.ts): staat de taak nog open
// en op welke herinnering? Altijd 200 met wie er ingelogd is (`user`), zodat de service worker een melding voor een ander
// account toch toont; geen toegang, in de prullenbak of weg telt als niet open. Nooit titel of andere inhoud.
app.get('/api/tasks/:id/state', async (c) => {
  const userId = c.get('auth').userId;
  const t = await getTask(c.env.DB, userId, c.req.param('id'));
  return c.json({ user: userId, open: !!t && !t.done, remind_at: t?.remind_at ?? null });
});

// "Zet in je agenda": de taak als .ics-bestand op de herinnering, zo lang als de taak duurt (standaard 30 minuten;
// aiduration: de geschatte of gekozen duur). Outlook, Apple; Google gaat via een link.
app.get('/api/tasks/:id/calendar.ics', async (c) => {
  const t = await getTask(c.env.DB, c.get('auth').userId, c.req.param('id'));
  if (!t || !t.remind_at) throw new HttpError(404, 'err.not_found');
  const minutes = mayEstimate(c.env, c.get('user')) ? t.duration_min : null; // aiduration
  return c.body(taskIcs({ id: t.id, title: t.title, remind_at: t.remind_at, duration_min: minutes }), 200, {
    'content-type': 'text/calendar; charset=utf-8',
    'content-disposition': `attachment; filename="tick-${t.id.slice(0, 8)}.ics"`,
    'cache-control': 'no-store',
  });
});

// Endpoint voor automations (INBOX_TOKEN): title, notes, due, list en repeat. De Nederlandse velden
// titel/omschrijving/datum blijven werken voor bestaande koppelingen.
app.post('/api/inbox', async (c) => {
  const b = await body(c);
  const title = b.title ?? b.titel;
  const description = b.notes ?? b.description ?? b.omschrijving ?? '';
  const remind = b.due ?? b.remind_at ?? b.datum ?? b.date ?? null; // een kale datum krijgt de reminder-tijd in localToUtcIso
  const created = await createTask(c.env, c.get('auth').userId, c.get('prefs'), { title, description, remind_at: remind, repeat: b.repeat, list: String(b.list ?? '').slice(0, MAX_LIST).trim() || 'Inbox' }, 'api');
  estimateLater(c, created.id); // aiduration
  return c.json(created, 201);
});

app.post('/api/push/subscribe', async (c) => {
  const s = await body<{ endpoint: string; keys: { p256dh: string; auth: string }; locale?: string; password?: unknown }>(c);
  if (!s?.endpoint || !s.keys?.p256dh || !s.keys?.auth || !validPushEndpoint(s.endpoint)) throw new HttpError(400, 'err.invalid_subscription');
  // Q-95: een abonnement hangt niet aan een sleutel en krijgt elke herinnering, ook als de telefoon is verwijderd. De
  // native app gebruikt geen web push; vanuit de app (sessie of sleutel) kan het dus alleen met het wachtwoord.
  await confirmPassword(c, s.password);
  const userId = c.get('auth').userId;
  await c.env.DB.batch([
    c.env.DB.prepare(
      'INSERT INTO push_subscriptions (endpoint,p256dh,auth,user_agent,created_at,locale,user_id) VALUES (?,?,?,?,?,?,?) ' +
      'ON CONFLICT(endpoint) DO UPDATE SET p256dh=excluded.p256dh, auth=excluded.auth, user_agent=excluded.user_agent, ' +
      'created_at=excluded.created_at, locale=COALESCE(excluded.locale, locale), user_id = excluded.user_id',
    ).bind(s.endpoint, s.keys.p256dh, s.keys.auth, c.req.header('user-agent') ?? '', now(), s.locale === 'en' || s.locale === 'nl' ? s.locale : null, userId),
    // Hoogstens MAX_PUSH_SUBS per persoon: de oudste vervallen. Zo kan niemand de cron met duizenden adressen ophouden.
    c.env.DB.prepare('DELETE FROM push_subscriptions WHERE user_id = ?1 AND endpoint NOT IN ' +
      '(SELECT endpoint FROM push_subscriptions WHERE user_id = ?1 ORDER BY created_at DESC, endpoint LIMIT ?2)').bind(userId, MAX_PUSH_SUBS),
  ]);
  return c.json({ ok: true });
});

app.delete('/api/push/subscribe', async (c) => {
  const { endpoint } = await body<{ endpoint?: unknown }>(c);
  if (typeof endpoint !== 'string' || !endpoint) throw new HttpError(400, 'err.invalid_subscription');
  await c.env.DB.prepare('DELETE FROM push_subscriptions WHERE endpoint = ? AND user_id = ?').bind(endpoint, c.get('auth').userId).run();
  return c.json({ ok: true });
});

app.post('/api/push/test', async (c) => {
  const r = await sendToAll(c.env, c.get('auth').userId, (locale) => ({ title: 'Tick', body: translate(locale, 'push.test_body'), url: '/' }), c.get('prefs').defaultLocale);
  return c.json(r);
});

// Favoriete plekken: losse lijst; taken bewaren een kopie van de locatie, dus wijzigen of verwijderen raakt ze niet.
const PLACE_COLS = 'id, name, lat, lng, radius';

/** De UNIQUE-fout van D1 op places.name wordt een nette 409. */
async function placeWrite<T>(run: () => Promise<T>): Promise<T> {
  try {
    return await run();
  } catch (e) {
    if (/UNIQUE constraint failed/.test((e as Error).message)) throw new HttpError(409, 'err.place_exists');
    throw e;
  }
}

app.get('/api/places', async (c) => {
  const { results } = await c.env.DB.prepare(`SELECT ${PLACE_COLS} FROM places WHERE user_id = ? ORDER BY name COLLATE NOCASE, id`).bind(c.get('auth').userId).all<Place>();
  return c.json(results);
});

app.post('/api/places', async (c) => {
  const p = cleanPlace(await body(c), false) as Omit<Place, 'id'>;
  const id = crypto.randomUUID();
  const ts = now();
  await placeWrite(() => c.env.DB.prepare('INSERT INTO places (id, user_id, name, lat, lng, radius, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)')
    .bind(id, c.get('auth').userId, p.name, p.lat, p.lng, p.radius, ts, ts).run());
  return c.json({ id, ...p } satisfies Place, 201);
});

app.patch('/api/places/:id', async (c) => {
  const id = c.req.param('id');
  const userId = c.get('auth').userId;
  const p = cleanPlace(await body(c), true);
  const cols = Object.keys(p);
  if (cols.length) {
    await placeWrite(() => c.env.DB.prepare(`UPDATE places SET ${cols.map((k) => `${k} = ?`).join(', ')}, updated_at = ? WHERE id = ? AND user_id = ?`)
      .bind(...Object.values(p), now(), id, userId).run());
  }
  const row = await c.env.DB.prepare(`SELECT ${PLACE_COLS} FROM places WHERE id = ? AND user_id = ?`).bind(id, userId).first<Place>();
  if (!row) throw new HttpError(404, 'err.not_found');
  return c.json(row);
});

app.delete('/api/places/:id', async (c) => {
  const res = await c.env.DB.prepare('DELETE FROM places WHERE id = ? AND user_id = ?').bind(c.req.param('id'), c.get('auth').userId).run();
  if (!res.meta.changes) throw new HttpError(404, 'err.not_found');
  return c.json({ ok: true });
});

// Adres zoeken via Nominatim. Server-side, zodat de gebruiker zijn zoekterm niet rechtstreeks aan OSM geeft
// en we het gebruiksbeleid (User-Agent met contact, laag volume) kunnen afdwingen.
app.get('/api/geocode', async (c) => {
  const q = (c.req.query('q') ?? '').trim();
  if (q.length < 2 || q.length > 200) throw new HttpError(400, 'err.query_length');
  // Eerst per persoon (lager dan de gedeelde grens), dan de gedeelde grens voor Nominatim: zo houdt één persoon de
  // zoekfunctie niet bezet voor iedereen.
  const mine = c.env.GEOCODE_USER_LIMITER ? await c.env.GEOCODE_USER_LIMITER.limit({ key: 'geocode:' + c.get('auth').userId }) : { success: true };
  if (!mine.success) throw new HttpError(429, 'err.geocode_busy');
  const { success } = await c.env.GEOCODE_LIMITER.limit({ key: 'geocode' });
  if (!success) throw new HttpError(429, 'err.geocode_busy');
  try {
    const res = await fetch(`https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&accept-language=${c.get('lang')}&q=${encodeURIComponent(q)}`, {
      headers: { 'User-Agent': `Tick/1.0 (+${new URL(c.req.url).origin}; ${c.env.ADMIN_CONTACT})` },
      signal: AbortSignal.timeout(8000),
    });
    if (!res.ok) throw new Error(`Nominatim gaf status ${res.status}`);
    const rows = (await res.json()) as { display_name: string; lat: string; lon: string }[];
    // Rijen zonder bruikbare coördinaten weglaten: die zouden als null in de kaart belanden.
    const places = rows.map((r) => ({ name: r.display_name, lat: Number(r.lat), lng: Number(r.lon) }))
      .filter((p) => Number.isFinite(p.lat) && Number.isFinite(p.lng));
    return c.json(places.slice(0, 5));
  } catch (e) {
    console.error('geocode mislukt', e);
    return c.json(errorBody(c.get('lang'), 'err.geocode_failed'), 502);
  }
});

app.onError((e, c) => {
  const lang = c.get('lang') ?? normLocale(c.env.LOCALE);
  if (e instanceof HttpError) return c.json(errorBody(lang, e.key, e.vars), e.status);
  console.error(e);
  return c.json(errorBody(lang, 'err.server'), 500);
});

// Alles wat geen API is: statische bestanden (alleen na auth).
app.all('*', asset);

/** Draait de stappen na elkaar; een stap die faalt, wordt gelogd en houdt de volgende niet tegen. */
export async function runEach(steps: [name: string, run: () => Promise<unknown>][]): Promise<void> {
  for (const [name, run] of steps) {
    try {
      await run();
    } catch (e) {
      console.error(`cron: ${name} mislukt`, e);
    }
  }
}

/**
 * De stappen van de cron op tijdstip `at` (ms). Herinneringen en verlopen taken elke minuut; opruimen (prullenbak en
 * bijlagen) alleen in de eerste minuut van elk uur: elke minuut zou de hele tabel attachments lezen voor bijna niets.
 */
export function cronSteps(env: Env, install: InstallPrefs, at: number): [string, () => Promise<unknown>][] {
  // runReminders leest per taak de instellingen van de eigenaar; er zit geen globale zone tussen.
  const steps: [string, () => Promise<unknown>][] = [
    ['reminders', () => runReminders(env, install)],
    ['verlopen', () => runOverdue(env, install)],
  ];
  // Q-50: elke 5 minuten de gemiste keren van wachtende herhalende "én"-taken laten vervallen (src/lapse.ts).
  if (new Date(at).getUTCMinutes() % 5 === 0) steps.push(['dagwissel', () => runLapse(env)]);
  // Mailwachtrij: elke minuut wat klaar staat (hooguit 50, oudste eerst); zonder mail is er niets te doen.
  if (mailEnabled(env)) steps.push(['mailwachtrij', () => deliverQueued(env, Date.now())]);
  if (new Date(at).getUTCMinutes() === 0) {
    steps.push(
      ['prullenbak', () => purgeTrash(env.DB, Date.now())],
      // Openbare Tick: onbevestigde accounts na 30 dagen weg, en verlopen uitnodigingen aan adressen.
      ['onbevestigd', () => purgeUnverified(env, Date.now())],
      // Na het wissen: de bijlagen van taken die nu weg zijn, ook in R2.
      ['bijlagen', () => sweepAttachments(env, Date.now())],
      // AI-verbruik: de log per aanroep alleen de laatste 60 dagen (src/ai.ts).
      ['ai-verbruik', () => pruneAiUsage(env, Date.now())],
    );
  }
  // Demo's zonder account: elke 10 minuten de verlopen weg (src/demo.ts).
  if (new Date(at).getUTCMinutes() % 10 === 0) steps.push(['demo', () => purgeDemos(env, Date.now())]);
  // Gekoppelde agenda's: elke minuut een paar feeds die langer dan een uur niet opgehaald zijn. Als laatste: een
  // agenda komt van buiten, dus een zware feed mag de stappen hierboven niet ophouden.
  if (calendarOn(env)) steps.push(['agenda', () => refreshStaleFeeds(env, Date.now())]);
  return steps;
}

export default {
  fetch: app.fetch,
  scheduled: (e: ScheduledController, env: Env, ctx: ExecutionContext) => {
    ctx.waitUntil((async () => {
      await runEach(cronSteps(env, await loadInstallPrefs(env), e.scheduledTime));
    })());
  },
};
