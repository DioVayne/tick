// The invented data for the pictures of the native app in Google Play, the same scenes in Dutch and in English.
// LOCAL ONLY. The clock of the pictures is Tuesday 12 January 2027, 16:20, Europe/Amsterdam.
//   PLAY_PW=<password> node play-seed.mjs users   SQL with the people: Sam, Alex and Sanne, a set per language (sam-nl@example.test …)
//   PLAY_PW=<password> node play-seed.mjs seed <http://localhost:port>   everything else, over the API as the people themselves
//   PLAY_PW=<password> node play-seed.mjs calendars <http://localhost:port> [port]   for the week grid only, after the other screens
//     are saved: links two calendars with invented appointments, served by this script itself (it goes on until you stop it)
//   node play-seed.mjs after   SQL for what the API sets to the real time: how old the tasks of Tidy up are, when things were ticked off
import { createServer } from 'node:http';

const [what, B, PORT = '8795'] = process.argv.slice(2), PW = process.env.PLAY_PW, LANGS = ['nl', 'en'], WHO = ['Sam', 'Alex', 'Sanne'];
const id = (l, n) => `${l === 'nl' ? 'a' : 'b'}0000000-0000-4000-8000-00000000000${WHO.indexOf(n) + 1}`;
const q = (v) => `'${String(v).replaceAll("'", "''")}'`;

