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
