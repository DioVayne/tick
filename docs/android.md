# Android app

The Android app adds what a web app cannot do: [place reminders](places.md), a home-screen widget, quick add, and notifications that show as Tick instead of Chrome. Inside the app you use the same Tick as in the browser.

## Getting it
On your phone, [download Tick.apk](https://github.com/DioVayne/tick/releases/latest/download/Tick.apk) and open it (Android asks to allow installing from your browser). On first start, type the address of your Tick and log in. Building the app yourself is in [SETUP.md, step 10](../SETUP.md#10-optional-android-app).

The app checks GitHub once a day for a new version and notifies you; **Search for updates** in *Tick on this phone* checks right away, and so does **Check for updates** in Tick's own [Settings › Update Tick](settings.md#update-tick).

There is also a Google Play version (package `nl.ticktodo.app`, in testing). It starts on app.ticktodo.nl, the hosted Tick; to use your own Tick in it, open **Phone settings → Change address**. Moving your tasks along is in [Moving to another Tick](moving.md). Play keeps it up to date, so it has no GitHub update check. It also leaves out [On time on the road](#on-time-on-the-road), and **Turn off battery restriction** opens the app's settings (choose *Battery*, then *Unrestricted*) instead of asking directly; right after linking it explains this once, with the steps for your phone. The two versions are separate apps and can be installed side by side; use one of them.

## Linking
After you log in, the app links itself to your account with a one-time code and asks for permission for notifications and location. Before each Android question it explains what the permission is for; your location stays on the phone. If that does not happen, tap **Link** in the bar in the app. Logging in as someone else in the app links it to that account and clears the previous person's data from the phone.

For place reminders, allow location **all the time**. *Tick on this phone* (the shortcut **Phone settings**, or **⚙ Settings → Devices**) shows whether notifications and location work, and **⚙ Settings → Devices** shows it for each of your phones.

### Battery saving
To save battery, Android can hold Tick back in the background. Reminders at a set time are not affected (they come through Google's push service), but place notifications can come late or not at all and the widget may not refresh. *Tick on this phone* says whether Android holds Tick back. **Turn off battery restriction** fixes the main switch. Below it, **Battery settings on your …** lists the steps for your brand of phone (Samsung, Xiaomi, Redmi and POCO, OnePlus, Oppo and realme, vivo, Huawei and Honor, or other): some brands have extra settings, such as Samsung's *Deep sleeping apps* or Xiaomi's *Autostart*, that the main switch does not cover. The list is open while Android still holds Tick back.

## Calendars on your phone
In *Tick on this phone*, **Calendars on this phone** (from app 1.15.16 also one tap away: *Settings › Calendars › Use this phone's calendars*) lets Tick use the calendars that are already on the phone, without an iCal address: tap **Use calendars on this phone**, allow *Calendar* and tick the calendars you want. The app sends their appointments (title and times, next 6 weeks) to your Tick about every 15 minutes, so they also show on your computer. It only reads and never changes your calendar. More in [Linking your calendar](calendar.md#calendars-on-your-phone-android-app).

## The widget
Add the Tick widget to your home screen. Each widget has its own settings (they open when you add it, or long-press the widget and choose its settings; **Widget settings** in *Tick on this phone* asks which widget first). You choose:
- what it shows: all tasks, *Today and overdue*, or one list;
- the layout: **Automatic**, **Compact** or **Roomy**;
- text size and line spacing.

So a small shopping list and a big day overview can sit side by side, each looking its own way. A preview at the top of the settings shows the widget with a few example tasks and changes as you move the sliders.

**Compact** shows one title line per task (two on a narrow but tall widget, such as 3 columns by 3 rows), with a thin line between the tasks and without icons, so a lot fits in a small widget. **Roomy** shows each task as a white card on a lightly tinted widget (in dark mode: a lighter card on a dark widget), titles on two lines, more details under the title, a little more space and headings between groups: *Overdue* and *Today* in a *Today and overdue* widget, *Pinned* and *Other tasks* in other widgets (only when there are pinned tasks). The order of the tasks is the same in both. **Automatic** picks by size: Roomy from about 4 columns wide and 3 rows high, Compact when the widget is smaller; resize the widget and it switches by itself. The circle sits close to the edge with a little room around it; a tap just next to it opens the task. The widget follows your phone's light or dark mode right away.

Tick tasks off right there: tap the circle. The task stays in its place for 6 seconds, struck through, with an **Undo** button; tap it to put the task back (a repeating task goes back to the date it had). On a narrow widget **Undo** is a small arrow (↶), so you can still read which task you ticked off. After that the task disappears. Because the row keeps its height and the list doesn't move during those seconds, you can tick off several tasks in a row without hitting the wrong one. Tap a task's title to open it in the app, tap the header to open the app on that list, and add a task with **➕** (it goes into the widget's list). A widget on one list follows that list when you rename it, at the next refresh (from Android app 1.15.25). The widget can be resized.

A widget holds up to about 100 tasks. If you have more, the last line says how many are left, for example *84 more in Tick*; tap it to open the list in the app (from Android app 1.15.26).

**What a row shows.** The title comes first. On the right of the title line:
- the list, in widgets with *All tasks* or *Today and overdue*, as a small label in the list's color. Tasks in *Inbox* have no label. On a narrow widget the list moves to the line under the title, so the title keeps its room;
- the reminder, as short as possible: *17:30* today, *yesterday* or *tomorrow*, the day (*Sat*) within a week, otherwise the date (*12 Dec*). Overdue is red and bold. Open the task for the exact date and time.

Under the title, the widget only shows what helps you decide what to do next; open the task for everything else:
- who is doing it, for a task in a shared list that someone else took on, for example *Sam is doing this*;
- in Roomy also: how many subtasks are still open (*3 subtasks open*), who a shared task is shared with (*Shared with Sam*, or *Shared with Sam and 2 others*), and on a wide widget small icons for repeat, place and a [Home Assistant trigger](home-assistant.md) the task is waiting for (the lightning bolt, from Android app 1.15.12).

A task with none of these has no second line, so more tasks fit. When the line under the title is too long, the end is cut off first.

**Messages at the top.** Normally the widget shows only your tasks. A line at the top appears only when something needs you, and you can tap it:
- *Link Tick to see your tasks* (the phone isn't linked): opens Tick to link it;
- *No connection* (after you refreshed and it didn't work) or *Not updated: server error …*, with *try again* on the right: tap to refresh right away;
- *2 changes waiting for connection*, with *try again* (see below);
- *Nothing planned for today* (or *Nothing to do* / *Nothing in this list*), with *Add a task*: opens quick add.

**Refresh** (the round arrow at the top): a short message at the bottom of the screen says *Refreshing…*, and a few seconds later *Up to date ✓* or what went wrong (for example no connection). If the server takes longer, Tick keeps trying in the background and shows the result in the same kind of message.

When the list hasn't been updated for more than an hour, a small *Updated 14:05* shows at the top. The time of the last update is also read out with the refresh button (for screen readers).

### Without a connection
The widget keeps working offline. It shows the tasks from the last update; ticking off, **Undo** and adding a task with **➕** are saved on the phone first and sent as soon as there is a connection again. A task you ticked off stays hidden and a task you added shows up at once, also before Tick has them. While changes are waiting, the line at the top of the widget says so, for example "2 changes waiting for connection", with *try again*; tap it to send them right away. That line waits until **Undo** is gone from a row you just ticked off, so the rows don't move under your finger. With the phone's battery saver on, a task you tick off is sent right away too (from Android app 1.15.27); if your Tick can't be reached for a longer time, it goes along with your next tap, refresh or when you open the app. If you tick something off and undo it before it was sent, Tick sends nothing at all. A repeating task you tick off, undo and tick off again counts for the same occurrence, also when the undo hasn't been sent yet.

Sometimes Tick can't save a change later, for example when the task was deleted in the meantime or is no longer shared with you. Then the widget shows the task as it is in Tick again and says for a few minutes what was not saved. Is something else answering instead of your Tick, such as the login page of a hotel wifi, then your changes stay on the phone and are sent later (from Android app 1.15.25). A repeating task you ticked off offline moves to its next date once the change is sent.

## On time on the road
Android notices a place a few minutes late, so by car or bike you would be past it. Turn on **On time on the road** in *Tick on this phone* and Tick makes arrival circles bigger while you drive or cycle. How it works: [Places, On the road](places.md#on-the-road). Not in the Google Play version.

## Quick add and sharing to Tick
**➕** on the widget, the **New task** shortcut on the app icon, and *Share* from another app all open a panel at the bottom of the screen. It starts small: the list, the title and **Save**. Type the title and tap **Save** (or Send on the keyboard).

- **Choose the list** with the button at the top. It starts on the widget's list (Inbox for *All*, *Today and overdue* and the shortcut).
- **The reminder is always spelled out** under the title, for example *Reminder today at 15:00*, in 24-hour time on your phone's clock. From a *Today and overdue* widget the panel starts with a reminder at the next whole hour (after 23:00: right away), because otherwise the new task would not show up in that widget. Tap the line to pick another time in the same grid as **Remind me…** (below), or **✕** to remove the reminder; the line then says the task will not show in *Today* (tap it to put the reminder back).

**More options** opens all options under each other, as a timeline like the one in the web app: a line with a small circle and icon per step, and a sentence that says what you chose (in bold blue, for example *Remind me **tomorrow 09:00***). The circle turns blue once a step is set, and **✕** clears it. The steps:
- **Remind me…** opens your days side by side right away, full screen: tap a half hour and that's the reminder. With a [linked calendar](calendar.md) your appointments are in it too; without one it's the same grid, just without appointments (see [Pick in your calendar](calendar.md#pick-in-your-calendar); this needs Android app 1.15.13 or later). Hold an appointment, or tap a strip above a day, to read its whole title, time and calendar (app 1.15.17). At the top it says what is set now; at the bottom **Clear** removes the reminder and **Other date…** opens the normal date and time picker for a day further away;
- **Repeat** the task every day, every week or every other week on that weekday, every month on that day, or every year;
- **Remind me at a place**: one of your favorites, a place you used recently, your current location, or an address you search for. Then choose **On arrival** or **On leaving**; the sentence says *When I arrive at …* or *When I leave …*. The radius is the favorite's, or 500 m on arrival and 200 m on leaving; a recent place keeps the radius and choice you used then. To move the pin, change the radius or add more places, open the task in the app afterwards. More about places: [Places](places.md);
- **In** *list*: the list of the new task, in its color. Tap to pick another; **✕** goes back to the widget's list;
- **Description**: tap to type one; the first line shows in the step;
- under the steps, tick **Add another one after this** to keep the panel open, so you can type several tasks in a row. The list you chose stays and the keyboard stays open; the reminder, place, repeat and description start over. Tick remembers this choice.

Sharing with someone, subtasks and attachments are not in quick add; open the task in the app for those.

When *More options* is closed but you set a place, repeat, another list or a description, the button turns blue so you can see something is set. With *More options* open, the reminder line under the title is hidden, because the *Remind me* step says the same.

**Closed by accident?** If you close the panel without adding (back, tapping outside it, switching apps), Tick keeps what you typed as a draft. The next time you open quick add, the title, description, place, repeat and reminder are back, with *Draft restored* and **Discard**; *More options* opens by itself when the draft uses them. Adding the task or tapping **Discard** removes the draft; so does clearing the title and description. Two rules keep a draft from ending up in the wrong place:
- the draft only keeps its **list** if you picked that list yourself. Otherwise it goes to the list of the widget you tapped now. So a draft started in the *Work* widget and reopened from the *Groceries* widget goes to *Groceries*, unless you had picked another list (say *Home*) by hand: then it stays in *Home*;
- the draft only keeps its **reminder** if you set or removed it yourself, and only if that time has not passed. Otherwise the panel starts with its usual reminder (from *Today*: the next whole hour).

**Sharing to Tick:** share a web page from Chrome or another app and pick Tick. The panel opens with the name of the page as the title and the link in the description (tap *Description* to see it); shared text without a page name becomes the title, with any links in the description. Nothing is added until you tap **Save**. A draft you still had stays kept for the next time. Quick add does not read a date from the shared text; the web app does (see [Sharing a web page to Tick](tasks-and-lists.md#sharing-a-web-page-to-tick)).

A draft is kept for a week. *Share* from another app always starts with the shared text and leaves an earlier draft alone. Logging in as someone else removes the draft.

Adding also works without a connection: the task shows up in the widget at once and goes to Tick when the phone is online again (see [Without a connection](#without-a-connection)).

A date here uses 09:00, not your own reminder time.

## Logging out on this phone
**⚙ Settings → Account → Log out here only** in the app logs out the whole phone (from Android app 1.15.26): Tick itself, the widget (it shows *Link Tick to see your tasks*), place notifications, and sending your phone calendars. The key of this phone is revoked. Your other phones, browsers and devices stay logged in.

What you ticked off or added in the widget just before is still sent. If the connection drops at that moment, the phone is logged out all the same; Tick says so, keeps only those last changes, and sends them and revokes the key as soon as there is a connection. A text you were still typing in quick add is gone.

To use Tick on this phone again, open the app, log in and tap to link, just like the first time. In older apps, logging out only ends the login in Tick; the widget keeps working until you revoke the key under **⚙ Settings → Advanced → Keys**.

## When something does not work
- **No place notifications:** check in *Tick on this phone* that location is allowed all the time and that battery saving does not stop the app (see [Battery saving](#battery-saving)). The **Location notification log** there shows what happened and usually why a notification did not come; see [Places, When a notification does not come](places.md#when-a-notification-does-not-come).
- **The widget says "not linked":** you logged out on this phone, or the key was revoked (under **⚙ Settings → Advanced → Keys**). Open the app and link again.
- **The widget is empty, or keeps showing old tasks or those of someone who used this phone before:** in Android app 1.15.25 and older the widget could get stuck. Update the app; that also repairs a widget that is stuck now.
- **Notifications twice:** if Chrome on the same phone also has notifications on, turn them off there; the app offers this hint once.
