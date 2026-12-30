// Gekoppelde agenda's: geheime iCal-adressen (Google, Outlook, iCloud) die Tick elk uur ophaalt, zodat de planner vrije
// momenten kan voorstellen. De URL is een geheim: versleuteld in D1 (AES-GCM, sleutel afgeleid van SESSION_SECRET),
// nooit in een antwoord of in de logs. Per afspraak alleen titel en tijden, voor 6 weken vooruit (de agenda-kiezer kan zo ver kijken); bij elke keer
// ophalen worden alleen de verschillen geschreven. Uit met CALENDAR_FEEDS = "false" (dan bestaat niets hiervan).
import { Hono } from 'hono';
import type { AppEnv, Env } from './index';
import { HttpError } from './errors';
import { sessionOnly, sessionOrApp } from './guards';
import { futureBusy, notifyClashes } from './clash';
import { dayStartMs, parseIcs, type CalEvent } from './ics';
import { loadUserPrefs } from './prefs';
import { getUser } from './users';
import { checkCalUrl } from '../public/calurl.js';

export const WINDOW_DAYS = 42;
const DAY = 86_400_000;
/** Ophalen bij het openen van de app: alleen als het langer geleden is dan dit. */
export const OPEN_STALE_MS = 15 * 60_000;
/** De cron ververst een feed na een uur. */
export const CRON_STALE_MS = 60 * 60_000;
const CRON_BATCH = 5;
export const MAX_FEEDS = 10;
export const MAX_FEED_NAME = 60;
const MAX_URL = 2000;
const MAX_BYTES = 5 * 1024 * 1024;
const MAX_EVENTS = 500;
const TIMEOUT_MS = 15_000;

export const calendarOn = (env: Pick<Env, 'CALENDAR_FEEDS'>) => (env.CALENDAR_FEEDS ?? '').trim().toLowerCase() !== 'false';

type FeedRow = {
  id: string; user_id: string; name: string; url_enc: string; url_hash: string; host: string; created_at: string;
  fetched_at: string | null; status: string | null; error: string | null; events: number;
  /** De laatste goede ophaalronde (migratie 0030); null = nog nooit. */
  ok_at?: string | null;
  /** Zelf gekozen kleur (migratie 0041, Q-56): 0..FEED_COLORS-1, een eigen kleur '#rrggbb' (Q-70; de kolom is INTEGER,
   * maar SQLite bewaart tekst die geen getal is gewoon als tekst), of null = automatisch. */
  color?: number | string | null;
  /** Informatief (migratie 0042, Q-61): 1 = tonen, maar telt nergens als bezet; 0 = blokkerend (standaard). */
  info?: number | null;
  /** Q-64 (migratie 0043): een agenda van de telefoon. key_id = de sleutel van de app, device = toestelnaam, phone_cal = agenda op het toestel. */
  key_id?: string | null;
  device?: string | null;
  phone_cal?: string | null;
};

/** Wat de app van een feed ziet: nooit de URL. */
const view = (f: FeedRow) => ({
  id: f.id, name: f.name, host: f.host, created_at: f.created_at, fetched_at: f.fetched_at, status: f.status, error: f.error, events: f.events,
  color: f.color ?? null, info: !!f.info,
  // Q-64: 'phone' = de Android-app stuurt de afspraken zelf; ok_at = wanneer dat voor het laatst lukte.
  source: f.key_id ? 'phone' : 'ical', device: f.key_id ? f.device ?? '' : null, ok_at: f.ok_at ?? null,
});

/** Zoveel kleuren kun je kiezen voor een agenda (SOURCE_COLORS in public/agendagrid.js). */
export const FEED_COLORS = 8;
/** Een geldige kleur voor een agenda: een vaste (0..FEED_COLORS-1), een eigen '#rrggbb' (Q-70, kleine letters), null (automatisch) of undefined (ongeldig). */
export const feedColor = (v: unknown): number | string | null | undefined =>
  v === null ? null
    : Number.isInteger(v) && (v as number) >= 0 && (v as number) < FEED_COLORS ? (v as number)
    : typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v) ? v.toLowerCase() : undefined;

// ---------- versleuteling ----------

const enc = new TextEncoder();
const keys = new Map<string, Promise<{ aes: CryptoKey; mac: CryptoKey }>>();

function feedKeys(secret: string) {
  let k = keys.get(secret);
  if (!k) {
    k = (async () => {
      const base = await crypto.subtle.importKey('raw', enc.encode(secret), 'HKDF', false, ['deriveKey']);
      const salt = enc.encode('tick-calendar');
      const aes = await crypto.subtle.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt, info: enc.encode('feed-url-aes') }, base,
        { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
      const mac = await crypto.subtle.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt, info: enc.encode('feed-url-hash') }, base,
        { name: 'HMAC', hash: 'SHA-256', length: 256 }, false, ['sign']);
      return { aes, mac };
    })();
    keys.set(secret, k);
  }
  return k;
}

