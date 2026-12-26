import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { STALE_DAYS } from '../src/hatrigger';
import { hashKey } from '../src/keys';
import { ADMIN_ID, INBOX, TOKEN, call, callAs, createUser, json, randomIp, session } from './helpers';

// Q-95: de instellingen van het account in de native app. De sleutel van de app zelf (soort `app`, src/pair.ts) mag
// de routes gebruiken waar de app een eigen scherm voor heeft (`sessionOrApp` in src/guards.ts); elke andere sleutel
// krijgt dezelfde 403 als altijd, en wat voor de hele Tick geldt blijft dicht.

type Body = Record<string, unknown>;

const bearer = (key: string) => `Bearer ${key}`;

/** Logt in zoals de native app: een koppelcode voor een app-sleutel, ingewisseld met `kind: "app"`. */
async function appKey(cookie: string, name = 'Pixel (Tick Next)'): Promise<{ key: string; id: string }> {
  const { code } = await json<{ code: string }>(await callAs(cookie, '/api/pair', { method: 'POST', json: { app: true } }));
  const res = await call('/api/pair/redeem', { method: 'POST', auth: null, json: { code, name, kind: 'app' }, headers: { 'cf-connecting-ip': randomIp() } });
  expect(res.status).toBe(201);
  const out = await json<{ key: string; kind: string }>(res);
  expect(out.kind).toBe('app');
  const row = await env.DB.prepare('SELECT id FROM api_keys WHERE hash = ?').bind(await hashKey(out.key)).first<{ id: string }>();
  return { key: out.key, id: row!.id };
}

/** Een sleutel uit het sleutelscherm: een gewone volledige sleutel of een inbox-sleutel. */
async function madeKey(cookie: string, kind: 'full' | 'inbox'): Promise<{ key: string; id: string }> {
  const res = await callAs(cookie, '/api/keys', { method: 'POST', json: { name: `Sleutel ${kind}`, kind } });
  expect(res.status).toBe(201);
  return json<{ key: string; id: string }>(res);
}

/** De routes die de app-sleutel nu mag gebruiken. */
const OPENED: [string, string, Body | undefined][] = [
  ['GET', '/api/settings', undefined],
  ['PATCH', '/api/settings', { weekStart: 'sun' }],
  ['GET', '/api/devices', undefined],
  ['PUT', '/api/calendar/free', { title: 'Overleg', free: true }],
];
// Ook open: `GET /api/background` (alleen lezen, Q-105). Die geeft een foto en geen JSON, zie test/background.test.ts.

const send = (auth: string, [method, path, body]: [string, string, Body | undefined]) =>
  call(path, { method, auth, ...(body === undefined ? {} : { json: body }) });

/** De 403 die een sleutel altijd al kreeg op een route die alleen voor een sessie is (hier: het sleutelscherm). */
const refusal = async (auth: string) => {
  const res = await call('/api/keys', { auth });
  expect(res.status).toBe(403);
  return json(res);
};

