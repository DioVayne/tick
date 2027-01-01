'use strict';

// App-shell voor offline gebruik. Network-first: online krijg je altijd de nieuwste versie, offline de laatst bewaarde,
// en nooit een mix van oude en nieuwe modules in één pagina (zie openPage). Verhoog de versie bij elke wijziging in
// public/, hier én in index.html (<meta name="tick-shell">, test/sw-versie.test.ts): daaraan ziet de worker of de server al
// een andere versie heeft dan deze cache.
const CACHE = 'tick-shell-v189';
const SHELL = [
  '/', '/app.js', '/api.js', '/db.js', '/store.js', '/uuid.js', '/render.js', '/review.js', '/planner.js', '/agenda.js', '/agendagrid.js', '/agendapick.js', '/ics.js', '/manager.js', '/taskcard.js', '/push.js', '/logout.js', '/style.css', '/sortable.min.js',
  '/markdown.js', '/lists.js', '/editor.js', '/sidebar.js', '/detail.js', '/listpicker.js', '/listmenu.js', '/dialog.js',
  '/repeat.js', '/i18n.js', '/config.js', '/settings.js', '/repeatpicker.js', '/places.js', '/map.js', '/leaflet.js', '/leaflet.css',
  '/theme.js', '/settingsview.js', '/setready.js', '/accounts.js', '/accountsview.js', '/androidapp.js', '/applink.js', '/swclick.js', '/swcheck.js', '/next.js', '/native.js', '/trash.js', '/share.js', '/sharedlist.js', '/copies.js', '/confetti.js', '/celebrate.js', '/attachments.js', '/calendar.js', '/calendarview.js', '/calhelp.js', '/calurl.js', '/calreturn.js', '/qr.js', '/help.js', '/datepicker.js', '/timepicker.js', '/icons.js', '/popover.js', '/swipe.js', '/badge.js', '/today.js', '/todayagenda.js', '/clock.js', '/route.js', '/drive.js', '/driveview.js', '/composer.js', '/sharein.js', '/quickdate.js', '/hatrigger.js', '/hatriggersettings.js', '/condall.js', '/condwait.js', '/voicetasks.js', '/voicetasks.css', '/makesmaller.js', '/makesmaller.css', '/aiduration.js', '/aiduration.css', '/aifeatures.js', '/aifeatures.css', '/aimanager.js', '/aimanager.css', '/aisort.js', '/update.js', '/lapse.js', '/bottombar.js', '/bottombar.css', '/steps.js', '/verifybar.js', '/demobar.js', '/pwreveal.js', '/demoadmin.js', '/nudge.js', '/pushnudge.js', '/news.js', '/whatsnew.js', '/report.js', '/importview.js', '/importkit.js', '/ticktick.js', '/todoist.js', '/unzip.js', '/manifest.webmanifest', '/icon.svg', '/icon-192.png', '/icon-512.png', '/apple-touch-icon.png', '/badge-pin-96.png',
];
importScripts('/swclick.js', '/swcheck.js'); // zetten self.tickClickTarget, self.tickStale en self.tickTaskState
const NETWORK_TIMEOUT_MS = 4000;

// De bestanden staan achter de inlog: een redirect naar /login mag nooit in de cache belanden.
const cacheable = (res) => res.ok && !res.redirected && res.type === 'basic';

