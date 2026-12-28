# The switch-over to the native app: Google Play and website

What has to happen around version 2.0.0, the native app (`android/tick`) that replaces the current one (`android/app`) as an ordinary update. Nothing here has been done yet. Google's pages were read on 2026-12-28; the links are at the bottom. Menu names in Play Console can differ a little. Answers marked *check* depend on what is filled in there now, which this file cannot see.

## Before anything is uploaded

These block the switch-over, or cost people something. The first four come before the first upload.

| # | What | Why | Who |
|---|---|---|---|
| 1 | **The Play app must accept another address.** `LoginScreen` hides **Other address** when the build has a start address (`fixedBase`), and the Play build has one: app.ticktodo.nl. | The current Play app can point to any Tick (*Phone settings › Change address*), and the store text promises it. Somebody who uses the Play app with their own Tick stays logged in after the update, but every new login, also "Log in again" for a page in Settings, only offers app.ticktodo.nl. | App change (advice), or the owner drops the promise (see [Store listing](#5-store-listing)) |
| 2 | **Firebase works on both Ticks.** Steps: `docs/superpowers/specs/2026-12-28-firebase-stappen.md`. | Without it the phone no longer gets the overdue round, Home Assistant triggers, calendar clashes and everything about sharing. Today those come through Chrome. | Owner, then Manager |
| 3 | **The privacy page is right** (see [Privacy page](#3-privacy-page)). | It says the push service cannot read notifications. That is not true for Firebase. The page must be live before the new Data safety answers are sent in. | Owner approves, Manager deploys |
| 4 | **The Chrome subscription of the old app is removed** for people who update (plan, section 4 point 5). No code for it was found in `src/`. | Otherwise reminders come twice: from the app and from Chrome. | Manager checks |
| 5 | **"Alarms & reminders" after the update.** Android 14 and newer does not grant it by itself, and the walk *Set up this phone* only comes after a new login, not after an update. | Reminders can then come some minutes late until the person finds the setting. Advice: start the walk once after the update as well. | App change (advice) |
| 6 | **The build steps point to the new app.** `.github/workflows/android-release.yml`, `SETUP.md` (step 10 and the two maintainer parts) and `README.md` in this folder still name `android/app`, Chrome and *Change address*. | A tag would build the old app. | Manager |

## What changes in the app

From the merged manifests of both Play builds, 2026-12-28 (current 1.15.27, version code 55; new 2.0.0-m6g, 1011).

| | Current app | New app | Meaning for Play |
|---|---|---|---|
| Package | `nl.ticktodo.app` | the same (now still `.next`) | Same app, same upload key |
| Lowest Android | 12 (`minSdk` 31) | 12 (31) | **No device drops out** |
| Target | 36 | 36 | Meets the rule for updates (36 since 2026-08-31) |
| Location: fine, coarse, background | yes | yes | Declaration stays, new video (step 2) |
| `READ_CALENDAR`, `POST_NOTIFICATIONS`, `INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED` | yes | yes | Nothing |
| `SCHEDULE_EXACT_ALARM` | no | **new** | No declaration: the user grants it. Never use `USE_EXACT_ALARM`, that is for alarm and calendar apps only |
| `WAKE_LOCK`, `com.google.android.c2dm.permission.RECEIVE` | no | **new** (Firebase) | No declaration |
| Foreground service, full-screen intent | none | none | No declaration |
| `ACTIVITY_RECOGNITION`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `RECORD_AUDIO` | not in the Play build | not in the Play build | Keep it so |
| Push address through Firebase | no | **new** | Data safety (step 1) |
| Crash details | none | stay on the phone until the user copies them | Nothing |
| Location | position stays on the phone; saved places go to Tick | the same | Nothing |

People on Android 11 or older can't install the current app either, so nobody loses it. They use Tick in the browser.

## Steps in Play Console

Do steps 1, 2, 4 and 5 first and leave them under **Publishing overview**, so that they go to review together with the build of step 6.

### 1. Data safety
**Monitor and improve › Policy and programs › App content › Data safety › Manage**

1. Go to **Data types** and tick **Device or other IDs**. Why: Google names the Firebase installation ID as an example of it, and Tick keeps it to send notifications.
2. Answer for **Device or other IDs**:

   | Question | Answer |
   |---|---|
   | Collected or shared | **Collected**. Not shared: Google delivers it for Tick, as a service provider |
   | Processed ephemerally | **No** |
   | Required or optional | **Required** |
   | Purpose | **App functionality**, nothing else |
3. Leave **Crash logs** and **Diagnostics** off: nothing about crashes leaves the phone by itself.
4. Leave **Calendar events** and the answers about tasks, name and email address as they are. *Check* that they are still there.
5. *Check* the answers about location, but don't change them for this update: the new app sends what the current one sends.
6. Security: **encrypted in transit: yes**, and the link to delete an account stays `https://app.ticktodo.nl/delete-account`.

### 2. Location permissions
**App content › Sensitive app permissions › Location permissions**

1. Keep one feature: **reminders at a place**. Text:
   > Tick reminds the user of a task when they arrive at or leave a place they saved, such as a supermarket. This has to work when the app is closed, because the reminder is needed at the moment the user gets there. The location is only used on the phone and is not sent to our server.
2. Replace the video. The current one shows screens that no longer exist. At most 30 seconds, on YouTube, unlisted:
   1. open a task and set a place;
   2. the app's own explanation *Allow location all the time*, and then Android's question;
   3. close the app;
   4. the notification when arriving.
3. Nothing more is needed for the explanation in the app: it says that location is used "also when the app is closed or not in use", before Android asks.

### 3. Privacy page
Not in Play Console, but Google compares it with the form. The text is in `public/i18n.js`; proposal, not changed yet:

| Key | Proposal EN | Proposal NL |
|---|---|---|
| `priv.what_push` | For notifications: the address that your browser or phone gives Tick to deliver them. For the Android app this is an ID from Firebase, Google's notification service, for that installation of the app. | Voor meldingen: het adres dat je browser of telefoon aan Tick geeft om ze te bezorgen. Bij de Android-app is dat een nummer van Firebase, de meldingendienst van Google, voor die installatie van de app. |
| `priv.others_push` | Notifications are delivered by the push service of your browser or phone (for example Google, Apple or Mozilla). Messages to a browser are encrypted, so that service cannot read them. Messages to the Android app go through Google (Firebase Cloud Messaging) over a secure connection; Google could technically read them. Reminders your phone rings itself do not go through it. | Meldingen worden bezorgd door de pushdienst van je browser of telefoon (bijvoorbeeld Google, Apple of Mozilla). Berichten naar een browser zijn versleuteld, dus die dienst kan ze niet lezen. Berichten naar de Android-app gaan via Google (Firebase Cloud Messaging) over een beveiligde verbinding; Google kan ze technisch lezen. |

The last English sentence is only true if the server stops sending reminders the phone rings itself: today it sends those through Firebase as well. **Leave it out** unless that changes. A stricter way for later: send only the ID of the task through Firebase and let the app fetch the text.

### 4. Other declarations

| Page under **App content** | What to do |
|---|---|
| **Sign-in details** (App access) | Renew. The login screen is new. *Check* that the test account still works, always and from every country, and has no code by email. Instructions in English: *Open the app. Enter the email address and password below and tap Sign in. Skip the steps under "Set up this phone", or allow them to test reminders.* Put the login itself only in Play Console. |
| **Content ratings** | No new questionnaire. It is only needed when an update changes the answers, and sharing, reporting and the kind of content stay the same. |
| **Target audience**, **Ads**, **Health**, **Government**, **Financial features** | No change. No ads, no health features. |
| **Foreground service**, **Full-screen intent**, **Exact alarm** | Not needed. Does Play ask about exact alarms after the upload? Then a wrong permission is in the build: stop and look. |

### 5. Store listing
**Grow users › Store presence › Main store listing**, Dutch and English. The texts are in [listing.md](listing.md); change them there too.

1. The line about your own address:

   | | Now | If the Play app gets **Other address** (advice) | If it does not |
   |---|---|---|---|
   | NL | Koppel deze app aan jouw adres via Telefooninstellingen | Vul bij het inloggen je eigen adres in | Remove, and add: Voor je eigen Tick is er een aparte app op GitHub |
   | EN | Point this app to your address in Phone settings | Enter your own address when you log in | Remove, and add: For your own Tick there is a separate app on GitHub |

   Without the change, the second paragraph ("koppel de app daaraan" / "point the app to it") must go as well.
2. Add under *Herinnerd op tijd* / *Reminded on time*: **Je telefoon geeft de herinnering zelf, ook zonder internet** / **Your phone rings the reminder itself, also without internet**.
3. Everything else in the text still holds.
4. Renew the seven screenshots in both languages (`nl/` and `en/`). They show the web app inside the current app:

   | File | New screen |
   |---|---|
   | `screenshot-1-home.png` | Today, with the bar at the bottom |
   | `screenshot-2-groceries.png` | The task with the shopping list |
   | `screenshot-3-location.png` | Choosing a place, with the map |
   | `screenshot-4-shared.png` | A shared list |
   | `screenshot-5-calendar.png` | Calendar |
   | `screenshot-6-manager.png` | Tidy up |
   | `screenshot-7-driving.png` | Driving mode |

   Rules: 2 to 8 screenshots, PNG without transparency or JPEG, at least 1080 pixels wide, and the long side at most 2.3 times the short side. Use invented people (Sam, Alex, Sanne).
5. Renew `feature-graphic.png` (1024 by 500) in both languages too: it shows two phones with screens of the web app.

### 6. The build: open test first
**Test and release › Testing › Open testing**

1. Build with the upload key, version 2.0.0, and a version code higher than every code used before (Tick Next uses 1011 and up).
2. **Create new release**, upload the bundle, paste the release notes below.
3. Read the warnings, also the list of supported devices: it must be as long as for the current version.
4. Start with a **staged rollout of 20%**. That is possible in the open test, and only for updates.
5. After two or three days without trouble: 50%, then 100%. Trouble? **Manage rollout › Halt rollout** stops new people from getting it.
6. Whoever has 2.0.0 cannot go back: Android does not install an older version over a newer one. A repair is always a higher version.
7. Production only after the open test, and only on the owner's word.

Try on at least one phone that had the current Play app: still logged in, widget still there with its settings, a reminder once and not twice, a place notification, and *Log in again* in Settings.

**Release notes** (at most 500 characters each):

```
<nl-NL>
Tick is nu een echte Android-app, zonder Chrome.
• Je telefoon geeft je herinneringen zelf, ook zonder internet
• Instellingen in duidelijke groepen, met een zoekveld
• Je blijft ingelogd en je widgets blijven staan
Doe dit één keer: Instellingen › Geavanceerd › Wat de telefoon moet toestaan › Wekkers en herinneringen. Dan komen herinneringen op de minuut. Vraagt een pagina om opnieuw in te loggen? Dat hoeft maar één keer.
</nl-NL>
<en-US>
Tick is now a real Android app, without Chrome.
• Your phone rings your reminders itself, also without internet
• Settings in clear groups, with a search field
• You stay logged in and your widgets stay
Do this once: Settings › Advanced › What the phone must allow › Alarms & reminders. Then reminders come on the minute. Does a page ask you to log in again? That is only needed once.
</en-US>
```

### 7. Outside Google Play
The app on GitHub (`nl.detussenpartij.tick`) is not in Play. Google now asks that apps outside Play are registered by a verified developer. It applies in Brazil, Indonesia, Singapore and Thailand since 2026-09-30, for apps from the big app stores; in 2027 it follows worldwide for all apps. An app that is not registered can then only be installed with extra steps.

1. Open the **Home** page of Play Console and look for the message about package names or developer verification.
2. Register `nl.detussenpartij.tick` there. A developer with a Play account does this in Play Console, not in the separate Android Developer Console. Google asks for an APK signed with the app's own key as proof; the Manager makes it.

This does not block the switch-over. Advice: do it before 2027.

### Later
- **From 2027-01-27**, an app that targets Android 17 (API 37) needs a declaration or the location button for precise location. Tick targets 36; this comes with the next raise of the target.
- On the same day, watching places is no longer a valid reason for a foreground service. Tick uses Android's own geofences and has no such service: no effect.
- **From 2027-02-15** there are limits for memory use and rules for optimised code. The new app is built with R8.

## Website

Proposals only: the owner edits these texts live. Write the live edits back first (`site/cms-sync.mjs`, see CLAUDE.md). Lines are those of 2026-12-28; NL is `site/public/index.html`, EN is `site/public/en/index.html`. Change them when 2.0.0 is available to everybody in the open test.

### Texts

| Where | Line NL / EN | Now | Proposal NL | Proposal EN |
|---|---|---|---|---|
| Story Reminders | 382 / 386 | Up to a minute late, because Tick checks once a minute | In de Android-app geeft je telefoon de herinnering zelf, ook zonder internet. In de browser en op een iPhone kan een melding tot een minuut later komen. | In the Android app your phone rings the reminder itself, also without internet. In the browser and on an iPhone a notification can be up to a minute late. |
| Story Offline | 477 / 481 | What needs a connection: sharing, the trash, attachments and the map | Add: Herinneringen in de Android-app gaan ook zonder verbinding af. | Add: Reminders in the Android app also ring without a connection. |
| Story Linking your calendar | 566 / 570 | Open *Tick on this phone › Calendars on this phone* | Open **Instellingen › Agenda en tijd › Agenda's van deze telefoon** | Open **Settings › Calendar and time › Calendars on this phone** |
| Story More than one place | 587 / 591 | From version 1.13.0 | De melding komt in de Android-app. (rest stays) | The notification comes in the Android app. (rest stays) |
| Story Time, place and trigger | 688 / 692 | Version 1.15.7, trigger from 1.15.8 | …daarvoor heb je de Android-app nodig. (without version numbers) | …for that you need the Android app. (without version numbers) |
| Story On time on the road | 708 / 712 | Under *Tick on this phone* | Zet in de Android-app onder **Instellingen › Meldingen en plekken** *Op tijd melden onderweg* aan. | In the Android app, under **Settings › Notifications and places**, turn on *On time on the road*. |
| The Android app | 760 / 764 | The same Tick as on app.ticktodo.nl, plus place reminders, the widget and quick add | Je hebt dezelfde taken als op **app.ticktodo.nl**, plus meldingen op een plek, herinneringen die ook zonder internet afgaan, de widget en snel toevoegen. Werkt op Android 12 en nieuwer. | You have the same tasks as on **app.ticktodo.nl**, plus reminders at a place, reminders that also ring without internet, the widget and quick add. Works on Android 12 and newer. |
| Privacy: what is kept | 830 / 834 | The address your browser or phone gives | Add: Bij de Android-app is dat een nummer van Google (Firebase). | Add: For the Android app that is an ID from Google (Firebase). |
| Privacy: services | 844 / 848 | Notifications go through the push service of your browser or phone, encrypted | Meldingen gaan via de pushdienst van je browser of telefoon. Naar een browser zijn ze versleuteld; naar de Android-app gaan ze via Google, dat ze technisch kan lezen. | Notifications go through the push service of your browser or phone. To a browser they are encrypted; to the Android app they go through Google, which could technically read them. |

**Must change:** the last row (it becomes untrue) and the four rows with old names or version numbers. The others are improvements.

### Table "Wat werkt waar" / "What works where"
- Line 741 / 745, reminders at a time, column Android app: **ja: ook zonder internet** / **yes: also without internet**.
- Line 742 / 746, date from your text: stays "partly"; quick add still does not read a date.
- The other rows stay.

### FAQ
- `faq-10`, "Is there an Android app?" (912 / 916): add **Hij werkt op Android 12 en nieuwer.** / **It works on Android 12 and newer.**
- New entry, "Do I need Chrome for the Android app?":
  - NL: **Heb ik Chrome nodig voor de Android-app?** Nee, niet meer. Sinds versie 2 werkt de app zelfstandig. Staan meldingen in Chrome op dezelfde telefoon ook aan, zet ze daar dan uit, anders krijg je ze dubbel.
  - EN: **Do I need Chrome for the Android app?** Not any more. Since version 2 the app works by itself. If notifications are also on in Chrome on the same phone, turn them off there, or you get them twice.
- Answers with a path through Settings (`faq-14`, `faq-23` and the one about exporting) describe the browser. In the app the path is **Account en apparaten › Importen en reservekopie** and **› Naam, e-mail en wachtwoord**. Advice: add "in de browser" / "in the browser" where only one path is named.

### Your own server
Lines 967 and further (NL), 971 and further (EN), "Je eigen server": no change if the Play app gets **Other address**. If it does not, add that your own Tick needs the app from GitHub.

### Screenshots
All pictures in `site/public/img/app/` show the web app. That stays right for the browser and the iPhone. These stories are about Android or a phone and should show the new app (`nl-` and `en-`):

| Must | Why |
|---|---|
| `location` (lines 220 and 419), `places` (583) | Choosing a place looks different, and place reminders are Android only |
| `share-in` (604) | Sharing to Tick on Android opens quick add, not the card shown |

| Should, if they look clearly different | |
|---|---|
| `driving` (221, 593), `remind` (377), `today` (399), `offline` (473), `calendar` (483), `bar` (498), `pick-calendar` (559, 573) | Shown as "on a phone" |

`img/widget-nl.svg` and `onderweg-nl.svg` are drawings and stay right. Pictures of Settings (`set-data`, `set-language`, `set-account`, `set-advanced`) stay as they are: they show the browser. Update the `alt` with every new picture, in both pages.

## What's new

Proposal for `public/news.js`, for the day 2.0.0 is available. At most four sentences per version; not added yet. The first one must be there, the others are optional.

| Key (with the date of the day) | EN | NL |
|---|---|---|
| `android` | Android app 2.0: a real Android app that works without Chrome. | Android-app 2.0: een echte Android-app, die werkt zonder Chrome. |
| `android_reminders` | In the Android app your phone rings your reminders itself, also without internet. Allow "Alarms & reminders" for it. | In de Android-app geeft je telefoon je herinneringen zelf, ook zonder internet. Sta daarvoor "Wekkers en herinneringen" toe. |
| `android_settings` | Settings in the Android app are in groups, with a search field. | De instellingen in de Android-app staan in groepen, met een zoekveld. |

## Google's pages used (read 2026-12-28)
- Data safety: <https://support.google.com/googleplay/android-developer/answer/10787469>; what Firebase collects: <https://firebase.google.com/docs/android/play-data-disclosure>
- Location in the background: <https://support.google.com/googleplay/android-developer/answer/9799150>
- Exact alarms and full-screen intents: <https://support.google.com/googleplay/android-developer/answer/16558241>; not granted by default: <https://developer.android.com/about/versions/14/changes/schedule-exact-alarms>
- Target version: <https://support.google.com/googleplay/android-developer/answer/11926878>
- App content: <https://support.google.com/googleplay/android-developer/answer/9859455>; sign-in details: <https://support.google.com/googleplay/android-developer/answer/15748846>; content rating: <https://support.google.com/googleplay/android-developer/answer/9859655>
- Open testing: <https://support.google.com/googleplay/android-developer/answer/9845334>; staged rollout: <https://support.google.com/googleplay/android-developer/answer/6346149>
- Screenshots: <https://support.google.com/googleplay/android-developer/answer/9866151>
- Registering apps outside Play: <https://developer.android.com/developer-verification/guides>, <https://developer.android.com/developer-verification/guides/google-play-console>
- Changes with a date: <https://developer.android.com/distribute/play-policies>
