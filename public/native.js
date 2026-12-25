// Q-95: Tick als "webpagina in de app". De native Android-app toont weinig gebruikte schermen (account, importeren en
// reservekopie) als pagina van de PWA in een eigen venster, al ingelogd (src/weblogin.ts). Dat venster opent de pagina
// met ?app=native; theme.js zet dan, vóór de stijl, de klasse `app-native` op <html> en onthoudt dat voor dit venster
// (sessionStorage `tick.native`), zodat het ook na een stap binnen de pagina geldt. In die stand:
// - verbergt style.css de eigen balken van de PWA (kopbalk, zijbalk, onderbalk, knoppen): de app heeft zijn eigen;
// - toont Instellingen alleen het gevraagde blok (/?settings=account, zie NATIVE_SECTIONS);
// - komen er geen vragen om meldingen en geen service worker (dus geen web push): de app meldt zelf;
// - gaat een pagina die klaar is naar het vaste adres DONE_PATH: de app herkent dat adres en sluit het venster.
// Zonder ?app=native verandert er niets. De stand telt ook alleen in een websessie die de app zelf opende
// (CONFIG.nativeSession, zie app.js): een gewone browser met die parameter in het adres krijgt gewoon Tick.

const KEY = 'tick.native';
const THEME_KEY = 'tick.nativeTheme';

/** De blokken van Instellingen die de app als eigen pagina opent (/?settings=<blok>&app=native). */
export const NATIVE_SECTIONS = ['account', 'data'];

/** Het vaste adres waarop de app het venster sluit (de pagina zelf maakt src/weblogin.ts). */
export const DONE_PATH = '/app-done';

/** Draait deze pagina als webpagina in de native app? */
export const isNative = () => document.documentElement.classList.contains('app-native');

/**
 * Toch geen webpagina in de app (een gewone browser met ?app=native in het adres): alles terug zoals het zonder was.
 * Het thema komt weer uit de keuze van dit apparaat, of volgt het systeem.
 */
export function leaveNative() {
  const root = document.documentElement;
  root.classList.remove('app-native');
  let theme = null;
  try {
    sessionStorage.removeItem(KEY);
    sessionStorage.removeItem(THEME_KEY);
    theme = localStorage.getItem('tick.theme');
  } catch { /* geen opslag */ }
  if (theme === 'light' || theme === 'dark') root.dataset.theme = theme;
  else delete root.dataset.theme;
}

/**
 * Het blok van Instellingen dat dit adres vraagt, of null (geen of een onbekend blok).
 * @param {URLSearchParams} params
 * @returns {string | null}
 */
export function nativeSection(params) {
  const asked = params.get('settings');
  return asked !== null && NATIVE_SECTIONS.includes(asked) ? asked : null;
}

/**
 * Het adres voor een pagina die klaar is. `why` is alleen een hint voor de app (closed, logout, deleted): de app
 * vraagt daarna zelf aan de server hoe het ervoor staat en logt nooit uit op het woord van een pagina.
 * @param {'closed' | 'logout' | 'deleted'} why
 */
export const doneUrl = (why) => `${DONE_PATH}?why=${encodeURIComponent(why)}`;

/** De pagina is klaar: naar het vaste adres, zonder stap in de geschiedenis (terug komt hier niet meer). */
export function finish(why) {
  location.replace(doneUrl(why));
}
