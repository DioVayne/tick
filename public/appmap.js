// Q-130: de kaart van de native Android-app (GET /app-map, src/appmap.ts). Zonder inlog en zonder iets van de account:
// alleen een kaart met een vaste pin in het midden, de cirkel eromheen en de andere plekken als lichte cirkels, met
// hetzelfde uiterlijk en gedrag als map.js in de kiesstand. De app heeft zelf zoeken, favorieten, straal en "mijn locatie".
//
// De app praat met de pagina door window.tickMap aan te roepen (evaluateJavascript); het contract staat in ARCHITECTURE.md
// ("The map of the native app"). De pagina leest geen adres, geen opslag en geen cookie, en luistert niet naar berichten
// (message): een ander venster kan er dus niets tegen zeggen. Elk argument wordt streng gecontroleerd en alleen getallen
// en ja/nee tellen; er komt nooit tekst van buiten op de pagina.

export const RADIUS = { min: 200, max: 2000, default: { enter: 500, exit: 200 } }; // zoals places.js
export const MAX_OTHERS = 9; // MAX_PLACES in places.js, zonder de plek onder de pin
const NL = [52.2, 5.3];
const NL_ZOOM = 7;
const ZOOM = 15;
const TILES = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png';
const CREDIT = '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">© OpenStreetMap</a>';

// ---------- controles (puur, zie test/appmap.test.ts) ----------

const within = (v, max) => typeof v === 'number' && Number.isFinite(v) && Math.abs(v) <= max;

/** [lat, lng] als het twee getallen binnen de wereld zijn, anders null. */
export const pointOf = (lat, lng) => (within(lat, 90) && within(lng, 180) ? [lat, lng] : null);

/** Hele meters tussen 200 en 2000, of null als het geen getal is. */
export const radiusOf = (m) => (typeof m === 'number' && Number.isFinite(m) ? Math.min(RADIUS.max, Math.max(RADIUS.min, Math.round(m))) : null);

/** Een plek [lat, lng, straal] met de straal binnen de grenzen, of null als er iets niet klopt. */
export function placeOf(v) {
  if (!Array.isArray(v) || v.length !== 3) return null;
  const at = pointOf(v[0], v[1]);
  const radius = radiusOf(v[2]);
  return at && radius !== null ? [at[0], at[1], radius] : null;
}

/** De andere plekken: wat geen plek is valt weg, hooguit negen; null als het geen lijst is. */
export function othersOf(v) {
  if (!Array.isArray(v)) return null;
  const out = [];
  for (const x of v) {
    const p = placeOf(x);
    if (p && out.push(p) === MAX_OTHERS) break;
  }
  return out;
}

const flag = (v) => v === undefined || typeof v === 'boolean';

/**
 * De vraag van start(): { at, exit, others, dark, retro } met alles ingevuld (dark en retro blijven undefined als ze er
 * niet zijn), of null als er iets niet klopt. Een onjuiste `at` is dus geen "zonder plek": de app zou denken dat hij goed staat.
 */
export function startOf(o) {
  if (typeof o !== 'object' || o === null || Array.isArray(o)) return null;
  const at = o.at === undefined || o.at === null ? null : placeOf(o.at);
  const others = o.others === undefined ? [] : othersOf(o.others);
  if ((!at && o.at !== undefined && o.at !== null) || !others) return null;
  if (!flag(o.exit) || !flag(o.dark) || !flag(o.retro)) return null;
  return { at, exit: o.exit === true, others, dark: o.dark, retro: o.retro };
}

const round6 = (x) => Math.round(x * 1e6) / 1e6;

// ---------- de kaart ----------

