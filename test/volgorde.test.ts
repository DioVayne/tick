import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { nextOccurrence } from '../public/repeat.js';
import { call, createTask, json, openTasks, type Task } from './helpers';

const patch = (id: string, body: unknown, op?: string) =>
  call(`/api/tasks/${id}`, { method: 'PATCH', json: body, headers: op ? { 'x-tick-op': op } : {} });
const post = (id: string, path: 'done' | 'reopen', body?: unknown) =>
  call(`/api/tasks/${id}/${path}`, { method: 'POST', ...(body === undefined ? {} : { json: body }) });
const get = async (id: string) => (await openTasks()).find((t) => t.id === id);
/** Zondag 18-10-2099 10:00 Amsterdam en de zondagen erna. */
const ZO1 = '2099-10-18T08:00:00.000Z';
const ZO2 = '2099-10-25T09:00:00.000Z';
const ZO3 = '2099-11-01T09:00:00.000Z';
const wekelijks = () => createTask({ title: 'wekelijks', remind_at: '2099-10-18T10:00:00', repeat: 'freq=weekly;byday=su' });
const DEV = '11111111-2222-3333-4444-555555555555';

describe('verouderde wijzigingen uit een outbox (x-tick-op)', () => {
  it('een vertraagd ouder verzoek van hetzelfde apparaat overschrijft de nieuwere tekst niet', async () => {
    const t = await createTask({ title: 'begin' });
    expect((await json<Task>(await patch(t.id, { title: 'nieuw' }, `${DEV}:5`))).title).toBe('nieuw');
    const res = await patch(t.id, { title: 'oud' }, `${DEV}:4`);
    expect(res.status).toBe(200);
    expect((await json<Task>(res)).title).toBe('nieuw');
    expect((await get(t.id))?.title).toBe('nieuw');
  });

  it('hetzelfde volgnummer nog eens (opnieuw geprobeerd) en een hoger volgnummer gaan gewoon door', async () => {
    const t = await createTask({ title: 'begin' });
    await patch(t.id, { title: 'a' }, `${DEV}:7`);
    expect((await json<Task>(await patch(t.id, { title: 'b' }, `${DEV}:7`))).title).toBe('b');
    expect((await json<Task>(await patch(t.id, { title: 'c' }, `${DEV}:8`))).title).toBe('c');
  });

  it('een ander apparaat, een andere taak of geen header wordt niet tegengehouden', async () => {
    const t = await createTask({ title: 'begin' });
    const u = await createTask({ title: 'ander' });
    await patch(t.id, { title: 'a' }, `${DEV}:9`);
    expect((await json<Task>(await patch(t.id, { title: 'b' }, 'aaaaaaaa-bbbb:1'))).title).toBe('b');
    expect((await json<Task>(await patch(u.id, { title: 'c' }, `${DEV}:1`))).title).toBe('c');
    expect((await json<Task>(await patch(t.id, { title: 'd' }))).title).toBe('d');
    expect((await json<Task>(await patch(t.id, { title: 'e' }, 'onzin'))).title).toBe('e');
  });

  it('een verouderd verzoek op een onbekende taak blijft 404', async () => {
    const t = await createTask({ title: 'x' });
    await patch(t.id, { title: 'y' }, `${DEV}:3`);
    expect((await patch('bestaat-niet', { title: 'z' }, `${DEV}:1`)).status).toBe(404);
  });
});

describe('ongedaan maken met het id van de afvinkactie', () => {
  it('draait precies die stap terug, ook als de server een andere volgende keer berekende dan de client', async () => {
    const t = await wekelijks();
    expect((await json<Task>(await patch(t.id, { done: true, occurrence: ZO1, action: 'a1' }))).repeat?.at).toBe(ZO2);
    // De client voorspelde (offline) een andere keer: met undo telt die niet.
    const u = await json<Task>(await patch(t.id, { done: false, occurrence: ZO3, undo: 'a1' }));
    expect(u.repeat?.at).toBe(ZO1);
    expect(u.remind_at).toBe(ZO1);
  });

  it('een ander actie-id doet niets', async () => {
    const t = await wekelijks();
    await patch(t.id, { done: true, occurrence: ZO1, action: 'a1' });
    expect((await json<Task>(await patch(t.id, { done: false, undo: 'b2' }))).repeat?.at).toBe(ZO2);
  });

  it('een vertraagd ongedaan maken van een eerdere stap draait de nieuwere niet terug', async () => {
    const t = await wekelijks();
    await patch(t.id, { done: true, occurrence: ZO1, action: 'a1' });
    await patch(t.id, { done: true, occurrence: ZO2, action: 'a2' });
    expect((await json<Task>(await patch(t.id, { done: false, undo: 'a1' }))).repeat?.at).toBe(ZO3);
    expect((await json<Task>(await patch(t.id, { done: false, undo: 'a2' }))).repeat?.at).toBe(ZO2);
  });

  it('undo bij een stap zonder actie-id (oudere client) doet niets; zonder undo werkt occurrence nog', async () => {
    const t = await wekelijks();
    await patch(t.id, { done: true, occurrence: ZO1 });
    expect((await json<Task>(await patch(t.id, { done: false, undo: 'a1' }))).repeat?.at).toBe(ZO2);
    expect((await json<Task>(await patch(t.id, { done: false, occurrence: ZO2 }))).repeat?.at).toBe(ZO1);
  });
});

