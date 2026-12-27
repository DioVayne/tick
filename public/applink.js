// Intent-links naar de Android-app. Geen imports, zodat de tests dit bestand los kunnen laden.

/** De officiële Android-app (GitHub Releases); ook nodig in src/assetlinks.ts. */
export const OFFICIAL_PACKAGE = 'nl.detussenpartij.tick';

/** Waar je de officiële app downloadt; daar gaat Chrome heen als de app er (nog) niet is. */
export const RELEASES_URL = 'https://github.com/DioVayne/tick/releases/latest';

/**
 * Geeft de eenmalige koppelcode en het adres van deze Tick aan de app. Met fallback opent Chrome dat adres als de app
 * niet geïnstalleerd is. Met nonce gaat het koppelgeheim terug dat de app meegaf toen hij Tick opende (pairnonce):
 * alleen dan koppelt de app zonder te vragen. Een oudere app negeert het.
 */
export const pairIntent = (pkg, code, base, fallback, nonce) => `intent://pair?code=${encodeURIComponent(code)}`
  + (base ? `&base=${encodeURIComponent(base)}` : '')
  + (nonce ? `&nonce=${encodeURIComponent(nonce)}` : '')
  + `#Intent;scheme=tick;package=${pkg};`
  + (fallback ? `S.browser_fallback_url=${encodeURIComponent(fallback)};` : '')
  + 'end';

/** Q-111: logt de app op deze telefoon uit (widget, meldingen, sleutel); alleen met het geheim dat hij zelf meegaf. */
export const logoutIntent = (pkg, secret) =>
  `intent://logout?secret=${encodeURIComponent(secret)}#Intent;scheme=tick;package=${pkg};end`;

/** De Play-versie van de app (app.ticktodo.nl); ook in src/assetlinks.ts. */
export const PLAY_PACKAGE = 'nl.ticktodo.app';

/** Het package van de app uit document.referrer van een TWA-start (android-app://<package>/), of null. */
export const packageFromReferrer = (referrer) =>
  /^android-app:\/\/([A-Za-z][\w]*(?:\.[A-Za-z][\w]*)+)(?:\/|$)/.exec(referrer ?? '')?.[1] ?? null;

/**
 * Alleen een bekende Tick-app mag een koppelcode krijgen: de officiële, de Play-versie of ANDROID_PACKAGE van een
 * eigen build. Een andere app kan Tick openen met zichzelf als referrer; die krijgt nooit een code (en dus geen sleutel).
 */
export const trustedPackage = (pkg, configured) =>
  !!pkg && (pkg === OFFICIAL_PACKAGE || pkg === PLAY_PACKAGE || (!!configured && pkg === configured));

/**
 * Opent de instellingen van de app (meldingen, locatie). Met show springt de app naar dat blok (Q-67: 'phonecal' =
 * Agenda's van deze telefoon, vanaf PHONECAL_APP_VERSION); een oudere app opent gewoon bovenaan.
 */
export const settingsIntent = (pkg, show) =>
  `intent://settings${show ? `?show=${encodeURIComponent(show)}` : ''}#Intent;scheme=tick;package=${pkg};end`;

/** Q-67: vanaf deze versionCode geeft de app zijn versie mee (appv) en springt hij naar "Agenda's van deze telefoon". */
export const PHONECAL_APP_VERSION = 44;

/** De versionCode uit ?appv= van de app, of 0 (geen of onleesbaar: een oudere app). */
export const parseAppVersion = (raw) => (/^\d{1,6}$/.test(raw ?? '') ? Number(raw) : 0);

/**
 * Q-67: wat Instellingen › Agenda's bovenaan toont over de agenda's van de telefoon.
 * 'open' / 'manage': knop die het blok in de app opent (nog geen / al wel telefoonagenda's); 'explain': in een oudere
 * app een uitleg waar het staat; 'browser': buiten de app een regel over de Android-app; null: niets, als webpagina in
 * de native app (Q-118), want daar ben je al in de app.
 * @param {{ native: boolean, inApp: boolean, appVersion: number, hasPhoneFeeds: boolean }} s
 * @returns {'open' | 'manage' | 'explain' | 'browser' | null}
 */
export const phoneCalOffer = ({ native, inApp, appVersion, hasPhoneFeeds }) => {
  if (native) return null;
  if (!inApp) return 'browser';
  if (appVersion < PHONECAL_APP_VERSION) return 'explain';
  return hasPhoneFeeds ? 'manage' : 'open';
};

/**
 * Wat doet de PWA na het koppelen met meldingen? De app vraagt zelf om de toestemming; de PWA wacht daarop.
 * @param {string} permission Notification.permission
 * @param {boolean} subscribed is er al een push-abonnement
 * @returns {'subscribe' | 'wait' | 'none'}
 */
export const pushAction = (permission, subscribed) => {
  if (subscribed || permission === 'denied') return 'none';
  return permission === 'granted' ? 'subscribe' : 'wait';
};

