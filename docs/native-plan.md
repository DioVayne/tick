# Tick as a native Android app: plan (Q-95)

Status: **approved by the owner on 2026-12-24; milestone 1 is being built** (answers under "Status" in section 5).

This is a working document for the people building Tick, not a page of the user guide.

## 1. Where we are today

The Android app (`android/`, 76 Java files, about 12,000 lines, 347 unit tests, version 1.15.23 / versionCode 51) is two things in one package:

| Part | How it is made today |
|---|---|
| The whole main app: lists, Today, composer, detail panel, calendar, settings, sharing, everything in `public/` | **Web.** A Trusted Web Activity: Chrome shows the PWA full screen. Login (session cookie) and the offline copy (IndexedDB) live in Chrome, not in the app. |
| Time reminders | **Web push shown by Chrome**, handed to the app through `TickDelegationService`. |
| Widget, Quick add + share to Tick, agenda picker, place alerts (geofences, log, safety net), driving/cycling, phone calendars, voice add, placecheck, battery help, update check, "Tick on this phone", pairing | **Native** (Java, views built in code). They use an API key from pairing and their own small cache and outbox in SharedPreferences. |

The slow start, the jumping pages and the "notifications via Chrome" all come from the first two rows. The third row is already native and well tested.

Facts that shape the plan:

- The server has **no "only what changed" sync**: every client fetches full snapshots (`GET /api/tasks`, `/api/lists`, …). Writes are already safe to replay (client ids, `x-tick-op`, newest change wins per field group).
- The server has **no FCM**; reminders are sent as web push by a cron job every minute.
- An API key (what the app holds) is refused on session-only routes such as `/api/settings`, account, devices, calendar feeds.
- About 3,100 lines of client logic are pure and covered by tests (`repeat.js`, `quickdate.js`, `today.js`, `markdown.js`, `lapse.js`, …). `store.js` (outbox and sync rules) is specified by its tests.
- `public/i18n.js` holds 1,867 text keys per language.
- Two builds exist: the own-Tick/GitHub build (`nl.detussenpartij.tick`, any address) and the Play build (`-PtickPreset=play`, `nl.ticktodo.app`, fixed on app.ticktodo.nl, without activity recognition, battery exemption request and microphone).

## 2. Architecture