describe('de app-sleutel en de instellingen van het account', () => {
  it.each(OPENED)('%s %s: de app-sleutel mag het', async (method, path, body) => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const res = await send(bearer(app.key), [method, path, body]);
    expect(res.status).toBe(200);
  });

  it.each(OPENED)('%s %s: een gewone sleutel, een inbox-sleutel en de sleutels uit de secrets krijgen dezelfde 403 als altijd', async (method, path, body) => {
    const u = await createUser();
    const full = await madeKey(u.cookie, 'full');
    const inbox = await madeKey(u.cookie, 'inbox');
    for (const auth of [bearer(full.key), bearer(inbox.key), bearer(TOKEN), INBOX]) {
      const res = await send(auth, [method, path, body]);
      expect(res.status).toBe(403);
      const said = await json(res);
      expect(said).toMatchObject({ key: 'err.forbidden' });
      expect(said).toEqual(await refusal(auth));
    }
    // Er is niets gewijzigd: niet bij dit lid en niet bij de beheerder (de sleutels uit de secrets zijn van hem).
    for (const id of [u.id, ADMIN_ID]) {
      expect(await env.DB.prepare("SELECT COUNT(*) AS n FROM user_settings WHERE user_id = ? AND key = 'week_start'").bind(id).first('n')).toBe(0);
      expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM calendar_free_titles WHERE user_id = ?').bind(id).first('n')).toBe(0);
    }
  });

  it.each(OPENED)('%s %s: een sessie werkt zoals altijd, en zonder inlog is het 401', async (method, path, body) => {
    const u = await createUser();
    const res = await callAs(u.cookie, path, { method, ...(body === undefined ? {} : { json: body }) });
    expect(res.status).toBe(200);
    expect((await call(path, { method, auth: null, ...(body === undefined ? {} : { json: body }) })).status).toBe(401);
    expect((await call(path, { method, auth: 'Bearer tick_bestaat-niet', ...(body === undefined ? {} : { json: body }) })).status).toBe(401);
  });

  it('GET /api/config zegt dat deze Tick het kan', async () => {
    expect(await json(await call('/api/config'))).toMatchObject({ appSettings: true });
  });

  it('een ingetrokken app-sleutel mag niets meer', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    expect((await call('/api/settings', { auth: bearer(app.key) })).status).toBe(200);
    expect((await callAs(u.cookie, `/api/keys/${app.id}`, { method: 'DELETE' })).status).toBe(200);
    for (const route of OPENED) expect((await send(bearer(app.key), route)).status).toBe(401);
  });
});

