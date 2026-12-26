import { env } from 'cloudflare:workers';
import { describe, expect, it } from 'vitest';
import { createLink } from '../src/links';
import { callWith, createUser, openEnv } from './helpers';

// Wachtwoord hersteld via de mail terwijl het adres nog niet bevestigd was: wat er daarvoor was ingesteld en gegevens
// naar buiten stuurt of van buiten haalt, vervalt, net als de sleutels en de telefoons.
async function setup(verified: boolean) {
  const u = await createUser({ verified });
  const ts = new Date().toISOString();
  const key = crypto.randomUUID();
  const db = env.DB;
  await db.batch([
    db.prepare("INSERT INTO api_keys (id, name, kind, hash, hint, created_at, user_id) VALUES (?, 'Telefoon', 'full', ?, '', ?, ?)").bind(key, key, ts, u.id),
    ...[['fallback_webhook', 'https://elders.example/hook'], ['hatrigger:share', '{"all":true,"per":{}}'], ['reminder_time', '08:00']]
      .map(([k, v]) => db.prepare('INSERT INTO user_settings (user_id, key, value) VALUES (?, ?, ?)').bind(u.id, k, v)),
    ...[key, null].flatMap((k, i) => {
      const id = `${key}-${i}`;
      return [
        db.prepare("INSERT INTO calendar_feeds (id, user_id, name, url_enc, url_hash, host, created_at, key_id) VALUES (?, ?, 'A', '', ?, '', ?, ?)").bind(id, u.id, id, ts, k),
        db.prepare("INSERT INTO calendar_events (feed_id, user_id, title, start_at, end_at) VALUES (?, ?, 'x', ?, ?)").bind(id, u.id, ts, ts),
      ];
    }),
  ]);
  const { code } = await createLink(db, 'reset', u.id, u.id, u.email);
  expect((await callWith(openEnv, `/reset/${code}`, { method: 'POST', json: { password: 'nieuw-wachtwoord' } })).status).toBe(200);
  const count = async (sql: string) => (await db.prepare(sql).bind(u.id).first<{ n: number }>())!.n;
  return {
    keys: (await db.prepare("SELECT key FROM user_settings WHERE user_id = ? AND key != 'overdue_next' ORDER BY key").bind(u.id).all<{ key: string }>()).results.map((r) => r.key),
    feeds: await count('SELECT COUNT(*) AS n FROM calendar_feeds WHERE user_id = ?'),
    events: await count('SELECT COUNT(*) AS n FROM calendar_events WHERE user_id = ?'),
  };
}

describe('herstel van een onbevestigd account', () => {
  it('de webhook, het delen van triggers en de agenda\'s vervallen; gewone instellingen blijven', async () => {
    expect(await setup(false)).toEqual({ keys: ['reminder_time'], feeds: 0, events: 0 });
  });
  it('een bevestigd account houdt alles', async () => {
    expect(await setup(true)).toEqual({ keys: ['fallback_webhook', 'hatrigger:share', 'reminder_time'], feeds: 2, events: 2 });
  });
});
