/**
 * Versleutelt een melding voor één telefoon, zodat Firebase (Google) hem wel bezorgt maar niet kan lezen (Q-123).
 * RFC 8291 (sleutelafspraak van web push) met RFC 8188 (`aes128gcm`), één record, alleen Web Crypto. Het contract met
 * de app staat in ARCHITECTURE.md ("Push to the native app (FCM)"); test/fixtures/fcm-sealed.json is het voorbeeld
 * dat server en app allebei testen.
 *
 * De browsers gaan hier niet langs: die krijgen hun web push via @pushforge/builder (src/push.ts).
 */

/** De sleutels die de telefoon meldde: publieke sleutel (P-256, 65 bytes) en geheim (16 bytes), base64url. */
export type SealKeys = { p256dh: string; auth: string };

/** Zoveel tekens neemt FCM aan in het data-veld; de naam van het veld (`enc`) telt mee. */
const FCM_DATA_MAX = 4096;
const FIELD_NAME = 'enc'.length;
const RECORD_SIZE = 4096;
/** Kop (salt 16, recordgrootte 4, lengte 1, publieke sleutel 65) en de tag van AES-GCM. */
const OVERHEAD = 16 + 4 + 1 + 65 + 16;
/** Zoveel bytes gaan er hoogstens in, met het scheidingsteken; en dus zoveel JSON. */
const MAX_PADDED = Math.floor(((FCM_DATA_MAX - FIELD_NAME) * 3) / 4) - OVERHEAD;
export const MAX_JSON_BYTES = MAX_PADDED - 1;
/** Opvullen in stappen: de lengte van het bericht verklapt dan niet hoe lang de tekst is. */
const PAD_STEP = 512;

const utf8 = (s: string) => new TextEncoder().encode(s);
export const toB64url = (bytes: ArrayBuffer | Uint8Array): string =>
  btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

/** base64url zonder `=` van precies `length` bytes; null bij al het andere. */
function fromB64url(raw: unknown, length: number): Uint8Array | null {
  if (typeof raw !== 'string' || raw.length !== Math.ceil((length * 4) / 3) || !/^[A-Za-z0-9_-]+$/.test(raw)) return null;
  const bytes = Uint8Array.from(atob(raw.replace(/-/g, '+').replace(/_/g, '/')), (ch) => ch.charCodeAt(0));
  return toB64url(bytes) === raw ? bytes : null; // dezelfde bytes in een andere schrijfwijze: nee
}

function join(...parts: Uint8Array[]): Uint8Array {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}

/** De sleutels als bytes en als CryptoKey; null als er iets ontbreekt, de lengte niet klopt of het punt niet op de kromme ligt. */
async function readKeys(p256dh: unknown, auth: unknown): Promise<{ raw: Uint8Array; key: CryptoKey; auth: Uint8Array } | null> {
  const raw = fromB64url(p256dh, 65);
  const secret = fromB64url(auth, 16);
  if (!raw || raw[0] !== 4 || !secret) return null;
  try {
    return { raw, auth: secret, key: await crypto.subtle.importKey('raw', raw, { name: 'ECDH', namedCurve: 'P-256' }, true, []) };
  } catch {
    return null;
  }
}

/** Zijn dit sleutels waarmee we kunnen versleutelen? (bij het aanmelden van de app) */
export const validSealKeys = async (p256dh: unknown, auth: unknown): Promise<boolean> => !!(await readKeys(p256dh, auth));

async function hkdf(salt: Uint8Array, ikm: ArrayBuffer | Uint8Array, info: Uint8Array, bytes: number): Promise<ArrayBuffer> {
  const key = await crypto.subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
  return crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt, info }, key, bytes * 8);
}

/** Tekst plus scheidingsteken (0x02: het laatste record), met nullen opgevuld tot een vaste stap. */
export function pad(plain: Uint8Array): Uint8Array {
  if (plain.length > MAX_JSON_BYTES) throw new Error('bericht te lang');
  const out = new Uint8Array(Math.min(Math.ceil((plain.length + 1) / PAD_STEP) * PAD_STEP, MAX_PADDED));
  out.set(plain);
  out[plain.length] = 2;
  return out;
}

/**
 * De versleuteling zelf, met het tijdelijke sleutelpaar en het salt als invoer. Alleen voor `seal` en voor de
 * voorbeelden in de tests: hetzelfde paar en salt mogen nooit voor twee berichten gebruikt worden.
 * `padded`: de tekst met scheidingsteken (zie `pad`).
 */
export async function sealWith(keys: SealKeys, padded: Uint8Array, sender: CryptoKeyPair, salt: Uint8Array): Promise<Uint8Array> {
  const to = await readKeys(keys.p256dh, keys.auth);
  if (!to) throw new Error('ongeldige sleutel van de telefoon');
  const senderRaw = new Uint8Array((await crypto.subtle.exportKey('raw', sender.publicKey)) as ArrayBuffer);
  // De typen van Workers noemen het veld `$public`; de API zelf heet `public`.
  const shared = await crypto.subtle.deriveBits({ name: 'ECDH', public: to.key } as unknown as SubtleCryptoDeriveKeyAlgorithm, sender.privateKey, 256);
  const ikm = await hkdf(to.auth, shared, join(utf8('WebPush: info\0'), to.raw, senderRaw), 32);
  const cek = await hkdf(salt, ikm, utf8('Content-Encoding: aes128gcm\0'), 16);
  const nonce = await hkdf(salt, ikm, utf8('Content-Encoding: nonce\0'), 12);
  const key = await crypto.subtle.importKey('raw', cek, 'AES-GCM', false, ['encrypt']);
  const cipher = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce }, key, padded);
  const head = new Uint8Array(21);
  head.set(salt);
  new DataView(head.buffer).setUint32(16, RECORD_SIZE);
  head[20] = senderRaw.length;
  return join(head, senderRaw, new Uint8Array(cipher));
}

const jsonSize = (value: unknown) => utf8(JSON.stringify(value)).length;

/** De langste ingekorte `text` (met …) waarbij `fits` nog klopt; '' als zelfs dat niet past. Knipt nooit een teken doormidden. */
function shorten(text: string, fits: (s: string) => boolean): string {
  const chars = [...text];
  let lo = 0;
  let hi = chars.length - 1;
  while (lo < hi) {
    const mid = Math.ceil((lo + hi) / 2);
    if (fits(`${chars.slice(0, mid).join('')}…`)) lo = mid; else hi = mid - 1;
  }
  return lo > 0 ? `${chars.slice(0, lo).join('')}…` : '';
}

/** Dezelfde melding, zo nodig met kortere tekst zodat hij in een bericht past: eerst `body`, dan `title`. */
export function fitPayload<T extends object>(payload: T): T {
  let out = payload;
  for (const field of ['body', 'title'] as const) {
    const text = (out as Record<string, unknown>)[field];
    if (jsonSize(out) <= MAX_JSON_BYTES) return out;
    if (typeof text === 'string') out = { ...out, [field]: shorten(text, (s) => jsonSize({ ...out, [field]: s }) <= MAX_JSON_BYTES) };
  }
  return out;
}

/** De melding als tekst voor het data-veld `enc`: elke keer een nieuw sleutelpaar en een nieuw salt. Gooit als het niet kan. */
export async function seal(keys: SealKeys, payload: object): Promise<string> {
  const sender = (await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits'])) as CryptoKeyPair;
  const salt = crypto.getRandomValues(new Uint8Array(16));
  return toB64url(await sealWith(keys, pad(utf8(JSON.stringify(fitPayload(payload)))), sender, salt));
}
