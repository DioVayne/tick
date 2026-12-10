import { env } from 'cloudflare:workers';
import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { beforeAll, describe, expect, it } from 'vitest';
import worker, { type Env } from '../src/index';
import { BASE, callWith, createUser } from './helpers';
import { loadInstallPrefs } from '../src/prefs';
import { runReminders, type Sender } from '../src/push';

// Q-18: verzoeken van Home Assistant die tegelijk lopen, mogen elkaars triggerstand niet overschrijven, en de
// hartslag van de integratie (≥ 0.3.1) zet een verkeerde stand recht. Met condall (voorwaarden combineren), sinds Q-49 altijd aan.
type User = Awaited<ReturnType<typeof createUser>>;
type Trig = { id: string; last: string | null; on?: boolean | null; since?: string | null };
const req = (e: Env, u: User, path: string, method = 'GET', json?: unknown) => callWith(e, path, { method, json, cookie: u.cookie });
const minutes = (m: number) => new Date(Date.now() + m * 60_000).toISOString();

/**
 * Een env waarin het eerste `DB.batch` ná de taakvraag van fire (fireFor) wacht tot `release()`. Zo staat een /fire
 * stil nadat hij het lijstje las (oude code) of al bijwerkte (nieuwe code), en kan een ander verzoek ertussen.
 */
function pauseFire(base: Env) {
  let release!: () => void;
  let reached!: () => void;
  const gate = new Promise<void>((r) => { release = r; });
  const hit = new Promise<void>((r) => { reached = r; });
  let armed = false;
  let used = false;
  const DB = new Proxy(base.DB, {
    get(t, p) {
      if (p === 'prepare') return (sql: string) => { if (sql.startsWith('SELECT id, title, description, done')) armed = true; return t.prepare(sql); };
      if (p === 'batch') {
        return async (stmts: D1PreparedStatement[]) => {
          if (armed && !used) { used = true; reached(); await gate; }
          return t.batch(stmts);
        };
      }
      const v = Reflect.get(t, p, t) as unknown;
      return typeof v === 'function' ? (v as (...a: unknown[]) => unknown).bind(t) : v;
    },
  });
  return { env: { ...base, DB } as Env, hit, release };
}

/** Een env waarin vlak vóór de eerste `run()` van een statement met `match` in de SQL eerst `hook` loopt. */
function beforeRun(base: Env, match: string, hook: () => Promise<unknown>) {
  let done = false;
  const wrap = (s: D1PreparedStatement): D1PreparedStatement => new Proxy(s, {
    get(t, p) {
      if (p === 'bind') return (...a: unknown[]) => wrap(t.bind(...a));
      if (p === 'run') return async () => { if (!done) { done = true; await hook(); } return t.run(); };
      const v = Reflect.get(t, p, t) as unknown;
      return typeof v === 'function' ? (v as (...a: unknown[]) => unknown).bind(t) : v;
    },
  });
  const DB = new Proxy(base.DB, {
    get(t, p) {
      if (p === 'prepare') return (sql: string) => (sql.includes(match) ? wrap(t.prepare(sql)) : t.prepare(sql));
      const v = Reflect.get(t, p, t) as unknown;
      return typeof v === 'function' ? (v as (...a: unknown[]) => unknown).bind(t) : v;
    },
  });
  return { ...base, DB } as Env;
}

