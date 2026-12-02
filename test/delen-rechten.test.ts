import { env } from 'cloudflare:workers';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Env, TaskRow } from '../src/index';
import { userSettingStmt } from '../src/prefs';
import type { Payload } from '../src/push';
import { callAs, callWith, createUser, json } from './helpers';

// Q-24: vijf randgevallen rond delen en rechten. Wie wat ziet als een taak van eigenaar wisselt, een lijst ophoudt
// of een gedeelde trigger afgaat.

type User = Awaited<ReturnType<typeof createUser>>;
type Row = { id: string; list: string; shared_list: string | null; user_id: string };

const uniq = () => crypto.randomUUID().slice(0, 8);
const mk = (name = `Lid ${uniq()}`) => createUser({ name });
const as = (u: User, path: string, init: RequestInit & { json?: unknown } = {}) => callAs(u.cookie, path, init);
const post = (u: User, path: string, body: unknown = {}) => as(u, path, { method: 'POST', json: body });
const patch = (u: User, id: string, body: unknown) => as(u, `/api/tasks/${id}`, { method: 'PATCH', json: body });
const addTask = async (u: User, body: Record<string, unknown>) => {
  const res = await post(u, '/api/tasks', body);
  expect(res.status).toBe(201);
  return json<Row>(res);
};
const sees = async (u: User, id: string) => (await json<Row[]>(await as(u, '/api/tasks'))).find((x) => x.id === id);
const row = async (id: string) => (await env.DB.prepare('SELECT * FROM tasks WHERE id = ?').bind(id).first<TaskRow>())!;

async function shareList(owner: User, name: string, members: User[]): Promise<string> {
  let id = '';
  for (const u of members) {
    const res = await post(owner, '/api/shared-lists', { name, to_user: u.id });
    expect(res.status).toBe(201);
    id = (await json<{ list_id: string }>(res)).list_id;
    expect((await post(u, `/api/shared-lists/${id}/accept`)).status).toBe(200);
  }
  return id;
}

async function shareTask(owner: User, taskId: string, u: User): Promise<void> {
  const res = await post(owner, '/api/shares', { task_id: taskId, to_user: u.id, mode: 'shared' });
  expect(res.status).toBe(201);
  const { id } = await json<{ id: string }>(res);
  expect((await post(u, `/api/shares/${id}/accept`)).status).toBe(200);
}

afterEach(() => vi.restoreAllMocks());

describe('demo op een Tick zonder open aanmelden', () => {
  const demoEnv: Env = { ...env, DEMO: 'true' };

  it('de keuzelijst om mee te delen toont geen echte accounts', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('{"id":"x"}', { status: 200 }));
    const echt = await mk(`Echt ${uniq()}`);
    const res = await callWith(demoEnv, '/demo', { method: 'POST', json: { timeZone: 'Europe/Amsterdam' } });
    expect(res.status).toBe(201);
    const cookie = res.headers.get('set-cookie')!.split(';')[0];
    const people = await callWith(demoEnv, '/api/shares/people', { cookie });
    expect(people.status).toBe(200);
    const ids = (await json<{ id: string }[]>(people)).map((p) => p.id);
    expect(ids).not.toContain(echt.id);
    const real = await env.DB.prepare('SELECT id FROM users WHERE demo_until IS NULL AND demo_of IS NULL').all<{ id: string }>();
    for (const r of real.results) expect(ids).not.toContain(r.id);
  });
});

