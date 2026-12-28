import { buildPushHTTPRequest } from '@pushforge/builder';
import type { Env } from './index';
import { loadUserPrefs, type InstallPrefs, type UserPrefs } from './prefs';
import { getUser } from './users';
import { gateReminders } from './condall';
import { dropFcmToken, fcmSetup, fcmTokensOf, sendFcm, type FcmToken } from './fcm'; // Q-95: push naar de native app
import { translate } from '../public/i18n.js';

type Sub = { endpoint: string; p256dh: string; auth: string; locale: string | null };
export type Locale = 'en' | 'nl';
export type Payload = {
  title: string; body: string; url?: string; taskId?: string; occurrence?: string;
  /** Uitnodiging om een taak te delen: de knoppen accept/decline gaan naar /api/shares/<shareId>. */
  shareId?: string;
  /** Uitnodiging voor een gedeelde lijst: de knoppen accept/decline gaan naar /api/shared-lists/<listInviteId>. */
  listInviteId?: string;
  /** Vervangt de tag van de melding (zelfde tag = vervangt de vorige); zonder tag de taak of uitnodiging. */
  tag?: string;
  /** Knoppen in de melding, al vertaald: de service worker kent de taal niet. */
  actions?: { action: 'done' | 'snooze' | 'tomorrow' | 'accept' | 'decline' | 'reschedule' | 'free'; title: string }[];
  /** Na "Naar vrij moment" (botsing met de agenda): de tekst met `{when}`, en de taal en zone om de tijd te tonen. */
  moved?: { text: string; locale: string; timeZone: string };
  /** Tekst voor als een knop mislukt (de service worker zet de melding dan terug); `{status}` vult hij zelf in. */
  failed?: { offline: string; auth: string; server: string };
  /**
   * Herinnering aan een taak: de service worker vraagt vlak voor het tonen (`GET /api/tasks/:id/state`) of de taak nog
   * open is, en met `remindAt` of het nog deze herinnering is. Een push kan minuten later binnenkomen (telefoon in
   * slaap, even geen netwerk); is de taak intussen elders afgevinkt, verzet of weg, dan toont hij niets. Ook de app
   * ruimt zulke meldingen op na het verversen. `to` (gezet door sendToAll): voor wie de melding is; de native app
   * krijgt het bij elke soort, een browser alleen bij een controle.
   */
  check?: true;
  remindAt?: string;
  to?: string;
};

/** `ttl`: zo lang (seconden) bewaart de pushdienst de melding voor een telefoon die offline is; standaard 1 uur. */
export type SendOptions = { ttl?: number };
/** Standaard bewaartijd bij de pushdienst: een herinnering die uren te laat komt, heeft geen zin meer. */
export const DEFAULT_TTL = 3600;

/** Hoogstens zoveel push-abonnementen per persoon (de oudste vervallen); een mens heeft er een paar. */
export const MAX_PUSH_SUBS = 20;
/** Wachttijd per push of webhook: de cron loopt ze na elkaar af, dus één trage ontvanger mag hem niet ophouden. */
const SEND_TIMEOUT_MS = 10_000;
/** Zo lang duurt één melding naar alle browsers van iemand hoogstens; met veel adressen krijgt elk adres korter. */
const SEND_TOTAL_MS = 20_000;
/** Zoveel wachttijd krijgt één persoon per ronde; wat dan nog niet verstuurd is, komt de volgende minuut. */
const PERSON_BUDGET_MS = 30_000;
/** Hoogstens zoveel herinneringen per eigenaar per ronde, de oudste eerst. */
const MAX_DUE_PER_OWNER = 100;

/** Een push-adres: https, zonder inloggegevens, niet te lang. De pushdienst van de browser kiest het adres. */
export function validPushEndpoint(raw: unknown): boolean {
  if (typeof raw !== 'string' || raw.length > 1000) return false;
  try {
    const u = new URL(raw);
    return u.protocol === 'https:' && !u.username && !u.password;
  } catch {
    return false;
  }
}

