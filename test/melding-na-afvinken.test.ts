import { env } from 'cloudflare:workers';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';
import { loadInstallPrefs, userSettingStmt } from '../src/prefs';
import { overduePayload, reminderPayload, runReminders, stillDue, type Sender } from '../src/push';
import { runOverdue } from '../src/overdue';
import { clashPayload } from '../src/clash';
import { staleNote } from '../public/push.js';
import { ADMIN_ID, call, callAs, callWith, createTask, createUser, json } from './helpers';

// Q-14: een taak die elders is afgevinkt, mag daarna geen herinnering meer geven, ook niet als dat gebeurt terwijl de
// ronde al loopt of de push nog onderweg is.

const past = (min: number) => new Date(Date.now() - min * 60_000).toISOString();
const done = (id: string) => env.DB.prepare('UPDATE tasks SET done = 1, done_at = ? WHERE id = ?').bind(new Date().toISOString(), id).run();

/** Een Sender die bijhoudt naar wie hij stuurde en wat; `before` loopt bij elke verzending (de race nadoen). */
function recorder(before?: (userId: string) => Promise<void>) {
  const sent: { userId: string; payload: ReturnType<typeof reminderPayload> }[] = [];
  const send: Sender = async (_env, userId, make) => {
    await before?.(userId);
    sent.push({ userId, payload: make('nl') });
    return { ok: 1, total: 1 };
  };
  return { sent, send };
}

describe('runReminders: vlak voor het versturen opnieuw kijken', () => {
  it('stuurt niets meer naar de volgende ontvanger als de taak intussen is afgevinkt', async () => {
    const alex = await createUser({ name: 'Alex' });
    const t = await createTask({ title: 'Boodschappen voor Sam', remind_at: past(1) });
    await env.DB.prepare("INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, created_at) VALUES (?, ?, ?, ?, 'shared', 'accepted', ?)")
      .bind(crypto.randomUUID(), t.id, ADMIN_ID, alex.id, new Date().toISOString()).run();
    // De eerste ontvanger krijgt hem; precies dan vinkt iemand hem elders af.
    const { sent, send } = recorder(async () => { await done(t.id); });
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(sent).toHaveLength(1);
    await env.DB.prepare('DELETE FROM tasks WHERE id = ?').bind(t.id).run();
  });

  it('stuurt een gewone herinnering met de controle erbij', async () => {
    const t = await createTask({ title: 'Bellen met Sanne', remind_at: past(1) });
    const { sent, send } = recorder();
    await runReminders(env, await loadInstallPrefs(env), send);
    const mine = sent.filter((s) => s.payload.taskId === t.id);
    expect(mine).toHaveLength(1);
    expect(mine[0].payload).toMatchObject({ check: true, remindAt: t.remind_at });
    await env.DB.prepare('DELETE FROM tasks WHERE id = ?').bind(t.id).run();
  });
});

describe('stillDue', () => {
  it('open en op dezelfde tijd: ja; afgevinkt, verzet of verwijderd: nee', async () => {
    const t = await createTask({ title: 'Planten water', remind_at: past(5) });
    expect(await stillDue(env, t.id, t.remind_at)).toBe(true);
    expect(await stillDue(env, t.id)).toBe(true);
    expect(await stillDue(env, t.id, past(60))).toBe(false); // verzet
    await env.DB.prepare('UPDATE tasks SET deleted_at = ? WHERE id = ?').bind(new Date().toISOString(), t.id).run();
    expect(await stillDue(env, t.id)).toBe(false);
    await env.DB.prepare('UPDATE tasks SET deleted_at = NULL WHERE id = ?').bind(t.id).run();
    await done(t.id);
    expect(await stillDue(env, t.id)).toBe(false);
    expect(await stillDue(env, 'bestaat-niet')).toBe(false);
  });
});

describe('dagelijkse ronde verlopen taken', () => {
  afterEach(() => env.DB.prepare("DELETE FROM user_settings WHERE user_id = ? AND key IN ('overdue_time', 'overdue_day', 'overdue_next')").bind(ADMIN_ID).run());

  it('slaat een taak over die tijdens de ronde is afgevinkt', async () => {
    const a = await createTask({ title: 'Verlopen A', remind_at: past(3 * 24 * 60) });
    const b = await createTask({ title: 'Verlopen B', remind_at: past(2 * 24 * 60) });
    await env.DB.batch([userSettingStmt(env.DB, ADMIN_ID, 'overdue_time', '00:00'), userSettingStmt(env.DB, ADMIN_ID, 'overdue_next', '')]);
    // Na de eerste melding vinkt iemand B elders af.
    const { sent, send } = recorder(async () => { await done(b.id); });
    await runOverdue(env, await loadInstallPrefs(env), send);
    const ids = sent.map((s) => s.payload.taskId);
    expect(ids).toContain(a.id);
    expect(ids).not.toContain(b.id);
    expect(sent.find((s) => s.payload.taskId === a.id)!.payload).toMatchObject({ check: true, remindAt: a.remind_at });
    await env.DB.prepare('DELETE FROM tasks WHERE id IN (?, ?)').bind(a.id, b.id).run();
  });
});

