# Reminders

## A reminder at a time
**Remind me…** on a task (the line with the bell) opens your week right away: your days side by side in half hours, starting an hour before now (or at the reminder you already have). **Tap a half hour and that's it**: two taps from the task. On a phone it fills the screen and shows 3 days (swipe, or use the arrows for the next week); on a computer you see 7 days. With a [linked calendar](calendar.md) your appointments are in it, so you see when you're free (see [Pick in your calendar](calendar.md#pick-in-your-calendar)); without one it's the same grid without appointments. At the top it says what is set now (*Set for tomorrow 09:00*); at the bottom are **Clear** (only when a reminder is set) and **Other date…**, the date and time picker for a day further away. At that moment Tick sends a notification to each device where you turned notifications on. You can also type the moment in the title of a new task, such as *call dentist tomorrow 15:00*: see [A date in your text](tasks-and-lists.md#a-date-in-your-text). A date without a time uses your *Reminder without a time* setting (09:00 unless you changed it). **Add to calendar** (below the reminder) puts the task in Google Calendar or downloads an .ics file for Outlook and Apple.

The reminder is also the task's deadline: there is no separate due date.

Times are shown and picked in the time zone set in [Settings](settings.md#time), also when your device is in another zone. If you pick Monday 20:00, it is Monday 20:00 in that zone, in the list, the repeat menu and the calendar alike.

In the list the time is shown in grey under the task, so it does not stand out. Once the time has passed it turns red (unless the task still waits for a place or trigger with **and**, see [Combining time, place and trigger](combining-conditions.md)).

A notification has two buttons: **Done** ticks the task off, **In 1 hour** moves the reminder an hour later. If the button doesn't work, the notification comes back and says why: no connection or a server error (the buttons stay, so you can try again), or you're not logged in (no buttons; tap it to open Tick and log in). Tapping the notification opens the task.

In a browser and on an iPhone, reminders can be up to a minute late, because Tick checks once a minute. The [Android app](android.md) rings them itself, on the minute and also without a connection, when the phone allows **Alarms & reminders** for Tick (see [Setting up your phone](android.md#setting-up-your-phone)); without that they can come some minutes late. A reminder you set on another device has to reach the phone first, which can take about 15 minutes.

## Repeating
Under **Repeat** at a reminder you choose how often: daily, weekly, monthly or yearly, every so many minutes/hours/days/weeks/months (1 to 99), on certain weekdays, on a day of the month or on, say, the third Sunday. You can add an end date (**Until**, the last time counts). Choose minutes or hours under **Custom…**; with those the end has a time too, such as every hour until 17:30. A time without a date ends on the first day. The menu itself offers both *every month on the 15th* and *every month on the 3rd Tuesday*, for the date of the reminder; from the 29th it offers *the last Tuesday*, because not every month has a fifth. In the Repeat menu a typed time is saved when you press Enter or tap elsewhere; Esc leaves it as it was.

- Ticking off a repeating task moves it on to the next time; it stays open. Subtasks reopen.
- Missed times are skipped: the next time is always in the future.
- A repeating task with **and** (a time and a place or trigger, see [Combining](combining-conditions.md#a-missed-day-lapses)) that is still waiting skips a missed day by itself, after 04:00 (or the time you set under **Settings → Time**, in the Android app **Settings › Date and time**). Other repeating tasks stay overdue until you tick them off.
- Snoozing, *Tomorrow* or another date in the picker only move this one time; the date picker says so. To change all times, change the rhythm under **Repeat**.
- Removing the reminder also removes the repeat.
- Every so many minutes or hours counts from the reminder: every 2 hours from 10:15 is 12:15, 14:15 and so on. Like the other rhythms it moves on when you tick the task off, to the next of those times after now; it does not remind you again while the task is still open. These steps are real hours, also on the night daylight saving time changes. In the calendar such a task shows once per day.
- Times follow the clock of your time zone, so 10:00 stays 10:00 when daylight saving time changes. "On the 31st" falls on the last day of shorter months.

## Overdue tasks
Once a day (09:00 by default) Tick sends a notification for each task whose reminder was before today and that is still open, at most 10, oldest first. Each has **Done** and **Tomorrow**. Change the time or switch it off under **⚙ Settings → Notifications** (in the Android app the row is called **Overdue tasks**: tap the words for the time).

## The calendar
**📅 Calendar** in the sidebar (on a phone: **Calendar** in the bar at the bottom) shows your open tasks with a date, as a month grid and as an agenda. Repeating tasks show their coming times too. The week starts on Monday or Sunday, as set in Settings. Appointments from a [linked calendar](calendar.md) show as grey blocks with their titles.

What a tap on a day in the month does depends on where you use Tick:
- **In the browser and on an iPhone:** the agenda opens from that day.
- **In the new Android app (version 2 and up):** the month stays, and the tasks and appointments of that day stand under it (next to it on a phone on its side). It starts with today, with your overdue tasks on top. The day you chose has a line around it; today has a filled circle. A small **+3** next to a date means three more things than there are bars. Tap a task to open it, press and hold it to tick it off. Tap a grey day to go to that month, or **Today** to come back. On a day without anything there is a button for a new task on that day; pressing and holding any day does the same. **Agenda** at the top still shows the coming days one after the other.

## The counter on the icon
The icon of the web app, the browser tab and the favicon show how many tasks are due today, overdue ones included. The Android app shows the number at **Today**, not on its icon. The favicon gets a red dot when something is overdue. Switch it off per device in Settings, under *Notifications* (in the Android app: **Counter at Today**).

To see which tasks the number stands for, open [Today](tasks-and-lists.md#today): it lists those tasks from all your lists, overdue first. On a phone the **Today** button in the bar at the bottom carries the same number, red when something is overdue; in your lists these tasks have a star. Switching the counter off removes the number from the icon and from that button; the Today screen stays.

## Notifications on your devices
Turn notifications on per device under **⚙ Settings → Notifications**, and use *Send test notification* to check.

Save a reminder on a device where notifications are still off, and a bar appears at the top of your list: *Notifications are off*. **Turn on notifications** does the same as *Turn on and send test notification* in Settings. If your phone or browser blocks notifications, the bar explains where to allow them instead. **Not now** hides it on this device for 30 days; once notifications are on, it does not come back. If you turned notifications off yourself in Settings, the bar leaves you alone. A place reminder only brings up the bar in the Android app, because only the app notifies you at a place. In an Android work profile, the bar and the permission are separate from your personal profile.

- **Android:** the [Android app](android.md) rings your reminders itself and adds place reminders. When your phone does not allow what a reminder needs, a line on *Today* and an orange dot on the gear say so (see [When the phone does not allow something](settings.md#when-the-phone-does-not-allow-something)). To get no reminders at all on this phone, turn off **Settings › Notifications › Use notifications**. Notifications about shared tasks, overdue tasks and Home Assistant come from your Tick and need a connection; when your Tick can't send them to the app, **Settings › Notifications** says so. Turn notifications off in Chrome on the same phone, or you get everything twice.
- **iPhone and iPad:** notifications only work when Tick is on the home screen: Share → *Add to Home Screen*, then open Tick from there. See [iPhone and iPad](iphone.md).
- **Desktop:** any modern browser.
- Ticked off, moved or deleted a task on one device? A reminder for it that reaches another device late (a phone that was asleep or offline, or a computer you switch on later) is not shown, and one that is already there disappears the next time a reminder arrives or Tick refreshes on that device. Right after switching on, Tick waits a few seconds for the connection before it decides. Without any connection, the reminder still shows. For a repeating task, the reminder for the next time still comes. On an iPhone, iPad or in Safari such a late reminder shows for a few seconds without sound, with ✓ or the new time: Apple stops notifications altogether when an app receives them without showing anything.
- When no notification could be delivered within 15 minutes, or you have no device with notifications, Tick can send it to a webhook instead (see [Integrations](integrations.md#fallback-webhook)).
