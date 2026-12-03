import { describe, expect, it } from 'vitest';
import { clientTime, dropOlder, NEWER_BY_MS, SKEW_FIX_MS, stampSql } from '../src/fieldtime';
import { call, createTask, json, type Task } from './helpers';

// Nieuwste wint (Q-27): een wijziging uit een offline wachtrij draagt `at` (wanneer hij gemaakt werd). De server slaat
// een veld over dat op de server na dat moment veranderde; zonder `at` gaat alles door zoals altijd.

const patch = (id: string, body: unknown) => call(`/api/tasks/${id}`, { method: 'PATCH', json: body });
const post = (id: string, path: 'done' | 'reopen', body?: unknown) =>
  call(`/api/tasks/${id}/${path}`, { method: 'POST', ...(body === undefined ? {} : { json: body }) });
const iso = (ms: number) => new Date(ms).toISOString();
const ago = (min: number) => iso(Date.now() - min * 60_000);
const getTask = async (id: string) => {
  const open = await json<Task[]>(await call('/api/tasks'));
  const done = await json<Task[]>(await call('/api/tasks?done=1&limit=500'));
  return [...open, ...done].find((t) => t.id === id);
};

describe('een oude offline wijziging overschrijft geen nieuwere van een ander apparaat', () => {
  it('tandarts: de laptop zette offline 10:00, de telefoon later vrijdag; de laptop wint niet', async () => {
    const t = await createTask({ title: 'Bel tandarts' });
    const offlineAt = ago(30); // de laptop, offline, een half uur geleden
    const friday = '2099-10-23T08:00:00.000Z';
    // De telefoon (online, nu) verzet hem naar vrijdag.
    await patch(t.id, { remind_at: friday, at: iso(Date.now()) });
    // De laptop komt online; zijn wachtrij stuurt de oude wijziging.
    const res = await patch(t.id, { remind_at: '2099-10-18T08:00:00.000Z', at: offlineAt, sent: iso(Date.now()) });
    expect(res.status).toBe(200);
    expect((await json<Task>(res)).remind_at).toBe(friday);
    expect((await getTask(t.id))?.remind_at).toBe(friday);
  });

  it('ook als de telefoon een oudere client is (zonder at): de server stempelt dan met nu', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { title: 'telefoon' });
    const res = await json<Task>(await patch(t.id, { title: 'laptop', at: ago(5) }));
    expect(res.title).toBe('telefoon');
  });

  it('alleen de nieuwere velden vallen af; de rest van dezelfde wijziging gaat door', async () => {
    const t = await createTask({ title: 'oud' });
    await patch(t.id, { remind_at: '2099-10-23T08:00:00.000Z' });
    const res = await json<Task>(await patch(t.id, { title: 'nieuw', remind_at: '2099-10-18T08:00:00.000Z', at: ago(10) }));
    expect(res.title).toBe('nieuw');
    expect(res.remind_at).toBe('2099-10-23T08:00:00.000Z');
  });

  it('een offline wijziging met een nieuwere at gaat gewoon door', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { remind_at: '2099-10-23T08:00:00.000Z', at: ago(20) });
    const res = await json<Task>(await patch(t.id, { remind_at: '2099-10-18T08:00:00.000Z', at: ago(10) }));
    expect(res.remind_at).toBe('2099-10-18T08:00:00.000Z');
  });

  it('oude clients zonder at: de laatste die aankomt wint, zoals altijd', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { remind_at: '2099-10-23T08:00:00.000Z', at: iso(Date.now()) });
    const res = await json<Task>(await patch(t.id, { remind_at: '2099-10-18T08:00:00.000Z' }));
    expect(res.remind_at).toBe('2099-10-18T08:00:00.000Z');
  });

  it('afvinken: een oude offline heropen-tik maakt een nieuwer afvinken elders niet ongedaan', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { done: true, at: ago(60) }); // laptop, toen nog online
    await patch(t.id, { done: true }); // al klaar: niets
    const later = await createTask({ title: 'y' });
    await patch(later.id, { done: true, at: ago(1) }); // telefoon vinkt af, net
    const res = await json<Task>(await patch(later.id, { done: false, at: ago(15) })); // laptop, offline heropend
    expect(res.done).toBe(true);
  });

  it('afvinken: een oude offline afvinktik vinkt een taak die elders later heropend is niet weer af', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { done: true, at: ago(30) });
    await patch(t.id, { done: false, at: ago(2) }); // telefoon heropent
    const res = await json<Task>(await patch(t.id, { done: true, at: ago(20) })); // laptop, offline afgevinkt
    expect(res.done).toBe(false);
  });

  it('afvinken en meteen ongedaan maken, allebei uit de wachtrij, blijft werken', async () => {
    const t = await createTask({ title: 'x' });
    const tick = Date.now() - 10 * 60_000;
    await patch(t.id, { done: true, at: iso(tick) });
    const res = await json<Task>(await patch(t.id, { done: false, at: iso(tick + 1500) }));
    expect(res.done).toBe(false);
  });

  it('Android (POST done/reopen): een oude tik doet niets na een nieuwer heropenen', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { done: true });
    await patch(t.id, { done: false }); // heropend, nu
    expect((await post(t.id, 'done', { action: 'android-1', at: ago(10), sent: iso(Date.now()) })).status).toBe(200);
    expect((await getTask(t.id))?.done).toBe(false);
    // Een nieuwere tik gaat wel door.
    await post(t.id, 'done', { action: 'android-2', at: iso(Date.now()) });
    expect((await getTask(t.id))?.done).toBe(true);
  });

  it('herhalende taak: een oude offline tijdwijziging zet de taak niet terug nadat hij elders is doorgeschoven', async () => {
    const t = await createTask({ title: 'wekelijks', remind_at: '2099-10-18T10:00:00', repeat: 'freq=weekly;byday=su' });
    const before = t.remind_at;
    const rolled = await json<Task>(await patch(t.id, { done: true, occurrence: t.repeat?.at, action: 'a1', at: ago(1) }));
    expect(rolled.remind_at).not.toBe(before);
    const res = await json<Task>(await patch(t.id, { remind_at: '2099-10-18T07:00:00.000Z', at: ago(10) }));
    expect(res.remind_at).toBe(rolled.remind_at);
  });

  it('snoozen telt als wijziging van de tijd', async () => {
    const t = await createTask({ title: 'x', remind_at: '2099-10-18T08:00:00.000Z' });
    const snoozed = await json<{ remind_at: string }>(await call(`/api/tasks/${t.id}/snooze`, { method: 'POST', json: { minutes: 30 } }));
    const res = await json<Task>(await patch(t.id, { remind_at: '2099-10-19T08:00:00.000Z', at: ago(5) }));
    expect(res.remind_at).toBe(snoozed.remind_at);
  });
});

