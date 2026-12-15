// Q-62: agenda koppelen zonder OAuth makkelijker: verkeerde links herkennen, de korte link /cal en de QR-code.
import { env } from 'cloudflare:workers';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { callAs, callWith, createUser } from './helpers';
import { checkCalUrl, errorHint, pickUrl } from '../public/calurl.js';
import { qrMatrix } from '../public/qr.js';
import { translate } from '../public/i18n.js';

describe('herkent een verkeerd geplakt agenda-adres', () => {
  const cases: [string, string | null][] = [
    // Google
    ['https://calendar.google.com/calendar/ical/sam%40gmail.com/private-0123456789abcdef/basic.ics', null],
    ['https://calendar.google.com/calendar/ical/sam%40gmail.com/public/basic.ics', 'calurl.google_public'],
    ['https://calendar.google.com/calendar/ical/nl.dutch%23holiday%40group.v.calendar.google.com/public/basic.ics', 'calurl.google_public'],
    ['https://calendar.google.com/calendar/embed?src=sam%40gmail.com&ctz=Europe%2FAmsterdam', 'calurl.google_embed'],
    ['https://calendar.google.com/calendar/u/0/embed?src=sam%40gmail.com', 'calurl.google_embed'],
    ['https://calendar.google.com/calendar/u/0?cid=c2FtQGdtYWlsLmNvbQ', 'calurl.google_share'],
    ['https://calendar.google.com/calendar/r?cid=c2FtQGdtYWlsLmNvbQ', 'calurl.google_share'],
    ['https://calendar.google.com/calendar/r', 'calurl.google_page'],
    ['https://calendar.google.com/calendar/u/0/r/settings/calendar/c2Ft', 'calurl.google_page'],
    ['https://calendar.app.google/AbCdEf', 'calurl.google_share'],
    ['https://meet.google.com/abc-defg-hij', 'calurl.meeting'],
    // Outlook
    ['https://outlook.office365.com/owa/calendar/abc@example.com/def/calendar.ics', null],
    ['https://outlook.live.com/owa/calendar/00000000-0000-0000-0000-000000000000/abc/cid-XYZ/calendar.ics', null],
    ['https://outlook.office365.com/owa/calendar/abc@example.com/def/calendar.html', 'calurl.outlook_html'],
    ['https://outlook.live.com/calendar/0/options/calendar/SharedCalendars', 'calurl.outlook_page'],
    ['https://outlook.office.com/calendar/view/week', 'calurl.outlook_page'],
    ['https://teams.microsoft.com/l/meetup-join/19%3ameeting', 'calurl.meeting'],
    // iCloud
    ['webcal://p52-caldav.icloud.com/published/2/MTIzNDU2Nzg5', 'calurl.icloud_public'],
    ['https://www.icloud.com/calendar/', 'calurl.icloud_page'],
    // Andere agenda's en geen adres
    ['webcal://calendar.example.test/x.ics', null],
    ['https://cloud.example.test/remote.php/dav/public-calendars/abc?export', null],
    ['sam@gmail.com', 'calurl.email'],
    ['calendar.google.com/calendar/ical/sam%40gmail.com/private-x/basic.ics', 'calurl.no_scheme'],
    ['mijn agenda', 'calurl.not_url'],
    ['http://calendar.example.test/x.ics', 'calurl.http'],
    ['http://localhost:8787/x.ics', null],
  ];
  it.each(cases)('%s', (url, key) => {
    expect(checkCalUrl(url)?.key ?? null).toBe(key);
  });

  it('weet hoe erg het is: nooit (stop), misschien (warn) of goed met een opmerking (info)', () => {
    expect(checkCalUrl('https://calendar.google.com/calendar/embed?src=x')?.level).toBe('stop');
    expect(checkCalUrl('https://calendar.google.com/calendar/ical/x/public/basic.ics')?.level).toBe('warn');
    expect(checkCalUrl('webcal://p01-caldav.icloud.com/published/2/abc')?.level).toBe('info');
    expect(checkCalUrl('')).toBeNull();
  });

  it('maakt van de HTML-link van Outlook de ICS-link', () => {
    expect(checkCalUrl('https://outlook.office365.com/owa/calendar/a@b.nl/c/reachcalendar.html')?.fix)
      .toBe('https://outlook.office365.com/owa/calendar/a@b.nl/c/reachcalendar.ics');
  });

  it('haalt het adres uit geplakte tekst', () => {
    expect(pickUrl('Geheim adres in iCal-indeling https://calendar.google.com/calendar/ical/x/private-y/basic.ics '))
      .toBe('https://calendar.google.com/calendar/ical/x/private-y/basic.ics');
    expect(pickUrl('(webcal://p1-caldav.icloud.com/published/2/abc).')).toBe('webcal://p1-caldav.icloud.com/published/2/abc');
    expect(pickUrl('  https://a.test/1.ics https://a.test/2.ics ')).toBe('https://a.test/1.ics https://a.test/2.ics');
  });

  it('elke uitleg bestaat in het Engels en het Nederlands', () => {
    for (const [url, key] of cases) {
      if (!key) continue;
      expect(translate('en', key), url).not.toBe(key);
      expect(translate('nl', key), url).not.toBe(key);
    }
  });

  it('geeft bij een ophaalfout de uitleg van de aanbieder', () => {
    expect(errorHint('calendar.google.com', 'http:404')).toBe('calurl.err_google');
    expect(errorHint('outlook.office365.com', 'not_ics')).toBe('calurl.err_outlook');
    expect(errorHint('p52-caldav.icloud.com', 'http:403')).toBe('calurl.err_icloud');
    expect(errorHint('calendar.google.com', 'timeout')).toBeNull();
    expect(errorHint('calendar.example.test', 'http:404')).toBeNull();
  });
});

