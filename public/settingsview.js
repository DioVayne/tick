// Instellingenpagina: een eigen weergave in de middenkolom (#main), met een eigen stap in de geschiedenis zodat
// terug (ook de Android-terugknop) en Esc hem sluiten. 📱-delen gelden voor dit apparaat en werken offline;
// 🏠-delen gelden voor de hele installatie en tonen offline de laatst bekende waarde, uitgeschakeld.
import { demoAdminRow } from './demoadmin.js';
import { paintHaSettings } from './hatriggersettings.js';
import { Offline, holdLogin, request } from './api.js';
import { appVersion, connectApp, isInApp, logoutPhone, openPhoneCalendars, openPhoneSettings } from './androidapp.js';
import { finish, isNative, workerReg } from './native.js';
import { phoneCalOffer } from './applink.js';
import { ask, askPassword } from './dialog.js';
import { conceal, reveal as revealPw, sameCheck } from './pwreveal.js'; // reveal: hier al de naam voor een sectie openen
import { icon } from './icons.js';
import { dateLocale, errorText, t } from './i18n.js';
import { logoutFlow, phoneLogout } from './logout.js';
import { disablePush, forgetPush, pushState, resubscribeLocale, turnOnAndTest } from './push.js';
import { getTimeZone, setDefaultTime, setTimeZone, setWeekStart } from './repeat.js';
import { DAY_RESET } from './lapse.js';
import { $, el, render, toast } from './render.js';
import CONFIG, { setLanguage } from './settings.js';
import { closeDrawer } from './sidebar.js';
import { flushPending } from './detail.js';
import { SETTINGS_CACHE as CACHE_KEY, load, sendAll, sharedPeople, tellAccountChange } from './store.js';
import { blockedPeople, reportsOn, unblock } from './report.js';
import { clearAll } from './db.js';
import { forgetCachedConfig, unlinkSecret } from './next.js';
import { fmtSize, prepare } from './attachments.js';
import { formatRadius, loadPlaces } from './places.js';
import { editPlace } from './map.js';
import { timeButton } from './timepicker.js';
import { badgeOff, setBadgeOff } from './badge.js';
import { setDriveMode } from './driveview.js';
import { celebrate, celebration, warmUp } from './celebrate.js';
import { reloadBusy } from './agenda.js';
import { colorKey, feedSources, pickedHex, SOURCE_COLORS } from './agendagrid.js';
import { openMenu } from './steps.js';
import { calHelp, linkCheck } from './calhelp.js';
import { errorHint } from './calurl.js';
import { summarize } from './accounts.js';
import { accountsPage } from './accountsview.js';
import { readySign } from './setready.js';
import { newsBlock } from './whatsnew.js';
import { importRows } from './importview.js';
import { returnRefresher } from './calreturn.js';
import { aiFeatures, paintAiSettings } from './aifeatures.js'; // voicetasks, makesmaller, aiduration
import { paintUpdate, versionText } from './update.js';

const RECENT_MS = 7 * 86_400_000;
const MIN_PASSWORD = 8;
// Noodroute als het wachtwoord kwijt is (staat ook in SETUP.md); een commando, geen tekst om te vertalen.
const RESCUE = `npx wrangler d1 execute DB --remote --command "UPDATE users SET password_hash = NULL WHERE role = 'admin'"`;
const ENV_SECRET = { 'env-api': 'API_TOKEN', 'env-inbox': 'INBOX_TOKEN' };

/** @typedef {{ timeZone: string, reminderTime: string, overdueTime: string | null, dayReset: string, weekStart: 'mon' | 'sun', defaultLocale: 'en' | 'nl', fallbackWebhook: string | null, fallbackFromEnv: boolean, fallbackOverride: boolean, fallbackEnvSet: boolean, background: string | null, driveMode: boolean, tickmanager: boolean, reviewNewDays: number, reviewSeenDays: number, celebration?: string }} Settings */

const S = {
  open: false,
  /** @type {HTMLElement | null} */ root: null,
  /** @type {Settings | null} */ settings: null,
  online: false,
  loaded: false, // de eerste poging om de instellingen op te halen is klaar
  /** @type {ServiceWorkerRegistration | null} */ reg: null,
  /** getReg is klaar (ook als er geen service worker is): dan mag paintHome de meldingen tekenen. */ regChecked: false,
  /** @type {Record<string, HTMLElement>} */ parts: {},
  /** @type {ReturnType<typeof readySign> | null} */ ready: null, // Q-119: data-ready op de pagina, zie build
  /** @type {{ name: string, email: string | null } | null} */ account: null, // null: nog niet van de server
  /** @type {{ id: string, name: string }[]} */ blocked: [], // openbare Tick: wie je blokkeerde
  /** @type {'main' | 'accounts'} */ view: 'main', // accounts: de accountpagina (#/accounts, accountsview.js)
  stacked: false, // de accountpagina kwam als eigen stap bovenop de instellingen: sluiten gaat twee stappen terug
  single: false, // Q-95: als webpagina in de native app staat er maar één blok (zie single)
};

// ---------- kleine hulpjes ----------

const storeGet = (key) => { try { return localStorage.getItem(key); } catch { return null; } };
const storeSet = (key, value) => {
  try { if (value === null) localStorage.removeItem(key); else localStorage.setItem(key, value); } catch { /* geen opslag */ }
};

const fmtDate = (iso) => new Date(iso).toLocaleDateString(dateLocale(), { day: 'numeric', month: 'short', year: 'numeric', timeZone: getTimeZone() });
const fmtNum = (n) => Number(n).toLocaleString(dateLocale());

/** "3 minuten geleden", "gisteren"; ouder dan een maand: de datum. */
function ago(iso) {
  const s = (Date.parse(iso) - Date.now()) / 1000;
  const a = Math.abs(s);
  const rtf = new Intl.RelativeTimeFormat(dateLocale(), { numeric: 'auto' });
  if (a < 3600) return rtf.format(Math.round(s / 60) || 0, 'minute');
  if (a < 86_400) return rtf.format(Math.round(s / 3600), 'hour');
  if (a < 30 * 86_400) return rtf.format(Math.round(s / 86_400), 'day');
  return fmtDate(iso);
}

const recent = (iso) => !!iso && Date.now() - Date.parse(iso) < RECENT_MS;
const offlineText = (e) => (e instanceof Offline ? t('set.online_only') : e.message);

/**
 * Korte naam voor een browser uit zijn user-agent, bijvoorbeeld "Chrome op Windows". Heuristiek, geen garantie.
 * @param {string} userAgent
 */
export function deviceName(userAgent) {
  const ua = String(userAgent || '');
  const browser = /Edg(e|A|iOS)?\//.test(ua) ? 'Edge'
    : /OPR\/|Opera/.test(ua) ? 'Opera'
    : /SamsungBrowser/.test(ua) ? 'Samsung Internet'
    : /Firefox\/|FxiOS/.test(ua) ? 'Firefox'
    : /Chrome\/|CriOS/.test(ua) ? 'Chrome'
    : /Safari\//.test(ua) ? 'Safari'
    : '';
  const os = /Android/.test(ua) ? 'Android'
    : /iPhone|iPod/.test(ua) ? 'iPhone'
    : /iPad/.test(ua) ? 'iPad'
    : /Windows/.test(ua) ? 'Windows'
    : /CrOS/.test(ua) ? 'ChromeOS'
    : /Mac OS X|Macintosh/.test(ua) ? 'macOS'
    : /Linux/.test(ua) ? 'Linux'
    : '';
  if (browser && os) return t('set.device_name', { browser, os });
  return browser || os || t('set.browser_unknown');
}

/** De statusbalk van de PWA kleurt mee met de achtergrond. */
function syncThemeColor() {
  const meta = /** @type {HTMLMetaElement | null} */ ($('meta[name="theme-color"]'));
  if (meta) meta.content = getComputedStyle(document.documentElement).getPropertyValue('--bg').trim();
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', syncThemeColor);
syncThemeColor();

/** De service worker; nog niet geregistreerd (eerste start, net bijgewerkt) dan hooguit 5 s wachten tot hij klaar is. */
const getReg = () => workerReg(navigator.serviceWorker);

// ---------- bouwstenen ----------

const note = (text) => el('small', { class: 'set-note' }, text);

/**
 * Een regel: links de omschrijving (met eventueel een toelichting), rechts de bediening; `below` komt over de hele
 * breedte eronder en hoort bij de regel (bv. het voorbeeld bij Ruimte tussen taken).
 */
const row = (label, control, sub, below) => el('div', { class: 'set-row' },
  el('div', { class: 'set-label' }, label || null, sub ? note(sub) : null),
  control ? el('div', { class: 'set-control' }, control) : null,
  below ?? null);

const btn = (label, onclick, { kind = 'ghost', disabled = false } = {}) =>
  el('button', { type: 'button', class: `set-btn ${kind}`, disabled, onclick }, label);

/** Knoppenrij waarvan er één gekozen is. */
function seg(label, options, current, onPick, disabled = false) {
  const wrap = el('div', { class: 'set-seg', role: 'group', 'aria-label': label });
  for (const [value, text] of options) {
    const b = el('button', {
      type: 'button', 'aria-pressed': String(value === current), disabled,
      onclick: () => {
        for (const x of wrap.children) x.setAttribute('aria-pressed', String(x === b));
        onPick(value);
      },
    }, text);
    wrap.append(b);
  }
  return wrap;
}

function select(label, options, current, onChange, disabled = false) {
  const s = /** @type {HTMLSelectElement} */ (el('select', { class: 'set-select', 'aria-label': label, disabled, onchange: () => onChange(s.value) },
    ...options.map(([value, text]) => el('option', { value, selected: value === current }, text))));
  return s;
}

/**
 * Een uitklapbaar blok met icoon en titel; dicht als de pagina opengaat. De inhoud staat in een eigen deel dat apart
 * opnieuw getekend kan worden; `extra` komt onder dat deel (bijvoorbeeld tussenkopjes met hun eigen delen).
 */
function block(name, title, part, sub, ...extra) {
  const body = el('div', { class: 'set-body' });
  S.parts[part] = body;
  const subEl = el('span', { class: 'set-sub' }, sub ?? '');
  S.parts[`${part}-sub`] = subEl;
  return el('details', { class: 'set-block' },
    el('summary', {}, el('span', { class: 'set-icon' }, icon(name)), el('span', { class: 'set-title' }, title), subEl),
    el('div', { class: 'set-content' }, body, ...extra));
}

/** Een groep blokken onder een klein kopje. */
const group = (label, ...blocks) => el('section', { class: 'set-group', 'aria-label': label },
  el('h2', { class: 'set-group-h' }, label), el('div', { class: 'set-list' }, ...blocks.filter(Boolean)));

const paint = (part, ...nodes) => S.parts[part]?.replaceChildren(...nodes.flat().filter(Boolean));

/** Dit deel laadt tot `work` klaar is; zolang heeft de pagina geen data-ready als het blok open is (Q-119). */
const track = (part, work) => S.ready?.track(part, work) ?? work;
/** Een functie die een deel ophaalt en tekent, met `track` eromheen. */
const tracked = (part, run) => () => track(part, run());

/**
 * Dialoog met eigen inhoud (zelfde vorm als ask in dialog.js). Een knop-value die een functie is, wordt bij het
 * klikken uitgerekend; geeft die undefined, dan blijft de dialoog open. Enter in een invoerveld kiest de eerste knop.
 */
function modal({ title, body, buttons }) {
  return new Promise((resolve) => {
    let settled = false;
    const pick = (b) => {
      const value = typeof b.value === 'function' ? b.value() : b.value;
      if (value !== undefined) finish(value);
    };
    const finish = (value) => {
      if (settled) return;
      settled = true;
      if (dialog.open) dialog.close();
      dialog.remove();
      resolve(value);
    };
    const dialog = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'dialog', 'aria-labelledby': 'dialog-title' },
      el('h2', { id: 'dialog-title' }, title),
      ...body,
      el('div', { class: 'dialog-buttons' }, ...buttons.map((b) => el('button', {
        type: 'button', class: b.kind === 'danger' ? 'danger' : b.kind === 'ghost' ? 'ghost' : '', onclick: () => pick(b),
      }, b.label)))));
    dialog.addEventListener('click', (e) => { if (e.target === dialog) finish(null); });
    dialog.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') e.stopPropagation();
      if (e.key === 'Enter' && e.target instanceof HTMLInputElement) { e.preventDefault(); pick(buttons[0]); }
    });
    dialog.addEventListener('close', () => finish(null));
    document.body.append(dialog);
    dialog.showModal();
    /** @type {HTMLElement | null} */ (dialog.querySelector('input, select, button'))?.focus();
  });
}