const b64 = (b: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(b)));
const unb64 = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));

export async function sealUrl(env: Env, feedId: string, url: string): Promise<string> {
  const { aes } = await feedKeys(env.SESSION_SECRET);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: enc.encode(feedId) }, aes, enc.encode(url));
  return `v1.${b64(iv)}.${b64(ct)}`;
}

export async function openUrl(env: Env, feedId: string, sealed: string): Promise<string> {
  const [v, iv, ct] = sealed.split('.');
  if (v !== 'v1' || !iv || !ct) throw new Error('onbekend formaat');
  const { aes } = await feedKeys(env.SESSION_SECRET);
  const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: unb64(iv), additionalData: enc.encode(feedId) }, aes, unb64(ct));
  return new TextDecoder().decode(plain);
}

export async function hashUrl(env: Env, userId: string, url: string): Promise<string> {
  const { mac } = await feedKeys(env.SESSION_SECRET);
  const sig = await crypto.subtle.sign('HMAC', mac, enc.encode(`${userId}\n${url}`));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/** Een geldig agenda-adres (webcal wordt https), of null. http alleen voor localhost (lokaal testen). */
export function cleanUrl(v: unknown): URL | null {
  if (typeof v !== 'string') return null;
  const s = v.trim().replace(/^webcals?:\/\//i, 'https://');
  if (!s || s.length > MAX_URL) return null;
  try {
    const u = new URL(s);
    if (u.protocol === 'https:') return u;
    if (u.protocol === 'http:' && (u.hostname === 'localhost' || u.hostname === '127.0.0.1')) return u;
    return null;
  } catch {
    return null;
  }
}

// ---------- ophalen ----------

class FetchError extends Error {
  constructor(readonly code: string) { super(code); }
}

/** De tekst van een agenda, hooguit 5 MB; anders een FetchError met een code (nooit de URL). */
async function download(url: string): Promise<string> {
  let res: Response;
  try {
    res = await fetch(url, {
      headers: { accept: 'text/calendar, text/plain;q=0.5, */*;q=0.1', 'user-agent': 'Tick calendar (self-hosted to-do app)' },
      redirect: 'follow', signal: AbortSignal.timeout(TIMEOUT_MS),
    });
  } catch (e) {
    throw new FetchError(e instanceof Error && e.name === 'TimeoutError' ? 'timeout' : 'network');
  }
  if (!res.ok) { res.body?.cancel().catch(() => {}); throw new FetchError(`http:${res.status}`); }
  const reader = res.body?.getReader();
  if (!reader) throw new FetchError('not_ics');
  const chunks: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > MAX_BYTES) { await reader.cancel().catch(() => {}); throw new FetchError('too_big'); }
    chunks.push(value);
  }
  const all = new Uint8Array(size);
  let o = 0;
  for (const c of chunks) { all.set(c, o); o += c.byteLength; }
  const text = new TextDecoder().decode(all);
  if (!text.includes('BEGIN:VCALENDAR')) throw new FetchError('not_ics');
  return text;
}

/**
 * Haalt één feed op en vervangt zijn afspraken (één batch: wissen, invoegen, status). Mislukt het, dan blijven de oude
 * afspraken staan en komt alleen de fout in de status. Geeft de nieuwe rij terug. `claimed`: `fetched_at` staat al op
 * `now` (de cron); `feed` heeft dan nog de vorige waarde.
 */
export async function refreshFeed(env: Env, feed: FeedRow, timeZone: string, now = Date.now(), claimed = false): Promise<FeedRow> {
  const at = new Date(now).toISOString();
  try {
    const url = await openUrl(env, feed.id, feed.url_enc).catch(() => { throw new FetchError('secret'); });
    const text = await download(url);
    const from = now - DAY;
    const events = parseIcs(text, { from, to: now + WINDOW_DAYS * DAY, zone: timeZone, max: MAX_EVENTS });
    return await storeEvents(env, feed, events, timeZone, now, claimed);
  } catch (e) {
    const code = e instanceof FetchError ? e.code : 'parse';
    // Geen URL in de log, alleen welke feed en wat er misging.
    console.warn(`agenda ${feed.id}: ophalen mislukt (${code})`);
    if (!claimed || feed.status !== 'error' || feed.error !== code) await env.DB.prepare("UPDATE calendar_feeds SET fetched_at = ?, status = 'error', error = ? WHERE id = ?").bind(at, code, feed.id).run();
    return { ...feed, fetched_at: at, status: 'error', error: code };
  }
}

/** Een ongewijzigde agenda werkt zijn tijden ("opgehaald", "gelukt") hooguit zo vaak bij, om D1-schrijfacties te sparen. */
export const UNCHANGED_TOUCH_MS = 60 * 60_000;

type StoredEvent = { rid: number; title: string; start_at: string; end_at: string; all_day: number; free: number };
const eventKey = (title: string, start: string, end: string, allDay: number, free: number) => JSON.stringify([title, start, end, allDay, free]);

