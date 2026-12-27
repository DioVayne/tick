// Wat een kaart van Opruimen (manager.js en aimanager.js) over de taak zelf laat zien, naast titel en lijst: de hele
// omschrijving (opgemaakt en met links, zoals in het taakpaneel; een lange dichtgevouwen, met Meer tonen), een regel
// met de open subtaken en de bijlagen (alleen als ze er zijn), en een knop die de hele taak opent. De kaart blijft
// daaronder staan: sluiten (‹, terug, Esc of dezelfde knop) brengt je bij dezelfde kaart.
import { closeTask, selectTask } from './detail.js';
import { t } from './i18n.js';
import { renderMarkdown } from './markdown.js';
import { el } from './render.js';
import { openKids, state } from './store.js';

/** Zoveel open subtaken staan meteen op de kaart; bij meer klapt de regel ze open. */
const SUBS_SHOWN = 3;

const plural = (/** @type {string} */ key, /** @type {number} */ n) => t(n === 1 ? `${key}_one` : key, { n });
const subsOf = (/** @type {string} */ id) => openKids(id).filter((k) => !k.done && !state.justDone.has(k.id)).sort((a, b) => a.position - b.position);

/** "3 subtaken · 2 bijlagen", of '' als er niets is. Subtaken: alleen de open. */
export function extraText(/** @type {number} */ subs, /** @type {number} */ files) {
  return [subs ? plural('mgr.subs', subs) : '', files ? plural('mgr.files', files) : ''].filter(Boolean).join(' · ');
}

/** Staat deze taak, of een subtaak ervan, nu open in het taakpaneel? */
const isOpen = (/** @type {string} */ id) => !!state.selected
  && (state.selected === id || state.open.some((x) => x.id === state.selected && x.parent_id === id));

let nr = 0;

/** De omschrijving; past hij niet in een paar regels, dan komt de knop Meer tonen eronder. */
function descBlock(/** @type {string} */ text, /** @type {boolean} */ open) {
  const id = `mgr-desc-${++nr}`;
  const md = el('div', { class: 'md mgr-desc', id }, renderMarkdown(text));
  for (const box of md.querySelectorAll('input')) box.disabled = true; // alleen lezen, zoals bij een afgeronde taak
  const more = el('button', { type: 'button', class: 'ghost mgr-more', 'aria-controls': id, hidden: true, onclick: () => fold(!md.classList.contains('open')) });
  const fold = (/** @type {boolean} */ show) => {
    md.classList.toggle('open', show);
    more.textContent = t(show ? 'mgr.less' : 'mgr.more');
    // Uitgeklapt scrolt een heel lange tekst in zijn eigen vak, zodat de knoppen eronder in beeld blijven.
    if (show) { md.tabIndex = 0; md.setAttribute('role', 'region'); md.setAttribute('aria-label', t('detail.description')); }
    else { md.removeAttribute('tabindex'); md.removeAttribute('role'); md.removeAttribute('aria-label'); md.scrollTop = 0; }
    measure();
  };
  const measure = () => {
    if (md.classList.contains('open') || !md.clientHeight) return;
    const long = md.scrollHeight > md.clientHeight + 2;
    md.classList.toggle('long', long);
    more.hidden = !long;
  };
  // Met Tab naar een link onder de vouw: dan klapt de tekst open.
  md.addEventListener('focusin', (e) => {
    if (e.target === md || !(e.target instanceof Element) || md.classList.contains('open')) return;
    if (md.scrollTop > 0 || e.target.getBoundingClientRect().bottom > md.getBoundingClientRect().bottom) { md.scrollTop = 0; fold(true); }
  });
  fold(open);
  new ResizeObserver(measure).observe(md); // de eerste meting, en opnieuw bij een andere breedte
  return { md, more };
}

/** De regel met subtaken en bijlagen. Subtaken staan eronder; meer dan SUBS_SHOWN klapt open. */
function extraBlock(/** @type {any} */ task) {
  const subs = subsOf(task.id);
  const line = extraText(subs.length, task.attachments?.length ?? 0);
  if (!line) return null;
  if (!subs.length) return el('p', { class: 'mgr-extra' }, line);
  return el('details', { class: 'mgr-extra', open: subs.length <= SUBS_SHOWN },
    el('summary', {}, line),
    el('ul', {}, ...subs.map((s) => el('li', {}, s.title))));
}

const keyOf = (/** @type {any} */ task, /** @type {boolean} */ extra) =>
  JSON.stringify([task.id, task.description ?? '', extra && [subsOf(task.id).map((s) => s.title), task.attachments?.length ?? 0]]);

/**
 * Alles onder titel en lijst van de kaart. `extra: false`: zonder de regel met subtaken en bijlagen.
 * @param {any} task
 * @param {{ extra?: boolean, open?: boolean }} [opts] open: de omschrijving begint uitgeklapt
 */
export function taskInfo(task, { extra = true, open = false } = {}) {
  const desc = (task.description ?? '').trim();
  const block = desc ? descBlock(desc, open) : null;
  const whole = el('button', { type: 'button', class: 'ghost mgr-whole', onclick: () => { if (state.selected) closeTask(); else selectTask(task.id); } },
    // Welke van de twee je ziet (en hoort) regelt style.css met body.task-open.
    el('span', { class: 'mgr-whole-open' }, t('mgr.open_task')), el('span', { class: 'mgr-whole-close' }, t('mgr.close_task')));
  return el('div', { class: 'mgr-info', 'data-task': task.id, 'data-extra': extra ? '1' : '0', 'data-key': keyOf(task, extra) },
    block?.md ?? null, el('div', { class: 'mgr-info-row' }, block?.more ?? null, whole), extra ? extraBlock(task) : null);
}

/**
 * Na een wijziging (bijvoorbeeld in de geopende taak): de getoonde kaart bijwerken zonder hem opnieuw op te bouwen, zodat
 * getypte tekst, voorstellen en focus blijven staan. `[data-live]` zijn de titel en de lijst.
 */
export function refreshInfo(/** @type {HTMLElement | null} */ root) {
  for (const box of /** @type {NodeListOf<HTMLElement>} */ (root?.querySelectorAll('.mgr-info') ?? [])) {
    const task = state.open.find((x) => x.id === box.dataset.task);
    if (!task) continue;
    for (const [field, text] of [['title', task.title], ['list', task.list]]) {
      const node = root?.querySelector(`[data-live="${field}"]`);
      if (node && node.textContent !== text) node.textContent = text;
    }
    const extra = box.dataset.extra === '1';
    if (box.dataset.key !== keyOf(task, extra)) {
      const focus = box.contains(document.activeElement);
      const fresh = taskInfo(task, { extra, open: !!box.querySelector('.mgr-desc.open') });
      box.replaceWith(fresh);
      if (focus) /** @type {HTMLElement | null} */ (fresh.querySelector('.mgr-whole'))?.focus({ preventScroll: true });
    }
  }
}

/**
 * Een volgende kaart: op de computer gaat de taak van de vorige kaart dicht. Niet op de telefoon (die ligt over de kaart
 * heen) en niet als hij daar net is afgevinkt: Ongedaan maken blijft dan nog even staan.
 */
export function closeOther(/** @type {string} */ id) {
  if (state.selected && !isOpen(id) && !history.state?.task && !state.justDone.has(state.selected)) selectTask(null);
}
