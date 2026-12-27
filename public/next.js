// Waar je na het inloggen heen gaat: alleen een pad op deze site, nooit een andere host.
// Stuurtekens (ook tab, LF en CR, die de browser uit een URL haalt) en backslashes worden geweigerd.
export function safeNext(raw) {
  if (!raw || !raw.startsWith('/') || raw.startsWith('//') || /[\u0000-\u001f\u007f\\]/.test(raw)) return '/';
  return raw;
}

/**
 * Waar je na het inloggen of aanmelden heen gaat. In de Android-app (of als het pad al app=android heeft) komen
 * app=android en pair=1 erbij, zodat de app opnieuw koppelt met de sleutel van wie nu is ingelogd.
 * @param {string | null} raw
 * @param {boolean} inApp
 */
export function afterLogin(raw, inApp) {
  const path = safeNext(raw);
  const url = new URL(path, 'https://x.invalid');
  if (!inApp && url.searchParams.get('app') !== 'android') return path;
  url.searchParams.set('app', 'android');
  url.searchParams.set('pair', '1');
  // De URL-parser normaliseert het pad ('/.//x' wordt '//x', een andere host): daarom het resultaat opnieuw controleren.
  const out = url.pathname + url.search + url.hash;
  return safeNext(out) === out ? out : '/?app=android&pair=1';
}

/**
 * Haalt /config.js (met userId) uit elke cache van de service worker. Na inloggen of uitloggen mag een trage
 * verbinding nooit de config van de vorige gebruiker uit de cache opleveren.
 */
export async function forgetCachedConfig() {
  try {
    for (const k of await caches.keys()) await (await caches.open(k)).delete('/config.js');
  } catch { /* geen Cache Storage */ }
}

const NONCE_KEY = 'tick.pairNonce';
const UNLINK_KEY = 'tick.unlink';
const NONCE_RE = /^[A-Za-z0-9_-]{8,128}$/;

/**
 * Het koppelgeheim van de Android-app (pairnonce=…, zie PairNonce.java) uit een query, of uit het next-pad erin (de
 * loginpagina na een start zonder sessie). Null als er geen geldig is.
 * @param {string} search
 */
export const pairNonceFrom = (search) => secretFrom(search, 'pairnonce');

/**
 * Q-111: het uitloggeheim van de Android-app (unlink=…, vanaf 1.15.26; zie LogoutLink.java), op dezelfde plekken.
 * @param {string} search
 */
export const unlinkSecretFrom = (search) => secretFrom(search, 'unlink');

/** @param {string} search @param {string} name */
function secretFrom(search, name) {
  const params = new URLSearchParams(search);
  let value = params.get(name);
  const next = params.get('next');
  if (value === null && next) {
    try { value = new URL(safeNext(next), 'https://x.invalid').searchParams.get(name); } catch { value = null; }
  }
  return value && NONCE_RE.test(value) ? value : null;
}

/**
 * Onthoudt het koppelgeheim en het uitloggeheim voor dit tabblad (de app). Nodig omdat aanmelden of inloggen het pad
 * niet altijd meeneemt: na een nieuw account komt de app op /?app=android&pair=1 zonder pairnonce. Alleen in
 * sessionStorage: localStorage deelt de app met Chrome, en uitloggen in een gewone browser mag de telefoon nooit
 * ontkoppelen.
 * @param {string} search
 */
export function rememberPairNonce(search) {
  const unlink = unlinkSecretFrom(search);
  if (unlink) try { sessionStorage.setItem(UNLINK_KEY, unlink); } catch { /* geen opslag: dan logt alleen Tick zelf uit */ }
  const value = pairNonceFrom(search);
  if (!value) return;
  try { sessionStorage.setItem(NONCE_KEY, value); } catch { /* geen opslag: dan vraagt de app het even */ }
}

/** Het onthouden koppelgeheim, of null. */
export function pairNonce() {
  try {
    const value = sessionStorage.getItem(NONCE_KEY);
    return value && NONCE_RE.test(value) ? value : null;
  } catch {
    return null;
  }
}

/**
 * Q-111: het uitloggeheim als deze pagina in de Android-app draait en die het meegaf; anders null (een gewone browser,
 * een oudere app). Alleen dan logt "Alleen hier uitloggen" ook de widget en de meldingen van deze telefoon uit.
 */
export function unlinkSecret() {
  try {
    const value = inAndroidApp() ? sessionStorage.getItem(UNLINK_KEY) : null;
    return value && NONCE_RE.test(value) ? value : null;
  } catch {
    return null;
  }
}

const WINDOW_KEYS = ['tick.app', 'tick.appVersion', UNLINK_KEY];

/**
 * Q-111: Android ruimt Chrome op de achtergrond op. Het venster van de app komt daarna terug met een lege
 * sessionStorage, maar met zijn history.state. Daarom staat wat de app meegaf ook daar (tickApp): net als sessionStorage
 * is dat alleen van dit venster. Zet eerst terug wat ontbreekt en geeft het daarna bij elke stap mee. Zonder uitloggeheim
 * (een gewone browser, een oudere app) blijft history.state zoals het was.
 * @param {History} [h] @param {Storage} [s]
 */
export function keepWindow(h = history, s = sessionStorage) {
  const kept = h.state?.tickApp;
  for (const k of WINDOW_KEYS) if (typeof kept?.[k] === 'string' && s.getItem(k) === null) s.setItem(k, kept[k]);
  const add = (/** @type {any} */ state) => {
    if (s.getItem(UNLINK_KEY) === null) return state;
    return { ...state, tickApp: Object.fromEntries(WINDOW_KEYS.flatMap((k) => { const v = s.getItem(k); return v === null ? [] : [[k, v]]; })) };
  };
  for (const m of /** @type {const} */ (['pushState', 'replaceState'])) {
    const own = h[m];
    h[m] = (state, ...rest) => own.call(h, add(state), ...rest);
  }
  if (s.getItem(UNLINK_KEY) !== null) h.replaceState(h.state, '');
}

/** Na het koppelen: het geheim is gebruikt. */
export function forgetPairNonce() {
  try { sessionStorage.removeItem(NONCE_KEY); } catch { /* geen opslag */ }
}

/** Draait deze pagina in de Android-app? Dezelfde test als androidapp.js. */
export function inAndroidApp() {
  try {
    return sessionStorage.getItem('tick.app') === 'android' || document.referrer.startsWith('android-app://');
  } catch {
    return false;
  }
}