describe('kopie-uitnodiging en een taak die van eigenaar wisselt', () => {
  it('vervalt als de taak in de gedeelde lijst van een ander komt', async () => {
    const [sam, alex, carol] = [await mk('Sam'), await mk('Alex'), await mk('Carol')];
    const name = `Samen ${uniq()}`;
    await addTask(sam, { title: 'Al in de lijst', list: name });
    await shareList(sam, name, [alex]);
    const t = await addTask(alex, { title: 'Geheim plan', description: 'details', list: `Eigen ${uniq()}` });
    const inv = await post(alex, '/api/shares', { task_id: t.id, to_user: carol.id, mode: 'copy' });
    expect(inv.status).toBe(201);
    const { id: shareId } = await json<{ id: string }>(inv);
    expect((await json<{ id: string }[]>(await as(carol, '/api/shares/incoming'))).map((x) => x.id)).toContain(shareId);

    expect((await patch(alex, t.id, { list: name })).status).toBe(200);
    expect((await row(t.id)).user_id).toBe(sam.id);

    expect((await json<{ id: string }[]>(await as(carol, '/api/shares/incoming'))).map((x) => x.id)).not.toContain(shareId);
    expect((await post(carol, `/api/shares/${shareId}/accept`)).status).not.toBe(200);
    const copies = await env.DB.prepare("SELECT COUNT(*) AS n FROM tasks WHERE user_id = ? AND title = 'Geheim plan'").bind(carol.id).first<{ n: number }>();
    expect(copies!.n).toBe(0);
  });

  it('een open uitnodiging die al zo in de database staat, is niet meer te zien of te accepteren', async () => {
    const [sam, alex, carol] = [await mk('Sam'), await mk('Alex'), await mk('Carol')];
    const t = await addTask(sam, { title: 'Van Sam' });
    const id = crypto.randomUUID();
    // Zoals vóór de reparatie: de rij van Alex bleef staan toen de taak van Sam werd.
    await env.DB.prepare("INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, created_at) VALUES (?, ?, ?, ?, 'copy', 'pending', ?)")
      .bind(id, t.id, alex.id, carol.id, new Date().toISOString()).run();
    expect((await json<{ id: string }[]>(await as(carol, '/api/shares/incoming'))).map((x) => x.id)).not.toContain(id);
    expect((await post(carol, `/api/shares/${id}/accept`)).status).not.toBe(200);
    const copies = await env.DB.prepare("SELECT COUNT(*) AS n FROM tasks WHERE user_id = ? AND title = 'Van Sam'").bind(carol.id).first<{ n: number }>();
    expect(copies!.n).toBe(0);
  });
});

describe('gedeelde Home Assistant-trigger', () => {
  const on: Env = { ...env, TEST_FEATURES: '' };
  const req = (u: User, path: string, method = 'GET', body?: unknown) => callWith(on, path, { method, json: body, cookie: u.cookie });
  const hookOf = (u: User) => `https://hook.invalid/q24-${u.id}`;

  async function setup() {
    const [sam, alex, carol] = [await mk('Sam'), await mk('Alex'), await mk('Carol')];
    // Sam en Alex delen al iets: dan mag Sam zijn trigger met Alex delen (en alleen met Alex).
    const samen = await addTask(sam, { title: 'Samen' });
    await shareTask(sam, samen.id, alex);
    expect((await req(sam, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'thuis', name: 'Sam komt thuis' }] })).status).toBe(200);
    expect((await req(sam, '/api/hatrigger/share', 'PUT', { per: { thuis: [alex.id] } })).status).toBe(200);
    // Alex koppelt hem aan een taak die hij met Carol deelt.
    const t = await addTask(alex, { title: 'Vraag naar huiswerk' });
    await shareTask(alex, t.id, carol);
    expect((await req(alex, `/api/hatrigger/tasks/${t.id}`, 'PUT', { ids: [`${sam.id}.thuis`] })).status).toBe(200);
    for (const u of [alex, carol]) await userSettingStmt(env.DB, u.id, 'fallback_webhook', hookOf(u)).run();
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response(null, { status: 200 }));
    const hits = (u: User) => spy.mock.calls.filter(([url]) => String(url) === hookOf(u)).map(([, i]) => JSON.parse(String((i as RequestInit).body)) as Payload);
    return { sam, alex, carol, t, hits };
  }

  it('wie de trigger niet gedeeld kreeg, hoort over de taak maar niet de naam van de trigger', async () => {
    const { sam, alex, carol, t, hits } = await setup();
    expect((await req(sam, '/api/hatrigger/fire', 'POST', { id: 'thuis' })).status).toBe(200);
    expect(hits(alex)).toHaveLength(1);
    expect(hits(alex)[0].body).toContain('Sam komt thuis');
    expect(hits(carol)).toHaveLength(1);
    expect(hits(carol)[0].title).toBe('Vraag naar huiswerk');
    expect(JSON.stringify(hits(carol)[0])).not.toContain('Sam komt thuis');
    expect(hits(carol)[0].taskId).toBe(t.id);
  });

  it('wie de eigenaar van de trigger blokkeerde (of andersom), krijgt niets', async () => {
    const { sam, alex, carol, hits } = await setup();
    await env.DB.prepare('INSERT INTO blocks (user_id, blocked_id, created_at) VALUES (?, ?, ?)').bind(sam.id, carol.id, new Date().toISOString()).run();
    expect((await req(sam, '/api/hatrigger/fire', 'POST', { id: 'thuis' })).status).toBe(200);
    expect(hits(alex)).toHaveLength(1);
    expect(hits(carol)).toHaveLength(0);
  });
});

