import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import type { Env } from '../src/index';
import { callWith } from './helpers';

const e: Env = { ...env, DEMO: 'true' };
const start = (cookie?: string) => callWith(e, '/demo', { method: 'POST', json: {}, cookie });
const cookieOf = (res: Response) => res.headers.get('set-cookie')!.split(';')[0];

describe('een verlopen demo die nog niet is opgeruimd', () => {
  it('een pagina gaat naar inloggen en wist de cookie; /demo begint opnieuw; de API blijft 401', async () => {
    const cookie = cookieOf(await start());
    await env.DB.prepare('UPDATE users SET demo_until = ? WHERE id = ?').bind(new Date(Date.now() - 1000).toISOString(), cookie.split('=')[1].split('.')[1]).run();
    const page = await callWith(e, '/', { cookie, accept: 'text/html' });
    expect(page.status).toBe(302);
    expect(page.headers.get('location')).toBe('/login');
    expect(page.headers.get('set-cookie')).toContain('tick_session=;');
    expect((await callWith(e, '/api/tasks', { cookie })).status).toBe(401);
    const demo = await callWith(e, '/demo', { cookie, accept: 'text/html' });
    expect(demo.status).toBe(200);
    expect(await demo.text()).toContain('/demo.js');
    const fresh = await start(cookie);
    expect(fresh.status).toBe(201);
    expect((await callWith(e, '/api/tasks', { cookie: cookieOf(fresh) })).status).toBe(200);
  });
  it('een lopende demo gaat vanaf /demo gewoon naar de app', async () => {
    const cookie = cookieOf(await start());
    expect((await callWith(e, '/demo', { cookie, accept: 'text/html' })).headers.get('location')).toBe('/');
  });
});
