// Pagina /signup (openbare Tick): maakt het account en gaat bij succes naar de app.
import { afterLogin, forgetCachedConfig, inAndroidApp } from './next.js';
import { conceal, reveal, sameCheck } from './pwreveal.js';

const MIN_PASSWORD = 8;
const err = document.getElementById('err');
const taken = document.getElementById('taken');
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
  if (taken) taken.hidden = true;
  const password = document.getElementById('pw').value;
  if (password.length < MIN_PASSWORD) {
    err.textContent = document.body.dataset.short;
    return;
  }
  if (!same()) return;
  const body = { name: document.getElementById('name').value.trim(), email: document.getElementById('email').value.trim(), password };
  // Via de link uit een uitnodigingsmail: de code gaat mee, zodat de uitnodiging de link volgt.
  if (document.body.dataset.join) body.join = document.body.dataset.join;
  // Uit tijdens het versturen: twee keer klikken maakt niet twee keer een account aan.
  const button = form.querySelector('button:not(.pw-eye)');
  button.disabled = true;
  const r = await fetch('/signup', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) })
    .catch(() => null);
  if (r?.ok) {
    await forgetCachedConfig();
    location.href = afterLogin('/', inAndroidApp());
    return;
  }
  button.disabled = false;
  if (!r) { err.textContent = document.body.dataset.offline; return; }
  // De server geeft de melding in de taal van de pagina; bij een bestaand adres ook de link "Wachtwoord vergeten?".
  err.textContent = (await r.json().catch(() => ({}))).error || r.statusText;
  if (r.status === 409 && taken) taken.hidden = false;
});

// Na succes blijft de knop uit (we gaan weg); komt de pagina terug uit de back-forward cache, dan weer bruikbaar.
// Q-133: niet het oogje (ook een <button>, eerder in de pagina) maar de verstuurknop.
window.addEventListener('pageshow', () => { form.querySelector('button:not(.pw-eye)').disabled = false; });
