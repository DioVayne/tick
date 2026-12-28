import { env } from 'cloudflare:workers';

/**
 * De telefoon in de FCM-tests: een eigen sleutelpaar, en ontcijferen zoals de app het doet. Los van src/fcmseal.ts
 * geschreven (RFC 8291 en RFC 8188 van de kant van de ontvanger), zodat een fout in de server niet twee keer voorkomt.
 */
export const b64url = (bytes: ArrayBuffer | Uint8Array) =>
  btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
export const unb64url = (s: string) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));

export type Phone = { p256dh: string; auth: string; privateKey: CryptoKey };

export async function newPhone(): Promise<Phone> {
  const pair = (await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits'])) as CryptoKeyPair;
  return {
    p256dh: b64url((await crypto.subtle.exportKey('raw', pair.publicKey)) as ArrayBuffer),
    auth: b64url(crypto.getRandomValues(new Uint8Array(16))), privateKey: pair.privateKey,
  };
}

/** Een sleutelpaar uit de losse getallen van een voorbeeld (publiek punt en privégetal, base64url). */
export async function pairOf(pub: string, priv: string): Promise<CryptoKeyPair> {
  const raw = unb64url(pub);
  const jwk = { kty: 'EC', crv: 'P-256', x: b64url(raw.slice(1, 33)), y: b64url(raw.slice(33)), ext: true };
  const alg = { name: 'ECDH', namedCurve: 'P-256' };
  return {
    publicKey: await crypto.subtle.importKey('jwk', jwk, alg, true, []),
    privateKey: await crypto.subtle.importKey('jwk', { ...jwk, d: priv }, alg, true, ['deriveBits']),
  };
}

const bytes = (s: string) => new TextEncoder().encode(s);
const cat = (...parts: Uint8Array[]) => new Uint8Array(parts.flatMap((p) => [...p]));
async function hmac(key: Uint8Array, data: Uint8Array): Promise<Uint8Array> {
  const k = await crypto.subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return new Uint8Array(await crypto.subtle.sign('HMAC', k, data));
}
/** HKDF in de losse HMAC-stappen waarmee RFC 8291 §3.4 het opschrijft (één blok is genoeg). */
const derive = async (salt: Uint8Array, ikm: Uint8Array, info: Uint8Array, length: number) =>
  (await hmac(await hmac(salt, ikm), cat(info, new Uint8Array([1])))).slice(0, length);

/** Opent het veld `enc`; geeft de tekst en de lengte met opvulling. Gooit als het bericht niet voor deze telefoon is. */
export async function open(phone: Phone, enc: string): Promise<{ text: string; padded: number; salt: string; sender: string }> {
  const body = unb64url(enc);
  const salt = body.slice(0, 16);
  const rs = new DataView(body.buffer).getUint32(16);
  if (rs !== 4096 || body[20] !== 65) throw new Error('kop');
  const sender = body.slice(21, 86);
  const cipher = body.slice(86);
  if (cipher.length > rs) throw new Error('meer dan één record');
  const senderKey = await crypto.subtle.importKey('raw', sender, { name: 'ECDH', namedCurve: 'P-256' }, true, []);
  const secret = new Uint8Array(await crypto.subtle.deriveBits({ name: 'ECDH', public: senderKey } as any, phone.privateKey, 256));
  const ikm = await derive(unb64url(phone.auth), secret, cat(bytes('WebPush: info\0'), unb64url(phone.p256dh), sender), 32);
  const cek = await derive(salt, ikm, bytes('Content-Encoding: aes128gcm\0'), 16);
  const iv = await derive(salt, ikm, bytes('Content-Encoding: nonce\0'), 12);
  const plain = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv }, await crypto.subtle.importKey('raw', cek, 'AES-GCM', false, ['decrypt']), cipher));
  let end = plain.length - 1;
  while (end >= 0 && plain[end] === 0) end--;
  if (plain[end] !== 2) throw new Error('scheidingsteken');
  return { text: new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(plain.slice(0, end)), padded: plain.length, salt: b64url(salt), sender: b64url(sender) };
}

/** Zet een gemeld adres in de database; zonder telefoon een rij van voor migratie 0047 (geen sleutel). */
export const registerPhone = (userId: string, token: string, phone: Phone | null, o: { app?: string; locale?: string | null; at?: string; kind?: 'fid' | 'token' } = {}) =>
  env.DB.prepare('INSERT INTO fcm_tokens (token, user_id, key_id, app, locale, created_at, kind, p256dh, auth) VALUES (?, ?, NULL, ?, ?, ?, ?, ?, ?)')
    .bind(token, userId, o.app ?? 'com.example.tick.next', o.locale === undefined ? 'nl' : o.locale, o.at ?? new Date().toISOString(), o.kind ?? 'token', phone?.p256dh ?? null, phone?.auth ?? null).run();