// Dutch, English
const T = (nl, en) => ({ nl, en });
const L = { home: T('Thuis', 'Home'), me: T('Persoonlijk', 'Personal'), work: T('Werk', 'Work'), trip: T('Weekend Ardennen', 'Weekend in the Ardennes') };
// Points in the middle of a town in each country, so the map has names in the right language.
const P = {
  shop: { name: T('Supermarkt', 'Supermarket'), nl: [52.3787, 4.8822], en: [53.9583, -1.0803] },
  home: { name: T('Thuis', 'Home'), nl: [52.3731, 4.8796], en: [53.964, -1.076] },
  diy: { name: T('Bouwmarkt', 'DIY store'), nl: [52.3664, 4.8737], en: [53.953, -1.072] },
};
const OLD = [
  [T('Schuur opruimen', 'Clean out the shed'), 'home', '2026-08-30'],
  [T('Zuurdesembrood leren bakken', 'Learn to bake sourdough'), 'me', '2026-09-14'],
  [T("Oude foto's uitzoeken", 'Sort out the old photos'), 'me', '2026-10-01'],
  [T('Fietslampje maken', 'Fix the bike light'), 'home', '2026-10-12'],
  [T('Teamwiki bijwerken', 'Update the team wiki'), 'work', '2026-10-20'],
  [T('Bibliotheekboeken terugbrengen', 'Return the library books'), 'me', '2026-10-28'],
  [T('Paspoort verlengen', 'Renew passport'), 'me', '2026-11-04'],
];
const TICKED = [[T('Handdoeken', 'Beach towels'), '2027-01-11T10:12'], [T('Huisje boeken', 'Book the cabin'), '2027-01-10T19:40']];
// title, list, day and time in January 2027, what else
const DATED = [
  [T('Tandarts bellen', 'Call the dentist'), 'me', '12T16:45'],
  [T('Papier aan de straat zetten', 'Put out the recycling'), 'home', '12T18:30', { repeat: 'FREQ=WEEKLY;BYDAY=TU' }],
  [T('Treinkaartjes boeken', 'Book train tickets'), 'me', '12T20:30'],
  [T('Sporttas inpakken', 'Pack the gym bag'), 'me', '12T21:30'],
  [T('Planten water geven', 'Water the plants'), 'home', '13T09:00', { repeat: 'FREQ=WEEKLY;BYDAY=WE' }],
  [T('Teamoverleg', 'Team meeting'), 'work', '14T09:30'],
  [T('Eten met Alex', 'Dinner with Alex'), 'me', '15T19:00'],
  [T('Verf en tape kopen', 'Buy paint and tape'), 'home', '16T10:00'],
  [T('Oma bellen', 'Call grandma'), 'me', '17T11:00'],
  [T('Auto naar de garage', 'Car to the garage'), 'home', '18T08:00'],
  [T('Nieuwe bril ophalen', 'Pick up the new glasses'), 'me', '20T11:00'],
  [T('Glazenwasser', 'Window cleaner'), 'home', '22T10:00'],
  [T('Cadeau voor Sanne', 'Present for Sanne'), 'me', '22T12:00'],
  [T('Teamdag', 'Team day'), 'work', '26T09:00'],
  [T('Jaarplanning', 'Year planning'), 'work', '28T13:00'],
  [T('Huur betalen', 'Pay the rent'), 'home', '29T09:00'],
];
// The week grid: Wednesday, Thursday and Friday next to each other. The task that gets a moment is the first one.
const PLAN = [
  [T('Fiets halen', 'Pick up bike'), 'me', '14T14:00'],
  [T('Kaart sturen', 'Send a card'), 'me', '13T13:00'],
  [T('Oven maken', 'Fix the oven'), 'home', '15T11:30'],
];
// The appointments: calendar, title, day in January 2027, from, to (no times: the whole day)
const CALENDARS = { work: T('Werk', 'Work'), me: T('Privé', 'Personal') };
const EVENTS = [
  ['work', T('Ochtendoverleg', 'Morning catch-up'), 13, '08:30', '09:30'],
  ['work', T('Klantgesprek', 'Client call'), 13, '10:30', '12:00'],
  ['work', T('Presentatie oefenen', 'Practise the talk'), 13, '14:00', '15:30'],
  ['me', T('Fysio', 'Physio'), 13, '16:30', '17:30'],
  ['me', T('Avondzwemmen', 'Evening swim'), 13, '19:00', '20:30'],
  ['work', T('Workshop planning', 'Planning workshop'), 14, '10:00', '11:30'],
  ['me', T('Lunch met Sanne', 'Lunch with Sanne'), 14, '12:30', '13:30'],
  ['work', T('Presentatie nieuwe website', 'New website talk'), 14, '15:00', '16:30'],
  ['me', T('Kapper', 'Haircut'), 14, '17:30', '18:30'],
  ['work', T('Samen ontwerpen', 'Design session'), 15, '09:00', '10:30'],
  ['work', T('Kwartaalcijfers doornemen', 'Go over the quarterly numbers'), 15, '13:00', '14:30'],
  ['me', T('Koffie met Alex', 'Coffee with Alex'), 15, '15:30', '16:30'],
  ['me', T('Hardlopen', 'Go for a run'), 15, '17:30', '18:30'],
];

const TRIP = {
  book: TICKED[1][0], towel: TICKED[0][0], car: T('Auto huren', 'Rent a car'), wood: T('Brandhout', 'Firewood'),
  map: T('Wandelkaart', 'Hiking map'), games: T('Bordspellen', 'Board games'), food: T('Boodschappen voor vrijdag', 'Groceries for Friday'),
};
const FOOD = T('- [x] Havermelk\n- [ ] Brood\n- [ ] Appels\n- [ ] Koffiebonen', '- [x] Oat milk\n- [ ] Bread\n- [ ] Apples\n- [ ] Coffee beans');

const spot = (l, p, trigger = 'enter') => ({ name: P[p].name[l], lat: P[p][l][0], lng: P[p][l][1], radius: 200, trigger });

