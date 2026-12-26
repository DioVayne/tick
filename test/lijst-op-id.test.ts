import { env } from 'cloudflare:workers';
import { beforeAll, describe, expect, it } from 'vitest';
import type { TaskRow } from '../src/index';
import { callAs, createUser, json, type Task } from './helpers';

// Een client zegt met de vaste id (GET /api/lists) welke lijst hij bedoelt. Een naam kan intussen van een andere, gedeelde
// lijst zijn (hernoemd, of een nieuwe met dezelfde naam) terwijl de wijziging nog in een wachtrij stond.

type User = Awaited<ReturnType<typeof createUser>>;
type List = { name: string; open: number; id: string; shared: { id: string } | null };

const uniq = () => crypto.randomUUID().slice(0, 8);
const GONE = 'abcdefabcdef';
let sam: User; let alex: User;
beforeAll(async () => {
  sam = await createUser({ name: 'Sam' });
  alex = await createUser({ name: 'Alex' });
});

const post = (u: User, path: string, body: unknown = {}) => callAs(u.cookie, path, { method: 'POST', json: body });
const patch = (u: User, id: string, body: unknown) => callAs(u.cookie, `/api/tasks/${id}`, { method: 'PATCH', json: body });
const lists = async (u: User) => json<List[]>(await callAs(u.cookie, '/api/lists'));
const idOf = async (u: User, name: string) => (await lists(u)).find((l) => l.name === name)!.id;
const names = async (u: User) => (await lists(u)).map((l) => l.name);
const row = (id: string) => env.DB.prepare('SELECT * FROM tasks WHERE id = ?').bind(id).first<TaskRow>();
const sharesOn = async (id: string) => (await env.DB.prepare('SELECT count(*) AS n FROM task_shares WHERE task_id = ?').bind(id).first<number>('n'))!;
const add = async (u: User, body: Record<string, unknown>) => {
  const res = await post(u, '/api/tasks', { title: 'x', ...body });
  expect(res.status).toBe(201);
  return json<Task & { shared_list: string | null }>(res);
};
/** Een eigen lijst met één taak; geeft naam en id. */
async function own(u: User, name = `Werk ${uniq()}`) {
  const t = await add(u, { list: name });
  return { name, id: await idOf(u, name), task: t.id };
}
/** Een lijst van Sam, gedeeld met Alex (die accepteert). */
async function shared(name = `Samen ${uniq()}`) {
  await post(sam, '/api/lists', { name });
  const res = await post(sam, '/api/shared-lists', { name, to_user: alex.id });
  expect(res.status).toBe(201);
  const listId = (await json<{ list_id: string }>(res)).list_id;
  expect((await post(alex, `/api/shared-lists/${listId}/accept`)).status).toBe(200);
  return { name, id: await idOf(sam, name), listId };
}
/** De naam van een privélijst gaat naar een gedeelde lijst: Werk wordt Archief en de gedeelde lijst wordt Werk. */
async function swapped() {
  const work = await own(sam);
  const team = await shared();
  const archive = `Archief ${uniq()}`;
  expect((await post(sam, '/api/lists/rename', { from: work.name, to: archive })).status).toBe(200);
  expect((await post(sam, '/api/lists/rename', { from: team.name, to: work.name })).status).toBe(200);
  return { work, team, archive };
}
const key = async (res: Response) => (await json<{ key: string }>(res)).key;

describe('een nieuwe taak met list_id', () => {
  it('gaat mee met een hernoemde lijst, en komt niet in de gedeelde lijst die nu zo heet', async () => {
    const { work, archive } = await swapped();
    const t = await add(sam, { list: work.name, list_id: work.id });
    expect(t).toMatchObject({ list: archive, shared_list: null });
    expect(await sharesOn(t.id)).toBe(0);
  });

  it('is de id weg en is de naam nu van een gedeelde lijst: 409 en geen taak', async () => {
    const team = await shared();
    const id = crypto.randomUUID();
    const res = await post(sam, '/api/tasks', { id, title: 'geheim', list: team.name, list_id: GONE });
    expect(res.status).toBe(409);
    expect(await key(res)).toBe('err.list_changed');
    expect(await row(id)).toBeNull();
    // Daarna met hetzelfde id in Inbox: gewoon gelukt.
    expect((await add(sam, { id, list: 'Inbox' })).list).toBe('Inbox');
  });

  it('is de id weg en is er geen gedeelde lijst met die naam: op naam, zoals altijd', async () => {
    const name = `Nieuw ${uniq()}`;
    expect((await add(sam, { list: name, list_id: GONE })).list).toBe(name);
  });

  it('een bekende gedeelde lijst werkt gewoon; de id van een ander account telt niet', async () => {
    const team = await shared();
    expect((await add(sam, { list: team.name, list_id: team.id })).shared_list).toBe(team.listId);
    const theirs = await idOf(alex, team.name);
    expect((await post(sam, '/api/tasks', { title: 'x', list: team.name, list_id: theirs })).status).toBe(409);
  });

  it('zonder list_id verandert er niets; Inbox blijft Inbox; geen tekst is een 400', async () => {
    const team = await shared();
    expect((await add(sam, { list: team.name })).shared_list).toBe(team.listId);
    expect((await add(sam, { list: 'Inbox', list_id: team.id })).list).toBe('Inbox');
    expect((await post(sam, '/api/tasks', { title: 'x', list: 'a', list_id: 5 })).status).toBe(400);
    expect((await add(sam, { list: 'Inbox', list_id: null })).list).toBe('Inbox');
  });
});

