import CONFIG from './settings.js';
import { t } from './i18n.js';
import { $, el } from './render.js';
import { icon } from './icons.js';
import { reviewPrefsOf } from './review.js';
import { staleCount } from './sidebar.js';
import { on, state } from './store.js';
import { closeCalendar, isCalendarOpen } from './calendarview.js';
import { closeSettings, isSettingsOpen } from './settingsview.js';
import { closeHelp, isHelpOpen } from './help.js';
import { closeManager, isManagerOpen } from './manager.js';

// Testfeature "bottombar" (Q-31): op de telefoon (staand) een balk onderin met Taken, Agenda, een + in het midden,
// Opruimen (de Tickmanager, met het aantal oude taken) en Meer (het uitschuifmenu, dat bovenin dan wegvalt). De losse
// + en de oranje knop verdwijnen zolang de balk er is. Alles wat de balk zichtbaar maakt of verbergt, staat in
// bottombar.css onder html[data-bottombar]; de knoppen klikken de bestaande knoppen aan, zodat de geschiedenis (en de
// Android-terugknop) precies zo blijft als bij het menu en de ronde knoppen.

export const bottomBarOn = () => Array.isArray(CONFIG.testFeatures) && CONFIG.testFeatures.includes('bottombar');

/**
 * Welke knop van de balk hoort bij wat er nu in beeld is. Puur, voor de tests.
 * @param {{ calendar?: boolean, manager?: boolean, settings?: boolean, help?: boolean, done?: boolean, trash?: boolean }} v
 * @returns {'tasks' | 'calendar' | 'manager' | 'more'}
 */
export function activeItem(v) {
  if (v.calendar) return 'calendar';
  if (v.manager) return 'manager';
  if (v.settings || v.help || v.done || v.trash) return 'more';
  return 'tasks';
}

const body = () => document.body.classList;
/** Een pagina met een eigen stap (Instellingen, Kalender, Help, Tickmanager) dicht doen; gaf die er een? */
function closePage() {
  if (isSettingsOpen()) closeSettings();
  else if (isCalendarOpen()) closeCalendar();
  else if (isHelpOpen()) closeHelp();
  else if (isManagerOpen()) closeManager();
  else return false;
  return true;
}
/** Na de popstate van een pagina die dichtging (zie app.js): dan pas staat de lijst er weer. */
const afterBack = (fn) => window.addEventListener('popstate', () => setTimeout(fn), { once: true });

/** Terug naar de takenlijst: een open pagina dicht, uit Afgerond of de prullenbak terug, anders naar boven. */
function toTasks() {
  if (closePage()) return;
  if (state.showDone || state.showTrash) { history.back(); return; }
  window.scrollTo({ top: 0, behavior: 'smooth' });
}

/** Nieuwe taak: naar het invoerveld (via de ronde knop, die de focus binnen de klik zet), zo nodig eerst terug naar de lijst. */
function newTask() {
  const search = /** @type {HTMLInputElement} */ ($('#search'));
  if (!search.hidden) $('#btn-search').click(); // zoeken sluiten, anders is het invoerveld verborgen
  const add = () => /** @type {HTMLButtonElement} */ ($('#fab')).click();
  if (closePage()) afterBack(add);
  else if (state.showDone || state.showTrash) { afterBack(add); history.back(); }
  else add();
}

/** @param {string} key @param {string} ico @param {string} label @param {() => void} act */
function item(key, ico, label, act) {
  const b = el('button', { type: 'button', class: `bb-item bb-${key}`, 'data-bb': key }, icon(ico), el('span', { class: 'bb-label' }, label));
  b.addEventListener('click', act);
  return b;
}

export function initBottomBar() {
  if (!bottomBarOn()) return;
  document.documentElement.dataset.bottombar = '';
  const badge = el('span', { class: 'bb-badge', 'aria-hidden': 'true' });
  const mgr = item('manager', 'bolt', t('bb.manager'), () => /** @type {HTMLButtonElement} */ ($('#mgr-fab')).click());
  mgr.append(badge);
  const plus = el('button', { type: 'button', class: 'bb-new', 'aria-label': t('ui.new_task'), title: t('ui.new_task') }, icon('plus'));
  plus.addEventListener('click', newTask);
  const nav = el('nav', { id: 'bottombar', 'aria-label': t('bb.nav') },
    item('tasks', 'checkbox', t('bb.tasks'), toTasks),
    item('calendar', 'calendar', t('bb.calendar'), () => /** @type {HTMLButtonElement} */ ($('#btn-calendar')).click()),
    plus,
    mgr,
    item('more', 'menu', t('bb.more'), () => /** @type {HTMLButtonElement} */ ($('#btn-menu')).click()));
  $('#app').append(nav); // na #main en het paneel: eerst de inhoud, dan de balk (tabvolgorde)

  const update = () => {
    const cur = activeItem({
      calendar: body().contains('calendar-open'), manager: body().contains('manager-open'),
      settings: body().contains('settings-open'), help: body().contains('help-open'),
      done: state.showDone, trash: state.showTrash,
    });
    for (const b of nav.querySelectorAll('[data-bb]')) {
      if (/** @type {HTMLElement} */ (b).dataset.bb === cur) b.setAttribute('aria-current', 'page');
      else b.removeAttribute('aria-current');
    }
    mgr.hidden = !reviewPrefsOf(CONFIG).on;
    const n = mgr.hidden ? 0 : staleCount();
    badge.textContent = n ? String(n) : '';
    badge.hidden = !n;
    mgr.setAttribute('aria-label', n ? t(n === 1 ? 'mgr.open_count_one' : 'mgr.open_count', { n }) : t('mgr.open'));
    // Het uitschuifmenu houdt de focus bij zich (zie openDrawer in sidebar.js); de balk doet dan ook niet mee.
    nav.inert = body().contains('drawer-open');
  };
  on('change', update);
  new MutationObserver(update).observe(document.body, { attributes: true, attributeFilter: ['class'] });
  // Afgerond, de prullenbak en een lijst kiezen veranderen geen klasse op body, wel de titel bovenin (updateHeader in sidebar.js).
  new MutationObserver(update).observe($('#title'), { childList: true, characterData: true, subtree: true });
  update();
}