describe('PATCH /api/settings met de app-sleutel', () => {
  it('bewaart elke instelling van het eigen account, en GET geeft hem terug', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const auth = bearer(app.key);
    const patch = (body: Body) => call('/api/settings', { method: 'PATCH', auth, json: body });
    const fields: Body = {
      timeZone: 'America/New_York', reminderTime: '07:30', overdueTime: '08:45', dayReset: '05:00', weekStart: 'sun',
      driveMode: false, tickmanager: false, reviewNewDays: 21, reviewSeenDays: 45, celebration: 'off', newsSeen: '2026-12-01',
    };
    for (const [field, value] of Object.entries(fields)) {
      const res = await patch({ [field]: value });
      expect(res.status, field).toBe(200);
      expect(await json(res)).toMatchObject({ [field]: value });
    }
    // De sessie ziet hetzelfde: het is één account.
    expect(await json(await callAs(u.cookie, '/api/settings'))).toMatchObject(fields);
    expect(await json(await call('/api/settings', { auth }))).toMatchObject(fields);
    // De verlopen-melding uit: null.
    expect(await json(await patch({ overdueTime: null }))).toMatchObject({ overdueTime: null });
    expect(await env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'overdue_time'").bind(u.id).first('value')).toBe('off');
  });

  it('weigert onzin met dezelfde 400 als voor een sessie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    for (const body of [{ timeZone: 'Mars/Olympus' }, { reminderTime: '25:00' }, { overdueTime: '9:00' }, { dayReset: 'vier uur' }, { weekStart: 'tue' }, { reviewNewDays: 0 }]) {
      const withKey = await call('/api/settings', { method: 'PATCH', auth: bearer(app.key), json: body });
      const withSession = await callAs(u.cookie, '/api/settings', { method: 'PATCH', json: body });
      expect(withKey.status).toBe(400);
      expect(await json(withKey)).toEqual(await json(withSession));
    }
    expect((await call('/api/settings', { method: 'PATCH', auth: bearer(app.key), body: 'geen json' })).status).toBe(400);
  });

  it('een andere tijdzone zet de open taken om, net als met een sessie', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const auth = bearer(app.key);
    const made = await json<{ id: string }>(await call('/api/tasks', { method: 'POST', auth, json: { title: 'Bellen', remind_at: '2031-01-15T08:00:00.000Z' } }));
    // 09:00 in Amsterdam wordt 09:00 in New York.
    expect((await call('/api/settings', { method: 'PATCH', auth, json: { timeZone: 'America/New_York' } })).status).toBe(200);
    expect(await env.DB.prepare('SELECT remind_at FROM tasks WHERE id = ?').bind(made.id).first('remind_at')).toBe('2031-01-15T14:00:00.000Z');
    expect(await (await call('/config.js', { auth })).text()).toContain('"timeZone":"America/New_York"');
  });

  it('de standaardtaal van de hele Tick blijft dicht, ook met de app-sleutel van de beheerder', async () => {
    const admin = await session();
    const app = await appKey(admin);
    const before = (await json<{ defaultLocale: string }>(await callAs(admin, '/api/settings'))).defaultLocale;
    const res = await call('/api/settings', { method: 'PATCH', auth: bearer(app.key), json: { defaultLocale: before === 'nl' ? 'en' : 'nl' } });
    expect(res.status).toBe(403);
    expect(await json(res)).toMatchObject({ key: 'err.forbidden' });
    // Ook samen met iets dat wel mag: alles of niets.
    const both = await call('/api/settings', { method: 'PATCH', auth: bearer(app.key), json: { weekStart: 'sun', defaultLocale: 'nl' } });
    expect(both.status).toBe(403);
    expect(await json(await callAs(admin, '/api/settings'))).toMatchObject({ defaultLocale: before, weekStart: 'mon' });
    // Een lid krijgt wat een lid altijd kreeg.
    const u = await createUser();
    const member = await appKey(u.cookie);
    const refused = await call('/api/settings', { method: 'PATCH', auth: bearer(member.key), json: { defaultLocale: 'nl' } });
    expect(refused.status).toBe(403);
    expect(await json(refused)).toMatchObject({ key: 'err.admin_only' });
    await callAs(admin, `/api/keys/${app.id}`, { method: 'DELETE' });
  });

  it('de webhook is niet te wijzigen en niet te lezen met een sleutel', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const auth = bearer(app.key);
    expect((await callAs(u.cookie, '/api/settings', { method: 'PATCH', json: { fallbackWebhook: 'https://hooks.example.test/mijn' } })).status).toBe(200);
    for (const value of ['https://hooks.example.test/van-een-ander', '', null]) {
      const res = await call('/api/settings', { method: 'PATCH', auth, json: { fallbackWebhook: value } });
      expect(res.status).toBe(403);
      expect(await json(res)).toMatchObject({ key: 'err.forbidden' });
    }
    // Ook samen met iets dat wel mag: er wordt niets bewaard.
    expect((await call('/api/settings', { method: 'PATCH', auth, json: { weekStart: 'sun', fallbackWebhook: null } })).status).toBe(403);
    expect(await json(await callAs(u.cookie, '/api/settings'))).toMatchObject({ fallbackWebhook: 'https://hooks.example.test/mijn', fallbackOverride: true, weekStart: 'mon' });
    // De sleutel ziet dat er een is, niet waar hij heen gaat; ook niet in het antwoord op een wijziging.
    expect(await json(await call('/api/settings', { auth }))).toMatchObject({ fallbackWebhook: null, fallbackOverride: true });
    const saved = await call('/api/settings', { method: 'PATCH', auth, json: { reminderTime: '10:00' } });
    expect(await json(saved)).toMatchObject({ fallbackWebhook: null, reminderTime: '10:00' });
    // De testmelding naar de webhook blijft alleen voor een sessie.
    expect((await call('/api/settings/webhook-test', { method: 'POST', auth })).status).toBe(403);
  });
});

describe('wat dicht blijft voor de app-sleutel', () => {
  it('alles wat alleen voor een sessie is, en elk ander pad onder de geopende routes', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const auth = bearer(app.key);
    const closed: [string, string, Body | undefined][] = [
      ['POST', '/api/settings/webhook-test', undefined],
      ['GET', '/api/settings/', undefined],
      ['PUT', '/api/settings', { weekStart: 'sun' }],
      ['DELETE', '/api/settings', undefined],
      ['POST', '/api/devices', {}],
      ['DELETE', '/api/devices', undefined],
      ['GET', `/api/devices/${app.id}`, undefined],
      ['DELETE', `/api/devices/${app.id}`, undefined],
      ['GET', '/api/keys', undefined],
      ['POST', '/api/keys', { name: 'x', kind: 'full' }],
      ['DELETE', `/api/keys/${app.id}`, undefined],
      ['GET', '/api/account', undefined],
      ['POST', '/api/account/delete', { password: u.password }],
      ['GET', '/api/export', undefined],
      ['POST', '/api/import', {}],
      ['POST', '/api/pair', {}],
      ['POST', '/api/move', {}],
      ['DELETE', '/api/background', undefined],
      ['GET', '/api/calendar/feeds', undefined],
      ['POST', '/api/calendar/feeds', { url: 'https://calendar.example.test/a.ics' }],
      ['GET', '/api/calendar/free', undefined],
      ['POST', '/api/calendar/free', { title: 'Overleg', free: true }],
      ['GET', '/api/hatrigger/settings', undefined],
      ['GET', '/api/users', undefined],
    ];
    for (const route of closed) {
      const res = await send(auth, route);
      expect(res.status, `${route[0]} ${route[1]}`).toBe(403);
      expect(await json(res), `${route[0]} ${route[1]}`).toMatchObject({ key: 'err.forbidden' });
    }
    // De sleutel is er nog, en het account ook.
    expect((await call('/api/tasks', { auth })).status).toBe(200);
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM api_keys WHERE id = ?').bind(app.id).first('n')).toBe(1);
  });
});