describe('hatrigger: verzoeken tegelijk en de hartslag (Q-18)', () => {
  let a: User;
  const triggers = async () => ((await (await req(env, a, '/api/hatrigger')).json()) as { triggers: Trig[] }).triggers;
  const trig = async (id: string) => (await triggers()).find((t) => t.id === id)!;
  const task = async (title: string, ids: string[], extra: Record<string, unknown> = {}) => {
    const id = ((await (await req(env, a, '/api/tasks', 'POST', { title, ...extra })).json()) as { id: string }).id;
    await req(env, a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids });
    return id;
  };
  const cron = async (id: string) => {
    const calls: string[] = [];
    const send: Sender = async (_e, _u, make) => { const p = make('nl'); if (p.taskId) calls.push(p.taskId); return { ok: 1, total: 1 }; };
    await runReminders(env, await loadInstallPrefs(env), send);
    return calls.filter((t) => t === id);
  };
  const list = (thuis: boolean | undefined, weg: boolean | undefined) => req(env, a, '/api/hatrigger/triggers', 'PUT', { triggers: [
    { id: 'thuis', name: 'Sam thuis', entity: 'person.sam', counts: 'while', ...(thuis === undefined ? {} : { on: thuis }) },
    { id: 'weg', name: 'Sam weg', entity: 'person.sam', counts: 'while', ...(weg === undefined ? {} : { on: weg }) },
    { id: 'alex', name: 'Alex thuis', entity: 'person.alex', counts: 'while', on: false },
  ] });

  beforeAll(async () => {
    a = await createUser({ name: 'Sam' });
  });

  it('Sam vertrekt: /clear "Sam thuis" en /fire "Sam weg" tegelijk → "Sam thuis" blijft uit, geen melding om 18:00', async () => {
    await list(true, false);
    await task('Deur op slot', ['weg']); // zodat /fire "Sam weg" taken claimt (en daar even stilstaat)
    const avond = await task('Planten water geven', ['thuis'], { remind_at: minutes(60) });
    await req(env, a, `/api/condall/tasks/${avond}`, 'PUT', { all: true });

    const p = pauseFire(env);
    const fire = req(p.env, a, '/api/hatrigger/fire', 'POST', { id: 'weg' });
    await p.hit; // /fire las (of schreef) het lijstje en staat stil
    expect((await req(env, a, '/api/hatrigger/clear', 'POST', { id: 'thuis' })).status).toBe(200);
    p.release();
    expect((await fire).status).toBe(200);

    expect(await trig('thuis')).toMatchObject({ on: false, since: null });
    expect(await trig('weg')).toMatchObject({ on: true });
    expect((await trig('weg')).last).toBeTruthy();
    // Om 18:00 staat "Sam thuis" uit: geen melding.
    await env.DB.prepare('UPDATE tasks SET remind_at = ?, notified = 0 WHERE id = ?').bind(minutes(-1), avond).run();
    expect(await cron(avond)).toEqual([]);
  });

  it('twee /fire tegelijk → allebei aan, allebei "laatst afgegaan"', async () => {
    await list(false, false);
    await task('Thee zetten', ['thuis']);
    const p = pauseFire(env);
    const first = req(p.env, a, '/api/hatrigger/fire', 'POST', { id: 'thuis' });
    await p.hit;
    expect((await req(env, a, '/api/hatrigger/fire', 'POST', { id: 'alex' })).status).toBe(200);
    p.release();
    expect((await first).status).toBe(200);
    expect(await trig('thuis')).toMatchObject({ on: true });
    expect(await trig('alex')).toMatchObject({ on: true });
    expect((await trig('alex')).last).toBeTruthy();
  });

  it('een lijstje (PUT) terwijl er een /fire tussendoor komt: "laatst afgegaan" en "aan" gaan niet verloren', async () => {
    await list(false, false);
    // Zoals een integratie zonder `on` (of een oudere): de stand komt dan uit wat Tick al wist.
    const put = beforeRun(env, 'AND value = ?4', () => req(env, a, '/api/hatrigger/fire', 'POST', { id: 'weg' }));
    const res = await req(put, a, '/api/hatrigger/triggers', 'PUT', { triggers: [
      { id: 'thuis', name: 'Sam thuis', entity: 'person.sam', counts: 'while' },
      { id: 'weg', name: 'Sam weg (nieuw)', entity: 'person.sam', counts: 'while' },
    ] });
    expect(res.status).toBe(200);
    const weg = await trig('weg');
    expect(weg).toMatchObject({ on: true });
    expect(weg.last).toBeTruthy();
    expect((await triggers()).map((t) => t.id)).toEqual(['thuis', 'weg']);
    expect((await triggers()).find((t) => t.id === 'weg')).toMatchObject({ on: true });
  });

  it('hartslag: de oude (GET) werkt nog; de nieuwe (PUT met de stand) zet een blijven hangen "aan" uit', async () => {
    const key = ((await (await req(env, a, '/api/keys', 'POST', { name: 'Home Assistant', kind: 'full' })).json()) as { key: string }).key;
    const ha = async (path: string, method = 'GET', json?: unknown) => {
      const headers = new Headers({ authorization: `Bearer ${key}` });
      if (json !== undefined) headers.set('content-type', 'application/json');
      const ctx = createExecutionContext();
      const res = await worker.fetch(new Request(BASE + path, { method, headers, body: json === undefined ? undefined : JSON.stringify(json) }), env, ctx);
      await waitOnExecutionContext(ctx);
      return res;
    };
    await list(false, false);
    const avond = await task('Vuilnis buiten', ['thuis'], { remind_at: minutes(60) });
    await req(env, a, `/api/condall/tasks/${avond}`, 'PUT', { all: true });
    await req(env, a, '/api/hatrigger/fire', 'POST', { id: 'thuis' });
    const last = (await trig('thuis')).last;
    // Een /clear ging verloren: Tick denkt nog dat Sam thuis is.
    expect(await trig('thuis')).toMatchObject({ on: true });

    // Oude integratie: de hartslag is een GET; die werkt en telt als teken van leven, maar verandert de stand niet.
    await env.DB.prepare("DELETE FROM user_settings WHERE user_id = ? AND key = 'hatrigger:seen'").bind(a.id).run();
    const old = await ha('/api/hatrigger');
    expect(old.status).toBe(200);
    expect(((await old.json()) as { combine: boolean }).combine).toBe(true);
    expect(await env.DB.prepare("SELECT 1 FROM user_settings WHERE user_id = ? AND key = 'hatrigger:seen'").bind(a.id).first()).not.toBeNull();
    expect(await trig('thuis')).toMatchObject({ on: true });

    // Integratie 0.3.1: de hartslag is het lijstje met de stand van nu → uit, en "laatst afgegaan" blijft.
    expect((await ha('/api/hatrigger/triggers', 'PUT', { triggers: [
      { id: 'thuis', name: 'Sam thuis', entity: 'person.sam', counts: 'while', on: false },
      { id: 'weg', name: 'Sam weg', entity: 'person.sam', counts: 'while', on: true },
      { id: 'alex', name: 'Alex thuis', entity: 'person.alex', counts: 'while', on: false },
    ] })).status).toBe(200);
    expect(await trig('thuis')).toMatchObject({ on: false, since: null, last });
    await env.DB.prepare('UPDATE tasks SET remind_at = ?, notified = 0 WHERE id = ?').bind(minutes(-1), avond).run();
    expect(await cron(avond)).toEqual([]);

    // En andersom: een verloren /fire ("aan") komt met de volgende hartslag ook goed.
    await ha('/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'thuis', name: 'Sam thuis', entity: 'person.sam', counts: 'while', on: true }] });
    expect(await trig('thuis')).toMatchObject({ on: true });
  });

  it('/fire en /clear van een onbekende trigger, en /clear van een "gebeurd"-trigger, laten het lijstje staan', async () => {
    await req(env, a, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'post', name: 'Post', entity: 'binary_sensor.post', counts: 'once' }] });
    expect((await req(env, a, '/api/hatrigger/fire', 'POST', { id: 'onbekend' })).status).toBe(404);
    expect((await req(env, a, '/api/hatrigger/clear', 'POST', { id: 'onbekend' })).status).toBe(200);
    await req(env, a, '/api/hatrigger/fire', 'POST', { id: 'post' });
    expect(((await (await req(env, a, '/api/hatrigger/clear', 'POST', { id: 'post' })).json()) as { cleared: number }).cleared).toBe(0);
    const post = await trig('post');
    expect(post.last).toBeTruthy();
    expect(post).not.toHaveProperty('on'); // een "gebeurd"-trigger krijgt geen stand
    expect(await triggers()).toHaveLength(1);
  });
});
