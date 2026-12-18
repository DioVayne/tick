// Testfeature "makesmaller" (Q-74, src/makesmaller.ts): Maak kleiner. Een knop bij de subtaken in het detailpaneel
// vraagt POST /api/makesmaller/tasks/:id om kleine stapjes en toont die als voorbeeldlijst: tekst aanpassen, vinkje weg.
// Pas "Toevoegen" maakt ze als subtaken, op volgorde, via de gewone weg (store.js, ook in de outbox). Alles komt met
// textContent in beeld (el() met tekst), nooit als HTML.
import { aiLeftText } from './aifeatures.js';
import { errorText, t } from './i18n.js';
import { el, toast } from './render.js';
import { addSubtask, state } from './store.js';

const svg = (d) => {
  const NS = 'http://www.w3.org/2000/svg';
  const s = document.createElementNS(NS, 'svg');
  s.setAttribute('class', 'ico');
  s.setAttribute('viewBox', '0 0 24 24');
  s.setAttribute('aria-hidden', 'true');
  const p = document.createElementNS(NS, 'path');
  p.setAttribute('d', d);
  s.append(p);
  return s;
};
// Vier blokjes, twee breed en twee hoog: één taak in stukjes (Dio, 2026-12-18).
const BLOCKS = 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z';

/**
 * Zet de knop in het subtakenblok. `getTask` geeft de taak zoals hij nu is (of null), `save` laat het paneel
 * "Opslaan…" tonen tot de subtaken in de outbox staan.
 */
export function initMakeSmaller(section, getTask, save) {
  if (!document.querySelector('link[href="/makesmaller.css"]')) document.head.append(el('link', { rel: 'stylesheet', href: '/makesmaller.css' }));
  const button = el('button', {
    type: 'button', class: 'smaller-btn', title: t('smaller.button_hint'),
    onclick: (e) => { e.preventDefault(); const task = getTask(); if (task) start(task, getTask, save); },
  }, svg(BLOCKS), el('span', {}, t('smaller.button')));
  section.querySelector('h3')?.append(button);
}

function sheet() {
  const dialog = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'dialog smaller-dialog', 'aria-labelledby': 'smaller-title' }));
  // Escape sluit alleen dit venster, niet ook het detailpaneel eronder.
  dialog.addEventListener('keydown', (e) => { if (e.key === 'Escape') e.stopPropagation(); });
  document.body.append(dialog);
  dialog.showModal();
  return dialog;
}

async function start(task, getTask, save) {
  if (!navigator.onLine || state.offline) { toast(t('smaller.offline')); return; }
  const dialog = sheet();
  let closed = false;
  const close = () => { closed = true; if (dialog.open) dialog.close(); dialog.remove(); };
  dialog.addEventListener('cancel', (e) => { e.preventDefault(); close(); });
  dialog.append(
    el('h2', { id: 'smaller-title' }, t('smaller.working')),
    el('p', { role: 'status' }, t('smaller.working_text')),
    el('div', { class: 'dialog-buttons' }, el('button', { type: 'button', class: 'smaller-cancel', onclick: close }, t('dialog.cancel'))),
  );
  let data;
  try {
    const res = await fetch(`/api/makesmaller/tasks/${encodeURIComponent(task.id)}`, { method: 'POST' });
    if (res.status === 401) { location.href = '/login'; return; }
    data = await res.json().catch(() => ({}));
    if (closed) return;
    if (!res.ok) { close(); toast(errorText(data, t('err.ai_failed'))); return; }
  } catch {
    if (!closed) { close(); toast(t('smaller.offline')); }
    return;
  }
  preview(dialog, task, data, getTask, save, close);
}

/** De voorbeeldlijst. Niets wordt aangemaakt tot je op Toevoegen tikt. */
function preview(dialog, task, data, getTask, save, close) {
  const steps = (Array.isArray(data?.steps) ? data.steps : []).filter((s) => typeof s === 'string' && s.trim());
  const rows = steps.map((step, i) => {
    const on = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', checked: true, 'aria-label': t('smaller.keep') }));
    const text = /** @type {HTMLInputElement} */ (el('input', { type: 'text', maxlength: '500', 'aria-label': t('smaller.step', { n: i + 1 }) }));
    text.value = step;
    return { on, text, li: el('li', { class: i === 0 ? 'smaller-step first' : 'smaller-step' }, on, text) };
  });
  const add = el('button', { type: 'button', class: 'smaller-add', onclick: () => {
    const parent = getTask() ?? task;
    let n = 0;
    for (const r of rows) {
      const name = r.text.value.trim();
      if (!r.on.checked || !name) continue;
      save(addSubtask(parent, name)); // op volgorde: elke nieuwe komt onderaan
      n++;
    }
    close();
    if (n) toast(t('smaller.added', { n }), 'ok');
  } }, t('smaller.add'));
  const update = () => { add.disabled = !rows.some((r) => r.on.checked && r.text.value.trim()); };
  dialog.addEventListener('input', update);
  dialog.addEventListener('change', update);
  // replaceChildren zou null als tekst "null" tonen: lege delen eruit.
  dialog.replaceChildren(...[
    el('h2', { id: 'smaller-title' }, rows.length ? t('smaller.preview') : t('smaller.none')),
    el('p', { class: 'smaller-task' }, task.title),
    rows.length ? el('p', { class: 'smaller-intro' }, t('smaller.intro')) : null,
    rows.length ? el('ol', { class: 'smaller-list' }, rows.map((r) => r.li)) : null,
    aiLeftText(data) ? el('p', { class: 'smaller-left' }, aiLeftText(data)) : null, // het AI-dagbudget (aifeatures.js)
    el('div', { class: 'dialog-buttons' }, el('button', { type: 'button', class: 'smaller-cancel', onclick: close }, t('dialog.cancel')), rows.length ? add : null),
  ].filter((x) => x !== null));
  update();
  // De knop, niet het eerste tekstvak: anders springt op een telefoon meteen het toetsenbord open.
  (rows.length ? add : /** @type {HTMLElement | null} */ (dialog.querySelector('button')))?.focus();
}
