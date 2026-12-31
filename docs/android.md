# Android app

The Android app is Tick made for your phone. It adds what a web app cannot do: [place reminders](places.md), a home-screen widget, quick add, and reminders that your phone rings itself, also without a connection. It works by itself: you need no Chrome or other browser for it. Your tasks are the same as in the browser.

The app needs Android 12 or newer. On an older phone you can't install it; use Tick in the browser there.

## Getting it
On your phone, [download Tick.apk](https://github.com/DioVayne/tick/releases/latest/download/Tick.apk) and open it (Android asks to allow installing from your browser). On first start, type the address of your Tick and log in with your email address and password. Building the app yourself is in [SETUP.md, step 10](../SETUP.md#10-optional-android-app).

The app checks GitHub once a day for a new version and notifies you; **Settings › Help › Check for updates** checks right away. Nothing is downloaded until you tap.

There is also a Google Play version (package `nl.ticktodo.app`, in testing). It starts on app.ticktodo.nl, the hosted Tick. For your own Tick, tap **Other address** on the login screen and enter its address; the address step also has a link back to app.ticktodo.nl. The next time you log in, the app starts with the address you used last. Moving your tasks along is in [Moving to another Tick](moving.md). Play keeps it up to date, so it has no GitHub update check. It also leaves out [On time on the road](#on-time-on-the-road), and **Turn off battery restriction** opens the app's settings (choose *Battery*, then *Unrestricted*) instead of asking directly. The two versions are separate apps and can be installed side by side; use one of them.

### Coming from an older version
Version 2 comes as a normal update: you stay logged in, and your widgets and their settings stay. Two things to do once:
- **Allow "Alarms & reminders"**, so reminders ring on the minute: see [Setting up your phone](#setting-up-your-phone).
- **Log in again** when a page in Settings asks for it, for example *Name, email and password* or *Import and backup*. What you changed on the phone is sent first.

## Setting up your phone
The first time you log in, **Set up this phone** walks you past what Android has to allow: notifications, *Alarms & reminders*, location and battery use. Each step says what it is for, and you can skip it. Your location stays on the phone. Logging in as someone else clears the previous person's data from the phone.

For place reminders, allow location **all the time**. For reminders on the minute, allow **Alarms & reminders**; without it they can come late, up to an hour when your phone has been lying still.

**Settings › Permissions** shows what is allowed and what is not, with a button to change it. The shortcut **Phone settings** (press and hold the app icon) opens it too. **Settings › Account › Devices** shows for each of your phones whether notifications and location work.

## Settings in the app
Settings starts with a search field, **Find a setting**, and a row per subject. The first row carries your name and opens *Account*; then come *Display*, *Notifications*, *Places*, *Calendars*, *Tasks*, *AI features* (when your Tick has them), *Widget*, *Date and time*, *Permissions*, *Advanced* and *Help*. The line under each name says how it stands now. What is on each page is in [Settings](settings.md#in-the-android-app).

**An orange dot on the ⚙ gear?** Then your phone does not allow something Tick needs, for example notifications. Tap the gear: **This still has to be turned on**, at the top of Settings, says what goes wrong and has a button to solve it. When your reminders suffer from it, a line on [Today](tasks-and-lists.md#today) says so too. More about this, and about **Leave it** at the battery, is in [When the phone does not allow something](settings.md#when-the-phone-does-not-allow-something).

A few pages come from your Tick and open inside the app, such as *Name, email and password*, *Import and backup* and *Keys and webhook*. They need a connection. *Manage this Tick*, for the administrator, opens in your browser.

### Battery saving
To save battery, Android can hold Tick back in the background. Place notifications can then come late or not at all, the widget may not refresh, and reminders can come late. **Settings › Permissions › Battery** says whether Android may slow Tick down. **Turn off battery restriction** (there while it may) fixes the main switch. Below it, **Battery settings on your …** lists the steps for your brand of phone (Samsung, Xiaomi, Redmi and POCO, OnePlus, Oppo and realme, vivo, Huawei and Honor, or other): some brands have extra settings, such as Samsung's *Deep sleeping apps* or Xiaomi's *Autostart*, that the main switch does not cover. Fine with it as it is? Choose **Leave it** at *Android slows Tick down*, at the top of Settings, and Tick no longer warns you.

## Calendars on your phone
**Settings › Calendars** lets Tick use the calendars that are already on the phone, without an iCal address: under *On this phone*, tap **Use calendars on this phone**, allow *Calendar* and turn on the calendars you want. The app sends their appointments (title and times, next 6 weeks) to your Tick about every 15 minutes, so they also show on your computer. It only reads and never changes your calendar. More in [Linking your calendar](calendar.md#calendars-on-your-phone-android-app).

## The widget
Add the Tick widget to your home screen. Each widget has its own settings (they open when you add it, or long-press the widget and choose its settings; **Settings › Widget › Widget settings** asks which widget first). You choose:
- what it shows: all tasks, *Today and overdue*, or one list;
- the layout: **Automatic**, **Compact** or **Roomy**;
- text size and line spacing.

So a small shopping list and a big day overview can sit side by side, each looking its own way. A preview at the top of the settings shows the widget with a few example tasks and changes as you move the sliders.

**Compact** shows one title line per task (two on a narrow but tall widget, such as 3 columns by 3 rows), with a thin line between the tasks and without icons, so a lot fits in a small widget. **Roomy** shows each task as a white card on a lightly tinted widget (in dark mode: a lighter card on a dark widget), titles on two lines, more details under the title, a little more space and headings between groups: *Overdue* and *Today* in a *Today and overdue* widget, *Pinned* and *Other tasks* in other widgets (only when there are pinned tasks). The order of the tasks is the same in both. **Automatic** picks by size: Roomy from about 4 columns wide and 3 rows high, Compact when the widget is smaller; resize the widget and it switches by itself. The circle sits close to the edge with a little room around it; a tap just next to it opens the task. The widget follows your phone's light or dark mode right away.

Tick tasks off right there: tap the circle. The task stays in its place for 6 seconds, struck through, with an **Undo** button; tap it to put the task back (a repeating task goes back to the date it had). On a narrow widget **Undo** is a small arrow (↶), so you can still read which task you ticked off. After that the task disappears. Because the row keeps its height and the list doesn't move during those seconds, you can tick off several tasks in a row without hitting the wrong one. Tap a task's title to open it in the app, tap the header to open the app on that list, and add a task with **➕** (it goes into the widget's list). A widget on one list follows that list when you rename it, at the next refresh. The widget can be resized.

A widget holds up to about 100 tasks. If you have more, the last line says how many are left, for example *84 more in Tick*; tap it to open the list in the app.

**What a row shows.** The title comes first. On the right of the title line:
- the list, in widgets with *All tasks* or *Today and overdue*, as a small label in the list's color. Tasks in *Inbox* have no label. On a narrow widget the list moves to the line under the title, so the title keeps its room;
- the reminder, as short as possible: *17:30* today, *yesterday* or *tomorrow*, the day (*Sat*) within a week, otherwise the date (*12 Dec*). Overdue is red and bold. Open the task for the exact date and time.

Under the title, the widget only shows what helps you decide what to do next; open the task for everything else:
- who is doing it, for a task in a shared list that someone else took on, for example *Sam is doing this*;
- in Roomy also: how many subtasks are still open (*3 subtasks open*), who a shared task is shared with (*Shared with Sam*, or *Shared with Sam and 2 others*), and on a wide widget small icons for repeat, place and a [Home Assistant trigger](home-assistant.md) the task is waiting for (the lightning bolt).

A task with none of these has no second line, so more tasks fit. When the line under the title is too long, the end is cut off first.

**Messages at the top.** Normally the widget shows only your tasks. A line at the top appears only when something needs you, and you can tap it:
- *Log in to see your tasks* (you are not logged in on this phone): opens Tick to log in;
- *No connection* (after you refreshed and it didn't work) or *Not updated: server error …*, with *try again* on the right: tap to refresh right away;
- *2 changes waiting for connection*, with *try again* (see below);
- *Nothing planned for today* (or *Nothing to do* / *Nothing in this list*), with *Add a task*: opens quick add.

**Refresh** (the round arrow at the top): a short message at the bottom of the screen says *Refreshing…*, and a few seconds later *Up to date ✓* or what went wrong (for example no connection). If the server takes longer, Tick keeps trying in the background and shows the result in the same kind of message.

When the list hasn't been updated for more than an hour, a small *Updated 14:05* shows at the top. The time of the last update is also read out with the refresh button (for screen readers).

### Without a connection
The widget keeps working offline. It shows the tasks from the last update; ticking off, **Undo** and adding a task with **➕** are saved on the phone first and sent as soon as there is a connection again. A task you ticked off stays hidden and a task you added shows up at once, also before Tick has them. While changes are waiting, the line at the top of the widget says so, for example "2 changes waiting for connection", with *try again*; tap it to send them right away. That line waits until **Undo** is gone from a row you just ticked off, so the rows don't move under your finger. With the phone's battery saver on, a task you tick off is sent right away too; if your Tick can't be reached for a longer time, it goes along with your next tap, refresh or when you open the app. If you tick something off and undo it before it was sent, Tick sends nothing at all. A repeating task you tick off, undo and tick off again counts for the same occurrence, also when the undo hasn't been sent yet.

Sometimes Tick can't save a change later, for example when the task was deleted in the meantime or is no longer shared with you. Then the widget shows the task as it is in Tick again and says for a few minutes what was not saved. Is something else answering instead of your Tick, such as the login page of a hotel wifi, then your changes stay on the phone and are sent later. A repeating task you ticked off offline moves to its next date once the change is sent.

## On time on the road
Android notices a place a few minutes late, so by car or bike you would be past it. Turn on **Settings › Places › On time on the road** and Tick makes arrival circles bigger while you drive or cycle. How it works: [Places, On the road](places.md#on-the-road). Not in the Google Play version.

## Quick add and sharing to Tick
**➕** on the widget, the **New task** shortcut on the app icon, and *Share* from another app all open a panel at the bottom of the screen. It starts small: the list, the title and **Save**. Type the title and tap **Save** (or Send on the keyboard).

- **Choose the list** with the button at the top. It starts on the widget's list (Inbox for *All*, *Today and overdue* and the shortcut).
- **The reminder is always spelled out** under the title, for example *Reminder today at 15:00*, in 24-hour time on your phone's clock. From a *Today and overdue* widget the panel starts with a reminder at the next whole hour (after 23:00: right away), because otherwise the new task would not show up in that widget. Tap the line to pick another time in the same grid as **Remind me…** (below), or **✕** to remove the reminder; the line then says the task will not show in *Today* (tap it to put the reminder back).

**More options** opens all options under each other, as a timeline like the one in the web app: a line with a small circle and icon per step, and a sentence that says what you chose (in bold blue, for example *Remind me **tomorrow 09:00***). The circle turns blue once a step is set, and **✕** clears it. The steps:
- **Remind me…** opens your days side by side right away, full screen: tap a half hour and that's the reminder. With a [linked calendar](calendar.md) your appointments are in it too; without one it's the same grid, just without appointments (see [Pick in your calendar](calendar.md#pick-in-your-calendar)). Hold an appointment, or tap a strip above a day, to read its whole title, time and calendar. At the top it says what is set now; at the bottom **Clear** removes the reminder and **Other date…** opens the normal date and time picker for a day further away;
- **Repeat** the task every day, every week or every other week on that weekday, every month on that day, or every year;
- **Remind me at a place**: one of your favorites, a place you used recently, your current location, or an address you search for. Then choose **On arrival** or **On leaving**; the sentence says *When I arrive at …* or *When I leave …*. The radius is the favorite's, or 500 m on arrival and 200 m on leaving; a recent place keeps the radius and choice you used then. To move the pin, change the radius or add more places, open the task in the app afterwards. More about places: [Places](places.md);
- **In** *list*: the list of the new task, in its color. Tap to pick another; **✕** goes back to the widget's list;
- **Description**: tap to type one; the first line shows in the step;
- **Photo or file**, when your Tick stores attachments: take a photo, or choose photos or files. They are sent after the task itself;
- under the steps, tick **Add another one after this** to keep the panel open, so you can type several tasks in a row. The list you chose stays and the keyboard stays open; the reminder, place, repeat and description start over. Tick remembers this choice.

Sharing with someone and subtasks are not in quick add; open the task in the app for those.

When *More options* is closed but you set a place, repeat, another list or a description, the button turns blue so you can see something is set. With *More options* open, the reminder line under the title is hidden, because the *Remind me* step says the same.

**Closed by accident?** If you close the panel without adding (back, tapping outside it, switching apps), Tick keeps what you typed as a draft. The next time you open quick add, the title, description, place, repeat and reminder are back, with *Draft restored* and **Discard**; *More options* opens by itself when the draft uses them. Adding the task or tapping **Discard** removes the draft; so does clearing the title and description. Two rules keep a draft from ending up in the wrong place:
- the draft only keeps its **list** if you picked that list yourself. Otherwise it goes to the list of the widget you tapped now. So a draft started in the *Work* widget and reopened from the *Groceries* widget goes to *Groceries*, unless you had picked another list (say *Home*) by hand: then it stays in *Home*;
- the draft only keeps its **reminder** if you set or removed it yourself, and only if that time has not passed. Otherwise the panel starts with its usual reminder (from *Today*: the next whole hour).

**Sharing to Tick:** share a web page from Chrome or another app and pick Tick. The panel opens with the name of the page as the title and the link in the description (tap *Description* to see it); shared text without a page name becomes the title, with any links in the description. Nothing is added until you tap **Save**. A draft you still had stays kept for the next time. Quick add does not read a date from the shared text; the card in the app and in the browser does (see [Sharing a web page to Tick](tasks-and-lists.md#sharing-a-web-page-to-tick)).

A draft is kept for a week. *Share* from another app always starts with the shared text and leaves an earlier draft alone. Logging in as someone else removes the draft.

Adding also works without a connection: the task shows up in the widget at once and goes to Tick when the phone is online again (see [Without a connection](#without-a-connection)).

A date here uses 09:00, not your own reminder time.

## Logging out on this phone
**Settings › Account › Log out** (*Account* is the row with your name) logs out the whole phone: Tick itself, the widget (it shows *Log in to see your tasks*), reminders and place notifications, and sending your phone calendars. The key of this phone is revoked. Your other phones, browsers and devices stay logged in.

What you changed on this phone is sent first. If something can't be sent, for example without a connection, Tick says what would be lost and asks before it logs out. A text you were still typing in quick add is gone.

To use Tick on this phone again, open the app and log in, just like the first time.

## When something does not work
- **A notification does not come:** is there an orange dot on the gear? Tap it, and solve what stands at the top of Settings. Otherwise open **Settings › Notifications › Is a notification not coming?** It takes you to *Permissions*, with what the phone allows. Check too that **Use notifications**, at the bottom of *Notifications*, is on.
- **Reminders come late (minutes, up to an hour on a phone that lies still):** allow **Alarms & reminders** (see [Setting up your phone](#setting-up-your-phone)).
- **No place notifications:** check that **Settings › Places › Use location notifications** is on, and under **Settings › Permissions** that location is allowed all the time and that battery saving does not stop the app (see [Battery saving](#battery-saving)). **Settings › Places › Log** shows what happened and usually why a notification did not come; see [Places, When a notification does not come](places.md#when-a-notification-does-not-come).
- **The widget says *Log in to see your tasks*:** you logged out on this phone, or its key was revoked (under **Settings › Advanced › Keys and webhook**). Open the app and log in again.
- **A page in Settings says it needs a connection, or asks you to log in again:** that page or setting belongs to your account on your Tick. Go online, or log in again in the app.
- **No map when you choose a place, or no background photo, after the update to the new app:** log in once more, with the button that stands there. What you were typing or choosing is still there afterwards.
- **You don't hear about shared tasks, overdue tasks or Home Assistant, but your own reminders do come:** those notifications come from your Tick, not from the phone. If your Tick can't send them, **Settings › Notifications** says so, under *Send test notification*; the administrator can set it up.
- **Notifications twice:** if Chrome on the same phone also has notifications on, turn them off there.
