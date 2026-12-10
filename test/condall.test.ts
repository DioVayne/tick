import { env } from 'cloudflare:workers';
import { beforeAll, describe, expect, it } from 'vitest';
import { callWith, createUser } from './helpers';
import { loadInstallPrefs, userSettingStmt } from '../src/prefs';
import { runReminders, type Sender } from '../src/push';
import { runOverdue } from '../src/overdue';
import { combo, MIN_APP, MIN_APP_BOTH, versionAtLeast } from '../src/condall';
import { TEST_FEATURES, testFeature } from '../src/features';

// Voorwaarden combineren, "condall" (src/condall.ts): "Pas als alles klopt" voor tijd + plek en tijd + Home Assistant-trigger.
// Eerst een testfeature, sinds 2026-12-10 (Q-49) voor iedereen: `bare` is een Tick zonder enige testfeature.
type User = Awaited<ReturnType<typeof createUser>>;
const bare = { ...env, TEST_FEATURES: '' };
const req = (u: User, path: string, method = 'GET', json?: unknown) => callWith(env, path, { method, json, cookie: u.cookie });
const minutes = (m: number) => new Date(Date.now() + m * 60_000).toISOString();
const PLACE = { name: 'AH Centrum', lat: 52.09, lng: 5.12, radius: 500 };

async function task(u: User, extra: Record<string, unknown>) {
  return ((await (await req(u, '/api/tasks', 'POST', { title: 'Boodschappen', ...extra })).json()) as { id: string }).id;
}
const setAll = (u: User, id: string, all: boolean) => req(u, `/api/condall/tasks/${id}`, 'PUT', { all });
const listed = async (u: User, id: string) =>
  ((await (await req(u, '/api/tasks')).json()) as { id: string; conditions?: string; trigger_at?: string | null }[]).find((t) => t.id === id)!;
const row = (id: string) => env.DB.prepare('SELECT notified, loc_notified FROM tasks WHERE id = ?').bind(id).first<{ notified: number; loc_notified: number }>();
/** De herinnering laten verlopen (de API weigert een tijd in het verleden niet, maar zo is het duidelijk). */
const due = (id: string) => env.DB.prepare('UPDATE tasks SET remind_at = ?, notified = 0 WHERE id = ?').bind(minutes(-1), id).run();

function fakeSender() {
  const calls: { userId: string; taskId?: string; body: string }[] = [];
  const send: Sender = async (_env, userId, make) => {
    const p = make('nl');
    calls.push({ userId, taskId: p.taskId, body: p.body });
    return { ok: 1, total: 1 };
  };
  return { send, calls };
}

describe('condall: regels', () => {
  it('versies vergelijken', () => {
    expect(versionAtLeast('1.15.7', '1.15.7')).toBe(true);
    expect(versionAtLeast('1.16.0', '1.15.7')).toBe(true);
    expect(versionAtLeast('1.15.6', '1.15.7')).toBe(false);
    expect(versionAtLeast('1.15', '1.15.7')).toBe(false);
    expect(versionAtLeast(null, '1.15.7')).toBe(false);
    expect(versionAtLeast('onzin', '1.15.7')).toBe(false);
  });

  it('tijd + plek, tijd + trigger, en plek + trigger (met of zonder tijd)', () => {
    expect(combo({ remind_at: 'x', loc_lat: 1 }, false)).toBe('place');
    expect(combo({ remind_at: 'x', loc_lat: null }, true)).toBe('ha');
    expect(combo({ remind_at: 'x', loc_lat: 1 }, true)).toBe('both');
    expect(combo({ remind_at: null, loc_lat: 1 }, true)).toBe('both');
    expect(combo({ remind_at: 'x', loc_lat: null }, false)).toBeNull();
    expect(combo({ remind_at: null, loc_lat: 1 }, false)).toBeNull();
    expect(combo({ remind_at: null, loc_lat: null }, true)).toBeNull();
  });
});

