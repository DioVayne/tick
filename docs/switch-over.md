# The switch-over: from the current Android app to the native one

For whoever builds Tick (Q-95, milestone 7 of [native-plan.md](native-plan.md)); not part of the user guide. It says what the current app (`android/app`, 1.15.27, versionCode 55) leaves on a phone, what the native app (`android/tick`) does with each of those things when it arrives as an ordinary update, and how to go back.

**The switch itself only happens on the owner's word.** Until then everything here is asleep: only a build with `-PtickSwitch=on` has it.

## 1. What the current app keeps, and what happens to it

Paths are under `android/app/src/main/java/nl/detussenpartij/tick/` unless they say otherwise. "The same" means: the native app reads the same file, key or name, so with the same package it finds it without doing anything. "Takeover" is [section 2](#2-the-takeover).

### Preferences file `tick` (`Prefs.java`)

| Key (line) | What it is | In the native app |
|---|---|---|
| `base` (26), `token` (52), `userId` (61) | the login | The same (`PrefsAccountStore`): the phone stays linked. The key is not of the kind `app`, see [open points](#5-open-points) |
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
| Shortcuts `quick_add` and `phone_settings` (`MainActivity.java` 82, 87), also when pinned | The same ids; the pinned `phone_settings` points to `.MainActivity`, which leads to "What the phone must allow" |
| A home-screen icon: `.TickLauncherActivity` | Switch manifest: the same name, so the icon stays where it is |

### Components, links and permissions (`android/app/src/main/AndroidManifest.xml`)

| What (line) | In the native app |
|---|---|
| `https://<address>` opens the app (65) | Not brought over. The filter has no `autoVerify`, so since Android 12 (the oldest the native app runs on) these links open in the browser already |
| `tick://settings` (130), `tick://sync` (241), `tick://pair` (147) | Switch manifest: the same links |
| `tick://logout` (257) | Not brought over: the button only exists in the web app inside the current app |
| Share to Tick, `.QuickAddActivity` (154) | The same |
| `.TickDelegationService` (96): the web app's notifications and location | Notifications: the same name, see [section 3](#3-reminders-no-one-twice-none-missed). Location: not needed, there is no web app inside the app |
| `.SetupActivity` (118), `.TickManageDataActivity` (84), the Browser Helper's screens (87, 112) | Not brought over: only the current app itself opens them |
| Permissions (4 to 21) | The same ones, so what was allowed stays allowed. New: exact alarms, which Android 14 and later do not give by themselves; the walk past the permissions asks once |
| Digital asset links (`src/index.ts`, `/.well-known/assetlinks.json`) | Nothing changes: the same package and key |
