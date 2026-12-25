import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { env as testEnv } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import worker from '../src/index';
import { BASE, TOKEN, call, createTask, json, type Task } from './helpers';
import { betweenEnv } from './tussendoor';

// Nieuwste wint, ook als twee verzoeken elkaar kruisen: het ene heeft de taak al gelezen en besloten, dan schrijft het
// andere, en pas daarna schrijft het eerste. De controle hoort bij de UPDATE zelf (unchangedSql in src/fieldtime.ts).

const iso = (ms: number) => new Date(ms).toISOString();
const ago = (min: number) => iso(Date.now() - min * 60_000);
const patch = async (id: string, body: unknown, op?: string) => {
  const res = await call(`/api/tasks/${id}`, { method: 'PATCH', json: body, headers: op ? { 'x-tick-op': op } : {} });
  expect(res.status).toBe(200);
  return json<Task>(res);
};
const get = async (id: string) => (await testEnv.DB.prepare('SELECT * FROM tasks WHERE id = ?').bind(id).first<Record<string, unknown>>())!;
const times = async (id: string) => JSON.parse(String((await get(id)).field_at ?? '{}')) as Record<string, string>;

/**
 * Een verzoek dat vlak vóór zijn UPDATE van `tasks` (de keer `at`, te beginnen bij 1) wacht tot `between` klaar is.
 * Met `every` gebeurt dat voor elke UPDATE.
 */
async function crossed(path: string, method: string, body: unknown, between: (n: number) => Promise<unknown>, o: { op?: string; every?: boolean } = {}) {
  let n = 0;
  const { env } = betweenEnv(async (sql) => { if (/^UPDATE tasks SET/.test(sql) && (++n === 1 || o.every)) await between(n); });
  const ctx = createExecutionContext();
  const res = await worker.fetch(new Request(`${BASE}/api/tasks/${path}`, {
    method, body: JSON.stringify(body),
    headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', ...(o.op ? { 'x-tick-op': o.op } : {}) },
  }), env, ctx);
  await waitOnExecutionContext(ctx);
  expect(n).toBeGreaterThan(0);
  return res;
}

const place = (name: string, lat: number) => ({ name, lat, lng: 5, radius: 300, trigger: 'enter' });
const FIELDS: [string, Record<string, unknown>, Record<string, unknown>, string, unknown][] = [
  ['title', { title: 'oud' }, { title: 'nieuw' }, 'title', 'nieuw'],
  ['description', { description: 'oud' }, { description: 'nieuw' }, 'description', 'nieuw'],
  ['remind', { remind_at: '2099-01-01T08:00:00.000Z' }, { remind_at: '2099-02-02T08:00:00.000Z' }, 'remind_at', '2099-02-02T08:00:00.000Z'],
  ['location', { location: place('oud', 1) }, { location: place('nieuw', 2) }, 'loc_name', 'nieuw'],
];

describe('een oudere wijziging die een nieuwere kruist', () => {
  for (const [group, older, newer, col, want] of FIELDS) {
    it(`${group}: de nieuwere blijft staan, met zijn eigen tijd`, async () => {
      const t = await createTask({ title: 'begin' });
      const newAt = ago(1);
      const res = await crossed(t.id, 'PATCH', { ...older, at: ago(30) }, () => patch(t.id, { ...newer, at: newAt }));
      expect(res.status).toBe(200);
      expect((await get(t.id))[col]).toBe(want);
      expect((await times(t.id))[group]).toBe(newAt);
    });
  }

  it('omgekeerd: de nieuwere kruist een oudere en wint', async () => {
    const t = await createTask({ title: 'begin' });
    const newAt = ago(1);
    const res = await crossed(t.id, 'PATCH', { title: 'nieuw', at: newAt }, () => patch(t.id, { title: 'oud', at: ago(30) }));
    expect((await json<Task>(res)).title).toBe('nieuw');
    expect((await times(t.id)).title).toBe(newAt);
  });

  it('verschillende velden tegelijk: allebei blijven staan', async () => {
    const t = await createTask({ title: 'begin' });
    const res = await crossed(t.id, 'PATCH', { title: 'titel', at: ago(30) }, () => patch(t.id, { description: 'tekst', at: ago(1) }));
    expect(await json<Task>(res)).toMatchObject({ title: 'titel', description: 'tekst' });
  });

  it('alleen het veld dat intussen nieuwer is valt af; de rest van dezelfde wijziging gaat door', async () => {
    const t = await createTask({ title: 'begin' });
    const res = await crossed(t.id, 'PATCH', { title: 'oud', description: 'tekst', pinned: true, at: ago(30) }, () => patch(t.id, { title: 'nieuw', at: ago(1) }));
    expect(await json<Task>(res)).toMatchObject({ title: 'nieuw', description: 'tekst', pinned: true });
  });

  it('een oudere plek die toch afvalt, laat de meldingen van de nieuwe plek met rust', async () => {
    const t = await createTask({ title: 'begin' });
    await crossed(t.id, 'PATCH', { location: place('oud', 1), at: ago(30) }, async () => {
      await patch(t.id, { location: place('nieuw', 2), at: ago(1) });
      await patch(t.id, { location_notified: true });
    });
    expect(await get(t.id)).toMatchObject({ loc_name: 'nieuw', loc_notified: 1 });
  });

  it('hetzelfde apparaat, vlak na elkaar: het hogere volgnummer wint, ook binnen de twee seconden speling', async () => {
    const t = await createTask({ title: 'begin' });
    const dev = crypto.randomUUID();
    const base = Date.now() - 60_000;
    await crossed(t.id, 'PATCH', { title: 'eerst', at: iso(base) }, () => patch(t.id, { title: 'daarna', at: iso(base + 500) }, `${dev}:8`), { op: `${dev}:7` });
    expect((await get(t.id)).title).toBe('daarna');
  });

  it('komt er steeds iets tussen, dan houdt het op met een 503 (opnieuw sturen kan)', async () => {
    const t = await createTask({ title: 'begin' });
    const res = await crossed(t.id, 'PATCH', { title: 'ik', at: ago(1) }, (n) => patch(t.id, { title: `ander ${n}`, at: iso(Date.now() - 3_600_000 + n * 1000) }), { every: true });
    expect(res.status).toBe(503);
    expect((await json<{ key: string }>(res)).key).toBe('err.busy');
  });
});