/**
 * Q-95: een stap die iets maakt dat blijft werken als je de telefoon verwijdert (sleutel, verhuiscode, webhook). In een
 * webpagina van de native app vraagt de server daar je wachtwoord bij (src/confirm.ts): `run` krijgt het dan als
 * `{ password }` om mee te sturen, en een fout blijft in de dialoog staan. In een browser is het alleen `run()`.
 * Geeft wat `run` gaf, of null als je annuleert of als er geen wachtwoord is (dan staat er waar het wel kan).
 * @param {(extra?: { password: string }) => Promise<any>} run
 */
async function withPassword(run) {
  if (!CONFIG.nativeSession) return run();
  const title = t('appweb.password_title');
  if (CONFIG.hasPassword === false) {
    await ask({ title, text: t('err.no_password'), buttons: [{ label: t('move.close'), value: null }] });
    return null;
  }
  return askPassword({
    title, text: t('appweb.password_text'), label: t('set.delete_account_password'), confirm: t('move.next'), cancel: t('set.cancel'),
    run: (password) => run({ password }), message: offlineText,
  });
}

async function copy(text, node) {
  try {
    await navigator.clipboard.writeText(text);
    toast(t('set.copied'), 'ok');
  } catch {
    // Geen klembord (bijvoorbeeld zonder https): selecteer de tekst zodat je hem zelf kunt kopiëren.
    const range = document.createRange();
    range.selectNodeContents(node);
    getSelection()?.removeAllRanges();
    getSelection()?.addRange(range);
    toast(t('set.copy_failed'));
  }
}

/** Een waarde met een Kopieer-knop ernaast. */
function secret(label, value) {
  const code = el('code', {}, value);
  return el('div', { class: 'set-secret' }, el('span', { class: 'set-secret-label' }, label), code,
    el('button', { type: 'button', class: 'set-btn tint', onclick: () => copy(value, code) }, t('set.copy')));
}

// ---------- instellingen van de installatie ----------

function setSettings(s) {
  S.settings = s;
  S.online = true;
  if (typeof s.driveMode === 'boolean') CONFIG.driveMode = s.driveMode; // elders gewijzigd: de schakelaar klopt (aanzetten vraagt hier nog niets)
  if (typeof s.tickmanager === 'boolean') CONFIG.tickmanager = s.tickmanager;
  if (typeof s.celebration === 'string') CONFIG.celebration = s.celebration;
  if (typeof s.reviewNewDays === 'number') CONFIG.reviewNewDays = s.reviewNewDays;
  if (typeof s.reviewSeenDays === 'number') CONFIG.reviewSeenDays = s.reviewSeenDays;
  if (typeof s.dayReset === 'string') CONFIG.dayReset = s.dayReset;
  applyBackground(s.background ?? null);
  // De URL uit de installatie is een secret: die komt niet in de cache.
  storeSet(CACHE_KEY, JSON.stringify(s.fallbackFromEnv ? { ...s, fallbackWebhook: null } : s));
}

/** Laatst bekende instellingen (cache), anders de waarden uit /config.js. */
function cachedSettings() {
  try {
    const c = JSON.parse(storeGet(CACHE_KEY) ?? 'null');
    if (c && typeof c === 'object' && typeof c.timeZone === 'string') return c;
  } catch { /* kapotte cache */ }
  return { timeZone: CONFIG.timeZone, reminderTime: CONFIG.reminderTime, overdueTime: '09:00', dayReset: CONFIG.dayReset ?? DAY_RESET, weekStart: CONFIG.weekStart, defaultLocale: CONFIG.defaultLocale, fallbackWebhook: null, fallbackFromEnv: false, fallbackOverride: false, fallbackEnvSet: false, background: null, driveMode: CONFIG.driveMode !== false, tickmanager: CONFIG.tickmanager !== false, reviewNewDays: CONFIG.reviewNewDays ?? 14, reviewSeenDays: CONFIG.reviewSeenDays ?? 30 };
}

async function fetchSettings() {
  try {
    setSettings(await request('GET', '/api/settings'));
  } catch (e) {
    S.online = false;
    S.settings = cachedSettings();
    if (!(e instanceof Offline)) toast(t('set.load_failed', { reason: e.message }));
  }
  S.loaded = true;
}

/** Naam en e-mailadres van de ingelogde gebruiker; offline blijft account null (de naam komt dan uit /config.js). */
async function fetchAccount() {
  try {
    const a = await request('GET', '/api/account');
    S.account = { name: a.name, email: a.email ?? null };
  } catch { S.account = null; }
}

/** Toelichting bij een 🏠-veld: offline "Alleen online te wijzigen"; tijdens het laden niets. */
const homeNote = (text = null) => (!S.online ? (S.loaded ? t('set.online_only') : null) : text);

/**
 * Wijziging naar de server; geeft de nieuwe instellingen of null. Bij een fout zet `revert` alleen dat ene veld
 * terug; de rest (een half ingevuld formulier, het webhookveld) blijft staan.
 */
async function save(patch, revert) {
  try {
    const s = await request('PATCH', '/api/settings', patch);
    setSettings(s);
    toast(t('set.saved'), 'ok');
    return s;
  } catch (e) {
    if (e instanceof Offline) S.online = false;
    toast(t('set.save_failed', { reason: offlineText(e) }));
    revert?.();
    return null;
  }
}

/** Alles wat van de server of de installatie afhangt opnieuw tekenen. */
function paintHome() {
  paintLangTime();
  paintPlaces();
  paintAccount();
  loadBlocked();
  paintUsers();
  paintData();
  paintAdvanced();
  paintCalendar();
  // Het blok Home Assistant, met de bouwstenen van deze pagina.
  track('hatrigger', paintHaSettings({ paint: (...n) => paint('hatrigger', ...n), sub: S.parts['hatrigger-sub'], loaded: S.loaded, online: S.online, row, note, btn, modal, ago, offlineText }));
  // voicetasks, makesmaller, aiduration: het blok AI-functies met de balk van het dagbudget.
  if (S.parts.ai) track('ai', paintAiSettings({ paint: (...n) => paint('ai', ...n), row, note, online: S.online }));
  if (S.regChecked) paintPush(); // de rij voor verlopen taken hangt aan de instellingen; ook zonder service worker
}

// ---------- 🎨 Weergave ----------

const DISPLAY = {
  theme: { key: 'tick.theme', def: 'auto' },
  palette: { key: 'tick.palette', def: 'default' },
  font: { key: 'tick.font', def: 'm' },
  density: { key: 'tick.density', def: 'normal' },
};

/** Direct toepassen op <html> en bewaren; de standaardwaarde wist de keuze (Normaal volgt de lettergrootte van de browser). */
function setDisplay(attr, value) {
  const { key, def } = DISPLAY[attr];
  const root = document.documentElement;
  if (value === def) delete root.dataset[attr];
  else root.dataset[attr] = value;
  storeSet(key, value === def ? null : value);
  if (attr === 'theme' || attr === 'palette') syncThemeColor();
  if (attr === 'theme') paintThemeBtn();
}

/** Is het scherm nu donker: de eigen keuze, of anders het systeem. */
const isDark = () => {
  const v = document.documentElement.dataset.theme;
  return v ? v === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
};

/** De knop licht/donker in de kopregel (Q-86) zegt wat een tik doet; het icoon (maan of zon) regelt style.css. */
export function paintThemeBtn() {
  const b = $('#btn-lightdark');
  if (!b) return;
  const label = t(isDark() ? 'ui.theme_light' : 'ui.theme_dark');
  b.setAttribute('aria-label', label);
  b.title = label;
}

/** Tik op licht/donker: het andere dan wat je nu ziet, ook als het thema het systeem volgde; die keuze wordt bewaard.
 *  In Instellingen kan Automatisch weer terug. Staat Instellingen open, dan gaat de keuze daar mee. */
