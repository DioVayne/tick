// Q-88: Instellingen › Tick bijwerken. De nieuwste Android-app (GET /api/app/latest) en welke route de app neemt.
import { afterEach, describe, expect, it, vi } from 'vitest';
import { APK_URL, codeFromGradle, fetchLatest, tagFromLocation } from '../src/appupdate';
import { OFFICIAL_PACKAGE, PLAY_PACKAGE, appUpdatePlan, playIntent } from '../public/applink.js';
import { call, json } from './helpers';

const GRADLE = "android {\n    defaultConfig {\n        versionCode 50\n        versionName '1.15.22'\n    }\n}\n";

/** GitHub nagebootst: nooit echt het netwerk op. */
function fakeGitHub({ tag = 'android-v1.15.22', gradle = GRADLE, down = false } = {}) {
  return vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
    if (down) throw new TypeError('network');
    if (url === 'https://github.com/DioVayne/tick/releases/latest') {
      return new Response(null, { status: 302, headers: { location: `https://github.com/DioVayne/tick/releases/tag/${tag}` } });
    }
    if (url === `https://raw.githubusercontent.com/DioVayne/tick/${tag}/android/app/build.gradle`) return new Response(gradle);
    return new Response('not found', { status: 404 });
  });
}
afterEach(() => vi.restoreAllMocks());

describe('nieuwste Android-app', () => {
  it('leest de tag uit de redirect en de versionCode uit build.gradle', () => {
    expect(tagFromLocation('https://github.com/DioVayne/tick/releases/tag/android-v1.15.22')).toBe('android-v1.15.22');
    expect(tagFromLocation('https://github.com/DioVayne/tick/releases/tag/v0.2.2')).toBeNull();
    expect(tagFromLocation(null)).toBeNull();
    expect(codeFromGradle(GRADLE)).toBe(50);
    expect(codeFromGradle('versionName 1')).toBeNull();
  });

  it('vraagt GitHub om versie, versionCode en downloadlink', async () => {
    const f = fakeGitHub();
    expect(await fetchLatest()).toEqual({ version: '1.15.22', code: 50, url: APK_URL, page: 'https://github.com/DioVayne/tick/releases/tag/android-v1.15.22' });
    expect(f).toHaveBeenCalledTimes(2);
  });

  it('geeft bij een storing geen versie', async () => {
    fakeGitHub({ down: true });
    expect((await fetchLatest()).code).toBeNull();
    vi.restoreAllMocks();
    fakeGitHub({ gradle: 'kapot' });
    expect(await fetchLatest()).toMatchObject({ version: '1.15.22', code: null });
  });

  it('GET /api/app/latest alleen ingelogd, en GitHub hooguit eens per zes uur', async () => {
    expect((await call('/api/app/latest', { auth: null })).status).not.toBe(200);
    const f = fakeGitHub();
    const first = await call('/api/app/latest');
    expect(first.status).toBe(200);
    expect(await json(first)).toMatchObject({ version: '1.15.22', code: 50 });
    const calls = f.mock.calls.length;
    expect(await json(await call('/api/app/latest'))).toMatchObject({ code: 50 });
    expect(f.mock.calls.length).toBe(calls); // uit de cache
  });
});

describe('welke route de app neemt', () => {
  const base = { inApp: true, appVersion: 50, pkg: null, playStoreUrl: null };
  it('buiten de app niets', () => expect(appUpdatePlan({ ...base, inApp: false })).toBe('none'));
  it('de Play-app via Google Play, ook zonder bekend package op een Tick met PLAY_STORE_URL', () => {
    expect(appUpdatePlan({ ...base, pkg: PLAY_PACKAGE })).toBe('play');
    expect(appUpdatePlan({ ...base, playStoreUrl: 'https://play.google.com/store/apps/details?id=nl.ticktodo.app' })).toBe('play');
  });
  it('de officiële app via GitHub; zonder versienummer een uitleg', () => {
    expect(appUpdatePlan({ ...base, pkg: OFFICIAL_PACKAGE })).toBe('github');
    expect(appUpdatePlan(base)).toBe('github');
    expect(appUpdatePlan({ ...base, pkg: OFFICIAL_PACKAGE, appVersion: 0 })).toBe('old');
  });
  it('een eigen build: niets te vergelijken', () => expect(appUpdatePlan({ ...base, pkg: 'com.example.tick' })).toBe('own'));
  it('opent de Play Store, met de webpagina als vangnet', () => {
    expect(playIntent()).toBe('intent://details?id=nl.ticktodo.app#Intent;scheme=market;package=com.android.vending;'
      + 'S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore%2Fapps%2Fdetails%3Fid%3Dnl.ticktodo.app;end');
  });
});
