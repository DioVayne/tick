// Testfeature "voicetasks" (Q-82, src/voicetasks.ts): taken inspreken. Een microfoonknop in de invoerkaart neemt
// hooguit een minuut op (MediaRecorder), stuurt het geluid naar POST /api/voice/tasks en toont wat terugkomt als
// voorbeeldlijst: titel aanpassen, vinkje weg, datum en subtaken zien. Pas "Toevoegen" maakt de taken, via de gewone
// weg (store.js, ook offline in de outbox). Alles komt met textContent in beeld (el() met tekst), nooit als HTML.
import { aiLeftText } from './aifeatures.js';
import { errorText, t } from './i18n.js';
import { el, fmt, toast } from './render.js';
import { addSubtask, addTask, state } from './store.js';

const MAX_MS = 60_000;
const MAX_BYTES = 3 * 1024 * 1024; // zelfde grens als MAX_AUDIO_BYTES op de server

/** Lijst voor een taak zonder (herkende) lijst: waar je naar kijkt, of Inbox (zoals de invoerkaart). */
const defaultList = () => (!state.showDone && !state.showTrash && !state.showToday && state.list) || 'Inbox';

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
const MIC = 'M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3M9 21h6';

/** Zet de microfoonknop in de invoerkaart (alleen als de browser kan opnemen). */
export function initVoice(form) {
  if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') return;
  if (!document.querySelector('link[href="/voicetasks.css"]')) document.head.append(el('link', { rel: 'stylesheet', href: '/voicetasks.css' }));
  const button = el('button', {
    type: 'button', class: 'voice-btn', 'aria-label': t('voice.button'), title: t('voice.button'),
    onclick: (e) => { e.preventDefault(); start(); },
  }, svg(MIC));
  form.insertBefore(button, form.querySelector('#add-cancel'));
}

/** Het opnamevenster: een modale dialoog die achtereenvolgens opnemen, bezig en de voorbeeldlijst toont. */
function sheet() {
  const dialog = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'dialog voice-dialog', 'aria-labelledby': 'voice-title' }));
  dialog.addEventListener('keydown', (e) => { if (e.key === 'Escape') e.stopPropagation(); });
  document.body.append(dialog);
  dialog.showModal();
  return dialog;
}

async function start() {
  if (!navigator.onLine || state.offline) { toast(t('voice.offline')); return; }
  let stream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  } catch (e) {
    // Android weigert de vraag om de microfoon als een andere app over het scherm tekent (chatballon, launcher als
    // Zone Launcher, blauwlichtfilter); de browser geeft dan dezelfde fout als "geweigerd". Daarom op Android die tip,
    // langer in beeld en met Opnieuw.
    const android = /Android/i.test(navigator.userAgent) && /** @type {Error} */ (e)?.name === 'NotAllowedError';
    if (android) toast(t('voice.no_mic_android'), undefined, { label: t('voice.retry_mic'), run: () => { start(); }, ms: 15_000 });
    else toast(t('voice.no_mic'));
    return;
  }
  const type = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg;codecs=opus'].find((m) => MediaRecorder.isTypeSupported?.(m)) ?? '';
  const rec = new MediaRecorder(stream, type ? { mimeType: type, audioBitsPerSecond: 32_000 } : undefined);
  /** @type {Blob[]} */
  const chunks = [];
  let size = 0;
  let cancelled = false;
  const dialog = sheet();
  const clock = el('span', { class: 'voice-clock' }, '0:00');
  const stopBtn = el('button', { type: 'button', class: 'voice-done', onclick: () => rec.state !== 'inactive' && rec.stop() }, t('voice.stop'));
  const cancelBtn = el('button', { type: 'button', class: 'voice-cancel', onclick: () => { cancelled = true; if (rec.state !== 'inactive') rec.stop(); else close(); } }, t('dialog.cancel'));
  dialog.append(
    el('h2', { id: 'voice-title' }, t('voice.recording')),
    el('p', { class: 'voice-live', role: 'status' }, el('span', { class: 'voice-dot', 'aria-hidden': 'true' }), clock, ' / 1:00'),
    el('p', {}, t('voice.hint')),
    el('div', { class: 'dialog-buttons' }, cancelBtn, stopBtn),
  );
  stopBtn.focus();
  const began = Date.now();
  const timer = setInterval(() => {
    const s = Math.floor((Date.now() - began) / 1000);
    clock.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
    if (Date.now() - began >= MAX_MS && rec.state !== 'inactive') rec.stop();
  }, 250);
  const close = () => { clearInterval(timer); stream.getTracks().forEach((tr) => tr.stop()); if (dialog.open) dialog.close(); dialog.remove(); };
  dialog.addEventListener('cancel', (e) => { e.preventDefault(); cancelBtn.click(); });
  rec.addEventListener('dataavailable', (e) => {
    if (!e.data.size) return;
    chunks.push(e.data);
    size += e.data.size;
    if (size > MAX_BYTES && rec.state !== 'inactive') rec.stop();
  });
  rec.addEventListener('stop', () => {
    clearInterval(timer);
    stream.getTracks().forEach((tr) => tr.stop());
    if (cancelled) { close(); return; }
    const blob = new Blob(chunks, { type: (rec.mimeType || type || 'audio/webm').split(';')[0] });
    if (blob.size > MAX_BYTES) { close(); toast(t('err.voice_too_big')); return; }
    send(dialog, blob, close);
  });
  rec.start(1000);
}