export function toggleTheme() {
  setDisplay('theme', isDark() ? 'light' : 'dark');
  if (S.open) paintDisplay();
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', paintThemeBtn);

/** Achtergrondfoto van deze persoon (versie van de server, of null) op <html> zetten en voor de volgende start bewaren. */
function applyBackground(version) {
  const root = document.documentElement;
  if (version) {
    root.dataset.bg = '';
    root.style.setProperty('--bg-image', `url(/api/background?v=${encodeURIComponent(version)})`);
  } else {
    delete root.dataset.bg;
    root.style.removeProperty('--bg-image');
  }
  storeSet('tick.bg', version || null);
}

/** Kiest een foto, verkleint die en zet hem als achtergrond; `null` verwijdert de foto. */
async function setBackground(file) {
  try {
    if (file === null) {
      await request('DELETE', '/api/background');
      applyBackground(null);
    } else {
      const { blob } = await prepare(file);
      if (!blob.type.startsWith('image/')) { toast(t('set.background_not_image')); return; }
      // Een foto gaat niet als JSON, dus niet via request(); wel dezelfde afhandeling (zoals downloadBackup).
      let res;
      try {
        res = await fetch('/api/background', { method: 'PUT', headers: { 'content-type': blob.type }, body: blob });
      } catch { throw new Offline(t('set.online_only')); }
      if (res.status === 401) { location.href = '/login'; return; }
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(errorText(data, res.statusText));
      applyBackground(data.version);
    }
    if (S.settings) S.settings = { ...S.settings, background: storeGet('tick.bg') };
    toast(t('set.saved'), 'ok');
  } catch (e) {
    toast(t('set.save_failed', { reason: offlineText(e) }));
  }
  if (S.open) paintDisplay();
}

function backgroundRow() {
  if (!CONFIG.attachments) return null;
  const on = document.documentElement.dataset.bg !== undefined;
  const input = /** @type {HTMLInputElement} */ (el('input', {
    type: 'file', accept: 'image/*', hidden: true,
    onchange: () => { const f = input.files?.[0]; input.value = ''; if (f) setBackground(f); },
  }));
  return row(t('set.background'), el('span', { class: 'set-actions' }, input,
    btn(t('set.background_choose'), () => input.click()),
    on ? btn(t('set.background_remove'), () => setBackground(null), { kind: 'danger' }) : null),
  t('set.background_sub'));
}

function paintDisplay() {
  const ds = document.documentElement.dataset;
  paint('display',
    row(t('set.language'), seg(t('set.language'), [['auto', t('set.lang_auto')], ['en', t('set.lang_en')], ['nl', t('set.lang_nl')]],
      storeGet('tick.lang') ?? 'auto', changeLanguage)),
    row(t('set.theme'), seg(t('set.theme'), [['auto', t('set.theme_auto')], ['light', t('set.theme_light')], ['dark', t('set.theme_dark')]],
      ds.theme ?? 'auto', (v) => setDisplay('theme', v))),
    row(t('set.palette'), seg(t('set.palette'), [['default', t('set.palette_default')], ['retro', t('set.palette_retro')]],
      ds.palette ?? 'default', (v) => setDisplay('palette', v))),
    backgroundRow(),
    row(t('set.font'), seg(t('set.font'), [['s', t('set.font_s')], ['m', t('set.font_m')], ['l', t('set.font_l')], ['xl', t('set.font_xl')]],
      ds.font ?? 'm', (v) => setDisplay('font', v))),
    row(t('set.density'), seg(t('set.density'), [['compact', t('set.density_compact')], ['normal', t('set.density_normal')], ['roomy', t('set.density_roomy')]],
      ds.density ?? 'normal', (v) => setDisplay('density', v)), null, displayPreview()),
    celebrationRow(),
    driveRow(),
    managerRow());
}

/** Q-91: wat je ziet bij afvinken; per account, dus alleen online te wijzigen. Proberen laat de keuze meteen zien. */
function celebrationRow() {
  const options = [['confetti', t('set.celebrate_confetti')], ['animals', t('set.celebrate_animals')], ['pixel', t('set.celebrate_pixel')], ['off', t('set.celebrate_off')]];
  const pick = select(t('set.celebrate'), options, celebration(), async (v) => {
    const was = celebration();
    if (!await save({ celebration: v }, () => { pick.value = was; })) return;
    CONFIG.celebration = v;
    warmUp(v);
    celebrate(tryBtn, false, v);
  });
  const tryBtn = btn(t('set.celebrate_try'), () => celebrate(tryBtn, false, /** @type {any} */ (pick.value)));
  return row(t('set.celebrate'), el('span', { class: 'set-actions' }, pick, tryBtn), t('set.celebrate_note'));
}

/** Rijmodus: per account (op al je apparaten), dus alleen online te wijzigen. Aanzetten vraagt zo nodig om je locatie. */
function driveRow() {
  const sw = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', role: 'switch', class: 'set-switch', 'aria-label': t('set.drive') }));
  sw.checked = CONFIG.driveMode !== false;
  sw.addEventListener('change', async () => {
    const want = sw.checked;
    if (!await save({ driveMode: want }, () => { sw.checked = !want; })) return;
    if (!await setDriveMode(want)) toast(t('set.drive_no_location'));
  });
  return row(t('set.drive'), sw, t('set.drive_note'));
}

/** Tickmanager tonen: per account, dus alleen online te wijzigen. Uit = geen knop, geen item, geen kaart. */
function managerRow() {
  const sw = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', role: 'switch', class: 'set-switch', 'aria-label': t('set.tickmanager') }));
  sw.checked = CONFIG.tickmanager !== false;
  sw.addEventListener('change', async () => {
    const want = sw.checked;
    if (!await save({ tickmanager: want }, () => { sw.checked = !want; })) return;
    CONFIG.tickmanager = want;
    render(); // knop, zijbalk-item en de kaart in het lege paneel
  });
  return row(t('set.tickmanager'), sw, t('set.tickmanager_note'));
}

/** Een omlijst vakje "Voorbeeld" onder Ruimte tussen taken, met twee taken in de opmaak van de lijst. */
const displayPreview = () => el('div', { class: 'set-preview-box', 'aria-hidden': 'true' },
  el('span', { class: 'set-preview-label' }, t('set.preview')),
  el('ul', { class: 'tasks set-preview' },
    ...['set.preview_task', 'set.preview_task2'].map((k) => el('li', { class: 'task' },
      el('div', { class: 'row' }, el('span', { class: 'check' }), el('span', { class: 'title' }, t(k)))))));

function displayBlock() {
  const sec = block('palette', t('set.display'), 'display', t('set.this_device'));
  paintDisplay();
  return sec;
}

// ---------- 📍 Locaties ----------

/** Favoriete plekken: lijst met Wijzigen per plek en een knop om er een toe te voegen (beide openen de kaart). */
const paintPlaces = tracked('places', async () => {
  let places;
  try { places = await loadPlaces(); } catch (e) { places = null; if (S.open) paint('places', note(offlineText(e))); }
  if (!S.open || !places) return;
  const off = !S.online;
  const edit = async (p) => { if (await editPlace(p)) paintPlaces(); };
  if (S.parts['places-sub']) S.parts['places-sub'].textContent = !places.length ? '' : places.length === 1 ? t('set.places_one') : t('set.places_count', { count: fmtNum(places.length) });
  paint('places',
    places.length ? places.map((p) => row(p.name, btn(t('set.place_edit'), () => edit(p), { disabled: off }), formatRadius(p.radius)))
      : note(t('set.no_places')),
    el('div', { class: 'set-foot' }, btn(t('set.place_add'), () => edit(null), { kind: 'tint', disabled: off })),
    off && S.loaded ? note(t('set.online_only')) : null);
});

// ---------- 📅 Agenda's (gekoppeld met een geheim iCal-adres) ----------

/** De fout van een feed als tekst; de server geeft alleen een code (nooit de URL). */
function feedError(code) {
  const http = /^http:(\d+)$/.exec(code ?? '');
  if (http) return t('set.cal_err_http', { status: http[1] });
  const key = `set.cal_err_${code}`;
  const text = t(key);
  return text === key ? t('set.cal_err_parse') : text;
}

/** De naam van een agenda; een agenda van de telefoon (Q-64) zonder naam heet naar het toestel. */
const feedName = (f) => f.name || f.host || f.device || '';

function feedStatus(f) {
  // Q-64: de telefoon stuurt de afspraken zelf; op de pc kan dit dus achterlopen als de telefoon uit of offline is.
  if (f.source === 'phone') return f.ok_at ? t('set.cal_phone_ok', { n: fmtNum(f.events), when: ago(f.ok_at) }) : t('set.cal_waiting');
  if (f.status === 'ok') return t('set.cal_ok', { n: fmtNum(f.events), when: ago(f.fetched_at) });
  if (f.status === 'error') {
    const hint = errorHint(f.host, f.error); // Q-62: bij Google of Outlook wat er meestal mis is
    return t('set.cal_error', { reason: feedError(f.error), when: ago(f.fetched_at) }) + (hint ? ` ${t(hint)}` : '');
  }
  return t('set.cal_waiting');
}

async function removeFeed(f) {
  const yes = await ask({ title: t('set.cal_remove'), text: t(f.source === 'phone' ? 'set.cal_remove_phone_q' : 'set.cal_remove_q', { name: feedName(f) }), buttons: [
    { label: t('set.cal_remove'), value: 'yes', kind: 'danger' }, { label: t('set.cancel'), value: null, kind: 'ghost' }] });
  if (!yes) return;
  try {
    await request('DELETE', `/api/calendar/feeds/${encodeURIComponent(f.id)}`);
    toast(t('set.cal_unlinked'), 'ok');
    reloadBusy();
  } catch (e) { toast(offlineText(e)); }
  paintCalendar();
}

/** Q-56: van welke agenda de kleurkeuze openstaat (één tegelijk). */
let colorOpen = '';

/** Een wijziging aan een agenda (kleur, blokkerend/info) opslaan en de lijst en de afspraken bijwerken. */
async function patchFeed(f, body, after = () => {}) {
  try {
    await request('PATCH', `/api/calendar/feeds/${encodeURIComponent(f.id)}`, body);
    after();
    reloadBusy();
  } catch (e) { toast(offlineText(e)); }
  paintCalendar();
}

/**
 * Het kleurbolletje vooraan de regel (Q-53); een knop om de kleur te kiezen (Q-56). Met één agenda (geen kleuren in het
 * rooster) een leeg vakje, zodat de namen onder elkaar blijven staan.
 */
function feedDot(f, srcs) {
  const src = srcs.get(f.id);
  if (!src) return el('span', { class: 'set-cal-dot none', 'aria-hidden': 'true' });
  const name = feedName(f);
  return el('button', {
    type: 'button', class: `set-cal-dot src-${src.n}`, 'aria-expanded': String(colorOpen === f.id), 'aria-controls': `src-pick-${f.id}`,
    'aria-label': t('set.cal_color', { name }), title: t('set.cal_color', { name }),
    onclick: () => { colorOpen = colorOpen === f.id ? '' : f.id; paintCalendar(); },
  }, el('i', { 'aria-hidden': 'true' }));
}

/**
 * Q-56: de vaste kleuren om uit te kiezen, plus Automatisch (terug naar de kleur op volgorde van koppelen).
 * Q-70: en "Eigen kleur…" (de kleurkiezer van het toestel). Een eigen kleur komt alleen als bolletje, rand of lichte
 * tint in beeld, nooit als tekstkleur of volle achtergrond onder tekst: zo blijft alles leesbaar, licht en donker.
 */
function colorPicker(f, src) {
  const choose = (color) => patchFeed(f, { color }, () => { colorOpen = ''; });
  const picked = typeof f.color === 'number' ? f.color : null;
  const hex = pickedHex(f.color);
  const own = /** @type {HTMLInputElement} */ (el('input', {
    type: 'color', class: 'src-colorin', value: hex ?? '#3b82f6', 'aria-label': t('set.cal_color_custom_for', { name: feedName(f) }),
    onchange: () => choose(own.value.toLowerCase()),
  }));
  return el('div', { class: 'src-pick', id: `src-pick-${f.id}`, role: 'group', 'aria-label': t('set.cal_color', { name: feedName(f) }) },
    ...Array.from({ length: SOURCE_COLORS }, (_, n) => el('button', {
      type: 'button', class: `src-opt src-${n}`, 'aria-pressed': String(picked === n), 'aria-label': t(`set.cal_color_${n}`), title: t(`set.cal_color_${n}`),
      onclick: () => choose(n),
    })),
    el('label', { class: 'set-btn ghost src-auto src-own' + (hex ? ' on' : '') },
      el('i', { class: `src-sw src-own-sw${hex ? ` src-${colorKey(hex)}` : ''}`, 'aria-hidden': 'true' }), t('set.cal_color_custom'), own),
    el('button', { type: 'button', class: 'set-btn ghost src-auto', 'aria-pressed': String(picked === null && !hex), onclick: () => choose(null) },
      el('i', { class: `src-sw src-${src.auto}`, 'aria-hidden': 'true' }), t('set.cal_color_auto')));
}

/**
 * Q-61: blokkerend (je eigen agenda: maakt je bezet) of informatief (bv. de agenda van je partner: wel tonen, niet bezet).
 * Q-70: een klein schakelaartje op de regel; wat de twee standen doen staat één keer boven de lijst.
 */
function feedMode(f) {
  const name = feedName(f);
  const wrap = el('div', { class: 'set-cal-mode', role: 'group', 'aria-label': t('set.cal_mode', { name }) });
  for (const [value, label, tip] of [['busy', 'set.cal_mode_busy', 'set.cal_mode_busy_note'], ['info', 'set.cal_mode_info_short', 'set.cal_mode_info_note']]) {
    const on = (value === 'info') === !!f.info;
    wrap.append(el('button', {
      type: 'button', 'aria-pressed': String(on), title: t(tip),
      onclick: () => { if (!on) patchFeed(f, { info: value === 'info' }); },
    }, t(label)));
  }
  return wrap;
}

/** Q-70: het ⋯-menu van een agenda: hoe het ervoor staat (ook de foutmelding) en Ontkoppelen. */
function feedMenu(f) {
  const name = feedName(f);
  const b = el('button', {
    type: 'button', class: 'set-cal-more', 'aria-haspopup': 'menu', 'aria-label': t('set.cal_more', { name }), title: t('set.cal_more', { name }),
    onclick: () => openMenu(b, t('set.cal_more', { name }), (choose) => [
      el('div', { class: 'menu-note' }, [f.source === 'phone' ? null : f.host, feedStatus(f)].filter(Boolean).join(' · ')),
      el('div', { class: 'menu-sep' }),
      el('button', { type: 'button', class: 'menu-item menu-danger', role: 'menuitem', onclick: () => choose(null, () => removeFeed(f)) }, t('set.cal_remove')),
    ]),
  }, '⋯');
  return b;
}

/**
 * Q-70: één regel per agenda: kleurbolletje, naam, klein het aantal afspraken, blokkerend/info en het ⋯-menu.
 * Een fout (of nog niet opgehaald) blijft op de regel zelf zichtbaar.
 */
function feedRow(f, srcs, autos) {
  const ok = f.source === 'phone' ? !!f.ok_at : f.status === 'ok';
  const err = f.source !== 'phone' && f.status === 'error';
  const count = ok ? el('span', { class: 'set-cal-count', title: t('set.cal_count', { n: fmtNum(f.events) }), 'aria-label': t('set.cal_count', { n: fmtNum(f.events) }) }, fmtNum(f.events)) : null;
  return el('div', { class: 'set-cal-row' },
    el('div', { class: 'set-cal-line' },
      feedDot(f, srcs),
      el('span', { class: 'set-cal-name' }, feedName(f)),
      count, feedMode(f), feedMenu(f)),
    ok ? null : el('small', { class: 'set-cal-state' + (err ? ' err' : '') }, feedStatus(f)),
    colorOpen === f.id ? colorPicker(f, { auto: autos.get(f.id)?.n ?? 0 }) : null);
}

/**
 * Q-70: de agenda's in groepen. Per telefoon één kopje met wanneer die voor het laatst iets stuurde, en de zin over
 * achterlopen één keer; de agenda's met een adres (iCal) eronder, met een eigen kopje als er ook telefoons zijn.
 */
function feedList(feeds) {
  const srcs = feedSources(feeds);
  const autos = feedSources(feeds.map((f) => ({ id: f.id })));
  if (!srcs.has(colorOpen)) colorOpen = '';
  /** @type {Map<string, any[]>} */
  const phones = new Map();
  for (const f of feeds) if (f.source === 'phone') phones.set(f.device ?? '', [...(phones.get(f.device ?? '') ?? []), f]);
  const ical = feeds.filter((f) => f.source !== 'phone');
  const out = [];
  for (const [device, list] of phones) {
    const last = list.map((f) => f.ok_at).filter(Boolean).sort().pop();
    const head = t('set.cal_phone_source', { device }) + (last ? ` · ${t('set.cal_phone_updated', { when: ago(last) })}` : '');
    out.push(el('div', { class: 'set-cal-group' },
      el('div', { class: 'set-cal-head' }, el('span', {}, head), el('small', {}, t('set.cal_phone_lag'))),
      ...list.map((f) => feedRow(f, srcs, autos))));
  }
  if (ical.length) {
    out.push(el('div', { class: 'set-cal-group' },
      phones.size ? el('div', { class: 'set-cal-head' }, el('span', {}, t('set.cal_ical_group'))) : null,
      ...ical.map((f) => feedRow(f, srcs, autos))));
  }
  return [note(t('set.cal_mode_legend')), ...out];
}

/**
 * Q-67: bovenaan Agenda's de weg naar de agenda's van de telefoon. In de app (vanaf 1.15.16) een knop die meteen het
 * blok in "Tick op deze telefoon" opent; in een oudere app uitleg waar het staat; in de browser een regel over de app; als
 * webpagina in de native app niets.
 */
function phoneCalRow(feeds) {
  const offer = phoneCalOffer({ native: isNative(), inApp: isInApp(), appVersion: appVersion(), hasPhoneFeeds: feeds.some((f) => f.source === 'phone') });
  if (!offer) return null;
  if (offer === 'browser') {
    return el('p', { class: 'hint set-cal-phone' }, t('set.cal_phone_web'),
      CONFIG.playStoreUrl ? [' ', el('a', { href: CONFIG.playStoreUrl, target: '_blank', rel: 'noopener' }, t('map.web_play'))] : null);
  }
  if (offer === 'explain') return row('', btn(t('set.phone_settings'), openPhoneSettings), t('set.cal_phone_old_app'));
  return row('', btn(t(offer === 'manage' ? 'set.cal_phone_manage' : 'set.cal_phone_use'), openPhoneCalendars, { kind: 'primary' }), t('set.cal_phone_use_note'));
}

const paintCalendar = tracked('calendar', async () => {
  if (!S.parts.calendar) return;
  let feeds;
  try {
    if (!S.loaded) { paint('calendar', note(t('set.loading'))); return; } // wordt opnieuw getekend zodra de instellingen er zijn
    if (!S.online) throw new Offline(t('set.online_only'));
    feeds = await request('GET', '/api/calendar/feeds');
  } catch (e) {
    if (S.open) paint('calendar', note(t('set.cal_intro')), note(offlineText(e)));
    return;
  }
  if (!S.open) return;
  if (S.parts['calendar-sub']) S.parts['calendar-sub'].textContent = feeds.length ? t('set.cal_sub', { n: fmtNum(feeds.length) }) : '';
  const url = /** @type {HTMLInputElement} */ (el('input', {
    type: 'url', class: 'set-url', inputmode: 'url', autocomplete: 'off', spellcheck: 'false', 'aria-label': t('set.cal_url'),
    placeholder: t('set.cal_url'),
  }));
  const name = /** @type {HTMLInputElement} */ (el('input', {
    type: 'text', class: 'set-url set-cal-name', maxlength: '60', autocomplete: 'off', 'aria-label': t('set.cal_name'), placeholder: t('set.cal_name'),
  }));
  const check = linkCheck(url); // Q-62: zegt bij het plakken wat er mis is met het adres
  const add = btn(t('set.cal_add'), async () => {
    if (!url.value.trim()) { url.focus(); return; }
    if (!check.allow()) return;
    add.disabled = true;
    try {
      const f = await request('POST', '/api/calendar/feeds', { url: url.value.trim(), name: name.value.trim() });
      url.value = '';
      toast(f.status === 'error' ? feedStatus(f) : t('set.cal_linked'), f.status === 'error' ? undefined : 'ok');
      reloadBusy();
      paintCalendar();
    } catch (e) {
      toast(offlineText(e));
      add.disabled = false;
    }
  }, { kind: 'primary' });
  // Q-53/Q-56/Q-70: met twee of meer agenda's het kleurbolletje dat die agenda in het rooster heeft; tik om te kiezen.
  paint('calendar',
    note(t('set.cal_intro')),
    phoneCalRow(feeds),
    feeds.length ? feedList(feeds) : note(t('set.cal_none')),
    el('div', { class: 'set-cal-form' }, url, name, add),
    check.box,
    note(t('set.cal_secret_note')),
    calHelp(!feeds.length));
});

/**
 * Q-69: terug in Tick (bijvoorbeeld uit de telefoonagenda's van de Android-app) de agendalijst opnieuw ophalen, zolang
 * Instellingen › Agenda's open is. Niet als je in dat blok iets aan het typen bent of een adres hebt ingevuld:
 * opnieuw tekenen zou dat wissen.
 */
const calReturn = returnRefresher({
  active: () => {
    const body = S.parts.calendar;
    if (!S.open || S.view !== 'main' || !body?.closest('details')?.open) return false;
    if (body.contains(document.activeElement) && document.activeElement?.matches('input, select, textarea')) return false;
    return ![...body.querySelectorAll('input.set-url')].some((i) => /** @type {HTMLInputElement} */ (i).value.trim());
  },
  refresh: () => { paintCalendar(); },
});
let calWatched = false;
function watchCalendarReturn() {
  if (calWatched) return;
  calWatched = true;
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') calReturn(); });
  window.addEventListener('focus', calReturn);
  window.addEventListener('pageshow', calReturn);
}

// ---------- 🌍 Tijd (de taalkeuze staat bij Weergave) ----------

async function changeLanguage(value) {
  setLanguage(value === 'auto' ? null : value);
  // Meldingen komen in de taal van het abonnement: dat eerst bijwerken (offline lukt dat niet, dan bij de volgende keer).
  // De registratie zelf ophalen: S.reg kan bij een snelle keuze nog leeg zijn.
  try { await resubscribeLocale(S.reg ?? await getReg()); } catch { /* offline */ }
  location.reload();
}

function zones(current) {
  let list = [];
  try { list = Intl.supportedValuesOf('timeZone'); } catch { /* oude browser */ }
  return list.includes(current) ? list : [current, ...list];
}

/** De laatst opgeslagen instellingen: daar gaat een veld naartoe terug als opslaan mislukt. */
const current = () => S.settings ?? cachedSettings();

function paintLangTime() {
  const s = current();
  const off = !S.online;
  // Eén wissel tegelijk: tijdens het opslaan staan de keuze en de knop uit, anders kan de server de taken dubbel verschuiven.
  const tz = select(t('set.timezone'), zones(s.timeZone).map((z) => [z, z]), s.timeZone, async (v) => {
    tz.disabled = fromDevice.disabled = true;
    try {
      if (!(await save({ timeZone: v }, () => { tz.value = current().timeZone; }))) return;
      setTimeZone(v);
      load();
    } finally {
      tz.disabled = fromDevice.disabled = !S.online;
    }
  }, off);
  const fromDevice = btn(t('set.timezone_device'), () => {
    const z = Intl.DateTimeFormat().resolvedOptions().timeZone;
    if (!z || z === tz.value || tz.disabled) return;
    if (![...tz.options].some((o) => o.value === z)) tz.append(el('option', { value: z }, z));
    tz.value = z;
    tz.dispatchEvent(new Event('change'));
  }, { disabled: off });
  const time = timeButton({ value: s.reminderTime, label: t('set.reminder_time'), disabled: off });
  time.addEventListener('change', async () => {
    if (!time.value) return;
    if (await save({ reminderTime: time.value }, () => { time.value = current().reminderTime; })) setDefaultTime(time.value);
  });
  // Q-50: wanneer een wachtende herhalende "én"-taak verloopt (src/lapse.ts); standaard 04:00.
  const reset = timeButton({ value: s.dayReset ?? DAY_RESET, label: t('set.day_reset'), disabled: off });
  reset.addEventListener('change', async () => {
    if (reset.value) await save({ dayReset: reset.value }, () => { reset.value = current().dayReset ?? DAY_RESET; });
  });
  const post = t('set.day_reset_post');
  const week = seg(t('set.week_start'), [['mon', t('set.week_mon')], ['sun', t('set.week_sun')]], s.weekStart, async (v) => {
    const revert = () => [...week.children].forEach((b, i) => b.setAttribute('aria-pressed', String((i === 1) === (current().weekStart === 'sun'))));
    if (await save({ weekStart: v }, revert)) setWeekStart(v);
  }, off);
  paint('langtime',
    row(t('set.timezone'), [tz, fromDevice], homeNote()),
    row(t('set.reminder_time'), time, homeNote(t('set.reminder_time_note'))),
    row(t('set.day_reset'), [el('span', { class: 'set-day-reset' }, t('set.day_reset_pre')), reset, post ? el('span', { class: 'set-day-reset' }, post) : null],
      homeNote(t('set.day_reset_note'))),
    row(t('set.week_start'), week, homeNote()));
}

// ---------- 🔔 Meldingen ----------

const paintPush = tracked('push', async () => {
  const ps = await pushState(S.reg);
  const blocked = !ps.supported || ps.permission === 'denied';
  const on = ps.subscribed && ps.permission === 'granted';
  // In de Android-app geeft de telefoon de toestemming (Apps › Tick › Meldingen); zonder die toestemming bleef de
  // vraag in oudere app-versies eeuwig hangen. Dan uitleg waar je dat aanzet ("Tick op deze telefoon" kan het niet).
  const appNeedsPermission = isInApp() && ps.supported && ps.permission !== 'granted';
  const sw = /** @type {HTMLInputElement} */ (el('input', {
    type: 'checkbox', role: 'switch', class: 'set-switch', 'aria-label': t('set.push_label'), disabled: blocked,
  }));
  sw.checked = on;
  /** Aanzetten en meteen een testmelding sturen: de schakelaar én de testknop als meldingen hier nog uit staan. */
  const turnOn = async () => {
    sw.checked = true;
    sw.disabled = true;
    test.disabled = true;
    try {
      if (await turnOnAndTest(S.reg, isInApp())) toast(t('set.push_on_test'), 'ok'); else toast(t('push.enabled_test_missing'));
    } catch (e) { toast(t('push.setup_failed', { reason: e.message })); }
    paintPush();
    paintDevices();
  };
  sw.addEventListener('change', async () => {
    if (sw.checked) { await turnOn(); return; }
    sw.disabled = true;
    try {
      await disablePush(S.reg);
      toast(t('set.push_off'), 'ok');
    } catch (e) { toast(t('push.setup_failed', { reason: e.message })); }
    paintPush();
    paintDevices();
  });
  // Staan meldingen hier uit, dan zet de knop ze eerst aan (en zegt dat ook); alleen bij geblokkeerd kan hij niet.
  const test = btn(on ? t('set.push_test') : t('set.push_on_and_test'), async () => {
    if (!on) { await turnOn(); return; }
    try {
      const r = await request('POST', '/api/push/test', {});
      if (r.ok) toast(t('set.push_test_sent'), 'ok'); else toast(t('push.enabled_test_missing'));
    } catch (e) { toast(offlineText(e)); }
  }, { disabled: blocked });
  paint('push',
    row(t('set.push_label'), sw, t('set.this_device')),
    row('', test),
    overdueRow(),
    badgeRow(),
    ps.iosNeedsHomeScreen ? el('p', { class: 'hint' }, t('push.ios_hint'))
      : !ps.supported ? el('p', { class: 'hint' }, t('push.unsupported'))
      : appNeedsPermission ? el('p', { class: 'hint' }, t('set.push_blocked_app'))
      : ps.permission === 'denied' ? el('p', { class: 'hint' }, t('set.push_blocked'))
      : !on ? el('p', { class: 'hint' }, t('set.push_off_hint')) : null);
});

/** Terug in Tick (bijvoorbeeld uit de telefooninstellingen): de meldingen opnieuw tekenen, de toestemming kan veranderd zijn. */
let pushWatched = false;
function watchPushReturn() {
  if (pushWatched) return;
  pushWatched = true;
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible' && S.open && S.regChecked) paintPush(); });
}

/** Dagelijkse melding van verlopen taken: aan/uit en de tijd; geldt voor alle apparaten van deze persoon. */
function overdueRow() {
  const s = current();
  const off = !S.online;
  const sw = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', role: 'switch', class: 'set-switch', 'aria-label': t('set.overdue'), disabled: off }));
  sw.checked = s.overdueTime !== null && s.overdueTime !== undefined;
  const time = timeButton({ value: s.overdueTime ?? '09:00', label: t('set.overdue_time'), disabled: off || !sw.checked });
  const revert = () => {
    const c = current().overdueTime ?? null;
    sw.checked = c !== null;
    time.value = c ?? '09:00';
    time.disabled = off || c === null;
  };
  sw.addEventListener('change', async () => {
    time.disabled = !sw.checked;
    await save({ overdueTime: sw.checked ? time.value || '09:00' : null }, revert);
  });
  time.addEventListener('change', async () => {
    if (time.value) await save({ overdueTime: time.value }, revert);
  });
  return row(t('set.overdue'), [sw, time], homeNote(t('set.overdue_note')));
}

/** Teller op het app-icoon, het favicon en de tabtitel: aan of uit op dit apparaat, werkt ook offline. */
function badgeRow() {
  const sw = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', role: 'switch', class: 'set-switch', 'aria-label': t('set.badge') }));
  sw.checked = !badgeOff();
  sw.addEventListener('change', () => setBadgeOff(!sw.checked));
  return row(t('set.badge'), sw, `${t('set.badge_note')} · ${t('set.this_device')}`);
}

// ---------- 📱 Apparaten ----------

function thisBrowserRow(ps) {
  const ok = ps.supported && ps.permission === 'granted' && ps.subscribed;
  const fix = ok ? null
    : ps.iosNeedsHomeScreen ? t('set.fix_ios')
    : !ps.supported ? t('push.unsupported')
    : ps.permission === 'denied' ? t('set.push_blocked')
    : t('set.fix_push_off');
  return row(`${ok ? '✅' : '⚠️'} ${t('set.this_browser')}`, null, ok ? t('set.push_works') : fix);
}

function phoneRow(p) {
  const st = p.status;
  const name = (p.name ?? t('set.phone_install')) + (st?.name ? ` (${st.name})` : '');
  const seenAt = st?.seen_at ?? p.last_used_at;
  const seen = seenAt ? t('set.seen', { when: ago(seenAt) }) : t('set.never_seen');
  if (!st) return row(`📱 ${name}`, null, `${seen} · ${t('set.status_needs_app')}`);
  const where = { always: t('set.loc_always'), foreground: t('set.loc_foreground'), off: t('set.loc_off') }[st.location] ?? st.location;
  const details = [seen, st.notifications ? t('set.notif_on') : t('set.notif_off'), t('set.location', { value: where }),
    st.app_version ? t('set.app_version', { version: st.app_version }) : null].filter(Boolean).join(' · ');
  const problems = [st.location !== 'always' ? t('set.fix_location') : null, !st.notifications ? t('set.fix_notifications') : null].filter(Boolean);
  return [row(`${problems.length ? '⚠️' : '✅'} ${name}`, null, details), ...problems.map((x) => el('p', { class: 'hint' }, x))];
}

function browserRow(b) {
  return row(`💻 ${deviceName(b.user_agent)}`, btn(t('set.remove'), async () => {
    const yes = await ask({ title: t('set.remove_browser_title'), text: t('set.remove_browser_text'), buttons: [
      { label: t('set.remove'), value: 'yes', kind: 'danger' }, { label: t('set.cancel'), value: null, kind: 'ghost' }] });
    if (!yes) return;
    try {
      await request('DELETE', '/api/push/subscribe', { endpoint: b.endpoint });
      paintDevices();
    } catch (e) { toast(offlineText(e)); }
  }, { kind: 'danger', disabled: !S.online }), t('set.signed_up', { date: fmtDate(b.created_at) }));
}

const paintDevices = tracked('devices', async () => {
  const ps = await pushState(S.reg);
  const mine = ps.subscribed ? (await S.reg?.pushManager.getSubscription().catch(() => null))?.endpoint : null;
  const pair = btn(t('set.pair'), pairPhone, { kind: 'primary', disabled: !S.online });
  let rest;
  try {
    const d = await request('GET', '/api/devices');
    const others = d.browsers.filter((b) => b.endpoint !== mine);
    rest = [
      others.length ? el('h3', { class: 'set-h3' }, t('set.other_browsers')) : null,
      ...others.map(browserRow),
      el('h3', { class: 'set-h3' }, t('set.phones')),
      ...(d.phones.length ? d.phones.flatMap(phoneRow) : [note(t('set.no_phones'))]),
    ];
  } catch (e) {
    rest = [note(offlineText(e))];
  }
  if (!S.open) return;
  const phoneSettings = isInApp() ? row('', btn(t('set.phone_settings'), openPhoneSettings), null) : null;
  // In de browser op een Android-telefoon: de Tick-app verbinden (adres en koppelcode in één link), of hem downloaden.
  const connect = !isInApp() && /Android/i.test(navigator.userAgent)
    ? row('', btn(t('set.connect_app'), () => connectApp(paintDevices).catch((e) => toast(offlineText(e))), { kind: 'tint', disabled: !S.online }), t('set.connect_app_note'))
    : null;
  paint('devices', thisBrowserRow(ps), ...rest, phoneSettings, connect, row('', pair, t('set.pair_note')));
});

/** Vraagt een naam (en eventueel de soort) voor een nieuwe sleutel; null bij annuleren. */
async function askKey({ title, text, withKind }) {
  const name = /** @type {HTMLInputElement} */ (el('input', { type: 'text', maxlength: '100', placeholder: t('set.key_name_placeholder'), 'aria-label': t('set.key_name') }));
  const kind = /** @type {HTMLSelectElement} */ (select(t('set.key_kind'), [['full', t('set.kind_full')], ['inbox', t('set.kind_inbox')]], 'full', () => {}));
  const result = await modal({
    title,
    body: [el('p', {}, text), el('label', { class: 'set-field' }, t('set.key_name'), name),
      withKind ? el('label', { class: 'set-field' }, t('set.key_kind'), kind) : null].filter(Boolean),
    // Zonder naam blijft de dialoog open, met de focus in het veld.
    buttons: [{ label: t('set.create'), value: () => name.value.trim() || (name.focus(), undefined) }, { label: t('set.cancel'), value: null, kind: 'ghost' }],
  });
  return result ? { name: result, kind: withKind ? kind.value : 'full' } : null;
}

async function createKey(name, kind) {
  try {
    return await withPassword((extra) => request('POST', '/api/keys', { name, kind, ...extra }));
  } catch (e) {
    toast(t('set.key_failed', { reason: offlineText(e) }));
    return null;
  }
}

async function pairPhone() {
  const answer = await askKey({ title: t('set.pair_title'), text: t('set.pair_name_text'), withKind: false });
  if (!answer) return;
  const key = await createKey(answer.name, 'full');
  if (!key) return;
  await modal({
    title: t('set.pair_title'),
    body: [el('p', {}, t('set.key_once', { name: key.name })),
      secret(t('set.address'), location.origin), secret(t('set.key'), key.key),
      el('ol', { class: 'set-steps' }, el('li', {}, t('set.pair_step1')), el('li', {}, t('set.pair_step2')), el('li', {}, t('set.pair_step3')))],
    buttons: [{ label: t('set.done'), value: 'ok' }],
  });
  paintDevices();
  paintKeys();
}

// ---------- 👤 Account ----------

const field = (label, input) => el('label', { class: 'set-field' }, label, input);

/**
 * Q-132: een wachtwoordveld met oogje. Het label hangt met `for` aan het veld en staat er niet omheen: anders telt de
 * naam van de knop ("Wachtwoord tonen") mee in de naam van het veld. `extra` (de plek voor een melding) komt eronder.
 */
let pwIds = 0;
function pwField(label, input, extra = null) {
  if (!input.id) input.id = `set-pw-${++pwIds}`;
  return el('div', { class: 'set-field' }, el('label', { for: input.id }, label), revealPw(input, t('login.show_password'), t('login.hide_password')), extra);
}

function passwordForm() {
  const input = (auto) => /** @type {HTMLInputElement} */ (el('input', { type: 'password', autocomplete: auto, required: true }));
  const cur = input('current-password');
  const next = input('new-password');
  const again = input('new-password');
  next.minLength = MIN_PASSWORD;
  // Q-132: verschillen de twee nieuwe wachtwoorden, dan een melding vlak onder het tweede veld (niet alleen een toast).
  const mismatch = el('p', { class: 'pw-err', role: 'alert' });
  const same = sameCheck(next, again, mismatch, t('set.pw_mismatch'));
  const save = /** @type {HTMLButtonElement} */ (el('button', { type: 'submit', class: 'set-btn tint' }, t('set.save')));
  const form = /** @type {HTMLFormElement} */ (el('form', { class: 'set-form', hidden: true },
    pwField(t('set.pw_current'), cur), pwField(t('set.pw_new'), next), pwField(t('set.pw_again'), again, mismatch),
    el('div', {}, save),
    CONFIG.isAdmin ? el('p', { class: 'set-note' }, t('set.pw_rescue'), ' ', el('code', {}, RESCUE)) : null));
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    conceal(form); // versturen zet de wachtwoorden weer verborgen
    if (next.value.length < MIN_PASSWORD) { toast(t('err.password_short', { min: MIN_PASSWORD })); return; }
    if (!same()) return;
    // Q-133: uit tijdens het verzoek. Twee keer snel Opslaan gaf 200 en dan 401 (de eerste wijziging beëindigde de
    // sessie van de tweede), en dan zei de laatste melding "niet ingelogd" terwijl het gelukt was.
    save.disabled = true;
    try {
      await request('POST', '/api/account/password', { current: cur.value, next: next.value });
      form.reset();
      form.hidden = true;
      toast(t('set.pw_changed'), 'ok');
    } catch (err) { toast(offlineText(err)); } finally { save.disabled = false; }
  });
  return form;
}