describe('een taak verplaatsen met list_id', () => {
  it('gaat mee met een hernoemde lijst', async () => {
    const { work, archive } = await swapped();
    const t = await add(sam, {});
    const res = await patch(sam, t.id, { list: work.name, list_id: work.id, at: new Date().toISOString() });
    expect(res.status).toBe(200);
    expect(await json(res)).toMatchObject({ list: archive, shared_list: null });
    expect(await sharesOn(t.id)).toBe(0);
  });

  it('is de id weg en is de naam nu van een gedeelde lijst: 409, de taak blijft helemaal zoals hij was', async () => {
    const team = await shared();
    const t = await add(sam, {});
    const res = await patch(sam, t.id, { title: 'anders', list: team.name, list_id: GONE });
    expect(res.status).toBe(409);
    expect(await key(res)).toBe('err.list_changed');
    expect(await row(t.id)).toMatchObject({ title: 'x', list: 'Inbox', shared_list: null });
  });

  it('naar een bekende gedeelde lijst, met andere velden erbij', async () => {
    const team = await shared();
    const t = await add(sam, {});
    const res = await patch(sam, t.id, { title: 'mee', list: 'oude naam', list_id: team.id, at: new Date().toISOString() });
    expect(res.status).toBe(200);
    expect(await json(res)).toMatchObject({ title: 'mee', list: team.name, shared_list: team.listId });
  });
});

describe('lijsten hernoemen, verwijderen, leegmaken en delen met id', () => {
  it('hernoemen volgt de id; nog eens sturen doet niets', async () => {
    const { work, archive } = await swapped();
    const to = `Doos ${uniq()}`;
    expect(await json(await post(sam, '/api/lists/rename', { from: work.name, to, id: work.id }))).toEqual({ moved: 1 });
    expect(await names(sam)).toEqual(expect.arrayContaining([to, work.name]));
    expect(await names(sam)).not.toContain(archive);
    expect(await json(await post(sam, '/api/lists/rename', { from: work.name, to, id: work.id }))).toEqual({ moved: 0 });
    const gone = await post(sam, '/api/lists/rename', { from: work.name, to: `Z ${uniq()}`, id: GONE });
    expect(gone.status).toBe(404);
    expect(await key(gone)).toBe('err.list_unknown');
    expect(await names(sam)).toContain(work.name);
  });

  it('verwijderen opnieuw sturen (antwoord verloren) laat een nieuwe lijst met die naam staan', async () => {
    for (const tasks of ['delete', 'inbox'] as const) {
      const w = await own(sam);
      const send = async () => json(await post(sam, '/api/lists/delete', { name: w.name, tasks, id: w.id }));
      expect(await send()).toEqual(tasks === 'delete' ? { deleted: 1 } : { moved: 1 });
      const fresh = await add(sam, { list: w.name });
      expect(await send()).toEqual(tasks === 'delete' ? { deleted: 0, already: true } : { moved: 0, already: true });
      expect(await row(fresh.id)).toMatchObject({ list: w.name, deleted_at: null });
    }
  });

  it('verwijderen volgt de id en raakt de gedeelde lijst die nu zo heet niet', async () => {
    const { work, team, archive } = await swapped();
    const keep = await add(sam, { list: work.name });
    expect(keep.shared_list).toBe(team.listId);
    expect(await json(await post(sam, '/api/lists/delete', { name: work.name, tasks: 'delete', id: work.id }))).toEqual({ deleted: 1 });
    expect(await names(sam)).not.toContain(archive);
    expect((await row(keep.id))!.deleted_at).toBeNull();
  });

  it('afgevinkte taken opruimen en delen volgen de id; is die weg, dan 404', async () => {
    const { work, archive } = await swapped();
    const keep = await add(sam, { list: work.name });
    await patch(sam, keep.id, { done: true });
    await patch(sam, work.task, { done: true });
    expect(await json(await post(sam, '/api/lists/clear-done', { name: work.name, id: work.id }))).toEqual({ deleted: 1 });
    expect((await row(keep.id))!.deleted_at).toBeNull();
    expect((await row(work.task))!.deleted_at).not.toBeNull();
    expect((await post(sam, '/api/lists/clear-done', { name: work.name, id: GONE })).status).toBe(404);

    const extra = await add(sam, { list: archive });
    expect((await post(sam, '/api/shared-lists', { name: work.name, id: GONE, to_user: alex.id })).status).toBe(404);
    expect((await row(extra.id))!.shared_list).toBeNull();
    const res = await post(sam, '/api/shared-lists', { name: work.name, id: work.id, to_user: alex.id });
    expect(res.status).toBe(201);
    expect((await row(extra.id))!.shared_list).toBe((await json<{ list_id: string }>(res)).list_id);
  });
});