/**
 * Wat er aan de opgeslagen afspraken van een feed moet veranderen (volgorde maakt niet uit, dubbele tellen apart):
 * de rowids die weg moeten en de nieuwe rijen [titel, begin, einde, hele dag, vrij].
 */
export function eventDiff(stored: StoredEvent[], events: CalEvent[]) {
  const left = new Map<string, number[]>();
  for (const r of stored) {
    const k = eventKey(r.title, r.start_at, r.end_at, r.all_day ? 1 : 0, r.free ? 1 : 0);
    left.set(k, [...(left.get(k) ?? []), r.rid]);
  }
  const add: [string, string, string, number, number][] = [];
  for (const e of events) {
    const row: [string, string, string, number, number] = [e.title, new Date(e.start).toISOString(), new Date(e.end).toISOString(), e.allDay ? 1 : 0, e.free ? 1 : 0];
    const ids = left.get(eventKey(...row));
    if (ids?.length) ids.pop();
    else add.push(row);
  }
  const remove = [...left.values()].flat();
  return { remove, add };
}

/**
 * Werkt de afspraken van een feed bij en meldt nieuwe botsingen met taken. Voor iCal (refreshFeed) en voor de agenda's
 * die de Android-app stuurt (PUT /phone, Q-64). Alleen de verschillen worden geschreven; is er niets veranderd, dan
 * schrijft Tick geen afspraken en de tijden van de feed hooguit eens per UNCHANGED_TOUCH_MS (de gratis D1-limiet is
 * 100.000 geschreven rijen per dag). Een iCal-feed krijgt wel altijd zijn `fetched_at`: daarop wacht het volgende
 * ophalen, en met status 'ok' is dat ook de laatste goede ronde, dus `ok_at` hoeft dan niet mee.
 */
async function storeEvents(env: Env, feed: FeedRow, events: CalEvent[], timeZone: string, now: number, claimed = false): Promise<FeedRow> {
  const at = new Date(now).toISOString();
  const okAt = !feed.key_id && feed.ok_at && feed.status === 'ok' && feed.fetched_at && feed.fetched_at > feed.ok_at ? feed.fetched_at : feed.ok_at;
  const { results: stored } = await env.DB.prepare('SELECT rowid AS rid, title, start_at, end_at, all_day, free FROM calendar_events WHERE feed_id = ?')
    .bind(feed.id).all<StoredEvent>();
  const { remove, add } = eventDiff(stored, events);
  if (!remove.length && !add.length) {
    const healthy = feed.status === 'ok' && !feed.error && feed.events === events.length && !!feed.ok_at;
    if (healthy && feed.key_id && Date.parse(feed.ok_at!) > now - UNCHANGED_TOUCH_MS) return feed;
    if (healthy && !feed.key_id) {
      if (!claimed) await env.DB.prepare('UPDATE calendar_feeds SET fetched_at = ? WHERE id = ?').bind(at, feed.id).run();
      return { ...feed, fetched_at: at };
    }
    await env.DB.prepare("UPDATE calendar_feeds SET fetched_at = ?, ok_at = ?, status = 'ok', error = NULL, events = ? WHERE id = ?")
      .bind(at, at, events.length, feed.id).run();
    // Niets nieuws in de agenda, dus ook geen nieuwe botsingen.
    return { ...feed, fetched_at: at, ok_at: at, status: 'ok', error: null, events: events.length };
  }
  // Voor de melding bij een nieuwe afspraak op het moment van een taak: wat er eerst stond (alle agenda's van deze persoon).
  const before = okAt ? await futureBusy(env.DB, feed.user_id, now) : [];
  // Lopen twee keer bijwerken tegelijk (zelfde verschil berekend), dan voegt de tweede niets dubbel toe: na zijn wissen
  // klopt het aantal rijen niet meer met wat hij verwachtte, en de volgende keer rekent Tick het verschil opnieuw uit.
  const expected = stored.length - remove.length;
  await env.DB.batch([
    env.DB.prepare('DELETE FROM calendar_events WHERE feed_id = ? AND rowid IN (SELECT value FROM json_each(?))').bind(feed.id, JSON.stringify(remove)),
    // Alleen als de feed er nog is (tegelijk ontkoppeld: niets achterlaten).
    env.DB.prepare(`INSERT INTO calendar_events (feed_id, user_id, title, start_at, end_at, all_day, free)
      SELECT ?1, ?2, json_extract(value, '$[0]'), json_extract(value, '$[1]'), json_extract(value, '$[2]'), json_extract(value, '$[3]'), json_extract(value, '$[4]')
      FROM json_each(?3) WHERE EXISTS (SELECT 1 FROM calendar_feeds WHERE id = ?1)
        AND (SELECT COUNT(*) FROM calendar_events WHERE feed_id = ?1) = ?4`).bind(feed.id, feed.user_id, JSON.stringify(add), expected),
    env.DB.prepare("UPDATE calendar_feeds SET fetched_at = ?, ok_at = ?, status = 'ok', error = NULL, events = ? WHERE id = ?").bind(at, at, events.length, feed.id),
  ]);
  // Een mislukte melding laat de nieuwe afspraken staan. Afspraken die niet als bezet tellen, botsen nergens mee.
  // Q-61: een informatieve agenda botst nergens mee.
  const marked = okAt && !feed.info ? await freeTitles(env.DB, feed.user_id) : new Set<string>();
  const busy = feed.info ? [] : events.filter((e) => !e.free && !marked.has(e.title)).map((e) => ({ title: e.title, start: e.start, end: e.end, allDay: !!e.allDay }));
  await notifyClashes(env, feed.user_id, okAt ?? null, before, busy, timeZone, now)
    .catch((e) => console.warn(`agenda ${feed.id}: botsing melden mislukt`, (e as Error).message));
  return { ...feed, fetched_at: at, ok_at: at, status: 'ok', error: null, events: events.length };
}

