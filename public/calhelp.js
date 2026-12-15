// Q-62: hulp bij het koppelen van een agenda, in Instellingen › Agenda's.
// - linkCheck: zegt bij het plakken wat er mis is met het adres (public/calurl.js) en wat wel werkt.
// - calHelp: "Waar vind ik het adres?" per aanbieder, met nagemaakte schermpjes (geen echte schermafbeeldingen, geen
//   echte gegevens) bij de stappen.
// - Op een telefoon: "Doe dit op je computer", met de korte link /cal (opent Instellingen › Agenda's, ook na inloggen)
//   en een QR-code, omdat Google het geheime adres alleen in een browser laat zien, het liefst op een computer.
import { checkCalUrl, pickUrl } from './calurl.js';
import { t } from './i18n.js';
import { qrSvg } from './qr.js';
import { el, toast } from './render.js';

// Outlook geeft het ICS-adres alleen in de browser, niet in de app; deze directe links openen "Gedeelde agenda's"
// ook op een telefoon (de gewone menu's van mobiel Outlook tonen dat blok niet).
const OUTLOOK_LINKS = [
  ['set.cal_outlook_personal', 'https://outlook.live.com/calendar/0/options/calendar/SharedCalendars'],
  ['set.cal_outlook_work', 'https://outlook.office.com/calendar/options/calendar/SharedCalendars'],
];
const GOOGLE_SETTINGS = 'https://calendar.google.com/calendar/r/settings';

/** De korte link naar Instellingen › Agenda's op deze Tick (src/index.ts stuurt /cal door). */
export const shortLink = () => `${location.origin}/cal`;

async function copy(text, node) {
  try {
    await navigator.clipboard.writeText(text);
    toast(t('set.copied'), 'ok');
  } catch {
    const range = document.createRange();
    range.selectNodeContents(node);
    getSelection()?.removeAllRanges();
    getSelection()?.addRange(range);
    toast(t('set.copy_failed'));
  }
}

const ghost = (label, onclick) => el('button', { type: 'button', class: 'set-btn ghost', onclick }, label);

// ---------- bij het plakken ----------

/**
 * Controleert het adresveld bij elke wijziging en zet de uitleg eronder. `allow()` zegt of Koppelen door mag: niet bij
 * een adres dat nooit werkt, en bij Googles openbare adres pas na een tweede tik.
 * @param {HTMLInputElement} input
 */
