# Settings

Everything is under **⚙ Settings** in the sidebar (on a phone: **More** in the bar at the bottom, then **⚙ Settings**). On a phone or tablet the quickest way is the **⚙ gear** at the top right, between search and the light/dark button: one tap opens Settings, and the gear stays blue while you are there (tapping it again does nothing). On a computer the gear isn't there, because Settings is always in the sidebar; in driving mode it is hidden too. Your name at the top of the sidebar is a shortcut to **Account**: tap it and Settings opens with that part already open. Some settings belong to **this device** only, some to **you** (all your devices), and a few to the **whole Tick** (administrator only). This page follows Tick in the browser; the [Android app](#in-the-android-app) has the same settings, ordered in its own way and sometimes under another name. Offline, the settings page opens but shows the last known values for what can only change online.

## What's new
At the top of Settings: what changed in Tick recently, per version (named after the day it went live), in a few short sentences, so you don't have to visit the website. While there is something you haven't seen yet, a dot shows next to **Settings** in the sidebar (on a phone or tablet: also on the menu button and the gear) and next to **What's new**. Opening it removes the dot on all your devices. A new account starts without a dot: only versions after you signed up count as new.

## Display (this device)
- **Language:** automatic, English or Nederlands; one tap switches. Error messages and the login page on this device follow it too. Notifications come in the language of the device they go to.
- **Theme:** automatic, light or dark. Automatic follows your device. On a phone or tablet the button at the far top right, next to the gear, switches straight away: a **moon** on a light screen (tap for dark), a **sun** on a dark screen (tap for light). That tap saves light or dark here, also when the theme was automatic; pick **Automatic** here to follow your device again. Like the gear, the button isn't there on a computer or in driving mode.
- **Color theme:** default or *Retro 70s*, each in light and dark.
- **Text size** and **space between tasks.** An example task changes along.
- **Background photo** (when attachments are set up): one photo for all your devices; another device picks it up after you open Settings there.
- **When you tick off** (you, on all your devices): what you see when you tick off a task. **Confetti** (the default), **Critters** (one of 150 little creatures on a coin), **Pixel party** (one of 150 short pixel animations) or **Nothing**. Each time you get a random one; it pops up from the box and disappears by itself, without getting in your way. **Try it** shows your choice right away. When your device is set to reduce motion, a critter just appears and fades without moving, and Pixel party and confetti stay away. Changing it needs a connection.
- **Driving mode** (you, on all your devices): on by default. See [Driving mode](driving-mode.md).
- **Show Tidy up** (you, on all your devices): on by default. Off hides Tidy up in the bar at the bottom of your phone, the orange button, the sidebar item and the card next to your list. See [Tidy up](tickmanager.md).