/** De vertaalde teksten voor een mislukte knop. */
export function failedTexts(locale?: string): NonNullable<Payload['failed']> {
  return {
    offline: translate(locale, 'push.failed_offline'),
    auth: translate(locale, 'push.failed_auth'),
    server: translate(locale, 'push.failed_server', { status: '{status}' }),
  };
}

/**
 * De VAPID-sleutel (JWK) uit het geheim. Een BOM of witruimte aan begin of eind gaat eraf: een geheim dat vanuit
 * Windows PowerShell 5.1 is gezet, begint vaak met U+FEFF. Geeft null als er geen geldig JSON-object overblijft.
 */
export function parseVapidKey(raw: string | undefined): JsonWebKey | null {
  const text = (raw ?? '').trim(); // trim() haalt ook U+FEFF (de BOM) weg
  try {
    const key: unknown = JSON.parse(text);
    return key && typeof key === 'object' && !Array.isArray(key) ? (key as JsonWebKey) : null;
  } catch {
    return null;
  }
}

/**
 * Zoveel verzendingen tegelijk (abonnementen van één persoon, of taken in een ronde). Een Worker heeft er hoogstens zes
 * tegelijk open; meer wachten alleen. Zo kost een onbereikbare pushdienst niet de wachttijd keer het aantal.
 */
export const SEND_CONCURRENCY = 6;

/** Voert `fn` uit voor elk item, hoogstens `limit` tegelijk; de volgorde van de uitkomsten is die van `items`. */
export async function inParallel<T, R>(items: readonly T[], limit: number, fn: (item: T) => Promise<R>): Promise<R[]> {
  const out = new Array<R>(items.length);
  let next = 0;
  const lane = async () => {
    while (next < items.length) {
      const i = next++;
      out[i] = await fn(items[i]);
    }
  };
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, lane));
  return out;
}

const subsOf = async (env: Env, userId: string) => (await env.DB.prepare('SELECT endpoint,p256dh,auth,locale FROM push_subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT ?')
  .bind(userId, MAX_PUSH_SUBS).all<Sub>()).results;

/** Wat één ontvanger krijgt: met knoppen ook de tekst voor als zo'n knop mislukt, in dezelfde taal; bij een controle (`always`: bij elke soort) ook voor wie hij is. */
function payloadFor(make: (locale: Locale) => Payload, stored: string | null, defaultLocale: Locale, userId: string, always = false): Payload {
  const locale = stored === 'nl' || stored === 'en' ? stored : defaultLocale;
  const made = make(locale);
  return { ...made, ...(made.actions?.length ? { failed: failedTexts(locale) } : {}), ...(made.check || always ? { to: userId } : {}) };
}

/**
 * Verstuurt naar alle abonnementen van één gebruiker, elk in zijn eigen taal (zonder taal: defaultLocale), tot
 * SEND_CONCURRENCY tegelijk. Geeft het aantal geslaagd en het aantal abonnementen terug. `subs` (van pushRound): de
 * abonnementen al gelezen; een verlopen abonnement gaat er dan ook uit.
 *
 * Met FCM ingesteld (src/fcm.ts) telt elk token van de native app als een abonnement: het krijgt dezelfde inhoud als
 * data-bericht, versleuteld voor die telefoon. Een token zonder sleutel telt niet mee en krijgt niets. Zonder FCM wordt de tabel met tokens niet eens gelezen. `tokens` (van pushRound): al gelezen.
 */