describe('de server weigert een link die nooit een agenda is', () => {
  beforeEach(() => { vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('nee', { status: 404 })); });
  afterEach(() => vi.restoreAllMocks());

  it('Google insluiten en de HTML-link van Outlook: 400 met de uitleg', async () => {
    const u = await createUser();
    for (const [url, key] of [
      ['https://calendar.google.com/calendar/embed?src=sam%40gmail.com', 'calurl.google_embed'],
      ['https://outlook.office365.com/owa/calendar/a@b.nl/c/calendar.html', 'calurl.outlook_html'],
    ]) {
      const res = await callAs(u.cookie, '/api/calendar/feeds', { method: 'POST', json: { url } });
      expect(res.status).toBe(400);
      expect(await res.json()).toMatchObject({ key });
    }
  });

  it('Googles openbare adres mag wel (je agenda kan openbaar zijn)', async () => {
    const u = await createUser();
    const res = await callAs(u.cookie, '/api/calendar/feeds', { method: 'POST', json: { url: 'https://calendar.google.com/calendar/ical/x/public/basic.ics' } });
    expect(res.status).toBe(201);
  });
});

describe('de korte link /cal', () => {
  it('opent Instellingen › Agenda\'s, ook na het inloggen', async () => {
    const u = await createUser();
    const res = await callAs(u.cookie, '/cal', { redirect: 'manual' });
    expect(res.status).toBe(302);
    expect(res.headers.get('location')).toBe('/?settings=calendar');
    const out = await callWith(env, '/cal', { accept: 'text/html' });
    expect(out.status).toBe(302);
    expect(out.headers.get('location')).toBe('/login?next=%2Fcal');
  });
});

// ---------- QR: zelf teruglezen volgens de norm (ISO 18004), los van de encoder ----------

function gfMul(x: number, y: number) {
  let z = 0;
  for (let i = 7; i >= 0; i--) { z = (z << 1) ^ ((z >>> 7) * 0x11d); z ^= ((y >>> i) & 1) * x; }
  return z;
}
/** Een blok (data + foutcorrectie) is goed als de syndromen S_i = c(α^i) voor i < ecc allemaal 0 zijn. */
function syndromesZero(block: number[], ecc: number) {
  let a = 1;
  for (let i = 0; i < ecc; i++) {
    let s = 0;
    for (const c of block) s = gfMul(s, a) ^ c;
    if (s) return false;
    a = gfMul(a, 2);
  }
  return true;
}

const ECC = [0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24];
const BLK = [0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10];