describe('GET /api/devices met de app-sleutel', () => {
  const device = { name: 'Pixel 9', notifications: true, location: 'always', app_version: '2.0.0' };

  it('geeft hetzelfde overzicht als de sessie, met de eigen telefoon gemerkt', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const other = await madeKey(u.cookie, 'full');
    expect((await call('/api/device', { method: 'POST', auth: bearer(app.key), json: device })).status).toBe(200);
    expect((await callAs(u.cookie, '/api/push/subscribe', {
      method: 'POST', headers: { 'user-agent': 'Mozilla/5.0 (X11; Linux x86_64) Firefox/140.0' },
      json: { endpoint: 'https://push.invalid/app-instellingen', keys: { p256dh: 'p', auth: 'a' } },
    })).status).toBeLessThan(300);

    type Devices = { browsers: { endpoint: string }[]; phones: { key_id: string; name: string | null; status: unknown; current?: boolean }[] };
    const withKey = await json<Devices>(await call('/api/devices', { auth: bearer(app.key) }));
    const withSession = await json<Devices>(await callAs(u.cookie, '/api/devices'));
    expect(withKey.browsers).toEqual(withSession.browsers);
    expect(withKey.browsers.map((b) => b.endpoint)).toEqual(['https://push.invalid/app-instellingen']);
    expect(withKey.phones.map((p) => [p.key_id, p.current])).toEqual([[app.id, true], [other.id, undefined]]);
    expect(withKey.phones[0]).toMatchObject({ name: 'Pixel (Tick Next)', status: { name: 'Pixel 9', notifications: true, location: 'always', app_version: '2.0.0' } });
    // De sessie krijgt precies wat ze altijd kreeg: geen merkje.
    expect(withSession.phones.map((p) => 'current' in p)).toEqual([false, false]);
    expect(withSession.phones).toEqual(withKey.phones.map(({ current: _current, ...p }) => p));
  });

  it('toont alleen het eigen account', async () => {
    const a = await createUser();
    const b = await createUser();
    const appA = await appKey(a.cookie);
    const appB = await appKey(b.cookie);
    const seen = await json<{ phones: { key_id: string }[] }>(await call('/api/devices', { auth: bearer(appA.key) }));
    expect(seen.phones.map((p) => p.key_id)).toEqual([appA.id]);
    expect(seen.phones.map((p) => p.key_id)).not.toContain(appB.id);
  });
});

describe('PUT /api/calendar/free met de app-sleutel', () => {
  it('bewaart de titel bij het eigen account en geeft de afspraken terug', async () => {
    const u = await createUser();
    const app = await appKey(u.cookie);
    const auth = bearer(app.key);
    const res = await call('/api/calendar/free', { method: 'PUT', auth, json: { title: 'Lunch', free: true } });
    expect(res.status).toBe(200);
    expect(await json(res)).toHaveProperty('events');
    const titles = () => env.DB.prepare('SELECT title FROM calendar_free_titles WHERE user_id = ?').bind(u.id).all<{ title: string }>().then((r) => r.results.map((x) => x.title));
    expect(await titles()).toEqual(['Lunch']);
    expect((await call('/api/calendar/free', { method: 'PUT', auth, json: { title: 'Lunch', free: false } })).status).toBe(200);
    expect(await titles()).toEqual([]);
    // Onzin: dezelfde 400 als voor een sessie.
    const bad = await call('/api/calendar/free', { method: 'PUT', auth, json: { title: '  ', free: true } });
    expect(bad.status).toBe(400);
    expect(await json(bad)).toEqual(await json(await callAs(u.cookie, '/api/calendar/free', { method: 'PUT', json: { title: '  ', free: true } })));
  });
});

