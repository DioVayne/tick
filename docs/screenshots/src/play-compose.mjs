// Frames the raw screens of the native app for Google Play: 1080 × 1920 pictures and the 1024 × 500 feature graphic,
// PNG without transparency. On Windows 11 (for the font of the headings), in a folder with playwright and sharp (see README.md):
//   node play-compose.mjs <repo> <folder with nl-<name>.png and en-<name>.png> <out>
// <out> gets nl/ and en/.
import { chromium } from 'playwright';
import { pathToFileURL } from 'node:url';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import sharp from 'sharp';

const [repo, raw, out] = process.argv.slice(2);
const file = (p) => pathToFileURL(resolve(p)).href;

const SHOTS = {
  nl: {
    '1-home': ['Alles in één oogopslag', 'Lijsten, subtaken en wat er vandaag moet'],
    '2-groceries': ['Op tijd herinnerd', 'Met notities, afvinklijstjes en samen delen'],
    '3-location': ['…of op de juiste plek', 'Een seintje als je bij de winkel aankomt'],
    '4-shared': ['Samen regelen', 'Deel een lijst en zie wie wat oppakt'],
    '5-calendar': ['Je maand in één overzicht', 'Alle taken met een datum in de kalender'],
    '6-manager': ['Een opgeruimde lijst', 'De Tickmanager loopt oude taken met je langs'],
    '7-driving': ['Rustig onderweg', 'Rijmodus: groter en eenvoudiger als je rijdt'],
    '8-settings': ['Precies zoals jij wilt', 'Instellingen in duidelijke groepen'],
  },
  en: {
    '1-home': ['All your tasks at a glance', 'Lists, subtasks and what’s due today'],
    '2-groceries': ['Reminded at the right time', 'With notes, checklists and sharing in one place'],
    '3-location': ['…or at the right place', 'A nudge when you arrive at the shop'],
    '4-shared': ['Do it together', 'Share a list and see who takes what'],
    '5-calendar': ['Your month in one view', 'Every task with a date in the calendar'],
    '6-manager': ['A list that stays tidy', 'The Tickmanager walks you through old tasks'],
    '7-driving': ['Calm on the road', 'Driving mode: bigger and simpler while you drive'],
    '8-settings': ['Just the way you like it', 'Settings in clear groups'],
  },
};
const FEATURE = {
  nl: ['Taken en herinneringen,|samen', 'Op het juiste moment of de juiste plek.|Gedeeld met wie je het samen regelt.'],
  en: ['Tasks and reminders,|together', 'At the right time or place. Shared with the|people you get things done with.'],
};

async function top(path) {
  const { data } = await sharp(path).removeAlpha().extract({ left: 20, top: 134, width: 1, height: 1 }).raw().toBuffer({ resolveWithObject: true });
  return [...data].map((v) => v.toString(16).padStart(2, '0')).join('');
}

const browser = await chromium.launch(process.env.TICK_CHANNEL ? { channel: process.env.TICK_CHANNEL } : {});
const page = await browser.newPage();
async function render(name, size, query, imgs) {
  await page.setViewportSize(size);
  const bar = (await Promise.all(imgs.map(top))).join(',');
  const params = new URLSearchParams({ ...query, bar });
  imgs.forEach((p, i) => params.set(i ? 'img' + (i + 1) : 'img', file(p)));
  await page.goto(`${file(`${repo}/docs/screenshots/src/play.html`)}?${params}`);
  await page.waitForFunction(() => [...document.images].every((i) => i.complete && i.naturalWidth > 0));
  if (!(await page.evaluate(() => { const c = document.createElement('canvas').getContext('2d'); const w = (f) => { c.font = `700 81px ${f}`; return c.measureText('Tick').width; }; return w("'Segoe UI Variable Display', monospace") !== w('monospace'); }))) throw new Error('no font Segoe UI Variable Display: run this on Windows 11');
  writeFileSync(`${out}/${name}`, await sharp(await page.screenshot()).removeAlpha().png({ compressionLevel: 9 }).toBuffer());
  console.log(name);
}
for (const lang of ['nl', 'en']) {
  mkdirSync(`${out}/${lang}`, { recursive: true });
  const img = (n) => `${raw}/${lang}-${n}.png`;
  for (const [n, [h, s]] of Object.entries(SHOTS[lang])) await render(`${lang}/screenshot-${n}.png`, { width: 1080, height: 1920 }, { type: 'shot', h, s }, [img(n)]);
  const [h, s] = FEATURE[lang];
  await render(`${lang}/feature-graphic.png`, { width: 1024, height: 500 }, { type: 'feature', h, s, logo: file(`${repo}/store/google-play/icon-512.png`) }, [img('1-home'), img('4-shared')]);
}
await browser.close();