## Places
Your favorite places: add, edit, delete. See [Places](places.md#favorite-places).

## Calendars
Shown when linked calendars are switched on for your Tick. See [Linking your calendar](calendar.md).

## Notifications
- **Notifications on this device** (this device): on or off for this browser, with **Send test notification**. While notifications are off here, the button reads **Turn on and send test notification**: it turns them on first. If they are blocked, a hint says where to allow them. In the Android app the phone gives the permission: when notifications for Tick are blocked, a hint says where to turn them on: your phone's Settings › Apps › Tick › Notifications, with *Allow notifications* and every category below it on. Come back and tap the button again. On an iPhone, add Tick to your home screen first (see [iPhone and iPad](iphone.md)).
- **Daily reminder for overdue tasks** (you, on all your devices): on or off, and its time. See [Reminders](reminders.md#overdue-tasks).
- **Counter on the icon** (this device): the number of tasks due today, overdue included; red when something is overdue. The same number is on the **Today** button in the bar at the bottom of your phone; off removes both, the [Today](tasks-and-lists.md#today) screen stays.

## Time
- **Time zone** (you), with a button to take the zone of this device. Changing it keeps your reminders at the same clock time in the new zone. All times in Tick are shown and picked in this zone, also when your device is set to another one (when you travel, for instance): *Today*, *Tomorrow*, overdue and the calendar follow it too. Travelling for a while? Change the zone here, or use the button.
- **Reminder without a time** (you): used when you only pick a date. 09:00 by default.
- **When does a task expire?** (you): *After 04:00* by default. A repeating task set to **and** (for example *daily from 18:00 and when I get home*) that is still waiting at that time skips the missed time and waits for the next one. Not at midnight, so a late evening still counts. Working nights? Pick a time that fits your day. See [Combining time, place and trigger](combining-conditions.md#a-missed-day-lapses).
- **Week starts on** Monday or Sunday (you).

## Account
Your name and email address, change your **Password** (type the new one twice; the eye button shows what you typed), **Log out on all other devices** (logs out your other browsers; you stay logged in here; phones and links with a key keep working until you revoke their key under [Advanced](#advanced)) and **Log out here only** (that login ends on the server too, so it can't come back; your other devices stay logged in). Logging out here first sends the changes that are still waiting; if some can't be sent, Tick asks before it logs out, because they would be lost. Without a connection you stay logged in and your reminders keep coming. In the Android app, **Settings › Account › Log out** logs out the phone itself: see [Logging out on this phone](android.md#logging-out-on-this-phone). In a browser, also Chrome on that same phone, it only logs out the browser. Other tabs with Tick open follow when you log out or switch accounts.

- **Changing your email address** also stops any unused link to choose a new password or to confirm your address: it was for the old address. It asks for your current password: when you type a different address, a password field appears under it. Only the name, or the same address in other capitals, needs no password. The administrator of a Tick without a password of their own uses the login password from the setup.
- **Changing your password** and **Log out on all other devices** also stop what is still open outside a login: a [moving code](moving.md) you made, and any unused link to choose a new password. The same happens when you choose a new password through such a link (**Forgot password?** or a link from the administrator). Your keys and linked phones keep working until you revoke them.

**Delete account** erases everything in your account: tasks and subtasks, places, attachments, your background photo, settings, keys, linked devices and notifications. You confirm with your password, and it can't be undone. Shared lists pass to another member. Tasks you shared on their own disappear for the others too; copies stay. Your data is removed from Tick right away. Backups are erased automatically within 30 days. On an open Tick, a report you made or that was about you stays as an anonymised record, without your name, email address or note (see [Reporting and blocking](reporting.md#when-an-account-is-deleted)). Afterwards you are logged out and see a confirmation on the login page. Want to keep your tasks? Download a backup first (see [Data](#data)).

The administrator can't delete their own account, so a Tick never ends up without an administrator.

The same steps are on a public page, `/delete-account` on your Tick's address (for example `https://tick.example.com/delete-account`), which works without logging in. It also explains how to delete only some of your data (tasks, lists, attachments, places, linked phones and keys) and keep your account, and it tells people who can't log in whom to email: the address in `ADMIN_CONTACT`.

## Devices
This browser, your other browsers with notifications, and your Android phones with when they were last seen and whether notifications and location work, with a hint when something is off. **+ Link Android phone** is here too: normally not needed, because logging in on the phone links it automatically. On an Android phone in the browser there is also **Connect the Android app**, which opens the Tick app and connects it to this Tick. Opened this way, the app first asks whether to connect (*Connect this phone again?* if it was already connected): it then uses the account you are signed in with. Only say yes when you started this yourself; a link from someone else could otherwise connect your phone to their account. When you sign in inside the app itself, it connects without asking.

**Lost a phone?** Revoke its key under [Advanced](#advanced) → **Keys**: the phone can then no longer reach your tasks on Tick. Logging out on other devices or changing your password does not do that. Sharing doesn't stop with it either: if you share something, Tick then shows with whom, so you can remove anyone you don't know (see [Sharing](sharing.md)).

## Accounts (administrator)
How many accounts this Tick has and how many were active this week, with **All accounts** and **+ Invite someone**. **All accounts** opens a page of its own with everyone on this Tick: search by name or email, sort (name, newest account, last seen, most tasks, most devices) and group (no groups, by activity or by signup month); this device remembers your choice. Each account shows its email, when it was created and last seen, and counts only: open and done tasks, devices (app and browser) and shared lists. You never see the content of someone's tasks. **+ Invite someone** and **Reset link** make one-time links (see [Sharing](sharing.md#accounts)). Deleting an account erases all of that person's data; a shared list they own goes to the member who has been in it longest, and a list without members disappears.

## Data
- **Backup of all your tasks** (**Download**): a file with your own tasks and places (completed tasks included). Not included: settings, keys, tasks others shared with you, and the files of attachments.
- **Restore a backup** (**Choose file**): shows what is in the file first, then merges by task: tasks in the file overwrite the same task here and deleted ones come back. Nothing is deleted. Sharing doesn't change: a task from a shared list you deleted comes back for you only, and a task that is in a shared list now stays in that list.
- **Get tasks from TickTick** (**Import .csv**): upload the CSV of a TickTick backup. Importing the same file again skips what is already there and keeps your changes. A row with a date Tick can't read is still imported, without that date.
- **Get tasks from another app** (**TickTick** or **Todoist**): pick the export of your old app. You see a preview of what comes in first, and **Undo last import** moves the whole import to the trash again. Repeats, notes and priority come along where Tick can. See [Moving from another app](importing.md).
- **Storage** (only when attachments are set up): how much room your photos and files take, and the limit if your Tick sets one (`MAX_ACCOUNT_MB`). When it is full, delete some attachments to make room.

## Advanced
- **Keys:** for the Android app (*full*) and automations (*inbox*). A key is shown once; revoke it here and it stops working at once. If you share lists or tasks, Tick then shows who with, because sharing goes on without the key. A phone or automation key can never change your password, settings or other keys.
- **Default language** of this Tick (administrator): for the fallback webhook and devices without a language.
- **Demo without an account** (administrator, only when the Tick offers a demo): off, or how long a demo lasts, and how many are running. See [Trying Tick without an account](demo.md).
- **Fallback webhook:** see [Integrations](integrations.md#fallback-webhook).

## Update Tick
Shows which version you have: *Tick of* the date of the newest version in [What's new](#whats-new). **Check for updates** looks for a newer Tick right away. Is there one, then **Reload now** starts it; otherwise you see *You have the latest version*. Offline it asks you to try again once you're connected.

The Android app has a version of its own, under **Settings › Help › About Tick**:
- **Google Play version:** Google Play updates it.
- **GitHub version:** **Settings › Help › Check for updates** compares your app with the newest release on GitHub. Is there a newer one, then **Download** gets it; install it over the old app and your tasks stay. See [Android](android.md#getting-it).

## In the Android app
The app has a page per subject. The line under each name says how it stands now, for example *Overdue tasks at 09:00* or *2 calendars*. A calendar that is in Tick twice counts once.

| Page | What is in it |
|---|---|
| **Account** (the row with your name) | Name, email and password; Devices; Import and backup; refreshing; Log out |
| **Display** | Theme, text size, color theme, space between tasks, background photo, language |
| **Notifications** | Overdue tasks, reminder without a time, *Counter at Today*, a test notification, *Is a notification not coming?*, *Use notifications* |
| **Places** | *Use location notifications*, your places, on time on the road, driving mode, the log of location notifications |
| **Calendars** | Calendars on this phone, and *All calendars in Tick*: colors, blocking or informational, linking one with its address |
| **Tasks** | When you tick off, *Tidy up* (tap the words for the days and the lists), *Keep Quick add open* |
| **AI features** (when your Tick has them) | A switch for each AI feature, and how much of today's AI budget is used |
| **Widget** | *Use the widget*, *Add the widget*, and the settings of each widget |
| **Date and time** | Week starts on, when does a task expire, time zone |
| **Permissions** | What your phone allows, one row for each, battery included. Tap a row to change it |
| **Advanced** | Home Assistant, keys and webhook, turning features on or off, managing this Tick (administrator) |
| **Help** | Help, What's new, the version of the app, app updates (GitHub version) |

What this Tick or this version of the app does not have is not there either. At the bottom of a page, next to the **ⓘ**, stands whether something counts on this phone only or on all your devices. Pages that come from your Tick, such as *Name, email and password*, *Import and backup* and *All calendars in Tick*, open inside the app and need a connection. If one asks you to log in again, do that once in the app. *Manage this Tick* opens in your browser.

**Find a setting**, at the top, searches all pages at once. Type a word, for example *dark* or *battery*; an everyday word, a small typing mistake or the name a setting had before works too. Tap a result and the app opens that page, at that setting. Something you switched off yourself is found as well.

### When the phone does not allow something
Tick needs a few permissions of your phone. When one is missing for something you use, the app says so in three places:
- **An orange dot on the ⚙ gear**, on every screen with the gear. Tap it.
- **This still has to be turned on**, at the top of Settings: what goes wrong, and one button to solve it. **Allow** asks you right away; **Open phone settings** takes you to the right page of your phone, because Android does not let Tick ask there. Once it is solved, it goes away by itself.
- **A line on [Today](tasks-and-lists.md#today)**, when you have an open task with a reminder: *Reminders do not come through* (notifications are not allowed) or *Reminders may come late* (*Alarms & reminders* is not allowed). **Turn on** solves it, or opens Settings when more than one thing is missing. **✕** hides the line until something changes; the dot stays.

Location only counts when you use it: when you have a saved place, or an open task with a place. For the battery you can also choose **Leave it**: Android may then keep slowing Tick down, and the app no longer warns you about it. **Permissions** still shows it.

What you turned off in Tick yourself is not a warning: no dot, and nothing at the top of Settings. When you turned off notifications, the row **Notifications** in Settings does say *Off on this phone*.

### AI features
Only when your Tick has them. Each feature has a switch, and it counts **on this phone only**: your other devices keep theirs. Below the switches a bar shows how much of today's budget is used, for example *21% of today used*, and when it is full again. All AI features share that budget. *Tidy up with AI* works once *Tidy up* is on. *Speak tasks* also needs the microphone; the phone asks for it the first time. The Google Play version has no *Speak tasks*.

### Use notifications
**Notifications › Use notifications**, the last switch on that page, turns off all reminders on this phone, and what your Tick sends to it (such as overdue tasks, shared tasks and Home Assistant). It asks first: *Turn off notifications?* Your other devices still get everything, and your times stay as they are. Location notifications have a switch of their own: **Places › Use location notifications**.
