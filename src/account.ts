import { Hono } from 'hono';
import type { AppEnv } from './index';
import { HttpError } from './errors';
import { sessionOnly } from './guards';
import { boundKey, bumpSessionVersionStmt, clearCookie, passwordOk, sessionCookie } from './auth';
import { limitAttempts } from './confirm';
import { hashPassword } from './password';
import { getUser } from './users';
import { deleteAccount } from './users-api';
import { mailEnabled } from './mail';
import { mailBacklog } from './mailqueue';
import { inBackground } from './push';
import { openSignup, sendVerifyMail } from './signup';

export const accountApi = new Hono<AppEnv>();
accountApi.use('*', sessionOnly);

export const MIN_PASSWORD = 8;

/**
 * Inloggegevens gewijzigd (wachtwoord gewijzigd of hersteld, elders uitgelogd): alle sessies uit (sessieversie), en
 * ook de toegang die buiten een sessie om openstaat: verhuiscodes (een volledige export zonder inlog) en ongebruikte
 * herstellinks. Voor één batch, zodat het alles of niets is.
 */
export function revokeAccessStmts(db: D1Database, userId: string): D1PreparedStatement[] {
  return [
    bumpSessionVersionStmt(db, userId),
    db.prepare('DELETE FROM move_codes WHERE user_id = ?').bind(userId),
    db.prepare("DELETE FROM account_links WHERE user_id = ? AND kind = 'reset' AND used_at IS NULL").bind(userId),
  ];
}

/**
 * Na een herstel via de mail van een nog onbevestigd adres: iemand anders kan dit account met dat adres gemaakt hebben.
 * Dan vervalt ook wat zonder wachtwoord of sessie blijft werken: sleutels (met de status van gekoppelde telefoons),
 * pushabonnementen en koppelcodes. Ook wat gegevens naar buiten stuurt of van buiten haalt: de webhook, het delen van
 * Home Assistant-triggers en de gekoppelde agenda's (ook die van de telefoon). Alleen als het adres nog onbevestigd is en nog `email` is; vóór het bevestigen in
 * dezelfde batch zetten.
 */
export function revokeDevicesIfUnverifiedStmts(db: D1Database, userId: string, email: string | null): D1PreparedStatement[] {
  const unverified = 'EXISTS (SELECT 1 FROM users WHERE id = ?1 AND email_verified_at IS NULL AND (?2 IS NULL OR email = ?2))';
  return [
    db.prepare(`DELETE FROM devices WHERE key_id IN (SELECT id FROM api_keys WHERE user_id = ?1) AND ${unverified}`).bind(userId, email),
    db.prepare(`DELETE FROM user_settings WHERE user_id = ?1 AND key IN ('fallback_webhook', 'hatrigger:share') AND ${unverified}`).bind(userId, email),
    ...['api_keys', 'push_subscriptions', 'fcm_tokens', 'pair_codes', 'calendar_events', 'calendar_feeds'].map((t) => db.prepare(`DELETE FROM ${t} WHERE user_id = ?1 AND ${unverified}`).bind(userId, email)),
  ];
}

accountApi.post('/password', async (c) => {
  await limitAttempts(c);
  const body = await c.req.json<{ current?: unknown; next?: unknown }>().catch(() => null);
  if (!body || typeof body.current !== 'string' || typeof body.next !== 'string') throw new HttpError(400, 'err.invalid_json');
  const user = c.get('user');
  if (!(await passwordOk(c.env, user, body.current))) throw new HttpError(403, 'err.wrong_password'); // 403, geen 401: de app stuurt bij 401 naar /login
  if (body.next.length < MIN_PASSWORD) throw new HttpError(400, 'err.password_short', { min: MIN_PASSWORD });
  // Wachtwoord en intrekken samen: nooit een nieuw wachtwoord terwijl oude sessies of verhuiscodes nog gelden.
  const db = c.env.DB;
  await db.batch([
    db.prepare('UPDATE users SET password_hash = ? WHERE id = ?').bind(await hashPassword(body.next), user.id),
    ...revokeAccessStmts(db, user.id),
  ]);
  // Een websessie van de native app blijft aan haar sleutel hangen (boundKey), ook met de verse cookie.
  c.header('Set-Cookie', await sessionCookie(c.env, (await getUser(db, user.id))!, undefined, boundKey(c.get('auth'))));
  return c.json({ ok: true });
});