const logoutFailed = (e) => toast(t('app.logout_failed', { reason: navigator.onLine === false ? t('app.you_are_offline') : e.message }));

/** Blijft er na het versturen nog iets over, dan gaat dat bij uitloggen verloren: eerst vragen. */
const confirmUnsent = async (n) => (await ask({
  title: t('set.logout_unsent_title'),
  text: t(n === 1 ? 'set.logout_unsent_one' : 'set.logout_unsent_many', { n }),
  buttons: [{ label: t('set.logout_stay'), value: null, kind: 'ghost' }, { label: t('set.logout_anyway'), value: 'go', kind: 'danger' }],
})) === 'go';

/**
 * Uitloggen laat niets achter voor wie hierna in deze browser inlogt: eerst de sessie, dan de lokale kopie, outbox en
 * de cache van de instellingen, en push afmelden (anders krijgt deze browser nog meldingen van dit account). Push pas na
 * de sessie: mislukt uitloggen, dan blijf je ingelogd en horen je herinneringen te blijven komen. Alleen in de browser
 * zelf: de server ruimt het abonnement op zodra de pushdienst bij de volgende melding zegt dat het weg is.
 */
let leaving = false; // versturen kan even duren: een tweede tik telt niet
async function logout() {
  if (leaving) return;
  if (navigator.onLine === false) { logoutFailed(); return; } // kan toch niet: dan ook niets vragen
  leaving = true;
  flushPending(); // een titel of omschrijving die nog in het paneel staat
  const out = await logoutFlow({
    send: sendAll,
    confirm: confirmUnsent,
    end: async () => {
      const res = await fetch('/logout', { method: 'POST' });
      if (!res.ok) throw new Error(res.statusText);
      if (unlinkSecret()) holdLogin();
    },
    cleanup: async () => {
      await clearBrowser();
      try { await forgetPush(S.reg ?? await getReg()); } catch { /* al afgemeld */ }
    },
    failed: logoutFailed,
  }).finally(() => { leaving = false; });
  if (!out) return;
  // Q-95: als webpagina in de native app is de pagina nu klaar; de app sluit het venster (native.js).
  if (isNative()) { finish('logout'); return; }
  // Q-111: in de Android-app (vanaf 1.15.26) ook de widget en de meldingen van deze telefoon. De app opent Tick daarna
  // zelf opnieuw; doet hij dat niet, dan gaat deze pagina naar inloggen.
  const secret = unlinkSecret();
  if (secret) {
    await phoneLogout({
      fresh: () => navigator.userActivation?.isActive !== false,
      again: async () => (await ask({
        title: t('set.logout_phone_title'), text: t('set.logout_phone_text'),
        buttons: [{ label: t('set.logout_phone_button'), value: 'go', kind: 'primary' }],
      })) === 'go',
      open: () => logoutPhone(secret),
    });
    setTimeout(() => { location.href = '/login'; }, 3000);
    return;
  }
  location.href = '/login';
}