describe('condall: API en meldingen', () => {
  let a: User;
  let b: User;
  beforeAll(async () => {
    a = await createUser({ name: 'Ada' });
    b = await createUser({ name: 'Bo' });
  });

  it('is geen testfeature meer: werkt zonder TEST_FEATURES, de naam zet niets aan', async () => {
    expect(TEST_FEATURES).not.toContain('condall');
    expect(testFeature({ TEST_FEATURES: 'condall' }, 'condall')).toBe(false);
    expect((await callWith(bare, '/api/condall', { cookie: a.cookie })).status).toBe(200);
  });

  it('keuze opslaan, alleen bij je eigen hoofdtaak', async () => {
    const id = await task(a, { remind_at: minutes(60), location: PLACE });
    expect((await setAll(a, id, true)).status).toBe(200);
    expect(((await (await req(a, '/api/condall')).json()) as { tasks: string[] }).tasks).toContain(id);
    expect((await setAll(b, id, true)).status).toBe(404);
    expect((await req(a, `/api/condall/tasks/${id}`, 'PUT', { all: 'ja' })).status).toBe(400);
    await setAll(a, id, false);
    expect(((await (await req(a, '/api/condall')).json()) as { tasks: string[] }).tasks).not.toContain(id);
  });

  it('zegt of de telefoon het kan (app-versie)', async () => {
    const app = async () => ((await (await req(a, '/api/condall')).json()) as { app: boolean }).app;
    expect(await app()).toBe(false);
    const key = crypto.randomUUID();
    await env.DB.prepare("INSERT INTO api_keys (id, name, kind, hash, hint, created_at, user_id) VALUES (?, 'Telefoon', 'full', ?, 'x', ?, ?)")
      .bind(key, crypto.randomUUID(), new Date().toISOString(), a.id).run();
    await env.DB.prepare("INSERT INTO devices (key_id, name, notifications, location, app_version, seen_at) VALUES (?, 'Pixel', 1, 'always', '1.15.6', ?)")
      .bind(key, new Date().toISOString()).run();
    expect(await app()).toBe(false);
    await env.DB.prepare('UPDATE devices SET app_version = ? WHERE key_id = ?').bind(MIN_APP, key).run();
    expect(await app()).toBe(true);
    // Plek + trigger vraagt 1.15.8.
    const both = async () => ((await (await req(a, '/api/condall')).json()) as { appBoth: boolean }).appBoth;
    expect(await both()).toBe(false);
    await env.DB.prepare('UPDATE devices SET app_version = ? WHERE key_id = ?').bind(MIN_APP_BOTH, key).run();
    expect(await both()).toBe(true);
    expect(await app()).toBe(true);
  });

  it('GET /api/tasks: conditions "all" alleen bij tijd + plek in de stand alles', async () => {
    const id = await task(a, { remind_at: minutes(60), location: PLACE });
    expect((await listed(a, id)).conditions).toBeUndefined();
    await setAll(a, id, true);
    expect((await listed(a, id)).conditions).toBe('all');
    // Zonder tijd geen combinatie meer: de keuze blijft staan, maar geldt niet.
    await req(a, `/api/tasks/${id}`, 'PATCH', { remind_at: null });
    expect((await listed(a, id)).conditions).toBeUndefined();
    // Weer een tijd: de keuze geldt weer, ook op een Tick zonder testfeatures.
    await req(a, `/api/tasks/${id}`, 'PATCH', { remind_at: minutes(60) });
    expect((await callWith(bare, '/api/tasks', { cookie: a.cookie }).then((r) => r.json()) as { id: string; conditions?: string }[])
      .find((t) => t.id === id)!.conditions).toBe('all');
  });

  it('cron: tijd + plek in de stand alles stuurt geen tijdmelding (de telefoon beslist)', async () => {
    const id = await task(a, { remind_at: minutes(60), location: PLACE });
    await setAll(a, id, true);
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id)).toEqual([]);
    expect((await row(id))!.notified).toBe(1); // de poort is open, niet elke minuut opnieuw
  });

  it('cron: "Elke apart" werkt zoals altijd', async () => {
    const id = await task(a, { remind_at: minutes(60), location: PLACE });
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id).map((c) => c.userId)).toEqual([a.id]);
  });

  it('tijd + plek + trigger, "Elke apart": zoals altijd (tijdmelding, trigger meldt)', async () => {
    await req(a, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'post', name: 'Post bezorgd' }, { id: 'was', name: 'Wasmachine klaar' }] });
    const id = await task(a, { remind_at: minutes(60), location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    const t = await listed(a, id);
    expect(t.conditions).toBeUndefined();
    expect('trigger_at' in t).toBe(false);
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).toContain(id);
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id)).toHaveLength(1);
  });

  it('tijd + plek + trigger, "alles": de server onthoudt de trigger en meldt niets; de telefoon krijgt trigger_at', async () => {
    const id = await task(a, { title: 'Bij iGene', remind_at: minutes(60), location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    await setAll(a, id, true);
    let t = await listed(a, id);
    expect(t.conditions).toBe('all');
    expect(t.trigger_at).toBeNull();
    // Trigger vóór de tijd: onthouden, geen melding.
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).not.toContain(id);
    t = await listed(a, id);
    const first = t.trigger_at;
    expect(typeof first).toBe('string');
    // Nog een keer afgaan: de eerste telt.
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' });
    expect((await listed(a, id)).trigger_at).toBe(first);
    // Op de tijd: geen tijdmelding en geen triggermelding; de trigger blijft onthouden voor de telefoon.
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id)).toEqual([]);
    expect((await row(id))!.notified).toBe(1);
    expect((await listed(a, id)).trigger_at).toBe(first);
    // Na de tijd afgaan: ook niets (de telefoon meldt bij de plek).
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).not.toContain(id);
  });

  it('tijd + plek + trigger, "alles": trigger pas na de tijd wordt ook onthouden', async () => {
    const id = await task(a, { title: 'Bij iGene 2', remind_at: minutes(60), location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    await setAll(a, id, true);
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id)).toEqual([]);
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).not.toContain(id);
    expect(typeof (await listed(a, id)).trigger_at).toBe('string');
  });

  it('plek + trigger zonder tijd, "alles": werkt ook', async () => {
    const id = await task(a, { title: 'Pakketje', location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    await setAll(a, id, true);
    expect((await listed(a, id)).trigger_at).toBeNull();
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).not.toContain(id);
    expect(typeof (await listed(a, id)).trigger_at).toBe('string');
  });

  it('plek + trigger: een trigger van een vorige keer (herhalen) telt niet en wordt overschreven', async () => {
    const id = await task(a, { title: 'Wekelijks', location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    await setAll(a, id, true);
    // Een onthouden trigger van een andere keer (andere rep) dan de huidige (geen herhaling: rep null).
    const old = { by: 'post', name: 'Post bezorgd', rep: '2026-01-01T00:00:00.000Z', at: '2026-01-01T08:00:00.000Z' };
    await env.DB.prepare('UPDATE user_settings SET value = json_set(value, ?, json(?)) WHERE user_id = ? AND key = ?')
      .bind(`$."${id}"`, JSON.stringify(old), a.id, 'condall:held').run();
    if (!(await env.DB.prepare("SELECT 1 FROM user_settings WHERE user_id = ? AND key = 'condall:held'").bind(a.id).first())) {
      await env.DB.prepare("INSERT INTO user_settings (user_id, key, value) VALUES (?, 'condall:held', json_object(?, json(?)))").bind(a.id, id, JSON.stringify(old)).run();
    }
    expect((await listed(a, id)).trigger_at).toBeNull();
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' });
    const at = (await listed(a, id)).trigger_at;
    expect(typeof at).toBe('string');
    expect(at).not.toBe(old.at);
  });

  it('plek + trigger: de keuze wijzigen of de triggers wijzigen vergeet de trigger', async () => {
    const id = await task(a, { title: 'Opnieuw', remind_at: minutes(60), location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    await setAll(a, id, true);
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['post'] });
    expect((await listed(a, id)).trigger_at).toBeNull();
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'post' });
    await setAll(a, id, false);
    expect('trigger_at' in (await listed(a, id))).toBe(false);
  });

  it('tijd + trigger: een trigger vóór de tijd wacht, en meldt op de tijd', async () => {
    const id = await task(a, { title: 'Was ophangen', remind_at: minutes(60) });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['was'] });
    await setAll(a, id, true);
    const fired = (await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'was' })).json()) as { notified: string[] };
    expect(fired.notified).not.toContain(id);
    const state = (await (await req(a, '/api/condall')).json()) as { held: Record<string, { name: string }> };
    expect(state.held[id]?.name).toBe('Wasmachine klaar');
    // Nog een keer afgaan: de eerste telt, nog steeds geen melding.
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'was' })).json()) as { notified: string[] }).notified).not.toContain(id);

    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    const mine = calls.filter((c) => c.taskId === id);
    expect(mine).toHaveLength(1);
    expect(mine[0].body).toContain('Wasmachine klaar'); // de triggermelding, niet een gewone herinnering
    expect((await row(id))!.notified).toBe(1);
    const ha = (await (await req(a, '/api/hatrigger')).json()) as { tasks: Record<string, { fired: string | null; by?: string }> };
    expect(ha.tasks[id]).toMatchObject({ by: 'was' });
    expect(((await (await req(a, '/api/condall')).json()) as { held: Record<string, unknown> }).held[id]).toBeUndefined();
    // Een tweede cron-ronde stuurt niets meer.
    const again = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), again.send);
    expect(again.calls.filter((c) => c.taskId === id)).toEqual([]);
  });

  it('tijd + trigger: zonder trigger vóór de tijd geen melding op de tijd; een trigger daarna meldt meteen', async () => {
    const id = await task(a, { title: 'Was ophangen 2', remind_at: minutes(60) });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['was'] });
    await setAll(a, id, true);
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id)).toEqual([]);
    const fired = (await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'was' })).json()) as { notified: string[] };
    expect(fired.notified).toContain(id);
  });

  // Q-15: "vanaf 9:00 én als Sam en Alex samen zijn". De trigger ging gisteren af, vandaag om 9:00 waren ze niet samen:
  // toch kwam er een melding, omdat Tick de trigger van gisteren onthield. Nu vergeet Tick hem als HA meldt dat het voorbij is.
  it('tijd + trigger (trigger zonder keuze): een clear vóór de tijd vergeet hem; pas als hij weer afgaat een melding', async () => {
    await req(a, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'post', name: 'Post bezorgd' }, { id: 'was', name: 'Wasmachine klaar' }, { id: 'samen', name: 'Sam en Alex samen' }] });
    const id = await task(a, { title: 'Samen boodschappen', remind_at: minutes(60), repeat: 'FREQ=DAILY' });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['samen'] });
    await setAll(a, id, true);
    const held = async () => ((await (await req(a, '/api/condall')).json()) as { held: Record<string, unknown> }).held[id];
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'samen' })).json()) as { notified: string[] }).notified).not.toContain(id);
    expect(await held()).toBeDefined();
    // Weer uit elkaar: Tick vergeet de trigger.
    expect(((await (await req(a, '/api/hatrigger/clear', 'POST', { id: 'samen' })).json()) as { cleared: number }).cleared).toBeGreaterThan(0);
    expect(await held()).toBeUndefined();
    // De tijd is daar, de trigger is niet waar: geen melding (geen herinnering en geen triggermelding).
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    expect(calls.filter((c) => c.taskId === id)).toEqual([]);
    // Pas als ze weer samen zijn: één melding, met de trigger.
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'samen' })).json()) as { notified: string[] }).notified).toContain(id);
  });

  it('tijd + trigger: een trigger die nog waar is, meldt wel op de tijd (ook na een clear van een andere trigger)', async () => {
    const id = await task(a, { title: 'Samen koken', remind_at: minutes(60) });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['samen'] });
    await setAll(a, id, true);
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'samen' });
    await req(a, '/api/hatrigger/clear', 'POST', { id: 'post' });
    expect(((await (await req(a, '/api/condall')).json()) as { held: Record<string, unknown> }).held[id]).toBeDefined();
    await due(id);
    const { send, calls } = fakeSender();
    await runReminders(env, await loadInstallPrefs(env), send);
    const mine = calls.filter((c) => c.taskId === id);
    expect(mine).toHaveLength(1);
    expect(mine[0].body).toContain('Sam en Alex samen');
  });

  it('plek + trigger: een clear zet trigger_at terug op null (de telefoon wacht weer)', async () => {
    const id = await task(a, { title: 'Samen naar AH', remind_at: minutes(60), location: PLACE });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['samen'] });
    await setAll(a, id, true);
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'samen' });
    expect(typeof (await listed(a, id)).trigger_at).toBe('string');
    await req(a, '/api/hatrigger/clear', 'POST', { id: 'samen' });
    expect((await listed(a, id)).trigger_at).toBeNull();
  });

  it('clear: alleen mijn trigger, ook bij wie hem gedeeld kreeg; niet de trigger van een ander met dezelfde id', async () => {
    const mine = await task(a, { title: 'Wacht op samen', remind_at: minutes(60) });
    await req(a, `/api/hatrigger/tasks/${mine}`, 'PUT', { ids: ['samen'] });
    await setAll(a, mine, true);
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'samen' });
    // Bij b: een wachtende trigger van a (gedeeld) en een eigen trigger met dezelfde id.
    const fromA = { by: `${a.id}.samen`, name: 'Sam en Alex samen', rep: null, at: new Date().toISOString() };
    const own = { by: 'samen', name: 'Eigen trigger', rep: null, at: new Date().toISOString() };
    await env.DB.prepare("INSERT INTO user_settings (user_id, key, value) VALUES (?, 'condall:held', json_object('t-gedeeld', json(?), 't-eigen', json(?)))")
      .bind(b.id, JSON.stringify(fromA), JSON.stringify(own)).run();
    expect(((await (await req(a, '/api/hatrigger/clear', 'POST', { id: 'samen' })).json()) as { cleared: number }).cleared).toBe(2); // a en b
    const bHeld = JSON.parse((await env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'condall:held'").bind(b.id).first<{ value: string }>())!.value);
    expect(Object.keys(bHeld)).toEqual(['t-eigen']);
    expect(((await (await req(a, '/api/condall')).json()) as { held: Record<string, unknown> }).held[mine]).toBeUndefined();
    // Een ongeldige id: 400; b's eigen trigger "samen" voorbij: zijn eigen onthouden trigger gaat ook weg (zonder testfeatures).
    expect((await req(a, '/api/hatrigger/clear', 'POST', { id: '' })).status).toBe(400);
    expect(((await (await callWith(bare, '/api/hatrigger/clear', { method: 'POST', json: { id: 'samen' }, cookie: b.cookie })).json()) as { cleared: number }).cleared).toBe(1);
    const bAfter = JSON.parse((await env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'condall:held'").bind(b.id).first<{ value: string }>())!.value);
    expect(Object.keys(bAfter)).toEqual([]);
  });

  // Q-15, de keuze per trigger in Home Assistant (integratie 0.3.0): "zolang het zo is" of "als het gebeurd is".
  describe('zolang het zo is / als het gebeurd is', () => {
    const list = (thuis: Record<string, unknown> = {}) => req(a, '/api/hatrigger/triggers', 'PUT', { triggers: [
      { id: 'post', name: 'Post bezorgd' }, { id: 'was', name: 'Wasmachine klaar' }, { id: 'samen', name: 'Sam en Alex samen' },
      { id: 'thuis', name: 'Sam en Alex thuis', entity: 'binary_sensor.samen_thuis', counts: 'while', ...thuis },
      { id: 'pakket', name: 'Pakket bezorgd', entity: 'binary_sensor.pakket', counts: 'once' },
    ] });
    const ha = async () => ((await (await req(a, '/api/hatrigger')).json()) as { triggers: { id: string; counts?: string; on?: boolean | null; since?: string | null }[] }).triggers;
    const thuis = async () => (await ha()).find((t) => t.id === 'thuis')!;
    const cron = async (id: string) => {
      const { send, calls } = fakeSender();
      await runReminders(env, await loadInstallPrefs(env), send);
      return calls.filter((c) => c.taskId === id);
    };
    const timeAndTrigger = async (title: string, trigger: string) => {
      const id = await task(a, { title, remind_at: minutes(60) });
      await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: [trigger] });
      await setAll(a, id, true);
      return id;
    };

    it('HA geeft de keuze en de stand door; aan blijft aan met dezelfde "sinds"', async () => {
      await list({ on: false });
      expect(await thuis()).toMatchObject({ counts: 'while', on: false, since: null });
      expect((await ha()).find((t) => t.id === 'pakket')).toMatchObject({ counts: 'once' });
      await list({ on: true });
      const since = (await thuis()).since;
      expect(typeof since).toBe('string');
      await list({ on: true });
      expect((await thuis()).since).toBe(since);
      await list({ on: null }); // onbekend (HA start nog): de oude stand blijft
      expect(await thuis()).toMatchObject({ on: true, since });
      await req(a, '/api/hatrigger/clear', 'POST', { id: 'thuis' });
      expect(await thuis()).toMatchObject({ on: false, since: null });
      await req(a, '/api/hatrigger/fire', 'POST', { id: 'thuis' });
      expect((await thuis()).on).toBe(true);
      await req(a, '/api/hatrigger/clear', 'POST', { id: 'thuis' });
    });

    it('zolang: ging af, weer uit vóór de tijd → geen melding op de tijd; weer aan → melding', async () => {
      const id = await timeAndTrigger('Samen thuis 1', 'thuis');
      await req(a, '/api/hatrigger/fire', 'POST', { id: 'thuis' });
      await req(a, '/api/hatrigger/clear', 'POST', { id: 'thuis' });
      await due(id);
      expect(await cron(id)).toEqual([]);
      expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'thuis' })).json()) as { notified: string[] }).notified).toContain(id);
      await req(a, '/api/hatrigger/clear', 'POST', { id: 'thuis' });
    });

    it('zolang: stond al aan (ook vóór deze keer van de taak) → melding op de tijd, met de trigger', async () => {
      const id = await timeAndTrigger('Samen thuis 2', 'thuis');
      await list({ on: true }); // HA meldt bij het opstarten dat het nu zo is, zonder dat de trigger afgaat
      const st = (await (await req(a, '/api/condall')).json()) as { held: Record<string, { now: boolean; name: string }> };
      expect(st.held[id]).toMatchObject({ now: true, name: 'Sam en Alex thuis' });
      await due(id);
      const mine = await cron(id);
      expect(mine).toHaveLength(1);
      expect(mine[0].body).toContain('Sam en Alex thuis');
      expect(await cron(id)).toEqual([]); // één keer
      await req(a, '/api/hatrigger/clear', 'POST', { id: 'thuis' });
    });

    it('als het gebeurd is: blijft tellen, ook na een clear → melding op de tijd', async () => {
      const id = await timeAndTrigger('Pakket ophalen', 'pakket');
      await req(a, '/api/hatrigger/fire', 'POST', { id: 'pakket' });
      expect(((await (await req(a, '/api/hatrigger/clear', 'POST', { id: 'pakket' })).json()) as { cleared: number }).cleared).toBe(0);
      const st = (await (await req(a, '/api/condall')).json()) as { held: Record<string, { now: boolean }> };
      expect(st.held[id]).toMatchObject({ now: false });
      await due(id);
      const mine = await cron(id);
      expect(mine).toHaveLength(1);
      expect(mine[0].body).toContain('Pakket bezorgd');
    });

    it('plek + zolang-trigger: trigger_at zolang hij aan staat, null als hij uit is', async () => {
      const id = await task(a, { title: 'Samen naar AH 2', remind_at: minutes(60), location: PLACE });
      await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['thuis'] });
      await setAll(a, id, true);
      expect((await listed(a, id)).trigger_at).toBeNull();
      await list({ on: true });
      expect((await listed(a, id)).trigger_at).toBe((await thuis()).since);
      await req(a, '/api/hatrigger/clear', 'POST', { id: 'thuis' });
      expect((await listed(a, id)).trigger_at).toBeNull();
    });
  });

  it('de keuze wijzigen zet alles weer klaar en vergeet een wachtende trigger', async () => {
    const id = await task(a, { title: 'Was ophangen 3', remind_at: minutes(60) });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['was'] });
    await setAll(a, id, true);
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'was' });
    await setAll(a, id, false);
    expect(((await (await req(a, '/api/condall')).json()) as { held: Record<string, unknown> }).held[id]).toBeUndefined();
    // "Elke apart": de trigger meldt meteen, ook vóór de tijd.
    expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'was' })).json()) as { notified: string[] }).notified).toContain(id);
    // Een plek die al gemeld was, is na een wijziging weer meldbaar.
    const p = await task(a, { remind_at: minutes(60), location: PLACE });
    await req(a, `/api/tasks/${p}`, 'PATCH', { location_notified: true });
    await setAll(a, p, true);
    expect((await row(p))!.loc_notified).toBe(0);
  });

  // Q-48: de tijd is voorbij maar de plek of trigger nog niet: niet te laat, de taak wacht (cond_wait).
  describe('Q-48: wacht nog op de rest', () => {
    type Listed = { id: string; cond_wait?: boolean };
    const waits = async (u: User, id: string) => ((await (await req(u, '/api/tasks')).json()) as Listed[]).find((t) => t.id === id)!.cond_wait;

    it('tijd + plek: cond_wait tot de telefoon meldde; ook in het antwoord op een wijziging; niet bij "Elke apart"', async () => {
      const id = await task(a, { title: 'Pakket ophalen', remind_at: minutes(-30), location: PLACE });
      expect(await waits(a, id)).toBeUndefined(); // "Elke apart"
      await setAll(a, id, true);
      expect(await waits(a, id)).toBe(true);
      const patched = (await (await req(a, `/api/tasks/${id}`, 'PATCH', { title: 'Pakket ophalen bij DHL' })).json()) as Listed;
      expect(patched.cond_wait).toBe(true);
      expect(((await callWith(bare, '/api/tasks', { cookie: a.cookie }).then((r) => r.json())) as Listed[]).find((t) => t.id === id)!.cond_wait).toBe(true);
      await req(a, `/api/tasks/${id}`, 'PATCH', { location_notified: true });
      expect(await waits(a, id)).toBeUndefined();
    });

    it('tijd + trigger: cond_wait tot de trigger meldde', async () => {
      const id = await task(a, { title: 'Was ophangen Q-48', remind_at: minutes(60) });
      await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['was'] });
      await setAll(a, id, true);
      await due(id);
      expect(await waits(a, id)).toBe(true);
      expect(((await (await req(a, '/api/hatrigger/fire', 'POST', { id: 'was' })).json()) as { notified: string[] }).notified).toContain(id);
      expect(await waits(a, id)).toBeUndefined();
    });

    it('ochtendronde "Verlopen": een wachtende taak krijgt geen melding, een gewone wel', async () => {
      const u = await createUser({ name: 'Cas' });
      const days = (d: number) => minutes(-d * 24 * 60);
      const wait = await task(u, { title: 'Lampje kopen', remind_at: days(2), location: PLACE });
      await setAll(u, wait, true);
      const plain = await task(u, { title: 'Rekening betalen', remind_at: days(2) });
      await env.DB.batch([userSettingStmt(env.DB, u.id, 'overdue_time', '00:00'), userSettingStmt(env.DB, u.id, 'overdue_next', '')]);
      const { send, calls } = fakeSender();
      await runOverdue(env, await loadInstallPrefs(env), send);
      const mine = calls.filter((c) => c.userId === u.id).map((c) => c.taskId);
      expect(mine).toContain(plain);
      expect(mine).not.toContain(wait);
    });
  });
});