**Language and UI:** Kotlin and Jetpack Compose (Material 3 as a base, Tick's own colours and shapes). Existing, proven Java classes stay Java where they are reused; Kotlin and Java mix in one build.

**One source of truth on the phone.** Every screen, the widget, Quick add, notifications and place alerts read the same local database and write through the same outbox. The screen never waits for the network.

```
 Compose screens   widget   Quick add   notifications   geofences
        \            |          |             |             /
         ---------------- core: Repository ----------------
                    |                         |
            local database (Room)          outbox (ordered, replayable)
                    \                         /
                     ------ Sync engine ------      <- WorkManager/JobScheduler, FCM wake-up, app start, pull to refresh
                                |
                     Tick server (unchanged API)
```

- **Start:** the first frame is drawn from the local database. Sync starts after that, in the background, and only changed rows update on screen (no reload, no jump).
- **Sync:** first version uses the same full snapshots as the PWA and diffs them into the database (no server change needed). Later, if measurements ask for it, a `GET /api/sync?since=` endpoint (milestone 8).
- **Outbox:** a Kotlin port of the rules in `public/store.js` and `Outbox.java`: client ids for creates, `x-tick-op: device:seq`, `at`/`sent` per field group, a failing change is set aside instead of blocking the queue. The tests of `store.js` are the spec.
- **Logic parity:** pure modules are ported to Kotlin in a JVM-only module. A Node script runs the JavaScript originals over a fixed set of inputs and writes "golden" JSON files; the Kotlin tests must give the same answers. That keeps app, PWA and server in step (repeat rules and time zones especially).
- **Texts:** `public/i18n.js` stays the only source. A script generates Android `strings.xml` (en + nl) for the keys the app uses; a test fails when a key is missing.
- **Dependencies (kept short):** Compose, Room, kotlinx-serialization, play-services-location (already used), WorkManager or the existing JobScheduler code, optional firebase-messaging (own module). No Hilt, no Retrofit/OkHttp (the platform `HttpURLConnection` behind one small `Api` class, as today), no image or map library until a feature really needs it.
- **Shrinking:** R8 on (today it is off; the APK is 10.8 MB). Targets, measured after every milestone and written in this file: APK **≤ 8 MB**, cold start to a filled list **≤ 0.5 s** on the owner's phone (the app logs its own start time on an "About" screen, because the build server has no phone), no dropped frames while scrolling 500 tasks.
- **Screens without a phone:** Compose screenshot tests on the JVM render every screen (light, dark, nl, en) to PNG, so builders and the director can review the look on the server.

### Feature switches

Every feature is a package `feature/<name>` that implements one small interface and is listed in one registry. The core does not import features; a unit test checks that.

A feature can contribute: a place in the navigation, a line in the composer/detail timeline, a mark on a task row, a settings section, a background job, a notification handler, a widget element.

Three layers decide whether it is on:

1. **Build:** the preset (Play leaves out voice, driving detection, battery exemption) and whether the Firebase config is present.
2. **Server:** `GET /api/config` (`testFeatures`, `voiceTasks`, … and install flags such as files and calendars). Honoured exactly as the PWA does.
3. **User:** Settings → Features, a switch per feature that allows it (stored on the phone).

A switched-off feature starts no jobs and draws nothing. Adding a feature = a new package plus one line in the registry.

### Modules

Gradle modules are kept few (build speed, size); features are packages inside the app module.

| Module | What |
|---|---|
| `android/logic` (pure Kotlin, JVM tests) | repeat, quickdate, today/overdue, sorting, markdown parser, lapse/condwait, review rule, planner/agenda grid, calendar month, badge, drive detection, route |
| `android/core` | model, Room database, `Api`, sync engine, outbox, account (key, address), server config + feature registry, design system (theme, text size, spacing, Retro), generated texts, notification channels |
| `android/tick` (the new app) | shell (navigation, sidebar, bottom bar) + `feature/*` packages, see the inventory |
| `android/app` (the current app) | **untouched** until the switch-over, then removed |

Feature packages: `tasks` (lists, rows, tick, undo, swipe, reorder), `today`, `composer`, `detail`, `pickers` (date, time, repeat), `lists`, `search`, `trash`, `reminders` (local alarms, actions), `push` (FCM wake-up, optional), `widget`, `quickadd` (+ share), `agendapick`, `places` (map, geofences, log, safety net), `road`, `phonecal`, `calendar` (view + linked calendars), `share`, `sharedlists`, `attachments`, `celebrate`, `manager` (Tidy up), `hatrigger`, `condall`, `voice`, `placecheck`, `battery`, `updates`, `news`, `settings`, `account`, `web` (in-app web page for rare screens).

## 3. Feature inventory: old → new (nothing lost)

"Web page in the app" means: the existing PWA page opened inside the app, already logged in, without its own menus. It keeps working exactly as today; it can become native later without hurry.

| Today | New | Milestone |
|---|---|---|
| App shell, sidebar, bottom bar, deep links (`task=`, `list=`) | native shell; intents | 1 |
| Lists, Inbox, All, Completed; rows with star, subtasks counter, pin, overdue | native | 1 |
| Today screen | native | 1 |
| Tick, undo bar, "+2 done" | native | 1 |
| Offline copy + outbox | Room + outbox | 1 |
| Light/dark/auto, languages en/nl | native | 1 |
| Composer with steps timeline, quickdate | native | 2 |
| Detail panel, subtasks, markdown notes, duplicate, delete | native | 2 |
| Date, time and repeat pickers | native | 2 |
| List create/rename/merge/delete/colour, swipe, drag to reorder | native | 2 |
| Search (local + completed from server), trash | native | 2 |
| Time reminders (web push via Chrome), Done / In 1 hour buttons, test notification, badge | native notifications from local alarms (+ wake-up push); same buttons | 3 |
| Widget + per-widget settings | reused, reads the shared database | 4 |
| Quick add, share to Tick | reused, same | 4 |
| Week grid for a reminder ("Remind me…"), everywhere | native, same as the web app | 4 (Quick add), all places since 2026-12-26 |
| Place alerts, geofence log, safety net, arrival stats, condall gate | reused, same | 4 |
| Driving/cycling detection, phone calendars, voice add, placecheck, battery help, update check, device status | reused, each a switchable feature | 4 |
| "Tick on this phone" screen, pairing (`tick://pair`), setup (address) | part of native Settings; pairing links keep working; native login added | 4 |
| Places and map (pick, search, radius, favourites) | native list and search; map itself as web page in the app first | 5 |
| Calendar view, appointments, "pick in your calendar" | native | 5 |
| Share task / copy, shared lists (invite, accept, take, ticked-off block, leave) | native | 5 |
| Attachments (add, view, storage meter) | native | 5 |
| Celebrations (confetti, Critters, Pixel party, none) | native, images loaded lazily from the server | 5 |
| Tidy up (Tickmanager round) | native | 5 |
| Home Assistant trigger on a task, combining conditions | native | 5 |
| Driving mode screen | native | 5 |
| Settings: display, text size, spacing, Retro, background photo, time, notifications, devices, account, log out, What's new, help | native | 6 |
| Calendar linking setup with help screens, Home Assistant sharing, keys, fallback webhook, backup/restore, TickTick/Todoist import, move account, delete account, report/block, admin accounts, admin reports, demo admin | web page in the app | 6 |
| Signup, forgot password, invite/reset links, demo start | web page in the app, ends in the native app | 6 |
| AI test features (Tidy up with AI, duration, make smaller) | native since 2026-12-26 (planned as a web page, but there was none for them) | 6 |
| Tablet strip "calendar today", resizable panel | the third column from 1024 dp (built); not resizable | 8 |

The PWA, the iPhone path, the website and the server API stay as they are. Old app versions keep working.

## 4. Migration: from the current app to the new one

The new app is the **same package, signed with the same key, with a higher versionCode** (2.0.0, versionCode ≥ 60), for both builds. So it arrives as a normal update from GitHub or Play.

What the update keeps, and how:

1. **Account:** the address (`base`) and key (`token`) are already in the app's SharedPreferences `tick`. The new app reads them and is logged in at once. A user who never paired (only used the web part) sees a native login once; it uses the existing login and pairing endpoints.
2. **Tasks:** come from the server on first start; the old `cache` gives a filled list in the first second. Changes still waiting in the old `outbox`/`pending` are moved into the new outbox before the first sync. Changes still waiting inside Chrome's copy of the PWA cannot be read by the app; before switching, the last TWA version (1.15.x) gets a check that nothing is waiting, and the new app says so if it cannot be sure.
3. **Widgets, shortcuts, jobs:** the class names launchers and the system remember are kept (`TaskWidgetProvider`, `TaskListService` (for widgets the current app drew; the new app sends the rows along), `SettingsActivity`, `QuickAddActivity`, `MainActivity`, `TickLauncherActivity`, `SyncJob`, the receivers). Widget settings (`widget_<id>_*`) are read as they are.
4. **Place alerts:** geofence ids, the single PendingIntent, `geoIds`/`geoSig`, the log and arrival stats are kept; on `MY_PACKAGE_REPLACED` everything is re-armed as today.
5. **Notifications:** channels `locatie` and `updates` keep their ids (so the user's choices stay); a new channel for reminders. The Chrome push subscription of the old web part is removed so nobody gets every reminder twice (the server learns which subscription belonged to the app; a server change, see risks).
6. **Links:** `tick://pair`, `tick://settings`, `tick://sync` and https links to the Tick address keep opening the app.
7. **Going back** is possible until the switch-over because the old app stays buildable; after an update, a user cannot install an older version over the new one without removing the app (Android rule), so the switch-over goes to the open test first.

Until the switch-over the new app is built with its **own package name and name ("Tick Next")**, so it can sit next to the real app on the owner's phone without touching it.

## 5. Milestones

Each one ends with: unit tests green for old and new app, a "Tick Next" test APK in `/srv/dev/tick-play-upload/`, measured APK size and start time in this file, and a short status below.

| # | Name | What you can do with it |
|---|---|---|
| 1 | **Read and tick** | Log in (address + login or pairing code), see Today and all lists instantly from the phone, tick and undo, add a plain task, offline, light/dark, nl/en. Proves the core: database, sync, outbox, feature registry, generated texts, golden tests, screenshot tests, R8. |
| 2 | **Edit everything about a task** | Composer with the timeline, detail panel, pickers, repeat, quickdate, subtasks, notes, lists, swipe, reorder, search, trash. |
| 3 | **Notifications** | Reminders as native notifications that also work offline, with Done / In 1 hour; optional wake-up push; no doubles. |
| 4 | **The native pieces under one roof** | Widget, Quick add, share, agenda picker, place alerts, driving, phone calendars, voice, placecheck, battery, updates, phone settings: all on the shared database, each behind its switch. |
| 5 | **Together, calendar, places** | Sharing, shared lists, calendar, attachments, places, celebrations, Tidy up, Home Assistant, conditions, driving mode. |
| 6 | **Settings and the rest** | Native settings, Features switches, the rare screens as web pages in the app, signup/demo. From here the new app can do everything the old one can. |
| 7 | **Switch-over** (only on the owner's word) | Real package names, data migration, upgrade tests from 1.15.23 for both builds, old web shell removed, user guide, website, screenshots, What's new, Play listing and Data safety. |
| 8 | **Afterwards** | Delta sync if needed, tablet layout, turning web pages into native ones by use. |

Milestones 2 and 3, and the features inside 4 and 5, can be built in parallel by separate builders once milestone 1 stands.

### Status
- 2026-12-24: plan written.
- 2026-12-24: the owner answered all five questions (via the Manager); building started with milestone 1.
  1. Notifications: **A**, local alarms plus a Firebase wake-up. The owner creates the Firebase project; the director gives the Manager the steps when milestone 3 comes up.
  2. Existing native pieces: **reuse** on the new shared storage. A rewrite can be looked at later.
  3. Rare screens: **yes**, as web pages in the app for now, the map for places included.
  4. Trying and switching: "Tick Next" next to the normal app after every milestone; the switch-over only after milestone 6 and on the owner's word (GitHub version first, then the open test).
  5. Server: **yes**, the four additions are allowed, always backwards compatible.
- 2026-12-25: **milestone 1 "Read and tick" built** (not yet tried on a phone).
  - What works: log in with address + email and password (or a key), Today and all lists from the phone's own database, tick and undo (also repeating tasks and subtasks), add a plain task, pull to refresh, offline with a queue of changes, light/dark, nl/en, minimal Settings (account, theme, feature switches, refused changes, start times).
  - Not yet: tapping a task (detail panel is milestone 2), notifications, widget, places.
  - Under the hood: modules `logic`, `core`, `tick`; feature registry with three switch layers; texts generated from `public/i18n.js`; golden tests against the JavaScript for today, repeat, lapse, quickdate, markdown, lists, badge, review, clock, calendar; screenshot tests (41 pictures); a smoke test against a local Tick server (login, sync, add, tick, undo, edit, delete, restore).
  - Tests: old app 347, logic 133, core 175, tick 29, all green; `npm test` 1708 green.
  - Size: **2.85 MB** signed and minified (the current app is 10.8 MB). Start time: to be read from Settings → About on the owner's phone.
  - Test apps: `/srv/dev/tick-play-upload/TickNext-2.0.0-m1.apk` (own Tick, package `nl.detussenpartij.tick.next`, GitHub key) and `TickNext-2.0.0-m1-play.apk` (app.ticktodo.nl, package `nl.ticktodo.app.next`, upload key). Both install next to the normal app.
  - For landing: a Gradle task name without a module now also builds the new app; the owner's Play command must become `./gradlew -PtickPreset=play :app:testDebugUnitTest :app:bundleRelease` (SETUP.md and the release workflow already say so).
  - After milestone 1, also merged on `feature/native` (tests green, not in the m1 test apps, not tried on a phone): **milestone 3** notifications (local reminders with Done / In 1 hour; FCM dormant until configured; migration `0045_fcm_tokens.sql`; owner's steps in ARCHITECTURE.md "Firebase setup (owner)"; sending by Firebase installation ID is untested against real Firebase) and **milestone 4 part B** (place alerts, log, safety net, driving, battery, placecheck reused on the new storage). Minified app with all of this: 3.8 MB.
  - Test apps with milestone 3 and 4B in them (versionCode 1001): `/srv/dev/tick-play-upload/TickNext-2.0.0-m3.apk` and `TickNext-2.0.0-m3-play.apk`; they update the m1 test apps. With the normal app still installed, every reminder and place alert comes twice (once from each app).
  - Milestone 2 parts A and C are merged (2026-12-25, `58b3d4a` and `ee92c0b`): pickers for day, time, when and repeat with the notes view (`core/pickers`, `core/tasknotes`), and list management, swipe, drag, pin, search and trash (feature `lists`, `core/lists`). After the merge: Gradle tests of `:app`, `:logic`, `:core`, `:tick` pass, `npm run typecheck` and `npm test` pass (1737 + 22).
  - Milestone 4 part A is merged (2026-12-25, `37a102d`): the widget with its settings, Quick add, the share target and the agenda picker (replaced on 2026-12-26 by the app's own week grid), copied from the old app onto the new storage as features `widget`, `quickadd`, `agendapick`. Preview APK 4.20 MB. Where it differs from the old app: a tick and its Undo made offline are both sent (the old queue dropped the pair); a change to a task that is gone on the server lapses without the "not saved" line; a repeating task added offline shows its repeat mark only after a sync. A test that failed at random (`UrlConnectionTransportTest`, the port still took one connection while closing) is fixed.
  - **Milestone 2 is built** (2026-12-25, part B merged as `4e4cef7`, list picker joined in `52945b7`): the composer (replaces the simple add sheet: date from your text with Ignore, reminder, repeat, list, description, subtasks; stays open for the next task) and the detail panel (feature `detail`: title, tick, pin, the timeline of sentences, notes, subtasks, "Remind me in 1 hour", "Add to calendar", duplicate, delete; a side panel on wide screens), the shared timeline in `core/taskedit` that later features add their line to, and opening a task from a notification or a widget row (`ui/OpenRequests`: `tick.open.task`, `tick.open.when`, the target in `tick.open.url`, the place alert's `id`, the widget's `tick.open.list`/`tick.open.screen`; an intent replayed from the recent apps asks nothing). Where it differs from the web app: the reminder opened the day-and-time picker (withdrawn on 2026-12-26: it opens the week grid, see below); "Add to calendar" opens the phone's calendar app; delete asks first and has no Undo; "Clear completed" is on every list (web: shared lists only). Left out for now: reordering subtasks, the description snippet in a row, the created/done lines, "Save and open" as a button. All Gradle tests, `npm run typecheck` and `npm test` pass; 232 screenshots.
  - Test apps with milestones 1, 2, 3, 4A and 4B in them (versionCode 1002): `/srv/dev/tick-play-upload/TickNext-2.0.0-m4a.apk` (4.55 MB) and `TickNext-2.0.0-m4a-play.apk`; they update the earlier test apps.
  - Milestone 5 part A is merged (2026-12-25, `6eb57b7`; "new task on this day" joined to the composer in `3c3c794`): the Calendar (feature `calendar`: month with a dot per task and a stripe per appointment, the chosen day's agenda under it, works offline from the last answer, works without linked calendars) and Tidy up (feature `manager`: start page, the round with its four choices, summary; a whole round works offline). Both can be switched off by the user. Found, not changed: the server refuses an API key on `PATCH /api/settings` and `PUT /api/calendar/free` (403), so the two day fields of Tidy up and "does not count as busy" cannot be saved from the app until the key kind `app` may use those routes (milestone 6). At font scale 1.5 the bar label "Opruimen" is cut off.
  - **Milestone 4 is built** (2026-12-25, part C merged as `8bd44e3`): phone calendars (feature `phonecal`: `PUT /api/calendar/phone` after a sync round, at most once per 14 minutes, at once when ticks change), voice add (feature `voice`: not in the Play build, only when the server lists `voicetasks`), the update check (feature `updates`: not in the Play build, and never while the application id ends in `.next`; it only opens the browser), the screen "Tick on this phone" (feature `phone`: account, the permissions the enabled features need with a button each, sync state, version, logbook, log out) and the pairing link prepared (`.PairActivity` without a filter until the switch-over). Permissions now: the general build has `READ_CALENDAR` and `RECORD_AUDIO` more than before, the Play build only `READ_CALENDAR` (the current Play app 1.15.x declares it already). Where it differs from the old app: no walk through the permissions after pairing (the phone screen shows what is missing); `tick://settings` links are not handled; the line "n recordings left" of voice add is gone.
  - Test apps with milestones 1-4 and 5A in them (versionCode 1003): `/srv/dev/tick-play-upload/TickNext-2.0.0-m5a.apk` (4.85 MB) and `TickNext-2.0.0-m5a-play.apk` (4.83 MB); they update the earlier test apps.
  - **The web pages in the app are merged** (2026-12-25): the Tick's own pages inside the app for the rarely used screens. Server: migration `0046_web_logins.sql` (`api_keys.app`, `pair_codes.app`, table `web_logins`), `src/weblogin.ts`, a web session that hangs on the key (`src/auth.ts`). App: `core/web` (the page host: no JavaScript bridge, only the Tick's own origin, other sites go to the browser, wiped with the account) and feature `webpages` with two pages as proof (Account, and Import and backup). The server changes were read line by line before merging. How it holds together:
    - An app key is an ordinary `full` key with `api_keys.app = 1`. It is only made when a pair code that a real session asked for with `{app: true}` is redeemed with `kind: "app"`; nothing turns an existing key into one. Without the new fields every request and answer is as before.
    - `POST /api/app/weblogin {path}` (app key only, limited per key like login) gives a link `/app-login/<token>`: 32 random bytes, only the SHA-256 stored, valid one minute, used once, bound to user and key. The link only works with the header `X-Tick-App: native` and not from another site; anything wrong ends on `/login`.
    - The session that comes out carries the key id: 12 hours, never renewed, gone the moment the key is gone, refused on every administrator route (`adminOnly`, the admin pages, the default language of the whole Tick, the keys from the secrets; `/config.js` says `isAdmin: false` there so the page does not show those buttons).
    - Known and accepted: an app key can now do what a session can (except administration and what asks the password: changing the email address, the password, deleting the account); the backup download hands the session cookie to the phone's download manager; a link opened without the header stays valid for its minute.
    - Existing logins of the test apps cannot open web pages (old pairing keys cannot be recognised): the page says "Log in again". A pasted key never can.
    - Migration `0046` must run before the deploy. Not tried in a real browser or on a phone: no headless browser can start on this machine, so the PWA side is covered by unit tests only.
  - Milestone 5 part B is merged (2026-12-25, `28744b3`): sharing. Features `share` (the line "Together with" in the composer and the detail panel, marks on rows, invitation bars above every list and a sheet), `sharedlists` (the members sheet, Take it / You're on it / X is on it, the locked box on someone else's name, "Ticked off" with who and when, and Clear) and `celebrate` (confetti from the tap; nothing with animations off or `celebration: off`). A notification with `share=` or `listInvite=` opens the invitations. Offline: claim, watch and tick wait in the outbox; inviting, answering, leaving and Clear need a connection, as in the PWA. No sharing route refused the app's key. Tried with two accounts against a local server (`ShareSmokeTest`). The feature API grew: `TaskRowSlot(shows, content)`, `listParts()`, `appLayer`, `TimelineLine.shows`, `Feature.name`, `NewTaskHooks` in `core/taskedit`. Not in it yet: offering copy mode (answering a copy invitation works), report and block on a shared task, the celebrations Critters and Pixel party (they show confetti), and the phone decides by itself whether sharing is possible (people exist, open sign-up, or an invitation waits) because the server has no setting for it.
  - Milestone 5 part C is merged (2026-12-25, `edfbd4b`), and with it **milestone 5 is complete**: features `places` (the line "At a place" with arriving and leaving, the chooser with saved places, My location and search; "Pick on the map" is a hook, `PlaceMap.screen`, that stays hidden until the map page exists), `attachments` (photos, files and links on a task, the camera, opening and sharing through a non-exported `FileProvider` on `cache/attachments/`, a paperclip with the count on the row), `hatrigger` (the line "When Home Assistant says so", waiting on a trigger on the row), `condall` ("only when everything is true": time, place and trigger together, with the row saying what it still waits for) and `drive` (driving mode: big rows, read aloud, the next task). Marks of features sit in the row's meta line (one `TaskRowSlot(shows, content)` for all). No new permission. Two ways to act on a new task now exist next to each other, `NewTaskHooks` (sharing) and `AfterCreate` (triggers, attachments); both use `@` fields of the draft and both run (`TaskEdits.add` hands `NewTask.later` to the hooks too): to be made one. Found: the server refused the app's key on the account's settings (opened in milestone 6 part A) and saw the app's key as Home Assistant on `GET /api/hatrigger` (fixed in part A). Not in it: the map (milestone 6 part C), "no fix" help in driving mode, the report button on an attachment; a HEIC photo keeps its location data, as in the PWA; an early refusal of the server during a streamed upload is not tried.
  - Test app of milestone 5: `TickNext-2.0.0-m5.apk` (versionCode 1004; 5,340,672 bytes) and `TickNext-2.0.0-m5-play.apk` (5,321,744 bytes) in `/srv/dev/tick-play-upload/`, same permissions as 2.0.0-m5a. Start time is still not measured: nothing has run on a phone or an emulator yet.
  - Milestone 6 part A is merged (2026-12-25, `54d171c`): the settings of the account. Server: guard `sessionOrApp` (`src/guards.ts`) lets the app's own key (`api_keys.app`) use exactly `GET`/`PATCH /api/settings`, `GET /api/devices` and `PUT /api/calendar/free`; a key can never set `defaultLocale` or the fallback webhook and never reads the webhook's address; every other key keeps the old 403; `GET /api/config` says `appSettings: true`; and only a key without `app` counts as Home Assistant on `/api/hatrigger` (`isHa`). App: features `timeprefs` (time zone, reminder without a time, when a task expires, first day of the week) and `devices` (phones with their state, browsers with Remove), the overdue reminder in Notifications, and Tidy up's day fields and the Calendar's "doesn't count as busy" now save. An older login sees "Log in again to change this". Tried against a local server. Not in it: nothing in the app reads `dayReset` yet (part D), "last seen" is a moment, not "3 hours ago".
  - Milestone 6 part B is merged (2026-12-25, `e6f95db`): Settings as rows in the groups of the web app (What's new on top, then Use, For you, Manage), each row with an icon, a title and one line, opening as a screen of its own (side by side from 600 dp). `SettingsSection` got `group`, `icon`, `subtitle`, `dot`, `opens`; a block with `group = SettingsGroup.Display` is drawn inside Display under "On all your devices". Display on the phone: language (the system's per-app language from Android 13, the app's own below it), theme, the Retro colour theme (compared with `public/style.css` by `PaletteTest`), text size S to XL and spacing, with a preview. Features: every feature has a name and one line (`FeatureListTest` fails with the line to add), switches in a fixed order (`FeatureOrder`), and a line when the phone does not allow what the feature needs. What's new is generated from `public/news.js` by `tools/news-android.mjs` (`test/news-android.test.ts` fails when it is stale; CLAUDE.md's What's new rule does not name the tool yet), and Help has the web app's cards. Large text: `-Pscreenshots -PlargeText` draws every screenshot at XL with font scale 1.5 and lists what overflows; the bottom-bar labels now shrink to fit. No new permission (a non-exported receiver for the language change). At the merge the features that came later got their name, line and place (`attachments`, `hatrigger`, `condall`, `drive`, `timeprefs`, `devices`; Time and Devices stand under For you, and the Devices row opens its screen). Not in it: "news seen" on the account (part D), the old Java screens (Quick add, pairing, widget settings) do not follow the colour theme and text size, the window before the first frame has the standard colours with Retro chosen; nothing of the language switch ran on a phone.
  - Milestone 6 part C is merged (2026-12-25, `00537d8`): the map, more web pages, and the login screen. **The map**: `/?map=1&at=…&exit=1&others=…` is a page that is only the map picker of `public/map.js` (numbers in, never a name); the choice comes back as `/app-done?why=place&lat&lng&radius&name`, read strictly by `WebAddress.placeResult` (exactly those keys once, numbers in range, radius clamped, the name as plain text of at most 100 characters); "Pick on the map" shows while feature `webpages` is on and the login is the app's own key. **Web pages**: inside "More settings" now also Calendars (with `calendarFeeds`), Home Assistant, Advanced (keys and webhook) and AI features (when one is on); a row "Administration" for an administrator opens the Tick in the phone's browser, nothing of administration opens in the app. **Report and block** natively on a task shared with me (a Tick with open sign-up). **Login screen**: `GET /api/hello` also says `signup`, `forgot`, `demo` (the only server change; additive); "Make an account" and "Forgot password?" open in a page host without a session (wiped before and after, only the public pages load); after signing up the app reads the session cookie of the typed address once, trades it for its own key (`POST /api/pair {app:true}` + redeem) and ends that web session, so nobody types the password twice; the demo opens in the browser (a demo account may not pair). Tried against a local server (signup to app key, a one-time link to a new block). Not in it: "Open in the web version" for the AI test features, reporting on lists, invitations and attachments, a "confirm your email" bar; nothing of the PWA side ran in a browser or on a phone.
  - **Reports from the owner's phone on 2.0.0-m5 (2026-12-25), both fixed**: the light/dark button (below) and the crash when opening the calendar (`f0c1766`, merged at `e4b8066`). Cause: `Js.kt` held a regular expression with a lone unescaped `}`, which the JVM of the unit tests accepts and Android's engine refuses, so `object Js` could not start; any repeating task with a reminder was enough, and opening or ticking a repeating task, a task with a description and typing a title in the composer had the same fault (since `02ff168`). `AndroidRegexTest` now checks every pattern for what Android refuses. The calendar shows "could not be shown" with a retry instead of stopping the app, and a crash recorder (`core/crash`) keeps the last stack trace on the phone, without messages or personal data, for "Copy details" at the next start. **Lesson: green JVM tests do not prove the app runs on Android; every test app is tried on the emulator first** (ARCHITECTURE.md, "Trying the app on an emulator").
  - The light/dark button is merged (`5bcc7d5`): last in the top bar on every screen but driving mode, the same rule as `toggleTheme` of the web app. Tight case left for the walk at large text: 360 dp, XL, font 1.5 and offline cuts the title to "Bo…".
  - Milestone 6 part D is merged (2026-12-25, `192e4d9`): the account's celebration, driving mode and Tidy up in Display under "On all your devices", "news seen" on the account; Critters and Pixel party (fetched from the Tick with the app's key, small cache, wiped with the account, confetti when a picture is late); sharing as copies; `AfterCreate` is the only hook for "after a new task"; the walk past the permissions after a login (feature `welcome`, once per account); links (`ui/LinkActivity`): `tick-next://settings` and `tick-next://sync` while the id ends in `.next`, `tick://` by itself after the switch-over. No server change, no new permission. With this all four parts of milestone 6 are merged; its test app is below.
  - **Milestone 6 is complete**: `TickNext-2.0.0-m6.apk` (versionCode 1005; 5,753,536 bytes) and `-play.apk` (5,718,232 bytes) in `/srv/dev/tick-play-upload/`, with their `mapping.txt` (needed to read a crash report; never published); same permissions as m5. On a Tick with the server of `main` the map, the web pages in the app, Time, Devices and the account's rows in Display stay hidden or point to the browser until the server side of this branch is deployed.
  - The small things found on the emulator are merged (`027ba1b`, after 2.0.0-m6, so not in that test app): an appointment of several days says "from 14:00", "All day" or "until 11:00" per day; "+" opens over the screen it is tapped on and closing returns there; the offline mark is only its dot when the title needs the room; texts are cut on whole characters (`logic/TextCut`); hints and rows wrap at large text (`overflow.txt` from 56 lines to 2, both on purpose); reporting an attachment, a waiting invitation and someone else's list on a public Tick.
  - **The server side is live on both Ticks since 2026-12-25** (`66c8070` on `main`, Q-97), ahead of the app; migrations 0045 and 0046 are frozen, something new is 0047. `main` is merged back (`d72424e`). Not live yet: `27cbefb` (one settings block stays that block after turning the phone).
  - **The owner on 2.0.0-m6 (2026-12-25)**: the calendar no longer crashes. Decisions: "Clear completed" on every list stays; that the reminder opens the plain picker is **withdrawn** (2026-12-26: it opens the week grid with your appointments, as in the current app); delete from the detail panel no longer asks but shows Undo, as a swipe (merged, `05fe50e`; a task really shared with others still asks, as the swipe does). They missed the Settings button: the gear now stands left of light/dark on every screen but driving mode (merged, `05fe50e`). They found Settings unclear: seven groups, a search field and "Advanced" at the bottom (design 1 of the pictures in `/srv/dev/tick-play-upload/ontwerp-instellingen/`): in 2.0.0-m6b.
  - **2.0.0-m6b (versionCode 1006, from `e305093`, 2026-12-26)**: tried on emulators with Android 12 and 16: no crash, nothing lost, no way in for another app; the release files themselves were not logged in there. Small findings, repaired after 2.0.0-m6b: a tap low on the title can open the list (touch area of the list label), the keyboard of Search stays over an opened task, step numbers on the first start, a double word in the location warning, buttons shining through in the photo viewer, the indent of the paperclip. In `public/render.js` `checkVisibility` is missing on a very old Android System WebView (91): reported to the Manager.
  - **2.0.0-m6c (versionCode 1007, from `2c9af35`, 2026-12-26)**: with all repairs of the outside review. Tried on emulators with Android 16 and 12: no crash, no lost task or change; the release files were installed over m6b and started, but not logged in there (the trial itself ran on local builds of the same code). Starting takes as long as m6b (about 1.1 s on the emulator); the real list with 2,000 tasks is there after 1.2 s instead of 2.1 s. Found, not in m6c: a list renamed elsewhere while it is open kept its old name, and a task added there made that list again (repaired, `9663020`); photos that still wait are lost without a question when **another person** logs in after the server ended the login (repaired: every way in asks, and names photos, and typed or spoken tasks that were not added); a list deleted elsewhere while it is open came back with the next task added there (true, repaired: the screen becomes all tasks, a task being typed goes to Inbox; the web app still does this); the text while recording says "Stop" but the button says "Done" (repaired here; the web app and the old app have the same text and button). These repairs were tested with unit tests only, not on an emulator yet. By design: Search looks in the current view, as the web app does; coming back to the app refreshes at most once a minute. Not consistent: offline the photo button is off on an existing task, while a new task does take a photo.
  - **2.0.0-m6d (versionCode 1008, from `a71d58b7`, 2026-12-27)**: the task list, the menu, making a task, the week grid, the questions, sharing, speaking, the AI features and the widget as in the web app and Android 1.15.25 (two comparisons, 92 points); opens on All. Tried on emulators with Android 16 and 12, one after the other: nothing lost or double when updating from m6c, no crash, every reminder once, never a task of somebody else in the widget. The release files were only installed and started there (not logged in); the rest ran on local builds of the same code. Start, 12 cold starts each: the first frame as fast as m6c, the filled list 1.51 s against 1.39 s (Android 16) and 1.36 s against 1.31 s (Android 12), within the spread; it now draws All instead of Today. Known, small: with the phone in English and the app in Dutch, ticking in the widget while the app is not running turns a few of its words English until the app opens; on a phone on its side the keyboard of Quick add fills the screen, and the panel of a task has an empty strip on the left; once the keyboard stayed over the week grid for some 3 seconds. Not in it: the layout for a tablet and a phone on its side (points 72 and 73). After the trial of 2.0.0-m6d (2026-12-27): beside a camera the head and the foot of a task go on to the edge of the window, the last task can be scrolled free of the round buttons (as in the web app, now with a test), and on a phone on its side the top bar makes room while a new task is typed.
  - **The owner on 2.0.0-m6c, about making a task (2026-12-26), built after it**: (1) after picking files for a new task nothing could be added: the composer now shows them as the panel of a task does (thumbnails and lines, each with a cross, "Add photo or file"), at most 20 and not over the server's size, and Quick add has the same step. (2) The bar "New task…" of the web app is above every list, with the microphone. (3) Speaking tasks could not be found: the microphone was only in the Quick add window; it is now in the bar and in the composer too, with the same recorder, and the switch arrived all along (within an hour, or at once when the list is pulled down). (4) From the comparison with the current app (26 and 41): the composer opens in the list, in the place of the bar and with the tasks under it, also with "+" (which goes back to the list from a page such as the Calendar), and Save closes it; Enter leaves it ready for the next task. Sharing a photo to Tick from another app is not there (text and links are), as in the current app.
  - **The owner on 2.0.0-m6c (2026-12-26)**: the task row looked clearly different from the web app. Built: the row and the buttons at the top right are laid out as in `public/style.css` (handle, counter and list at the right of the title, first line of the notes, line to the subtasks, grey reminder until it has passed, colours turned around after a tick, marked search text). `RowScreenshotTest` draws a task with everything a row can show and writes the same tasks for the web app (`rows-<language>.json`), to lay the two next to each other. Still different on purpose: rows without a handle are at least 44 dp high where nothing stands under the title, the top bar has 48 dp per button, a ticked row keeps its box in its place. With it came what an empty list says and the two tips for a new account (`FirstUse`); the first tip says "above": the bar "New task…".
  - **The AI features are native** (2026-12-26, after 2.0.0-m6c; the owner: "All AI features seem not to work yet", which was right: only the page with what is on existed): the duration in rows and in the panel (`aiduration`), Split with AI (`makesmaller`), Tidy up with AI (`aimanager`), and the page "AI features" with a switch for each on this phone and the budget of the day. Only on a Tick that lists them; nothing of them on app.ticktodo.nl. See "The AI features" in ARCHITECTURE.md.
  - Being done: that Settings screen; a web session of the app needs the password for a new key or a move code and cannot pair (for a lost phone); a round on the emulator past what never ran on Android (map, web pages in the app, signup, widget, reminders with the app closed, Quick add, attachments, process death, the update path) with the start time measured. After it a new test app.
  - **The screens as in the web app** (2026-12-26, after the owner compared the two): places open on the map at once and the favourites are a list in Settings; the calendars' colours, the counter and the time zone of this device in Settings; a web page never shows an empty list first; the share window with both explanations, the blue block "Together with", "Notify when ticked off" in the list menu, "‹ All" on the back button; the trash with small buttons beside the title; the search in the title bar; driving mode with very large letters and without the bottom bar.
  - **The menu and the bars as in the web app** (points 16, 18, 20 to 23, 34, 35, 39, 40 and 47 of the comparison, 2026-12-26): the drawer with your account on top and three blocks, a new list typed in the drawer itself, 0 at an empty list, the menu of a list behind its title (no ⋮ any more), the first button of the bottom bar, invitations with their buttons at the left, the bar about place alerts with Fix and Hide, the line "Not saved yet – no connection" under the title, no arrow back on the main screens. A phone on its side and a tablet have the web app's own layout: the switch Today | Tasks with round buttons, and from 1024 dp the menu beside the screen, with the open task or today's appointments in a third column (points 72 and 73 of the second comparison: under 1024 dp a task has the whole window, also on a phone on its side). There the round "+" is gone too, since the bar "New task…" is above every list.
  - **The menu, Help and the screens around the lists once more** (points 67, 74 to 78, 81, 82, 88 and 90 of the second comparison, 2026-12-26): the field of a new list stays above the keyboard; the rows of the menu are as high as in the web app, so all of it fits a phone with six lists; Help names the buttons as they are now, with its icons in soft circles; the first list comes with its bars in one go and nothing slides; a round of Tidy up keeps the title bar with the gear; a magnifier in the trash; the dots and the invitations in a search; no list at a completed subtask that stands on its own. From the trial on emulators, the same day: back from Today, Completed, the trash and the pages goes to the list you came from, as in the web app; on a phone on its side the top bar stays beside the camera and the field for another name beside the switch Today | Tasks, which shows both its words in full in the menu of a tablet.
  - **The Calendar as in the current app** (points 44 to 46 of the comparison, 2026-12-26): Month / Agenda with ‹ › and "Today", the agenda as one running list, the month as a grid with bars and "+3 more", the legend. The day's agenda under the month, its tick boxes and its "+" are gone from the screen; ticking and a new task on a day are under a long press. This replaces the Calendar of milestone 5 part A above.
  - **The week grid when you pick a reminder** (2026-12-26, on the owner's word: "the screen when adding a reminder, which shows the calendar right away; also in the widget and when changing a task"): built once in Compose (`core/agenda`) with everything of the web app's grid (Q-54, Q-55, Q-59, Q-61, Q-66, Q-69, Q-71, Q-72), on the appointments the Calendar already keeps. It opens in a new task, an existing task and its subtasks, "Another time" on a notification, Schedule in Tidy up (also in the rounds per kind), and Quick add (widget, shortcut, share), where it replaces the copied Java grid. Also new: "during Dentist" behind a reminder. Switch `agendapick`: off gives the plain picker. To try on a phone: swiping and flinging, TalkBack, the grid over the Quick add window.
  - **Windows and fields as in the web app** (points 68 to 71, 79, 80, 83 to 87, 89 and 91 of the second comparison, 2026-12-26): a task in a shared list says "Together with Sanne"; the week grid over Quick add has no black strips and the clock of the phone is readable; the speaking windows look like the rest of the app; questions have small buttons in a row at the right; the radius is in view at once when choosing a place; Send says when nobody was chosen; tick boxes in "Which tasks come here?", white fields with a line everywhere, dates in English with their comma, and the extra line "Take it" left the panel (it is on the row).
  - The background photo (feature `background`) is in the app: shown behind the lists as in the web app, kept on the phone, per login. Chosen and removed on the Tick's own page (Settings, Display). It needs a server that lets the app's key read `GET /api/background` (Q-105); on an older one there is no photo and no error. How: `ARCHITECTURE.md`, "The background photo".
  - **At most two Android emulators at a time on the server** (the owner, 2026-12-27; it was one for a day), over all sessions and helpers together: Android 16 and Android 12 may run beside each other, both before every test version, with at most one heavy build or test run beside them.
  - Still to do: reporting a task someone else added to a shared list (web only for now); milestone 7, only on the owner's word.
  - Found on the way, not changed: in `public/repeat.js` the week arithmetic fails for weekly rules that started before April 2009 and for all weekly rules from July 2048; `parseTime` in `public/quickdate.js` reads "1:5" as 15:00. Repaired in the web app (Q-96) and in the Kotlin ports since.

### Outside review before the switch-over (2026-12-25)

Reviewers read the code of `27cbefb` in five rounds and two extra checks; every point is first shown by a failing test, then fixed. "R2.3" is round 2, point 3; "E" is the extra check of the screens not read before, "W" the check of the web app. Points that also play in 1.15.x are repaired there separately (not in this branch). Nearly all points were right; partly right: R1.8, R2.2 (web app), W3 and W5 (new app).

**State** (update at every merge): *server* = in Q-98 or Q-102, not in this branch until those are on `main`; *built* = committed by a builder, not merged yet; *in* = merged here.

| What | Points | State |
|---|---|---|
| Moving to a shared list, newest edit wins | R2.15, R2.10 | in (Q-98, live) |
| Retried completion, list ids, emptying the trash, owner's time zone, clock set back, notes in the web app | R2.12, 1, 2, 14, 11, 9 | in (Q-102) |
| Password step in the app's web pages; a key can end itself; who you share with after revoking a key | R5.3 | in (Q-102) |
| Log in again keeps unsent changes; logging out ends the key and finishes when the screen goes | R2.3, R5.3 (app), E4 | in |
| One session mark for every write, request and cache | R2.4 to 7, R5.2, 5, 6, R3.11 | in (after 2.0.0-m6b) |
| Login screen another app could open | R5.1 | in |
| Calls Android 12 does not have | the URL fault | in |
| Transfer rules; widget refresh; long pictures and names | R5.4, 7, R1.8, 11 (= E9), 13 | in (after 2.0.0-m6b) |
| Photo viewer; back closes one layer | R4.1, 4 | in |
| Switching a feature off after a restore on Settings | R4.2 | in |
| Other screen faults | R4.3, 5 to 12, 14, E11 | in (after 2.0.0-m6b) |
| Notifications: late reminder, place alert that returns, old alert ticks the next turn, geofences after a restart or location off, retry after a server error, exact alarm withdrawn, clock set back | R3.3, 1, 2, 6, 4, 5, 9, 10, with R2.13 | in (after 2.0.0-m6b) |
| Battery: GPS on trips without places, full sync at every background start | R3.7, 8 | in (after 2.0.0-m6b) |
| Quick add, voice and widget: crash on rotation, lost recording, draft or choices, renamed list, sent task kept as draft, update message | E1, 2, 3, 6, 7, 8, 10, 12 | in (after 2.0.0-m6b) |
| App side of the server points; notes, camera photo | R2.1, 2, 8, 9, 12, 14 | in (after 2.0.0-m6b): an older Tick gets the requests it always got; a photo of the camera stays with its task until the server has it |
| A strange 403 or 404 on the way must not set aside or drop a change; HEIC photos keep their place | W3, W9 | in (after 2.0.0-m6b) |
| "half 1" is 12:30; the calendar in zones where the clock jumps at midnight | W10, W5, and Q-96: weekly repeats before 2009 or after 2048, "1:5" is 01:05 | in (after 2.0.0-m6b), golden files renewed from `main` at `41d2064` |
| Large data and broken answers; phone calendar read errors; place id length; no WebView; unknown time zone | R1.1 to 6 (3 = E5), 9, 10, 12 | in (after 2.0.0-m6b; R1.4 comes with the place alert ids of 1.15.24) |
| Speed: reading all tasks several times per change, the disk at the start | R4.13, 15 | in (after 2.0.0-m6b): with 5,000 tasks a tick reads the tasks once instead of nine times (209 to 16 ms on the server), no row is drawn again, no preferences file on the main thread at the start |

After the trial of 2.0.0-m6d (2026-12-27), three small ones: the widget, toasts and notifications stay in the language of the app when the app is not open; in Quick add the keyboard goes before the week grid comes and no longer stands over it; and with the phone on its side the keyboard of Quick add leaves the window in view, with the field and "Add". How: `ARCHITECTURE.md`.

After the trial of 2.0.0-m6e (2026-12-27): a tap in the widget or on a notification no longer waits for the one before it. Undo came through only when its six seconds were over (Android gives an app its broadcasts one at a time, and that of the tick stayed open); now the row opens at once, and several ticks quickly after each other each show at once. How: `ARCHITECTURE.md`.

After the next trial (2026-12-27): when Android ends the app right after a tap (widget, notification, or a change in the open app) before a slow server has it, the app now comes back by itself after about ten seconds, sends the change and takes the row away (job 105). Android 16 left it for minutes before. How: `ARCHITECTURE.md`, "Coming back after the process was ended".

The trial of 2.0.0-m6d (2026-12-26), the widget and what stands in too little room: the widget no longer freezes on the tasks of whoever was logged in before (the rows go along with it, no service in between); the map and the week grid from the panel of a task lie over the whole window on a tablet and a phone on its side; a message too long for a toast stands in the app in full; one bad certificate on a map tile no longer takes the map away; the "© OpenStreetMap" line is readable in the dark; the widget chooser shows the widget. How: `ARCHITECTURE.md`.

The emulator round found and fixed 19 more faults (merge `9fb1e9d`): the map, web pages, back, the language of the widget, sending again after the server was away.

**What the app has to send for the server points** (all optional; `GET /api/config` says `listIds` and `seenIds`): `list_id` next to `list` on a task, `id` next to the name on list calls, and an id of its own (12 characters `0-9a-f`) for a list made offline; on 409 `err.list_changed` the new task goes to Inbox and the app says so. `ids` (at most 1000) when emptying the trash or clearing completed tasks: only what was on the screen, also on the phone itself. A repeat without a time on your own task sends its start as `remind_at`; somebody else's repeating task is computed in `repeat.zone`.

**At the switch-over, the user guide** (`docs/android.md`, `docs/places.md`) gets the new names and places of Settings: "Tick on this phone" is now "What the phone must allow", the log and the test notification are under Advanced, and there is a search field.

Decided: a reminder the phone hears about late is shown up to 24 hours after its time, rather twice than never, but not in the first sync after logging in (R3.3). The ids of place alerts take the form 1.15.24 gives them, so alerts keep working when the new app replaces the current one.

## 6. Server changes (all additive; PWA and old apps unaffected)

| Change | Why | When |
|---|---|---|
| A key kind `app` (given only by pairing or app login) that may use the session-only routes the app needs (settings, devices, calendar feeds, Home Assistant sharing); password-protected actions stay as they are | native Settings | 6 (reading time zone and reminder time earlier, via the existing `/config.js`) |
| `POST /api/app/weblogin`: the app trades its key for a one-time link that opens a web page logged in | web pages in the app | 5 |
| `?app=native` on the PWA: hide its own menus when shown inside the app | same | 5 |
| Device registration says "native reminders"; the server stops web push to that app's Chrome subscription and can send an FCM wake-up (only when a Firebase key is configured; new optional setting in `wrangler.example.jsonc`) | no doubles, fast delivery | 3 |
| `GET /api/sync?since=` with tombstones | lighter sync | 8, only if measured need |

A schema change gets a new migration file. Every server change comes with tests and stays behind what `CLAUDE.md` asks (i18n keys, `Env` type, example config).

## 7. Risks

| Risk | What we do about it |
|---|---|
| **Double or missing reminders** around the switch (Chrome push next to native) | Server knows which devices are native; tested with a second account before the switch; local alarms are the base, push only wakes the app. |
| **Exact alarms**: Android may refuse exact timing unless the user allows it, and Play has rules for it | Ask once with a plain explanation; without it reminders can be a few minutes late; wake-up push covers most cases. Checked against Play policy in milestone 3. |
| **FCM for self-hosters**: needs a Firebase project per Tick server | Push is an optional module; without it the app syncs every 15 minutes and on opening, and local alarms still fire on time for everything already on the phone. |
| **Changes waiting inside Chrome** at the moment of the update | Last 1.15.x checks and warns; new app syncs first. |
| **Behaviour drifting from the PWA** (repeat rules, time zones, Today) | Golden tests generated from the JavaScript originals; fail the build on any difference. |
| **Two apps to maintain during the build** (fixes to the old native code must reach the reused copies) | Reused classes are copied once per milestone 4 from `main`, with their tests; the director re-checks the diff at every rebase. |
| **Size and speed promises** | Measured every milestone; a dependency that costs more than it gives is dropped. |
| **Play**: new permissions or data (push token, exact alarms), new screenshots | Listed per milestone with the exact Play Console steps; nothing goes to Play without the owner's word. |
| **No phone on the build server** | Screenshot tests for the look; the owner tries each "Tick Next" APK; the app shows its own timings. |
| **Scope**: about 21,000 lines of web UI to redo | Web pages in the app for rare screens; milestones usable on their own; the owner can stop or reorder after each. |

## 8. Decisions for the owner (in Dutch)

**1. Hoe komen meldingen straks binnen?**
*Advies: A.*
- A. De app zet herinneringen zelf klaar op de telefoon (werkt ook zonder internet) én krijgt van de server een seintje via Google (Firebase) zodat iets wat je op de pc of een ander toevoegt meteen doorkomt. Jij maakt daarvoor één keer een gratis Firebase-project aan (ik geef de stappen) en in Play Console komt er een regel bij Data safety. Wie Tick zelf host zonder Firebase krijgt variant B.
- B. Alleen zelf klaarzetten, geen Firebase. Eenvoudiger, maar iets wat buiten de telefoon is toegevoegd of gewijzigd komt pas door na de volgende verversing (hooguit een kwartier).

**2. De stukken die nu al echt Android zijn (widget, Snel toevoegen, plekmeldingen, agenda-kiezer, telefoonagenda's, inspreken): hergebruiken of opnieuw schrijven?**
*Advies: hergebruiken.* Ze zijn getest (347 tests) en de plekmeldingen zijn met veel moeite betrouwbaar gemaakt. Ze gaan wel op de nieuwe gedeelde opslag draaien, dus ze worden sneller en lopen nooit meer achter op de app. Alles wat nu web is, wordt nieuw gebouwd. Opnieuw schrijven kan ook, maar kost ruwweg een derde meer werk en brengt het risico terug dat plekmeldingen weer gemist worden.

**3. Mogen zelden gebruikte schermen voorlopig een webpagina ín de app blijven?**
*Advies: ja.* Het gaat om: agenda koppelen (de uitleg), importeren en reservekopie, verhuizen, account verwijderen, sleutels, beheer (accounts, meldingen), aanmelden/wachtwoord kwijt/demo, de kaart bij plekken en de AI-testfuncties. Alles wat je dagelijks gebruikt wordt echt native. Zo kan de overstap veel eerder; daarna zetten we ze om op volgorde van gebruik. Zeg het als er één bij zit die je meteen native wilt (ik vermoed de kaart).

**4. Hoe wil je meekijken en wanneer stappen we over?**
*Advies:* tijdens het bouwen krijg je na elke mijlpaal een aparte app "Tick Next" die naast je gewone Tick staat (je gewone app blijft zoals hij is). Pas na mijlpaal 6, en op jouw woord, vervangt de nieuwe app de oude: eerst de GitHub-versie op jouw telefoon, daarna de open test in Play. Alternatief: al na mijlpaal 4 overstappen op je eigen telefoon, met de rest nog als webpagina's.

**5. Mag de server een paar kleine toevoegingen krijgen?**
*Advies: ja.* Niets verandert voor de website-versie, de iPhone of oude apps. Het gaat om: de app mag je instellingen lezen en wijzigen, een webpagina in de app openen zonder opnieuw in te loggen, het Firebase-seintje (alleen bij 1A) en dubbele meldingen voorkomen. Zonder deze toevoegingen blijven Instellingen en de zeldzame schermen buiten de app.
