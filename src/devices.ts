import { Hono } from 'hono';
import type { AppEnv } from './index';
import { HttpError } from './errors';
import { sessionOnly, sessionOrApp } from './guards';

const MAX_NAME = 100;
const MAX_VERSION = 50;
const LOCATIONS = ['always', 'foreground', 'off'];

/** Apparaten die zich melden: alleen een volledige sleutel (de Android-app), geen sessie en geen inbox-sleutel. */
export const deviceApi = new Hono<AppEnv>();

deviceApi.post('/', async (c) => {
  const auth = c.get('auth');
  if (auth?.kind !== 'token') throw new HttpError(403, 'err.forbidden');
  const b = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!b || typeof b !== 'object' || Array.isArray(b)) throw new HttpError(400, 'err.invalid_json');
  const name = typeof b.name === 'string' ? b.name.trim() : '';
  const version = b.app_version === undefined || b.app_version === null ? null : b.app_version;
  if (!name || name.length > MAX_NAME || typeof b.notifications !== 'boolean' || typeof b.location !== 'string' || !LOCATIONS.includes(b.location)
    || (version !== null && (typeof version !== 'string' || version.length > MAX_VERSION))) {
    throw new HttpError(400, 'err.invalid_device');
  }
  await c.env.DB.prepare(
    'INSERT INTO devices (key_id, name, notifications, location, app_version, seen_at) VALUES (?, ?, ?, ?, ?, ?) ' +
    'ON CONFLICT(key_id) DO UPDATE SET name=excluded.name, notifications=excluded.notifications, location=excluded.location, ' +
    'app_version=excluded.app_version, seen_at=excluded.seen_at',
  ).bind(auth.keyId, name, b.notifications ? 1 : 0, b.location, version, new Date().toISOString()).run();
  return c.json({ ok: true });
});

/** Overzicht voor de instellingen: browsers met een push-abonnement en telefoons (de eigen volledige sleutels) met hun laatst gemelde status. */
export const devicesApi = new Hono<AppEnv>();
// Q-95: het overzicht lezen mag ook met de sleutel van de native app (het scherm "Apparaten" van de app).
devicesApi.use('*', (c, next) => (c.req.method === 'GET' && c.req.path === '/api/devices' ? sessionOrApp : sessionOnly)(c, next));

type Status = { name: string; notifications: number; location: string; app_version: string | null; seen_at: string };

devicesApi.get('/', async (c) => {
  const db = c.env.DB;
  const prefs = c.get('install');
  const auth = c.get('auth');
  const userId = auth.userId;
  // Q-95: de app die met zijn eigen sleutel vraagt, krijgt bij zijn eigen telefoon `current: true` ("deze telefoon").
  const own = auth.kind === 'token' ? auth.keyId : null;
  const [browsers, keys, devices] = await Promise.all([
    db.prepare('SELECT endpoint, user_agent, created_at, locale FROM push_subscriptions WHERE user_id = ? ORDER BY created_at, endpoint').bind(userId).all(),
    db.prepare("SELECT id, name, last_used_at FROM api_keys WHERE kind = 'full' AND user_id = ? ORDER BY created_at, id").bind(userId).all<{ id: string; name: string; last_used_at: string | null }>(),
    db.prepare('SELECT key_id, name, notifications, location, app_version, seen_at FROM devices').all<Status & { key_id: string }>(),
  ]);
  const byKey = new Map(devices.results.map((d) => [d.key_id, d]));
  const phones = keys.results.map((k) => ({ key_id: k.id, name: k.name as string | null, last_used_at: k.last_used_at }));
  if (c.get('user').role === 'admin' && c.env.API_TOKEN && !prefs.envApiTokenOff) phones.push({ key_id: 'env-api', name: null, last_used_at: prefs.envApiTokenUsed });
  return c.json({
    browsers: browsers.results,
    phones: phones.map((p) => {
      const d = byKey.get(p.key_id);
      const status = d ? { name: d.name, notifications: !!d.notifications, location: d.location, app_version: d.app_version, seen_at: d.seen_at } : null;
      return { ...p, status, ...(p.key_id === own ? { current: true } : {}) };
    }),
  });
});