describe('een lijst maken met een voorgestelde id', () => {
  const newId = () => crypto.randomUUID().replaceAll('-', '').slice(0, 12);

  it('krijgt die id; opnieuw sturen doet niets, ook na hernoemen', async () => {
    const name = `Offline ${uniq()}`;
    const id = newId();
    const res = await post(sam, '/api/lists', { name, id });
    expect([res.status, await json(res)]).toEqual([201, { name, id }]);
    expect(await idOf(sam, name)).toBe(id);
    const to = `Anders ${uniq()}`;
    await post(sam, '/api/lists/rename', { from: name, to, id });
    expect(await json(await post(sam, '/api/lists', { name, id }))).toEqual({ name: to, id });
    expect(await names(sam)).not.toContain(name);
    expect((await add(sam, { list: name, list_id: id })).list).toBe(to);
  });

  it('bestaat de naam al, dan houdt die lijst haar id; is ze gedeeld, dan komt een taak er niet in', async () => {
    const team = await shared();
    const id = newId();
    expect(await json(await post(sam, '/api/lists', { name: team.name, id }))).toEqual({ name: team.name, id: team.id });
    expect((await post(sam, '/api/tasks', { title: 'x', list: team.name, list_id: id })).status).toBe(409);
  });

  it('een id van een ander account wordt niet overgenomen, een ongeldige id is een 400', async () => {
    const theirs = (await own(alex)).id;
    const name = `Offline ${uniq()}`;
    const got = await json<{ id: string }>(await post(sam, '/api/lists', { name, id: theirs }));
    expect(got.id).toMatch(/^[0-9a-f]{12}$/);
    expect(got.id).not.toBe(theirs);
    expect(await idOf(sam, name)).toBe(got.id);
    expect((await post(sam, '/api/lists', { name, id: 'NIET-GOED' })).status).toBe(400);
  });

  it('zonder id blijft het antwoord zoals het was', async () => {
    const name = `Leeg ${uniq()}`;
    expect(await json(await post(sam, '/api/lists', { name }))).toEqual({ name });
  });
});

describe('een oude id wijst nooit ineens naar een gedeelde lijst', () => {
  it('accepteren van een lijst met de naam van een verdwenen eigen lijst geeft een nieuwe id', async () => {
    const w = await own(alex);
    // De laatste taak verhuist: de lijst bestaat niet meer, maar haar id stond nog in de tabel.
    await patch(alex, w.task, { list: 'Inbox' });
    const team = await shared(w.name);
    expect((await lists(alex)).find((l) => l.name === w.name)).toMatchObject({ shared: { id: team.listId } });
    expect(await idOf(alex, w.name)).not.toBe(w.id);
    expect((await post(alex, '/api/tasks', { title: 'geheim', list: w.name, list_id: w.id })).status).toBe(409);
  });

  it('een gedeelde lijst hernoemen naar de naam van een verdwenen lijst houdt haar eigen id', async () => {
    const w = await own(sam);
    await patch(sam, w.task, { list: 'Inbox' });
    const team = await shared();
    await post(sam, '/api/lists/rename', { from: team.name, to: w.name });
    expect(await idOf(sam, w.name)).toBe(team.id);
    expect((await post(sam, '/api/tasks', { title: 'geheim', list: w.name, list_id: w.id })).status).toBe(409);
  });
});

it('GET /api/config zegt dat deze Tick lijsten op id kent', async () => {
  expect(await json(await callAs(sam.cookie, '/api/config'))).toMatchObject({ listIds: true });
});