/** Bouwt de kaart in `box` en geeft de functies van window.tickMap; gooit een fout als Leaflet of een stijl er niet is. */
function build(L, box) {
  // Zonder de eigen stijl of die van Leaflet staat er geen bruikbare kaart: dan liever de zin dat hij niet kon laden.
  const absolute = (node) => getComputedStyle(node).position === 'absolute';
  if (!L || !absolute(box)) throw new Error('map files missing');
  // De plek is het midden van de kaart: zoomen dus rond dat midden. boxZoom (shift + slepen) zou de kaart verschuiven.
  const map = L.map(box, { zoomControl: false, attributionControl: false, boxZoom: false, scrollWheelZoom: 'center', doubleClickZoom: 'center', touchZoom: 'center' });
  if (!absolute(map.getPane('tilePane'))) throw new Error('map style missing');
  L.control.zoom({ zoomInTitle: box.dataset.zoomIn, zoomOutTitle: box.dataset.zoomOut }).addTo(map);
  L.control.attribution({ prefix: false }).addTo(map);
  // De pagina zelf stuurt geen Referer naar andere sites (same-origin); OpenStreetMap wil bij de tegels de herkomst zien.
  L.tileLayer(TILES, { maxZoom: 19, referrerPolicy: 'strict-origin-when-cross-origin', attribution: CREDIT }).addTo(map);

  /** Waar de app de pin zette: precies die coördinaten gelden tot de kaart met de hand verschoven is. */
  let held = NL;
  let moved = false;
  map.setView(held, NL_ZOOM);
  const circle = L.circle(held, { radius: RADIUS.default.enter, className: 'loc-circle', interactive: false }).addTo(map);
  const otherLayer = L.layerGroup().addTo(map);
  map.on('move', () => circle.setLatLng(map.getCenter()));
  map.on('dragstart', () => { moved = true; });
  map.on('keydown', ({ originalEvent: e }) => {
    if (/^Arrow(Up|Down|Left|Right)$/.test(e.key) && !e.altKey && !e.ctrlKey && !e.metaKey) moved = true;
  });

  const put = (zoom) => map.setView(held, zoom, { animate: false });
  // Een zoom die nog liep toen de app de pin verzette, zet de kaart aan het eind terug op het oude midden; een andere maat
  // van het venster scheelt soms een halve pixel. Zolang niemand schoof, hoort het midden op `held`.
  let putting = false;
  map.on('moveend', () => {
    if (moved || putting) return;
    const z = map.getZoom();
    if (map.project(map.getCenter(), z).distanceTo(map.project(held, z)) < 0.01) return;
    putting = true;
    try { put(z); } finally { putting = false; }
  });

  function drawOthers(list) {
    otherLayer.clearLayers();
    for (const [lat, lng, radius] of list) L.circle([lat, lng], { radius, className: 'loc-circle loc-other', interactive: false }).addTo(otherLayer);
  }

  function setTheme(dark, retro) {
    const root = document.documentElement;
    if (dark !== undefined) root.dataset.theme = dark ? 'dark' : 'light';
    if (retro === true) root.dataset.palette = 'retro';
    else if (retro === false) delete root.dataset.palette;
  }

  return {
    start(options) {
      const o = startOf(options);
      if (!o) return false;
      setTheme(o.dark, o.retro);
      held = o.at ? [o.at[0], o.at[1]] : NL;
      moved = false;
      circle.setRadius(o.at ? o.at[2] : RADIUS.default[o.exit ? 'exit' : 'enter']);
      put(o.at ? ZOOM : NL_ZOOM);
      drawOthers(o.others);
      return true;
    },
    show(lat, lng) {
      const at = pointOf(lat, lng);
      if (!at) return false;
      held = at;
      moved = false;
      put(Math.max(map.getZoom(), ZOOM));
      return true;
    },
    radius(metres) {
      const m = radiusOf(metres);
      if (m === null) return false;
      circle.setRadius(m);
      return true;
    },
    others(list) {
      const all = othersOf(list);
      if (!all) return false;
      drawOthers(all);
      return true;
    },
    theme(dark, retro) {
      if (typeof dark !== 'boolean' || !flag(retro)) return false;
      setTheme(dark, retro);
      return true;
    },
    pin() {
      const c = moved ? map.getCenter().wrap() : { lat: held[0], lng: held[1] };
      return { moved, lat: round6(c.lat), lng: round6(c.lng) };
    },
  };
}

/** Zet window.tickMap neer: vast, dus niets op de pagina kan het vervangen. Ging het laden mis, dan is `failed` waar. */
function open(box) {
  let api = null;
  try {
    api = build(window.L, box);
  } catch {
    box.hidden = true;
    document.querySelector('.pin').hidden = true;
    document.getElementById('error').hidden = false;
  }
  const no = () => false;
  const none = { start: no, show: no, radius: no, others: no, theme: no, pin: () => null };
  Object.defineProperty(window, 'tickMap', { value: Object.freeze({ ready: !!api, failed: !api, ...(api ?? none) }) });
}

// Pas als de hele pagina er is: een oudere WebView (91, Android 12) voert dit soms al uit voordat leaflet.css geldt, en dan
// zou build() denken dat de stijl ontbreekt. Komt een bestand echt niet, dan komt `load` ook en zegt build() het alsnog.
if (typeof document !== 'undefined') {
  const go = () => open(document.getElementById('map'));
  if (document.readyState === 'complete') go();
  else window.addEventListener('load', go, { once: true });
}