const feedsOf = async (db: D1Database, userId: string) =>
  (await db.prepare('SELECT * FROM calendar_feeds WHERE user_id = ? ORDER BY created_at, id').bind(userId).all<FeedRow>()).results;

/** Hoogstens zoveel titels die je in Tick op "telt niet als bezet" zet. */
export const MAX_FREE_TITLES = 200;
const MAX_FREE_TITLE = 200;

/** De titels die deze persoon in Tick op "telt niet als bezet" zette. */
export async function freeTitles(db: D1Database, userId: string): Promise<Set<string>> {
  const { results } = await db.prepare('SELECT title FROM calendar_free_titles WHERE user_id = ? LIMIT ?')
    .bind(userId, MAX_FREE_TITLES).all<{ title: string }>();
  return new Set(results.map((r) => r.title));
}

/**
 * De afspraken van vandaag (in UTC min een dag) tot WINDOW_DAYS vooruit, met de namen van de feeds. `free`: de agenda
 * zegt zelf "vrij"; `freeTitles`: de titels die je in Tick op "telt niet als bezet" zette.
 */
async function eventsOf(db: D1Database, userId: string, feeds: FeedRow[], now = Date.now()) {
  const from = new Date(now - DAY).toISOString();
  const to = new Date(now + WINDOW_DAYS * DAY).toISOString();
  const [{ results }, marked] = await Promise.all([
    db.prepare(`SELECT feed_id, title, start_at, end_at, all_day, free FROM calendar_events
      WHERE user_id = ? AND end_at > ? AND start_at < ? ORDER BY start_at LIMIT 2000`).bind(userId, from, to)
      .all<{ feed_id: string; title: string; start_at: string; end_at: string; all_day: number; free: number }>(),
    freeTitles(db, userId),
  ]);
  const infoFeeds = new Set(feeds.filter((f) => f.info).map((f) => f.id));
  return {
    feeds: feeds.map((f) => ({ id: f.id, name: f.name, color: f.color ?? null, info: !!f.info })),
    // Q-61: afspraken uit een informatieve agenda tellen niet als bezet (`free`, zo ziet ook een oudere Android-app ze
    // als vrij) en dragen `info`, zodat de app ze anders kan tonen dan afspraken die de agenda zelf op Vrij zet.
    events: results.map((r) => {
      const info = infoFeeds.has(r.feed_id);
      return { feed: r.feed_id, title: r.title, start: r.start_at, end: r.end_at, allDay: !!r.all_day, free: !!r.free || info, ...(info ? { info: true } : {}) };
    }),
    freeTitles: [...marked],
  };
}

/** Cron-stap: hooguit een paar feeds die langer dan een uur niet opgehaald zijn. */
export async function refreshStaleFeeds(env: Env, now = Date.now()): Promise<number> {
  const cutoff = new Date(now - CRON_STALE_MS).toISOString();
  const { results } = await env.DB.prepare('SELECT * FROM calendar_feeds WHERE key_id IS NULL AND (fetched_at IS NULL OR fetched_at < ?) ' +
    'AND user_id NOT IN (SELECT id FROM users WHERE suspended_at IS NOT NULL) ORDER BY fetched_at LIMIT ?')
    .bind(cutoff, CRON_BATCH).all<FeedRow>();
  if (!results.length) return 0;
  // Eerst als opgehaald markeren: loopt een feed vast (of breekt de cron af), dan komt hij niet elke keer vooraan. Nam een
  // andere cron hem intussen, dan slaat deze hem over.
  const mine = new Set((await env.DB.prepare('UPDATE calendar_feeds SET fetched_at = ?1 WHERE id IN (SELECT value FROM json_each(?2)) AND (fetched_at IS NULL OR fetched_at < ?3) RETURNING id')
    .bind(new Date(now).toISOString(), JSON.stringify(results.map((f) => f.id)), cutoff).all<{ id: string }>()).results.map((r) => r.id));
  const zones = new Map<string, string>();
  for (const f of results) {
    if (!mine.has(f.id)) continue;
    let zone = zones.get(f.user_id);
    if (!zone) {
      const user = await getUser(env.DB, f.user_id);
      zone = user ? (await loadUserPrefs(env, user)).timeZone : env.TIMEZONE || 'UTC';
      zones.set(f.user_id, zone);
    }
    await refreshFeed(env, f, zone, now, true);
  }
  return mine.size;
}

