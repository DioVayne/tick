// Q-88: welke versie van de officiële Android-app (GitHub Releases) is de nieuwste? Voor Instellingen › Tick bijwerken
// in de app, die zijn eigen versionCode meegeeft (?appv=). De tag zegt alleen de versionName (android-v1.15.22); de
// versionCode staat in build.gradle bij die tag: vanaf 2.0.0 (Q-124, de native app) in android/tick, daarvoor in
// android/app. Zo werkt het ook voor alle oude releases, zonder iets aan de release-workflow te veranderen.
// Geen GitHub-API (60 verzoeken per uur per IP): de redirect van /releases/latest
// en het ruwe bestand. De Worker onthoudt het antwoord ZES_UUR in de Cache API, zodat GitHub zelden iets merkt.
import { Hono } from 'hono';
import type { AppEnv } from './index';

const REPO = 'DioVayne/tick';
const LATEST = `https://github.com/${REPO}/releases/latest`;
/**
 * Waar de versionCode van een tag staat, in volgorde van proberen. Vanaf 2 eerst de native app; bestaat die map bij de
 * tag niet, dan is het een terugkeerversie: de oude app met een hoger nummer (docs/switch-over.md, "The way back").
 */
export const gradlesFor = (tag: string): string[] =>
  (Number(/^android-v(\d+)/.exec(tag)?.[1]) >= 2 ? ['tick', 'app'] : ['app'])
    .map((dir) => `https://raw.githubusercontent.com/${REPO}/${tag}/android/${dir}/build.gradle`);
/** De downloadlink die altijd de nieuwste APK is (zie .github/workflows/android-release.yml). */
export const APK_URL = `https://github.com/${REPO}/releases/latest/download/Tick.apk`;
const CACHE_KEY = 'https://tick.internal/app-latest/v1';
const TTL_S = 6 * 3600;
const FAIL_TTL_S = 15 * 60; // mislukt: niet bij elke klik GitHub opnieuw vragen
const TIMEOUT_MS = 5000;

export type AppLatest = { version: string | null; code: number | null; url: string; page: string | null };

/** De tag uit de Location van /releases/latest (…/releases/tag/android-v1.15.22), of null. */
export const tagFromLocation = (loc: string | null): string | null =>
  /\/releases\/tag\/(android-v\d+(?:\.\d+){1,3})$/.exec(loc ?? '')?.[1] ?? null;

/** De versionCode uit build.gradle, of null. */
export const codeFromGradle = (text: string): number | null => {
  const m = /^\s*versionCode\s+(\d{1,6})\s*$/m.exec(text);
  return m ? Number(m[1]) : null;
};

const get = (url: string, init: RequestInit = {}) =>
  fetch(url, { ...init, headers: { 'user-agent': 'tick-update-check' }, signal: AbortSignal.timeout(TIMEOUT_MS) });

/** Vraagt GitHub; bij elke fout een antwoord zonder versie (de app zegt dan: nu niet na te gaan). */
export async function fetchLatest(): Promise<AppLatest> {
  const none: AppLatest = { version: null, code: null, url: APK_URL, page: null };
  try {
    const res = await get(LATEST, { redirect: 'manual' });
    const tag = tagFromLocation(res.headers.get('location'));
    if (!tag) return none;
    const page = `https://github.com/${REPO}/releases/tag/${tag}`;
    let code: number | null = null;
    for (const url of gradlesFor(tag)) {
      const gradle = await get(url);
      if (gradle.ok) code = codeFromGradle(await gradle.text());
      if (gradle.status !== 404) break; // alleen als het bestand er niet is het volgende; bij een storing geen gok
    }
    return { version: tag.slice('android-v'.length), code, url: APK_URL, page };
  } catch {
    return none;
  }
}

export const appUpdateApi = new Hono<AppEnv>();

appUpdateApi.get('/latest', async (c) => {
  const cache = (globalThis as { caches?: { default?: Cache } }).caches?.default;
  const hit = await cache?.match(CACHE_KEY).catch(() => undefined);
  if (hit) return c.json(await hit.json());
  const latest = await fetchLatest();
  const ttl = latest.code ? TTL_S : FAIL_TTL_S;
  const put = cache?.put(CACHE_KEY, new Response(JSON.stringify(latest), {
    headers: { 'content-type': 'application/json', 'cache-control': `max-age=${ttl}` },
  })).catch(() => {});
  if (put) try { c.executionCtx.waitUntil(put); } catch { /* geen executionCtx */ }
  return c.json(latest);
});