describe('POST /done en /reopen (Android-widget)', () => {
  it('een verouderd widgetitem (oude keer) schuift de taak niet nog een keer door', async () => {
    const t = await wekelijks();
    await patch(t.id, { done: true, occurrence: ZO1 }); // op de website afgevinkt
    expect((await post(t.id, 'done', { occurrence: ZO1, action: 'android-1' })).status).toBe(200);
    expect((await get(t.id))?.repeat?.at).toBe(ZO2);
  });

  it('afvinken met de huidige keer en ongedaan maken met dezelfde actie', async () => {
    const t = await wekelijks();
    await post(t.id, 'done', { occurrence: ZO1, action: 'android-2' });
    expect((await get(t.id))?.repeat?.at).toBe(ZO2);
    await post(t.id, 'reopen', { undo: 'android-3' });
    expect((await get(t.id))?.repeat?.at).toBe(ZO2);
    await post(t.id, 'reopen', { undo: 'android-2' });
    expect((await get(t.id))?.repeat?.at).toBe(ZO1);
  });

  it('zonder body werkt het nog zoals voorheen', async () => {
    const t = await wekelijks();
    await post(t.id, 'done');
    expect((await get(t.id))?.repeat?.at).toBe(ZO2);
    await post(t.id, 'reopen');
    expect((await get(t.id))?.repeat?.at).toBe(ZO1);
  });
});

describe('afvinken dat pas later aankomt (`at`: moment van de tik)', () => {
  const DAG = 86_400_000;
  /** Dagelijkse taak (09:00) waarvan de huidige keer `terug` geleden was. */
  const dagelijks = async (terug = 2 * DAG) => {
    const t = await createTask({ title: 'planten', remind_at: '2020-01-06T09:00:00', repeat: 'freq=daily' });
    const keer = nextOccurrence(t.repeat!.rule, t.repeat!.start, Date.now() - terug)!;
    await env.DB.prepare('UPDATE tasks SET remind_at = ?, repeat_at = ? WHERE id = ?').bind(keer, keer, t.id).run();
    return { t, keer, na: (ms: number) => nextOccurrence(t.repeat!.rule, t.repeat!.start, ms)! };
  };

  it('schuift door vanaf het moment van de tik, niet vanaf aankomst: de volgende keer wordt niet overgeslagen', async () => {
    const { t, keer, na } = await dagelijks();
    const at = new Date(Date.parse(keer) + 14 * 3600_000).toISOString(); // 's avonds offline afgevinkt
    const u = await json<Task>(await patch(t.id, { done: true, occurrence: keer, action: 'w1', at }));
    expect(u.repeat?.at).toBe(na(Date.parse(at)));
    expect(Date.parse(u.repeat!.at)).toBeLessThan(Date.now()); // de keer van vandaag staat er nog (verlopen)
  });

  it('ook via POST /done (Android)', async () => {
    const { t, keer, na } = await dagelijks();
    const at = new Date(Date.parse(keer) + 14 * 3600_000).toISOString();
    await post(t.id, 'done', { occurrence: keer, action: 'android-7', at });
    expect((await get(t.id))?.repeat?.at).toBe(na(Date.parse(at)));
  });

  it('zonder `at`, met een onzin-`at` of een tik in de toekomst: vanaf nu, zoals voorheen', async () => {
    for (const at of [undefined, 'onzin', new Date(Date.now() + 3 * DAG).toISOString()]) {
      const { t, keer, na } = await dagelijks();
      const u = await json<Task>(await patch(t.id, { done: true, occurrence: keer, ...(at === undefined ? {} : { at }) }));
      expect(Date.parse(u.repeat!.at)).toBeGreaterThan(Date.now());
      expect(u.repeat?.at).toBe(na(Date.now()));
    }
  });

  it('een tik van vóór de huidige keer rekent vanaf die keer', async () => {
    const { t, keer, na } = await dagelijks();
    const at = new Date(Date.parse(keer) - 3 * 3600_000).toISOString();
    expect((await json<Task>(await patch(t.id, { done: true, occurrence: keer, at }))).repeat?.at).toBe(na(Date.parse(keer)));
  });

  it('hooguit 7 dagen terug', async () => {
    const { t, keer, na } = await dagelijks(10 * DAG);
    const at = new Date(Date.parse(keer) + 3600_000).toISOString();
    const u = await json<Task>(await patch(t.id, { done: true, occurrence: keer, at }));
    expect(Date.parse(u.repeat!.at)).toBeGreaterThan(Date.now() - 7 * DAG);
    expect(Date.parse(u.repeat!.at)).toBeLessThanOrEqual(Date.parse(na(Date.now() - 7 * DAG)) + 60_000);
  });
});

