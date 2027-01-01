import { t } from './i18n.js';
import { conceal, reveal } from './pwreveal.js';
import { el } from './render.js';

/**
 * Bevestigingsdialoog. Geeft de `value` van de gekozen knop, of null bij Esc, klik ernaast of een knop met value null.
 * @param {{ title: string, text: string, buttons: { label: string, value: string | null, kind?: 'primary' | 'danger' | 'ghost' }[] }} opts
 * @returns {Promise<string | null>}
 */
export function ask({ title, text, buttons }) {
  return new Promise((resolve) => {
    // Direct afronden in plaats van op het close-event te wachten: dat komt in een verborgen tabblad soms niet.
    let settled = false;
    const finish = (value) => {
      if (settled) return;
      settled = true;
      if (dialog.open) dialog.close();
      dialog.remove();
      resolve(value);
    };
    const dialog = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'dialog', 'aria-labelledby': 'dialog-title' },
      el('h2', { id: 'dialog-title' }, title),
      el('p', {}, text),
      el('div', { class: 'dialog-buttons' }, ...buttons.map((b) => el('button', {
        type: 'button',
        // primary is de standaardstijl van een knop
        class: b.kind === 'danger' ? 'danger' : b.kind === 'ghost' ? 'ghost' : '',
        onclick: () => finish(b.value),
      }, b.label)))));
    // Klik op de achtergrond (het dialog-element zelf, niet de inhoud) is annuleren.
    dialog.addEventListener('click', (e) => { if (e.target === dialog) finish(null); });
    // Esc sluit alleen de dialoog, niet ook het paneel of de zijbalk eronder.
    dialog.addEventListener('keydown', (e) => { if (e.key === 'Escape') e.stopPropagation(); });
    dialog.addEventListener('close', () => finish(null)); // Esc
    document.body.append(dialog);
    dialog.showModal();
    /** @type {HTMLElement | null} */ (dialog.querySelector('button'))?.focus();
  });
}

/**
 * Vraagt je wachtwoord en doet daarmee meteen de stap (`run`). Lukt die niet (fout wachtwoord, te veel pogingen, geen
 * verbinding), dan blijft de dialoog open met de melding. Geeft wat `run` gaf, of null bij annuleren. Het wachtwoord
 * staat alleen in het veld en in dat ene verzoek; bij het sluiten gaat het veld leeg.
 * @template T
 * @param {{ title: string, text: string, label: string, confirm: string, cancel: string, run: (password: string) => Promise<T>, message?: (e: any) => string }} opts
 * @returns {Promise<T | null>}
 */
export function askPassword({ title, text, label, confirm, cancel, run, message = (e) => e.message }) {
  return new Promise((resolve) => {
    let settled = false;
    let busy = false;
    const input = /** @type {HTMLInputElement} */ (el('input', { type: 'password', id: 'dialog-pw', autocomplete: 'current-password', required: true }));
    const error = el('p', { class: 'dialog-error', role: 'alert' });
    const finish = (value) => {
      if (settled) return;
      settled = true;
      input.value = '';
      if (dialog.open) dialog.close();
      dialog.remove();
      resolve(value);
    };
    const ok = /** @type {HTMLButtonElement} */ (el('button', { type: 'submit' }, confirm));
    const no = /** @type {HTMLButtonElement} */ (el('button', { type: 'button', class: 'ghost', onclick: () => finish(null) }, cancel));
    // Tijdens het verzoek niet te sluiten: anders is er iets gemaakt (een sleutel) dat je niet te zien krijgt.
    const setBusy = (on) => { busy = on; ok.disabled = on; no.disabled = on; input.readOnly = on; };
    const submit = async (e) => {
      e.preventDefault();
      if (busy) return;
      conceal(dialog); // versturen zet het wachtwoord weer verborgen
      if (!input.value) { input.focus(); return; }
      error.textContent = '';
      setBusy(true);
      try {
        finish(await run(input.value));
      } catch (err) {
        setBusy(false);
        if (!dialog.open) { finish(null); return; } // toch gesloten (twee keer Esc)
        error.textContent = message(err);
        if (/** @type {any} */ (err).status === 403) input.value = ''; // fout wachtwoord: opnieuw invullen
        input.focus();
      }
    };
    const dialog = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'dialog', 'aria-labelledby': 'dialog-title' },
      el('h2', { id: 'dialog-title' }, title),
      el('p', {}, text),
      // Q-132: label met `for`, niet om het veld heen: dan telt de naam van het oogje niet mee in die van het veld.
      el('form', { onsubmit: submit }, el('div', { class: 'set-field' }, el('label', { for: 'dialog-pw' }, label),
        reveal(input, t('login.show_password'), t('login.hide_password'))), error,
        el('div', { class: 'dialog-buttons' }, ok, no))));
    dialog.addEventListener('click', (e) => { if (e.target === dialog && !busy) finish(null); });
    dialog.addEventListener('keydown', (e) => { if (e.key === 'Escape') e.stopPropagation(); });
    dialog.addEventListener('cancel', (e) => { if (busy) e.preventDefault(); });
    dialog.addEventListener('close', () => { if (!busy) finish(null); });
    document.body.append(dialog);
    dialog.showModal();
    input.focus();
  });
}
