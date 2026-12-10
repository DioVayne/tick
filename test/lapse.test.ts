import { env } from 'cloudflare:workers';
import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { callWith, createUser } from './helpers';
import { installPrefsFrom, userSettingStmt } from '../src/prefs';
import { cronSteps } from '../src/index';
import { nextOpen, runLapse } from '../src/lapse';
import { DAY_RESET, lapseAt } from '../public/lapse.js';
import { setTimeZone } from '../public/repeat.js';

// Q-50: een herhalende taak in de stand "alles" die nog wacht, laat een gemiste keer vervallen op de dagwissel
// (standaard 04:00, instelling `day_reset`), en schuift door naar de volgende keer zonder af te vinken.
type User = Awaited<ReturnType<typeof createUser>>;
const req = (u: User, path: string, method = 'GET', json?: unknown) => callWith(env, path, { method, json, cookie: u.cookie });
const PLACE = { name: 'Thuis', lat: 52.09, lng: 5.12, radius: 500 };
const ms = (s: string) => Date.parse(s);

describe('lapseAt: welke dagwissel hoort bij een keer', () => {
  beforeEach(() => setTimeZone('Europe/Amsterdam'));
  afterEach(() => setTimeZone('Europe/Amsterdam'));

  it('standaard 04:00; een avond verloopt de volgende ochtend', () => {
    expect(DAY_RESET).toBe('04:00');
    // 18:00 op 1 dec (17:00Z) -> 04:00 op 2 dec (03:00Z)
    expect(lapseAt(ms('2026-12-01T17:00:00Z'))).toBe(ms('2026-12-02T03:00:00Z'));
    // middernacht: precies vier uur, dus nog dezelfde nacht
    expect(lapseAt(ms('2026-12-01T23:00:00Z'))).toBe(ms('2026-12-02T03:00:00Z'));
  });

  it('een keer na middernacht verloopt niet na twee uur, maar de ochtend erna', () => {
    // 02:00 op 2 dec (01:00Z) -> 04:00 op 3 dec
    expect(lapseAt(ms('2026-12-02T01:00:00Z'))).toBe(ms('2026-12-03T03:00:00Z'));
  });

  it('een eigen dagwissel, in de zone van de gebruiker', () => {
    expect(lapseAt(ms('2026-12-01T17:00:00Z'), '07:30')).toBe(ms('2026-12-02T06:30:00Z'));
    // nachtdienst: dagwissel 14:00; keer 09:00 -> 14:00 dezelfde dag (vijf uur later)
    expect(lapseAt(ms('2026-12-01T08:00:00Z'), '14:00')).toBe(ms('2026-12-01T13:00:00Z'));
    setTimeZone('America/New_York');
    expect(lapseAt(ms('2026-12-01T23:00:00Z'))).toBe(ms('2026-12-02T09:00:00Z')); // 18:00 EST -> 04:00 EST
  });

  it('zomertijd: 04:00 blijft 04:00 op de wandklok', () => {
    // nacht van 27 op 28 maart 2027 gaat de klok vooruit: 04:00 is dan 02:00Z (CEST)
    expect(lapseAt(ms('2027-03-27T17:00:00Z'))).toBe(ms('2027-03-28T02:00:00Z'));
    // nacht van 30 op 31 oktober 2027 gaat hij terug: 04:00 is dan 03:00Z (CET)
    expect(lapseAt(ms('2027-10-30T16:00:00Z'))).toBe(ms('2027-10-31T03:00:00Z'));
  });

  it('nextOpen: de eerste volgende keer waarvan de dagwissel nog niet voorbij is', () => {
    const start = '2026-12-01T17:00:00.000Z'; // dagelijks 18:00
    // dag 4, 10:00: dag 1, 2 en 3 zijn vervallen; dag 4 18:00 is de volgende
    expect(nextOpen('FREQ=DAILY', start, ms(start), DAY_RESET, ms('2026-12-04T09:00:00Z'))).toBe('2026-12-04T17:00:00.000Z');
    // dagelijks 02:00, op dag 2 om 05:00: dag 1 is vervallen, dag 2 02:00 staat nog open (tot dag 3 04:00)
    const night = '2026-12-01T01:00:00.000Z';
    expect(nextOpen('FREQ=DAILY', night, ms(night), DAY_RESET, ms('2026-12-02T04:00:00Z'))).toBe('2026-12-02T01:00:00.000Z');
    // elk uur, dagen stil: in één stap naar de eerste keer na 00:00 (die verloopt pas morgen om 04:00)
    expect(nextOpen('FREQ=HOURLY', start, ms(start), DAY_RESET, ms('2026-12-04T09:00:00Z'))).toBe('2026-12-04T00:00:00.000Z');
    // voorbij de einddatum: geen volgende keer
    expect(nextOpen('FREQ=DAILY;UNTIL=20261202', start, ms('2026-12-02T17:00:00Z'), DAY_RESET, ms('2026-12-04T09:00:00Z'))).toBeNull();
  });
});