/**
 * Wat doet de PWA met meldingen bij een gewone start in de app (zonder koppelen)? Abonneren als de app toestemming
 * heeft en er nog geen abonnement is, bijvoorbeeld na een update van een versie die het niet deed. Niet als je het op
 * dit apparaat zelf uitzette, en niet wachten: zonder toestemming blijft de schakelaar in Instellingen over.
 * @param {string} permission Notification.permission
 * @param {boolean} subscribed is er al een push-abonnement
 * @param {boolean} turnedOff zelf uitgezet op dit apparaat
 * @returns {'subscribe' | 'none'}
 */
export const startPushAction = (permission, subscribed, turnedOff) =>
  !turnedOff && !subscribed && permission === 'granted' ? 'subscribe' : 'none';

/** Zo lang blijft de locatiebalk weg na wegklikken (bij dezelfde status). */
export const LOC_BAR_SNOOZE_MS = 3 * 24 * 60 * 60 * 1000;

/**
 * Telefoons waarop locatiemeldingen niet werken: geen locatietoegang "altijd" of meldingen uit. Een telefoon zonder
 * gemelde status (oude app) telt niet mee: daar weten we het niet.
 * @param {{ key_id: string, status: { location: string, notifications: boolean } | null }[]} phones uit GET /api/devices
 */
export const locationProblems = (phones) =>
  phones.filter((p) => p.status && (p.status.location !== 'always' || !p.status.notifications));

/** Sleutel voor het wegklikken: verandert zodra een telefoon een andere status meldt, dan komt de balk terug. */
export const problemKey = (problems) =>
  problems.map((p) => `${p.key_id}:${p.status.location}:${p.status.notifications}`).sort().join('|');

/**
 * Toont Tick de balk "locatiemeldingen werken niet"? In de app altijd (daar verwacht je ze), elders alleen als er een
 * open taak met een plek is. Weggeklikt: niet bij dezelfde status, tot LOC_BAR_SNOOZE_MS voorbij is.
 * @param {{ problems: any[], inApp: boolean, hasLocationTasks: boolean, dismissed: { key: string, at: number } | null, now: number }} s
 */
export const showLocationBar = ({ problems, inApp, hasLocationTasks, dismissed, now }) => {
  if (!problems.length || !(inApp || hasLocationTasks)) return false;
  return !(dismissed && dismissed.key === problemKey(problems) && now - dismissed.at < LOC_BAR_SNOOZE_MS);
};

/** Q-88: de Play Store-pagina van de Play-app; zonder Play Store opent Chrome de webpagina. */
export const playIntent = (pkg = PLAY_PACKAGE) =>
  `intent://details?id=${pkg}#Intent;scheme=market;package=com.android.vending;`
  + `S.browser_fallback_url=${encodeURIComponent(`https://play.google.com/store/apps/details?id=${pkg}`)};end`;

/**
 * Q-88: hoe Instellingen › Tick bijwerken de Android-app bijwerkt.
 * 'none': niet in de app; 'play': de Play-app (Play toont zelf Bijwerken); 'github': de officiële app, vergelijken met
 * de nieuwste GitHub-release; 'old': een oudere officiële app zonder versienummer (uitleg en link); 'own': een eigen build.
 * Zonder bekend package geldt een Tick met PLAY_STORE_URL als Play, anders als de officiële app.
 * @param {{ inApp: boolean, appVersion: number, pkg: string | null, playStoreUrl?: string | null }} s pkg: knownAppPackage()
 * @returns {'none' | 'play' | 'github' | 'old' | 'own'}
 */
export const appUpdatePlan = ({ inApp, appVersion, pkg, playStoreUrl }) => {
  if (!inApp) return 'none';
  if (pkg === PLAY_PACKAGE || (!pkg && playStoreUrl)) return 'play';
  if (pkg && pkg !== OFFICIAL_PACKAGE) return 'own'; // ANDROID_PACKAGE van een eigen build
  return appVersion > 0 ? 'github' : 'old';
};

/**
 * Het adres zonder wat de Android-app meegaf (app, appv, pair, pairnonce, unlink), of null als er niets uit hoeft.
 * Als webpagina in de native app (native.js) blijft ?app=native staan: na draaien van het scherm maakt de app een nieuw
 * venster met hetzelfde adres en zonder sessionStorage, en dan moet het weer die ene pagina zijn en niet heel Tick.
 * @param {string} href
 * @param {boolean} native
 * @returns {string | null} pad, zoekdeel en anker
 */
export function withoutAppParams(href, native) {
  const url = new URL(href);
  const gone = ['app', 'appv', 'pair', 'pairnonce', 'unlink'].filter((k) => url.searchParams.has(k) && !(native && k === 'app' && url.searchParams.get(k) === 'native'));
  if (!gone.length) return null;
  for (const k of gone) url.searchParams.delete(k);
  return url.pathname + url.search + url.hash;
}