export async function sendToAll(env: Env, userId: string, make: (locale: Locale) => Payload, defaultLocale: Locale, opts: SendOptions = {}, subs?: Sub[], tokens?: FcmToken[]): Promise<{ ok: number; total: number }> {
  const fcm = fcmSetup(env);
  const [list, native] = await Promise.all([subs ?? subsOf(env, userId), fcm ? tokens ?? nativeTokensOf(env, userId) : []]);
  const total = list.length + native.length;
  if (!total) return { ok: 0, total: 0 };
  const [web, app] = await Promise.all([
    sendWeb(env, userId, make, defaultLocale, opts, list, subs),
    // Een fout bij FCM mag de web push en de cron nooit raken.
    fcm ? sendNative(env, fcm, userId, make, defaultLocale, opts, native, tokens).catch((e) => {
      console.warn('fcm error', (e as Error).message);
      return 0;
    }) : 0,
  ]);
  return { ok: web + app, total };
}

/** De tokens van de native app; lukt het lezen niet, dan gaat de web push gewoon door. */
const nativeTokensOf = (env: Env, userId: string): Promise<FcmToken[]> => fcmTokensOf(env, userId).catch((e) => {
  console.warn('fcm error', (e as Error).message);
  return [];
});

/** De web push naar de browsers; geeft het aantal geslaagd. */
async function sendWeb(env: Env, userId: string, make: (locale: Locale) => Payload, defaultLocale: Locale, opts: SendOptions, list: Sub[], subs?: Sub[]): Promise<number> {
  if (!list.length) return 0;
  const privateJWK = parseVapidKey(env.VAPID_PRIVATE_KEY);
  if (!privateJWK) {
    // Eén duidelijke melding in plaats van een JSON-fout per abonnement.
    console.error('push: VAPID_PRIVATE_KEY is geen geldige JWK (JSON-object); er gaat geen push uit');
    return 0;
  }
  const timeout = Math.min(SEND_TIMEOUT_MS, Math.floor(SEND_TOTAL_MS / Math.ceil(list.length / SEND_CONCURRENCY)));
  const sent = await inParallel([...list], SEND_CONCURRENCY, async (s) => {
    const payload = payloadFor(make, s.locale, defaultLocale, userId);
    try {
      const { endpoint, headers, body } = await buildPushHTTPRequest({
        privateJWK,
        subscription: { endpoint: s.endpoint, keys: { p256dh: s.p256dh, auth: s.auth } },
        message: { payload, adminContact: env.ADMIN_CONTACT, options: { urgency: 'high', ttl: opts.ttl ?? DEFAULT_TTL } },
      });
      const res = await fetch(endpoint, { method: 'POST', headers, body, signal: AbortSignal.timeout(timeout) });
      // Het antwoord zelf lezen we niet: een ontvanger kan er van alles in zetten.
      await res.body?.cancel().catch(() => {});
      if (res.ok) return true;
      if (res.status === 404 || res.status === 410) {
        await env.DB.prepare('DELETE FROM push_subscriptions WHERE endpoint = ?').bind(s.endpoint).run();
        // De rest van de ronde niet meer naar dit adres (een tweede melding tegelijk kan hem al weggehaald hebben).
        const i = subs ? subs.indexOf(s) : -1;
        if (i >= 0) subs!.splice(i, 1);
      } else console.warn('push', res.status);
    } catch (e) {
      console.warn('push error', (e as Error).message);
    }
    return false;
  });
  return sent.filter(Boolean).length;
}

/** Dezelfde inhoud als de web push, en altijd voor wie, naar de tokens van de native app (FCM); geeft het aantal geslaagd. */
async function sendNative(env: Env, fcm: NonNullable<ReturnType<typeof fcmSetup>>, userId: string, make: (locale: Locale) => Payload, defaultLocale: Locale, opts: SendOptions, list: FcmToken[], tokens?: FcmToken[]): Promise<number> {
  const sent = await inParallel([...list], SEND_CONCURRENCY, async (t) => {
    const result = await sendFcm(fcm, t, payloadFor(make, t.locale, defaultLocale, userId, true), opts.ttl ?? DEFAULT_TTL);
    if (result === 'gone') {
      // Het token bestaat niet meer bij FCM (app verwijderd): weg ermee, ook voor de rest van de ronde.
      await dropFcmToken(env, t.token).catch(() => {});
      const i = tokens ? tokens.indexOf(t) : -1;
      if (i >= 0) tokens!.splice(i, 1);
    }
    return result === 'ok';
  });
  return sent.filter(Boolean).length;
}