// Een update is alles of niets: ontbreekt een bestand, of stuurt de server naar de inlog, dan mislukt de installatie.
// De nieuwe versie wordt dan niet actief en de vorige blijft offline werken (met haar eigen cache). Pas na een geslaagde
// installatie neemt de nieuwe het over en ruimt ze de oude shell-caches op; caches met een andere naam blijven staan.
const PREFIX = 'tick-shell-';
// Q-91: de plaatjes van Diertjes en Pixelpret (public/feest/) staan niet in de shell: elk plaatje komt pas bij gebruik
// binnen en blijft dan in deze eigen cache (geen tick-shell-naam, dus een nieuwe shell ruimt hem niet op).
const FEEST = 'tick-feest-v1';

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    try {
      await Promise.all(SHELL.map(async (path) => {
        const res = await fetch(path, { cache: 'no-cache' });
        if (!cacheable(res)) throw new Error(`${path}: ${res.status}${res.redirected ? ' (redirect)' : ''}`);
        await cache.put(path, res);
      }));
    } catch (e) {
      await caches.delete(CACHE); // geen halve cache achterlaten; de volgende poging begint schoon
      throw e;
    }
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    for (const key of await caches.keys()) if (key.startsWith(PREFIX) && key !== CACHE) await caches.delete(key);
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  const url = new URL(req.url);
  if (req.method !== 'GET' || url.origin !== self.location.origin) return;
  // API-data regelt de app zelf (IndexedDB); inlog en de worker zelf altijd via het netwerk.
  if (req.mode === 'navigate') {
    if (url.pathname === '/') event.respondWith(openPage(req, event.resultingClientId));
    return;
  }
  if (SHELL.includes(url.pathname)) event.respondWith(shellFile(req, url, event.clientId));
  else if (url.pathname.startsWith('/feest/')) event.respondWith(cacheFirst(url.pathname));
});

/** Een feestplaatje: uit de cache als het er is, anders van het netwerk (en dan bewaren). `?play=` telt niet mee. */
async function cacheFirst(path) {
  const cache = await caches.open(FEEST);
  const hit = await cache.match(path);
  if (hit) return hit;
  const res = await fetch(path);
  if (cacheable(res)) await cache.put(path, res.clone());
  return res;
}

// Waar de bestanden van een open pagina vandaan komen (client-id -> stand). Een deploy kan een export toevoegen die een andere
// module meteen gebruikt; komt de ene van het netwerk en de andere uit de cache, dan start de app niet.
//   'same':  van het netwerk, dezelfde versie als deze cache: een traag of mislukt bestand mag uit de cache;
//   'newer': van het netwerk, een andere versie: elke module van het netwerk, hoe traag ook;
//   'cache': uit de cache (traag of offline): alles uit de cache, ook als de verbinding intussen terug is.
// Onbekend (de worker was herstart, of een browser zonder resultingClientId): zoals 'same'.
const pages = new Map();
const VERSION = `<meta name="tick-shell" content="${CACHE.slice(PREFIX.length)}">`;

/** Het antwoord van het netwerk als dat op tijd is, anders 'timeout' of 'failed'. */
const inTime = (network) => Promise.race([
  network.catch(() => 'failed'),
  new Promise((resolve) => setTimeout(resolve, NETWORK_TIMEOUT_MS, 'timeout')),
]);

/** De pagina zelf: die bepaalt voor alle bestanden erna uit welke versie ze komen. */
async function openPage(req, id) {
  const cache = await caches.open(CACHE);
  const network = fetch(req).then(async (res) => {
    if (!cacheable(res)) return { res };
    const same = (await res.clone().text()).includes(VERSION);
    if (same) await cache.put('/', res.clone()).catch(() => {}); // zelfde versie, maar misschien een andere taal
    return { res, from: same ? 'same' : 'newer' };
  });
  let first = await inTime(network);
  if (typeof first === 'string') {
    const hit = await cache.match('/');
    if (hit) first = { res: hit, from: 'cache' };
    // Niets in de cache: bij een trage verbinding toch op het netwerk wachten.
    else if (first === 'timeout') first = await network;
    else return Response.error();
  }
  if (id && first.from) {
    pages.set(id, first.from);
    if (pages.size > 50) pages.delete(pages.keys().next().value);
  }
  return first.res;
}

/** Een bestand uit de schil. Modules komen alleen bij de installatie in de cache, dus die blijft altijd één versie. */
async function shellFile(req, url, id) {
  const cache = await caches.open(CACHE);
  const key = url.pathname;
  const from = pages.get(id);
  // config.js is geen code maar de gegevens van wie er is ingelogd: altijd het nieuwste, en dat ook bewaren.
  const isConfig = key === '/config.js';
  const isModule = key.endsWith('.js') && !isConfig;
  // Met een query (news.js?fresh=…, Controleer op updates) is het juist om de versie op de server te doen.
  if (from === 'cache' && !isConfig && !url.search) {
    const hit = await cache.match(key);
    if (hit) return hit;
  }
  if (from === 'newer' && isModule) return fetch(req).catch(() => fetch(req));
  const network = fetch(req).then((res) => {
    if (cacheable(res) && (isConfig || (from === 'same' && !isModule))) cache.put(key, res.clone());
    return res;
  });
  const first = await inTime(network);
  if (first instanceof Response) return first;
  const hit = await cache.match(key);
  if (hit) return hit;
  return first === 'timeout' ? network : Response.error();
}

