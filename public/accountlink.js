// Pagina's /invite/<code> en /reset/<code>: post naar de eigen URL en gaat bij succes naar de app.
import { afterLogin, forgetCachedConfig, inAndroidApp } from './next.js';
import { conceal, reveal, sameCheck } from './pwreveal.js';

const MIN_PASSWORD = 8;
const kind = document.body.dataset.kind;
const err = document.getElementById('err');
const form = document.getElementById('f');

// Q-132: een oogje bij elk wachtwoordveld; de teksten staan op <body> (in de taal van de pagina).
const data = document.body.dataset;
for (const input of document.querySelectorAll('input[type="password"]')) reveal(input, data.pwShow, data.pwHide);
// Een nieuw wachtwoord twee keer: verschillen ze, dan een melding bij het tweede veld en gaat er niets weg.
const same = sameCheck(document.getElementById('pw'), document.getElementById('pw2'), document.getElementById('pw2-err'), data.pwMismatch);

form.addEventListener('submit', async (e) => {
  e.preventDefault();
  conceal(form); // versturen zet de wachtwoorden weer verborgen
  err.textContent = '';
  const password = document.getElementById('pw').value;
  if (password.length < MIN_PASSWORD) {
    err.textContent = document.body.dataset.short;
    return;
  }
  if (!same()) return;
  const body = kind === 'invite'
    ? { name: document.getElementById('name').value.trim(), email: document.getElementById('email').value.trim(), password }
    : { password };
  // Uit tijdens het versturen: twee keer klikken verstuurt niet twee keer.
  const button = form.querySelector('button:not(.pw-eye)');
  button.disabled = true;
  const r = await fetch(location.pathname, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body),
  }).catch(() => null);
  if (r?.ok) {
    await forgetCachedConfig();
    location.href = afterLogin('/', inAndroidApp());
    return;
  }
  // Geen verbinding: de melding uit de pagina (data-offline). Anders geeft de server de melding in de taal van de
  // pagina (cookie tick_lang, anders Accept-Language).
  err.textContent = r ? (await r.json().catch(() => ({}))).error || r.statusText : document.body.dataset.offline;
  button.disabled = false;
});

// Na succes blijft de knop uit (we gaan weg); komt de pagina terug uit de back-forward cache, dan weer bruikbaar.
// Q-133: niet het oogje (ook een <button>, eerder in de pagina) maar de verstuurknop.
window.addEventListener('pageshow', () => { form.querySelector('button:not(.pw-eye)').disabled = false; });
