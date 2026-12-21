// Q-91: het feestje bij afvinken, naar keuze (Instellingen › Weergave › Bij afvinken; per account): confetti (standaard),
// Diertjes (een muntje met een fantasiediertje, public/feest/diertjes), Pixelpret (een pixel-GIF, public/feest/pixelpret)
// of niets. De plaatjes zitten niet in de shell van de service worker: één willekeurig plaatje wordt pas geladen als het
// nodig is (sw.js bewaart het daarna in een eigen cache), en het volgende wordt alvast klaargezet. Het plaatje springt op
// vanaf het vinkje, vangt geen klikken op en verdwijnt vanzelf. Bij "beweging beperken" staat een muntje even stil in
// beeld en is er geen Pixelpret (een GIF kan niet stilstaan). Taken die alleen Dio en Sanne delen houden hun hartjes.
// Q-78 (feestbeesten sparen) kan hierop bouwen: onSeen() krijgt de naam van elk getoond plaatje.
import CONFIG from './settings.js';
import { confetti } from './confetti.js';

/** @typedef {'confetti' | 'animals' | 'pixel' | 'off'} Celebration */
export const CELEBRATIONS = /** @type {const} */ (['confetti', 'animals', 'pixel', 'off']);

/** De twee sets plaatjes: map, extensie en de bestandsnamen (test/feestje.test.ts controleert ze tegen de map). */
export const SETS = {
  animals: { dir: '/feest/diertjes/', ext: '.svg', ms: 1700, names: ['abbi', 'bami', 'beppo', 'bibi', 'bing', 'bink', 'blib', 'bloo', 'boba', 'bobo', 'boef', 'boem', 'bonbi', 'bongo', 'bubba', 'bubi', 'bubs', 'chibi', 'cocu', 'diffa', 'dippo', 'dodo', 'dodu', 'doez', 'doni', 'drom', 'dune', 'dushi', 'eppo', 'faye', 'fien', 'fip', 'fizz', 'flik', 'floep', 'flo', 'fluffy', 'fons', 'foxy', 'fufu', 'hikku', 'izzy', 'jelli', 'jippu', 'juno', 'keks', 'kiki', 'kippo', 'kiro', 'kito', 'kiwi', 'knis', 'knor', 'knuf', 'koda', 'kumo', 'kweb', 'lila', 'lilo', 'lobi', 'loek', 'lolly', 'lulu', 'lumi', 'mango', 'melo', 'milu', 'mimi', 'miso', 'misti', 'mochi', 'momo', 'mumbo', 'nemoa', 'nini', 'nino', 'nola', 'noot', 'nori', 'nova', 'nubi', 'nuuk', 'ommi', 'oona', 'orbi', 'ori', 'pebbi', 'peppi', 'piplu', 'pippa', 'pippo', 'pips', 'plop', 'pluis', 'plumi', 'pofu', 'pogo', 'polka', 'pomfu', 'poppy', 'prul', 'puck', 'puddi', 'pufo', 'puki', 'roro', 'rumi', 'rumo', 'sisu', 'snoet', 'snuf', 'soes', 'spik', 'sprig', 'sprit', 'sprok', 'suki', 'sunny', 'taffy', 'teff', 'tico', 'tinka', 'tinkel', 'tipi', 'tobi', 'tofu', 'tokki', 'toto', 'truff', 'tufo', 'tutu', 'tuuli', 'twie', 'uki', 'veer', 'wisp', 'wobbi', 'woezi', 'wolk', 'wumi', 'yoyo', 'yuki', 'yuna', 'zaza', 'zef', 'zimbo', 'zino', 'zippo', 'zuki', 'zuzu'] },
  pixel: { dir: '/feest/pixelpret/', ext: '.gif', ms: 2100, names: ['aap-breakdance', 'aardbei-magic', 'alien-flags', 'ananas-power', 'anemoon-trophy', 'astronaut-moonwalk', 'aubergine-skate', 'avocado-guitar', 'axolotl-trophy', 'ballerina-hula', 'banaan-breakdance', 'batterij-juggle', 'beer-power', 'bij-mix', 'bloem-power', 'boek-drums', 'boterham-drums', 'brievenbus-skate', 'broccoli-trophy', 'burger-cheer', 'cactus-skate', 'cadeau-breakdance', 'camera-shake', 'cassette-pogo', 'champignon-magic', 'clown-skate', 'clownvis-jetpack', 'confetti', 'corgi-pogo', 'cowboy-mix', 'cupcake-flags', 'detective-tap', 'dino-headbang', 'discobal-flags', 'disco', 'dj-trophy', 'dobbelsteen-mix', 'donut-pogo', 'draak-hula', 'druif-tap', 'duivel-tap', 'eend-headbang', 'eenhoorn-magic', 'egel-tap', 'ei-pogo', 'elf-breakdance', 'engel-guitar', 'fee-trophy', 'feniks-power', 'flamingo-mix', 'fopsnor-love', 'giraffe-moonwalk', 'haai-guitar', 'hamster-drums', 'held-headbang', 'high-five', 'ijsje-hula', 'kaas-tap', 'kabouter-skate', 'kers-shake', 'kikker-cheer', 'kikkerprins-love', 'kip-balloons', 'klavertje-guitar', 'knoflook-flags', 'koala-jetpack', 'koe-magic', 'koffie-cheer', 'kok-juggle', 'kokosnoot-love', 'konijn-skate', 'koning-shake', 'krab-juggle', 'lamp-salto', 'leeuw-trophy', 'lieveheersbeestje-love', 'lolly-breakdance', 'luiaard-guitar', 'maan-drums', 'monster-cheer', 'muis-mix', 'mummie-salto', 'narwal-shake', 'ninja-balloons', 'octopus-power', 'olifant-shake', 'oma-cheer', 'opa-guitar', 'orc-drums', 'panda-salto', 'papegaai-breakdance', 'pauw-pogo', 'peer-juggle', 'pelikaan-hula', 'pinguin-moonwalk', 'piraat-drums', 'piraatkapitein-jetpack', 'pizza-moonwalk', 'planeet-guitar', 'popcorn-jetpack', 'potlood-moonwalk', 'puffin-salto', 'punk-love', 'radijs-shake', 'radio-trophy', 'raket-magic', 'regenboog-juggle', 'rekenmachine-jetpack', 'ridder-salto', 'robot-jetpack', 'schaap-headbang', 'schilder-breakdance', 'schildpad-love', 'slak-magic', 'slijm-mix', 'sneeuwpop-power', 'sneeuwvlok-headbang', 'spook-pogo', 'sporter-pogo', 'surfer-magic', 'sushi-balloons', 'taco-mix', 'televisie-headbang', 'theepot-tap', 'tijger-love', 'tomaat-salto', 'tovenaar-flags', 'ufo-balloons', 'uil-skate', 'vampier-moonwalk', 'varken-hula', 'viking-power', 'vlam-moonwalk', 'vleermuis-balloons', 'vlinder-jetpack', 'vogelvrij-juggle', 'vos-juggle', 'vuurvlieg-cheer', 'walrus-flags', 'walvis-drums', 'wasbeer-flags', 'watermeloen-hula', 'wekker-hula', 'wolk-salto', 'wortel-headbang', 'yeti-shake', 'zebra-cheer', 'zeemeermin-balloons', 'zeester-tap', 'zon-balloons'] },
};