function decode(m: boolean[][]) {
  const n = m.length;
  const ver = (n - 17) / 4;
  // Welke modules bij de vaste patronen horen.
  const fn = m.map((r) => r.map(() => false));
  const box = (x0: number, y0: number, w: number, h: number) => {
    for (let y = y0; y < y0 + h; y++) for (let x = x0; x < x0 + w; x++) if (x >= 0 && y >= 0 && x < n && y < n) fn[y][x] = true;
  };
  box(0, 0, 9, 9); box(n - 8, 0, 8, 9); box(0, n - 8, 9, 8); // zoekers, scheiding en formaat
  box(6, 0, 1, n); box(0, 6, n, 1); // timing
  if (ver >= 7) { box(n - 11, 0, 3, 6); box(0, n - 11, 6, 3); }
  const pos = ver === 1 ? [] : (() => {
    const num = Math.floor(ver / 7) + 2;
    const step = ver === 32 ? 26 : Math.ceil((ver * 4 + 4) / (num * 2 - 2)) * 2;
    const out = [6];
    for (let p = n - 7; out.length < num; p -= step) out.splice(1, 0, p);
    return out;
  })();
  const last = pos.length - 1;
  pos.forEach((cy, i) => pos.forEach((cx, j) => {
    if ((i === 0 && j === 0) || (i === 0 && j === last) || (i === last && j === 0)) return; // onder een zoeker
    box(cx - 2, cy - 2, 5, 5);
  }));
  // Formaat (rond de zoeker linksboven), gecontroleerd tegen alle 32 geldige codes.
  let raw = 0;
  const fmtPos: [number, number][] = [[8, 0], [8, 1], [8, 2], [8, 3], [8, 4], [8, 5], [8, 7], [8, 8], [7, 8], [5, 8], [4, 8], [3, 8], [2, 8], [1, 8], [0, 8]];
  fmtPos.forEach(([x, y], i) => { if (m[y][x]) raw |= 1 << i; });
  let fmt = -1;
  for (let d = 0; d < 32; d++) {
    let r = d;
    for (let i = 0; i < 10; i++) r = (r << 1) ^ ((r >>> 9) * 0x537);
    if ((((d << 10) | r) ^ 0x5412) === raw) fmt = d;
  }
  expect(fmt, 'formaatbits').toBeGreaterThanOrEqual(0);
  expect(fmt >> 3, 'foutcorrectie M').toBe(0);
  const mask = fmt & 7;
  const masks = [(x: number, y: number) => (x + y) % 2 === 0, (_: number, y: number) => y % 2 === 0, (x: number) => x % 3 === 0,
    (x: number, y: number) => (x + y) % 3 === 0, (x: number, y: number) => (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0,
    (x: number, y: number) => ((x * y) % 2) + ((x * y) % 3) === 0, (x: number, y: number) => (((x * y) % 2) + ((x * y) % 3)) % 2 === 0,
    (x: number, y: number) => (((x + y) % 2) + ((x * y) % 3)) % 2 === 0];
  // Zigzag van rechtsonder naar boven, kolomparen, kolom 6 overslaan.
  const bits: number[] = [];
  let upward = true;
  for (let col = n - 1; col > 0; col -= 2) {
    if (col === 6) col--;
    for (let k = 0; k < n; k++) {
      const y = upward ? n - 1 - k : k;
      for (const x of [col, col - 1]) if (!fn[y][x]) bits.push((m[y][x] !== masks[mask](x, y)) ? 1 : 0);
    }
    upward = !upward;
  }
  const total = Math.floor(bits.length / 8);
  const words: number[] = [];
  for (let i = 0; i < total; i++) words.push(bits.slice(i * 8, i * 8 + 8).reduce((a, b) => (a << 1) | b, 0));
  // Uit elkaar halen: eerst de data om en om (korte blokken hebben er één minder), dan de foutcorrectie.
  const nb = BLK[ver], ecc = ECC[ver];
  const dataTotal = total - nb * ecc;
  const short = nb - (dataTotal % nb), shortLen = Math.floor(dataTotal / nb);
  const blocks: number[][] = Array.from({ length: nb }, () => []);
  let k = 0;
  for (let i = 0; i <= shortLen; i++) for (let b = 0; b < nb; b++) if (i < shortLen || b >= short) blocks[b].push(words[k++]);
  const data = blocks.flat();
  for (let i = 0; i < ecc; i++) for (let b = 0; b < nb; b++) blocks[b].push(words[k++]);
  for (const b of blocks) expect(syndromesZero(b, ecc), 'Reed-Solomon').toBe(true);
  // Byte-modus: 0100, lengte, bytes.
  const dbits = data.flatMap((w) => Array.from({ length: 8 }, (_, i) => (w >>> (7 - i)) & 1));
  const read = (from: number, len: number) => dbits.slice(from, from + len).reduce((a, b) => (a << 1) | b, 0);
  expect(read(0, 4), 'byte-modus').toBe(4);
  const lenBits = ver <= 9 ? 8 : 16;
  const len = read(4, lenBits);
  const out = Array.from({ length: len }, (_, i) => read(4 + lenBits + i * 8, 8));
  return { ver, text: new TextDecoder().decode(new Uint8Array(out)) };
}

describe('QR-code', () => {
  it.each([
    'https://tick.example.test/cal',
    'https://app.ticktodo.nl/cal',
    'a',
    `https://tick.example.test/${'é'.repeat(40)}`,
    `https://tick.example.test/${'x'.repeat(150)}`,
    `https://tick.example.test/${'y'.repeat(300)}`,
  ])('leest %s terug', (text) => {
    const m = qrMatrix(text);
    expect(decode(m).text).toBe(text);
    // Zoekpatroon linksboven: 7×7 donkere rand, licht, 3×3 donker.
    expect([0, 1, 2, 3, 4, 5, 6].map((i) => m[0][i])).toEqual(Array(7).fill(true));
    expect([m[1][1], m[2][2], m[3][3]]).toEqual([false, true, true]);
  });

  it('een link naar deze Tick past in een kleine code', () => {
    expect(decode(qrMatrix('https://tick.example.test/cal')).ver).toBeLessThanOrEqual(3);
  });

  it('te lang geeft een fout', () => {
    expect(() => qrMatrix('x'.repeat(600))).toThrow();
  });
});
