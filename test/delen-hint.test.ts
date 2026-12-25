import { afterEach, describe, expect, it } from 'vitest';
import { STRINGS } from '../public/i18n.js';
import { sharedPeople, state } from '../public/store.js';

// Q-95: delen stopt niet als je een telefoon of sleutel intrekt. De pagina zegt dat dan, met wie je deelt, uit wat ze
// al heeft: geen verzoek bij het openen van Instellingen.

const VIEW = Object.values(import.meta.glob<string>('../public/settingsview.js', { query: '?raw', import: 'default', eager: true }))[0];
const ME = 'ik';
const sam = { id: ME, name: 'Sam' };
const task = (o: object) => ({ id: crypto.randomUUID(), title: 'Melk', list: 'Inbox', parent_id: null, done: false, ...o });
const list = (name: string, shared: object | null) => ({ id: name, name, shared });
const fill = (o: { open?: object[]; done?: object[]; sharedDone?: object[]; lists?: object[] }) => Object.assign(state, { open: [], done: [], sharedDone: [], serverLists: [], ...o, ...(o.lists ? { serverLists: o.lists } : {}) });

afterEach(() => { fill({}); });

describe('met wie je deelt', () => {
  it('niemand: een lege lijst, dus geen melding', () => {
    fill({ open: [task({}), task({ copies: { members: [{ name: 'Alex' }] } })], lists: [list('Huis', null)] }); // een kopie geeft geen toegang
    expect(sharedPeople(ME)).toEqual([]);
  });

  it('uit taken en lijsten, ook openstaande uitnodigingen en wie iets met jou deelt, één keer en zonder jezelf', () => {
    fill({
      open: [
        task({ share: { mine: true, owner: sam, members: [{ user_id: 'a', name: 'Alex', status: 'accepted' }, { user_id: 'mail:1', name: 'onbekend@example.com', status: 'pending' }] } }),
        task({ share: { mine: false, owner: { id: 's', name: 'Sanne' }, members: [{ user_id: ME, name: 'Sam', status: 'accepted' }] } }),
      ],
      lists: [list('Vakantie', { mine: true, owner: sam, members: [{ user_id: 'a', name: 'Alex', status: 'accepted' }, { user_id: 'b', name: 'Bo', status: 'pending' }] })],
    });
    expect(sharedPeople(ME)).toEqual(['Alex', 'Bo', 'onbekend@example.com', 'Sanne']);
  });

  it('twee mensen met dezelfde naam blijven twee', () => {
    fill({ lists: [list('X', { mine: true, owner: sam, members: [{ user_id: 'a', name: 'Alex', status: 'accepted' }, { user_id: 'b', name: 'Alex', status: 'accepted' }] })] });
    expect(sharedPeople(ME)).toEqual(['Alex', 'Alex']);
  });
});

describe('de pagina', () => {
  it('kijkt alleen na het intrekken van een sleutel die kan delen, en alleen als er iemand is', () => {
    expect(VIEW.match(/sharingHint\(\)/g)).toHaveLength(2); // de functie en die ene aanroep
    expect(VIEW).toContain("if (k.kind === 'full') await sharingHint();");
    expect(VIEW).toMatch(/if \(!people\.length\) return;/);
  });
  it('zegt eerlijk wat "Elders uitloggen" niet doet', () => {
    for (const l of ['en', 'nl'] as const) {
      const s = STRINGS[l] as Record<string, string>;
      for (const key of ['set.logout_others_note', 'set.logout_others_done', 'set.pw_changed']) expect(s[key], `${l} ${key}`).toMatch(l === 'en' ? /phones?.*key/i : /telefoons?.*sleutel/i);
    }
  });
});
