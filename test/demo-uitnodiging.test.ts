import { env } from 'cloudflare:workers';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Env } from '../src/index';
import { hashKey } from '../src/keys';
import { callWith, createUser, openEnv } from './helpers';

const e: Env = { ...openEnv, DEMO: 'true' };
beforeEach(() => { vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('{"id":"x"}', { status: 200 })); });
afterEach(() => vi.restoreAllMocks());

async function startDemo() {
  const res = await callWith(e, '/demo', { method: 'POST', json: {} });
  expect(res.status).toBe(201);
  const cookie = res.headers.get('set-cookie')!.split(';')[0];
  return { cookie, id: cookie.split('=')[1].split('.')[1] };
}

describe('uitnodigingslink openen tijdens een demo', () => {
  for (const expired of [false, true]) {
    it(`de uitnodiging blijft staan en je ziet het aanmeldscherm (demo ${expired ? 'verlopen' : 'loopt'})`, async () => {
      const a = await createUser();
      const t = (await (await callWith(e, '/api/tasks', { method: 'POST', json: { title: 'Samen' }, cookie: a.cookie })).json()) as { id: string };
      const code = crypto.randomUUID();
      const id = crypto.randomUUID();
      const now = Date.now();
      await env.DB.prepare("INSERT INTO email_invites (id, email, from_user, task_id, mode, created_at, expires_at, join_hash) VALUES (?, ?, ?, ?, 'shared', ?, ?, ?)")
        .bind(id, `${id}@ex.test`, a.id, t.id, new Date(now).toISOString(), new Date(now + 86_400_000).toISOString(), await hashKey(code)).run();
      const demo = await startDemo();
      if (expired) await env.DB.prepare('UPDATE users SET demo_until = ? WHERE id = ?').bind(new Date(now - 1000).toISOString(), demo.id).run();
      const res = await callWith(e, `/join/${code}`, { cookie: demo.cookie, accept: 'text/html' });
      expect(res.status).toBe(200);
      expect(await res.text()).toContain(`${id}@ex.test`);
      expect(await env.DB.prepare('SELECT 1 AS ok FROM email_invites WHERE id = ?').bind(id).first()).toEqual({ ok: 1 });
      expect(await env.DB.prepare('SELECT 1 FROM task_shares WHERE to_user = ? AND task_id = ?').bind(demo.id, t.id).first()).toBeNull();
    });
  }
});
