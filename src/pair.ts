import { Hono, type Context } from 'hono';
import type { AppEnv } from './index';
import { dropPhoneFeeds } from './calendar';
import { dropKeyFcmTokens } from './fcm';
import { boundKey } from './auth';
import { HttpError } from './errors';
import { sessionOnly } from './guards';
import { createKey, hashKey, newKey } from './keys';

const MAX_NAME = 60;
const TTL_MS = 2 * 60 * 1000;

/** Koppelcodes: de PWA (met sessie) vraagt er een aan, de Android-app wisselt hem zonder login in voor een full-sleutel. */
export const pairApi = new Hono<AppEnv>();
pairApi.use('*', sessionOnly);

pairApi.post('/', async (c) => {
  // Q-95: nooit met een websessie van de native app. Een koppelcode wordt een sleutel, en die ontstaat alleen uit een
  // echte inlog, niet uit een andere sleutel; geen pagina in de app koppelt een telefoon.
  if (boundKey(c.get('auth'))) throw new HttpError(403, 'err.forbidden');
  const now = new Date();
  // Verlopen en gebruikte rijen ruimen we hier op; een gebruikte rij blijft dus staan tot de volgende aanvraag.
  // Een net gebruikte code van een ander blijft staan, zodat diens PWA nog `used` ziet.
  const userId = c.get('auth').userId;
  // Q-95: `{app: true}` vraagt een code die een app-sleutel mag opleveren (de native app logt zo in). Zonder dat veld,
  // en zonder body (de PWA, oudere apps), is alles zoals het was.
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  const app = !!body && typeof body === 'object' && !Array.isArray(body) && body.app === true;
  await c.env.DB.prepare('DELETE FROM pair_codes WHERE expires_at < ? OR (used_at IS NOT NULL AND user_id = ?)').bind(now.toISOString(), userId).run();
  const code = newKey().slice('tick_'.length);
  const id = crypto.randomUUID();
  const expires_at = new Date(now.getTime() + TTL_MS).toISOString();
  // De kolom `app` (migratie 0046) alleen noemen als hij nodig is.
  await c.env.DB.prepare(`INSERT INTO pair_codes (id, hash, expires_at, user_id${app ? ', app' : ''}) VALUES (?, ?, ?, ?${app ? ', 1' : ''})`)
    .bind(id, await hashKey(code), expires_at, userId).run();
  return c.json(app ? { id, code, expires_at, app: true } : { id, code, expires_at }, 201);
});

pairApi.get('/:id', async (c) => {
  const row = await c.env.DB.prepare('SELECT used_at FROM pair_codes WHERE id = ? AND user_id = ?').bind(c.req.param('id'), c.get('auth').userId).first<{ used_at: string | null }>();
  if (!row) throw new HttpError(404, 'err.not_found');
  return c.json({ used: row.used_at !== null });
});

/**
 * Zonder login: wisselt een koppelcode eenmalig in voor een full-sleutel.
 *
 * Q-95: met `kind: "app"` vraagt de inwisselaar een app-sleutel (de sleutel van de native app zelf). Die komt er
 * alleen als de code daarvoor gemaakt is (`pair_codes.app`, zie hierboven); anders wordt het een gewone sleutel. Het
 * antwoord zegt dan wat het geworden is (`kind`: `app` of `full`). Zonder het veld is verzoek en antwoord precies als
 * altijd: oudere apps merken niets.
 */
export async function redeem(c: Context<AppEnv>) {
  const ip = c.req.header('cf-connecting-ip') ?? 'onbekend';
  const { success } = await c.env.LOGIN_LIMITER.limit({ key: 'pair:' + ip });
  if (!success) throw new HttpError(429, 'err.too_many_attempts');
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  const code = body && typeof body.code === 'string' ? body.code : '';
  const given = body && typeof body.name === 'string' ? body.name.trim().slice(0, MAX_NAME) : '';
  const name = given || 'Android';
  const now = new Date().toISOString();
  // Verbruiken in één statement, zodat dezelfde code nooit twee sleutels oplevert.
  // `RETURNING *`: de kolom `app` (migratie 0046) mag ontbreken; dan is geen code een app-code.
  const used = await c.env.DB.prepare('UPDATE pair_codes SET used_at = ? WHERE hash = ? AND used_at IS NULL AND expires_at > ? RETURNING *')
    .bind(now, await hashKey(code), now).first<{ user_id: string; app?: number }>();
  if (!used) throw new HttpError(400, 'err.invalid_pair_code');
  const asked = !!body && body.kind === 'app';
  const app = asked && used.app === 1;
  const { key, id: keyId } = await createKey(c.env.DB, used.user_id, name, 'full', app);
  // De app geeft zijn oude sleutel mee: die trekken we in (van welk account ook), met de status van de telefoon.
  const old = body && typeof body.old_key === 'string' && body.old_key.startsWith('tick_') ? await hashKey(body.old_key) : null;
  if (old) {
    await c.env.DB.batch([
      c.env.DB.prepare("DELETE FROM devices WHERE key_id IN (SELECT id FROM api_keys WHERE hash = ? AND kind = 'full')").bind(old),
      // Q-64: opnieuw gekoppeld met hetzelfde account: de agenda's van deze telefoon gaan over op de nieuwe sleutel;
      // een ander account krijgt ze niet (die gaan weg met de oude sleutel).
      c.env.DB.prepare("UPDATE calendar_feeds SET key_id = ? WHERE user_id = ? AND key_id IN (SELECT id FROM api_keys WHERE hash = ? AND kind = 'full')")
        .bind(keyId, used.user_id, old),
      ...dropPhoneFeeds(c.env.DB, "SELECT id FROM api_keys WHERE hash = ? AND kind = 'full'", old),
      // Q-95: het push-token van de oude sleutel vervalt; de app meldt het opnieuw met de nieuwe.
      dropKeyFcmTokens(c.env.DB, "SELECT id FROM api_keys WHERE hash = ? AND kind = 'full'", old),
      c.env.DB.prepare("DELETE FROM api_keys WHERE hash = ? AND kind = 'full'").bind(old),
    ]);
  }
  return c.json(asked ? { key, user_id: used.user_id, kind: app ? 'app' : 'full' } : { key, user_id: used.user_id }, 201);
}