describe('runLapse: de cron', () => {
  let u: User;
  beforeAll(async () => {
    u = await createUser({ name: 'Noor' });
    await userSettingStmt(env.DB, u.id, 'timezone', 'Europe/Amsterdam').run();
  });

  const START = '2026-12-01T17:00:00.000Z'; // dagelijks 18:00 Amsterdam
  /** Een dagelijkse taak op 18:00, met de keer van dag 1 (zo staat hij in de database: de API rekent vanaf nu). */
  async function daily(extra: Record<string, unknown> = {}, all = true, at = START) {
    const id = ((await (await req(u, '/api/tasks', 'POST', { title: 'Vuilnis buiten', remind_at: '2030-01-01T18:00', repeat: 'FREQ=DAILY', ...extra })).json()) as { id: string }).id;
    if (all) expect((await req(u, `/api/condall/tasks/${id}`, 'PUT', { all: true })).status).toBe(200);
    await env.DB.prepare('UPDATE tasks SET remind_at = ?1, repeat_at = ?1, repeat_start = ?1, notified = 1 WHERE id = ?2').bind(at, id).run();
    return id;
  }
  const row = (id: string) => env.DB.prepare('SELECT remind_at, repeat_at, done, done_at, notified, loc_notified, repeat_prev FROM tasks WHERE id = ?').bind(id)
    .first<{ remind_at: string; repeat_at: string; done: number; done_at: string | null; notified: number; loc_notified: number; repeat_prev: string | null }>();

  it('tijd + plek, drie dagen weg: op dag 4 om 10:00 staat hij op dag 4 18:00, niet afgevinkt', async () => {
    const id = await daily({ location: PLACE });
    const kid = ((await (await req(u, '/api/tasks', 'POST', { title: 'Zak dichtknopen', parent_id: id })).json()) as { id: string }).id;
    await req(u, `/api/tasks/${kid}`, 'PATCH', { done: true });
    // dag 2, 03:30: nog niet
    await runLapse(env, ms('2026-12-02T02:30:00Z'));
    expect((await row(id))!.repeat_at).toBe(START);
    await runLapse(env, ms('2026-12-04T09:00:00Z'));
    const r = (await row(id))!;
    expect(r.repeat_at).toBe('2026-12-04T17:00:00.000Z');
    expect(r.remind_at).toBe('2026-12-04T17:00:00.000Z');
    expect([r.done, r.done_at, r.notified, r.loc_notified, r.repeat_prev]).toEqual([0, null, 0, 0, null]);
    // de subtaak blijft zoals hij was
    expect((await env.DB.prepare('SELECT done FROM tasks WHERE id = ?').bind(kid).first<{ done: number }>())!.done).toBe(1);
    // en hij wacht nog steeds (niet te laat)
    const listed = ((await (await req(u, '/api/tasks')).json()) as { id: string; cond_wait?: boolean }[]).find((t) => t.id === id)!;
    expect(listed.cond_wait).toBe(true);
  });

  it('wat niet meer wacht, gewone herhalende taken en "Elke apart" blijven staan', async () => {
    const told = await daily({ location: PLACE });
    await env.DB.prepare('UPDATE tasks SET loc_notified = 1 WHERE id = ?').bind(told).run();
    const plain = await daily({}, false);
    const each = await daily({ location: PLACE }, false);
    await runLapse(env, ms('2026-12-04T09:00:00Z'));
    for (const id of [told, plain, each]) expect((await row(id))!.repeat_at).toBe(START);
  });

  it('zonder ritme niets', async () => {
    const id = ((await (await req(u, '/api/tasks', 'POST', { title: 'Eenmalig', remind_at: '2030-01-01T18:00', location: PLACE })).json()) as { id: string }).id;
    await req(u, `/api/condall/tasks/${id}`, 'PUT', { all: true });
    await env.DB.prepare('UPDATE tasks SET remind_at = ? WHERE id = ?').bind(START, id).run();
    await runLapse(env, ms('2026-12-04T09:00:00Z'));
    expect((await row(id))!.remind_at).toBe(START);
  });

  it('een eigen dagwissel', async () => {
    const v = await createUser({ name: 'Ilse' });
    await env.DB.batch([userSettingStmt(env.DB, v.id, 'timezone', 'Europe/Amsterdam'), userSettingStmt(env.DB, v.id, 'day_reset', '07:00')]);
    const id = ((await (await callWith(env, '/api/tasks', { method: 'POST', cookie: v.cookie, json: { title: 'Nachtdienst', remind_at: '2030-01-01T18:00', repeat: 'FREQ=DAILY', location: PLACE } })).json()) as { id: string }).id;
    await callWith(env, `/api/condall/tasks/${id}`, { method: 'PUT', cookie: v.cookie, json: { all: true } });
    await env.DB.prepare('UPDATE tasks SET remind_at = ?1, repeat_at = ?1, repeat_start = ?1 WHERE id = ?2').bind(START, id).run();
    await runLapse(env, ms('2026-12-02T05:30:00Z')); // 06:30
    expect((await row(id))!.repeat_at).toBe(START);
    await runLapse(env, ms('2026-12-02T06:30:00Z')); // 07:30
    expect((await row(id))!.repeat_at).toBe('2026-12-02T17:00:00.000Z');
  });

  it('zelf naar later verzet: die tijd telt', async () => {
    const id = await daily({ location: PLACE });
    await env.DB.prepare('UPDATE tasks SET remind_at = ? WHERE id = ?').bind('2026-12-03T17:00:00.000Z', id).run();
    await runLapse(env, ms('2026-12-03T09:00:00Z'));
    expect((await row(id))!.repeat_at).toBe(START);
    await runLapse(env, ms('2026-12-04T09:00:00Z'));
    expect((await row(id))!.repeat_at).toBe('2026-12-04T17:00:00.000Z');
  });

  it('tijd + trigger: vervalt als de trigger deze keer niet afging; niet als hij wel meldde', async () => {
    await req(u, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'samen', name: 'Samen thuis' }] });
    const waiting = await daily();
    const fired = await daily();
    for (const id of [waiting, fired]) await req(u, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['samen'] });
    for (const id of [waiting, fired]) await req(u, `/api/condall/tasks/${id}`, 'PUT', { all: true });
    await env.DB.prepare('INSERT INTO hatrigger_fired (task_id, user_id, fired, rep, fired_by) VALUES (?, ?, ?, ?, ?)')
      .bind(fired, u.id, '2026-12-01T19:00:00.000Z', START, 'samen').run();
    // een onthouden trigger van de vervallen keer gaat weg
    await env.DB.prepare("INSERT INTO user_settings (user_id, key, value) VALUES (?1, 'condall:held', json_object(?2, json_object('by', 'samen', 'name', 'Samen thuis', 'rep', ?3, 'at', ?3))) " +
      "ON CONFLICT(user_id, key) DO UPDATE SET value = json_set(value, '$.\"' || ?2 || '\"', json_object('by', 'samen', 'name', 'Samen thuis', 'rep', ?3, 'at', ?3))")
      .bind(u.id, waiting, START).run();
    await runLapse(env, ms('2026-12-02T09:00:00Z'));
    expect((await row(waiting))!.repeat_at).toBe('2026-12-02T17:00:00.000Z');
    expect((await row(fired))!.repeat_at).toBe(START);
    const held = await env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'condall:held'").bind(u.id).first<{ value: string }>();
    expect(JSON.parse(held?.value ?? '{}')[waiting]).toBeUndefined();
  });
});