/** Zo lang wachten we hooguit op een plaatje dat nog niet binnen is; daarna toch confetti. */
const WAIT_MS = 900;
const reduced = matchMedia('(prefers-reduced-motion: reduce)');

/** De keuze van deze persoon (CONFIG uit /config.js, bijgewerkt door Instellingen). @returns {Celebration} */
export const celebration = () => (CELEBRATIONS.includes(CONFIG.celebration) ? CONFIG.celebration : 'confetti');

/** @type {Record<string, string | undefined>} het volgende plaatje per set, al opgehaald */
const next = {};
/** @type {Record<string, string | undefined>} het laatst getoonde plaatje per set (niet twee keer achter elkaar) */
const last = {};
let plays = 0;

/** @type {((kind: string, name: string) => void) | null} */
let seen = null;
/** Q-78: krijg de naam van elk getoond plaatje (om te sparen). */
export function onSeen(fn) { seen = fn; }

const url = (kind, name) => SETS[kind].dir + name + SETS[kind].ext;

/** Een willekeurige naam uit de set, niet dezelfde als de vorige. */
function pick(kind) {
  const names = SETS[kind].names;
  let name = names[Math.floor(Math.random() * names.length)];
  if (name === last[kind] && names.length > 1) name = names[(names.indexOf(name) + 1) % names.length];
  return name;
}

