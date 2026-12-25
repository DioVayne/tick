import type { MiddlewareHandler } from 'hono';
import type { AppEnv } from './index';
import { boundKey } from './auth';
import { HttpError } from './errors';

/** Alleen een sessie (of dev-bypass): het API-token en het inbox-token mogen niet aan de instellingen komen. */
export const sessionOnly: MiddlewareHandler<AppEnv> = async (c, next) => {
  const kind = c.get('auth')?.kind;
  if (kind !== 'session' && kind !== 'dev') throw new HttpError(403, 'err.forbidden');
  await next();
};

/**
 * Q-95: een sessie (of dev-bypass), of de sleutel van de native app zelf (`app` op de sleutel, src/pair.ts). Voor de
 * instellingen van het account waar de app een eigen scherm voor heeft. Elke andere sleutel (een gewone volledige
 * sleutel, een inbox-sleutel, API_TOKEN en INBOX_TOKEN) krijgt dezelfde 403 als bij `sessionOnly`.
 * Alleen op routes die een scherm van de app echt aanroept; wat voor de hele Tick geldt weigert de route zelf.
 */
export const sessionOrApp: MiddlewareHandler<AppEnv> = async (c, next) => {
  const auth = c.get('auth');
  const kind = auth?.kind;
  if (kind !== 'session' && kind !== 'dev' && !(kind === 'token' && auth.app === true)) throw new HttpError(403, 'err.forbidden');
  await next();
};

/**
 * Alleen de beheerder, en alleen met een sessie (of dev-bypass): een Bearer-sleutel krijgt 403.
 * Q-95: ook een websessie van de native app (uit een weblink, src/weblogin.ts) krijgt 403. Die komt uit een sleutel
 * op een telefoon; met de sleutel van de beheerder zou iemand anders een herstellink voor elk account kunnen maken.
 */
export const adminOnly: MiddlewareHandler<AppEnv> = async (c, next) => {
  const auth = c.get('auth');
  const kind = auth?.kind;
  if ((kind !== 'session' && kind !== 'dev') || boundKey(auth) || c.get('user')?.role !== 'admin') throw new HttpError(403, 'err.forbidden');
  await next();
};
