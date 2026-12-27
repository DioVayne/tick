// Q-95: Tick als "webpagina in de app". De native Android-app toont weinig gebruikte schermen (account, importeren en
// reservekopie) als pagina van de PWA in een eigen venster, al ingelogd (src/weblogin.ts). Dat venster opent de pagina
// met ?app=native; theme.js zet dan, vóór de stijl, de klasse `app-native` op <html> en onthoudt dat voor dit venster
// (sessionStorage `tick.native`), zodat het ook na een stap binnen de pagina geldt. In die stand:
// - verbergt style.css de eigen balken van de PWA (kopbalk, zijbalk, onderbalk, knoppen): de app heeft zijn eigen;
// - toont Instellingen alleen het gevraagde blok (/?settings=account, zie NATIVE_SECTIONS);
// - is /?map=1 alleen de kaart van de plekkiezer (mapRequest hieronder, pickOnMap in map.js);
// - komen er geen vragen om meldingen en geen service worker (dus geen web push): de app meldt zelf;
// - gaat een pagina die klaar is naar het vaste adres DONE_PATH: de app herkent dat adres en sluit het venster.
// Zonder ?app=native verandert er niets. De stand telt ook alleen in een websessie die de app zelf opende
// (CONFIG.nativeSession, zie app.js): een gewone browser met die parameter in het adres krijgt gewoon Tick.

const KEY = 'tick.native';
const THEME_KEY = 'tick.nativeTheme';

/**
 * De blokken van Instellingen die de app als eigen pagina opent (/?settings=<blok>&app=native): wat de app zelf niet
 * als eigen scherm heeft. Plekken, apparaten, weergave, meldingen en taal en tijd heeft de app zelf; de accountpagina
 * van de beheerder (`accounts`) is er bewust niet bij: beheer hoort in de browser.
 */
export const NATIVE_SECTIONS = ['account', 'data', 'calendar', 'hatrigger', 'advanced', 'ai'];

/** Het vaste adres waarop de app het venster sluit (de pagina zelf maakt src/weblogin.ts). */
export const DONE_PATH = '/app-done';

/** Draait deze pagina als webpagina in de native app? */
export const isNative = () => document.documentElement.classList.contains('app-native');

/**
 * De registratie van de service worker, of null; nog niet geregistreerd (eerste start, net bijgewerkt) dan hooguit
 * `ms` wachten tot hij klaar is. Q-112: als webpagina in de native app start hij nooit (app.js), dus daar meteen null:
 * de knoppen in Instellingen wachten hierop.
 * @param {ServiceWorkerContainer | undefined} worker navigator.serviceWorker
 * @returns {Promise<ServiceWorkerRegistration | null>}
 */
export const workerReg = (worker, ms = 5000) => (worker && !isNative()
  ? worker.getRegistration()
    .then((r) => r ?? Promise.race([worker.ready, new Promise((ok) => { setTimeout(() => ok(null), ms); })]))
    .then((r) => r ?? null).catch(() => null)
  : Promise.resolve(null));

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
 * Q-62: het blok van de korte link /cal (?settings=calendar) in een gewone browser, of null: dan opent de app de hele
 * pagina Instellingen met dat blok open. In de native app is hetzelfde adres een pagina met alleen dat blok
 * (nativeSection); ging de korte link daar voor, dan stond in de app de hele pagina Instellingen.
 * @param {URLSearchParams} params
 * @returns {string | null}
 */
export const linkedSection = (params) => (!isNative() && params.get('settings') === 'calendar' ? 'calendar' : null);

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

// ---------- de kaart van de plekkiezer (/?map=1&app=native) ----------

// Gelijk aan de server (src/location.ts) en de app (PlaceRules): de straal in meters en hoeveel plekken een taak heeft.
const RADIUS_MIN = 200;
const RADIUS_MAX = 2000;
const MAX_OTHERS = 9;
const NUM = '-?\\d{1,3}(?:\\.\\d{1,7})?';
const SPOT = new RegExp(`^(${NUM}),(${NUM}),(\\d{1,5})$`);

/**
 * Eén plek uit het adres: "<lat>,<lng>,<straal>" met gewone cijfers. Iets anders (ook een plek buiten de wereld) is
 * geen plek; de straal komt binnen de grenzen van de schuif.
 * @returns {{ lat: number, lng: number, radius: number } | null}
 */
function spotOf(text) {
  const m = SPOT.exec(text ?? '');
  if (!m) return null;
  const lat = Number(m[1]), lng = Number(m[2]);
  if (!(lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180)) return null;
  return { lat, lng, radius: Math.min(RADIUS_MAX, Math.max(RADIUS_MIN, Number(m[3]))) };
}

/**
 * Wat de app van de kaart vraagt (/?map=1&at=<lat>,<lng>,<straal>&exit=1&others=<plek>;<plek>…), of null als dit adres
 * geen kaart vraagt. `at` is de plek in de hand (zonder: de kaart begint waar hij wil), `exit` of de cirkel voor vertrek
 * is, `others` de andere plekken van de taak. Wat niet klopt, valt weg: het adres kan de kaart nooit iets anders laten doen.
 * @param {URLSearchParams} params
 * @returns {{ at: { lat: number, lng: number, radius: number } | null, exit: boolean, others: { lat: number, lng: number, radius: number }[] } | null}
 */
export function mapRequest(params) {
  if (params.get('map') !== '1') return null;
  const others = (params.get('others') ?? '').split(';').slice(0, MAX_OTHERS).map(spotOf).filter((s) => s !== null);
  return { at: spotOf(params.get('at')), exit: params.get('exit') === '1', others };
}

/**
 * Het adres voor een gekozen plek: het vaste adres met `why=place` en precies vier waarden. De app leest ze streng
 * (WebAddress.placeResult): getallen binnen hun grenzen, de naam als gewone tekst van hooguit 100 tekens. `name` is
 * leeg zolang geen zoekresultaat de pin een naam gaf; de app geeft de plek dan zelf een naam.
 * @param {{ lat: number, lng: number, radius: number, name?: string }} spot
 */
export const placeUrl = (spot) => `${DONE_PATH}?why=place&lat=${encodeURIComponent(spot.lat)}&lng=${encodeURIComponent(spot.lng)}`
  + `&radius=${encodeURIComponent(spot.radius)}&name=${encodeURIComponent(String(spot.name ?? '').slice(0, 100))}`;

/** De kaart is klaar met een plek: naar het vaste adres, zoals `finish`. */
export function finishPlace(spot) {
  location.replace(placeUrl(spot));
}

/**
 * Klaar met typen in dit veld: het toetsenbord weg, alleen in de native app. Daar wordt de pagina korter zolang het
 * toetsenbord open is (in een browser schuift het eroverheen), en bleef er op de kaart van de zoekresultaten een streep over.
 */
export function foldKeyboard(field) {
  if (isNative()) field.blur();
}
