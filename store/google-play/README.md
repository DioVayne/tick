# Google Play: what a change needs

Tick is in Google Play as `nl.ticktodo.app` (the native app in `android/tick`, built with `-PtickSwitch=on -PtickPreset=play`, see SETUP.md). After every change, decide which of these four applies and say it in one line:

| Change | Play line |
|---|---|
| Only the server, the PWA (`public/`), the website (`site/`) or docs | **Play: no release needed**, but the app does not change by it. Only the pages of Settings that come from the server (such as name, email and password, import and backup, keys) follow right away. Texts from `public/i18n.js` and rules from `public/*.js` are built into the app: does the change have to be in the app too, then it is a new build. |
| Only the store listing changes (texts, screenshots, website or privacy URL) | **Play: only Play Console** (say what to fill in). |
| Anything in `android/` | **Play: new build + upload.** Raise `versionCode` (and `versionName`) in `android/tick/build.gradle`. |
| `android/` changes **and** one of the triggers below | **Play: build + Play Console.** Give the owner the exact steps. |

## Triggers that need Play Console work

Check `git diff` for the manifests in `android/tick/src/` (`main`, `play`, `push`, `switch`) and for new kinds of data. A library can add a permission too: the merged manifest of the Play build has them all.

| Trigger | What to do in Play Console |
|---|---|
| A new `<uses-permission>` | **App content** › check if it's a sensitive permission. Normal ones (internet, network state, boot) need nothing. |
| `ACCESS_BACKGROUND_LOCATION` added or its use changed | **App content › Location permissions**: describe the feature (place reminders) and upload a short video showing it. |
| `SCHEDULE_EXACT_ALARM` | No declaration: the user allows it (*Alarms & reminders*). Never `USE_EXACT_ALARM`: Play only allows that for alarm clocks and calendars. |
| Firebase (the push address of an installation) | **Data safety**: **Device or other IDs**, collected, not shared, required, purpose app functionality. |
| `ACTIVITY_RECOGNITION` | Not in the Play build, keep it so. Otherwise **Data safety**: physical activity is used on the device only, not collected. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Not in the Play build, keep it so. Otherwise it must be justified by the reminders feature; Google can ask about it in review. |
| A foreground service or `foregroundServiceType` | **App content › Foreground service permissions**: declare the type and add a video. |
| New data sent to the server (a new kind: e.g. contacts, photos, health, precise location) | **Data safety** form: update what is collected, why, and whether it's shared. Also update `docs/privacy.md` and the privacy page. |
| New account features (sign-in, deleting data) | **Data safety › Data deletion**: the delete-account link must still work (`/delete-account`). |
| Ads, payments or subscriptions | **Monetisation** settings and the store listing; payments need Play Billing. |
| Target SDK raised (`targetSdk`) | Check Google's behaviour changes for that Android version; new permissions may need a runtime prompt. |

## Store listing

- Texts: [listing.md](listing.md). They are for 2.0.0: put them in Play Console together with that release, not before.
- Screenshots: `store/google-play/nl/` and `en/` (made with `docs/screenshots/src/`). Replace them when the main screens change visibly.
- Website and privacy URL: https://ticktodo.nl and https://app.ticktodo.nl/privacy.
- When the app goes live in Play: put the Play link on the website (`site/public`, Android button, NL and EN).