export function linkCheck(input) {
  const box = el('div', { class: 'cal-check', role: 'status', 'aria-live': 'polite' });
  let result = /** @type {import('./calurl.js').CalUrlCheck | null} */ (null);
  let confirmed = '';
  const show = () => {
    const value = input.value;
    // Tekst om het adres heen (bv. "Geheim adres in iCal-indeling https://…"): alleen het adres houden.
    const picked = pickUrl(value);
    if (picked !== value.trim() && /^(https?|webcals?):\/\//i.test(picked)) input.value = picked;
    result = checkCalUrl(input.value);
    input.toggleAttribute('aria-invalid', result?.level === 'stop');
    if (!result) { box.replaceChildren(); box.className = 'cal-check'; return; }
    const fix = result.fix;
    box.className = `cal-check ${result.level}`;
    box.replaceChildren(
      el('span', { class: 'cal-check-icon', 'aria-hidden': 'true' }, result.level === 'stop' ? '✕' : result.level === 'warn' ? '!' : 'i'),
      el('span', { class: 'cal-check-text' }, t(result.key),
        result.level === 'warn' ? el('span', { class: 'cal-check-more' }, ' ', t('calurl.warn_again')) : null),
      ...(fix ? [el('button', { type: 'button', class: 'set-btn', onclick: () => { input.value = fix; show(); input.focus(); } }, t('calurl.use_ics'))] : []));
  };
  input.addEventListener('input', show);
  return {
    box,
    /** Mag Koppelen door? Zo niet, dan staat de uitleg al onder het veld (en krijgt het veld de focus). */
    allow() {
      show();
      if (result?.level === 'stop') { input.focus(); return false; }
      if (result?.level === 'warn' && confirmed !== input.value) {
        confirmed = input.value;
        box.classList.add('again');
        input.focus();
        return false;
      }
      return true;
    },
  };
}

// ---------- telefoon → computer ----------

const onPhone = () => matchMedia('(hover: none) and (pointer: coarse)').matches;

/** "Doe dit op je computer": de korte link groot, met Kopieer, Delen (naar jezelf) en een QR-code. */
function toComputer() {
  const link = shortLink();
  const shown = link.replace(/^https?:\/\//, '');
  const panel = el('div', { class: 'cal-pc', hidden: true, id: 'cal-pc' });
  const linkText = el('strong', { class: 'cal-pc-link' }, shown);
  let filled = false;
  const fill = () => {
    if (filled) return;
    filled = true;
    panel.append(
      el('p', {}, t('calhelp.pc_text')),
      linkText,
      el('div', { class: 'cal-pc-btns' },
        ghost(t('set.cal_copy_link'), () => copy(link, linkText)),
        'share' in navigator ? ghost(t('calhelp.pc_share'), () => navigator.share({ title: 'Tick', text: t('calhelp.pc_share_text'), url: link }).catch(() => {})) : null),
      el('div', { class: 'cal-pc-qr' }, qrSvg(link, t('calhelp.pc_qr', { link: shown })), el('small', {}, t('calhelp.pc_qr_note'))));
  };
  const button = el('button', { type: 'button', class: 'set-btn', 'aria-expanded': 'false', 'aria-controls': 'cal-pc', onclick: () => {
    fill();
    panel.hidden = !panel.hidden;
    button.setAttribute('aria-expanded', String(!panel.hidden));
  } }, '💻 ', t('calhelp.pc_button'));
  return el('div', { class: 'cal-pc-wrap' }, el('p', {}, t('calhelp.pc_intro')), button, panel);
}

// ---------- nagemaakte schermpjes ----------
// Schematisch, in de kleuren van Tick (licht en donker), met de namen zoals de aanbieder ze in jouw taal toont. Wat je
// moet aantikken is gemarkeerd (.hl); wat je níet moet nemen is doorgestreept (.no).

const box = (cls, ...kids) => el('div', { class: cls }, ...kids);
const bar = (url) => box('mk-bar', el('span', { class: 'mk-dots' }), el('span', { class: 'mk-url' }, url));
const line = (text, cls = '') => box(`mk-line ${cls}`, text);
const field = (label, value, cls = '') => box(`mk-field ${cls}`, el('span', { class: 'mk-flabel' }, label), el('span', { class: 'mk-fvalue' }, value));

/** Een stap: tekst met het schermpje eronder. Het schermpje is decoratie; de tekst zegt al wat je doet. */
const step = (text, ...screen) => el('li', {}, el('span', {}, text), screen.length ? box('mk', ...screen) : null);
const stepsList = (...items) => el('ol', { class: 'set-cal-steps cal-figs' }, ...items);
const screenOf = (...kids) => el('div', { class: 'mk-screen', 'aria-hidden': 'true' }, ...kids);

function googleSteps() {
  return stepsList(
    step(t('calhelp.g1'), screenOf(bar('calendar.google.com/…/settings'),
      box('mk-body mk-cols',
        box('mk-side', line(t('calhelp.g_mine'), 'mk-head'), line('Sam', 'hl'), line(t('calhelp.g_other'))),
        box('mk-main', line(t('calhelp.g_settings_of', { name: 'Sam' }), 'mk-head'), line('···', 'mk-faint'))))),
    step(t('calhelp.g2'), screenOf(bar('calendar.google.com/…/settings'),
      box('mk-body', line(t('calhelp.g_integrate'), 'mk-head hl'),
        field(t('calhelp.g_public'), 'https://calendar.google.com/…/public/basic.ics', 'no'),
        field(t('calhelp.g_secret'), 'https://calendar.google.com/…/private-…/basic.ics', 'hl'))),
    ),
    step(t('calhelp.g3')),
  );
}

function outlookSteps() {
  return stepsList(
    step(t('set.cal_outlook_s1'), screenOf(bar('outlook.live.com/…/SharedCalendars'),
      box('mk-body', line(t('calhelp.o_shared'), 'mk-head'), line(t('calhelp.o_share'), 'mk-faint'), line(t('calhelp.o_publish'), 'mk-head hl')))),
    step(`${t('set.cal_outlook_s2')} ${t('set.cal_outlook_s3')} ${t('set.cal_outlook_s4')}`, screenOf(
      box('mk-body', line(t('calhelp.o_publish'), 'mk-head'),
        box('mk-row', box('mk-select', t('calhelp.o_calendar'), ' ▾'), box('mk-select hl', t('calhelp.o_all_details'), ' ▾'), box('mk-btn hl', t('calhelp.o_publish_btn')))))),
    step(t('set.cal_outlook_s5'), screenOf(
      box('mk-body', field('HTML', 'https://outlook.live.com/owa/calendar/…/calendar.html', 'no'),
        field('ICS', 'https://outlook.live.com/owa/calendar/…/calendar.ics', 'hl')))),
  );
}

function icloudSteps() {
  return stepsList(
    step(t('calhelp.i1'), screenOf(box('mk-body mk-phone', line(t('calhelp.i_calendars'), 'mk-head'),
      box('mk-row mk-between', el('span', {}, '● Sam'), el('span', { class: 'mk-btn hl mk-round' }, 'ⓘ'))))),
    step(t('calhelp.i2'), screenOf(box('mk-body mk-phone',
      box('mk-row mk-between hl', el('span', {}, t('calhelp.i_public')), el('span', { class: 'mk-toggle on' })),
      line(t('calhelp.i_share'), 'hl mk-link'),
      line('webcal://p…-caldav.icloud.com/published/2/…', 'mk-faint')))),
    step(t('calhelp.i3')),
  );
}

/** Een aanbieder: een uitklapbaar blokje in de hulp. */
const provider = (title, ...body) => el('details', { class: 'set-cal-prov' }, el('summary', {}, title), ...body.flat().filter(Boolean));

/** Een link die in de browser opengaat, met Kopieer ernaast (opent hij toch een app, dan plak je hem in de browser). */
function outLink(label, href) {
  const a = el('a', { href, target: '_blank', rel: 'noopener' }, label);
  return el('li', { class: 'set-cal-link' }, a, ghost(t('set.cal_copy_link'), () => copy(href, a)));
}

/** "Waar vind ik het adres?": open als er nog geen agenda gekoppeld is (zo kom je er ook vanaf de tip in de kalender). */
export function calHelp(open) {
  return el('details', { class: 'set-cal-help', open },
    el('summary', {}, t('set.cal_help')),
    onPhone() ? toComputer() : null,
    provider(t('set.cal_google_title'),
      el('p', { class: 'set-cal-warn' }, t('calhelp.g_where')),
      el('ul', { class: 'set-cal-links' }, outLink(t('set.cal_google_open'), GOOGLE_SETTINGS)),
      googleSteps()),
    provider(t('set.cal_outlook_title'),
      el('p', { class: 'set-cal-warn' }, t('set.cal_outlook_browser')),
      el('ul', { class: 'set-cal-links' }, ...OUTLOOK_LINKS.map(([key, href]) => outLink(t(key), href))),
      outlookSteps(),
      el('p', {}, t('set.cal_outlook_busy')),
      el('p', {}, t('set.cal_outlook_admin'))),
    provider(t('set.cal_icloud_title'), icloudSteps(), el('p', {}, t('calhelp.i_note'))),
    provider(t('set.cal_other_title'), el('p', {}, t('set.cal_other'))));
}
