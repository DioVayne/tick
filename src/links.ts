import { Hono, type Context } from 'hono';
import type { AppEnv } from './index';
import { HttpError } from './errors';
import { cleanEmail, cleanName, MIN_PASSWORD, revokeAccessStmts, revokeDevicesIfUnverifiedStmts } from './account';
import { sessionCookie } from './auth';
import { linkPage } from './login';
import { hashPassword } from './password';
import { getUser } from './users';
import { tryWelcomeTask } from './welcome';
import { markVerifiedStmt } from './signup';
import { claimEmailInvites } from './invites';
import { hashKey, newKey } from './keys';

export const INVITE_TTL_MS = 7 * 86_400_000;
export const RESET_TTL_MS = 3_600_000;

export const VERIFY_TTL_MS = 7 * 86_400_000;

export type LinkKind = 'invite' | 'reset' | 'verify';

/**
 * Maakt een eenmalige link-code; alleen de hash komt in de database. Ruimt eerst verlopen en gebruikte links op.
 * `email`: het adres waar de link heen gemaild wordt. Dan werkt hij alleen zolang dat nog het adres van het account is
 * (een link die naar een oud adres ging, bevestigt of herstelt het nieuwe nooit). Links van de beheerder: null.
 */
export async function createLink(db: D1Database, kind: LinkKind, createdBy: string, userId: string | null, email: string | null = null): Promise<{ code: string; expires_at: string }> {
  const now = Date.now();
  const code = newKey().slice('tick_'.length);
  const expires_at = new Date(now + (kind === 'invite' ? INVITE_TTL_MS : kind === 'verify' ? VERIFY_TTL_MS : RESET_TTL_MS)).toISOString();
  await db.prepare('DELETE FROM account_links WHERE expires_at < ? OR used_at IS NOT NULL').bind(new Date(now).toISOString()).run();
  await db.prepare('INSERT INTO account_links (id, hash, kind, user_id, created_by, expires_at, email) VALUES (?, ?, ?, ?, ?, ?, ?)')
    .bind(crypto.randomUUID(), await hashKey(code), kind, userId, createdBy, expires_at, email).run();
  return { code, expires_at };
}

/** Voor de WHERE van een link: geen adres (beheerder, uitnodiging), of nog steeds het adres van het account (NOCASE). */
const SAME_ADDRESS = '(email IS NULL OR email = (SELECT u.email FROM users u WHERE u.id = account_links.user_id))';

/** Is de link nog te gebruiken (bestaat, juiste soort, niet verlopen, niet gebruikt, zelfde adres)? Verbruikt hem niet. */
export async function linkValid(db: D1Database, kind: LinkKind, code: string): Promise<boolean> {
  const row = await db.prepare(`SELECT 1 AS ok FROM account_links WHERE hash = ? AND kind = ? AND used_at IS NULL AND expires_at > ? AND ${SAME_ADDRESS}`)
    .bind(await hashKey(code), kind, new Date().toISOString()).first();
  return !!row;
}

/** Verbruikt de link in één statement; null als hij onbekend, verlopen, al gebruikt of voor een ander adres is. */
export async function consumeLink(db: D1Database, kind: LinkKind, code: string): Promise<{ user_id: string | null; created_by: string; email: string | null } | null> {
  const now = new Date().toISOString();
  return db.prepare(`UPDATE account_links SET used_at = ? WHERE hash = ? AND kind = ? AND used_at IS NULL AND expires_at > ? AND ${SAME_ADDRESS} RETURNING user_id, created_by, email`)
    .bind(now, await hashKey(code), kind, now).first<{ user_id: string | null; created_by: string; email: string | null }>();
}

/** De publieke pagina's /invite/:code en /reset/:code (vóór de auth-middleware gemonteerd). */
export const linkPages = new Hono<AppEnv>();

async function limited(c: Context<AppEnv>) {
  const { success } = await c.env.LOGIN_LIMITER.limit({ key: 'link:' + (c.req.header('cf-connecting-ip') ?? 'onbekend') });
  if (!success) throw new HttpError(429, 'err.too_many_attempts');
}

for (const kind of ['invite', 'reset'] as const) {
  linkPages.get(`/${kind}/:code`, async (c) => {
    await limited(c);
    return c.html(linkPage(c.get('lang'), kind, await linkValid(c.env.DB, kind, c.req.param('code'))));
  });
}