describe('ongedaan maken na een verloren antwoord en lang offline', () => {
  /** Zet het moment van de laatste stap `min` minuten terug. */
  const ouder = async (id: string, min: number) => {
    const row = await env.DB.prepare('SELECT repeat_prev FROM tasks WHERE id = ?').bind(id).first<{ repeat_prev: string }>();
    const prev = JSON.parse(row!.repeat_prev);
    prev.at = new Date(Date.now() - min * 60_000).toISOString();
    await env.DB.prepare('UPDATE tasks SET repeat_prev = ? WHERE id = ?').bind(JSON.stringify(prev), id).run();
  };

  it('undo met het actie-id van die stap werkt ook na 15 minuten', async () => {
    const t = await wekelijks();
    await patch(t.id, { done: true, occurrence: ZO1, action: 'v1' }); // antwoord kwam niet aan
    await ouder(t.id, 20);
    // De outbox stuurt het afvinken opnieuw (doet niets meer), dan het ongedaan maken.
    expect((await json<Task>(await patch(t.id, { done: true, occurrence: ZO1, action: 'v1' }))).repeat?.at).toBe(ZO2);
    const u = await json<Task>(await patch(t.id, { done: false, undo: 'v1' }));
    expect(u.repeat?.at).toBe(ZO1);
    expect(u.remind_at).toBe(ZO1);
  });

  it('ook via POST /reopen (Android), met een subtaak die weer afgevinkt terugkomt', async () => {
    const t = await wekelijks();
    const kid = await createTask({ title: 'sub', parent_id: t.id });
    await patch(kid.id, { done: true });
    await post(t.id, 'done', { occurrence: ZO1, action: 'android-11' });
    await ouder(t.id, 60);
    await post(t.id, 'reopen', { undo: 'android-11' });
    expect((await get(t.id))?.repeat?.at).toBe(ZO1);
    expect((await openTasks()).some((x) => x.id === kid.id)).toBe(false);
  });

  it('na 15 minuten blijft het venster gelden voor een ander actie-id of zonder undo', async () => {
    const t = await wekelijks();
    await patch(t.id, { done: true, occurrence: ZO1, action: 'v2' });
    await ouder(t.id, 20);
    expect((await json<Task>(await patch(t.id, { done: false, undo: 'v3' }))).repeat?.at).toBe(ZO2);
    expect((await json<Task>(await patch(t.id, { done: false, occurrence: ZO2 }))).repeat?.at).toBe(ZO2);
    expect((await json<Task>(await patch(t.id, { done: false }))).repeat?.at).toBe(ZO2);
  });
});

describe('subtaak afvinken met de keer van de herhalende parent (`occurrence`)', () => {
  it('een offline afgevinkte subtaak van een keer die elders al is afgerond, komt niet op de volgende keer', async () => {
    const t = await wekelijks();
    const kid = await createTask({ title: 'sub', parent_id: t.id });
    await patch(t.id, { done: true, occurrence: ZO1 }); // elders afgevinkt: nu ZO2, subtaak open
    expect((await json<Task>(await patch(kid.id, { done: true, occurrence: ZO1 }))).done).toBe(false);
    expect((await post(kid.id, 'done', { occurrence: ZO1 })).status).toBe(200);
    expect((await openTasks()).some((x) => x.id === kid.id)).toBe(true);
  });

  it('met de huidige keer, of zonder occurrence (oudere client), gaat hij gewoon af', async () => {
    const t = await wekelijks();
    const a = await createTask({ title: 'a', parent_id: t.id });
    const b = await createTask({ title: 'b', parent_id: t.id });
    expect((await json<Task>(await patch(a.id, { done: true, occurrence: ZO1 }))).done).toBe(true);
    expect((await json<Task>(await patch(b.id, { done: true }))).done).toBe(true);
  });

  it('een verouderd heropenen van een subtaak zet de nieuwe keer niet open', async () => {
    const t = await wekelijks();
    const kid = await createTask({ title: 'sub', parent_id: t.id });
    await patch(t.id, { done: true, occurrence: ZO1 });
    await patch(kid.id, { done: true, occurrence: ZO2 }); // op de nieuwe keer afgevinkt
    expect((await json<Task>(await patch(kid.id, { done: false, occurrence: ZO1 }))).done).toBe(true);
    expect((await json<Task>(await patch(kid.id, { done: false, occurrence: ZO2 }))).done).toBe(false);
  });
});