describe('een te late plekmelding van de telefoon', () => {
  it('geldt niet voor de nieuwe keer, maar het antwoord is 200 (de app vergeet hem dan)', async () => {
    const u = await createUser({ name: 'Ravi' });
    const id = ((await (await req(u, '/api/tasks', 'POST', { title: 'Planten water', remind_at: '2030-01-01T18:00', repeat: 'FREQ=DAILY', location: PLACE })).json()) as { id: string }).id;
    await req(u, `/api/condall/tasks/${id}`, 'PUT', { all: true });
    // de server liet de keer vervallen: de nieuwe keer ligt in de toekomst
    const res = await req(u, `/api/tasks/${id}`, 'PATCH', { location_notified: true });
    expect(res.status).toBe(200);
    expect(((await res.json()) as { location_notified: boolean; cond_wait?: boolean })).toMatchObject({ location_notified: false, cond_wait: true });
    // samen met een andere wijziging: die gaat gewoon door
    expect((await req(u, `/api/tasks/${id}`, 'PATCH', { location_notified: true, title: 'Planten water geven' })).status).toBe(200);
    expect((await env.DB.prepare('SELECT title, loc_notified FROM tasks WHERE id = ?').bind(id).first())).toEqual({ title: 'Planten water geven', loc_notified: 0 });
    // is de tijd voorbij, dan telt de melding wel
    await env.DB.prepare('UPDATE tasks SET remind_at = ? WHERE id = ?').bind(new Date(Date.now() - 60_000).toISOString(), id).run();
    await req(u, `/api/tasks/${id}`, 'PATCH', { location_notified: true });
    expect((await env.DB.prepare('SELECT loc_notified FROM tasks WHERE id = ?').bind(id).first<{ loc_notified: number }>())!.loc_notified).toBe(1);
  });

  it('"Elke apart" en een taak zonder ritme: zoals altijd', async () => {
    const u = await createUser({ name: 'Mila' });
    const each = ((await (await req(u, '/api/tasks', 'POST', { title: 'A', remind_at: '2030-01-01T18:00', repeat: 'FREQ=DAILY', location: PLACE })).json()) as { id: string }).id;
    const once = ((await (await req(u, '/api/tasks', 'POST', { title: 'B', remind_at: '2030-01-01T18:00', location: PLACE })).json()) as { id: string }).id;
    await req(u, `/api/condall/tasks/${once}`, 'PUT', { all: true });
    for (const id of [each, once]) await req(u, `/api/tasks/${id}`, 'PATCH', { location_notified: true });
    for (const id of [each, once]) expect((await env.DB.prepare('SELECT loc_notified FROM tasks WHERE id = ?').bind(id).first<{ loc_notified: number }>())!.loc_notified).toBe(1);
  });
});

