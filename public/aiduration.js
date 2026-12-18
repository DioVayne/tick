// Testfeature "aiduration" (Q-79): hoe lang een taak duurt. De server schat het met AI op de achtergrond
// (src/aiduration.ts); hier alleen tonen en met de hand kiezen. Een taak zonder duur duurt de standaard 30 minuten
// (EVENT_MS in ics.js), zonder "geschat". Met de hand gekozen wint altijd.
import CONFIG from './settings.js';
import { EVENT_MS } from './ics.js';
import { dateLocale, t } from './i18n.js';
import { el } from './render.js';
import { watchEstimates } from './store.js';

/** Staat de functie aan voor deze persoon (testfeature, AI, geen demo; de server beslist via /config.js). */
export const durationOn = () => !!CONFIG.aiDuration;
if (durationOn()) watchEstimates();

/** De snelknoppen in het detailpaneel, in minuten. */
export const QUICK = [5, 15, 30, 60, 120];

/** Minuten als korte tekst: "45 min", "1 uur", "1,5 uur". @param {number} n */
export function minutesText(n) {
  if (n < 60) return t('dur.min', { n: String(n) });
  const h = n / 60;
  const num = Number.isInteger(h) ? String(h) : h.toLocaleString(dateLocale(), { maximumFractionDigits: 1 });
  return t(h === 1 ? 'dur.hour' : 'dur.hours', { n: num });
}

/**
 * De duur van een taak: minuten en of het een schatting is.
 * @param {{ duration_min?: number | null, duration_source?: string | null }} task
 * @returns {{ minutes: number, estimated: boolean, user: boolean }}
 */
export function durationOf(task) {
  const m = typeof task.duration_min === 'number' && task.duration_min > 0 ? task.duration_min : null;
  if (m === null) return { minutes: EVENT_MS / 60_000, estimated: false, user: false };
  return { minutes: m, estimated: task.duration_source === 'ai', user: task.duration_source === 'user' };
}

/** "±45 min" (geschat) of "30 min". @param {any} task */
export const durationShort = (task) => {
  const d = durationOf(task);
  return (d.estimated ? '±' : '') + minutesText(d.minutes);
};

/** "±45 min · geschat" of "30 min". @param {any} task */
export const durationLong = (task) => {
  const d = durationOf(task);
  return d.estimated ? t('dur.estimated', { time: durationShort(task) }) : minutesText(d.minutes);
};

/** Het stukje in de metaregel van een taak in de lijst, of null als de functie uit staat. @param {any} task */
export function durationMeta(task) {
  if (!durationOn()) return null;
  const label = durationLong(task);
  return el('span', { class: 'dur', title: label, 'aria-label': t('dur.label', { time: label }) }, durationShort(task));
}

/**
 * De sectie "Hoe lang" in het detailpaneel: de duur, en knoppen om hem met de hand te kiezen (of terug naar automatisch).
 * @param {(body: Record<string, unknown>) => void} change een wijziging opslaan (via de outbox)
 * @param {boolean} readOnly
 */
export function durationSection(change, readOnly) {
  if (!document.querySelector('link[href="/aiduration.css"]')) document.head.append(el('link', { rel: 'stylesheet', href: '/aiduration.css' }));
  const value = el('p', { class: 'dur-value' });
  const why = el('small', { class: 'dur-why' });
  const buttons = QUICK.map((n) => el('button', {
    type: 'button', class: 'dur-chip', 'aria-pressed': 'false',
    onclick: () => change({ duration_min: n, duration_source: 'user' }),
  }, minutesText(n)));
  const auto = el('button', { type: 'button', class: 'linkbtn dur-auto', onclick: () => change({ duration_min: null, duration_source: null }) }, t('dur.auto'));
  const chips = readOnly ? null : el('div', { class: 'dur-chips', role: 'group', 'aria-label': t('dur.pick') }, ...buttons);
  const sect = el('section', { class: 'dsect sect-dur' }, el('h3', {}, t('dur.title')),
    el('div', { class: 'dcard' }, value, why, chips, readOnly ? null : el('p', { class: 'dur-note' }, auto)));
  let key = '';
  return {
    el: sect,
    /** @param {any} task */
    fill(task) {
      const d = durationOf(task);
      const k = JSON.stringify([task.duration_min ?? null, task.duration_source ?? null, readOnly]);
      if (k === key) return;
      key = k;
      value.textContent = durationLong(task);
      why.textContent = t(d.estimated ? 'dur.estimated_note' : d.user ? 'dur.user_note' : 'dur.default_note');
      buttons.forEach((b, i) => b.setAttribute('aria-pressed', String(d.user && QUICK[i] === d.minutes)));
      auto.hidden = !d.user;
      sect.classList.toggle('on', d.user || d.estimated);
    },
  };
}
