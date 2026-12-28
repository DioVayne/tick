// De AI-functies samen (testfeatures voicetasks, makesmaller, aiduration en aimanager, Q-79): het blok "AI-functies" in
// Instellingen met wat aanstaat en een balk voor het dagbudget in tokens (src/ai.ts), en de korte "nog x% over"-zin in
// de vensters van inspreken en opsplitsen.
import CONFIG from './settings.js';
import { Offline, request } from './api.js';
import { dateLocale, t } from './i18n.js';
import { el } from './render.js';

/** De AI-functies die deze persoon heeft, met hun tekstsleutel. Leeg = geen blok in Instellingen. */
export const aiFeatures = () => [
  CONFIG.voiceTasks ? 'voice' : null, // voicetasks
  CONFIG.makeSmaller ? 'smaller' : null, // makesmaller
  CONFIG.aiDuration ? 'duration' : null, // aiduration
  CONFIG.aiManager ? 'manager' : null, // aimanager
].filter((x) => x !== null);

/** Vanaf dit deel van het budget wordt de balk oranje (nooit rood). */
export const WARN_AT = 0.85;
/** Pas als er minder dan dit deel over is, zegt een venster hoeveel er nog over is. */
const SAY_LEFT_BELOW = 0.25;

const fmtNum = (n) => Math.round(n).toLocaleString(dateLocale());

/**
 * De zin "Nog 12% AI-tegoed voor vandaag." voor de vensters, of null als er nog ruim genoeg is (of het antwoord geen
 * budget noemt).
 * @param {{ left?: unknown, budget?: unknown } | null | undefined} data het antwoord van de server
 */
export function aiLeftText(data) {
  const left = data?.left;
  const budget = data?.budget;
  if (typeof left !== 'number' || typeof budget !== 'number' || budget <= 0 || left / budget >= SAY_LEFT_BELOW) return null;
  return t('ai.left_pct', { pct: String(Math.max(0, Math.floor((left / budget) * 100))) });
}

/**
 * Wanneer het budget weer vol is: "om 00:00" (de tijd in de eigen zone), met "over 3 uur" erbij als het binnen een dag is.
 * @param {string} iso
 * @param {number} [now]
 */
export function resetText(iso, now = Date.now()) {
  const at = Date.parse(iso);
  const time = new Date(at).toLocaleTimeString(dateLocale(), { hour: '2-digit', minute: '2-digit', timeZone: CONFIG.timeZone });
  const hours = Math.max(0, Math.round((at - now) / 3_600_000));
  return hours >= 1 ? t('ai.reset_in', { time, n: String(hours) }) : t('ai.reset_soon', { time });
}

/**
 * De balk: gebruikt van het budget, met de tekst eronder.
 * @param {{ used: number, budget: number, reset_at: string }} u
 */
export function usageBar(u) {
  const frac = u.budget > 0 ? Math.min(1, u.used / u.budget) : 1;
  const bar = el('progress', { class: 'ai-bar' + (frac >= WARN_AT ? ' warn' : ''), max: String(u.budget), value: String(Math.min(u.used, u.budget)),
    'aria-label': t('ai.bar_label') });
  bar.setAttribute('aria-valuetext', t('ai.used_of', { used: fmtNum(u.used), budget: fmtNum(u.budget) }));
  return el('div', { class: 'ai-usage' }, bar,
    el('p', { class: 'ai-used' }, t('ai.used_of', { used: fmtNum(u.used), budget: fmtNum(u.budget) })),
    el('p', { class: 'ai-reset' }, frac >= 1 ? t('ai.used_up') + ' ' : '', resetText(u.reset_at)));
}

/**
 * Tekent het blok AI-functies (in Instellingen, public/settingsview.js).
 * Geeft een belofte die klaar is als het verbruik er staat (of niet op te halen is).
 * @param {{ paint: (...nodes: any[]) => void, row: Function, note: (text: string) => HTMLElement, online: boolean }} kit
 */
export function paintAiSettings({ paint, note, online }) {
  if (!document.querySelector('link[href="/aifeatures.css"]')) document.head.append(el('link', { rel: 'stylesheet', href: '/aifeatures.css' }));
  const list = el('ul', { class: 'ai-list' }, ...aiFeatures().map((k) =>
    el('li', {}, el('strong', {}, t(`ai.f_${k}`)), el('span', {}, t(`ai.f_${k}_note`)))));
  // Altijd zelf ophalen: de pagina tekent eerst als "offline" tot de instellingen binnen zijn (S.online), en dit blok
  // wordt daarna niet opnieuw getekend. Zonder verbinding zegt het dat gewoon.
  void online;
  const usage = el('div', { class: 'ai-usage-box' }, note(t('set.loading')));
  paint(note(t('ai.intro')), list, el('h3', { class: 'set-h3' }, t('ai.today')), usage);
  return request('GET', '/api/ai/usage').then((u) => {
    usage.replaceChildren(usageBar(u), note(t('ai.budget_note')));
  }).catch((e) => { usage.replaceChildren(note(t(e instanceof Offline ? 'ai.usage_offline' : 'ai.usage_unknown'))); });
}