/** Safari, en elke browser op de iPhone of iPad (allemaal WebKit; Chromium noemt zich ook AppleWebKit). */
const needsNotice = () => /AppleWebKit/.test(navigator.userAgent) && !/Chrome|Chromium|Android/.test(navigator.userAgent);

self.addEventListener('push', (event) => {
  let data = { title: 'Tick', body: '' };
  try { data = event.data.json(); } catch { /* gewone tekst */ }
  // Een open Tick laat de melding meteen zien (bijvoorbeeld een nieuwe deeluitnodiging), zonder te verversen.
  const refresh = self.clients.matchAll({ type: 'window' })
    .then((wins) => wins.forEach((w) => w.postMessage({ type: 'refresh' })))
    .catch(() => {});
  const tag = data.tag || data.taskId || (data.shareId ? 'share-' + data.shareId : data.listInviteId ? 'slist-' + data.listInviteId : 'tick');
  const display = () => self.registration.showNotification(data.title, {
    body: data.body,
    icon: '/icon-192.png',
    badge: '/badge-pin-96.png', // speld met vinkje, wit op transparant: Android tekent de badge als silhouet (klein icoon)
    tag,
    renotify: !!data.tag, // een groepsmelding vervangt de vorige onder dezelfde tag, maar moet wel opnieuw afgaan
    data,
    // De server stuurt de knoppen vertaald mee; zonder taak geen knoppen.
    actions: data.taskId || data.shareId || data.listInviteId ? (data.actions ?? (data.taskId ? [{ action: 'done', title: '✓' }, { action: 'snooze', title: 'In 1 hour' }] : [])) : [],
  });
  // Een herinnering (data.check): eerst navragen of de taak nog open is en op deze tijd staat, ook als het netwerk er
  // net na het opstarten of uit de slaap nog niet is (swcheck.js, tickReminder). Zo niet (elders afgevinkt, verwijderd
  // of verzet terwijl de push onderweg was of bij de pushdienst bewaard werd), dan niet tonen en een oude melding
  // ervan weghalen.
  const close = async () => {
    const old = await self.registration.getNotifications({ tag }).catch(() => []);
    old.forEach((n) => n.close());
  };
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const state = (id) => self.tickTaskState(id);
  // Safari (elke browser op de iPhone) trekt het abonnement in na een paar pushes zonder zichtbare melding: dan komen er
  // nooit meer herinneringen. Dus kort en zonder geluid laten zien waarom hij vervalt: afgevinkt (✓) of verzet (→).
  const quiet = async (now) => {
    const at = now.open && now.remind_at
      ? '→ ' + new Date(now.remind_at).toLocaleString([], { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : '✓';
    await self.registration.showNotification(data.title, { body: at, icon: '/icon-192.png', tag, silent: true, data: { taskId: data.taskId } });
    await sleep(4000);
    await close();
  };
  const show = data.check && data.taskId ? self.tickReminder(data, { state, sleep, show: display, close, ...(needsNotice() ? { quiet } : {}) }) : display();
  // Andere herinneringen die hier nog staan maar intussen elders zijn afgevinkt of verzet: weghalen.
  const sweep = self.registration.getNotifications()
    .then((notes) => self.tickSweep(notes.filter((n) => n.tag !== tag), state))
    .catch(() => {});
  event.waitUntil(Promise.all([refresh, show, sweep]));
});

self.addEventListener('notificationclick', (event) => {
  const n = event.notification;
  const { taskId, url, occurrence, shareId, listInviteId } = n.data || {};
  n.close();
  // Mislukt de actie (geen verbinding, sessie verlopen, serverfout), dan komt de melding terug: anders denk je dat de
  // taak is afgevinkt of verzet terwijl er niets gebeurde. De tekst zegt wat er misging (`failed`, vertaald door de
  // server), anders lijkt het een dubbele melding. Zonder inlog geen knoppen: die mislukken toch; tikken opent Tick.
  // Een andere 4xx (taak of uitnodiging weg, op naam van een ander) lukt ook later niet: dan niet terug, zoals sync().
  const showAgain = (kind, status = '') => {
    const text = (n.data || {}).failed?.[kind];
    return self.registration.showNotification(n.title, {
      body: text ? text.replace('{status}', String(status)) : n.body, icon: n.icon, badge: n.badge, tag: n.tag, data: n.data,
      actions: kind === 'auth' ? [] : n.actions ?? [],
    }).catch(() => {});
  };
  // Na de actie een open Tick laten verversen: het meldingenpaneel maakt de app niet onzichtbaar, dus zonder
  // dit bericht ziet hij de wijziging pas bij de volgende keer laden.
  const call = (path, method, body) =>
    fetch(path, { method, headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) })
      .then((res) => {
        if (res.redirected || res.status === 401) return showAgain('auth');
        if (res.status >= 500) return showAgain('server', res.status);
      }, () => showAgain('offline'))
      .finally(() => self.clients.matchAll({ type: 'window' })
        .then((wins) => wins.forEach((w) => w.postMessage({ type: 'refresh' }))));
  // Uitnodiging om een taak te delen: Accepteren of Weigeren zonder de app te openen.
  if (shareId && (event.action === 'accept' || event.action === 'decline')) {
    event.waitUntil(call(`/api/shares/${shareId}/${event.action}`, 'POST', {}));
    return;
  }
  // Uitnodiging voor een gedeelde lijst: net zo.
  if (listInviteId && (event.action === 'accept' || event.action === 'decline')) {
    event.waitUntil(call(`/api/shared-lists/${listInviteId}/${event.action}`, 'POST', {}));
    return;
  }
  if (taskId && event.action === 'done') {
    event.waitUntil(call(`/api/tasks/${taskId}`, 'PATCH', { done: true, ...(occurrence ? { occurrence } : {}) }));
    return;
  }
  if (taskId && event.action === 'tomorrow') {
    event.waitUntil(call(`/api/tasks/${taskId}/tomorrow`, 'POST', {}));
    return;
  }
  if (taskId && event.action === 'snooze') {
    event.waitUntil(call(`/api/tasks/${taskId}/snooze`, 'POST', { minutes: 60 }));
    return;
  }
  // Tikken (of Opnieuw inplannen): Tick openen op de taak, of op de url.
  const open = () => self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((wins) => {
    const go = self.tickClickTarget({ taskId, url }, wins);
    if (!go.focus) return self.clients.openWindow(go.open);
    if (go.message) go.focus.postMessage(go.message);
    return go.focus.focus();
  });
  // Botsing met de agenda: Naar vrij moment. Daarna een stille melding met de nieuwe tijd; geen vrij moment (409): de
  // app openen om zelf te kiezen.
  if (taskId && event.action === 'free') {
    const moved = (n.data || {}).moved;
    event.waitUntil(fetch(`/api/tasks/${taskId}/free`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{}' })
      .then(async (res) => {
        if (res.redirected || res.status === 401) return showAgain('auth');
        if (res.status >= 500) return showAgain('server', res.status);
        if (res.status === 409) return open();
        if (!res.ok || !moved) return;
        const { remind_at: at } = await res.json();
        const when = new Date(at).toLocaleString(moved.locale, { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', timeZone: moved.timeZone });
        return self.registration.showNotification(n.title, {
          body: moved.text.replace('{when}', when), icon: n.icon, badge: n.badge, tag: n.tag, silent: true, data: { taskId }, actions: [],
        });
      }, () => showAgain('offline'))
      .catch(() => {})
      .finally(() => self.clients.matchAll({ type: 'window' })
        .then((wins) => wins.forEach((w) => w.postMessage({ type: 'refresh' })))));
    return;
  }
  event.waitUntil(open());
});
