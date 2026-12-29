import { createExecutionContext, waitOnExecutionContext } from 'cloudflare:test';
import { env } from 'cloudflare:workers';
import { beforeAll, describe, expect, it } from 'vitest';
import worker, { type Env } from '../src/index';
import { KEY_BUSY_MS, MAX_FILES, sweepAttachments, usedBytes } from '../src/attachments';
import { ADMIN_ID, BASE, call, callAs, createTask, createUser, json, session, TOKEN } from './helpers';

// Q-125: `?key=` op POST /api/tasks/:id/attachments. Een bestand dat de app opnieuw stuurt, komt er maar één keer.

type User = Awaited<ReturnType<typeof createUser>>;
type Att = { id: string; name: string; size: number; mime: string; user_id: string };
type Row = Att & { r2_key: string; status: string; upload_key: string | null };

const bytes = (n: number, fill = 7) => new Uint8Array(n).fill(fill);
const url = (taskId: string, key?: string) => `/api/tasks/${taskId}/attachments?name=foto.jpg${key === undefined ? '' : `&key=${encodeURIComponent(key)}`}`;
const post = (body: Uint8Array<ArrayBuffer>): RequestInit => ({ method: 'POST', body, headers: { 'content-type': 'image/jpeg' } });
const upload = (taskId: string, key?: string, body = bytes(10), as?: User) =>
  as ? callAs(as.cookie, url(taskId, key), post(body)) : call(url(taskId, key), post(body));
const rows = async (taskId: string) =>
  (await env.DB.prepare('SELECT * FROM attachments WHERE task_id = ? ORDER BY created_at').bind(taskId).all<Row>()).results;
const listed = async (taskId: string) => json<Att[]>(await call(`/api/tasks/${taskId}/attachments`));
const errorKey = async (res: Response) => (await json<{ key: string }>(res)).key;
const age = (taskId: string, ms: number) =>
  env.DB.prepare("UPDATE attachments SET created_at = ? WHERE task_id = ? AND status = 'pending'").bind(new Date(Date.now() - ms).toISOString(), taskId).run();

/** Definitief weg: eerst naar de prullenbak, dan wissen. */
async function purge(taskId: string) {
  expect((await call(`/api/tasks/${taskId}`, { method: 'DELETE' })).status).toBe(200);
  expect((await call(`/api/tasks/${taskId}?purge=1`, { method: 'DELETE' })).status).toBe(200);
}

/** Een rij die bleef hangen: `pending`, zonder object, `ms` oud. */
async function stuck(taskId: string, key: string, ms: number, size = 10) {
  const id = crypto.randomUUID();
  await env.DB.prepare("INSERT INTO attachments (id, task_id, user_id, name, mime, size, r2_key, status, created_at, upload_key) VALUES (?, ?, ?, 'half', 'image/jpeg', ?, ?, 'pending', ?, ?)")
    .bind(id, taskId, ADMIN_ID, size, `a/${id}`, new Date(Date.now() - ms).toISOString(), key).run();
  return id;
}

/** R2 waarvan `put` eerst `before` en daarna `after` afwacht, met de keys die geschreven zijn. */
function slowFiles(o: { before?: () => Promise<void>; after?: () => Promise<void> }) {
  const keys: string[] = [];
  const files = {
    put: async (key: string, body: ReadableStream, opts: R2PutOptions) => {
      keys.push(key);
      const all = await new Response(body).arrayBuffer();
      await o.before?.();
      const r = await env.FILES!.put(key, all, opts);
      await o.after?.();
      return r;
    },
    delete: (k: string | string[]) => env.FILES!.delete(k),
    get: (k: string) => env.FILES!.get(k),
  } as unknown as R2Bucket;
  return { files, keys };
}

async function uploadWith(over: Partial<Env>, taskId: string, key: string | undefined, body = bytes(10)) {
  const ctx = createExecutionContext();
  const res = await worker.fetch(new Request(BASE + url(taskId, key), {
    method: 'POST', body, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'image/jpeg', 'content-length': String(body.byteLength) },
  }), { ...env, ...over }, ctx);
  await waitOnExecutionContext(ctx);
  return res;
}