describe('clientTime: een verkeerde klok kan geen kwaad', () => {
  const now = Date.parse('2026-12-03T12:00:00.000Z');
  it('nooit in de toekomst, hooguit 7 dagen terug, zonder at null', () => {
    expect(clientTime({ at: iso(now + 3_600_000) }, now)).toBe(now);
    expect(clientTime({ at: iso(now - 30 * 86_400_000) }, now)).toBe(now - 7 * 86_400_000);
    expect(clientTime({ at: iso(now - 60_000) }, now)).toBe(now - 60_000);
    expect(clientTime({}, now)).toBeNull();
    expect(clientTime({ at: 'onzin' }, now)).toBeNull();
    expect(clientTime({ at: 5 }, now)).toBeNull();
  });

  it('loopt de klok van het apparaat (sent) ver ernaast, dan schuift at mee', () => {
    // Telefoonklok een uur achter: gemaakt "10 min voor versturen" = 10 min geleden in servertijd.
    expect(clientTime({ at: iso(now - 70 * 60_000), sent: iso(now - 60 * 60_000) }, now)).toBe(now - 10 * 60_000);
    // Een uur vóór: zonder omrekenen zou hij in de toekomst liggen en alles winnen.
    expect(clientTime({ at: iso(now + 50 * 60_000), sent: iso(now + 60 * 60_000) }, now)).toBe(now - 10 * 60_000);
    // Klein verschil (netwerk, gewone klokafwijking): niet omrekenen.
    expect(clientTime({ at: iso(now - 600_000), sent: iso(now - SKEW_FIX_MS + 1000) }, now)).toBe(now - 600_000);
  });

  it('dropOlder laat binnen NEWER_BY_MS nog door en houdt de afvinkvelden bij elkaar', () => {
    const raw = JSON.stringify({ done: iso(now), title: iso(now) });
    expect(dropOlder({ title: 'a', at: '' }, raw, now - NEWER_BY_MS).skipped).toEqual([]);
    const r = dropOlder({ done: true, occurrence: 'x', action: 'y', title: 'a' }, raw, now - NEWER_BY_MS - 1);
    expect(r.skipped).toEqual(['title', 'done']);
    expect(r.left).toBe(false);
    expect(dropOlder({ title: 'a', pinned: true }, raw, now - 60_000)).toMatchObject({ body: { pinned: true }, left: true });
    expect(dropOlder({ title: 'a' }, 'kapot{', now - 60_000).skipped).toEqual([]);
  });

  it('stampSql weigert iets dat geen ISO-tijd is', () => {
    expect(() => stampSql(['title'], "x'); DROP TABLE tasks; --")).toThrow();
    expect(stampSql([], iso(now))).toBe('');
  });
});