// Q-17: drie fouten in tijd + trigger ("Pas als alles klopt"), gevonden in een review (Q-16).
describe('condall: tijd + trigger na de melding, delen en een mislukte push (Q-17)', () => {
  let sam: User;
  let alex: User;
  const TRIGGERS = [
    { id: 'post', name: 'Post bezorgd', counts: 'once' },
    { id: 'thuis', name: 'Sam thuis', counts: 'while', on: false },
  ];
  beforeAll(async () => {
    sam = await createUser({ name: 'Sam' });
    alex = await createUser({ name: 'Alex' });
    await req(sam, '/api/hatrigger/triggers', 'PUT', { triggers: TRIGGERS });
  });
  const setThuis = (on: boolean) => req(sam, '/api/hatrigger/triggers', 'PUT', { triggers: TRIGGERS.map((t) => (t.id === 'thuis' ? { ...t, on } : t)) });
  const timeAndTrigger = async (u: User, title: string, trigger: string) => {
    const id = await task(u, { title, description: 'Even doen', remind_at: minutes(60) });
    await req(u, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: [trigger] });
    await setAll(u, id, true);
    return id;
  };
  const cron = async (id: string, send = fakeSender()) => {
    await runReminders(env, await loadInstallPrefs(env), send.send);
    return send.calls.filter((c) => c.taskId === id);
  };
  /** De nieuwe tijd van snoozen/morgen/wijzigen is aangebroken (remind_at in het verleden, notified blijft zoals het is). */
  const reached = (id: string) => env.DB.prepare('UPDATE tasks SET remind_at = ? WHERE id = ?').bind(minutes(-1), id).run();
  const heldOf = async (u: User, id: string) => ((await (await req(u, '/api/condall')).json()) as { held: Record<string, { now: boolean }> }).held[id];

  describe('1. snoozen, morgen of een andere tijd na de melding: gewoon weer een herinnering', () => {
    it('"als het gebeurd is", trigger vóór de tijd: na snoozen een herinnering op de nieuwe tijd', async () => {
      const id = await timeAndTrigger(sam, 'Post uitzoeken', 'post');
      await req(sam, '/api/hatrigger/fire', 'POST', { id: 'post' });
      await due(id);
      expect(await cron(id)).toHaveLength(1);
      expect((await req(sam, `/api/tasks/${id}/snooze`, 'POST', { minutes: 60 })).status).toBe(200);
      expect(await cron(id)).toEqual([]); // nog niet zover
      await reached(id);
      const again = await cron(id);
      expect(again).toHaveLength(1);
      expect(again[0].body).toBe('Even doen'); // een gewone herinnering
      expect((await row(id))!.notified).toBe(1);
      expect(await cron(id)).toEqual([]);
    });

    it('"zolang het zo is", nog aan: na "Morgen" een herinnering (de claim mislukte eerst)', async () => {
      await setThuis(true);
      const id = await timeAndTrigger(sam, 'Samen eten', 'thuis');
      await due(id);
      expect(await cron(id)).toHaveLength(1);
      expect((await req(sam, `/api/tasks/${id}/tomorrow`, 'POST')).status).toBe(200);
      await reached(id);
      expect(await cron(id)).toHaveLength(1);
      await setThuis(false);
    });

    it('trigger ná de tijd meldde: een andere tijd kiezen geeft op die tijd een herinnering', async () => {
      const id = await timeAndTrigger(sam, 'Post later', 'post');
      await due(id);
      expect(await cron(id)).toEqual([]);
      expect(((await (await req(sam, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).toContain(id);
      expect((await req(sam, `/api/tasks/${id}`, 'PATCH', { remind_at: minutes(30) })).status).toBe(200);
      await reached(id);
      expect(await cron(id)).toHaveLength(1);
    });

    it('nog niet gemeld: een andere tijd blijft een poort (geen melding zonder trigger)', async () => {
      const id = await timeAndTrigger(sam, 'Post nog niet', 'post');
      await req(sam, `/api/tasks/${id}`, 'PATCH', { remind_at: minutes(30) });
      await reached(id);
      expect(await cron(id)).toEqual([]);
    });
  });

  describe('2. een gedeelde "zolang"-trigger telt alleen zolang hij gedeeld is en HA leeft', () => {
    let shared: string;
    beforeAll(async () => {
      const t = await task(sam, { title: 'Samen' });
      await env.DB.prepare("INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, created_at) VALUES (?, ?, ?, ?, 'shared', 'accepted', ?)")
        .bind(crypto.randomUUID(), t, sam.id, alex.id, new Date().toISOString()).run();
      shared = `${sam.id}.thuis`;
    });
    const share = (on: boolean) => req(sam, '/api/hatrigger/share', 'PUT', { per: { thuis: on ? [alex.id] : [] } });

    it('gedeeld en aan: telt; niet meer gedeeld: telt niet, ook niet in de cron', async () => {
      expect((await share(true)).status).toBe(200);
      await setThuis(true);
      const id = await timeAndTrigger(alex, 'Sam helpen', shared);
      expect(await heldOf(alex, id)).toMatchObject({ now: true });
      await share(false);
      expect(await heldOf(alex, id)).toBeUndefined();
      await due(id);
      expect(await cron(id)).toEqual([]);
      await setThuis(false);
    });

    it('geblokkeerd: telt niet', async () => {
      await share(true);
      await setThuis(true);
      const id = await timeAndTrigger(alex, 'Sam bellen', shared);
      expect(await heldOf(alex, id)).toMatchObject({ now: true });
      await env.DB.prepare('INSERT INTO blocks (user_id, blocked_id, created_at) VALUES (?, ?, ?)').bind(alex.id, sam.id, new Date().toISOString()).run();
      expect(await heldOf(alex, id)).toBeUndefined();
      await due(id);
      expect(await cron(id)).toEqual([]);
      await env.DB.prepare('DELETE FROM blocks WHERE user_id = ? AND blocked_id = ?').bind(alex.id, sam.id).run();
      await setThuis(false);
    });

    it('HA van Sam al weken stil: telt niet, ook niet bij Sam zelf', async () => {
      await share(true);
      await setThuis(true);
      const forAlex = await timeAndTrigger(alex, 'Sam vragen', shared);
      const forSam = await timeAndTrigger(sam, 'Zelf thuis', 'thuis');
      expect(await heldOf(alex, forAlex)).toMatchObject({ now: true });
      expect(await heldOf(sam, forSam)).toMatchObject({ now: true });
      const old = JSON.stringify(new Date(Date.now() - 30 * 86_400_000).toISOString());
      await env.DB.prepare("INSERT INTO user_settings (user_id, key, value) VALUES (?, 'hatrigger:seen', ?) ON CONFLICT(user_id, key) DO UPDATE SET value = excluded.value").bind(sam.id, old).run();
      expect(await heldOf(alex, forAlex)).toBeUndefined();
      expect(await heldOf(sam, forSam)).toBeUndefined();
      await due(forAlex);
      await due(forSam);
      expect(await cron(forAlex)).toEqual([]);
      expect(await cron(forSam)).toEqual([]);
      await env.DB.prepare("DELETE FROM user_settings WHERE user_id = ? AND key = 'hatrigger:seen'").bind(sam.id).run();
      await setThuis(false);
      await share(false);
    });
  });

  describe('3. kwam de melding nergens aan, dan probeert de cron het opnieuw', () => {
    const failing = () => {
      const calls: { userId: string; taskId?: string; body: string }[] = [];
      const send: Sender = async (_env, userId, make) => {
        const p = make('nl');
        calls.push({ userId, taskId: p.taskId, body: p.body });
        return { ok: 0, total: 1 };
      };
      return { send, calls };
    };

    it('mislukt: niet gemeld, de trigger blijft onthouden; de volgende ronde meldt alsnog', async () => {
      const id = await timeAndTrigger(sam, 'Post wegbrengen', 'post');
      await req(sam, '/api/hatrigger/fire', 'POST', { id: 'post' });
      await due(id);
      expect(await cron(id, failing())).toHaveLength(1);
      expect((await row(id))!.notified).toBe(0);
      expect(await heldOf(sam, id)).toBeDefined();
      const again = await cron(id);
      expect(again).toHaveLength(1);
      expect(again[0].body).toContain('Post bezorgd');
      expect((await row(id))!.notified).toBe(1);
    });

    it('na 15 minuten nog steeds mislukt: opgeven (niet eindeloos), en een trigger daarna meldt weer', async () => {
      const id = await timeAndTrigger(sam, 'Post laat', 'post');
      await req(sam, '/api/hatrigger/fire', 'POST', { id: 'post' });
      await env.DB.prepare('UPDATE tasks SET remind_at = ?, notified = 0 WHERE id = ?').bind(minutes(-20), id).run();
      expect(await cron(id, failing())).toHaveLength(1);
      expect((await row(id))!.notified).toBe(1);
      expect(await cron(id, failing())).toEqual([]);
      expect(((await (await req(sam, '/api/hatrigger/fire', 'POST', { id: 'post' })).json()) as { notified: string[] }).notified).toContain(id);
    });
  });
});