/** Wist wat deze browser van het account bewaart: de lokale kopie, outbox en de cache van instellingen en config. */
async function clearBrowser() {
  try { await clearAll(); } catch { /* geen lokale opslag */ }
  storeSet(CACHE_KEY, null);
  await forgetCachedConfig();
  tellAccountChange(); // andere tabbladen
}

/**
 * Account verwijderen, na bevestiging met je wachtwoord. Daarna dezelfde opruiming als bij uitloggen; push alleen in
 * de browser afmelden (de server wiste het abonnement al) en naar de inlogpagina met een bevestiging.
 */
async function deleteAccount() {
  const pw = /** @type {HTMLInputElement} */ (el('input', { type: 'password', autocomplete: 'current-password', required: true }));
  const password = await modal({
    title: t('set.delete_account'),
    body: [el('p', {}, t('set.delete_account_text')), el('p', {}, t('del.shared')), el('p', {}, t('del.retention')),
      reportsOn() ? el('p', {}, t('del.open_reports')) : null, pwField(t('set.delete_account_password'), pw)].filter(Boolean),
    // Zonder wachtwoord blijft de dialoog open, met de focus in het veld.
    buttons: [{ label: t('set.delete_account_button'), value: () => { conceal(pw.parentNode); return pw.value || (pw.focus(), undefined); }, kind: 'danger' },
      { label: t('set.cancel'), value: null, kind: 'ghost' }],
  });
  if (!password) return;
  try {
    await request('POST', '/api/account/delete', { password });
  } catch (e) {
    toast(t('set.delete_account_failed', { reason: offlineText(e) }));
    return;
  }
  try { await forgetPush(S.reg ?? await getReg()); } catch { /* geen push: niets af te melden */ }
  await clearBrowser();
  if (isNative()) { finish('deleted'); return; } // Q-95: de app sluit het venster en merkt zelf dat het account weg is
  location.href = '/login?deleted=1';
}