describe('payloads', () => {
  it('herinnering en verlopen-melding vragen om de controle; zonder tijd geen remindAt', () => {
    expect(reminderPayload({ id: 'a', title: 'x', description: '', remind_at: '2026-12-01T10:00:00.000Z' })).toMatchObject({ check: true, remindAt: '2026-12-01T10:00:00.000Z' });
    expect(reminderPayload({ id: 'a', title: 'x', description: '' })).not.toHaveProperty('remindAt');
    expect(overduePayload({ id: 'a', title: 'x', description: '', remind_at: '2026-11-01T10:00:00.000Z' })).toMatchObject({ check: true, remindAt: '2026-11-01T10:00:00.000Z' });
  });
  it('ook de melding over een botsing met de agenda (Q-42)', () => {
    const event = { title: 'Tandarts', start: Date.parse('2026-12-01T09:30:00.000Z'), end: Date.parse('2026-12-01T10:30:00.000Z'), allDay: false };
    expect(clashPayload({ id: 'a', title: 'x', remind_at: '2026-12-01T10:00:00.000Z' }, event, 'nl', 'UTC')).toMatchObject({ check: true, remindAt: '2026-12-01T10:00:00.000Z', taskId: 'a' });
  });
});

describe('GET /api/tasks/:id/state', () => {
  let alex: Awaited<ReturnType<typeof createUser>>;
  beforeAll(async () => { alex = await createUser({ name: 'Alex' }); });

  it('open, afgevinkt en zonder toegang; nooit de titel', async () => {
    const t = await createTask({ title: 'Geheim van Sam', remind_at: past(1) });
    const open = await json<Record<string, unknown>>(await call(`/api/tasks/${t.id}/state`));
    expect(open).toEqual({ user: ADMIN_ID, open: true, remind_at: t.remind_at });
    await call(`/api/tasks/${t.id}`, { method: 'PATCH', json: { done: true } });
    expect(await json(await call(`/api/tasks/${t.id}/state`))).toMatchObject({ open: false });
    const other = await callAs(alex.cookie, `/api/tasks/${t.id}/state`);
    expect(other.status).toBe(200);
    expect(await json(other)).toEqual({ user: alex.id, open: false, remind_at: null });
    expect(await json(await call('/api/tasks/bestaat-niet/state'))).toMatchObject({ open: false });
  });
});

describe('swcheck.js: achterhaalde herinnering niet tonen', () => {
  let stale: (data: unknown, state: unknown) => boolean;
  beforeAll(async () => {
    const fake: Record<string, any> = {};
    new Function('self', await (await call('/swcheck.js')).text())(fake);
    stale = fake.tickStale;
  });
  const data = { check: true, taskId: 't1', remindAt: '2026-12-01T10:00:00.000Z', to: 'u1' };

  it('afgevinkt of weg: niet tonen', () => expect(stale(data, { user: 'u1', open: false, remind_at: null })).toBe(true));
  it('verzet: niet tonen', () => expect(stale(data, { user: 'u1', open: true, remind_at: '2026-12-01T11:00:00.000Z' })).toBe(true));
  it('nog open op dezelfde tijd: tonen', () => expect(stale(data, { user: 'u1', open: true, remind_at: '2026-12-01T10:00:00Z' })).toBe(false));
  it('niet na te gaan, een ander account of geen controle: tonen', () => {
    expect(stale(data, null)).toBe(false);
    expect(stale(data, { user: 'u2', open: false, remind_at: null })).toBe(false);
    expect(stale({ taskId: 't1' }, { user: 'u1', open: false, remind_at: null })).toBe(false);
  });
  it('trigger zonder remindAt: alleen of hij nog open is', () => {
    const trig = { check: true, taskId: 't1', to: 'u1' };
    expect(stale(trig, { user: 'u1', open: true, remind_at: '2026-12-02T10:00:00.000Z' })).toBe(false);
    expect(stale(trig, { user: 'u1', open: false, remind_at: null })).toBe(true);
  });
});

