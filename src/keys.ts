import { Hono } from 'hono';
import type { AppEnv } from './index';
import { dropPhoneFeeds } from './calendar';
import { dropKeyFcmTokens } from './fcm';
import { boundKey } from './auth';
import { confirmPassword } from './confirm';
import { HttpError } from './errors';
import { sessionOnly } from './guards';
import { setSetting } from './prefs';

const MAX_NAME = 60;

/** Nieuwe sleutel: `tick_` + 32 willekeurige bytes als base64url (43 tekens). */
export function newKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return 'tick_' + btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** SHA-256 als hex; alleen dit wordt bewaard, nooit de sleutel zelf. */
export async function hashKey(key: string): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key)));
  return [...digest].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Maakt een sleutel aan en geeft hem eenmalig terug; alleen de hash komt in de database.
 *
 * `app` (Q-95): de sleutel van de native app zelf, die ook een weblink mag vragen (src/weblogin.ts). Alleen het
 * inwisselen van een koppelcode (src/pair.ts) geeft dat mee; het sleutelscherm (POST /api/keys hieronder) nooit, en
 * geen route zet het later op een bestaande sleutel. De kolom `app` wordt alleen genoemd als hij nodig is: een gewone
 * sleutel maken werkt dan ook op een database waar migratie 0046 nog niet gedraaid is.
 */
export async function createKey(db: D1Database, userId: string, name: string, kind: 'full' | 'inbox', app = false) {
  const key = newKey();
  const row = { id: crypto.randomUUID(), name, kind, hint: key.slice(-4), created_at: new Date().toISOString() };
  const isApp = app && kind === 'full';
  await db.prepare(`INSERT INTO api_keys (id, name, kind, hash, hint, created_at, user_id${isApp ? ', app' : ''}) VALUES (?, ?, ?, ?, ?, ?, ?${isApp ? ', 1' : ''})`)
    .bind(row.id, row.name, row.kind, await hashKey(key), row.hint, row.created_at, userId).run();
  return { ...row, key };
}

/** Verwijdert één sleutel van deze gebruiker met alles wat eraan hangt. Websessies uit de sleutel (src/auth.ts) eindigen vanzelf. */
const dropKey = (db: D1Database, id: string, userId: string) => db.batch([
  db.prepare('DELETE FROM api_keys WHERE id = ? AND user_id = ?').bind(id, userId),
  db.prepare('DELETE FROM devices WHERE key_id = ?').bind(id),
  ...dropPhoneFeeds(db, '?', id), // Q-64: de agenda's die deze telefoon stuurde
  dropKeyFcmTokens(db, '?', id), // Q-95: en zijn push-token (native app)
]);

export const keysApi = new Hono<AppEnv>();

// Q-95: uitloggen in de app: de sleutel verwijdert zichzelf, nooit een andere (het verzoek noemt er geen). Staat vóór
// `sessionOnly`, want dit is juist alleen voor een volledige sleutel uit de lijst: een sessie, de dev-bypass en de oude
// API_TOKEN krijgen 403 (een inbox-sleutel al eerder). Een Tick zonder deze route antwoordt een sleutel ook met 403.
keysApi.delete('/self', async (c) => {
  const auth = c.get('auth');
  if (auth.kind !== 'token' || isEnvId(auth.keyId)) throw new HttpError(403, 'err.forbidden');
  await dropKey(c.env.DB, auth.keyId, auth.userId);
  return c.json({ ok: true });
});

keysApi.use('*', sessionOnly);

// De oude secrets (API_TOKEN, INBOX_TOKEN) staan als vaste rijen in de lijst.
const ENV_KEYS = {
  'env-api': { kind: 'full', secret: 'API_TOKEN', off: 'env_api_token_off', used: 'env_api_token_used' },
  'env-inbox': { kind: 'inbox', secret: 'INBOX_TOKEN', off: 'env_inbox_token_off', used: 'env_inbox_token_used' },
} as const;
type EnvId = keyof typeof ENV_KEYS;
const isEnvId = (id: string): id is EnvId => Object.hasOwn(ENV_KEYS, id);

keysApi.get('/', async (c) => {
  const { results } = await c.env.DB.prepare('SELECT id, name, kind, hint, created_at, last_used_at FROM api_keys WHERE user_id = ? ORDER BY created_at, id').bind(c.get('auth').userId).all();
  const prefs = c.get('install');
  const off = { 'env-api': prefs.envApiTokenOff, 'env-inbox': prefs.envInboxTokenOff };
  const used = { 'env-api': prefs.envApiTokenUsed, 'env-inbox': prefs.envInboxTokenUsed };
  const envRows = (Object.keys(ENV_KEYS) as EnvId[])
    // Q-95: niet in een websessie van de native app; die mag ze ook niet aan- of uitzetten (zie hieronder).
    .filter((id) => c.get('user').role === 'admin' && !boundKey(c.get('auth')) && !!c.env[ENV_KEYS[id].secret])
    .map((id) => ({ id, kind: ENV_KEYS[id].kind, off: off[id], last_used_at: used[id] }));
  return c.json({ keys: results, env: envRows });
});

keysApi.post('/', async (c) => {
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'err.invalid_json');
  const name = typeof body.name === 'string' ? body.name.trim() : '';
  if (!name || name.length > MAX_NAME) throw new HttpError(400, 'err.invalid_key_name');
  if (body.kind !== 'full' && body.kind !== 'inbox') throw new HttpError(400, 'err.invalid_key_kind');
  // Q-95: vanuit de native app alleen met het wachtwoord: een sleutel blijft werken als de telefoon is verwijderd.
  await confirmPassword(c, body.password);
  return c.json(await createKey(c.env.DB, c.get('auth').userId, name, body.kind), 201);
});

keysApi.patch('/:id', async (c) => {
  const id = c.req.param('id');
  if (!isEnvId(id)) throw new HttpError(404, 'err.not_found');
  if (c.get('user').role !== 'admin') throw new HttpError(403, 'err.admin_only');
  // Q-95: niet met een websessie van de native app (zie adminOnly in src/guards.ts): dit geldt voor de hele Tick.
  if (boundKey(c.get('auth'))) throw new HttpError(403, 'err.forbidden');
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'err.invalid_json');
  if (typeof body.off !== 'boolean') throw new HttpError(400, 'err.invalid_off');
  await setSetting(c.env.DB, ENV_KEYS[id].off, body.off ? '1' : null);
  // Q-95: een uitgezette sleutel krijgt ook geen push meer in de native app.
  if (body.off) await dropKeyFcmTokens(c.env.DB, '?', id).run();
  return c.json({ ok: true });
});

keysApi.delete('/:id', async (c) => {
  const id = c.req.param('id');
  // Alleen een eigen sleutel; het devices-rijtje gaat mee, maar alleen als de sleutel echt van deze gebruiker is.
  const own = await c.env.DB.prepare('SELECT id FROM api_keys WHERE id = ? AND user_id = ?').bind(id, c.get('auth').userId).first();
  if (!own) throw new HttpError(404, 'err.not_found');
  await dropKey(c.env.DB, id, c.get('auth').userId);
  return c.json({ ok: true });
});