// De coördinator van Q-95: in src/hatrigger.ts gold elke volledige sleutel als de Home Assistant-integratie. Met de
// sleutel van de native app kijkt een mens: die krijgt wat een sessie krijgt en is geen teken van leven van HA.
describe('Home Assistant-triggers: de app-sleutel is een mens, geen Home Assistant', () => {
  type Ha = { triggers: { id: string }[]; tasks: Record<string, { ids: string[] }>; seen: string | null; stale: boolean; combine?: boolean };
  const LIST = { triggers: [{ id: 'licht', name: 'Badkamerlicht aan' }] };
  /** Het teken van leven van HA, zoals het in de database staat. */
  const seenOf = async (userId: string) => {
    const row = await env.DB.prepare("SELECT value FROM user_settings WHERE user_id = ? AND key = 'hatrigger:seen'").bind(userId).first<{ value: string }>();
    return row ? (JSON.parse(row.value) as string) : null;
  };
  /** HA liet weken niets horen. */
  const longAgo = async (userId: string) => {
    const old = new Date(Date.now() - (STALE_DAYS + 1) * 86_400_000).toISOString();
    await env.DB.prepare("INSERT INTO user_settings (user_id, key, value) VALUES (?, 'hatrigger:seen', ?) ON CONFLICT(user_id, key) DO UPDATE SET value = excluded.value")
      .bind(userId, JSON.stringify(old)).run();
    return old;
  };
  const get = async (auth: string) => json<Ha>(await call('/api/hatrigger', { auth }));

  it('een gewone volledige sleutel is Home Assistant, zoals altijd: teken van leven en het eigen lijstje', async () => {
    const u = await createUser();
    const ha = bearer((await madeKey(u.cookie, 'full')).key);
    expect(await seenOf(u.id)).toBeNull();
    expect((await call('/api/hatrigger/triggers', { method: 'PUT', auth: ha, json: LIST })).status).toBe(200);
    expect(await seenOf(u.id)).not.toBeNull();
    // Ook na weken stilte: HA krijgt zijn lijstje, "niet stil", en meldt zich daarmee weer.
    const old = await longAgo(u.id);
    const answer = await get(ha);
    expect(answer).toMatchObject({ stale: false, combine: true });
    expect(answer.triggers.map((t) => t.id)).toEqual(['licht']);
    expect(Date.parse((await seenOf(u.id))!)).toBeGreaterThan(Date.parse(old));
  });

  it('API_TOKEN is Home Assistant, zoals altijd', async () => {
    const old = await longAgo(ADMIN_ID);
    expect((await call('/api/hatrigger/triggers', { method: 'PUT', json: LIST })).status).toBe(200);
    expect(Date.parse((await seenOf(ADMIN_ID))!)).toBeGreaterThan(Date.parse(old));
    await longAgo(ADMIN_ID);
    const answer = await get(bearer(TOKEN));
    expect(answer).toMatchObject({ stale: false, combine: true });
    expect(answer.triggers.map((t) => t.id)).toEqual(['licht']);
  });

  it('de app-sleutel krijgt precies wat een sessie krijgt, en is net als een sessie geen teken van leven', async () => {
    const u = await createUser();
    const ha = bearer((await madeKey(u.cookie, 'full')).key);
    const app = bearer((await appKey(u.cookie)).key);
    // Een huisgenoot deelt een trigger met u (ze delen al een taak).
    const mate = await createUser({ name: 'Alex' });
    expect((await callAs(mate.cookie, '/api/hatrigger/triggers', { method: 'PUT', json: { triggers: [{ id: 'deur', name: 'Voordeur open' }] } })).status).toBe(200);
    const shared = await json<{ id: string }>(await callAs(mate.cookie, '/api/tasks', { method: 'POST', json: { title: 'Boodschappen' } }));
    await env.DB.prepare("INSERT INTO task_shares (id, task_id, from_user, to_user, mode, status, created_at) VALUES (?, ?, ?, ?, 'shared', 'accepted', ?)")
      .bind(crypto.randomUUID(), shared.id, mate.id, u.id, new Date().toISOString()).run();
    expect((await callAs(mate.cookie, '/api/hatrigger/share', { method: 'PUT', json: { all: true } })).status).toBe(200);
    const theirs = `${mate.id}.deur`;
    const asSession = async () => json<Ha>(await callAs(u.cookie, '/api/hatrigger'));

    // HA (de gewone sleutel) zet het lijstje en meldt zich.
    expect((await call('/api/hatrigger/triggers', { method: 'PUT', auth: ha, json: LIST })).status).toBe(200);
    const alive = await get(app);
    expect(alive.triggers.map((t) => t.id)).toEqual(['licht', theirs]); // de eigen én wat met mij gedeeld is
    expect(alive.stale).toBe(false);
    expect(alive).not.toHaveProperty('combine'); // dat is het antwoord voor HA
    expect(alive).toEqual(await asSession());

    // HA is weken stil. De app en de sessie zien dat (eigen triggers weg, gedeelde niet), en geen van beide telt als HA,
    // wat ze ook doen: lezen, een trigger bij een taak kiezen, "alles" kiezen.
    const old = await longAgo(u.id);
    const quiet = await get(app);
    expect(quiet.stale).toBe(true);
    expect(quiet.triggers.map((t) => t.id)).toEqual([theirs]);
    expect(quiet).not.toHaveProperty('combine');
    expect(quiet).toEqual(await asSession());
    const task = await json<{ id: string }>(await call('/api/tasks', { method: 'POST', auth: app, json: { title: 'Ventilator' } }));
    expect((await call(`/api/hatrigger/tasks/${task.id}`, { method: 'PUT', auth: app, json: { ids: [theirs] } })).status).toBe(200);
    expect((await get(app)).tasks[task.id].ids).toEqual([theirs]);
    const condall = await call('/api/condall', { auth: app });
    expect(condall.status).toBe(200);
    expect(await json(condall)).toEqual(await json(await callAs(u.cookie, '/api/condall')));
    expect((await callAs(u.cookie, `/api/hatrigger/tasks/${task.id}`, { method: 'PUT', json: { ids: [theirs] } })).status).toBe(200);
    expect(await seenOf(u.id)).toBe(old);

    // Wat een webpagina blijft: delen instellen, alleen met een sessie.
    for (const [method, path, body] of [['GET', '/api/hatrigger/settings', undefined], ['PUT', '/api/hatrigger/share', { all: false }]] as const) {
      const res = await call(path, { method, auth: app, ...(body ? { json: body } : {}) });
      expect(res.status, path).toBe(403);
      expect(await json(res)).toEqual(await refusal(app));
      expect((await callAs(u.cookie, path, { method, ...(body ? { json: body } : {}) })).status, path).toBe(200);
    }

    // Komt HA terug, dan ziet de app zijn eigen triggers weer. HA zelf krijgt alleen het eigen lijstje.
    const back = await get(ha);
    expect(back).toMatchObject({ stale: false, combine: true });
    expect(back.triggers.map((t) => t.id)).toEqual(['licht']);
    expect(Date.parse((await seenOf(u.id))!)).toBeGreaterThan(Date.parse(old));
    const again = await get(app);
    expect(again.stale).toBe(false);
    expect(again.triggers.map((t) => t.id)).toEqual(['licht', theirs]);
  });

  it('zonder Home Assistant maakt de app er geen: geen teken van leven uit het niets', async () => {
    const u = await createUser();
    const app = bearer((await appKey(u.cookie)).key);
    expect(await get(app)).toEqual({ triggers: [], tasks: {}, seen: null, stale: false });
    expect(await seenOf(u.id)).toBeNull();
  });

  it('een inbox-sleutel komt er nog steeds niet in', async () => {
    const u = await createUser();
    const inbox = bearer((await madeKey(u.cookie, 'inbox')).key);
    expect((await call('/api/hatrigger', { auth: inbox })).status).toBe(403);
    expect((await call('/api/hatrigger', { auth: INBOX })).status).toBe(403);
  });
});
