import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { callAs, callWith, createUser, json, type Task } from './helpers';
import { betweenEnv } from './tussendoor';

describe('een kopie accepteren die mislukt', () => {
  it('de uitnodiging blijft staan en werkt daarna alsnog', async () => {
    const [a, b] = [await createUser(), await createUser()];
    const t = await json<Task>(await callAs(a.cookie, '/api/tasks', { method: 'POST', json: { title: 'Recept' } }));
    const { id } = await json<{ id: string }>(await callAs(a.cookie, '/api/shares', { method: 'POST', json: { task_id: t.id, to_user: b.id, mode: 'copy' } }));
    const share = () => env.DB.prepare('SELECT * FROM task_shares WHERE id = ?').bind(id).first();
    const before = await share();
    expect(before).toMatchObject({ status: 'pending', by_email: 0 });
    const { env: broken } = betweenEnv(async (sql) => { if (/INSERT INTO tasks/.test(sql)) throw new Error('D1 even weg'); });
    expect((await callWith(broken, `/api/shares/${id}/accept`, { method: 'POST', cookie: b.cookie })).status).toBe(500);
    expect(await share()).toEqual(before);
    expect((await callAs(b.cookie, `/api/shares/${id}/accept`, { method: 'POST' })).status).toBe(200);
    expect((await json<Task[]>(await callAs(b.cookie, '/api/tasks'))).map((x) => x.title)).toContain('Recept');
    expect(await share()).toBeNull();
  });
});