/** Naam en e-mailadres, met één knop Opslaan. */
function profileForm(off) {
  const a = S.account;
  const name = /** @type {HTMLInputElement} */ (el('input', { type: 'text', maxlength: '60', autocomplete: 'name', required: true, disabled: off || !a }));
  const email = /** @type {HTMLInputElement} */ (el('input', { type: 'email', maxlength: '254', autocomplete: 'email', disabled: off || !a }));
  // Een ander e-mailadres vraagt je huidige wachtwoord (de server controleert het); het veld staat er alleen dan.
  const pw = /** @type {HTMLInputElement} */ (el('input', { type: 'password', autocomplete: 'current-password', disabled: off || !a }));
  const pwBox = pwField(t('set.email_password'), pw);
  name.value = a?.name ?? CONFIG.userName ?? '';
  email.value = a?.email ?? '';
  const emailChanged = () => !!email.value.trim() && email.value.trim().toLowerCase() !== (S.account?.email ?? '').toLowerCase();
  const showPw = () => {
    pwBox.hidden = !emailChanged();
    pw.required = !pwBox.hidden;
    if (pwBox.hidden) pw.value = '';
  };
  showPw();
  email.addEventListener('input', showPw);
  const form = /** @type {HTMLFormElement} */ (el('form', { class: 'set-form' },
    field(t('set.name'), name), field(t('set.email'), email), pwBox,
    el('div', {}, el('button', { type: 'submit', class: 'set-btn primary', disabled: off || !a }, t('set.save')))));
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    conceal(form);
    const changed = emailChanged();
    if (changed && !pw.value) { toast(t('set.email_password_needed')); pw.focus(); return; }
    // Een leeg e-mailadres sturen we niet mee: de server weigert dat, en de beheerder mag er (nog) geen hebben.
    const patch = { name: name.value.trim(), ...(email.value.trim() ? { email: email.value.trim() } : {}), ...(changed ? { password: pw.value } : {}) };
    try {
      const r = await request('PATCH', '/api/account', patch);
      S.account = { name: r.name, email: r.email ?? null };
      paintMe(r.name);
      toast(t('set.saved'), 'ok');
      paintAccount();
      paintUsers();
    } catch (err) {
      toast(t('set.save_failed', { reason: offlineText(err) }));
      // Fout wachtwoord (403): opnieuw invullen.
      if (/** @type {any} */ (err).status === 403) { pw.value = ''; pw.focus(); }
    }
  });
  return form;
}

function paintAccount() {
  const off = !S.online;
  const form = passwordForm();
  paint('account',
    CONFIG.isAdmin && S.account && !S.account.email ? el('p', { class: 'hint' }, t('set.email_needed')) : null,
    profileForm(off),
    row(t('set.password'), btn(t('set.change'), () => { form.hidden = !form.hidden; if (!form.hidden) form.querySelector('input')?.focus(); }, { disabled: off }),
      homeNote()),
    form,
    row(t('set.logout_others'), btn(t('set.logout_others_button'), async () => {
      const yes = await ask({ title: t('set.logout_others'), text: t('set.logout_others_note'), buttons: [
        { label: t('set.logout_others_button'), value: 'yes', kind: 'danger' }, { label: t('set.cancel'), value: null, kind: 'ghost' }] });
      if (!yes) return;
      try {
        await request('POST', '/api/account/logout-others', {});
        toast(t('set.logout_others_done'), 'ok');
      } catch (e) { toast(offlineText(e)); }
    }, { disabled: off }), t('set.logout_others_note')),
    // Q-95: als webpagina in de native app geen "Hier uitloggen": dat zou alleen deze pagina uitloggen, niet de app
    // (uitloggen staat daar in de instellingen van de app zelf).
    isNative() ? null : row(t('set.logout_here'), btn(t('ui.logout'), logout), unlinkSecret() ? t('set.logout_here_app') : null),
    row(t('set.delete_account'), btn(t('set.delete_account_button'), deleteAccount, { kind: 'danger', disabled: off }), t('set.delete_account_note')),
    S.blocked.length ? row(t('set.blocked'), null, t('set.blocked_note')) : null,
    ...S.blocked.map((p) => row(p.name, btn(t('set.unblock'), async () => {
      if (await unblock(p.id)) {
        S.blocked = S.blocked.filter((x) => x.id !== p.id);
        toast(t('set.unblocked', { name: p.name }), 'ok');
        paintAccount();
      }
    }, { disabled: off }))));
}

/** Openbare Tick: wie je blokkeerde, voor Instellingen › Account (alleen online). */
const loadBlocked = tracked('account', async () => {
  if (!reportsOn() || !S.online) return;
  S.blocked = await blockedPeople();
  paintAccount();
});

// ---------- 👥 Accounts (alleen de beheerder) ----------

/** Toont een eenmalige link (uitnodiging of reset) met Kopiëren en, waar het kan, Delen (bijvoorbeeld naar WhatsApp). */
async function showLink(title, text, url) {
  const share = typeof navigator.share === 'function'
    ? el('div', {}, btn(t('set.share'), () => navigator.share({ url }).catch(() => { /* geannuleerd */ }), { kind: 'tint' }))
    : null;
  await modal({
    title,
    body: [el('p', {}, text), secret(t('set.address'), url), share].filter(Boolean),
    buttons: [{ label: t('set.done'), value: 'ok' }],
  });
}

async function invite() {
  try {
    const { url } = await request('POST', '/api/users/invite', {});
    await showLink(t('set.invite_title'), t('set.invite_text'), url);
  } catch (e) { toast(offlineText(e)); }
}

async function resetLink(u) {
  try {
    const { url } = await request('POST', `/api/users/${encodeURIComponent(u.id)}/reset`, {});
    await showLink(t('set.reset_title', { name: u.name }), t('set.reset_text', { name: u.name }), url);
  } catch (e) { toast(offlineText(e)); }
}

async function deleteUser(u) {
  const yes = await ask({ title: t('set.user_delete_title'), text: t('set.user_delete_text', { name: u.name }), buttons: [
    { label: t('set.user_delete'), value: 'yes', kind: 'danger' }, { label: t('set.cancel'), value: null, kind: 'ghost' }] });
  if (!yes) return false;
  try {
    await request('DELETE', `/api/users/${encodeURIComponent(u.id)}`);
    return true;
  } catch (e) { toast(offlineText(e)); return false; }
}

/** Instellingen › Accounts: een korte samenvatting en de knop naar de accountpagina; de lijst zelf staat daar. */
const paintUsers = tracked('accounts', async () => {
  if (!CONFIG.isAdmin || !S.parts.accounts) return;
  const add = btn(t('set.invite'), invite, { kind: 'primary', disabled: !S.online });
  let head;
  try {
    if (!S.loaded) { paint('accounts', note(t('set.loading'))); return; } // wordt opnieuw getekend zodra de instellingen er zijn
    if (!S.online) throw new Offline(t('set.online_only'));
    const { total, week } = summarize(await request('GET', '/api/users'));
    const text = total === 1 ? t('acc.summary_one', { week: fmtNum(week) }) : t('acc.summary', { n: fmtNum(total), week: fmtNum(week) });
    if (S.parts['accounts-sub']) S.parts['accounts-sub'].textContent = text;
    head = row(text, btn(t('acc.all'), openAccounts, { kind: 'tint' }), t('acc.all_note'));
  } catch (e) {
    head = note(offlineText(e));
  }
  if (!S.open || S.view !== 'main') return;
  // Openbare Tick: de meldingen van gebruikers (src/admin.ts), een pagina van de server.
  const reports = CONFIG.openSignup
    ? row(t('set.reports'), btn(t('set.reports_open'), () => { location.href = '/admin/reports'; }), t('set.reports_note'))
    : null;
  paint('accounts', head, reports, row('', add));
});

/** Naar de accountpagina, als eigen stap in de geschiedenis (terug komt weer in de instellingen uit). */
const openAccounts = () => openSettings({ view: 'accounts' });

/** De accountpagina met de bouwstenen en acties van deze module. */
const buildAccounts = () => accountsPage({
  row, btn, note, seg, select, fmtDate, ago, offlineText, resetLink, deleteUser, back: leaveAccounts,
});

/** ← Terug op de accountpagina (en Esc): naar de instellingen; met terug als hij er als eigen stap bovenop kwam. */
function leaveAccounts() {
  if (S.stacked && history.state?.accounts) { history.back(); return; }
  history.replaceState({ settings: true }, '');
  openSettings({ push: false });
}

// ---------- 💾 Gegevens ----------

/** Laat een verborgen bestandskiezer een bestand kiezen; geeft de tekst of null. */
function pickFile(accept) {
  return new Promise((resolve) => {
    const input = /** @type {HTMLInputElement} */ (el('input', { type: 'file', accept, hidden: true }));
    input.addEventListener('change', async () => {
      const file = input.files?.[0];
      input.remove();
      resolve(file ? await file.text() : null);
    });
    input.addEventListener('cancel', () => { input.remove(); resolve(null); });
    S.root?.append(input);
    input.click();
  });
}

async function downloadBackup() {
  // Q-95: als webpagina in de native app het bestand zelf openen: het venster geeft de download aan de telefoon
  // (een link naar een blob, zoals hieronder, komt daar niet aan).
  if (isNative()) { location.href = '/api/export'; return; }
  try {
    let res;
    try { res = await fetch('/api/export'); } catch { throw new Offline(t('set.online_only')); }
    if (res.status === 401) { location.href = '/login'; return; }
    if (!res.ok) throw new Error(errorText(await res.json().catch(() => ({})), res.statusText));
    const name = /filename="([^"]+)"/.exec(res.headers.get('content-disposition') ?? '')?.[1] ?? 'tick-backup.json';
    const url = URL.createObjectURL(await res.blob());
    const a = el('a', { href: url, download: name, hidden: true });
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10_000);
  } catch (e) { toast(t('set.backup_failed', { reason: offlineText(e) })); }
}

async function restoreBackup() {
  const text = await pickFile('.json,application/json');
  if (text === null) return;
  let data;
  try { data = JSON.parse(text); } catch { data = null; }
  if (!data || data.app !== 'tick' || !Array.isArray(data.tasks)) { toast(t('err.backup_invalid')); return; }
  const places = Array.isArray(data.places) ? data.places.length : 0;
  const date = typeof data.exported_at === 'string' && !Number.isNaN(Date.parse(data.exported_at)) ? fmtDate(data.exported_at) : '?';
  const yes = await ask({
    title: t('set.restore_title'),
    text: `${t('set.restore_contents', { tasks: fmtNum(data.tasks.length), places: fmtNum(places), date })} ${t('set.restore_merge')}`,
    buttons: [{ label: t('set.restore_button'), value: 'yes' }, { label: t('set.cancel'), value: null, kind: 'ghost' }],
  });
  if (!yes) return;
  try {
    const r = await request('POST', '/api/import/backup', data);
    toast(t('set.restore_done', { tasks: fmtNum(r.tasks), places: fmtNum(r.places), skipped: fmtNum(r.skipped) }), 'ok');
    load();
  } catch (e) { toast(t('set.restore_failed', { reason: offlineText(e) })); }
}

// ---------- 🚚 Verhuizen (src/move.ts) ----------

