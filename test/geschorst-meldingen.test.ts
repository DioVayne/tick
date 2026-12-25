import { env } from 'cloudflare:workers';
import { describe, expect, it, vi } from 'vitest';
import { runOverdue } from '../src/overdue';
import { loadInstallPrefs, userSettingStmt } from '../src/prefs';
import { runReminders, type Sender } from '../src/push';
import { createUser } from './helpers';

describe('een geschorst account', () => {
  it('krijgt geen herinneringen, geen verlopen-ronde en geen webhook', async () => {
    const [u, other] = [await createUser(), await createUser()];
    const at = new Date(Date.now() - 2 * 86_400_000).toISOString();
    for (const p of [u, other]) {
      await env.DB.prepare("INSERT INTO tasks (id,user_id,title,description,list,position,source,created_at,updated_at,remind_at) VALUES (?1,?1,'T','','Inbox',0,'app',?2,?2,?2)").bind(p.id, at).run();
      await userSettingStmt(env.DB, p.id, 'fallback_webhook', `https://hook.invalid/${p.id}`).run();
      await userSettingStmt(env.DB, p.id, 'overdue_time', '00:00').run();
    }
    await env.DB.prepare('UPDATE users SET suspended_at = ? WHERE id = ?').bind(at, u.id).run();
    const hooks: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => { hooks.push(String(input)); return new Response(null, { status: 200 }); });
    const asked: string[] = [];
    const send: Sender = async (_e, id) => { asked.push(id); return { ok: 0, total: 0 }; };
    await runReminders(env, await loadInstallPrefs(env), send);
    await runOverdue(env, await loadInstallPrefs(env), send);
    vi.restoreAllMocks();
    expect(hooks).toEqual([`https://hook.invalid/${other.id}`, `https://hook.invalid/${other.id}`]);
    expect(asked).not.toContain(u.id);
  });
});
