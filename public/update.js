// Q-88: Instellingen › Tick bijwerken. Toont welke versie je hebt en kijkt op verzoek of er een nieuwere is.
// Web (overal): de service worker zoekt een nieuwe sw.js (registration.update()); daarnaast vergelijken we de nieuwste
// versie in news.js met de geladen. sw.js zet een nieuwe versie zelf meteen actief (skipWaiting in install), dus "Nu
// herladen" wacht hooguit tot die klaar is en laadt dan opnieuw. In de Android-app ook de app: de Play-app via de Play
// Store, de officiële app (GitHub) door zijn versionCode (?appv=) te vergelijken met GET /api/app/latest.
import { request } from './api.js';
import { appVersion, isInApp, knownAppPackage } from './androidapp.js';
import { RELEASES_URL, appUpdatePlan, playIntent } from './applink.js';
import { dateLocale, t } from './i18n.js';
import { NEWS } from './news.js';
import { el } from './render.js';
import CONFIG from './settings.js';

const WAIT_MS = 15_000;

/** De versie van de web-app: de dag van de nieuwste versie in Wat is er nieuw (de web-app heeft geen nummer). */
const webVersion = () => NEWS[0]?.date ?? '';
const dayText = (iso) => new Date(`${iso}T12:00:00Z`).toLocaleDateString(dateLocale(), { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });

const plan = () => appUpdatePlan({ inApp: isInApp(), appVersion: appVersion(), pkg: knownAppPackage(), playStoreUrl: CONFIG.playStoreUrl });

/** De regel onder de titel: welke versie je nu hebt. */
export function versionText() {
  const web = t('upd.web_version', { date: dayText(webVersion()) });
  const v = appVersion();
  return v > 0 ? `${web} · ${t('upd.app_version', { code: v })}` : web;
}

/** Wacht tot een nieuwe service worker actief is (of mislukt); hooguit WAIT_MS. */
function settled(sw) {
  if (!sw) return Promise.resolve();
  return new Promise((ok) => {
    const done = () => { if (sw.state === 'activated' || sw.state === 'redundant') ok(); };
    sw.addEventListener('statechange', done);
    setTimeout(ok, WAIT_MS);
    done();
  });
}

/**
 * Is er een nieuwere web-app? 'new', 'latest' of 'offline'.
 * @param {() => Promise<ServiceWorkerRegistration | null>} getReg
 */
export async function checkWeb(getReg) {
  if (!navigator.onLine) return 'offline';
  let fresh = false;
  const reg = await getReg();
  if (reg) {
    try {
      await reg.update();
    } catch {
      return 'offline';
    }
    const sw = reg.installing ?? reg.waiting;
    if (sw) {
      await settled(sw);
      fresh = true;
    }
  }
  try {
    // Een verse kopie van news.js (de service worker haalt hem eerst van het netwerk): een nieuwere versie bovenaan?
    const mod = await import(`./news.js?fresh=${Date.now()}`);
    if ((mod.NEWS?.[0]?.date ?? '') > webVersion()) fresh = true;
  } catch {
    if (!fresh) return 'offline';
  }
  return fresh ? 'new' : 'latest';
}

/** De nieuwste officiële app, of null (niet na te gaan). */
async function latestApp() {
  try {
    const r = await request('GET', '/api/app/latest');
    return r && typeof r.code === 'number' ? r : null;
  } catch {
    return null;
  }
}

/** Wat er over de Android-app te zeggen en te doen is, na een controle (checked) of vooraf. */
async function appPart(checked) {
  const p = plan();
  if (p === 'none' || p === 'own') return [];
  if (p === 'play') {
    return [el('p', { class: 'set-note' }, t('upd.play_note')),
      el('div', { class: 'set-inline' }, el('a', { class: 'set-btn ghost', href: playIntent() }, t('upd.play_button')))];
  }
  if (p === 'old') {
    return [el('p', { class: 'set-note' }, t('upd.old_app'), ' ',
      el('a', { href: RELEASES_URL, target: '_blank', rel: 'noopener' }, t('upd.github_link')))];
  }
  if (!checked) return [];
  const latest = await latestApp();
  if (!latest) return [el('p', { class: 'set-note' }, t('upd.app_unknown'))];
  if (latest.code <= appVersion()) return [el('p', { class: 'set-note' }, t('upd.app_latest'))];
  return [el('p', { class: 'set-note upd-new' }, t('upd.app_new', { version: latest.version })),
    el('div', { class: 'set-inline' },
      el('a', { class: 'set-btn primary', href: latest.url, rel: 'noopener' }, t('upd.app_download')),
      latest.page ? el('a', { class: 'set-btn ghost', href: latest.page, target: '_blank', rel: 'noopener' }, t('upd.app_whats_in')) : null)];
}

/**
 * Tekent de inhoud van het blok in `body`.
 * @param {HTMLElement} body
 * @param {{ btn: Function, getReg: () => Promise<ServiceWorkerRegistration | null> }} kit
 */
export async function paintUpdate(body, { btn, getReg }) {
  const result = el('div', { class: 'upd-result', 'aria-live': 'polite' });
  const check = btn(t('upd.check'), async () => {
    check.disabled = true;
    result.replaceChildren(el('p', { class: 'set-note' }, t('upd.checking')));
    const web = await checkWeb(getReg);
    const nodes = [];
    if (web === 'offline') nodes.push(el('p', { class: 'set-note' }, t('upd.offline')));
    else if (web === 'new') {
      nodes.push(el('p', { class: 'set-note upd-new' }, t('upd.web_new')),
        el('div', { class: 'set-inline' }, btn(t('upd.reload'), () => location.reload(), { kind: 'primary' })));
    } else nodes.push(el('p', { class: 'set-note' }, t('upd.web_latest')));
    if (web !== 'offline') nodes.push(...await appPart(true));
    else nodes.push(...await appPart(false));
    result.replaceChildren(...nodes);
    check.disabled = false;
  }, { kind: 'tint' });
  body.replaceChildren(el('div', { class: 'set-inline' }, check), result); // de versie staat al naast de titel
  result.replaceChildren(...await appPart(false));
}