accountApi.post('/delete', async (c) => {
  await limitAttempts(c);
  const body = await c.req.json<{ password?: unknown }>().catch(() => null);
  if (!body || typeof body.password !== 'string') throw new HttpError(400, 'err.invalid_json');
  const user = c.get('user');
  if (!(await passwordOk(c.env, user, body.password))) throw new HttpError(403, 'err.wrong_password'); // 403: bij 401 gaat de app naar /login
  if (user.role === 'admin') {
    // Nooit een Tick zonder beheerder.
    const admins = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM users WHERE role = 'admin'").first<{ n: number }>();
    if ((admins?.n ?? 0) <= 1) throw new HttpError(409, 'err.last_admin');
  }
  await deleteAccount(c.env, user.id);
  // De cookie hoort nu bij niemand meer; de middleware verlengt hem niet omdat de route zelf een cookie zet.
  c.header('Set-Cookie', clearCookie);
  return c.json({ ok: true });
});

accountApi.post('/logout-others', async (c) => {
  const id = c.get('user').id;
  await c.env.DB.batch(revokeAccessStmts(c.env.DB, id));
  c.header('Set-Cookie', await sessionCookie(c.env, (await getUser(c.env.DB, id))!, undefined, boundKey(c.get('auth'))));
  return c.json({ ok: true });
});

/** Bevestigingsmail opnieuw sturen (openbare Tick, onbevestigd adres); de grenzen van reserveMail gelden. */
accountApi.post('/verify', async (c) => {
  const user = c.get('user');
  if (!openSignup(c.env) || !mailEnabled(c.env) || user.email_verified_at || !user.email) throw new HttpError(400, 'err.already_verified');
  await inBackground(c, sendVerifyMail(c.env, user.id, new URL(c.req.url).origin, c.get('lang')), 'bevestigingsmail');
  return c.json({ ok: true, delayed: await mailBacklog(c.env.DB).catch(() => false) });
});

accountApi.get('/', (c) => {
  const { id, name, email, role } = c.get('user');
  return c.json({ id, name, email, role });
});

/** Naam en e-mailadres zoals een profiel ze toestaat: getrimd teruggegeven, anders een 400. */
export function cleanName(v: unknown): string {
  const name = typeof v === 'string' ? v.trim() : "";
  if (!name || name.length > 60) throw new HttpError(400, 'err.invalid_name');
  return name;
}
export function cleanEmail(v: unknown): string {
  const email = typeof v === 'string' ? v.trim() : "";
  if (email.length > 254 || !EMAIL_RE.test(email)) throw new HttpError(400, 'err.invalid_email');
  return email;
}

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

accountApi.patch('/', async (c) => {
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'err.invalid_json');
  const sets: string[] = [];
  const vals: string[] = [];
  if (body.name !== undefined) {
    sets.push('name = ?'); vals.push(cleanName(body.name));
  }
  const id = c.get('user').id;
  // Op een openbare Tick is een nieuw adres pas bevestigd na de mail; dezelfde in andere hoofdletters blijft bevestigd.
  let changed = false;
  if (body.email !== undefined) {
    const email = cleanEmail(body.email);
    const user = c.get('user');
    changed = email.toLowerCase() !== (user.email ?? '').toLowerCase();
    // Een ander adres (niet alleen andere hoofdletters) vraagt het huidige wachtwoord: wie een open sessie in handen
    // krijgt, mag het account niet via "wachtwoord vergeten" naar een eigen adres overnemen.
    if (changed) {
      await limitAttempts(c);
      const password = typeof body.password === 'string' ? body.password : '';
      if (!(await passwordOk(c.env, user, password))) throw new HttpError(403, 'err.wrong_password'); // 403: bij 401 gaat de app naar /login
    }
    sets.push('email = ?'); vals.push(email);
    if (openSignup(c.env) && changed) sets.push('email_verified_at = NULL');
  }
  if (sets.length) {
    const db = c.env.DB;
    const stmts = [db.prepare(`UPDATE users SET ${sets.join(', ')} WHERE id = ?`).bind(...vals, id)];
    // Een ander adres: open bevestigings- en herstellinks vervallen, in dezelfde batch (ook op een Tick zonder openbare
    // aanmelding). Ze hoorden bij het oude adres; ook een link die nog onderweg was, werkt al niet meer (zie createLink).
    if (changed) stmts.push(db.prepare("DELETE FROM account_links WHERE user_id = ? AND kind IN ('verify', 'reset') AND used_at IS NULL").bind(id));
    try {
      await db.batch(stmts);
    } catch (e) {
      if (/UNIQUE constraint failed/.test((e as Error).message)) throw new HttpError(409, 'err.email_taken');
      throw e;
    }
  }
  if (openSignup(c.env) && changed) await inBackground(c, sendVerifyMail(c.env, id, new URL(c.req.url).origin, c.get('lang')), 'bevestigingsmail');
  const { name, email, role } = (await getUser(c.env.DB, id))!;
  return c.json({ id, name, email, role });
});