describe('instelling dayReset', () => {
  it('standaard 04:00; een tijd opslaan; ongeldig = 400; 04:00 is weer geen rij', async () => {
    const u = await createUser({ name: 'Ties' });
    const get = async () => ((await (await req(u, '/api/settings')).json()) as { dayReset: string }).dayReset;
    expect(await get()).toBe('04:00');
    expect((await req(u, '/api/settings', 'PATCH', { dayReset: '05:30' })).status).toBe(200);
    expect(await get()).toBe('05:30');
    for (const bad of ['5:30', '24:00', null, 4]) expect((await req(u, '/api/settings', 'PATCH', { dayReset: bad })).status).toBe(400);
    expect(await get()).toBe('05:30');
    await req(u, '/api/settings', 'PATCH', { dayReset: '04:00' });
    expect(await env.DB.prepare("SELECT 1 FROM user_settings WHERE user_id = ? AND key = 'day_reset'").bind(u.id).first()).toBeNull();
    expect((await (await req(u, '/config.js')).text())).toContain('"dayReset":"04:00"');
  });

  it('de cron draait de stap elke 5 minuten', () => {
    const names = (at: string) => cronSteps(env, installPrefsFrom(env), Date.parse(at)).map(([n]) => n);
    expect(names('2031-01-01T10:05:00Z')).toContain('dagwissel');
    expect(names('2031-01-01T10:03:00Z')).not.toContain('dagwissel');
  });
});
