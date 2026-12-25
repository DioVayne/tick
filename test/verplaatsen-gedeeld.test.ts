import { env } from 'cloudflare:workers';
import { beforeAll, describe, expect, it } from 'vitest';
import { call, callAs, createUser, json, type Task } from './helpers';

// Een taak over de grens van een gedeelde lijst slepen, zoals de outbox van de PWA en de native app hem sturen: `list`
// samen met `at` en `sent` (en x-tick-op). De verhuizing lukte, maar het antwoord was 400 err.nothing_to_change.

type User = Awaited<ReturnType<typeof createUser>>;
type ListTask = Task & { shared_list: string | null; claimed_by: { id: string } | null; watch: boolean; pinned: boolean; done_by: { id: string } | null };
const uniq = () => crypto.randomUUID().slice(0, 8);
const as = (u: User | null, path: string, init: RequestInit & { json?: unknown } = {}) => (u ? callAs(u.cookie, path, init) : call(path, init));
const post = (u: User | null, path: string, body: unknown = {}) => as(u, path, { method: 'POST', json: body });
let seq = 0;
const DEV = crypto.randomUUID();
/** Een PATCH zoals uit een outbox: met `at`, `sent` en een volgnummer. */
const outbox = (u: User | null, id: string, body: Record<string, unknown>, op = `${DEV}:${++seq}`) => as(u, `/api/tasks/${id}`, {
  method: 'PATCH', json: { ...body, at: new Date().toISOString(), sent: new Date().toISOString() }, headers: { 'x-tick-op': op },
});
const make = async (u: User | null, body: Record<string, unknown>) => json<ListTask>(await post(u, '/api/tasks', body));
const sharesOn = async (id: string) => (await env.DB.prepare('SELECT count(*) AS n FROM task_shares WHERE task_id = ?').bind(id).first<{ n: number }>())!.n;
const ok = async (res: Response) => {
  const out = await json<ListTask & { key?: string }>(res);
  expect(out.key).toBeUndefined();
  expect(res.status).toBe(200);
  return out;
};

describe('verplaatsen over de grens van een gedeelde lijst met at en sent', () => {
  let sam: User;
  beforeAll(async () => { sam = await createUser({ name: 'Sam' }); });

  /** De beheerder deelt een nieuwe lijst met Sam, die accepteert (en hem onder dezelfde naam ziet). */
  async function shared() {
    const name = `Samen ${uniq()}`;
    await call('/api/lists', { method: 'POST', json: { name } });
    const { list_id } = await json<{ list_id: string }>(await call('/api/shared-lists', { method: 'POST', json: { name, to_user: sam.id } }));
    expect((await post(sam, `/api/shared-lists/${list_id}/accept`)).status).toBe(200);
    return { name, id: list_id };
  }

  it('erin, naar een andere gedeelde lijst en eruit: steeds 200 met de taak zoals hij dan is', async () => {
    const a = await shared(); const b = await shared();
    const t = await make(null, { title: 'x', list: 'Thuis' });
    expect(await ok(await outbox(null, t.id, { list: a.name }))).toMatchObject({ list: a.name, shared_list: a.id });
    expect(await sharesOn(t.id)).toBe(1);
    expect(await ok(await outbox(null, t.id, { list: b.name }))).toMatchObject({ list: b.name, shared_list: b.id });
    expect(await sharesOn(t.id)).toBe(1);
    expect(await ok(await outbox(null, t.id, { list: 'Thuis' }))).toMatchObject({ list: 'Thuis', shared_list: null });
    expect(await sharesOn(t.id)).toBe(0);
  });

  it('ook door een lid, en met position erbij', async () => {
    const a = await shared();
    const t = await make(sam, { title: 'x', list: 'Eigen' });
    expect(await ok(await outbox(sam, t.id, { list: a.name, position: 5 }))).toMatchObject({ shared_list: a.id, position: 5 });
    expect(await ok(await outbox(sam, t.id, { list: 'Eigen', position: 7 }))).toMatchObject({ shared_list: null, position: 7, list: 'Eigen' });
  });

  it('opnieuw versturen na een verloren antwoord verandert niets en geeft weer 200', async () => {
    const a = await shared();
    const t = await make(sam, { title: 'x', list: 'Eigen' });
    const op = `${DEV}:${++seq}`;
    const first = await ok(await outbox(sam, t.id, { list: a.name }, op));
    expect(await ok(await outbox(sam, t.id, { list: a.name }, op))).toMatchObject({ shared_list: a.id, position: first.position });
    expect(await sharesOn(t.id)).toBe(1);
    const back = `${DEV}:${++seq}`;
    await ok(await outbox(sam, t.id, { list: 'Eigen' }, back));
    expect(await ok(await outbox(sam, t.id, { list: 'Eigen' }, back))).toMatchObject({ shared_list: null, list: 'Eigen' });
  });

  it('de rest van dezelfde wijziging gaat nog steeds mee: titel, claimed, watch, pinned en done met zijn metadata', async () => {
    const a = await shared();
    const t = await make(sam, { title: 'x', list: 'Eigen' });
    expect(await ok(await outbox(sam, t.id, { list: a.name, title: 'y', claimed: true, watch: true, pinned: true })))
      .toMatchObject({ shared_list: a.id, title: 'y', claimed_by: { id: sam.id }, watch: true, pinned: true });
    const u = await make(null, { title: 'dagelijks', list: 'Thuis', remind_at: '2099-10-18T08:00:00.000Z', repeat: 'freq=daily' });
    const rolled = await ok(await outbox(null, u.id, { list: a.name, done: true, occurrence: u.repeat!.at, action: 'a1' }));
    expect(rolled).toMatchObject({ shared_list: a.id, done: false });
    expect(rolled.repeat!.at).toBe('2099-10-19T08:00:00.000Z');
    // Een losse occurrence of action naast de verhuizing (zonder done) is geen fout.
    expect(await ok(await outbox(null, u.id, { list: 'Thuis', occurrence: u.repeat!.at, action: 'a2' }))).toMatchObject({ shared_list: null });
  });

  it('een wijziging zonder veld blijft 400, ook met at en sent', async () => {
    const t = await make(null, { title: 'x' });
    expect((await outbox(null, t.id, {})).status).toBe(400);
  });
});