/**
 * Een Sender voor één ronde (de cron): leest de abonnementen van elke persoon maar één keer, ook als hij meer meldingen
 * krijgt, en tegelijk vragen geeft één query. Alleen voor binnen één ronde: een nieuw abonnement telt pas de volgende.
 * Met FCM ingesteld geldt hetzelfde voor de tokens van de native app.
 */
export function pushRound(): Sender {
  const cache = new Map<string, Promise<[Sub[], FcmToken[]]>>();
  return (env, userId, make, defaultLocale, opts = {}) => {
    let targets = cache.get(userId);
    if (!targets) cache.set(userId, (targets = Promise.all([subsOf(env, userId), fcmSetup(env) ? nativeTokensOf(env, userId) : []])));
    return targets.then(([subs, tokens]) => sendToAll(env, userId, make, defaultLocale, opts, subs, tokens));
  };
}

/** Post de melding als JSON naar een webhook; true bij een 2xx-antwoord. */
export async function postWebhook(url: string, payload: Payload): Promise<boolean> {
  try {
    const res = await fetch(url, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(payload), signal: AbortSignal.timeout(SEND_TIMEOUT_MS) });
    await res.body?.cancel().catch(() => {});
    return res.ok;
  } catch { return false; }
}

/**
 * Push naar één persoon in de taal van elk abonnement; zonder abonnement via zijn fallback-webhook. Voor meldingen
 * aan anderen (uitnodigingen, afvinken, een plek); `send` is te vervangen in tests.
 */
export async function notifyUser(env: Env, userId: string, make: (locale: Locale) => Payload, defaultLocale: Locale, send: Sender = sendToAll, opts: SendOptions = {}): Promise<Delivery> {
  const { ok, total } = await send(env, userId, make, defaultLocale, opts);
  if (total) return ok ? 'ok' : 'failed';
  const user = await getUser(env.DB, userId);
  const hook = user && (await loadUserPrefs(env, user)).fallbackWebhook;
  if (!hook) return 'none';
  return (await postWebhook(hook, { ...make(defaultLocale), actions: undefined })) ? 'ok' : 'failed';
}

/**
 * Hoe een melding afliep: `ok` = minstens één apparaat (de pushdienst) of de webhook nam hem aan; `failed` = er was een
 * adres maar niemand nam hem aan (abonnementen verlopen, webhook kapot); `none` = deze persoon heeft nergens meldingen aan.
 */
export type Delivery = 'ok' | 'failed' | 'none';

/**
 * Een melding die het antwoord niet ophoudt: met waitUntil op de achtergrond (zonder executionCtx, zoals in sommige
 * tests, wachten we erop). Mislukt hij, dan wordt dat gelogd en blijft de wijziging staan.
 */
export async function inBackground(c: { executionCtx: { waitUntil(p: Promise<unknown>): void } }, sending: Promise<unknown>, what: string): Promise<void> {
  const p = sending.catch((e) => console.warn(`${what} melden mislukt`, (e as Error).message));
  try { c.executionCtx.waitUntil(p); } catch { await p; }
}

type PushTask = { id: string; title: string; description: string; repeat_at?: string | null; remind_at?: string | null };

/** De controle vlak voor het tonen (zie Payload.check): de taak moet nog open zijn, en met remind_at nog op die tijd staan. */
const checkOf = (t: PushTask): Pick<Payload, 'check' | 'remindAt'> => ({ check: true, ...(t.remind_at ? { remindAt: t.remind_at } : {}) });

