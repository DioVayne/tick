import type { Context } from 'hono';
import type { AppEnv } from './index';
import { boundKey, hasPassword, passwordOk } from './auth';
import { HttpError } from './errors';

/** Zelfde rem als /login, voor elke route die een wachtwoord controleert. */
export async function limitAttempts(c: Context<AppEnv>): Promise<void> {
  const { success } = await c.env.LOGIN_LIMITER.limit({ key: c.req.header('cf-connecting-ip') ?? 'onbekend' });
  if (!success) throw new HttpError(429, 'err.too_many_attempts');
}

/**
 * Q-95: een stap die toegang of een adres maakt dat blijft werken als de telefoon is verwijderd (een sleutel, een
 * verhuiscode, een webhook, een pushabonnement). Vanuit de native app vraagt die het wachtwoord: een websessie van de
 * app komt uit een sleutel op een telefoon, en wie die telefoon vindt, mag er niets blijvends mee maken. Dat geldt ook
 * voor de sleutel van de app zelf, op de routes die een sleutel aannemen.
 *
 * Voor ieder ander (een gewone sessie, de dev-bypass, elke andere sleutel) doet dit niets en wordt `password` niet
 * bekeken. Aanroepen na de controle van de invoer en vóór de eerste schrijfactie. De rem telt elke poging met een
 * wachtwoord, ook een goede (zoals bij het wijzigen van het wachtwoord); zonder wachtwoord is er niets te raden.
 */
export async function confirmPassword(c: Context<AppEnv>, password: unknown): Promise<void> {
  const auth = c.get('auth');
  if (!boundKey(auth) && !(auth.kind === 'token' && auth.app)) return;
  const user = c.get('user');
  if (!hasPassword(c.env, user)) throw new HttpError(403, 'err.no_password');
  if (typeof password !== 'string' || !password) throw new HttpError(403, 'err.password_needed');
  await limitAttempts(c);
  if (!(await passwordOk(c.env, user, password))) throw new HttpError(403, 'err.wrong_password'); // 403: bij 401 gaat de app naar /login
}
