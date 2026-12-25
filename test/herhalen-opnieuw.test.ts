import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { call, callAs, createTask, createUser, json, type Task } from './helpers';

// Een afvinktik op een herhalende taak zonder `occurrence` (de client wist nog niet dat hij herhaalt), waarvan het
// antwoord verloren ging: opnieuw versturen met hetzelfde x-tick-op (of dezelfde `action`) telt niet nog eens.

const D1 = '2099-10-18T08:00:00.000Z';
const D2 = '2099-10-19T08:00:00.000Z';
const D3 = '2099-10-20T08:00:00.000Z';
const daily = () => createTask({ title: 'dagelijks', remind_at: D1, repeat: 'freq=daily' });
const at = (id: string) => env.DB.prepare('SELECT repeat_at FROM tasks WHERE id = ?').bind(id).first<string>('repeat_at');
const dev = () => crypto.randomUUID();
let seq = 0;
const newOp = (d = dev()) => `${d}:${++seq}`;
const patch = async (id: string, body: Record<string, unknown>, op?: string) => {
  const res = await call(`/api/tasks/${id}`, {
    method: 'PATCH', json: { ...body, at: new Date().toISOString(), sent: new Date().toISOString() }, headers: op ? { 'x-tick-op': op } : {},
  });
  expect(res.status).toBe(200);
  return json<Task>(res);
};

describe('een tik zonder occurrence opnieuw versturen', () => {
  it('schuift één keer door; een tweede echte tik (hoger volgnummer) telt wel', async () => {
    const t = await daily();
    const d = dev();
    const op = newOp(d);
    expect((await patch(t.id, { done: true }, op)).repeat?.at).toBe(D2);
    expect((await patch(t.id, { done: true }, op)).repeat?.at).toBe(D2);
    expect((await patch(t.id, { done: true }, op)).repeat?.at).toBe(D2);
    expect((await patch(t.id, { done: true }, newOp(d))).repeat?.at).toBe(D3);
  });

  it('een ander apparaat met hetzelfde volgnummer is een echte tik', async () => {
    const t = await daily();
    await patch(t.id, { done: true }, `${dev()}:5`);
    await patch(t.id, { done: true }, `${dev()}:5`);
    expect(await at(t.id)).toBe(D3);
  });

  it('ook als er intussen elders gesnoozed, afgevinkt of ongedaan gemaakt is', async () => {
    const op = newOp();
    const snoozed = await daily();
    await patch(snoozed.id, { done: true }, op);
    await call(`/api/tasks/${snoozed.id}/snooze`, { method: 'POST', json: { minutes: 30 } });
    await patch(snoozed.id, { done: true }, op);
    expect(await at(snoozed.id)).toBe(D2);

    const twice = await daily();
    await patch(twice.id, { done: true }, op);
    await patch(twice.id, { done: true }, newOp());
    await patch(twice.id, { done: true }, op);
    expect(await at(twice.id)).toBe(D3);

    const undone = await daily();
    await patch(undone.id, { done: true }, op);
    await patch(undone.id, { done: false }, newOp());
    await patch(undone.id, { done: true }, op);
    expect(await at(undone.id)).toBe(D1);
  });

  it('kwam de eerste poging niet verder dan het volgnummer, dan telt de tweede gewoon', async () => {
    const t = await daily();
    const d = dev();
    // Alleen op_seen is geschreven, de taak niet (de server viel uit tussen de twee).
    const user = (await env.DB.prepare('SELECT user_id FROM tasks WHERE id = ?').bind(t.id).first<string>('user_id'))!;
    await env.DB.prepare('INSERT INTO op_seen (user_id, device, task_id, seq, at) VALUES (?, ?, ?, 9, ?)').bind(user, d, t.id, new Date().toISOString()).run();
    await patch(t.id, { done: true }, `${d}:9`);
    expect(await at(t.id)).toBe(D2);
  });

  it('met occurrence beslist de keer, zoals altijd', async () => {
    const t = await daily();
    const d = dev();
    await patch(t.id, { done: true, occurrence: D1 }, `${d}:1`);
    await patch(t.id, { done: true, occurrence: D1 }, `${d}:1`);
    expect(await at(t.id)).toBe(D2);
    await patch(t.id, { done: true, occurrence: D2 }, `${d}:2`);
    expect(await at(t.id)).toBe(D3);
  });

  it('zonder x-tick-op (POST /done van de Android-app 1.15) herkent hij dezelfde action', async () => {
    const t = await daily();
    const tick = (action: string) => call(`/api/tasks/${t.id}/done`, { method: 'POST', json: { action, at: new Date().toISOString() } });
    await tick('android-1');
    await tick('android-1');
    expect(await at(t.id)).toBe(D2);
    await tick('android-2');
    expect(await at(t.id)).toBe(D3);
  });

  it('zonder x-tick-op en zonder action telt elke tik, zoals altijd', async () => {
    const t = await daily();
    await call(`/api/tasks/${t.id}/done`, { method: 'POST' });
    await call(`/api/tasks/${t.id}/done`, { method: 'POST' });
    expect(await at(t.id)).toBe(D3);
  });

  it('een nieuwe taak met een ritme zonder tijd, afgevinkt zonder keer: na een verloren antwoord één keer door', async () => {
    const u = await createUser({ name: 'Sam' });
    const id = crypto.randomUUID();
    const made = await json<Task>(await callAs(u.cookie, '/api/tasks', { method: 'POST', json: { id, title: 'x', repeat: 'freq=daily' } }));
    const op = newOp();
    const send = async () => json<Task>(await callAs(u.cookie, `/api/tasks/${id}`, { method: 'PATCH', json: { done: true, at: new Date().toISOString() }, headers: { 'x-tick-op': op } }));
    const once = (await send()).repeat!.at;
    expect(Date.parse(once)).toBeGreaterThan(Date.parse(made.repeat!.at));
    expect((await send()).repeat!.at).toBe(once);
  });

  it('de boekhouding blijft op de server', async () => {
    const t = await daily();
    expect(await patch(t.id, { done: true }, newOp())).not.toHaveProperty('field_at');
  });
});
