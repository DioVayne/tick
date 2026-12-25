import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import type { TaskRow } from '../src/index';
import { callAs, createUser, json, type Task } from './helpers';

// Een back-up terugzetten verandert niets aan met wie je deelt: delen dat afgelopen is, blijft afgelopen, en een taak die
// nu in een gedeelde lijst zit, blijft in die lijst.
type User = Awaited<ReturnType<typeof createUser>>;
const uniq = () => crypto.randomUUID().slice(0, 8);
const post = async (u: User, path: string, body: unknown = {}, status = 200) => {
  const res = await callAs(u.cookie, path, { method: 'POST', json: body });
  expect(res.status, `${path} ${await res.clone().text()}`).toBe(status);
  return res;
};
const add = async (u: User, body: Record<string, unknown>) => json<Task>(await post(u, '/api/tasks', body, 201));
const seen = async (u: User) => (await json<Task[]>(await callAs(u.cookie, '/api/tasks'))).map((t) => t.id);
const backup = async (u: User) => json<Record<string, unknown>>(await callAs(u.cookie, '/api/export'));
const row = async (id: string) => (await env.DB.prepare('SELECT * FROM tasks WHERE id = ?').bind(id).first<TaskRow>())!;
async function share(owner: User, name: string, member: User) {
  const { list_id } = await json<{ list_id: string }>(await post(owner, '/api/shared-lists', { name, to_user: member.id }, 201));
  await post(member, `/api/shared-lists/${list_id}/accept`);
  return list_id;
}

describe('back-up terugzetten en gedeelde lijsten', () => {
  it('een opgeheven gedeelde lijst wordt niet opnieuw gedeeld', async () => {
    const [a, b] = [await createUser(), await createUser()];
    const list = `Klus ${uniq()}`;
    const t = await add(a, { title: 'Schuur', list });
    const kid = await add(a, { title: 'Verf', parent_id: t.id });
    await share(a, list, b);
    await callAs(b.cookie, `/api/tasks/${t.id}`, { method: 'PATCH', json: { claimed: true } });
    const file = await backup(a);
    await post(a, '/api/lists/delete', { name: list, tasks: 'delete' });
    await post(a, '/api/import/backup', file);
    expect(await seen(a)).toEqual(expect.arrayContaining([t.id, kid.id]));
    expect(await seen(b)).not.toContain(t.id);
    expect(await seen(b)).not.toContain(kid.id);
    expect((await callAs(b.cookie, `/api/tasks/${t.id}`, { method: 'PATCH', json: { title: 'x' } })).status).toBe(404);
    expect(await row(t.id)).toMatchObject({ shared_list: null, claimed_by: null, list });
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM task_shares WHERE task_id = ?').bind(t.id).first()).toEqual({ n: 0 });
  });

  it('ook niet via een bestand met alleen de subtaak', async () => {
    const [a, b] = [await createUser(), await createUser()];
    const list = `Klus ${uniq()}`;
    const t = await add(a, { title: 'Schuur', list });
    const kid = await add(a, { title: 'Verf', parent_id: t.id });
    await share(a, list, b);
    const file = await backup(a);
    await post(a, '/api/lists/delete', { name: list, tasks: 'delete' });
    await post(a, '/api/import/backup', { ...file, tasks: (file.tasks as Task[]).filter((x) => x.id === kid.id) });
    expect(await seen(b)).not.toContain(kid.id);
  });

  it('een taak die nu gedeeld is, blijft in de gedeelde lijst; de rest komt wel terug', async () => {
    const [a, b] = [await createUser(), await createUser()];
    const [own, list] = [`Eigen ${uniq()}`, `Samen ${uniq()}`];
    const t = await add(a, { title: 'Oude titel', list: own });
    const kid = await add(a, { title: 'Stap', parent_id: t.id });
    const parent = await add(a, { title: 'Ouder', list: own });
    const loose = await add(a, { title: 'Was subtaak', parent_id: parent.id });
    const file = await backup(a);
    await add(a, { title: 'Begin', list });
    const id = await share(a, list, b);
    for (const [task, change] of [[t, { list, title: 'Nieuwe titel' }], [loose, { parent_id: null, list }]] as const) {
      expect((await callAs(a.cookie, `/api/tasks/${task.id}`, { method: 'PATCH', json: change })).status).toBe(200);
    }
    expect(await seen(b)).toEqual(expect.arrayContaining([t.id, kid.id, loose.id]));
    await post(a, '/api/import/backup', file);
    expect(await row(t.id)).toMatchObject({ title: 'Oude titel', list, shared_list: id });
    expect(await row(kid.id)).toMatchObject({ list, parent_id: t.id });
    expect(await row(loose.id)).toMatchObject({ list, shared_list: id, parent_id: null });
    expect(await seen(b)).toEqual(expect.arrayContaining([t.id, kid.id, loose.id]));
  });
});
