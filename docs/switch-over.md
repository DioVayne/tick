# The switch-over: from the current Android app to the native one

For whoever builds Tick (Q-95, milestone 7 of [native-plan.md](native-plan.md)); not part of the user guide. It says what the current app (`android/app`, 1.15.27, versionCode 55) leaves on a phone, what the native app (`android/tick`) does with each of those things when it arrives as an ordinary update, and how to go back.

**The switch itself only happens on the owner's word.** Until then everything here is asleep: only a build with `-PtickSwitch=on` has it.

## 1. What the current app keeps, and what happens to it

Paths are under `android/app/src/main/java/nl/detussenpartij/tick/` unless they say otherwise. "The same" means: the native app reads the same file, key or name, so with the same package it finds it without doing anything. "Takeover" is [section 2](#2-the-takeover).

### Preferences file `tick` (`Prefs.java`)

| Key (line) | What it is | In the native app |
|---|---|---|
| `base` (26), `token` (52), `userId` (61) | the login | The same (`PrefsAccountStore`): the phone stays linked. What kind of key it is, `keyKind`, only counts for the key it was stored with (`keyKindOf`): after a return there may be another one. The key is not of the kind `app`, see [open points](#5-open-points) |
| `cache` (176), `lastSync` (272) | the open tasks and when they were fetched | Takeover: the first list, before the first sync |
| `outbox` (316) | changes that wait: `done`, `reopen`, `create` | Takeover: into the new outbox, in order, with their own ids and times |
| `pending` (300) | ticks of the widget: task and moment | The same key for the row that stays struck through; takeover: a tick that was sent but not fetched yet is done in the first list too |
| `pendingRemind` (395), `ticked` (370), `outboxNote`, `outboxNoteAt` (378) | the reminder and the rows of ticks of the last seconds, a message for five minutes | Not needed: the undo of a tick is in the new outbox. Removed with the account |
| `pendingLine` (344) | the line the widget last showed | The same |
| `farewell` (111) | logouts the server was not told of: unsent changes and a key that must end | Takeover: finished by the native app (`Farewells`) |
| `logoutSecret` (93) | shared with the web page for `tick://logout` | Not used: the native app has its own logout. Stays for the way back, removed with the account |
| `pairNonce`, `pairNonceAt` (70, 74) | the secret of a pairing link under way | The same |
| `quickDraft` (543), `quickKeepOpen` (534) | what was typed in Quick add, "add another" | The same (the draft only gained a field) |
| `widget_<id>_view` (228), `_list` (239), `_font`, `_spacing`, `_mode`, and the older `fontSp`, `spacingDp` (`WidgetLook.java`) | the settings of each widget | The same |
| `widgetLists`, `widgetListsAt` (251, 255) | the names of the lists, for the widget's settings | Not needed: the lists come from the database after the first sync. Removed with the account |
| `agenda` (556) | appointments for "Pick in your calendar" | Not needed: fetched again |
| `phoneCals`, `phoneCalsDirty`, `phoneCalsSent`, `phoneCalsError` (147 to 168) | the calendars of this phone that go along | The same |
| `locFired` (411), `locSynced` (443), `locRearm` (509), `condInitial` (427) | which place alerts were shown, reported, swiped away | The same: no place alert comes twice |
| `geoSig` (598), `geoIds` (615), `geoFullAt` (675), `netOutside` (658), `geoLog` (643), `arrivals` (496) | the registered places, the safety net, the log, the measurements | The same |
| `roadOn` (566), `roadMode`, `roadModeAt`, `roadRadii` (575 to 585) | "in time while driving" | The same |
| `deviceStatus`, `deviceStatusAt` (684) | what the server was told about this phone | The same |
| `updateCheckedAt`, `updateNotified` (35, 44) | the check for a new version | The same |
| `syncError`, `syncOffline` (280, 294) | how the last refresh went | Not needed. Removed with the account |

### Other files

| What | In the native app |
|---|---|
| `tick_features` (`Features.java` 21): `on`, `voice`, what the server allows | Not read: the first sync asks the server (`ServerConfig`). Until then a feature the server decides about is off |
| `tick_placecheck` (`PlaceCheck.java` 29): the test notification | The same |
| The token of Android Browser Helper (`SharedPreferencesTokenStore.TOKEN`): which browser showed the web app | Takeover: only that browser may hand over notifications ([section 3](#3-reminders-no-one-twice-none-missed)) |
| `files/twa_splash` | A picture of the start screen. Harmless, stays |
| Recordings in the cache folder (`VoiceAdd.java` 131) | Only exist while the window is open; an update ends that window |
| The web app itself: its login, theme, language and own waiting changes | **Lives in Chrome, not in the app.** The app cannot read it, see [open points](#5-open-points) |

There is no database, and nothing about the theme or the language in the app.

### Registered with Android

| What | In the native app |
|---|---|
| Jobs 1 to 7, `.SyncJob` (`SyncJob.java` 27 to 33); 1, 4 and 7 survive a restart | Takeover: cancelled. The native app has 101 to 105 |
| Alarm of the widget, `<id>.REFRESH`, code 3 (`TaskWidgetProvider.java` 82) | The same class, action and code: set again |
| Alarm of "Only when everything is true", code 7 (`CondAllAlarm.java` 22) | The same |
| Alarm of the test notification, `0x71C4` (`PlaceCheck.java` 123) | The same |
| Geofences, code 4, `.GeofenceReceiver` (`Geo.java` 36) | The same; set again after the update from the taken-over list (`BootReceiver`) |
| Driving and cycling, code 5, `.ActivityReceiver` (`Road.java` 60) | The same; Play build: not there, as now |
| Channel `locatie` (`Notify.java` 24), `updates` (`Updates.java` 98) | The same, with what the user chose for them |
| Channel `nietopgeslagen` (`Notify.java` 81) | Takeover: removed, the native app says it in the app itself |
| The channel for the web app's notifications (made by the Browser Helper) | The same name, for what is still handed over |
| Notifications on the screen and their buttons, `.ActionReceiver` (`Notify.java` 104, 112) | The same actions, codes and extras |
| A notification or widget row that opens a task: `.TickLauncherActivity` with `<address>/?app=android&task=…` (`Notify.java` 99, `StartUrl.java`) | Switch manifest: the name leads to the app, which opens that task |
| The widget: `.TaskWidgetProvider`, `.TaskListService`, `.WidgetClickActivity`, codes 0, 1000 + id, 2000 + id (`TaskWidgetProvider.java` 272 to 281) | The same names and codes; drawn again after the update |
| Shortcuts `quick_add` and `phone_settings` (`MainActivity.java` 82, 87), also when pinned | The same ids; the pinned `phone_settings` points to `.MainActivity`, which leads to "Permissions" (Settings › Permissions) |
| A home-screen icon: `.TickLauncherActivity` | Switch manifest: the same name, so the icon stays where it is |

### Components, links and permissions (`android/app/src/main/AndroidManifest.xml`)

| What (line) | In the native app |
|---|---|
| `https://<address>` opens the app (65) | Switch manifest: the same filter. Chrome only hands notifications to an app that can open the addresses of the site ([section 3](#3-reminders-no-one-twice-none-missed)). It has no `autoVerify`, so links go on opening in the browser |
| `tick://settings` (130), `tick://sync` (241), `tick://pair` (147) | Switch manifest: the same links |
| `tick://logout` (257) | Not brought over: the button only exists in the web app inside the current app |
| Share to Tick, `.QuickAddActivity` (154) | The same |
| `.TickDelegationService` (96): the web app's notifications and location | Notifications: the same name, see [section 3](#3-reminders-no-one-twice-none-missed). Location: not needed, there is no web app inside the app |
| `.SetupActivity` (118), `.TickManageDataActivity` (84), the Browser Helper's screens (87, 112) | Not brought over: only the current app itself opens them |
| The window with the web app, when it was open during the update | Chrome keeps it, and the icon would go on bringing back that page instead of the native app. `OldWindow` closes it at the takeover, or at a later round in the background when somebody was looking at it (Android 12: when the screen is off) |
| Permissions (4 to 21) | The same ones, so what was allowed stays allowed. New: exact alarms, which Android 14 and later do not give by themselves; the walk past the permissions asks once |
| Digital asset links (`src/index.ts`, `/.well-known/assetlinks.json`) | Nothing changes: the same package and key |

## 2. The takeover

`core/takeover` in `:core`, only in a build with the switch.

| When | What |
|---|---|
| The database is opened for the first time in a process, by whatever starts the app: a screen, the widget, a job, an alarm, a geofence, a button of a notification, or the update itself (`MY_PACKAGE_REPLACED`) | `TakeOver.into`: everybody who asks for the store waits for it, so nothing is read, drawn or sent before |
| In one transaction | The open tasks, the waiting changes (in order, with their own ids, moments and tick numbers, by which the server knows a repeat), the ticks not fetched yet, whose data it is, and a mark that this was taken |
| After it, may happen twice | Old jobs and the old channel away, the walk past the permissions due, the mark next to the old data |
| Next round that reaches the server | Old logouts are finished (`Farewells`) |

- **Ended half-way:** before the transaction is done nothing of it is there and the next start does it all; after it, only the rest is done again. The old data is only read, until the takeover is certain.
- **Reminders of before** the takeover are written down as shown before the first task is in the database, so none of them rings a second time. One the phone did not know yet (made after the last refresh of the current app) does not ring either when the server had sent it before the takeover.
- **Broken data** is left out per task and per change; the rest goes on. A tick whose text cannot be read is still sent as a tick.
- **Somebody else** used the current app in between (a return, another login there, and forward again): nothing of the person before stays. The current app only takes away what it knows itself, so the takeover does what every other end of a login does (`TickCore.cleaned`: `WebHost.wipe`, `Reminders.wiped`, `SyncHooks.accountWiped`, and the push keys), with `Wiped.taken`: of the file `tick` only the keys the current app does not have go (`Prefs.wipeOwnData`), and places, widgets, calendars and login stay, because those are the new person's already. It comes before the transaction, so an app that is ended half-way does it again.
- **Nobody** is logged in any more after such a return: the tasks and everything else go as after a login the server ended. Only changes that were not sent stay, for the same person; somebody else who logs in is asked about them first.
- **It is not a flag but a mark** of whose data and which queue it was. After a return to the current app (section 4) and a second update, it takes over again, and only what is new.
- **The walk** ("Set up this phone") comes once after the update, only with the steps this phone still misses. On Android 14 and later that is at least "Alarms & reminders". Nothing missing: no walk.

**The build.** `-PtickSwitch=on` on the command line, nothing else (a properties file does not count; `SwitchTest` guards it). It gives the real application id, the name Tick, the current icon colour, `tick://`, a version name of plain numbers and the names in `android/tick/src/switch/AndroidManifest.xml`. Without it the app is Tick Next and reads nothing of the current app.

```bash
# in android/, both variants
./gradlew -PtickSwitch=on testDebugUnitTest assembleRelease                       # GitHub
./gradlew -PtickSwitch=on -PtickPreset=play testDebugUnitTest bundleRelease       # Google Play
```

**The key.** Android only takes an update that is signed with the key of the app that is there. The current app from GitHub has the release key (`OFFICIAL_APP` in `src/assetlinks.ts`, `23:DE:…`), which only GitHub's secrets have. A release build on the owner's server has another one, so it does not install over it, and it is no spare either. For the trial, and for the spare on the day itself (the same workflow with 2.0.0, before the tag), the branch `feature/overstap-proef` has the workflow `android-trial.yml`: it builds the switch-over and the return build with the release key, checks package, numbers and fingerprint, and leaves them encrypted with the run, never as a release. It stays on that branch.

## 3. Reminders: no one twice, none missed

**What would go wrong.** The web app inside the current app has a push subscription in Chrome. The server does not know that it belonged to the app, and nothing in `src/` removes it: it only goes when the browser says it is over (404 or 410), when the user switches notifications off, or as the oldest of too many. After the update everybody with notifications on would get every timed reminder twice, from the app and from Chrome, for as long as that subscription lives (no end), and shared tasks, overdue tasks and triggers twice as soon as Firebase works.

**What is built.** Chrome does not show those notifications itself: it hands them to the app, by the service `.TickDelegationService`. The native app keeps that service (written out, no library) and decides (`BrowserNotes`):

| Notification | Shown? |
|---|---|
| Nobody is logged in, or the login of the old app has ended since the takeover | No |
| From another site than the Tick of the login, or without a name the browser gives | No |
| A reminder at a time, after the takeover, and reminders are on in the app | Not again: the app rings it itself, also without a connection |
| A reminder at a time from before the takeover, or of a task this phone does not know | Yes |
| Anything else (shared, overdue, trigger) while this phone has no Firebase address | Yes, as now |
| Anything else once it has one | Not again: the server sends it there too |

**Whose it is.** What Chrome hands over does not say for whom it is, and its subscription stays when somebody logs out. So the takeover writes down which login the old app had (`nextBrowser` in the file `tick`: address and user id, `AccountStore.browserOwner`), and only while that login lasts anything is shown:

| What happens | The mark |
|---|---|
| Takeover, also again after a return to the old app | Set to who is logged in there |
| The server says whose an old login without a user id is | Gets the user id |
| "Log in again to open this page": a new key for the same person | Stays |
| Logging out, also without a connection; a key the server ended; somebody else logs in; nobody can say whether it is the same person | Gone for good, also when the same person logs in again later |

It goes in the same step in which the login ends, before anything else (`Sessions.end`). Because the app may ask the server first (up to 8 seconds), it looks again right before showing, in one step that a logout waits for. A logout takes away what stands there, also Chrome's.

**A trigger of Home Assistant** (`hatrigger-<id>`) goes through `Reminders.byTrigger`, as its push does: when Chrome's is shown, the time of that task that has passed counts as shown and does not ring as well. When it is not shown, the late reminder comes. With a Firebase address Chrome's is left out because the push says it; the time of the task waits a few seconds for that push, and rings when it does not come.

- One task has one notification here too (`TaskNotes.handedOver`): what Chrome hands over keeps Chrome's name, because Chrome looks for it, and the app's own of that task goes; the next one of the app takes Chrome's away. What the current app left standing goes the same way, and when the task is ticked or deleted.
- Chrome looks for the service only in an app that can open the address of that Tick, so the switch manifest has that filter. Without it Chrome shows everything itself.
- Chrome takes every answer for granted: one that is missing (the icon as a picture) makes Chrome itself stop. `SwitchTest` has the calls.
- Only the browser the current app used is answered, by its signature.
- Chrome is told truthfully whether notifications are allowed. It keeps its subscription, so after a return everything is as before.
- **Not built: ending Chrome's subscription after a logout.** Answering "not allowed" would do it (Chrome blocks the site and unsubscribes, and the server drops the row at the next push). But Chrome only asks the app again once per run of Chrome (`InstalledWebappRegistrar`): after a return to the old app notifications stay blocked, with the hint that the phone does not allow them, until the phone or Chrome is restarted. Tried on 31-12-2026. So the subscription stays, and what comes in by it is not shown.
- **Still twice:** somebody who allowed notifications for Tick in Chrome itself, as a website, next to the app. That is so today as well. Switching them off in Chrome ends it.

**A server change is not needed.** To clean up later, compatible with old apps: (1) `push_subscriptions` gets a column `key_id` (new migration); (2) `POST /api/push/subscribe` takes an optional `app` number, which the last 1.15.x puts in its start address and the web app sends along, and which `POST /api/pair/redeem` stored with the key; (3) when a key registers a Firebase address (`POST /api/push/fcm`), the subscriptions with that `key_id` go. It would only help people who had that last 1.15.x, and it would take the way back their notifications, so not before nobody goes back.

## 4. The way back

Android refuses an older version over a newer one. So the way back is a **return build**: the code of the current app, unchanged, with a higher number than the native app.

**What the native app does for it** (`WayBack`): it keeps the old data up to date in the old form: the waiting changes within seconds, the list with them and every 15 minutes. The login, the widgets, the place alerts and the calendars are the same data in both apps.

| Not sent yet at the return | What happens |
|---|---|
| Ticks, reopened tasks, new tasks | The return build sends them |
| Other changes (an edit, a move, a deletion, a list, people, files, triggers) | **Not sent.** They stay in the native app's database and are sent when the native app comes back. When the phone is online there are none |
| Seen again | "Add another" and the settings of the widgets stay; appearance and Features of the native app do not exist in the current one |

After the return the web app is in Chrome with its own login, as before the update. If that login has ended in the meantime, it asks once.

**Version codes.** The trials of the switch-over on a real phone used 1017 to 1022 (1.99.0 to 1.99.5, a trial and its return build in turn). So 2.0.0 and every build after it get a version code **above 1022**, or Android refuses them on a phone that had a trial; the return build of 2.0.0 comes above 2.0.0.

**The steps**, `N` = higher than the last native version code, `X` = higher than its version name:

```bash
# 1. The code of the current app in a folder of its own (its last tag, or main before the switch)
git worktree add /srv/dev/wt/return android-v1.15.27 && cd /srv/dev/wt/return
cp <this repository>/android/{local,tick,play}.properties android/    # never commit these
# (only right for an app signed with that key; for the app from GitHub: the workflow, see "The key" above)
# 2. Only the number
sed -i "s/versionCode 55/versionCode N/; s/versionName '1.15.27'/versionName 'X'/" android/app/build.gradle
cd android
# 3a. GitHub
./gradlew :app:testDebugUnitTest :app:assembleRelease
# 3b. Google Play
./gradlew -PtickPreset=play :app:testDebugUnitTest :app:bundleRelease
```

- **GitHub:** publish the file as `Tick.apk` under the tag `android-vX`. The native app looks once a day and says that there is a new version; "Check for updates" finds it at once. The user downloads and installs it as always.
- **The tag goes on a commit made from `android-v1.15.27`, never on `main` after the switch-over.** GitHub builds with the workflow of the tagged commit: there that is the current app, on `main` it is the native one. The check for a new version on the server (`src/appupdate.ts`) also looks at the tagged commit.
- **Google Play:** upload the bundle as a new release in the open test, with the declarations of the current app (location text and video, and Data safety without the Firebase address). Google reviews it; that is the slow part and nothing here can shorten it. Phones update by themselves after it.
- **The native app again after that:** another build with a number above `N`.

**How long it takes**, measured on the server `think` in December 2026: building the return build from scratch 43 seconds (own) and 9 more for the Play variant, installing it over the native app under a second, and it was linked with its widget and list at the first look, a few seconds later. That was a debug build. The signed release build, the upload and the review by Google were not measured.

### What was tried

With builds of our own (one debug key, a local server, invented people): 1.15.27, linked, then the switch build, then the return build (2.0.1, versionCode 1100), then a newer switch build (1200).

| | Android 16 | Android 12 |
|---|---|---|
| Update without a connection and without opening the app: login, widget and its settings, waiting ticks (one of a repeating task) and a new task; later sent, each once | Yes | Yes, and a half-typed task in Quick add |
| Place alert after the update, app never opened | Yes | Not tried |
| Reminder at a time after the update | Once | Once, also when Chrome says it too |
| Update with the web app open; the old window | Yes | Not tried |
| Restart of the phone after the update, app never opened | Yes, the reminder rang | Not tried |
| The walk, with exactly the missing steps, once | Yes | Nothing missing, no walk |
| Log in again for a page of the Tick, with a change waiting | Yes, it was sent first | Not tried |
| Return build: linked, widget, place alert, waiting ticks and new tasks | Yes | Play variant only |
| Return, a new task there, and forward again | Yes, each once | Not tried |
| Play variant, there and back | Yes | Yes, linked to an address of one's own, which stays |
| Notifications handed over by the real Chrome | Not tried | Yes |

The takeover itself took 0.05 to 0.8 seconds with a few tasks and 0.6 seconds with 400.

## 5. Open points

| Point | What it means | Who |
|---|---|---|
| **Changes waiting inside Chrome's copy of the web app** | The app cannot read them. Nothing is lost at once: they stay in Chrome and are sent when that person opens their Tick in the browser with a connection. But nobody tells them. A last 1.15.x could: the web app tells the app how many changes wait (`tick://sync?waiting=n`, a small change in `public/` and in `android/app`), the app keeps that number, and the native app says once after the update "Open Tick in your browser once, n changes are still waiting there". Not built | Owner decides |
| **The key of the current app is not of the kind `app`** | The server gives such a key no web pages, no settings of the account and no background photo. So until that person logs in once more: no background photo behind the lists, the pages of Settings that come from the Tick and the settings of the account cannot be opened or changed. On a Tick whose server does not have the map without a login (`openMap` in `GET /api/hello`) there is also no map when choosing a place; with it the map is there at once. Everything else works: tasks, changes, widgets, place alerts (also setting one, by search, favourite or "My location"), calendars, reminders. Each of those places says so and has the button "Log in again", and after the switch-over a card above the lists asks it once ("Log in" / "Later"). Logging in again loses nothing. How: "The login of before the switch-over" in [ARCHITECTURE.md](../ARCHITECTURE.md) | Nobody; what an old key may do is on purpose |
| **Theme and language of the web app** | Lived in Chrome or on the account. The native app follows the phone until something is chosen | Nobody |
| **Features the server decides about** are off until the first refresh | Seconds after the first start with a connection | Nobody |
| **`FCM_APPS`** on both Ticks must list the real application ids, not only those with `.next` | Otherwise no push after the update | Owner, with the Firebase steps |
| **`src/appupdate.ts`, `.github/workflows/android-release.yml`** read and build `android/app` | At the switch they must point to `android/tick` with the switch | Manager |
| **Removing it** | `core/takeover`, `TickDelegationService`, `OLD_WIPED` and the old data can go once nobody comes from 1.15.x or goes back any more | Later |

## 6. What to try with a key that is not of the kind `app`

A login made by the current app is one. Try each of these after a switch-over, once **before** logging in again and once after it. "Everything else works" was written here before anybody had opened the place chooser with such a key: it had no map and said nothing (found by the owner on 2026-12-31).

| Where | Before logging in again | After it |
|---|---|---|
| The card above the lists | There once; "Later" makes it go for good, also after a restart | Gone by itself |
| Choosing a place, of a task and of a new task, on a Tick with the map without a login | The map, at once; the card above the lists does not speak of the map | The same map |
| The same on a Tick without it | A sentence and "Log in again" where the map is; search, favourites, radius and "My location" work | The map, with the place, radius and arrival or leaving that were chosen; the new task is still there |
| Editing a favourite place | As choosing a place | The map |
| Background photo | None behind the lists; the row and the page say why | Behind the lists, without a new start |
| Every page of Settings that comes from the Tick | "Log in again to open this page" with the button | Opens |
| Settings of the account | One card above them; nothing can be changed | Can be changed |
| Linked devices, days of Tidy up | "Log in again" with the button | The list; can be changed |
| Calendars of this phone | Still sent; "doesn't count as busy" asks to log in, a calendar of another device is removed on the page Linked calendars | Still sent, each once |
| Changes waiting without a connection, place alerts, notifications the browser hands over | Work | Sent once; still there |
