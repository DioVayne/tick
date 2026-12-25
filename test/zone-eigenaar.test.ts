import { afterEach, describe, expect, it, vi } from 'vitest';
import { taskMoments } from '../public/calendar.js';
import * as db from '../public/db.js';
import { getTimeZone, setTimeZone } from '../public/repeat.js';
import { ensureOwner, state, update } from '../public/store.js';
import { callAs, createUser, json, type Task } from './helpers';

// Een ritme rekent in de zone van de eigenaar van de taak. Wie de taak met hem deelt, krijgt die zone mee (`repeat.zone`),
// zodat zijn apparaat bij afvinken op dezelfde volgende keer uitkomt als de server.

type User = Awaited<ReturnType<typeof createUser>>;
type Repeat = { rule: string; start: string; at: string; zone?: string };
const inZone = async (name: string, timeZone?: string): Promise<User> => {
  const u = await createUser({ name });
  if (timeZone) expect((await callAs(u.cookie, '/api/settings', { method: 'PATCH', json: { timeZone } })).status).toBe(200);
  return u;
};
const post = (u: User, path: string, body: unknown = {}) => callAs(u.cookie, path, { method: 'POST', json: body });
const seen = async (u: User, id: string) => (await json<Task[]>(await callAs(u.cookie, '/api/tasks'))).find((t) => t.id === id)!;
/** Een taak van `owner` met een ritme, gedeeld met `other`. */
async function shared(owner: User, other: User, body: Record<string, unknown>) {
  const t = await json<Task>(await post(owner, '/api/tasks', { title: 'x', ...body }));
  const share = await json<{ id: string }>(await post(owner, '/api/shares', { task_id: t.id, to_user: other.id, mode: 'shared' }));
  expect((await post(other, `/api/shares/${share.id}/accept`)).status).toBe(200);
  return t;
}

describe('repeat.zone', () => {
  it('staat bij de taak van een ander, in de lijst en in elk antwoord; niet bij je eigen taak', async () => {
    const sam = await inZone('Sam', 'America/New_York');
    const alex = await inZone('Alex', 'Asia/Tokyo');
    const t = await shared(sam, alex, { remind_at: '2099-10-19T22:30:00.000Z', repeat: 'FREQ=WEEKLY;BYDAY=MO' });
    expect(t.repeat).not.toHaveProperty('zone');
    expect((await seen(sam, t.id)).repeat).not.toHaveProperty('zone');
    expect((await seen(alex, t.id)).repeat).toEqual({ ...t.repeat, zone: 'America/New_York' });
    const answer = await callAs(alex.cookie, `/api/tasks/${t.id}`, { method: 'PATCH', json: { title: 'y' } });
    expect((await json<Task>(answer)).repeat).toEqual({ ...t.repeat, zone: 'America/New_York' });
  });

  it('zonder eigen instelling: de zone van deze Tick; zonder ritme geen zone', async () => {
    const [sam, alex] = [await inZone('Sam'), await inZone('Alex')];
    const t = await shared(sam, alex, { remind_at: '2099-10-19T08:00:00.000Z', repeat: 'FREQ=DAILY' });
    const zone = ((await seen(alex, t.id)).repeat as Repeat).zone;
    expect(zone).toBe((await json<{ timeZone: string }>(await callAs(sam.cookie, '/api/settings'))).timeZone);
    const plain = await shared(sam, alex, {});
    expect((await seen(alex, plain.id)).repeat).toBeNull();
  });
});

describe('de webapp rekent met de zone van de eigenaar', () => {
  afterEach(async () => { vi.restoreAllMocks(); await db.clearAll(); state.open = []; });

  it('lokaal afvinken geeft dezelfde volgende keer als de server; de eigen zone blijft staan', async () => {
    const sam = await inZone('Sam', 'America/New_York');
    const alex = await inZone('Alex', 'Asia/Tokyo');
    // Maandag 22:30 in New York is dinsdag in Tokio: "elke maandag" is daar een andere dag.
    const t = await shared(sam, alex, { remind_at: '2099-10-20T02:30:00.000Z', repeat: 'FREQ=WEEKLY;BYDAY=MO' });
    const mine = await seen(alex, t.id);
    const before = getTimeZone();
    setTimeZone('Asia/Tokyo');
    try {
      vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));
      await db.clearAll(); await ensureOwner(alex.id);
      state.open = [structuredClone(mine)] as never;
      await update(t.id, { done: true, occurrence: mine.repeat!.at });
      vi.restoreAllMocks();
      const local = state.open[0] as unknown as Task;
      expect(getTimeZone()).toBe('Asia/Tokyo');
      const server = await json<Task>(await callAs(alex.cookie, `/api/tasks/${t.id}`, { method: 'PATCH', json: { done: true, occurrence: mine.repeat!.at } }));
      expect(server.repeat!.at).toBe('2099-10-27T02:30:00.000Z');
      expect(local.repeat).toEqual(server.repeat);
      expect(local.remind_at).toBe(server.remind_at);
      // Een ander ritme kiezen op dezelfde taak: ook in de zone van de eigenaar, en de zone blijft erbij staan.
      vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));
      await update(t.id, { repeat: 'FREQ=WEEKLY;BYDAY=TU' });
      expect((state.open[0] as unknown as Task).repeat).toMatchObject({ at: '2099-10-28T02:30:00.000Z', zone: 'America/New_York' });
    } finally { setTimeZone(before); }
  });

  it('de agenda toont de keren van de eigenaar, op het moment zelf', () => {
    const before = getTimeZone();
    setTimeZone('Asia/Tokyo');
    try {
      const at = '2099-10-20T02:30:00.000Z';
      const repeat = { rule: 'FREQ=WEEKLY;BYDAY=MO', start: at, at, zone: 'America/New_York' };
      const moments = taskMoments({ remind_at: at, repeat }, Date.parse('2099-10-19T00:00:00Z'), Date.parse('2099-10-29T00:00:00Z'));
      expect(moments.map((ms: number) => new Date(ms).toISOString())).toEqual([at, '2099-10-27T02:30:00.000Z']);
      expect(getTimeZone()).toBe('Asia/Tokyo');
    } finally { setTimeZone(before); }
  });
});
