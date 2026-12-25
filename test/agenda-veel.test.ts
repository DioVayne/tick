import { env } from 'cloudflare:workers';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { cronSteps } from '../src/index';
import { sealUrl } from '../src/calendar';
import { installPrefsFrom } from '../src/prefs';
import { createUser } from './helpers';
import { betweenEnv } from './tussendoor';

afterEach(() => vi.restoreAllMocks());
const START = Date.parse('2031-01-01T10:00:00Z');
const ICS = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'BEGIN:VEVENT', 'UID:1', 'SUMMARY:Overleg', 'DTSTART:20310105T100000Z', 'DTEND:20310105T110000Z', 'END:VEVENT', 'END:VCALENDAR'].join('\r\n');

describe('veel gekoppelde agenda\'s', () => {
  it('120 agenda\'s zijn binnen een uur allemaal ververst, elk één keer, met weinig schrijfacties', async () => {
    const u = await createUser();
    for (let i = 0; i < 120; i++) {
      const id = crypto.randomUUID();
      await env.DB.prepare("INSERT INTO calendar_feeds (id, user_id, name, url_enc, url_hash, host, created_at) VALUES (?, ?, '', ?, ?, '', ?)")
        .bind(id, u.id, await sealUrl(env, id, `https://cal.invalid/${i}`), id, new Date(START).toISOString()).run();
    }
    let clock = START;
    vi.spyOn(Date, 'now').mockImplementation(() => clock);
    const urls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => { urls.push(String(input)); return new Response(ICS); });
    const { env: e, rows } = betweenEnv();
    const hour = async () => {
      urls.length = 0;
      rows.written = 0;
      for (let m = 0; m < 60; m++, clock += 60_000) {
        for (const [name, run] of cronSteps(e, installPrefsFrom(env), clock)) if (name === 'agenda') await run();
      }
      return { fetched: urls.length, different: new Set(urls).size, written: rows.written };
    };
    expect(await hour()).toMatchObject({ fetched: 120, different: 120 });
    clock += 60_000;
    // Het tweede uur is er niets veranderd: per agenda alleen het tijdstip van ophalen (de rij en de index).
    const second = await hour();
    expect(second).toMatchObject({ fetched: 120, different: 120 });
    expect(second.written).toBeLessThanOrEqual(120 * 2);
  });

  it('twee crons tegelijk halen een agenda één keer op', async () => {
    const u = await createUser();
    const id = crypto.randomUUID();
    await env.DB.prepare("UPDATE calendar_feeds SET fetched_at = '2999-01-01T00:00:00.000Z'").run();
    await env.DB.prepare("INSERT INTO calendar_feeds (id, user_id, name, url_enc, url_hash, host, created_at) VALUES (?, ?, '', ?, ?, '', ?)")
      .bind(id, u.id, await sealUrl(env, id, 'https://cal.invalid/een'), id, new Date().toISOString()).run();
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response(ICS));
    const step = () => cronSteps(env, installPrefsFrom(env), START).find(([n]) => n === 'agenda')![1]();
    await Promise.all([step(), step()]);
    expect(spy).toHaveBeenCalledTimes(1);
  });
});
