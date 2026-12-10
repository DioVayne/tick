import { env } from 'cloudflare:workers';
import { beforeAll, describe, expect, it } from 'vitest';
import { callWith, createUser } from './helpers';
import { STALE_DAYS } from '../src/hatrigger';

// Q-51: `ha_wait: true` in GET /api/tasks (en na een wijziging) bij een hoofdtaak die op een Home Assistant-trigger
// wacht, voor het bliksempje in de rij (public/render.js) en de widget (RowMeta.java).
type User = Awaited<ReturnType<typeof createUser>>;
type Task = { id: string; ha_wait?: boolean };

const req = (u: User, path: string, method = 'GET', json?: unknown) => callWith(env, path, { method, json, cookie: u.cookie });
const task = async (u: User, title: string, extra: Record<string, unknown> = {}) =>
  ((await (await req(u, '/api/tasks', 'POST', { title, ...extra })).json()) as { id: string }).id;
const open = async (u: User) => (await (await req(u, '/api/tasks')).json()) as Task[];
const waits = async (u: User, id: string) => (await open(u)).find((t) => t.id === id)?.ha_wait === true;

describe('ha_wait: icoontje voor een taak die op een trigger wacht', () => {
  let a: User;
  beforeAll(async () => {
    a = await createUser({ name: 'Ada' });
    await req(a, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'sam_thuis', name: 'Sam komt thuis' }, { id: 'licht', name: 'Licht aan' }] });
  });

  it('alleen met een gekozen trigger; weg na de melding, terug na Opnieuw melden', async () => {
    const id = await task(a, 'Vraag naar huiswerk');
    const plain = await task(a, 'Zonder trigger');
    expect(await waits(a, id)).toBe(false);
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['sam_thuis'] });
    expect(await waits(a, id)).toBe(true);
    expect(await waits(a, plain)).toBe(false);
    // Ook in het antwoord op een wijziging.
    const patched = await (await req(a, `/api/tasks/${id}`, 'PATCH', { title: 'Vraag naar het huiswerk' })).json() as Task;
    expect(patched.ha_wait).toBe(true);

    await req(a, '/api/hatrigger/fire', 'POST', { id: 'sam_thuis' });
    expect(await waits(a, id)).toBe(false);
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['sam_thuis'] });
    expect(await waits(a, id)).toBe(true);
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: [] });
    expect(await waits(a, id)).toBe(false);
  });

  it('een trigger die niet meer in het lijstje staat, telt niet; komt hij terug, dan wel', async () => {
    const id = await task(a, 'Ventilator');
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['licht'] });
    await req(a, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'sam_thuis', name: 'Sam komt thuis' }] });
    expect(await waits(a, id)).toBe(false);
    await req(a, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'sam_thuis', name: 'Sam komt thuis' }, { id: 'licht', name: 'Licht aan' }] });
    expect(await waits(a, id)).toBe(true);
  });

  it('een herhalende taak die doorschoof, wacht weer', async () => {
    const at = new Date(Date.now() + 3600_000).toISOString();
    const id = await task(a, 'Planten water', { remind_at: at, repeat: 'FREQ=DAILY' });
    await req(a, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['sam_thuis'] });
    await req(a, '/api/hatrigger/fire', 'POST', { id: 'sam_thuis' });
    expect(await waits(a, id)).toBe(false);
    await req(a, `/api/tasks/${id}`, 'PATCH', { done: true }); // schuift door naar morgen
    expect(await waits(a, id)).toBe(true);
  });

  it('wie de taak gedeeld kreeg, ziet het ook; een gedeelde trigger telt zolang hij gedeeld is', async () => {
    const dio = await createUser({ name: 'Dio' });
    const alex = await createUser({ name: 'Alex' });
    await req(dio, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'sam_thuis', name: 'Sam komt thuis' }] });
    const samen = await task(dio, 'Boodschappen');
    await env.DB.prepare("INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, created_at) VALUES (?, ?, ?, ?, 'shared', 'accepted', ?)")
      .bind(crypto.randomUUID(), samen, dio.id, alex.id, new Date().toISOString()).run();
    await req(dio, `/api/hatrigger/tasks/${samen}`, 'PUT', { ids: ['sam_thuis'] });
    expect(await waits(dio, samen)).toBe(true);
    expect(await waits(alex, samen)).toBe(true);

    // Alex kiest Dio's gedeelde trigger bij een eigen taak.
    await req(dio, '/api/hatrigger/share', 'PUT', { per: { sam_thuis: [alex.id] } });
    const eigen = await task(alex, 'Vraag naar huiswerk');
    await req(alex, `/api/hatrigger/tasks/${eigen}`, 'PUT', { ids: [`${dio.id}.sam_thuis`] });
    expect(await waits(alex, eigen)).toBe(true);
    await req(dio, '/api/hatrigger/share', 'PUT', { per: { sam_thuis: [] } });
    expect(await waits(alex, eigen)).toBe(false);
  });
});

describe('ha_wait: HA stil', () => {
  it('na STALE_DAYS zonder teken van leven geen icoontje meer', async () => {
    const u = await createUser({ name: 'Bo' });
    await req(u, '/api/hatrigger/triggers', 'PUT', { triggers: [{ id: 'deur', name: 'Deur open' }] });
    const id = await task(u, 'Post pakken');
    await req(u, `/api/hatrigger/tasks/${id}`, 'PUT', { ids: ['deur'] });
    expect(await waits(u, id)).toBe(true);
    const old = new Date(Date.now() - (STALE_DAYS + 1) * 86_400_000).toISOString();
    await env.DB.prepare("INSERT INTO user_settings (user_id, key, value) VALUES (?, 'hatrigger:seen', ?) ON CONFLICT(user_id, key) DO UPDATE SET value = excluded.value")
      .bind(u.id, JSON.stringify(old)).run();
    expect(await waits(u, id)).toBe(false);
  });
});