// ---------- API ----------

export const calendarApi = new Hono<AppEnv>();
calendarApi.use('*', async (c, next) => {
  if (!calendarOn(c.env)) throw new HttpError(404, 'err.not_found');
  await next();
});
// De afspraken lezen mag ook met een volledige sleutel (de Android-app kiest er een moment mee, Q-55); agenda's koppelen
// en wissen alleen met een sessie. Een inbox-sleutel nooit.
// Q-95: "telt niet als bezet" mag ook met de sleutel van de native app zelf (de Agenda van de app); elke andere sleutel niet.
calendarApi.use('*', async (c, next) => {
  if (c.req.method === 'PUT' && c.req.path === '/api/calendar/free') return sessionOrApp(c, next);
  // Q-129: en een stille agenda van een ander toestel weghalen (welke precies: `dropSilentPhoneFeed`).
  if (c.req.method === 'DELETE' && c.req.path.startsWith('/api/calendar/feeds/')) return sessionOrApp(c, next);
  const readOnly = (c.req.method === 'GET' && c.req.path.endsWith('/events')) || (c.req.method === 'POST' && c.req.path.endsWith('/refresh'));
  if (readOnly && c.get('auth')?.kind === 'token') return next();
  // Q-64: de agenda's van de telefoon stuurt alleen de Android-app zelf (volledige sleutel).
  if (c.req.path.endsWith('/phone')) {
    if (c.get('auth')?.kind === 'token') return next();
    throw new HttpError(403, 'err.forbidden');
  }
  return sessionOnly(c, next);
});

calendarApi.get('/feeds', async (c) => c.json((await feedsOf(c.env.DB, c.get('user').id)).map(view)));

calendarApi.post('/feeds', async (c) => {
  const body = await c.req.json<{ url?: unknown; name?: unknown }>().catch(() => null);
  if (!body || typeof body !== 'object') throw new HttpError(400, 'err.invalid_json');
  const url = cleanUrl(body.url);
  if (!url) throw new HttpError(400, 'err.calendar_url');
  // Q-62: een geldig adres dat nooit een agenda is (een pagina, een deel- of insluitlink van Google, Outlook of iCloud),
  // met de uitleg wat je wel nodig hebt. De app zegt het al bij het plakken; dit is voor andere clients.
  const check = checkCalUrl(url.href);
  if (check?.level === 'stop') throw new HttpError(400, check.key);
  const name = typeof body.name === 'string' ? body.name.trim() : '';
  if (name.length > MAX_FEED_NAME) throw new HttpError(400, 'err.too_long', { field: 'name', max: MAX_FEED_NAME });
  const user = c.get('user');
  const count = await c.env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_feeds WHERE user_id = ? AND key_id IS NULL').bind(user.id).first<number>('n');
  if ((count ?? 0) >= MAX_FEEDS) throw new HttpError(400, 'err.calendar_too_many', { max: MAX_FEEDS });
  const id = crypto.randomUUID();
  const hash = await hashUrl(c.env, user.id, url.href);
  const row: FeedRow = {
    id, user_id: user.id, name, url_enc: await sealUrl(c.env, id, url.href), url_hash: hash, host: url.hostname,
    created_at: new Date().toISOString(), fetched_at: null, status: null, error: null, events: 0, ok_at: null,
  };
  const res = await c.env.DB.prepare(`INSERT OR IGNORE INTO calendar_feeds (id, user_id, name, url_enc, url_hash, host, created_at)
    VALUES (?, ?, ?, ?, ?, ?, ?)`).bind(row.id, row.user_id, row.name, row.url_enc, row.url_hash, row.host, row.created_at).run();
  if (!res.meta.changes) throw new HttpError(409, 'err.calendar_exists');
  // Meteen ophalen, zodat je ziet of het adres werkt.
  return c.json(view(await refreshFeed(c.env, row, c.get('prefs').timeZone)), 201);
});

/**
 * Q-129: zo lang moet een toestel niets gestuurd hebben voor de app op een ander toestel zijn agenda mag weghalen.
 * `ok_at` loopt bij ongewijzigde agenda's tot UNCHANGED_TOUCH_MS achter op de laatste keer sturen (`storeEvents`); dat
 * uur komt er dus bij, anders telt een toestel dat 47 uur geleden nog stuurde al als twee dagen stil.
 */
export const PHONE_SILENT_MS = 2 * DAY + UNCHANGED_TOUCH_MS;