/** Oude Tick: een verhuiscode maken en tonen, met de stappen voor de nieuwe Tick. */
async function moveOut() {
  let r;
  try { r = await withPassword((extra) => request('POST', '/api/move/code', extra)); } catch (e) { toast(t('move.failed', { reason: offlineText(e) })); return; }
  if (!r) return;
  const until = new Date(r.expires_at).toLocaleTimeString(dateLocale(), { hour: '2-digit', minute: '2-digit', timeZone: getTimeZone() });
  const stop = await modal({
    title: t('move.out_title'),
    body: [el('p', {}, t('move.out_text')), secret(t('move.code'), r.code),
      el('ol', { class: 'move-steps' }, el('li', {}, t('move.out_step1')), el('li', {}, t('move.out_step2')), el('li', {}, t('move.out_step3'))),
      el('p', {}, t('move.out_valid', { time: until }))],
    buttons: [{ label: t('move.close'), value: null }, { label: t('move.out_stop'), value: 'stop', kind: 'ghost' }],
  });
  if (stop !== 'stop') return;
  try {
    await request('DELETE', '/api/move/code');
    toast(t('move.out_stopped'), 'ok');
  } catch (e) { toast(t('move.failed', { reason: offlineText(e) })); }
}

/** Een venster dat openblijft tot `close()`, met een regel tekst en een voortgangsbalk. */
function progressBox(title) {
  const text = el('p', {}, '');
  const bar = /** @type {HTMLProgressElement} */ (el('progress', { class: 'move-progress', max: '1' }));
  const dialog = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'dialog', 'aria-labelledby': 'dialog-title' },
    el('h2', { id: 'dialog-title' }, title), text, bar, el('p', {}, t('move.busy_keep_open'))));
  dialog.addEventListener('cancel', (e) => e.preventDefault()); // Esc stopt het verhuizen niet halverwege
  document.body.append(dialog);
  dialog.showModal();
  return {
    set(line, part = null) {
      text.textContent = line;
      if (part === null) bar.removeAttribute('value'); else bar.value = part;
    },
    close() { if (dialog.open) dialog.close(); dialog.remove(); },
  };
}

const hostOf = (url) => { try { return new URL(url).host; } catch { return String(url ?? ''); } };

/** Nieuwe Tick: code plakken, zien wat er meekomt, verhuizen (eerst alles behalve bestanden, dan de bestanden één voor één). */
async function moveIn() {
  const input = /** @type {HTMLInputElement} */ (el('input', { type: 'text', autocomplete: 'off', spellcheck: 'false', placeholder: 'https://…/api/move/out/…' }));
  const code = await modal({
    title: t('move.in_title'),
    body: [el('p', {}, t('move.in_text')), field(t('move.in_field'), input)],
    buttons: [{ label: t('move.next'), value: () => input.value.trim() || (input.focus(), undefined) }, { label: t('set.cancel'), value: null, kind: 'ghost' }],
  });
  if (!code) return;
  let p;
  const check = progressBox(t('move.in_title'));
  check.set(t('move.checking'));
  try {
    p = await request('POST', '/api/move/preview', { code });
  } catch (e) {
    toast(t('move.failed', { reason: offlineText(e) }));
    return;
  } finally { check.close(); }
  const items = [
    t('move.count_tasks', { n: fmtNum(p.tasks) }),
    p.trash ? t('move.count_trash', { n: fmtNum(p.trash) }) : null,
    p.places ? t('move.count_places', { n: fmtNum(p.places) }) : null,
    p.lists ? t('move.count_lists', { n: fmtNum(p.lists) }) : null,
    p.settings ? t('move.count_settings', { n: fmtNum(p.settings) }) : null,
    p.files ? t('move.count_files', { n: fmtNum(p.files), size: fmtSize(p.bytes) }) : null,
    p.calendars ? t('move.count_calendars', { n: fmtNum(p.calendars) }) : null,
    p.background ? t('move.preview_background') : null,
  ].filter(Boolean);
  const notes = [
    p.shared ? t('move.preview_shared', { shared: fmtNum(p.shared) }) : null,
    p.files_blocked ? t('move.preview_files_blocked', { n: fmtNum(p.files_blocked) }) : null,
    p.calendars_blocked ? t('move.preview_calendars_blocked', { n: fmtNum(p.calendars_blocked) }) : null,
    t('move.preview_merge'),
  ].filter(Boolean);
  const go = await modal({
    title: t('move.preview_title', { source: hostOf(p.source) }),
    body: [p.account ? el('p', {}, t('move.preview_account', { name: p.account })) : null,
      el('ul', { class: 'move-steps' }, ...items.map((x) => el('li', {}, x))), ...notes.map((x) => el('p', {}, x))].filter(Boolean),
    buttons: [{ label: t('move.start'), value: 'go' }, { label: t('set.cancel'), value: null, kind: 'ghost' }],
  });
  if (go !== 'go') return;

  let r = null;
  // Q-95: alleen in de native app, en alleen als er een webhook meekomt: dan hoort je wachtwoord bij deze stap.
  if (p.needs_password) {
    r = await withPassword((extra) => request('POST', '/api/move/import', { code, ...extra }));
    if (!r) return;
  }
  const box = progressBox(t('move.busy_title'));
  let failed = 0;
  try {
    box.set(t('move.busy_tasks'));
    r ??= await request('POST', '/api/move/import', { code });
    const files = r.files ?? [];
    for (let i = 0; i < files.length; i++) {
      box.set(t('move.busy_files', { done: fmtNum(i + 1), total: fmtNum(files.length) }), i / files.length);
      try { await request('POST', '/api/move/file', { code, ...files[i] }); } catch (e) {
        if (e instanceof Offline) throw e;
        failed++;
      }
    }
    if (r.background) {
      box.set(t('move.busy_background'));
      try { await request('POST', '/api/move/background', { code }); } catch (e) { if (e instanceof Offline) throw e; }
    }
  } catch (e) {
    box.close();
    toast(t(r ? 'move.stopped' : 'move.failed', { reason: offlineText(e) }));
    if (r) load();
    return;
  }
  box.close();
  const skipped = (r.files_skipped ?? 0) + (r.calendars_skipped ?? 0) + (r.skipped ?? 0);
  await modal({
    title: t('move.done_title'),
    body: [
      el('p', {}, t('move.done_summary')),
      el('ul', { class: 'move-steps' }, ...[
        t('move.count_tasks', { n: fmtNum(r.tasks) }),
        r.places ? t('move.count_places', { n: fmtNum(r.places) }) : null,
        r.files?.length ? t('move.count_files_done', { n: fmtNum(r.files.length - failed) }) : null,
        r.calendars ? t('move.count_calendars', { n: fmtNum(r.calendars) }) : null,
      ].filter(Boolean).map((x) => el('li', {}, x))),
      failed ? el('p', {}, t('move.done_failed', { n: fmtNum(failed) })) : null,
      skipped ? el('p', {}, t('move.done_skipped', { n: fmtNum(skipped) })) : null,
      el('h3', { class: 'set-h3' }, t('move.next_title')),
      el('ol', { class: 'move-steps' }, el('li', {}, t('move.next_phone', { host: location.host })), el('li', {}, t('move.next_check')),
        el('li', {}, t('move.next_old', { source: hostOf(r.source) }))),
    ].filter(Boolean),
    buttons: [{ label: t('move.close'), value: 'ok' }],
  });
  // Instellingen, achtergrond en lijsten zijn veranderd: alles opnieuw laden.
  location.reload();
}

function paintData() {
  const off = !S.online;
  paint('data',
    row(t('set.backup'), btn(t('set.download'), downloadBackup, { disabled: off }), homeNote(t('set.backup_note') + (CONFIG.attachments ? ' · ' + t('set.backup_no_files') : ''))),
    row(t('set.restore'), btn(t('set.choose_file'), restoreBackup, { disabled: off }), homeNote(t('set.restore_note'))),
    ...importRows({ row, btn, homeNote, modal, off, fmtNum, fmtDate, offlineText }),
    row(t('set.move_in'), btn(t('set.move_in_button'), moveIn, { disabled: off }), homeNote(t('set.move_in_note'))),
    row(t('set.move'), btn(t('set.move_button'), moveOut, { disabled: off }), homeNote(t('set.move_note'))),
    CONFIG.attachments ? storageRow() : null);
}

/** Hoeveel ruimte je bijlagen innemen, en van hoeveel (als er een grens is); offline blijft het een streepje. */
function storageRow() {
  const value = el('span', { class: 'set-note' }, '–');
  track('data', request('GET', '/api/storage').then((r) => {
    value.textContent = r.max ? t('set.storage_of', { used: fmtSize(r.used), max: fmtSize(r.max) }) : fmtSize(r.used);
  }).catch(() => {}));
  return row(t('set.storage'), value, homeNote(t('set.storage_note')));
}

// ---------- 🛠 Geavanceerd ----------

function advancedBlock() {
  const keys = el('div', { class: 'set-keys' });
  const webhook = el('div', {});
  S.parts.keys = keys;
  S.parts.webhook = webhook;
  return block('sliders', t('set.advanced'), 'advanced', t('set.advanced_sub'),
    el('h3', { class: 'set-h3' }, t('set.keys')), keys, el('h3', { class: 'set-h3' }, t('set.webhook')), webhook);
}

function paintAdvanced() {
  const s = current();
  const off = !S.online;
  const lang = select(t('set.default_lang'), [['en', t('set.lang_en')], ['nl', t('set.lang_nl')]], s.defaultLocale,
    (v) => save({ defaultLocale: v }, () => { lang.value = current().defaultLocale; }), off);
  // De standaardtaal geldt voor de hele installatie: alleen de beheerder.
  paint('advanced', CONFIG.isAdmin ? row(t('set.default_lang'), lang, homeNote(t('set.default_lang_note'))) : null,
    // Demo zonder account (public/demoadmin.js): alleen de beheerder, alleen met DEMO = "true".
    CONFIG.demoAdmin ? demoAdminRow(row, seg) : null);
  paintWebhook();
  paintKeys();
}

function paintWebhook() {
  const s = S.settings ?? cachedSettings();
  const off = !S.online;
  const input = /** @type {HTMLInputElement} */ (el('input', {
    type: 'url', class: 'set-url', inputmode: 'url', autocomplete: 'off', disabled: off, 'aria-label': t('set.webhook'),
    placeholder: s.fallbackFromEnv ? t('set.webhook_from_install') : 'https://…',
  }));
  input.value = s.fallbackFromEnv ? '' : s.fallbackWebhook ?? '';
  const saveIt = async () => {
    const v = input.value.trim();
    // Leeg laten terwijl hij uit de installatie komt: niets veranderen, tenzij je hem expliciet uitzet.
    if (!v && s.fallbackFromEnv) return;
    if (v && CONFIG.nativeSession) { // Q-95: een adres zetten vraagt daar je wachtwoord; uitzetten niet
      const saved = await withPassword((extra) => request('PATCH', '/api/settings', { fallbackWebhook: v, ...extra }));
      if (!saved) return;
      setSettings(saved);
      toast(t('set.saved'), 'ok');
      paintWebhook();
      return;
    }
    if (await save({ fallbackWebhook: v })) paintWebhook();
  };
  const test = btn(t('set.test'), async () => {
    try {
      const r = await request('POST', '/api/settings/webhook-test', {});
      if (r.ok) toast(t('set.webhook_test_ok'), 'ok'); else toast(t('set.webhook_test_failed'));
    } catch (e) { toast(offlineText(e)); }
  }, { disabled: off || !(s.fallbackWebhook || s.fallbackFromEnv) });
  const offBtn = s.fallbackFromEnv ? btn(t('set.switch_off'), async () => { if (await save({ fallbackWebhook: '' })) paintWebhook(); }, { kind: 'danger', disabled: off }) : null;
  // Hier ingesteld (D1), ook "uit": Herstellen wist die rij, zodat het adres uit de installatie (als die er een heeft) weer geldt.
  // Voor een lid stuurt de server altijd fallbackEnvSet: false; dan gaat het hier nooit over de installatie.
  const own = !!s.fallbackOverride && !!s.fallbackEnvSet;
  const resetBtn = own ? btn(t('set.webhook_reset'), async () => { if (await save({ fallbackWebhook: null })) paintWebhook(); }, { disabled: off }) : null;
  paint('webhook',
    note(homeNote(s.fallbackFromEnv ? t('set.webhook_from_install_note') : t('set.webhook_note'))),
    el('div', { class: 'set-inline' }, input, btn(t('set.save'), saveIt, { kind: 'primary', disabled: off }), test, offBtn, resetBtn),
    own && S.online ? note(t('set.webhook_reset_note')) : null);
}

const kindLabel = (kind) => (kind === 'inbox' ? t('set.kind_inbox') : t('set.kind_full'));
const lastUsed = (iso) => (iso ? t('set.last_used', { when: ago(iso) }) : t('set.never_used'));