// Q-42: op de telefoon afgevinkt, een uur later de pc aan: de pushdienst bewaarde de herinnering en levert hem bij het
// opstarten af, als het netwerk er nog niet helemaal is. Dan niet meteen tonen, maar opnieuw vragen.
describe('swcheck.js: herinnering die pas bij het opstarten binnenkomt', () => {
  type State = { user: string; open: boolean; remind_at: string | null } | null | false;
  let sw: Record<string, any>;
  let fetches: (() => Promise<Response>)[] = [];
  beforeAll(async () => {
    sw = {};
    const fakeFetch = () => { const next = fetches.shift(); return next ? next() : Promise.reject(new TypeError('offline')); };
    new Function('self', 'fetch', await (await call('/swcheck.js')).text())(sw, fakeFetch);
  });
  const data = { check: true, taskId: 't1', remindAt: '2026-12-01T10:00:00.000Z', to: 'u1' };
  const doneState: State = { user: 'u1', open: false, remind_at: null };
  const openState: State = { user: 'u1', open: true, remind_at: '2026-12-01T10:00:00.000Z' };
  /** Nep-io: de standen komen na elkaar uit `answers` (daarna steeds de laatste); houdt bij wat er gebeurde. */
  function io(answers: State[]) {
    const log: string[] = [];
    let i = 0;
    return {
      log,
      state: async () => {
        const s = answers[Math.min(i++, answers.length - 1)];
        log.push(`state:${s === null ? 'null' : s === false ? 'false' : s.open ? 'open' : 'done'}`);
        return s;
      },
      sleep: async (ms: number) => { log.push(`sleep:${ms}`); },
      show: async () => { log.push('show'); },
      close: async () => { log.push('close'); },
    };
  }

  it('eerst geen netwerk, daarna blijkt hij afgevinkt: niet tonen', async () => {
    const x = io([null, null, doneState]);
    expect(await sw.tickReminder(data, x)).toBe('skipped');
    expect(x.log).not.toContain('show');
    expect(x.log.filter((l) => l.startsWith('state'))).toHaveLength(3);
  });

  it('eerst geen netwerk, daarna nog open: tonen', async () => {
    const x = io([null, openState]);
    expect(await sw.tickReminder(data, x)).toBe('shown');
    expect(x.log.at(-1)).toBe('show');
  });

  it('herhalende taak die op de telefoon is doorgeschoven: deze keer niet, de volgende wel', async () => {
    const moved: State = { user: 'u1', open: true, remind_at: '2026-12-02T10:00:00.000Z' };
    expect(await sw.tickReminder(data, io([moved]))).toBe('skipped');
    expect(await sw.tickReminder({ ...data, remindAt: '2026-12-02T10:00:00.000Z' }, io([moved]))).toBe('shown');
  });

  it('vóór het tonen ruim binnen een halve minuut (Firefox geeft een push zo lang)', () => {
    const waits = (sw.tickBeforeShow as number[]).reduce((a, b) => a + b, 0);
    expect(waits + (sw.tickBeforeShow.length + 1) * 3000).toBeLessThanOrEqual(25_000);
  });

  it('niet te bereiken: toch tonen, en weghalen zodra blijkt dat hij afgevinkt is', async () => {
    const x = io([...Array(sw.tickBeforeShow.length + 1).fill(null), null, doneState]);
    expect(await sw.tickReminder(data, x)).toBe('closed');
    expect(x.log.indexOf('show')).toBeGreaterThan(-1);
    expect(x.log.indexOf('show')).toBeLessThan(x.log.indexOf('close'));
  });

  it('nooit te bereiken: tonen en laten staan', async () => {
    const x = io([null]);
    expect(await sw.tickReminder(data, x)).toBe('shown');
    expect(x.log).toContain('show');
    expect(x.log).not.toContain('close');
  });

  it('uitgelogd (antwoord zonder stand): meteen tonen, niet blijven vragen', async () => {
    const x = io([false]);
    expect(await sw.tickReminder(data, x)).toBe('shown');
    expect(x.log).toEqual(['state:false', 'show']);
  });

  it('tickTaskState: geen netwerk of serverfout = null (opnieuw), uitgelogd = false, anders de stand', async () => {
    fetches = [() => Promise.reject(new TypeError('Failed to fetch'))];
    expect(await sw.tickTaskState('t1')).toBeNull();
    fetches = [async () => new Response('', { status: 503 })];
    expect(await sw.tickTaskState('t1')).toBeNull();
    fetches = [async () => new Response('', { status: 401 })];
    expect(await sw.tickTaskState('t1')).toBe(false);
    fetches = [async () => Response.json(openState)];
    expect(await sw.tickTaskState('t1')).toEqual(openState);
  });

  it('tickSweep: andere getoonde herinneringen die elders zijn afgevinkt, gaan weg', async () => {
    const note = (data: Record<string, unknown>) => ({ data, closed: false, close() { this.closed = true; } });
    const af = note({ check: true, taskId: 'af', to: 'u1' });
    const open = note({ check: true, taskId: 'open', to: 'u1' });
    const uitnodiging = note({ shareId: 's1' });
    const states: Record<string, State> = { af: doneState, open: openState };
    expect(await sw.tickSweep([af, open, uitnodiging], async (id: string) => states[id] ?? null)).toBe(1);
    expect([af.closed, open.closed, uitnodiging.closed]).toEqual([true, false, false]);
  });
});

