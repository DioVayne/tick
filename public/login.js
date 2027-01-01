import { afterLogin, forgetCachedConfig, inAndroidApp, keepWindow, rememberPairNonce } from './next.js';
import { conceal, reveal } from './pwreveal.js';

// De app opende Tick zonder sessie (/login?next=…pairnonce=…): het koppelgeheim bewaren, ook als je eerst een account maakt.
try { keepWindow(); } catch { /* geen opslag */ }
rememberPairNonce(location.search);

const form = document.getElementById('f');

// Q-132: een oogje bij elk wachtwoordveld; de teksten staan op <body> (in de taal van de pagina).
const data = document.body.dataset;
for (const input of document.querySelectorAll('input[type="password"]')) reveal(input, data.pwShow, data.pwHide);

form.addEventListener('submit', async (e) => {
  e.preventDefault();
  conceal(form); // versturen zet het wachtwoord weer verborgen
  const err = document.getElementById('err');
  err.textContent = '';
  // Uit tijdens het versturen: twee keer klikken logt niet twee keer in.
  const button = form.querySelector('button:not(.pw-eye)');
  button.disabled = true;
  const r = await fetch('/login', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email: document.getElementById('email').value.trim(), password: document.getElementById('pw').value }),
  }).catch(() => null);
  if (r?.ok) {
    await forgetCachedConfig();
    location.href = afterLogin(new URLSearchParams(location.search).get('next'), inAndroidApp());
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