/**
 * Q-129: "Voortaan van deze telefoon" in de native app. Zijn sleutel mag alleen een agenda weghalen die een ANDER toestel
 * van dezelfde gebruiker stuurde, en alleen als dat hele toestel stil is (geen van zijn agenda's, niet alleen deze) of
 * als zijn sleutel niet meer bestaat. Een iCal-adres blijft 403. De voorwaarde staat ook in het wissen zelf: stuurt het
 * toestel net op dat moment weer, dan blijft alles staan. De oude API_TOKEN ('env-…') staat niet in `api_keys` en geldt
 * daarom nooit als verdwenen.
 */
async function dropSilentPhoneFeed(db: D1Database, userId: string, keyId: string, id: string, now: number) {
  const feed = await db.prepare('SELECT key_id FROM calendar_feeds WHERE id = ? AND user_id = ?').bind(id, userId).first<{ key_id: string | null }>();
  if (!feed) throw new HttpError(404, 'err.not_found');
  if (!feed.key_id) throw new HttpError(403, 'err.forbidden');
  if (feed.key_id === keyId) throw new HttpError(409, 'err.calendar_this_phone');
  const silent = `SELECT f.id FROM calendar_feeds f WHERE f.id = ?1 AND f.user_id = ?2 AND f.key_id IS NOT NULL AND f.key_id <> ?3 AND (
    (f.key_id NOT LIKE 'env-%' AND NOT EXISTS (SELECT 1 FROM api_keys k WHERE k.id = f.key_id))
    OR NOT EXISTS (SELECT 1 FROM calendar_feeds o WHERE o.user_id = f.user_id AND o.key_id = f.key_id
      AND MAX(o.created_at, COALESCE(o.ok_at, ''), COALESCE(o.fetched_at, '')) > ?4))`;
  const args = [id, userId, keyId, new Date(now - PHONE_SILENT_MS).toISOString()];
  const [, del] = await db.batch([
    db.prepare(`DELETE FROM calendar_events WHERE feed_id IN (${silent})`).bind(...args),
    db.prepare(`DELETE FROM calendar_feeds WHERE id IN (${silent})`).bind(...args),
  ]);
  if (!del.meta.changes) throw new HttpError(409, 'err.calendar_phone_active');
}

calendarApi.delete('/feeds/:id', async (c) => {
  const user = c.get('user');
  const id = c.req.param('id');
  const auth = c.get('auth');
  if (auth?.kind === 'token') {
    await dropSilentPhoneFeed(c.env.DB, user.id, auth.keyId, id, Date.now());
    return c.json({ ok: true });
  }
  const [, del] = await c.env.DB.batch([
    c.env.DB.prepare('DELETE FROM calendar_events WHERE feed_id = ? AND user_id = ?').bind(id, user.id),
    c.env.DB.prepare('DELETE FROM calendar_feeds WHERE id = ? AND user_id = ?').bind(id, user.id),
  ]);
  if (!del.meta.changes) throw new HttpError(404, 'err.not_found');
  return c.json({ ok: true });
});

/**
 * Q-56: de kleur van een agenda zelf kiezen (`color`: 0..7, of sinds Q-70 een eigen kleur '#rrggbb'), of terug naar automatisch (`color: null`).
 * Q-61: `info: true` maakt hem informatief (tonen, telt niet als bezet), `info: false` weer blokkerend. Eén of beide.
 */
calendarApi.patch('/feeds/:id', async (c) => {
  const body = await c.req.json<{ color?: unknown; info?: unknown }>().catch(() => null);
  if (!body || typeof body !== 'object') throw new HttpError(400, 'err.invalid_json');
  const sets: string[] = [];
  const args: unknown[] = [];
  if ('color' in body) {
    const color = feedColor(body.color);
    if (color === undefined) throw new HttpError(400, 'err.invalid_json');
    sets.push('color = ?'); args.push(color);
  }
  if ('info' in body) {
    if (typeof body.info !== 'boolean') throw new HttpError(400, 'err.invalid_json');
    sets.push('info = ?'); args.push(body.info ? 1 : 0);
  }
  if (!sets.length) throw new HttpError(400, 'err.invalid_json');
  const user = c.get('user');
  const row = await c.env.DB.prepare(`UPDATE calendar_feeds SET ${sets.join(', ')} WHERE id = ? AND user_id = ? RETURNING *`)
    .bind(...args, c.req.param('id'), user.id).first<FeedRow>();
  if (!row) throw new HttpError(404, 'err.not_found');
  return c.json(view(row));
});

/** Bij het openen van de app: feeds die langer dan 15 minuten niet opgehaald zijn eerst verversen. */
calendarApi.post('/refresh', async (c) => {
  const user = c.get('user');
  const now = Date.now();
  const feeds = await feedsOf(c.env.DB, user.id);
  // Agenda's van een telefoon (Q-64) haalt Tick niet op: die stuurt de app zelf.
  const fresh = await Promise.all(feeds.map((f) => (!f.key_id && (!f.fetched_at || Date.parse(f.fetched_at) < now - OPEN_STALE_MS)
    ? refreshFeed(c.env, f, c.get('prefs').timeZone, now) : f)));
  return c.json({ list: fresh.map(view), ...await eventsOf(c.env.DB, user.id, fresh, now) });
});

