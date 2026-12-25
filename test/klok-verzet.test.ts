import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { call, createTask, json, type Task } from './helpers';
import { betweenEnv } from './tussendoor';
import worker from '../src/index';
import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { BASE, TOKEN } from './helpers';

// De klok van een apparaat wordt verzet tussen twee offline wijzigingen: de tweede heeft dan een eerdere tijd dan de eerste.
// Het volgnummer (x-tick-op) zegt dat hij toch nieuwer is. Tussen twee apparaten blijft de tijd beslissen.

const MIN = 60_000;
const iso = (ms: number) => new Date(ms).toISOString();
const dev = () => crypto.randomUUID();
const patch = async (id: string, op: string | null, minutes: number, body: Record<string, unknown>) => {
  const res = await call(`/api/tasks/${id}`, {
    method: 'PATCH', headers: op ? { 'x-tick-op': op } : {}, json: { ...body, at: iso(Date.now() + minutes * MIN), sent: iso(Date.now()) },
  });
  expect(res.status).toBe(200);
  return json<Task>(res);
};

describe('klok teruggezet tussen twee wijzigingen van hetzelfde apparaat', () => {
  it('de tweede wijziging wint, bij elk veld', async () => {
    const t = await createTask({ title: 'x' });
    const d = dev();
    // Een uur voor: de server begrenst `at` op nu. Daarna 10 minuten geleden, met een gelijkgezette klok.
    for (const [i, [a, b]] of ([
      [{ title: 'A' }, { title: 'B' }], [{ description: 'A' }, { description: 'B' }],
      [{ remind_at: '2099-01-01T08:00:00.000Z' }, { remind_at: '2099-02-01T08:00:00.000Z' }],
      [{ location: { name: 'A', lat: 1, lng: 1, radius: 300, trigger: 'enter' } }, { location: null }], [{ done: true }, { done: false }],
    ] as [Record<string, unknown>, Record<string, unknown>][]).entries()) {
      await patch(t.id, `${d}:${i * 2 + 1}`, 60, a);
      expect(await patch(t.id, `${d}:${i * 2 + 2}`, -10, b)).toMatchObject(b);
    }
  });

  it('een herhalende taak: de tweede tik telt, een teruggezet ritme ook', async () => {
    const t = await createTask({ title: 'x', remind_at: '2099-10-18T08:00:00.000Z', repeat: 'FREQ=DAILY' });
    const d = dev();
    await patch(t.id, `${d}:1`, 60, { done: true, occurrence: '2099-10-18T08:00:00.000Z' });
    expect((await patch(t.id, `${d}:2`, -10, { done: true, occurrence: '2099-10-19T08:00:00.000Z' })).repeat!.at).toBe('2099-10-20T08:00:00.000Z');
    expect((await patch(t.id, `${d}:3`, -9, { remind_at: null })).repeat).toBeNull();
  });
});

describe('tussen apparaten verandert er niets', () => {
  it('schreef een ander apparaat het veld als laatste, dan wint de tijd', async () => {
    const t = await createTask({ title: 'x' });
    const [d, e] = [dev(), dev()];
    await patch(t.id, `${d}:1`, -30, { title: 'A' });
    await patch(t.id, `${e}:9`, -5, { title: 'ander' });
    expect((await patch(t.id, `${d}:2`, -10, { title: 'B' })).title).toBe('ander');
  });

  it('ook als de laatste schrijver geen volgnummer had (snoozen, oudere app)', async () => {
    const t = await createTask({ title: 'x', remind_at: '2099-01-01T08:00:00.000Z' });
    const d = dev();
    await patch(t.id, `${d}:1`, -30, { remind_at: '2099-02-01T08:00:00.000Z' });
    await call(`/api/tasks/${t.id}/snooze`, { method: 'POST', json: { minutes: 60 } });
    const snoozed = (await json<Task[]>(await call('/api/tasks'))).find((x) => x.id === t.id)!.remind_at;
    expect((await patch(t.id, `${d}:2`, -10, { remind_at: '2099-03-01T08:00:00.000Z' })).remind_at).toBe(snoozed);
    await patch(t.id, `${d}:3`, 0, { title: 'A' });
    await patch(t.id, null, 0, { title: 'zonder' });
    expect((await patch(t.id, `${d}:4`, -10, { title: 'B' })).title).toBe('zonder');
  });

  it('de tijd van het veld gaat niet terug: een ander apparaat van daartussen wint er niet ineens van', async () => {
    const t = await createTask({ title: 'x' });
    const d = dev();
    await patch(t.id, `${d}:1`, 60, { title: 'A' });
    await patch(t.id, `${d}:2`, -10, { title: 'B' });
    expect((await patch(t.id, `${dev()}:1`, -5, { title: 'ander' })).title).toBe('B');
  });

  it('komt een ander apparaat er net tussen, dan beslist de server opnieuw', async () => {
    const t = await createTask({ title: 'x' });
    const d = dev();
    await patch(t.id, `${d}:1`, 0, { title: 'A' });
    let once = true;
    const { env: slow } = betweenEnv(async (sql: string) => {
      if (!once || !/^UPDATE tasks SET title/.test(sql)) return;
      once = false;
      // Zelfde veldtijd, andere schrijver.
      await env.DB.prepare("UPDATE tasks SET title = 'ander', field_at = json_set(field_at, '$.by.title', 'apparaat-ander:5') WHERE id = ?").bind(t.id).run();
    });
    const ctx = createExecutionContext();
    const res = await worker.fetch(new Request(`${BASE}/api/tasks/${t.id}`, {
      method: 'PATCH', headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', 'x-tick-op': `${d}:2` },
      body: JSON.stringify({ title: 'B', at: iso(Date.now() - 10 * MIN), sent: iso(Date.now()) }),
    }) as never, slow as never, ctx);
    await waitOnExecutionContext(ctx);
    expect(once).toBe(false);
    expect((await json<Task>(res)).title).toBe('ander');
  });
});