/** Zet alvast een plaatje klaar (de service worker bewaart het); stil als het niet lukt. */
export function warmUp(kind = celebration()) {
  if (!SETS[kind] || next[kind]) return;
  const name = pick(kind);
  next[kind] = name;
  fetch(url(kind, name)).catch(() => { if (next[kind] === name) next[kind] = undefined; });
}

/** Linksboven van een vak van w × h rond (x, y), binnen het scherm. */
const place = (x, y, w, h) => [Math.max(4, Math.min(innerWidth - w - 4, x - w / 2)), Math.max(4, Math.min(innerHeight - h - 4, y - h))];

/**
 * Laat het feestje zien vanaf `from` (het vinkje). `hearts`: de taak is van het stel, dan altijd hartjes (behalve bij Niets).
 * `kind` alleen om in Instellingen een keuze uit te proberen.
 * @param {Element | null | undefined} from @param {boolean} [hearts] @param {Celebration} [kind]
 */
export function celebrate(from, hearts = false, kind = celebration()) {
  if (kind === 'off') return;
  if (hearts || kind === 'confetti' || !SETS[kind]) return confetti(from, hearts);
  if (!from?.getBoundingClientRect) return;
  if (reduced.matches && kind === 'pixel') return;
  const name = next[kind] ?? pick(kind);
  next[kind] = undefined;
  last[kind] = name;
  const box = from.getBoundingClientRect();
  const x = box.left + box.width / 2, y = box.top + box.height / 2;
  const img = new Image();
  img.alt = '';
  img.setAttribute('aria-hidden', 'true');
  img.className = `feest feest-${kind}${reduced.matches ? ' still' : ''}`;
  // Een eigen adres per keer: anders speelt een GIF (of muntje) dat al eens afspeelde niet opnieuw. De service worker
  // negeert het deel na het vraagteken en geeft het bewaarde plaatje.
  img.src = `${url(kind, name)}?play=${++plays}`;
  let shown = false;
  const fallback = setTimeout(() => { if (!shown) { shown = true; confetti(from); } }, WAIT_MS);
  img.decode().then(() => {
    if (shown) return;
    shown = true;
    clearTimeout(fallback);
    const w = kind === 'pixel' ? 160 : 104, h = kind === 'pixel' ? 144 : 104;
    const [left, top] = place(x, y, w, h);
    img.style.left = `${left}px`;
    img.style.top = `${top}px`;
    img.style.setProperty('--feest-ms', `${SETS[kind].ms}ms`);
    document.body.append(img);
    setTimeout(() => img.remove(), SETS[kind].ms + 100);
    seen?.(kind, name);
  }, () => { if (!shown) { shown = true; clearTimeout(fallback); confetti(from); } }); // niet te laden: dan confetti
  warmUp(kind);
}

// Na het opstarten, als het rustig is, alvast één plaatje klaarzetten voor het eerste vinkje.
setTimeout(() => warmUp(), 4000);