async function people(l, names = WHO) {
  const cookies = {};
  for (const n of names) {
    const body = JSON.stringify({ email: `${n.toLowerCase()}-${l}@example.test`, password: PW });
    const login = () => fetch(B + '/login', { method: 'POST', headers: { origin: B, 'content-type': 'application/json' }, body });
    let r = await login();
    // Five logins a minute, also on a local Tick
    for (let i = 0; r.status === 429 && i < 8; i++) { await new Promise((ok) => setTimeout(ok, 10000)); r = await login(); }
    if (!r.ok) throw new Error(`login ${n} ${r.status}`);
    cookies[n] = r.headers.get('set-cookie').split(';')[0];
  }
  return async (path, method = 'GET', body = undefined, who = 'Sam') => {
    const r = await fetch(B + path, { method, headers: { origin: B, cookie: cookies[who], 'content-type': 'application/json' }, body: body && JSON.stringify(body) });
    const t = await r.text();
    if (!r.ok) throw new Error(`${method} ${path} ${r.status} ${t}`);
    return t ? JSON.parse(t) : null;
  };
}
const adder = (api, l) => (title, list, more = {}) => api('/api/tasks', 'POST', { title: title[l], list: L[list][l], ...more });
const at = (d) => `2027-01-${d}`;

async function seed(l) {
  const api = await people(l), add = adder(api, l);
  const done = (t, who) => api(`/api/tasks/${t.id}/done`, 'POST', {}, who);

  for (const k of ['home', 'me', 'work', 'trip']) await api('/api/lists', 'POST', { name: L[k][l] });
  for (const k of ['shop', 'home', 'diy']) {
    const { name, lat, lng, radius } = spot(l, k);
    await api('/api/places', 'POST', { name, lat, lng, radius });
  }
  for (const [title, list] of OLD) await add(title, list);
  for (const [title, list, day, more] of DATED) await add(title, list, { remind_at: at(day), ...more });

  // The task with the shopping list, together with Sanne
  const food = await add(T('Boodschappen doen', 'Buy groceries'), 'home', { remind_at: at('12T17:30'), description: FOOD[l] });
  await api('/api/tasks/' + food.id, 'PATCH', { pinned: true });
  await api('/api/shares', 'POST', { task_id: food.id, to_user: id(l, 'Sanne'), mode: 'shared' });
  for (const s of await api('/api/shares/incoming', 'GET', undefined, 'Sanne')) await api(`/api/shares/${s.id}/accept`, 'POST', {}, 'Sanne');

  // A task for today with subtasks
  const prep = await add(T('Overleg voorbereiden', 'Prepare the meeting'), 'work', { remind_at: at('12T19:30') });
  for (const [i, s] of [T('Agenda rondsturen', 'Send the agenda'), T('Cijfers nakijken', 'Check the numbers'), T('Slides afmaken', 'Finish the slides')].entries()) {
    const sub = await api('/api/tasks', 'POST', { title: s[l], parent_id: prep.id });
    if (i === 0) await done(sub);
  }
  // With a place: the map, and nearby in driving mode
  await add(T('Taart halen', 'Pick up the cake'), 'home', { location: spot(l, 'shop') });
  await add(T('Pakketje terugsturen', 'Return the parcel'), 'home', { location: spot(l, 'home', 'exit') });
  await add(T('Schroeven kopen', 'Buy screws'), 'home', { location: spot(l, 'diy') });

  // The shared list
  const trip = {};
  for (const [k, t] of Object.entries(TRIP)) trip[k] = await add(t, 'trip');
  for (const n of ['Alex', 'Sanne']) {
    await api('/api/shared-lists', 'POST', { name: L.trip[l], to_user: id(l, n) });
    for (const s of await api('/api/shared-lists/incoming', 'GET', undefined, n)) await api(`/api/shared-lists/${s.id}/accept`, 'POST', {}, n);
  }
  await done(trip.book);
  await done(trip.towel, 'Sanne');
  await api('/api/tasks/' + trip.car.id, 'PATCH', { claimed: true }, 'Alex');
  await api('/api/tasks/' + trip.games.id, 'PATCH', { claimed: true }, 'Sanne');
  await api('/api/tasks/' + trip.wood.id, 'PATCH', { claimed: true });
}