/** Afspraken met deze titel tellen (`free: true`) of niet meer (`free: false`) als bezet. Geeft de afspraken terug. */
calendarApi.put('/free', async (c) => {
  const body = await c.req.json<{ title?: unknown; free?: unknown }>().catch(() => null);
  if (!body || typeof body !== 'object' || typeof body.free !== 'boolean') throw new HttpError(400, 'err.invalid_json');
  const title = typeof body.title === 'string' ? body.title : '';
  // Zonder titel ("Bezet", als je agenda alleen tijden deelt) zou het voor alles gelden.
  if (!title.trim()) throw new HttpError(400, 'err.required', { field: 'title' });
  if (title.length > MAX_FREE_TITLE) throw new HttpError(400, 'err.too_long', { field: 'title', max: MAX_FREE_TITLE });
  const user = c.get('user');
  if (body.free) {
    const count = await c.env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_free_titles WHERE user_id = ?').bind(user.id).first<number>('n');
    if ((count ?? 0) >= MAX_FREE_TITLES) throw new HttpError(400, 'err.calendar_free_too_many', { max: MAX_FREE_TITLES });
    await c.env.DB.prepare('INSERT OR IGNORE INTO calendar_free_titles (user_id, title, created_at) VALUES (?, ?, ?)')
      .bind(user.id, title, new Date().toISOString()).run();
  } else {
    await c.env.DB.prepare('DELETE FROM calendar_free_titles WHERE user_id = ? AND title = ?').bind(user.id, title).run();
  }
  return c.json(await eventsOf(c.env.DB, user.id, await feedsOf(c.env.DB, user.id)));
});

calendarApi.get('/events', async (c) => {
  const user = c.get('user');
  return c.json(await eventsOf(c.env.DB, user.id, await feedsOf(c.env.DB, user.id)));
});


// ---------- Q-64: agenda's van de telefoon ----------

/** Zoveel agenda's van één telefoon tegelijk (los van de MAX_FEEDS iCal-adressen). */
export const MAX_PHONE_FEEDS = 10;
const MAX_DEVICE = 100;
const MAX_PHONE_CAL = 64;
const MAX_TITLE = 200;
const YMD = /^(\d{4})-(\d{2})-(\d{2})$/;

type PhoneCal = { id: string; name: string; events: CalEvent[] };

/**
 * Leest één afspraak van de app. Met tijd: `start`/`end` in ms. Hele dag: `start`/`end` als 'JJJJ-MM-DD' (eind
 * exclusief), omgezet met de tijdzone van de gebruiker, net als bij iCal. Ongeldig: null.
 */
export function phoneEvent(v: unknown, zone: string): CalEvent | null {
  if (!v || typeof v !== 'object') return null;
  const e = v as Record<string, unknown>;
  const title = typeof e.title === 'string' ? e.title.trim().slice(0, MAX_TITLE) : '';
  const allDay = e.allDay === true;
  let start: number;
  let end: number;
  if (allDay) {
    const a = typeof e.start === 'string' ? YMD.exec(e.start) : null;
    const b = typeof e.end === 'string' ? YMD.exec(e.end) : null;
    if (!a) return null;
    start = dayStartMs(zone, +a[1], +a[2], +a[3]);
    end = b ? dayStartMs(zone, +b[1], +b[2], +b[3]) : start + DAY;
  } else {
    if (typeof e.start !== 'number' || typeof e.end !== 'number' || !Number.isFinite(e.start) || !Number.isFinite(e.end)) return null;
    start = e.start;
    end = e.end;
  }
  if (!Number.isFinite(start) || !Number.isFinite(end)) return null;
  if (end < start) end = start;
  return { title, start, end, allDay, free: e.free === true };
}

