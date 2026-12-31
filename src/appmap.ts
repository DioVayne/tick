import { translate } from '../public/i18n.js';

/**
 * Q-130: de kaart van de native Android-app (GET /app-map), zonder inlog. Een vaste pagina met alleen een kaartvlak: geen
 * gegevens van een account, geen verzoek aan de API, geen cookie. De plek staat nooit in het adres (en dus in geen
 * logboek): de app geeft hem pas in de pagina door, via window.tickMap (public/appmap.js; contract in ARCHITECTURE.md).
 * Geen theme.js: dat leest het adres en de opslag, en kan de achtergrondfoto van de API vragen.
 */
export function appMapPage(lang: 'en' | 'nl'): string {
  const t = (key: string) => translate(lang, key);
  return `<!doctype html>
<html lang="${lang}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>${t('map.choose_place')}</title>
<link rel="icon" href="/icon.svg">
<link rel="stylesheet" href="/leaflet.css"><link rel="stylesheet" href="/appmap.css">
<script defer src="/leaflet.js"></script><script type="module" src="/appmap.js"></script>
</head><body><main class="mapscreen"><div class="mapwrap">
<div class="map" id="map" role="region" aria-label="${t('map.area')}" data-zoom-in="${t('map.zoom_in')}" data-zoom-out="${t('map.zoom_out')}"></div>
<div class="pin" aria-hidden="true">📍</div>
<p class="maperror" id="error" role="alert" hidden>${t('map.could_not_load')}</p>
</div></main><noscript><p>${t('map.could_not_load')}</p></noscript></body></html>`;
}

/** Wat deze pagina laadt en dus ook zonder inlog open is; al het andere van de app blijft dicht (test/appmap.test.ts). */
export const appMapAssets = ['/appmap.js', '/appmap.css', '/leaflet.js', '/leaflet.css'];