function gate() {
  let open!: () => void;
  const wait = new Promise<void>((r) => { open = r; });
  return { open, wait };
}
const until = async (ok: () => boolean | Promise<boolean>) => {
  for (let i = 0; i < 400; i++) { if (await ok()) return; await new Promise((r) => setTimeout(r, 10)); }
  throw new Error('duurde te lang');
};

describe('sleutel per bijlage', () => {
  let b: User;
  beforeAll(async () => { b = await createUser({ name: 'Sam' }); });

  it('dezelfde sleutel nog eens: 200 met dezelfde bijlage, niets erbij', async () => {
    const t = await createTask({ title: 'sleutel' });
    const key = crypto.randomUUID();
    const first = await upload(t.id, key);
    expect(first.status).toBe(201);
    const a = await json<Att>(first);
    const again = await upload(t.id, key.toUpperCase(), bytes(99));
    expect(again.status).toBe(200);
    expect(await json<Att>(again)).toEqual(a);
    expect(await listed(t.id)).toEqual([a]);
    expect((await rows(t.id))[0].upload_key).toBe(key);
    // Een andere sleutel, of geen sleutel, is een ander bestand.
    expect((await upload(t.id, crypto.randomUUID())).status).toBe(201);
    expect((await upload(t.id)).status).toBe(201);
    expect((await upload(t.id)).status).toBe(201);
    expect(await listed(t.id)).toHaveLength(4);
  });

  it('een sleutel die geen UUID is: 400', async () => {
    const t = await createTask({ title: 'fout' });
    for (const key of ['', 'abc', `replaced:${crypto.randomUUID()}`, `${crypto.randomUUID()}0`]) {
      const res = await upload(t.id, key);
      expect(res.status).toBe(400);
      expect(await errorKey(res)).toBe('err.upload_key');
    }
    expect(await rows(t.id)).toEqual([]);
  });

  it('een klare bijlage komt ook terug als de taak of de opslag vol is', async () => {
    const t = await createTask({ title: 'vol' });
    const key = crypto.randomUUID();
    const a = await json<Att>(await upload(t.id, key));
    await env.DB.batch(Array.from({ length: MAX_FILES - 1 }, (_, i) =>
      env.DB.prepare("INSERT INTO attachments (id, task_id, user_id, name, mime, size, r2_key, status, created_at) VALUES (?1, ?2, ?3, 'x', 'x/y', ?4, ?1, 'ready', 'x')")
        .bind(crypto.randomUUID(), t.id, ADMIN_ID, i ? 1 : 2 * 1024 * 1024)));
    expect(await errorKey(await upload(t.id, crypto.randomUUID()))).toBe('err.too_many_files');
    const again = await uploadWith({ MAX_ACCOUNT_MB: '1' } as Partial<Env>, t.id, key);
    expect(again.status).toBe(200);
    expect((await json<Att>(again)).id).toBe(a.id);
    await env.DB.prepare('DELETE FROM attachments WHERE task_id = ?').bind(t.id).run();
  });

  it('nog bezig: 409; na de grens neemt een nieuwe poging het over', async () => {
    const t = await createTask({ title: 'bezig' });
    const key = crypto.randomUUID();
    const old = await stuck(t.id, key, KEY_BUSY_MS - 20_000);
    const busy = await upload(t.id, key);
    expect(busy.status).toBe(409);
    expect(await errorKey(busy)).toBe('err.upload_busy');
    expect(await rows(t.id)).toHaveLength(1);

    await age(t.id, KEY_BUSY_MS + 1000);
    const res = await upload(t.id, key);
    expect(res.status).toBe(201);
    const a = await json<Att>(res);
    expect(await listed(t.id)).toEqual([a]);
    // De afgebroken rij wacht zonder sleutel op de cron, die ook een half object opruimt.
    await env.FILES!.put(`a/${old}`, 'half');
    await age(t.id, 2 * 3600_000);
    while (await sweepAttachments(env, Date.now()));
    expect((await rows(t.id)).map((r) => r.id)).toEqual([a.id]);
    expect(await env.FILES!.head(`a/${old}`)).toBeNull();
  });

  it('een afgebroken poging telt niet mee voor aantal en opslag, ook niet na het overnemen', async () => {
    const t = await createTask({ title: 'grens' });
    const key = crypto.randomUUID();
    const before = await usedBytes(env.DB, ADMIN_ID);
    await stuck(t.id, key, KEY_BUSY_MS + 1000, 900 * 1024);
    for (let i = 0; i < MAX_FILES - 2; i++) await stuck(t.id, crypto.randomUUID(), 0, 0);
    const mb = Math.floor(before / 1024 / 1024) + 1;
    // 900 kB past er maar één keer in (naast wat er al stond).
    const res = await uploadWith({ MAX_ACCOUNT_MB: String(mb) } as Partial<Env>, t.id, key, bytes(900 * 1024 - (before % (1024 * 1024))));
    expect(res.status).toBe(201);
    expect((await upload(t.id, crypto.randomUUID())).status).toBe(201); // de twintigste
    expect(await errorKey(await upload(t.id, crypto.randomUUID()))).toBe('err.too_many_files');
    await env.DB.prepare('DELETE FROM attachments WHERE task_id = ?').bind(t.id).run();
  });

  it('tegelijk met dezelfde sleutel: precies één bijlage, nooit een 500', async () => {
    for (let n = 0; n < 5; n++) {
      const t = await createTask({ title: `tegelijk ${n}` });
      const key = crypto.randomUUID();
      // De tweede helft van de rondes: ook tegelijk een afgebroken rij overnemen.
      if (n > 2) await stuck(t.id, key, KEY_BUSY_MS + 1000);
      const all = await Promise.all(Array.from({ length: 5 }, () => upload(t.id, key)));
      const status = all.map((r) => r.status);
      expect(status.filter((s) => s === 201)).toHaveLength(1);
      expect(status.every((s) => [200, 201, 409].includes(s))).toBe(true);
      const list = await listed(t.id);
      expect(list).toHaveLength(1);
      expect((await call(`/api/attachments/${list[0].id}`)).status).toBe(200);
      expect((await upload(t.id, key)).status).toBe(200);
    }
  });

  it('twee nieuwe pogingen die allebei al voorbij de controle zijn: de unieke index beslist, zonder 500', async () => {
    const t = await createTask({ title: 'index' });
    const key = crypto.randomUUID();
    // Elke batch (de rij erbij zetten) wacht tot beide verzoeken zover zijn.
    const g = gate();
    let waiting = 0;
    const DB = new Proxy(env.DB, {
      get(db, p) {
        if (p === 'batch') return async (s: D1PreparedStatement[]) => { if (++waiting === 2) g.open(); await g.wait; return db.batch(s); };
        const v = Reflect.get(db, p, db);
        return typeof v === 'function' ? v.bind(db) : v;
      },
    });
    const res = await Promise.all([uploadWith({ DB }, t.id, key), uploadWith({ DB }, t.id, key)]);
    expect(waiting).toBe(2);
    expect(res.filter((r) => r.status === 201)).toHaveLength(1);
    expect(res.every((r) => [200, 201, 409].includes(r.status))).toBe(true);
    expect(await rows(t.id)).toHaveLength(1);
  });

  it('een trage eerste upload die na het overnemen toch afkomt: één bijlage, met een bestaand bestand', async () => {
    const t = await createTask({ title: 'traag' });
    const key = crypto.randomUUID();
    const g = gate();
    const slow = slowFiles({ before: () => g.wait });
    const first = uploadWith({ FILES: slow.files }, t.id, key, bytes(10, 1));
    await until(() => slow.keys.length === 1);
    await age(t.id, KEY_BUSY_MS + 1000);
    const second = await upload(t.id, key, bytes(10, 2));
    expect(second.status).toBe(201);
    const a = await json<Att>(second);
    g.open();
    const late = await first;
    expect(late.status).toBe(200);
    expect((await json<Att>(late)).id).toBe(a.id);
    const left = await rows(t.id);
    expect(left).toMatchObject([{ id: a.id, status: 'ready', upload_key: key }]);
    expect(await env.FILES!.head(left[0].r2_key)).not.toBeNull();
    expect(await env.FILES!.head(slow.keys[0])).toBeNull(); // geen wees
  });

  it('de trage eerste komt af terwijl de tweede nog bezig is: 409 voor de eerste, de tweede blijft', async () => {
    const t = await createTask({ title: 'traag twee' });
    const key = crypto.randomUUID();
    const g1 = gate();
    const g2 = gate();
    const s1 = slowFiles({ after: () => g1.wait });
    const s2 = slowFiles({ before: () => g2.wait });
    const first = uploadWith({ FILES: s1.files }, t.id, key);
    await until(() => s1.keys.length === 1);
    await age(t.id, KEY_BUSY_MS + 1000);
    const second = uploadWith({ FILES: s2.files }, t.id, key);
    await until(() => s2.keys.length === 1);
    g1.open();
    expect((await first).status).toBe(409);
    g2.open();
    expect((await second).status).toBe(201);
    expect(await rows(t.id)).toMatchObject([{ r2_key: s2.keys[0], status: 'ready' }]);
    expect(await env.FILES!.head(s1.keys[0])).toBeNull();
    expect(await env.FILES!.head(s2.keys[0])).not.toBeNull();
  });

  it('mislukt de overnemer, dan krijgt de trage eerste zijn sleutel terug', async () => {
    const t = await createTask({ title: 'terug' });
    const key = crypto.randomUUID();
    const g = gate();
    const slow = slowFiles({ before: () => g.wait });
    const first = uploadWith({ FILES: slow.files }, t.id, key);
    await until(() => slow.keys.length === 1);
    await age(t.id, KEY_BUSY_MS + 1000);
    const broken = slowFiles({ before: async () => { throw new Error('R2 weg'); } });
    expect((await uploadWith({ FILES: broken.files }, t.id, key)).status).toBe(500);
    g.open();
    expect((await first).status).toBe(201);
    expect(await rows(t.id)).toMatchObject([{ r2_key: slow.keys[0], status: 'ready', upload_key: key }]);
    expect((await upload(t.id, key)).status).toBe(200);
  });

  it('een mislukte upload houdt een nieuwe poging met die sleutel niet tegen', async () => {
    const t = await createTask({ title: 'mislukt' });
    const key = crypto.randomUUID();
    const broken = slowFiles({ before: async () => { throw new Error('R2 weg'); } });
    expect((await uploadWith({ FILES: broken.files }, t.id, key)).status).toBe(500);
    expect(await rows(t.id)).toEqual([]);
    expect((await upload(t.id, key)).status).toBe(201);
    expect(await listed(t.id)).toHaveLength(1);
  });

  it('de taak gewist tijdens de upload: 404 en geen achtergebleven bestand', async () => {
    for (const key of [crypto.randomUUID(), undefined]) {
      const t = await createTask({ title: 'gewist' });
      const g = gate();
      const slow = slowFiles({ before: () => g.wait });
      const first = uploadWith({ FILES: slow.files }, t.id, key);
      await until(() => slow.keys.length === 1);
      await purge(t.id);
      while (await sweepAttachments(env, Date.now()));
      g.open();
      expect((await first).status).toBe(404);
      expect(await rows(t.id)).toEqual([]);
      expect(await env.FILES!.head(slow.keys[0])).toBeNull();
    }
  });

  it('dezelfde sleutel bij een andere taak of een andere gebruiker staat er los van', async () => {
    const t = await createTask({ title: 'een' });
    const t2 = await createTask({ title: 'twee' });
    const key = crypto.randomUUID();
    const a = await json<Att>(await upload(t.id, key));
    const other = await upload(t2.id, key);
    expect(other.status).toBe(201);
    expect((await json<Att>(other)).id).not.toBe(a.id);

    // Zonder toegang: 404, met een bestaande sleutel net zo goed als met een onbekende.
    for (const k of [key, crypto.randomUUID()]) {
      const res = await upload(t.id, k, bytes(10), b);
      expect(res.status).toBe(404);
      expect(await errorKey(res)).toBe('err.not_found');
    }
    // Een deelnemer met dezelfde sleutel krijgt zijn eigen bijlage, ook als die van de ander nog bezig is.
    const s = await json<{ id: string }>(await call('/api/shares', { method: 'POST', json: { task_id: t.id, to: b.email, mode: 'shared' } }));
    expect((await callAs(b.cookie, `/api/shares/${s.id}/accept`, { method: 'POST', json: {} })).status).toBe(200);
    const mine = await upload(t.id, key, bytes(11), b);
    expect(mine.status).toBe(201);
    expect(await json<Att>(mine)).toMatchObject({ user_id: b.id, size: 11 });
    const busy = crypto.randomUUID();
    await stuck(t.id, busy, 0);
    expect((await upload(t.id, busy, bytes(12), b)).status).toBe(201);
    expect(await listed(t.id)).toHaveLength(3);
  });

  it('kopie, export, verwijderen en opruimen werken met sleutels', async () => {
    const t = await createTask({ title: 'kopie met sleutel' });
    const kid = await createTask({ title: 'kind', parent_id: t.id });
    const key = crypto.randomUUID();
    const a = await json<Att>(await upload(t.id, key));
    await upload(kid.id, key);
    for (const to of [b, await createUser({ name: 'Alex' })]) {
      const s = await json<{ id: string }>(await call('/api/shares', { method: 'POST', json: { task_id: t.id, to: to.email, mode: 'copy' } }));
      expect((await callAs(to.cookie, `/api/shares/${s.id}/accept`, { method: 'POST', json: {} })).status).toBe(200);
      const copy = (await json<{ id: string; title: string; attachments: Att[] }[]>(await callAs(to.cookie, '/api/tasks'))).find((x) => x.title === t.title)!;
      expect(copy.attachments).toHaveLength(1);
      expect((await rows(copy.id))[0].upload_key).toBeNull();
    }
    const out = await json<{ attachments: Record<string, unknown>[] }>(await callAs(await session(), '/api/export'));
    const exported = out.attachments.find((x) => x.id === a.id)!;
    expect(exported).not.toHaveProperty('upload_key');

    // Weg is weg: daarna is de sleutel weer vrij.
    expect((await call(`/api/attachments/${a.id}`, { method: 'DELETE' })).status).toBe(200);
    expect((await upload(t.id, key)).status).toBe(201);
    await purge(t.id);
    while (await sweepAttachments(env, Date.now()));
    expect(await rows(t.id)).toEqual([]);
    expect(await rows(kid.id)).toEqual([]);
  });

  it('een account met sleutels verwijderen: rijen en bestanden gaan weg', async () => {
    const u = await createUser({ name: 'Sanne' });
    const t = await json<{ id: string }>(await callAs(u.cookie, '/api/tasks', { method: 'POST', json: { title: 'weg' } }));
    expect((await upload(t.id, crypto.randomUUID(), bytes(5), u)).status).toBe(201);
    const [r] = await rows(t.id);
    const res = await callAs(u.cookie, '/api/account/delete', { method: 'POST', json: { password: u.password } });
    expect(res.status).toBe(200);
    while (await sweepAttachments(env, Date.now()));
    expect(await rows(t.id)).toEqual([]);
    expect(await env.FILES!.head(r.r2_key)).toBeNull();
  });
});
