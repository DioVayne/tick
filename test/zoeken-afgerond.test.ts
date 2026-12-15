import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { call, callAs, createUser, json, type Task } from './helpers';

// Q-81 punt 2: zoeken in afgeronde taken vanuit een lijst kiest die lijst vóór de limiet van 50, zodat 50 nieuwere
// treffers in een andere lijst een oudere treffer in deze lijst niet wegdrukken. Ook in een gedeelde lijst, met de
// lijstnaam zoals de zoeker hem ziet.
const uniq = () => crypto.randomUUID().slice(0, 8);

async function doneTask(title: string, list: string, at: string, as?: string) {
  const init = { method: 'POST', json: { title, list } };
  const res = as ? await callAs(as, '/api/tasks', init) : await call('/api/tasks', init);
  expect(res.status).toBe(201);
  const t = await json<Task>(res);
  await env.DB.prepare('UPDATE tasks SET done = 1, done_at = ? WHERE id = ?').bind(at, t.id).run();
  return t;
}
const at = (i: number) => new Date(Date.UTC(2026, 0, 1, 0, i)).toISOString();

describe('zoeken in afgeronde taken binnen een lijst (Q-81)', () => {
  it('51 treffers: vanuit Werk vind je de oudste, die zonder lijst achter de limiet valt', async () => {
    const word = `melk${uniq()}`;
    const old = await doneTask(`${word} oud`, 'Werk', at(0));
    for (let i = 1; i <= 50; i++) await doneTask(`${word} ${i}`, 'Privé', at(i));
    const all = await json<Task[]>(await call(`/api/tasks?done=1&limit=50&q=${word}`));
    expect(all).toHaveLength(50);
    expect(all.some((t) => t.id === old.id)).toBe(false);
    const work = await json<Task[]>(await call(`/api/tasks?done=1&limit=50&q=${word}&list=Werk`));
    expect(work.map((t) => t.id)).toEqual([old.id]);
    // De volgende pagina (Meer resultaten) zonder lijst vindt hem ook.
    const next = await json<Task[]>(await call(`/api/tasks?done=1&limit=50&offset=50&q=${word}`));
    expect(next.map((t) => t.id)).toEqual([old.id]);
  });

  it('een te lange lijstnaam geeft 400', async () => {
    expect((await call(`/api/tasks?done=1&q=x&list=${'a'.repeat(101)}`)).status).toBe(400);
  });

  it('in een gedeelde lijst zoekt een lid met zijn eigen lijstnaam, ook voor taken van anderen', async () => {
    const word = `brood${uniq()}`;
    const name = `Samen ${uniq()}`;
    const b = await createUser({ name: `Sanne ${uniq()}` });
    await call('/api/lists', { method: 'POST', json: { name } });
    const res = await call('/api/shared-lists', { method: 'POST', json: { name, to_user: b.id } });
    const { list_id } = await json<{ list_id: string }>(res);
    expect((await callAs(b.cookie, `/api/shared-lists/${list_id}/accept`, { method: 'POST', json: {} })).status).toBe(200);
    const shared = await doneTask(`${word} gedeeld`, name, at(0)); // van de eigenaar
    for (let i = 1; i <= 50; i++) await doneTask(`${word} ${i}`, 'Thuis', at(i), b.cookie); // nieuwere, van het lid zelf
    const mine = await json<Task[]>(await callAs(b.cookie, '/api/tasks?done=1&limit=50&q=' + word));
    expect(mine.some((t) => t.id === shared.id)).toBe(false);
    const seen = (await json<Task[]>(await callAs(b.cookie, `/api/tasks?done=1&limit=50&q=${word}&offset=50`)))[0];
    expect(seen?.id).toBe(shared.id);
    const hits = await json<Task[]>(await callAs(b.cookie, `/api/tasks?done=1&limit=50&q=${word}&list=${encodeURIComponent(seen.list)}`));
    expect(hits.map((t) => t.id)).toEqual([shared.id]);
  });
});
