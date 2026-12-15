// Q-62: herkent een verkeerd geplakt agenda-adres en zegt wat er mis is en welk adres wel werkt. Puur (geen DOM):
// de app gebruikt het bij het plakken in Instellingen › Agenda's, de server weigert er de 'stop'-gevallen mee
// (src/calendar.ts) en vitest test het (test/agenda-link.test.ts).
//
// Uitkomst: null (ziet er goed uit), of { level, key, fix? }:
// - level 'stop': dit adres kan nooit werken (een pagina, een deel- of insluitlink). Koppelen gaat niet.
// - level 'warn': kan werken, maar is waarschijnlijk niet wat je bedoelt (Googles openbare adres). Koppelen mag na
//   een tweede tik.
// - level 'info': werkt, met een opmerking (een openbare iCloud-link).
// - key: de tekst in public/i18n.js (calurl.*); fix: het goede adres als Tick het zelf kan maken (Outlook .html → .ics).

/** @typedef {{ level: 'stop' | 'warn' | 'info', key: string, fix?: string }} CalUrlCheck */

const URL_RE = /(?:https?|webcals?):\/\/[^\s"'<>]+/gi;

/**
 * Haalt het adres uit wat er geplakt is: één adres met tekst eromheen (bv. "Geheim adres in iCal-indeling https://…")
 * wordt alleen dat adres. Geen of meerdere adressen: de tekst zoals hij is (zonder spaties aan de randen).
 * @param {string} raw
 */
export function pickUrl(raw) {
  const s = String(raw ?? '').trim();
  const found = s.match(URL_RE);
  return found && found.length === 1 ? found[0].replace(/[.,;)\]]+$/, '') : s;
}

const GOOGLE = /(^|\.)calendar\.google\.com$/;
const OUTLOOK = /^(outlook\.(live|office|office365)\.com|outlook\.com)$/;
const ICLOUD = /(^|\.)icloud\.com$/;

/**
 * @param {string} raw wat er in het veld staat
 * @returns {CalUrlCheck | null}
 */
export function checkCalUrl(raw) {
  const s = pickUrl(raw);
  if (!s) return null;
  if (/^[^\s@/]+@[^\s@/]+\.[a-z]{2,}$/i.test(s)) return { level: 'stop', key: 'calurl.email' };
  if (!/^(https?|webcals?):\/\//i.test(s)) {
    // Zonder https:// ervoor: als het op een adres lijkt, zeggen dat het begin mist; anders: dit is geen adres.
    return /^[a-z0-9-]+(\.[a-z0-9-]+)+(\/|$)/i.test(s) ? { level: 'stop', key: 'calurl.no_scheme' } : { level: 'stop', key: 'calurl.not_url' };
  }
  let u;
  try { u = new URL(s.replace(/^webcals?:\/\//i, 'https://')); } catch { return { level: 'stop', key: 'calurl.not_url' }; }
  const host = u.hostname.toLowerCase();
  const path = decodeURIComponent(u.pathname).toLowerCase();
  if (u.protocol === 'http:' && host !== 'localhost' && host !== '127.0.0.1') return { level: 'stop', key: 'calurl.http' };

  if (GOOGLE.test(host)) {
    if (/^\/calendar\/ical\/.+\/private-[^/]+\/basic\.ics$/.test(path)) return null;
    if (/^\/calendar\/ical\/.+\/public\/basic\.ics$/.test(path)) return { level: 'warn', key: 'calurl.google_public' };
    if (/^\/calendar\/ical\//.test(path)) return null; // een ander iCal-adres van Google (bv. een feestdagenagenda)
    if (/^\/calendar\/(u\/\d+\/)?embed/.test(path)) return { level: 'stop', key: 'calurl.google_embed' };
    if (u.searchParams.has('cid')) return { level: 'stop', key: 'calurl.google_share' };
    return { level: 'stop', key: 'calurl.google_page' };
  }
  if (host === 'calendar.app.google' || host === 'calendar.app.goo.gl') return { level: 'stop', key: 'calurl.google_share' };
  if (host === 'meet.google.com') return { level: 'stop', key: 'calurl.meeting' };

  if (OUTLOOK.test(host)) {
    if (/\.ics$/.test(path)) return null;
    if (/\.html?$/.test(path)) {
      const fix = new URL(u.href);
      fix.pathname = u.pathname.replace(/\.html?$/i, '.ics');
      return { level: 'stop', key: 'calurl.outlook_html', fix: fix.href };
    }
    return { level: 'stop', key: 'calurl.outlook_page' };
  }
  if (host === 'teams.microsoft.com' || host === 'teams.live.com' || host === 'zoom.us' || host.endsWith('.zoom.us')) return { level: 'stop', key: 'calurl.meeting' };

  if (ICLOUD.test(host)) {
    if (/^\/published\//.test(path)) return { level: 'info', key: 'calurl.icloud_public' };
    return { level: 'stop', key: 'calurl.icloud_page' };
  }
  return null;
}

/**
 * Bij een agenda die niet op te halen is: de uitleg die bij de aanbieder hoort (een sleutel in public/i18n.js), of
 * null. Google en Outlook geven een fout als het adres niet (meer) bestaat, bv. na "opnieuw instellen" van het
 * geheime adres of als de agenda niet meer gepubliceerd is.
 * @param {string | null | undefined} host
 * @param {string | null | undefined} code de fout van de server (http:404, not_ics, …)
 */
export function errorHint(host, code) {
  if (!host || !code || !/^(http:(4\d\d)|not_ics)$/.test(code)) return null;
  const h = host.toLowerCase();
  if (GOOGLE.test(h)) return 'calurl.err_google';
  if (OUTLOOK.test(h)) return 'calurl.err_outlook';
  if (ICLOUD.test(h)) return 'calurl.err_icloud';
  return null;
}