/** De body van PUT /phone, of een HttpError. Afspraken buiten het venster vallen weg; hooguit MAX_EVENTS per agenda. */
function phoneBody(b: unknown, zone: string, now: number): { device: string; select: boolean; calendars: PhoneCal[] } {
  if (!b || typeof b !== 'object' || Array.isArray(b)) throw new HttpError(400, 'err.invalid_json');
  const o = b as Record<string, unknown>;
  const device = typeof o.device === 'string' ? o.device.trim().slice(0, MAX_DEVICE) : '';
  if (!device) throw new HttpError(400, 'err.required', { field: 'device' });
  if (!Array.isArray(o.calendars)) throw new HttpError(400, 'err.invalid_json');
  if (o.calendars.length > MAX_PHONE_FEEDS) throw new HttpError(400, 'err.calendar_too_many', { max: MAX_PHONE_FEEDS });
  const from = now - DAY;
  const to = now + WINDOW_DAYS * DAY;
  const seen = new Set<string>();
  const calendars: PhoneCal[] = [];
  for (const x of o.calendars) {
    if (!x || typeof x !== 'object') throw new HttpError(400, 'err.invalid_json');
    const c = x as Record<string, unknown>;
    const id = typeof c.id === 'string' ? c.id.trim() : '';
    if (!id || id.length > MAX_PHONE_CAL || seen.has(id)) throw new HttpError(400, 'err.invalid_json');
    seen.add(id);
    const name = typeof c.name === 'string' ? c.name.trim().slice(0, MAX_FEED_NAME) : '';
    const raw = Array.isArray(c.events) ? c.events : [];
    const events = raw.map((e) => phoneEvent(e, zone)).filter((e): e is CalEvent => !!e && e.end > from && e.start < to)
      .sort((p, q) => p.start - q.start).slice(0, MAX_EVENTS);
    calendars.push({ id, name, events });
  }
  return { device, select: o.select === true, calendars };
}

/**
 * De Android-app stuurt de afspraken van de agenda's die op de telefoon zijn aangevinkt (komende 6 weken). Per agenda
 * vervangt Tick alle afspraken. `select: true` (de gebruiker vinkte iets aan of uit): de agenda's van deze telefoon
 * worden precies deze lijst (nieuwe erbij, ontbrekende weg). `select: false` (gewone sync): alleen agenda's die er al
 * zijn worden bijgewerkt; een agenda die op de pc is ontkoppeld komt dus niet terug. Het antwoord noemt de agenda's
 * die Tick van deze telefoon heeft (`cal` = het nummer op het toestel), zodat de app zijn vinkjes kan rechtzetten.
 */
calendarApi.put('/phone', async (c) => {
  const auth = c.get('auth');
  if (auth?.kind !== 'token') throw new HttpError(403, 'err.forbidden');
  const user = c.get('user');
  const zone = c.get('prefs').timeZone;
  const now = Date.now();
  const body = phoneBody(await c.req.json().catch(() => null), zone, now);
  const db = c.env.DB;
  const mine = async () => (await db.prepare('SELECT * FROM calendar_feeds WHERE user_id = ? AND key_id = ? ORDER BY created_at, id')
    .bind(user.id, auth.keyId).all<FeedRow>()).results;
  let feeds = await mine();
  if (body.select) {
    const wanted = new Set(body.calendars.map((x) => x.id));
    const gone = feeds.filter((f) => !wanted.has(f.phone_cal ?? ''));
    const have = new Set(feeds.map((f) => f.phone_cal));
    const created = new Date(now).toISOString();
    const stmts: D1PreparedStatement[] = [];
    for (const f of gone) {
      stmts.push(db.prepare('DELETE FROM calendar_events WHERE feed_id = ?').bind(f.id));
      stmts.push(db.prepare('DELETE FROM calendar_feeds WHERE id = ?').bind(f.id));
    }
    for (const x of body.calendars) {
      if (have.has(x.id)) continue;
      const id = crypto.randomUUID();
      stmts.push(db.prepare(`INSERT INTO calendar_feeds (id, user_id, name, url_enc, url_hash, host, created_at, key_id, device, phone_cal)
        VALUES (?, ?, ?, '', ?, '', ?, ?, ?, ?)`).bind(id, user.id, x.name, `phone:${id}`, created, auth.keyId, body.device, x.id));
    }
    if (stmts.length) await db.batch(stmts);
    if (stmts.length) feeds = await mine();
  }
  const byCal = new Map(feeds.map((f) => [f.phone_cal ?? '', f]));
  const out: FeedRow[] = [];
  for (const x of body.calendars) {
    const f = byCal.get(x.id);
    if (!f) continue;
    // De naam en het toestel volgen de telefoon (hernoemd in de agenda-app of nieuwe telefoonnaam).
    if (f.name !== x.name || f.device !== body.device) {
      await db.prepare('UPDATE calendar_feeds SET name = ?, device = ? WHERE id = ?').bind(x.name, body.device, f.id).run();
    }
    out.push(await storeEvents(c.env, { ...f, name: x.name, device: body.device }, x.events, zone, now));
  }
  const sent = new Set(out.map((f) => f.id));
  const all = [...out, ...feeds.filter((f) => !sent.has(f.id))];
  return c.json({ feeds: all.map((f) => ({ ...view(f), cal: f.phone_cal })) });
});

/** De agenda's van een sleutel die verdwijnt (ingetrokken of vervangen bij opnieuw koppelen) gaan mee. */
export const dropPhoneFeeds = (db: D1Database, keyCondition: string, ...args: unknown[]) => [
  db.prepare(`DELETE FROM calendar_events WHERE feed_id IN (SELECT id FROM calendar_feeds WHERE key_id IN (${keyCondition}))`).bind(...args),
  db.prepare(`DELETE FROM calendar_feeds WHERE key_id IN (${keyCondition})`).bind(...args),
];