describe('terugzetten uit de prullenbak met de naam van andermans gedeelde lijst', () => {
  it('komt in je Inbox, niet in de lijst van de ander', async () => {
    const [sam, alex, dana] = [await mk('Sam'), await mk('Alex'), await mk('Dana')];
    const name = `Boodschappen ${uniq()}`;
    const t = await addTask(alex, { title: 'Privé', list: name });
    const kid = await addTask(alex, { title: 'Kind', parent_id: t.id });
    expect((await post(alex, '/api/lists/delete', { name, tasks: 'delete' })).status).toBe(200);
    await addTask(sam, { title: 'Melk', list: name });
    await shareList(sam, name, [alex, dana]);
    expect((await post(alex, `/api/tasks/${t.id}/restore`)).status).toBe(200);
    expect(await row(t.id)).toMatchObject({ user_id: alex.id, list: 'Inbox', shared_list: null, deleted_at: null });
    expect(await row(kid.id)).toMatchObject({ user_id: alex.id, list: 'Inbox', deleted_at: null });
    expect(await sees(sam, t.id)).toBeUndefined();
    expect(await sees(dana, t.id)).toBeUndefined();
  });
});

describe('een taak die per taak gedeeld is in een lijst die verdwijnt', () => {
  async function setup() {
    const [sam, alex, carol] = [await mk('Sam'), await mk('Alex'), await mk('Carol')];
    const name = `Huis ${uniq()}`;
    const t = await addTask(sam, { title: 'Dak', list: name });
    await shareTask(sam, t.id, carol);
    const listId = await shareList(sam, name, [alex]);
    expect((await row(t.id)).shared_list).toBe(listId);
    return { sam, alex, carol, name, t };
  }

  it('de eigenaar heft de lijst op en houdt de taken: wie de taak los kreeg, houdt hem', async () => {
    const { sam, alex, carol, name, t } = await setup();
    expect((await post(sam, '/api/lists/delete', { name, tasks: 'inbox' })).status).toBe(200);
    expect(await row(t.id)).toMatchObject({ user_id: sam.id, shared_list: null });
    expect(await sees(carol, t.id)).toBeTruthy();
    expect(await sees(alex, t.id)).toBeUndefined();
  });

  it('de eigenaar sleept hem uit de lijst: wie de taak los kreeg, houdt hem', async () => {
    const { sam, alex, carol, t } = await setup();
    expect((await patch(sam, t.id, { list: `Elders ${uniq()}` })).status).toBe(200);
    expect(await row(t.id)).toMatchObject({ user_id: sam.id, shared_list: null });
    expect(await sees(carol, t.id)).toBeTruthy();
    expect(await sees(alex, t.id)).toBeUndefined();
  });

  it('de eigenaar sleept hem naar de gedeelde lijst van een ander: dan gaat iedereen eraf', async () => {
    const { sam, alex, carol, t } = await setup();
    const dana = await mk('Dana');
    const andere = `Van Dana ${uniq()}`;
    await addTask(dana, { title: 'Iets', list: andere });
    await shareList(dana, andere, [sam]);
    expect((await patch(sam, t.id, { list: andere })).status).toBe(200);
    expect((await row(t.id)).user_id).toBe(dana.id);
    expect(await sees(carol, t.id)).toBeUndefined();
    expect(await sees(alex, t.id)).toBeUndefined();
  });

  it('een lid sleept hem eruit: de taak is van hem, de anderen zijn hem kwijt', async () => {
    const { sam, alex, carol, t } = await setup();
    expect((await patch(alex, t.id, { list: `Van Alex ${uniq()}` })).status).toBe(200);
    expect(await row(t.id)).toMatchObject({ user_id: alex.id, shared_list: null });
    expect(await sees(sam, t.id)).toBeUndefined();
    expect(await sees(carol, t.id)).toBeUndefined();
  });

  it('opgeheven met de taken in de prullenbak, daarna teruggezet: de oud-leden krijgen hem niet terug', async () => {
    const { sam, alex, name, t } = await setup();
    expect((await post(sam, '/api/lists/delete', { name, tasks: 'delete' })).status).toBe(200);
    expect((await post(sam, `/api/tasks/${t.id}/restore`)).status).toBe(200);
    expect(await row(t.id)).toMatchObject({ user_id: sam.id, shared_list: null, deleted_at: null });
    expect(await sees(alex, t.id)).toBeUndefined();
  });
});
