import { request } from './api.js';
import { getLocale, t } from './i18n.js';

const b64uToBytes = (s) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(s.length / 4) * 4, '=')), (c) => c.charCodeAt(0));
const isStandalone = () => window.matchMedia('(display-mode: standalone)').matches || navigator.standalone === true;
const isIos = () => /iphone|ipad|ipod/i.test(navigator.userAgent);
/** Wacht hooguit zo lang op de toestemmingsvraag en het aanmelden: in de Android-app kan zo'n vraag blijven hangen. */
const ASK_TIMEOUT_MS = 30_000;
const withTimeout = (p, ms, message) => Promise.race([p, new Promise((_, no) => setTimeout(() => no(new Error(message)), ms))]);
const supported = (reg) => !!reg && 'PushManager' in window && 'Notification' in window;

/** Zelf uitgezet op dit apparaat: dan zet de Android-app meldingen bij het starten niet vanzelf weer aan. */
export const PUSH_OFF_KEY = 'tick.pushOff';
/** Meldingen stonden hier aan: is het abonnement later weg zonder dat iemand het uitzette, dan meldt restorePush weer aan. */
export const PUSH_ON_KEY = 'tick.pushOn';
const markOff = (off) => {
  try {
    localStorage.setItem(off ? PUSH_OFF_KEY : PUSH_ON_KEY, '1');
    localStorage.removeItem(off ? PUSH_ON_KEY : PUSH_OFF_KEY);
  } catch { /* geen opslag */ }
};
export const pushTurnedOff = () => { try { return localStorage.getItem(PUSH_OFF_KEY) === '1'; } catch { return false; } };

/**
 * Stand van web push in deze browser. Verwacht de registratie van de service worker (of null).
 * @param {ServiceWorkerRegistration | null} reg
 * @returns {Promise<{ supported: boolean, permission: NotificationPermission | 'unsupported', subscribed: boolean, iosNeedsHomeScreen: boolean }>}
 */
export async function pushState(reg) {
  // Op iPhone/iPad bestaat push pas als Tick vanaf het beginscherm draait.
  const iosNeedsHomeScreen = isIos() && !isStandalone();
  if (!supported(reg)) return { supported: false, permission: 'unsupported', subscribed: false, iosNeedsHomeScreen };
  const sub = await reg.pushManager.getSubscription().catch(() => null);
  return { supported: true, permission: Notification.permission, subscribed: !!sub, iosNeedsHomeScreen };
}

/**
 * Vraagt toestemming, meldt deze browser aan bij de server (met de huidige taal). Gooit een Error met een leesbare tekst.
 * @param {ServiceWorkerRegistration | null} reg
 * @param {{ timeoutMs?: number }} [opts] hoe lang hooguit op de toestemmingsvraag en het aanmelden wachten
 */
export async function enablePush(reg, { timeoutMs = ASK_TIMEOUT_MS } = {}) {
  if (!supported(reg)) throw new Error(t('push.unsupported'));
  const asked = await withTimeout(Notification.requestPermission(), timeoutMs, t('push.no_answer'));
  if (asked !== 'granted') throw new Error(t('push.denied'));
  const { vapidPublicKey } = await request('GET', '/api/config');
  const sub = await reg.pushManager.getSubscription()
    ?? await withTimeout(reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64uToBytes(vapidPublicKey) }),
      timeoutMs, t('push.no_answer'));
  await request('POST', '/api/push/subscribe', { ...sub.toJSON(), locale: getLocale() });
  markOff(false);
}

/**
 * Aanzetten en meteen een testmelding sturen: de route van "Aanzetten en testmelding sturen" in Instellingen en van de
 * knop in de balk "Zet meldingen aan" (pushnudge.js). In de Android-app hooguit 10 s wachten: daar kan de vraag hangen.
 * Gooit een Error met een leesbare tekst als aanzetten mislukt.
 * @param {ServiceWorkerRegistration | null} reg
 * @param {boolean} inApp
 * @returns {Promise<boolean>} of de testmelding is verstuurd
 */