describe('staleNote (push.js): oude meldingen opruimen na verversen', () => {
  const open = [{ id: 'open', remind_at: '2026-12-01T10:00:00.000Z' }];
  it('taak niet meer open of verzet: weg', () => {
    expect(staleNote({ check: true, taskId: 'weg', to: 'u1' }, open, 'u1')).toBe(true);
    expect(staleNote({ check: true, taskId: 'open', remindAt: '2026-12-01T09:00:00.000Z', to: 'u1' }, open, 'u1')).toBe(true);
  });
  it('nog open, een ander account of geen herinnering: blijft', () => {
    expect(staleNote({ check: true, taskId: 'open', remindAt: '2026-12-01T10:00:00.000Z', to: 'u1' }, open, 'u1')).toBe(false);
    expect(staleNote({ check: true, taskId: 'weg', to: 'u2' }, open, 'u1')).toBe(false);
    expect(staleNote({ taskId: 'weg' }, open, 'u1')).toBe(false);
    expect(staleNote(null, open, 'u1')).toBe(false);
  });
});



describe('Home Assistant-trigger na afvinken elders', () => {
  const on = { ...env, TEST_FEATURES: '' };
  type User = Awaited<ReturnType<typeof createUser>>;
  const req = (u: User, path: string, method = 'GET', body?: unknown) => callWith(on, path, { method, json: body, cookie: u.cookie });
  const task = async (u: User, title: string) => ((await (await req(u, '/api/tasks', 'POST', { title })).json()) as { id: string }).id;
  const fire = async (u: User, id: string) => (await req(u, '/api/hatrigger/fire', 'POST', { id })).json() as Promise<{ notified: string[]; shared: number }>;
  const firedRow = (id: string) => env.DB.prepare('SELECT 1 AS x FROM hatrigger_fired WHERE task_id = ?').bind(id).first();
  const share = (taskId: string, from: string, to: string) =>
    env.DB.prepare("INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, created_at) VALUES (?, ?, ?, ?, 'shared', 'accepted', ?)")
      .bind(crypto.randomUUID(), taskId, from, to, new Date().toISOString()).run();

  it('gedeelde taak, afgevinkt door de eigenaar: de trigger meldt bij niemand', async () => {
    const sam = await createUser({ name: 'Sam' });
    const alex = await createUser({ name: 'Alex' });
    await req(sam, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'thuis', name: 'Sanne komt thuis' }] });
    const id = await task(sam, 'Vuilnis buiten');
    await share(id, sam.id, alex.id);
    expect((await req(sam, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['thuis'] })).status).toBe(200);
    expect((await req(sam, `/api/tasks/${id}`, 'PATCH', { done: true })).status).toBe(200);
    const res = await fire(sam, 'thuis');
    expect(res.notified).not.toContain(id);
    expect(await firedRow(id)).toBeNull(); // niet geclaimd, dus ook niet verstuurd
  });

  it('gedeelde trigger van een huisgenoot: een afgevinkte taak meldt niet, een open taak wel', async () => {
    const sam = await createUser({ name: 'Sam' });
    const alex = await createUser({ name: 'Alex' });
    // Alex heeft de trigger en deelt hem met Sam (ze delen al een taak, dus mag dat).
    await req(alex, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'thuis', name: 'Sanne komt thuis' }] });
    const samen = await task(sam, 'Samen koken');
    await share(samen, sam.id, alex.id);
    expect((await req(alex, '/api/hatrigger/share', 'PUT', { per: { thuis: [sam.id] } })).status).toBe(200);
    const linkId = `${alex.id}.thuis`;
    const af = await task(sam, 'Pakketje ophalen');
    const open = await task(sam, 'Sleutel teruggeven');
    for (const id of [af, open]) expect((await req(sam, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: [linkId] })).status).toBe(200);
    expect((await req(sam, `/api/tasks/${af}`, 'PATCH', { done: true })).status).toBe(200);
    const res = await fire(alex, 'thuis');
    expect(res.shared).toBe(1); // alleen de open taak
    expect(await firedRow(af)).toBeNull();
    expect(await firedRow(open)).not.toBeNull();
  });
});
