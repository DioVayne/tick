'use strict';

// Weergave-voorkeuren van dit apparaat (thema, kleurthema, lettergrootte, ruimte, achtergrondfoto) vóór de stijl toepassen,
// zodat de pagina niet eerst in de standaardweergave flitst. Zonder keuze volgt het thema het systeem. Gewoon script in
// <head>: de CSP staat geen inline code toe. Alleen bekende waarden komen op <html>.
// De achtergrondfoto: `tick.bg` is de versie van de foto (zie src/background.ts); de foto zelf komt van /api/background.
// Geopend op een taak (widget, melding): meteen een skelet van het taakscherm, tot detail.js de taak toont.
if (new URLSearchParams(location.search).has('task')) document.documentElement.dataset.bootTask = '';

// Q-95: als webpagina in de native Android-app (?app=native, zie native.js). De klasse app-native verbergt de eigen
// balken van de PWA; onthouden voor dit venster, zodat het ook na een stap binnen de pagina geldt. `theme` is het
// thema van de app (licht of donker): dat gaat dan voor, zonder de keuze van dit apparaat te wijzigen.
let nativeTheme = null;
try {
  const q = new URLSearchParams(location.search);
  const asked = q.get('app') === 'native';
  const theme = q.get('theme');
  // Eerst wat alleen het adres nodig heeft: dat geldt ook als de opslag niet werkt.
  if (asked) document.documentElement.classList.add('app-native');
  if (asked && (theme === 'light' || theme === 'dark')) nativeTheme = theme;
  if (asked) sessionStorage.setItem('tick.native', '1');
  if (asked || sessionStorage.getItem('tick.native') === '1') {
    document.documentElement.classList.add('app-native');
    if (theme === 'light' || theme === 'dark') {
      nativeTheme = theme;
      sessionStorage.setItem('tick.nativeTheme', theme);
    } else {
      nativeTheme = sessionStorage.getItem('tick.nativeTheme');
    }
  }
} catch { /* geen opslag: dan telt alleen het adres */ }

try {
  const root = document.documentElement;
  const pick = (key, attr, allowed) => {
    const v = localStorage.getItem(key);
    if (allowed.includes(v)) root.dataset[attr] = v;
  };
  pick('tick.theme', 'theme', ['light', 'dark']);
  pick('tick.palette', 'palette', ['retro']);
  pick('tick.font', 'font', ['s', 'm', 'l', 'xl']);
  pick('tick.density', 'density', ['compact', 'normal', 'roomy']);
  const bg = localStorage.getItem('tick.bg');
  if (bg && /^\d{1,16}$/.test(bg) && location.pathname !== '/login') {
    root.dataset.bg = '';
    root.style.setProperty('--bg-image', `url(/api/background?v=${bg})`);
  }
} catch { /* geen opslag */ }
if (nativeTheme === 'light' || nativeTheme === 'dark') document.documentElement.dataset.theme = nativeTheme;