export async function turnOnAndTest(reg, inApp) {
  await enablePush(reg, { timeoutMs: inApp ? 10_000 : undefined });
  const r = await request('POST', '/api/push/test', {});
  return !!r.ok;
}

/**
 * Meldt deze browser af, bij de server en in de browser zelf. De browser meldt zich ook af als de server faalt
 * (anders blijven er meldingen komen, bijvoorbeeld na uitloggen); de fout van de server gaat daarna door.
 */
export async function disablePush(reg) {
  if (!supported(reg)) return;
  markOff(true);
  const sub = await reg.pushManager.getSubscription();
  if (!sub) return;
  try {
    await request('DELETE', '/api/push/subscribe', { endpoint: sub.endpoint });
  } finally {
    await sub.unsubscribe();
  }
}

/**
 * Meldt deze browser alleen in de browser zelf af, zonder serveraanroep: na het verwijderen van je account bestaat het
 * abonnement op de server al niet meer, en een aanroep zou een 401 geven (en de app naar /login sturen).
 */
export async function forgetPush(reg) {
  if (!supported(reg)) return;
  markOff(true);
  const sub = await reg.pushManager.getSubscription();
  await sub?.unsubscribe();
}

/**
 * Bij het starten: Safari kan het abonnement intrekken, en dan komen herinneringen niet meer zonder dat iets dat zegt.
 * Stonden meldingen hier aan en is de toestemming er nog, dan opnieuw aanmelden. Stil als dat niet lukt: de balk "Zet
 * meldingen aan" komt bij de volgende herinnering vanzelf.
 * @param {ServiceWorkerRegistration | null} reg
 */
export async function restorePush(reg) {
  try {
    const { permission, subscribed } = await pushState(reg);
    if (pushTurnedOff()) return;
    if (subscribed) markOff(false);
    else if (permission === 'granted' && localStorage.getItem(PUSH_ON_KEY) === '1') await enablePush(reg);
  } catch { /* offline of geweigerd: volgende keer weer */ }
}

/** Na een taalwissel: hetzelfde abonnement opnieuw melden, zodat meldingen in de nieuwe taal komen. */
export async function resubscribeLocale(reg) {
  if (!supported(reg)) return;
  const sub = await reg.pushManager.getSubscription();
  if (sub) await request('POST', '/api/push/subscribe', { ...sub.toJSON(), locale: getLocale() });
}

/**
 * Is deze melding (de `data` van een getoonde melding) een herinnering die niet meer klopt, gezien de open taken die
 * de server net gaf? Alleen herinneringen met `check` (src/push.ts) en alleen voor dit account; bij twijfel niet.
 * @param {any} data @param {{ id: string, done?: boolean, remind_at?: string | null }[]} open @param {string | undefined} userId
 */
export function staleNote(data, open, userId) {
  if (!data || !data.check || !data.taskId) return false;
  if (data.to && data.to !== userId) return false;
  const t = open.find((x) => x.id === data.taskId);
  if (!t || t.done) return true;
  return !!data.remindAt && Date.parse(t.remind_at ?? '') !== Date.parse(data.remindAt);
}

/**
 * Na verversen: herinneringen die nog op dit apparaat staan, maar intussen elders afgevinkt, verwijderd of verzet zijn,
 * weghalen. Stil als het niet kan (geen service worker, geen meldingen).
 * @param {{ id: string, done?: boolean, remind_at?: string | null }[]} open @param {string | undefined} userId
 */
export async function closeStaleNotes(open, userId) {
  try {
    if (!('serviceWorker' in navigator)) return;
    const reg = await navigator.serviceWorker.getRegistration();
    if (!reg || typeof reg.getNotifications !== 'function') return;
    for (const n of await reg.getNotifications()) if (staleNote(n.data, open, userId)) n.close();
  } catch { /* niet mogelijk hier */ }
}