export function checkPassword(v: unknown): string {
  if (typeof v !== 'string' || v.length < MIN_PASSWORD) throw new HttpError(400, 'err.password_short', { min: MIN_PASSWORD });
  return v;
}

linkPages.post('/invite/:code', async (c) => {
  await limited(c);
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'err.invalid_json');
  const name = cleanName(body.name);
  const email = cleanEmail(body.email);
  const password = checkPassword(body.password);
  const db = c.env.DB;
  const code = c.req.param('code');
  // Eerst de link: zonder geldige link mag de route niet verraden of een e-mailadres al bestaat.
  if (!(await linkValid(db, 'invite', code))) throw new HttpError(400, 'err.link_invalid');
  // Controleren vóór het verbruiken: een mislukte poging maakt de link niet op.
  if (await db.prepare('SELECT 1 FROM users WHERE email = ?').bind(email).first()) throw new HttpError(409, 'err.email_taken');
  if (!(await consumeLink(db, 'invite', code))) throw new HttpError(400, 'err.link_invalid');
  const id = crypto.randomUUID();
  try {
    // Via een link van de beheerder: het adres geldt als bevestigd (de beheerder kent deze persoon).
    const ts = new Date().toISOString();
    await db.prepare("INSERT INTO users (id, name, email, password_hash, role, session_version, created_at, email_verified_at) VALUES (?, ?, ?, ?, 'member', 1, ?, ?)")
      .bind(id, name, email, await hashPassword(password), ts, ts).run();
  } catch (e) {
    // Zelfde adres net tussendoor vergeven: de link is dan wel verbruikt.
    if (/UNIQUE constraint failed/.test((e as Error).message)) throw new HttpError(409, 'err.email_taken');
    throw e;
  }
  await tryWelcomeTask(c.env, id, c.get('lang')); // de uitleg-taak met subtaken (src/welcome.ts)
  c.header('Set-Cookie', await sessionCookie(c.env, (await getUser(db, id))!));
  return c.json({ ok: true }, 201);
});

linkPages.post('/reset/:code', async (c) => {
  await limited(c);
  const body = await c.req.json<Record<string, unknown>>().catch(() => null);
  const password = checkPassword(body?.password);
  const db = c.env.DB;
  const link = await consumeLink(db, 'reset', c.req.param('code'));
  if (!link?.user_id) throw new HttpError(400, 'err.link_invalid');
  const id = link.user_id;
  // Een link uit "Wachtwoord vergeten?" (/forgot, door het account zelf aangevraagd) is per mail gekomen: wie hem
  // opent, heeft het adres in handen. Dat bevestigt het adres (en zet uitnodigingen om); een link van de beheerder niet.
  const fromMail = link.created_by === id;
  // Nieuw wachtwoord en intrekken samen: sessies, verhuiscodes en de andere herstellinks vervallen. Het wachtwoord
  // alleen als het adres nog dat van de link is (consumeLink keek al; dit sluit ook het moment daarna uit).
  const stmts = [
    db.prepare('UPDATE users SET password_hash = ?1 WHERE id = ?2 AND (?3 IS NULL OR email = ?3)').bind(await hashPassword(password), id, link.email),
    ...revokeAccessStmts(db, id),
  ];
  // Was het adres nog niet bevestigd, dan had iemand anders het account met dit adres kunnen maken: diens sleutels,
  // gekoppelde telefoons, pushmeldingen en koppelcodes vervallen ook (vóór het bevestigen, in dezelfde batch).
  if (fromMail) stmts.push(...revokeDevicesIfUnverifiedStmts(db, id, link.email), markVerifiedStmt(db, id, link.email));
  const done = await db.batch(stmts);
  if (!done[0].meta.changes) throw new HttpError(400, 'err.link_invalid'); // account weg of adres intussen gewijzigd
  if (fromMail && done.at(-1)!.meta.changes) await claimEmailInvites(c.env, id);
  const user = await getUser(db, id);
  if (!user) throw new HttpError(400, 'err.link_invalid'); // account intussen verwijderd
  // Geschorst: het wachtwoord is gewijzigd, maar geen sessie (inloggen zegt dan dat het account geschorst is).
  if (!user.suspended_at) c.header('Set-Cookie', await sessionCookie(c.env, user));
  return c.json({ ok: true });
});