async function send(dialog, blob, close) {
  dialog.replaceChildren(
    el('h2', { id: 'voice-title' }, t('voice.working')),
    el('p', { role: 'status' }, t('voice.working_text')),
  );
  let data;
  try {
    const res = await fetch('/api/voice/tasks', { method: 'POST', headers: { 'content-type': blob.type || 'audio/webm' }, body: blob });
    if (res.status === 401) { location.href = '/login'; return; }
    data = await res.json().catch(() => ({}));
    if (!res.ok) { close(); toast(errorText(data, t('err.voice_ai_failed'))); return; }
  } catch {
    close();
    toast(t('voice.offline'));
    return;
  }
  preview(dialog, data, close);
}

/** De voorbeeldlijst. Niets wordt aangemaakt tot je op Toevoegen tikt. */
function preview(dialog, data, close) {
  const tasks = Array.isArray(data?.tasks) ? data.tasks : [];
  const transcript = typeof data?.transcript === 'string' ? data.transcript : '';
  const rows = tasks.map((task) => {
    const on = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', checked: true, 'aria-label': t('voice.keep') }));
    const title = /** @type {HTMLInputElement} */ (el('input', { type: 'text', class: 'voice-title-input', maxlength: '500', 'aria-label': t('voice.title') }));
    title.value = String(task.title ?? '');
    const remind = typeof task.remind_at === 'string' && !isNaN(Date.parse(task.remind_at)) ? task.remind_at : null;
    const list = typeof task.list === 'string' && task.list ? task.list : null;
    const meta = [remind ? fmt(remind) : null, list ? t('voice.in_list', { list }) : null].filter(Boolean).join(' · ');
    const subs = (Array.isArray(task.subtasks) ? task.subtasks : []).map((s) => {
      const subOn = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', checked: true, 'aria-label': t('voice.keep') }));
      const subTitle = /** @type {HTMLInputElement} */ (el('input', { type: 'text', maxlength: '500', 'aria-label': t('voice.subtask') }));
      subTitle.value = String(s ?? '');
      return { on: subOn, title: subTitle, li: el('li', { class: 'voice-sub' }, subOn, subTitle) };
    });
    const li = el('li', { class: 'voice-task' },
      el('div', { class: 'voice-row' }, on, title),
      meta ? el('p', { class: 'voice-meta' }, meta) : null,
      subs.length ? el('ul', { class: 'voice-subs' }, subs.map((s) => s.li)) : null);
    return { on, title, remind, list, subs, li };
  });
  const add = el('button', { type: 'button', onclick: () => {
    let n = 0;
    for (const r of rows) {
      const name = r.title.value.trim();
      if (!r.on.checked || !name) continue;
      const id = addTask(name, r.remind, r.list ?? defaultList(), {});
      n++;
      const parent = state.open.find((x) => x.id === id);
      if (parent) for (const s of r.subs) if (s.on.checked && s.title.value.trim()) addSubtask(parent, s.title.value.trim());
    }
    close();
    if (n) toast(t('voice.added', { n }), 'ok');
  } }, t('voice.add'));
  const update = () => { add.disabled = !rows.some((r) => r.on.checked && r.title.value.trim()); };
  dialog.addEventListener('input', update);
  dialog.addEventListener('change', update);
  // replaceChildren zou null als tekst "null" tonen: lege delen eruit.
  dialog.replaceChildren(...[
    el('h2', { id: 'voice-title' }, rows.length ? t('voice.preview') : t('voice.none')),
    transcript ? el('p', { class: 'voice-transcript' }, el('span', {}, t('voice.heard')), ' ', el('q', {}, transcript)) : null,
    rows.length ? el('ul', { class: 'voice-list' }, rows.map((r) => r.li)) : null,
    aiLeftText(data) ? el('p', { class: 'voice-left' }, aiLeftText(data)) : null, // het AI-dagbudget (aifeatures.js)
    el('div', { class: 'dialog-buttons' }, el('button', { type: 'button', class: 'ghost', onclick: close }, t('dialog.cancel')), rows.length ? add : null),
  ].filter((x) => x !== null));
  update();
  // De knop, niet het eerste tekstvak: anders springt op een telefoon meteen het toetsenbord open.
  (rows.length ? add : /** @type {HTMLElement | null} */ (dialog.querySelector('button')))?.focus();
}
