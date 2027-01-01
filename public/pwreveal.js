// Q-132: een oogje bij elk wachtwoordveld (tonen/verbergen) en de controle dat een nieuw wachtwoord twee keer gelijk
// is ingevuld. Voor de inlogpagina's (zonder inlog te laden, zie loginAssets in src/login.ts) én de app; daarom zonder
// imports en zonder teksten: wie het gebruikt geeft de teksten mee. Geen inline stijl (CSP): de stijl staat in
// login.css en style.css (.pw-wrap, .pw-eye, .pw-err). Werkt ook in een oudere WebView (Chrome 91).

const SVG = 'http://www.w3.org/2000/svg';
// Oog open (tonen) en oog met streep (verbergen), 24×24, lijnen in currentColor.
const EYE = 'M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z';
const PUPIL = 'M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z';
const SLASH = 'M3 3l18 18';

function eye(visible) {
  const svg = document.createElementNS(SVG, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', '22');
  svg.setAttribute('height', '22');
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  // Presentatie-attributen, geen style-attribuut: dat mag de CSP niet.
  for (const [k, v] of [['fill', 'none'], ['stroke', 'currentColor'], ['stroke-width', '2'], ['stroke-linecap', 'round'], ['stroke-linejoin', 'round']]) svg.setAttribute(k, v);
  for (const d of visible ? [EYE, PUPIL, SLASH] : [EYE, PUPIL]) {
    const p = document.createElementNS(SVG, 'path');
    p.setAttribute('d', d);
    svg.appendChild(p);
  }
  return svg;
}

/** Per knop de functie die het veld zichtbaar of verborgen zet (voor conceal). */
const setters = new WeakMap();

/**
 * Zet een oogje naast `input`: een echte knop (type=button, verstuurt nooit) met als naam "Wachtwoord tonen" of
 * "Wachtwoord verbergen"; de naam wisselt mee, zonder aria-pressed (anders zeggen ze elkaar tegen). Staat het veld al
 * in de pagina, dan komt de omhulling op zijn plek. Geeft de omhulling (span.pw-wrap) terug.
 * @param {HTMLInputElement} input
 * @param {string} show
 * @param {string} hide
 */
export function reveal(input, show, hide) {
  const wrap = document.createElement('span');
  wrap.className = 'pw-wrap';
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'pw-eye';
  if (input.id) button.setAttribute('aria-controls', input.id);
  const set = (visible) => {
    input.type = visible ? 'text' : 'password';
    button.setAttribute('aria-label', visible ? hide : show);
    button.title = visible ? hide : show;
    button.replaceChildren(eye(visible));
  };
  // Q-133: een tik op het oogje laat de focus (en het toetsenbord) in het veld: zonder preventDefault neemt de knop de
  // focus, gaat het toetsenbord dicht en schuift de pagina (het oogje verdwijnt onder je vinger). Met toetsen (spatie,
  // Enter op het oogje) komt er geen mousedown: dat werkt zoals altijd.
  button.addEventListener('mousedown', (e) => e.preventDefault());
  button.addEventListener('click', () => {
    // Het type wisselen zet de cursor vooraan; had het veld de focus, dan zetten we hem terug waar hij stond. Pas na
    // een setTimeout: meteen terugzetten werkt niet in WebView 91. Zonder focus blijft het veld zonder focus.
    const focused = document.activeElement === input;
    const start = input.selectionStart;
    const end = input.selectionEnd;
    set(input.type === 'password');
    if (!focused || start === null || end === null) return;
    setTimeout(() => {
      if (document.activeElement !== input) return;
      try { input.setSelectionRange(start, end); } catch { /* een type zonder cursor: niets terug te zetten */ }
    }, 0);
  });
  setters.set(button, set);
  set(false);
  if (input.parentNode) input.parentNode.replaceChild(wrap, input);
  wrap.append(input, button);
  return wrap;
}

/** Alle wachtwoordvelden onder `root` weer verborgen, bijvoorbeeld bij versturen (dan ziet de wachtwoordbeheerder een wachtwoordveld). */
export function conceal(root) {
  for (const b of root.querySelectorAll('.pw-eye')) setters.get(b)?.(false);
}

/**
 * Controle "twee keer hetzelfde": geeft een functie die true geeft als `first` en `second` gelijk zijn. Anders staat
 * `text` in `msg` (vlak onder het tweede veld), is het tweede veld aria-invalid en krijgt het de focus; wat er getypt is
 * blijft staan. Typen in een van beide velden haalt de melding weg.
 * @param {HTMLInputElement} first
 * @param {HTMLInputElement} second
 * @param {HTMLElement} msg
 * @param {string} text
 */
export function sameCheck(first, second, msg, text) {
  if (!msg.id) msg.id = `${second.id || 'pw'}-err`;
  const clear = () => {
    if (!msg.textContent) return;
    msg.textContent = '';
    second.removeAttribute('aria-invalid');
    second.removeAttribute('aria-describedby');
  };
  first.addEventListener('input', clear);
  second.addEventListener('input', clear);
  // Q-133/Q-134: de melding in beeld, ook boven het toetsenbord. Gaat het toetsenbord pas open na de focus, dan wordt
  // het zichtbare deel in stappen kleiner (3 tot 13 visualViewport resizes in zo'n 0,8 s): bij elke stap opnieuw in
  // beeld. Een seconde geen resize meer: klaar. De eerste resize mag 3 s duren (Android moet het toetsenbord soms nog
  // starten); komt er niets (een computer), dan springt de pagina later ook niet. Melding weg of focus elders: klaar.
  let pending = null;
  const show = () => {
    msg.scrollIntoView({ block: 'nearest' });
    const vv = globalThis.visualViewport;
    if (!vv) return;
    if (pending) pending();
    let timer;
    const stop = () => { vv.removeEventListener('resize', again); clearTimeout(timer); pending = null; };
    const again = () => {
      if (!msg.textContent || document.activeElement !== second) { stop(); return; }
      msg.scrollIntoView({ block: 'nearest' });
      clearTimeout(timer);
      timer = setTimeout(stop, 1000);
    };
    timer = setTimeout(stop, 3000);
    vv.addEventListener('resize', again);
    pending = stop;
  };
  return () => {
    if (first.value === second.value) { clear(); return true; }
    msg.textContent = text;
    second.setAttribute('aria-invalid', 'true');
    second.setAttribute('aria-describedby', msg.id);
    second.focus();
    show();
    return false;
  };
}
