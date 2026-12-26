import { env } from 'cloudflare:workers';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Env } from '../src/index';
import { runOverdue } from '../src/overdue';
import { loadInstallPrefs, userSettingStmt } from '../src/prefs';
import { runReminders, SEND_CONCURRENCY, sendToAll, type Sender } from '../src/push';
import { createUser } from './helpers';
import { betweenEnv } from './tussendoor';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const NOW = Date.parse('2030-06-15T08:00:00Z'); // 10:00 in Amsterdam
const iso = (ms: number) => new Date(ms).toISOString();
const b64url = (b: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(b))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

async function task(userId: string, at: string, n = 0): Promise<string> {
  const id = crypto.randomUUID();
  await env.DB.prepare("INSERT INTO tasks (id,user_id,title,description,list,position,source,created_at,updated_at,remind_at) VALUES (?,?,?,'','Inbox',?,'app',?,?,?)")
    .bind(id, userId, `Taak ${n}`, n, at, at, at).run();
  return id;
}
async function subscribe(userId: string, endpoint: string) {
  const pair = (await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits'])) as CryptoKeyPair;
  await env.DB.prepare('INSERT INTO push_subscriptions (endpoint,p256dh,auth,user_agent,created_at,locale,user_id) VALUES (?,?,?,?,?,?,?)')
    .bind(endpoint, b64url((await crypto.subtle.exportKey('raw', pair.publicKey)) as ArrayBuffer), b64url(crypto.getRandomValues(new Uint8Array(16))), '', iso(Date.now()), 'nl', userId).run();
}
const install = () => loadInstallPrefs(env);
const setting = async (id: string, key: string) => (await env.DB.prepare('SELECT value FROM user_settings WHERE user_id = ? AND key = ?').bind(id, key).first<{ value: string }>())?.value;

beforeEach(async () => {
  // Alleen de mensen en taken van deze test.
  await env.DB.batch([
    env.DB.prepare('DELETE FROM reminder_sent'), env.DB.prepare('DELETE FROM tasks'),
    env.DB.prepare("INSERT INTO user_settings (user_id, key, value) SELECT id, 'overdue_next', '9999' FROM users WHERE true ON CONFLICT(user_id, key) DO UPDATE SET value = '9999'"),
  ]);
});
afterEach(() => vi.restoreAllMocks());

describe('de dagelijkse ronde', () => {
  it('twee rondes door elkaar: ieder krijgt elke taak één keer', async () => {
    const people = [await createUser(), await createUser(), await createUser()];
    const ids: string[] = [];
    for (const u of people) for (let i = 0; i < 2; i++) ids.push(await task(u.id, '2030-06-14T10:00:00.000Z', i));
    const got: string[] = [];
    const send: Sender = async (_e, _u, make) => { got.push(make('nl').taskId!); await wait(60); return { ok: 1, total: 1 }; };
    const first = runOverdue(env, await install(), send, NOW);
    await wait(30);
    await Promise.all([first, runOverdue(env, await install(), send, NOW + 60_000)]);
    expect(got.sort()).toEqual(ids.sort());
    expect(await setting(people[0].id, 'overdue_day')).toBe('2030-06-15');
    expect(await setting(people[0].id, 'overdue_next')).toBe('2030-06-16T07:00:00.000Z');
  });

  it('een fout halverwege: de rest gaat door, en alleen de gemiste melding komt de volgende minuut', async () => {
    const u = await createUser();
    const ids: string[] = [];
    for (let i = 0; i < 3; i++) ids.push(await task(u.id, `2030-06-14T10:0${i}:00.000Z`, i));
    const got: string[] = [];
    let broken = true;
    const send: Sender = async (_e, _u, make) => {
      const id = make('nl').taskId!;
      if (id === ids[1] && broken) throw new Error('even weg');
      got.push(id);
      return { ok: 1, total: 1 };
    };
    await runOverdue(env, await install(), send, NOW);
    expect(got).toEqual([ids[0], ids[2]]);
    broken = false;
    await runOverdue(env, await install(), send, NOW + 60_000);
    expect(got).toEqual([ids[0], ids[2], ids[1]]);
    await runOverdue(env, await install(), send, NOW + 120_000);
    expect(got).toHaveLength(3);
    expect(await setting(u.id, 'overdue_sent')).toBeUndefined();
  });

  it('breekt een ronde af, dan komt de melding later alsnog', async () => {
    const u = await createUser();
    const id = await task(u.id, '2030-06-14T10:00:00.000Z');
    void runOverdue(env, await install(), () => new Promise(() => {}), NOW);
    await vi.waitFor(async () => expect(await setting(u.id, 'overdue_next')).not.toBe(''));
    const got: string[] = [];
    const send: Sender = async (_e, _u, make) => { got.push(make('nl').taskId!); return { ok: 1, total: 1 }; };
    await runOverdue(env, await install(), send, NOW + 60_000);
    expect(got).toEqual([]);
    await runOverdue(env, await install(), send, NOW + 30 * 60_000);
    expect(got).toEqual([id]);
  });

  it('een nieuwe tijd tijdens het versturen blijft gelden', async () => {
    const u = await createUser();
    await task(u.id, '2030-06-14T10:00:00.000Z');
    const send: Sender = async () => { await userSettingStmt(env.DB, u.id, 'overdue_time', '11:30').run(); return { ok: 1, total: 1 }; };
    await runOverdue(env, await install(), send, NOW);
    await runOverdue(env, await install(), send, NOW + 60_000);
    expect(await setting(u.id, 'overdue_next')).toBe('2030-06-16T09:30:00.000Z');
  });

  it('wie niets te melden heeft, houdt anderen niet op en kost geen eigen queries', async () => {
    const idle: string[] = [];
    for (let i = 0; i < 50; i++) {
      const id = crypto.randomUUID();
      idle.push(id);
      await env.DB.prepare("INSERT INTO users (id, name, role, created_at) VALUES (?, 'Lid', 'member', ?)").bind(id, iso(NOW)).run();
    }
    const u = await createUser();
    await env.DB.prepare("UPDATE user_settings SET value = '2030-06-15T07:00:00.000Z' WHERE key = 'overdue_next' AND user_id = ?").bind(u.id).run();
    const id = await task(u.id, '2030-06-14T10:00:00.000Z');
    const got: string[] = [];
    let queries = 0;
    const { env: e } = betweenEnv(async () => { queries++; });
    await runOverdue(e, await install(), async (_e, _u, make) => { got.push(make('nl').taskId!); return { ok: 1, total: 1 }; }, NOW);
    expect(got).toEqual([id]);
    expect(queries).toBeLessThan(15);
    expect(await setting(idle[49], 'overdue_next')).toBe('2030-06-16T07:00:00.000Z');
  });
});

describe('herinneringen', () => {
  it('twee rondes door elkaar: de werkende telefoon krijgt één melding', async () => {
    const u = await createUser();
    await subscribe(u.id, `https://push.invalid/${u.id}/goed`);
    const id = await task(u.id, iso(Date.now() - 1000));
    let n = 0;
    const send: Sender = async () => { n++; await wait(150); return { ok: 1, total: 2 }; };
    const first = runReminders(env, await install(), send);
    await wait(60);
    await Promise.all([first, runReminders(env, await install(), send)]);
    await runReminders(env, await install(), send);
    expect(n).toBe(1);
    expect(await env.DB.prepare('SELECT notified FROM tasks WHERE id = ?').bind(id).first()).toEqual({ notified: 1 });
  });

  it('mislukt het versturen (of breekt de ronde af), dan komt de melding later alsnog', async () => {
    const u = await createUser();
    await subscribe(u.id, `https://push.invalid/${u.id}/goed`);
    await task(u.id, iso(Date.now() - 1000));
    let n = 0;
    await runReminders(env, await install(), async () => { n++; return { ok: 0, total: 1 }; });
    await runReminders(env, await install(), async () => { n++; throw new Error('weg'); }).catch(() => {});
    expect(n).toBe(2); // de volgende minuut meteen opnieuw
    void runReminders(env, await install(), () => { n++; return new Promise(() => {}); });
    await vi.waitFor(() => expect(n).toBe(3));
    const ok: Sender = async () => { n++; return { ok: 1, total: 1 }; };
    await runReminders(env, await install(), ok);
    expect(n).toBe(3); // nog bezig
    const real = Date.now;
    vi.spyOn(Date, 'now').mockImplementation(() => real() + 5 * 60_000);
    await runReminders(env, await install(), ok);
    expect(n).toBe(4);
  });

  it('verzet tijdens het versturen: de nieuwe tijd wordt gewoon gemeld', async () => {
    const u = await createUser();
    await subscribe(u.id, `https://push.invalid/${u.id}/goed`);
    const id = await task(u.id, iso(Date.now() - 60_000));
    const ok: Sender = async () => { n++; return { ok: 1, total: 1 }; };
    let n = 0;
    await runReminders(env, await install(), async () => {
      n++;
      await env.DB.prepare('UPDATE tasks SET remind_at = ? WHERE id = ?').bind(iso(Date.now() - 1000), id).run();
      await runReminders(env, await install(), ok);
      return { ok: 1, total: 1 };
    });
    expect(n).toBe(2);
    await runReminders(env, await install(), ok);
    expect(n).toBe(2);
  });

  it('zonder apparaat en webhook kost opnieuw proberen geen schrijfacties', async () => {
    const u = await createUser();
    await task(u.id, iso(Date.now() - 1000));
    const { env: e, rows } = betweenEnv();
    await runReminders(e, await install());
    expect(rows.written).toBe(0);
  });

  it('één account met veel taken en trage adressen houdt een ander niet op', async () => {
    const [a, b] = [await createUser(), await createUser()];
    for (let i = 0; i < 40; i++) await task(a.id, iso(Date.now() - 100_000 + i), i);
    await task(b.id, iso(Date.now() - 1000));
    const real = Date.now;
    let skew = 0;
    vi.spyOn(Date, 'now').mockImplementation(() => real() + skew);
    const order: string[] = [];
    const send: Sender = async (_e, userId) => {
      order.push(userId);
      if (userId === a.id) { await wait(10); skew += 8000; return { ok: 0, total: 1 }; }
      return { ok: 1, total: 1 };
    };
    await runReminders(env, await install(), send);
    expect(order.indexOf(b.id)).toBeGreaterThanOrEqual(0);
    expect(order.indexOf(b.id)).toBeLessThan(SEND_CONCURRENCY);
    // Na een vaste hoeveelheid wachttijd is dat account klaar voor deze ronde; de rest blijft staan voor de volgende.
    expect(order.filter((x) => x === a.id).length).toBeLessThan(15);
    expect((await env.DB.prepare('SELECT COUNT(*) AS n FROM tasks WHERE user_id = ? AND notified = 0').bind(a.id).first<{ n: number }>())!.n).toBe(40);
  });

  it('ook met "alles klopt"-taken: die gaan niet vóór de gewone herinneringen van een ander', async () => {
    const [a, b] = [await createUser(), await createUser()];
    const ids: string[] = [];
    for (let i = 0; i < 12; i++) ids.push(await task(a.id, iso(Date.now() - 100_000 + i), i));
    const now = iso(Date.now());
    await env.DB.batch([
      userSettingStmt(env.DB, a.id, 'hatrigger:triggers', JSON.stringify([{ id: 'thuis', name: 'Thuis' }])),
      userSettingStmt(env.DB, a.id, 'hatrigger:tasks', JSON.stringify(Object.fromEntries(ids.map((id) => [id, { ids: ['thuis'] }])))),
      userSettingStmt(env.DB, a.id, 'condall:tasks', JSON.stringify(Object.fromEntries(ids.map((id) => [id, true])))),
      userSettingStmt(env.DB, a.id, 'condall:held', JSON.stringify(Object.fromEntries(ids.map((id) => [id, { by: 'thuis', name: 'Thuis', rep: null, at: now }])))),
    ]);
    await task(b.id, iso(Date.now() - 1000));
    const order: string[] = [];
    const send: Sender = async (_e, userId) => { order.push(userId); if (userId === a.id) await wait(20); return { ok: 1, total: 1 }; };
    await runReminders(env, await install(), send);
    expect(order.filter((x) => x === a.id)).toHaveLength(12);
    expect(order.indexOf(b.id)).toBeGreaterThanOrEqual(0);
    expect(order.indexOf(b.id)).toBeLessThan(SEND_CONCURRENCY);
  });

  it('twintig adressen die niet antwoorden: elk krijgt een kans, binnen een vaste totaaltijd', async () => {
    const u = await createUser();
    const pair = (await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify'])) as CryptoKeyPair;
    const e: Env = { ...env, VAPID_PRIVATE_KEY: JSON.stringify(await crypto.subtle.exportKey('jwk', pair.privateKey)) };
    for (let i = 0; i < 20; i++) await subscribe(u.id, `https://push.invalid/${u.id}/${i}`);
    const limits: number[] = [];
    const real = AbortSignal.timeout.bind(AbortSignal);
    vi.spyOn(AbortSignal, 'timeout').mockImplementation((ms) => { limits.push(ms); return real(ms); });
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => { throw new Error('geen antwoord'); });
    await sendToAll(e, u.id, () => ({ title: 'x', body: '' }), 'nl');
    expect(limits).toHaveLength(20);
    expect(limits.reduce((s, x) => s + x, 0) / SEND_CONCURRENCY).toBeLessThanOrEqual(20_000);
  });
});