/** Pushbericht voor een taak. Bij een herhalende taak gaat de keer (repeat_at) mee, zodat 'Klaar' niet dubbel doorschuift. */
export function reminderPayload(t: PushTask, locale?: string): Payload {
  const actions: Payload['actions'] = [
    { action: 'done', title: translate(locale, 'push.done') },
    { action: 'snooze', title: translate(locale, 'push.snooze') },
  ];
  return { title: t.title, body: t.description.slice(0, 140), taskId: t.id, url: '/', actions, ...(t.repeat_at ? { occurrence: t.repeat_at } : {}), ...checkOf(t) };
}

/** Pushbericht voor een verlopen taak (dagelijkse ronde): afvinken of naar morgen; tikken opent de taak om zelf te plannen. */
export function overduePayload(t: PushTask, locale?: string): Payload {
  const actions: Payload['actions'] = [
    { action: 'done', title: translate(locale, 'push.done') },
    { action: 'tomorrow', title: translate(locale, 'push.tomorrow') },
  ];
  return {
    title: translate(locale, 'push.overdue', { title: t.title }), body: t.description.slice(0, 140), taskId: t.id, url: '/', actions,
    // Eigen tag: gaat ook af als de oude melding van deze taak er nog staat.
    tag: `overdue-${t.id}`,
    ...(t.repeat_at ? { occurrence: t.repeat_at } : {}),
    ...checkOf(t),
  };
}

/**
 * Staat de taak nog open (niet afgevinkt, niet in de prullenbak), en met `remindAt` nog op die herinnering? Vlak voor
 * elke verzending: tussen het ophalen van de ronde en het versturen kan hij elders afgevinkt of verzet zijn.
 */
export async function stillDue(env: Env, id: string, remindAt?: string | null): Promise<boolean> {
  const row = await env.DB.prepare('SELECT remind_at FROM tasks WHERE id = ? AND done = 0 AND deleted_at IS NULL')
    .bind(id).first<{ remind_at: string | null }>();
  return !!row && (remindAt === undefined || row.remind_at === remindAt);
}

export const RETRY_WINDOW_MS = 15 * 60_000;

/** Zo lang houdt een ronde een herinnering aan één persoon vast terwijl hij verstuurt; breekt hij af, dan verloopt dat. */
const LEASE_MS = 3 * 60_000;

/**
 * Claimt de herinnering `remindAt` van een taak voor één persoon, vlak voor het versturen: de rij in `reminder_sent`
 * krijgt 'lease <tot wanneer> <remind_at>'. Geeft die waarde, of null als er niets te sturen is: een andere ronde is
 * ermee bezig of klaar, of de taak is intussen afgevinkt, verwijderd of verzet.
 */
async function claimReminder(db: D1Database, taskId: string, userId: string, remindAt: string): Promise<string | null> {
  const now = Date.now();
  const lease = `lease ${new Date(now + LEASE_MS).toISOString()} ${remindAt}`;
  const row = await db.prepare(
    `INSERT INTO reminder_sent (task_id, user_id, remind_at)
     SELECT id, ?2, ?3 FROM tasks WHERE id = ?1 AND done = 0 AND deleted_at IS NULL AND remind_at = ?4
     ON CONFLICT (task_id, user_id) DO UPDATE SET remind_at = excluded.remind_at
     WHERE reminder_sent.remind_at != ?4
       AND NOT (substr(reminder_sent.remind_at, 1, 6) = 'lease ' AND substr(reminder_sent.remind_at, 32) = ?4 AND substr(reminder_sent.remind_at, 7, 24) > ?5)
     RETURNING task_id`,
  ).bind(taskId, userId, lease, remindAt, new Date(now).toISOString()).first();
  return row ? lease : null;
}

/** Heeft deze persoon een browser of app om een melding naartoe te sturen? */
const hasDevices = async (db: D1Database, userId: string): Promise<boolean> =>
  !!(await db.prepare('SELECT EXISTS (SELECT 1 FROM push_subscriptions WHERE user_id = ?1) OR EXISTS (SELECT 1 FROM fcm_tokens WHERE user_id = ?1 AND p256dh IS NOT NULL AND auth IS NOT NULL) AS yes')
    .bind(userId).first<{ yes: number }>())?.yes;