/** A calendar as Google or Outlook gives it. */
function ics(l, cal) {
  const day = (d) => `202701${String(d).padStart(2, '0')}`, time = (d, t) => `;TZID=Europe/Amsterdam:${day(d)}T${t.replace(':', '')}00`;
  const events = EVENTS.filter(([c]) => c === cal).map(([, title, d, from, to], i) => ['BEGIN:VEVENT', `UID:${cal}-${i}@example.test`, 'DTSTAMP:20270101T000000Z',
    `DTSTART${from ? time(d, from) : `;VALUE=DATE:${day(d)}`}`, `DTEND${from ? time(d, to) : `;VALUE=DATE:${day(d + 1)}`}`, `SUMMARY:${title[l]}`, 'END:VEVENT']);
  return ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//example.test//play//EN', ...events.flat(), 'END:VCALENDAR', ''].join('\r\n');
}

async function calendars(l) {
  const api = await people(l, ['Sam']), add = adder(api, l);
  for (const f of await api('/api/calendar/feeds')) await api('/api/calendar/feeds/' + f.id, 'DELETE');
  for (const [cal, name] of Object.entries(CALENDARS)) {
    const f = await api('/api/calendar/feeds', 'POST', { url: `http://localhost:${PORT}/${l}/${cal}.ics`, name: name[l] });
    if (f.status !== 'ok') throw new Error(`calendar ${cal}: ${f.error}`);
  }
  const there = new Set((await api('/api/tasks')).map((t) => t.title));
  for (const [title, list, day] of PLAN) if (!there.has(title[l])) await add(title, list, { remind_at: at(day) });
}

if (what === 'users') {
  const enc = new TextEncoder(), b64 = (x) => Buffer.from(x).toString('base64');
  for (const l of LANGS) for (const n of WHO) {
    const salt = crypto.getRandomValues(new Uint8Array(16));
    const key = await crypto.subtle.importKey('raw', enc.encode(PW), 'PBKDF2', false, ['deriveBits']);
    const hash = b64(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: 100000 }, key, 256));
    const row = [id(l, n), n, `${n.toLowerCase()}-${l}@example.test`, `pbkdf2$100000$${b64(salt)}$${hash}`, 'member', '2026-10-01T10:00:00Z', '2026-10-01T10:00:00Z'];
    console.log(`INSERT INTO users (id,name,email,password_hash,role,created_at,email_verified_at) VALUES (${row.map(q)});`);
  }
} else if (what === 'seed') {
  for (const l of LANGS) await seed(l);
} else if (what === 'calendars') {
  const server = createServer((q, r) => {
    const [, l, cal] = q.url.match(/^\/(nl|en)\/(work|me)\.ics$/) ?? [];
    r.writeHead(l ? 200 : 404, { 'content-type': 'text/calendar; charset=utf-8' }).end(l ? ics(l, cal) : '');
  });
  await new Promise((ok, no) => server.once('error', no).listen(Number(PORT), '127.0.0.1', ok));
  for (const l of LANGS) await calendars(l);
  console.log('the calendars are linked; stop this script when the screens are saved');
} else if (what === 'after') {
  const both = (t) => LANGS.map((l) => q(t[l])).join(',');
  console.log(`UPDATE tasks SET created_at = '2027-01-11T09:00:00.000Z';`);
  for (const [t, , day] of OLD) console.log(`UPDATE tasks SET created_at = '${day}T09:00:00.000Z' WHERE title IN (${both(t)});`);
  console.log(`UPDATE tasks SET done_at = '2027-01-11T08:30:00.000Z' WHERE done_at IS NOT NULL;`);
  for (const [t, at] of TICKED) console.log(`UPDATE tasks SET done_at = '${at}:00.000Z' WHERE title IN (${both(t)}) AND done_at IS NOT NULL;`);
} else throw new Error('users, seed, calendars or after');
