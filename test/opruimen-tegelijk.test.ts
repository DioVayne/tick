import { env } from 'cloudflare:workers';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Env } from '../src/index';
import { purgeDemos } from '../src/demo';
import { purgeUnverified } from '../src/signup';
import { createUser, openEnv } from './helpers';
import { betweenEnv } from './tussendoor';

// De opruimronde kiest eerst wie weg mag en wist ze daarna één voor één. Wie intussen bevestigt of zijn demo houdt, blijft.
afterEach(() => vi.restoreAllMocks());
const exists = async (id: string) => !!(await env.DB.prepare('SELECT 1 FROM users WHERE id = ?').bind(id).first());
/** Voert `change` één keer uit, vlak voor het eerste account gewist wordt. */
function atFirstDelete(base: Env, change: () => Promise<unknown>): Env {
  let done = false;
  const { env: e } = betweenEnv(async (sql) => {
    if (done || !/DELETE FROM users/.test(sql)) return;
    done = true;
    await change();
  });
  return { ...base, DB: e.DB };
}

describe('opruimen terwijl iemand bevestigt', () => {
  it('een net bevestigd account blijft, met zijn taken; de rest gaat weg', async () => {
    const old = new Date(Date.now() - 40 * 86_400_000).toISOString();
    const us = [];
    for (let i = 0; i < 3; i++) us.push(await createUser({ verified: false, createdAt: old }));
    const keep = us[1];
    await env.DB.prepare("INSERT INTO tasks (id,user_id,title,description,list,position,source,created_at,updated_at) VALUES (?1,?1,'Blijft','','Inbox',0,'app',?2,?2)").bind(keep.id, old).run();
    const e = atFirstDelete(openEnv, () => env.DB.prepare('UPDATE users SET email_verified_at = ?, verify_deadline = NULL WHERE id = ?').bind(new Date().toISOString(), keep.id).run());
    expect(await purgeUnverified(e, Date.now())).toBe(2);
    expect(await Promise.all(us.map((u) => exists(u.id)))).toEqual([false, true, false]);
    expect(await env.DB.prepare('SELECT title FROM tasks WHERE id = ?').bind(keep.id).first()).toEqual({ title: 'Blijft' });
  });

  it('een demo die net een echt account werd, blijft', async () => {
    const us = [await createUser(), await createUser(), await createUser()];
    const past = new Date(Date.now() - 60_000).toISOString();
    for (const u of us) await env.DB.prepare('UPDATE users SET demo_until = ? WHERE id = ?').bind(past, u.id).run();
    const e = atFirstDelete(openEnv, () => env.DB.prepare('UPDATE users SET demo_until = NULL WHERE id = ?').bind(us[2].id).run());
    expect(await purgeDemos(e, Date.now())).toBe(2);
    expect(await Promise.all(us.map((u) => exists(u.id)))).toEqual([false, false, true]);
  });

  it('een echte databasefout wordt niet verzwegen', async () => {
    const u = await createUser({ verified: false, createdAt: new Date(Date.now() - 40 * 86_400_000).toISOString() });
    const e = atFirstDelete(openEnv, async () => { throw new Error('D1 even weg'); });
    await expect(purgeUnverified(e, Date.now())).rejects.toThrow('D1 even weg');
    expect(await exists(u.id)).toBe(true);
  });
});