describe('afvinken en heropenen die elkaar kruisen', () => {
  for (const [name, path, method, extra] of [['PATCH', '', 'PATCH', { done: true }], ['POST /done', '/done', 'POST', {}]] as const) {
    it(`${name}: een oude tik vinkt een taak die intussen heropend werd niet af, en haar subtaken ook niet`, async () => {
      const t = await createTask({ title: 'x' });
      const kid = await createTask({ title: 'k', parent_id: t.id });
      const res = await crossed(t.id + path, method, { ...extra, at: ago(30) }, async () => {
        await patch(t.id, { done: true, at: ago(3) });
        await patch(t.id, { done: false, at: ago(1) });
      });
      expect(res.status).toBe(200);
      expect(await get(t.id)).toMatchObject({ done: 0 });
      expect(await get(kid.id)).toMatchObject({ done: 0 });
    });
  }

  it('een oud heropenen haalt een intussen nieuwer afgevinkte taak en haar subtaken niet terug', async () => {
    const t = await createTask({ title: 'x' });
    const kid = await createTask({ title: 'k', parent_id: t.id });
    await patch(t.id, { done: true, at: ago(60) });
    await crossed(t.id, 'PATCH', { done: false, at: ago(30) }, async () => {
      await patch(t.id, { done: false, at: ago(5) });
      await patch(t.id, { done: true, at: ago(1) });
    });
    expect(await get(t.id)).toMatchObject({ done: 1 });
    expect(await get(kid.id)).toMatchObject({ done: 1 });
  });

  it('een nieuwere tik die een oudere kruist, gaat gewoon door', async () => {
    const t = await createTask({ title: 'x' });
    await crossed(t.id, 'PATCH', { done: true, at: ago(1) }, async () => {
      await patch(t.id, { done: true, at: ago(40) });
      await patch(t.id, { done: false, at: ago(30) });
    });
    expect(await get(t.id)).toMatchObject({ done: 1 });
  });

  it('herhalende taak: twee tikken die elkaar kruisen schuiven één keer door', async () => {
    const t = await createTask({ title: 'x', remind_at: '2099-10-18T08:00:00.000Z', repeat: 'freq=daily' });
    await crossed(t.id, 'PATCH', { done: true, at: ago(1) }, () => patch(t.id, { done: true, at: ago(1) }));
    expect((await get(t.id)).repeat_at).toBe('2099-10-19T08:00:00.000Z');
  });
});

it('afvinken en heropenen lezen niet al je andere taken (de limiet van D1 telt gelezen rijen)', async () => {
  const t = await createTask({ title: 'x' });
  for (let i = 0; i < 60; i++) await createTask({ title: 'ander' });
  for (const done of [true, false]) {
    const { env, rows } = betweenEnv();
    const ctx = createExecutionContext();
    await worker.fetch(new Request(`${BASE}/api/tasks/${t.id}`, {
      method: 'PATCH', headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }, body: JSON.stringify({ done, at: iso(Date.now()) }),
    }), env, ctx);
    await waitOnExecutionContext(ctx);
    expect(rows.read).toBeLessThan(40);
    expect(rows.written).toBeLessThanOrEqual(5);
  }
});