/** Verstuurt naar de abonnementen van één gebruiker; in de tests te vervangen. */
export type Sender = typeof sendToAll;

/**
 * Stuurt de verlopen herinneringen. Per taak naar de eigenaar en iedereen die de taak gedeeld kreeg, ieder naar zijn
 * eigen abonnementen en (als er bij hem niets aankwam) zijn eigen fallback-webhook. `reminder_sent` onthoudt per
 * persoon voor welke remind_at hij klaar is (bezorgd, of opgegeven na het retry-venster); `notified` gaat pas op 1
 * als iedereen klaar is. Tijdens het versturen staat er een claim in (claimReminder), zodat twee rondes door elkaar niet
 * dubbel melden; mislukt het, dan gaat die weer weg. Een nieuwe remind_at (snoozen, doorschuiven, wijzigen) telt vanzelf als nog niet gemeld.
 */
export async function runReminders(env: Env, install: InstallPrefs, send: Sender = pushRound()): Promise<void> {
  const all = (await env.DB.prepare(
    // Om de beurt per eigenaar (ieders oudste eerst), zodat iemand met veel taken de rest niet ophoudt.
    'SELECT id,user_id,parent_id,title,description,remind_at,repeat_at,(SELECT suspended_at FROM users WHERE id = user_id) AS suspended FROM (SELECT *, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY remind_at, id) AS turn ' +
    'FROM tasks WHERE done = 0 AND notified = 0 AND deleted_at IS NULL AND remind_at IS NOT NULL AND remind_at <= ?) WHERE turn <= ? ORDER BY turn, remind_at',
  ).bind(new Date().toISOString(), MAX_DUE_PER_OWNER).all<{ id: string; user_id: string; parent_id: string | null; title: string; description: string; remind_at: string; repeat_at: string | null; suspended: string | null }>()).results;
  // Een geschorst account krijgt niets; de taken gelden als gemeld, zodat ze niet elke minuut terugkomen.
  const due = all.filter((t) => !t.suspended);
  if (due.length < all.length) {
    await env.DB.prepare('UPDATE tasks SET notified = 1 WHERE id IN (SELECT value FROM json_each(?))').bind(JSON.stringify(all.filter((t) => t.suspended).map((t) => t.id))).run();
  }
  // Met "Pas als alles klopt" (condall) is de tijd een poort, geen eigen melding (src/condall.ts).
  const gated = await gateReminders(env, due, install.defaultLocale, send);
  // Hoe lang er deze ronde al op iemand gewacht is.
  const spent = new Map<string, number>();
  const tired = (userId: string) => (spent.get(userId) ?? 0) >= PERSON_BUDGET_MS;
  const timed = async <T>(userId: string, work: () => Promise<T>): Promise<T> => {
    const start = Date.now();
    try { return await work(); } finally { spent.set(userId, (spent.get(userId) ?? 0) + Date.now() - start); }
  };

  // Per gebruiker één keer lezen per run (ook als twee taken tegelijk naar hem vragen); null = de gebruiker bestaat niet meer.
  const people = new Map<string, Promise<{ prefs: UserPrefs; reachable: boolean } | null>>();
  const personOf = (userId: string) => {
    let p = people.get(userId);
    if (!p) {
      p = getUser(env.DB, userId).then(async (user) => {
        if (!user) return null;
        const [prefs, devices] = await Promise.all([loadUserPrefs(env, user), hasDevices(env.DB, userId)]);
        return { prefs, reachable: devices || !!prefs.fallbackWebhook };
      });
      people.set(userId, p);
    }
    return p;
  };
  // Taken tegelijk (elke taak is van zichzelf: eigen rijen in reminder_sent, eigen notified), zodat één trage
  // ontvanger de rest niet ophoudt. Per taak gaan de ontvangers wel na elkaar.
  await inParallel(due, SEND_CONCURRENCY, async (t) => {
    const gate = gated.get(t.id);
    if (gate) {
      if (!tired(t.user_id)) await timed(t.user_id, gate).catch((e) => console.error('herinnering versturen mislukt', (e as Error).message));
      return;
    }
    const { results: rows } = await env.DB.prepare(
      "SELECT ? AS user_id UNION SELECT to_user FROM task_shares WHERE task_id = ? AND status = 'accepted'",
    ).bind(t.user_id, t.parent_id ?? t.id).all<{ user_id: string }>(); // deelrijen hangen aan de hoofdtaak
    const { results: sent } = await env.DB.prepare('SELECT user_id FROM reminder_sent WHERE task_id = ? AND remind_at = ?')
      .bind(t.id, t.remind_at).all<{ user_id: string }>();
    const done = new Set(sent.map((r) => r.user_id));
    const overdue = Date.now() - Date.parse(t.remind_at) > RETRY_WINDOW_MS;
    let pending = 0;
    for (const { user_id: userId } of rows) {
      if (done.has(userId)) continue;
      if (tired(userId)) { pending++; continue; }
      const person = await personOf(userId);
      if (!person) continue; // een verdwenen account: niets te sturen, en niet elke minuut opnieuw proberen
      // Intussen afgevinkt, verwijderd of verzet (ook tijdens het versturen naar een vorige ontvanger): niet meer sturen.
      // Niets vastleggen: een nieuwe remind_at komt vanzelf in een volgende ronde.
      if (!(await stillDue(env, t.id, t.remind_at))) return;
      // Kan er iets aankomen, dan eerst claimen; anders valt er niets dubbel te sturen en scheelt het schrijfacties.
      const lease = person.reachable ? await claimReminder(env.DB, t.id, userId, t.remind_at) : null;
      if (person.reachable && !lease) { pending++; continue; }
      const release = () => env.DB.prepare('DELETE FROM reminder_sent WHERE task_id = ? AND user_id = ? AND remind_at = ?').bind(t.id, userId, lease).run();
      let delivered = false;
      try {
        const { ok, total } = await timed(userId, () => send(env, userId, (locale) => reminderPayload(t, locale), install.defaultLocale));
        delivered = ok > 0;
        // Geen abonnement of na 15 minuten nog niets aangekomen: via de fallback-webhook van deze persoon (instelling, of
        // FALLBACK_WEBHOOK voor de beheerder), een generieke webhook die {title, body, taskId, url} als JSON krijgt, in de standaardtaal.
        if (!delivered && (total === 0 || overdue) && person.prefs.fallbackWebhook) {
          delivered = await postWebhook(person.prefs.fallbackWebhook, reminderPayload(t, install.defaultLocale));
        }
      } catch (e) {
        // De volgende minuut opnieuw; de andere ontvangers en taken gaan gewoon door.
        console.error('herinnering versturen mislukt', (e as Error).message);
        if (lease) await release().catch(() => {}); // lukt dat niet, dan verloopt de claim
        pending++;
        continue;
      }
      // Bezorgd, of na het retry-venster nog onbezorgd: niet eindeloos blijven proberen.
      if ((delivered || overdue) && lease) {
        await env.DB.prepare('UPDATE reminder_sent SET remind_at = ? WHERE task_id = ? AND user_id = ? AND remind_at = ?').bind(t.remind_at, t.id, userId, lease).run();
      } else if (delivered || overdue) {
        await env.DB.prepare('INSERT INTO reminder_sent (task_id, user_id, remind_at) VALUES (?, ?, ?) ' +
          'ON CONFLICT (task_id, user_id) DO UPDATE SET remind_at = excluded.remind_at').bind(t.id, userId, t.remind_at).run();
      } else {
        if (lease) await release();
        pending++;
      }
    }
    if (!pending) await env.DB.prepare('UPDATE tasks SET notified = 1 WHERE id = ? AND remind_at = ?').bind(t.id, t.remind_at).run();
  });
}
