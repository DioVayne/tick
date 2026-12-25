import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import type { TaskRow } from '../src/index';
import { callAs, callWith, createUser, json, type Task } from './helpers';
import { betweenEnv } from './tussendoor';

// De eigenaar heft een gedeelde lijst op (of haalt iemand eruit) precies terwijl er een taak in gemaakt of gesleept wordt.
type User = Awaited<ReturnType<typeof createUser>>;
const post = (u: User, path: string, body: unknown = {}) => callAs(u.cookie, path, { method: 'POST', json: body });
async function shared() {
  const [a, b] = [await createUser(), await createUser()];
  const list = `Samen ${crypto.randomUUID().slice(0, 8)}`;
  await post(a, '/api/tasks', { title: 'Begin', list });
  const { list_id: id } = await json<{ list_id: string }>(await post(a, '/api/shared-lists', { name: list, to_user: b.id }));
  expect((await post(b, `/api/shared-lists/${id}/accept`)).status).toBe(200);
  return { a, b, list, id };
}
function before(re: RegExp, act: () => Promise<unknown>) {
  let done = false;
  return betweenEnv(async (sql) => { if (!done && re.test(sql)) { done = true; await act(); } }).env;
}
const row = (id: string) => env.DB.prepare('SELECT * FROM tasks WHERE id = ?').bind(id).first<TaskRow>();

describe('taak in een gedeelde lijst die net verdwijnt', () => {
  for (const [what, act] of [
    ['opgeheven', (s: Awaited<ReturnType<typeof shared>>) => post(s.a, '/api/lists/delete', { name: s.list, tasks: 'inbox' })],
    ['lid eruit gehaald', (s: Awaited<ReturnType<typeof shared>>) => callAs(s.a.cookie, `/api/shared-lists/${s.id}/members/${s.b.id}`, { method: 'DELETE' })],
  ] as const) {
    it(`${what}: een nieuwe taak van het lid blijft van hemzelf`, async () => {
      const s = await shared();
      const e = before(/INSERT INTO tasks/, () => act(s));
      const res = await callWith(e, '/api/tasks', { method: 'POST', json: { title: 'Nieuw', list: s.list }, cookie: s.b.cookie });
      expect(res.status, await res.clone().text()).toBe(201);
      const t = (await res.json()) as Task;
      expect(await row(t.id)).toMatchObject({ user_id: s.b.id, shared_list: null, list: s.list });
    });
  }

  it('de eigenaar maakt zelf een taak: geen verwijzing naar een lijst die niet bestaat', async () => {
    const s = await shared();
    const e = before(/INSERT INTO tasks/, () => post(s.a, '/api/lists/delete', { name: s.list, tasks: 'inbox' }));
    const t = (await (await callWith(e, '/api/tasks', { method: 'POST', json: { title: 'Nieuw', list: s.list }, cookie: s.a.cookie })).json()) as Task;
    expect(await row(t.id)).toMatchObject({ user_id: s.a.id, shared_list: null });
  });

  it('een eigen taak erin slepen: blijft een eigen taak', async () => {
    const s = await shared();
    const t = await json<Task>(await post(s.b, '/api/tasks', { title: 'Van mij' }));
    const e = before(/SET shared_list = \?/, () => post(s.a, '/api/lists/delete', { name: s.list, tasks: 'inbox' }));
    const res = await callWith(e, `/api/tasks/${t.id}`, { method: 'PATCH', json: { list: s.list }, cookie: s.b.cookie });
    expect(res.status, await res.clone().text()).toBe(200);
    expect(await row(t.id)).toMatchObject({ user_id: s.b.id, shared_list: null });
  });
});
