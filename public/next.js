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
const NONCE_RE = /^[A-Za-z0-9_-]{8,128}$/;

/**
 * Het koppelgeheim van de Android-app (pairnonce=…, zie PairNonce.java) uit een query, of uit het next-pad erin (de
 * loginpagina na een start zonder sessie). Null als er geen geldig is.
 * @param {string} search
 */
export function pairNonceFrom(search) {
  const params = new URLSearchParams(search);
  let value = params.get('pairnonce');
  const next = params.get('next');
  if (value === null && next) {
    try { value = new URL(safeNext(next), 'https://x.invalid').searchParams.get('pairnonce'); } catch { value = null; }
  }
  return value && NONCE_RE.test(value) ? value : null;
}

/**
 * Onthoudt het koppelgeheim voor dit tabblad (de app). Nodig omdat aanmelden of inloggen het pad niet altijd
 * meeneemt: na een nieuw account komt de app op /?app=android&pair=1 zonder pairnonce.
 * @param {string} search
 */
export function rememberPairNonce(search) {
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