/**
 * Q-95: na het intrekken van een telefoon of sleutel: delen stopt daar niet mee. Alleen als je iets deelt. Eerst één keer
 * verversen, want er kan net nog iets gedeeld zijn; bij het openen van Instellingen vraagt dit niets.
 */
async function sharingHint() {
  await load().catch(() => {});
  const people = sharedPeople(CONFIG.userId);
  if (!people.length) return;
  await ask({ title: t('set.sharing_title'), text: t('set.sharing_text', { names: people.join(', ') }), buttons: [{ label: t('set.done'), value: null }] });
}

async function revokeKey(k) {
  const text = recent(k.last_used_at) ? `${t('set.revoke_text')} ${t('set.recent_warning')}` : t('set.revoke_text');
  const yes = await ask({ title: t('set.revoke_title', { name: k.name }), text, buttons: [
    { label: t('set.revoke'), value: 'yes', kind: 'danger' }, { label: t('set.cancel'), value: null, kind: 'ghost' }] });
  if (!yes) return;
  try {
    await request('DELETE', `/api/keys/${encodeURIComponent(k.id)}`);
    paintKeys();
    paintDevices();
    if (k.kind === 'full') await sharingHint();
  } catch (e) { toast(offlineText(e)); }
}

async function toggleEnv(k) {
  const off = !k.off;
  if (off && recent(k.last_used_at)) {
    const yes = await ask({ title: t('set.env_off_title'), text: t('set.recent_warning'), buttons: [
      { label: t('set.switch_off'), value: 'yes', kind: 'danger' }, { label: t('set.cancel'), value: null, kind: 'ghost' }] });
    if (!yes) return;
  }
  try {
    await request('PATCH', `/api/keys/${k.id}`, { off });
    paintKeys();
    paintDevices();
  } catch (e) { toast(offlineText(e)); }
}

async function newKey() {
  const answer = await askKey({ title: t('set.new_key'), text: t('set.new_key_text'), withKind: true });
  if (!answer) return;
  const key = await createKey(answer.name, answer.kind);
  if (!key) return;
  await modal({
    title: t('set.new_key'),
    // Het adres erbij: een koppeling (Home Assistant, Claude) vraagt om allebei.
    body: [el('p', {}, t('set.key_once', { name: key.name })), secret(t('set.key'), key.key), secret(t('set.tick_address'), location.origin)],
    buttons: [{ label: t('set.done'), value: 'ok' }],
  });
  paintKeys();
  paintDevices();
}

const paintKeys = tracked('keys', async () => {
  const add = btn(t('set.new_key_button'), newKey, { kind: 'tint', disabled: !S.online });
  let rows;
  try {
    if (!S.loaded) { paint('keys', note(t('set.loading'))); return; } // wordt opnieuw getekend zodra de instellingen er zijn
    if (!S.online) throw new Offline(t('set.online_only'));
    const r = await request('GET', '/api/keys');
    rows = [
      ...r.keys.map((k) => row(`${k.name}`, btn(t('set.revoke'), () => revokeKey(k), { kind: 'danger' }),
        [kindLabel(k.kind), `…${k.hint}`, t('set.created', { date: fmtDate(k.created_at) }), lastUsed(k.last_used_at)].join(' · '))),
      ...(CONFIG.isAdmin ? r.env : []).map((k) => el('div', {},
        row(t('set.env_key', { kind: kindLabel(k.kind) }), btn(k.off ? t('set.switch_on') : t('set.switch_off'), () => toggleEnv(k), { kind: k.off ? 'tint' : 'danger' }),
          [k.off ? t('set.env_is_off') : lastUsed(k.last_used_at), t('set.env_remove')].join(' · ')),
        el('p', { class: 'set-note' }, el('code', {}, `npx wrangler secret delete ${ENV_SECRET[k.id] ?? ''}`)))),
    ];
    if (!rows.length) rows = [note(t('set.no_keys'))];
  } catch (e) {
    rows = [note(offlineText(e))];
  }
  if (!S.open) return;
  // Bovenaan het adres van deze Tick, om te kopiëren voor een koppeling (Home Assistant, Claude, een script).
  paint('keys', secret(t('set.tick_address'), location.origin), note(t('set.tick_address_note')), ...rows, row('', add));
});

// ---------- openen en sluiten ----------

function build() {
  S.parts = {};
  const root = el('div', { id: 'settings', class: 'settings' },
    el('button', { type: 'button', class: 'set-back', onclick: () => closeSettings() }, t('set.back')),
    el('div', { class: 'set-list set-news-list' }, newsBlock()),
    group(t('set.group_use'), displayBlock(), block('place', t('set.places'), 'places'),
      CONFIG.calendarFeeds ? block('calendar', t('set.calendar'), 'calendar') : null),
    group(t('set.group_you'),
      block('bell', t('set.notifications'), 'push'),
      block('globe', t('set.time_block'), 'langtime'),
      block('user', t('set.account'), 'account'),
      block('phone', t('set.devices'), 'devices'),
      // voicetasks, makesmaller, aiduration: alleen als er minstens één AI-functie aanstaat voor deze persoon.
      aiFeatures().length ? block('sparkle', t('ai.settings'), 'ai') : null),
    group(t('set.group_admin'),
      CONFIG.isAdmin ? block('users', t('set.accounts'), 'accounts') : null,
      block('data', t('set.data'), 'data'),
      block('bolt', t('hatrigger.settings'), 'hatrigger'),
      advancedBlock(),
      block('download', t('upd.title'), 'update', versionText())));
  const blocks = () => [...root.querySelectorAll('details.set-block')].filter((d) => /** @type {HTMLDetailsElement} */ (d).open);
  // Een deel dat geen eigen plek heeft ('page': het eerste laden) hoort bij elk blok.
  S.ready = readySign(root, (part) => { const p = S.parts[part]; return p ? blocks().some((d) => d.contains(p)) : part === 'page'; }, () => blocks().length > 0);
  // toggle bubbelt niet, dus op de heenweg; een uitklapper binnen een blok (hulp bij Agenda's) telt niet.
  root.addEventListener('toggle', (e) => {
    if (S.root === root && /** @type {Element} */ (e.target).classList.contains('set-block')) S.ready?.check();
  }, true);
  return root;
}

export const isSettingsOpen = () => S.open;

/** Je naam en eerste letter bovenaan de zijbalk (#btn-account); zonder naam verborgen. */
export function paintMe(name) {
  const btn = document.querySelector('#btn-account');
  if (!btn) return;
  const n = String(name ?? '').trim();
  btn.hidden = !n;
  btn.querySelector('.name').textContent = n;
  btn.querySelector('.avatar').textContent = ([...n][0] ?? '').toUpperCase();
}

/** Klapt een blok open (bv. 'account') en scrolt ernaartoe. */
function reveal(section) {
  const d = S.parts[section]?.closest('details');
  if (!d) return;
  d.open = true;
  S.ready?.check(); // meteen, niet pas bij toggle
  d.scrollIntoView({ block: 'start' });
}

/**
 * Q-95: als webpagina in de native app alleen dit blok, open en zonder kopje: de app heeft zijn eigen titelbalk met
 * terug. De rest verbergt style.css (.set-single). Geeft false als dit blok er voor deze persoon niet is (agenda's op
 * een Tick zonder, AI-functies die uit staan): dan is er niets te tonen.
 */
function single(section) {
  const d = S.parts[section]?.closest('details');
  if (!d || !S.root) return false;
  S.single = true;
  d.open = true;
  S.ready?.check();
  d.classList.add('set-only');
  d.closest('.set-group')?.classList.add('set-only-group');
  S.root.classList.add('set-single');
  return true;
}

/** De geschiedenisstap van een weergave. */
const stepOf = (view) => (view === 'accounts' ? { settings: true, accounts: true } : { settings: true });

/** Zet de accountpagina in de middenkolom (de instellingen zelf bouwt openSettings hieronder). */
function mountAccounts() {
  S.view = 'accounts';
  S.parts = {};
  S.ready = null;
  S.root = buildAccounts();
  $('#main').append(S.root);
  document.body.classList.add('settings-open', 'accounts-open');
  render(); // titel Accounts en het adres #/accounts (zie updateHeader en writeHash)
  $('#main').scrollTop = 0;
  window.scrollTo(0, 0);
}

/**
 * Opent de instellingen in de middenkolom.
 * @param {{ push?: boolean, section?: string, view?: 'main' | 'accounts', only?: boolean }} [opts] push: een eigen stap
 *   in de geschiedenis (niet bij terug/vooruit); section: dit blok staat meteen open (bv. 'account', vanaf je naam in
 *   de zijbalk); view: 'accounts' is de accountpagina (alleen de beheerder), een weergave van deze pagina; only: alleen
 *   het blok `section` tonen (Q-95, als webpagina in de native app)
 */
export function openSettings({ push = true, section, view = 'main', only = false } = {}) {
  closeDrawer();
  if (view === 'accounts' && !CONFIG.isAdmin) view = 'main';
  if (S.open && view === S.view) { if (section) reveal(section); return; }
  if (S.open) {
    // Wisselen tussen de instellingen en de accountpagina: een stap erbij (vanuit de instellingen) of terug.
    const from = S.view;
    if (push) history.pushState(stepOf(view), '');
    else if (view === 'main' && history.state?.accounts) history.replaceState(stepOf('main'), ''); // via de knop Instellingen
    S.root?.remove();
    S.root = null;
    if (view === 'accounts') {
      S.stacked = from === 'main';
      mountAccounts();
      return;
    }
    S.open = false; // de instellingen opnieuw opbouwen zoals bij openen, zonder nieuwe stap; Accounts weer open
    S.view = 'main';
    S.stacked = false;
    document.body.classList.remove('accounts-open');
    openSettings({ push: false, section: section ?? 'accounts' });
    return;
  }
  S.open = true;
  S.stacked = false;
  if (push) history.pushState(stepOf(view), '');
  if (view === 'accounts') { mountAccounts(); return; }
  S.view = 'main';
  S.settings = cachedSettings();
  S.online = false;
  S.loaded = false;
  S.root = build();
  $('#main').append(S.root);
  document.body.classList.add('settings-open');
  render(); // de zijbalk zet de titel op Instellingen en markeert geen lijst meer (zie updateHeader)
  $('#main').scrollTop = 0;
  window.scrollTo(0, 0);
  paintHome(); // eerst met de laatst bekende waarden, uitgeschakeld
  if (section) reveal(section);
  // Het gevraagde blok bestaat hier niet: nooit dan maar de hele pagina tonen; de app sluit het venster.
  if (only && section && !single(section)) { finish('closed'); return; }
  paint('devices', note(t('set.loading')));
  track('update', paintUpdate(S.parts.update, { btn, getReg })); // Q-88: Tick bijwerken; werkt ook offline
  const reg = getReg().then((r) => { S.reg = r; S.regChecked = true; if (S.open) paintPush(); });
  watchPushReturn();
  watchCalendarReturn();
  track('page', Promise.all([reg, fetchSettings(), fetchAccount()]).then(() => { if (S.open) { paintHome(); paintDevices(); } }));
}

/** Verbergt de pagina zonder de geschiedenis te raken (voor popstate). */
export function hideSettings() {
  if (!S.open) return;
  S.open = false;
  S.root?.remove();
  S.root = null;
  S.view = 'main';
  S.stacked = false;
  S.single = false;
  document.body.classList.remove('settings-open', 'accounts-open');
  render(); // titel en lijst weer zoals daarvoor
}

/** Sluit de pagina; met een eigen stap in de geschiedenis via terug, zodat die stap niet blijft hangen. */
export function closeSettings() {
  if (!S.open) return;
  if (S.single) { finish('closed'); return; } // Q-95: de pagina is klaar; de native app sluit het venster
  // De accountpagina bovenop de instellingen: beide stappen terug, anders komt terug weer in de instellingen uit.
  const steps = history.state?.accounts && S.stacked ? 2 : history.state?.settings ? 1 : 0;
  if (steps) history.go(-steps); // popstate verbergt de pagina
  else hideSettings();
}


// Esc buiten een veld sluit de pagina (niet als er een dialoog, de kaart, een keuzemenu of het uitschuifmenu open is).
document.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape' || !S.open) return;
  if (document.querySelector('dialog[open]') || document.body.classList.contains('drawer-open') || document.body.classList.contains('map-open')) return;
  if (document.querySelector('.menu[role="menu"]')) return; // Q-70: het ⋯-menu van een agenda sluit eerst zelf
  if (e.target instanceof Element && e.target.closest('input, textarea, select, [contenteditable]')) return;
  e.stopPropagation();
  if (S.view === 'accounts') leaveAccounts();
  else closeSettings();
}, true);
