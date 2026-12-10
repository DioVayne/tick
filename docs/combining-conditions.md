# Combining time, place and trigger

A task can have more than one kind of reminder: a **time**, a **place** (see [Places](places.md)) and a **Home Assistant trigger** (see [Home Assistant triggers](home-assistant.md)). Normally each one notifies you on its own. You can also choose to get **one** notification, only when everything matches: *after 17:00 **and** when I arrive at the DHL point*.

## Or and and

Open a task that has two kinds of reminder. In the task panel a small word sits on the line between them:

- **or** (the default): each one notifies you separately. *You get a notification at 17:00, and another when you arrive at DHL point.*
- **and**: you get one notification, when the last one happens while the rest still holds. *You get one notification: when you arrive at DHL point after 17:00.*

Tap the word to choose. A window asks **When do you want a notification?** with both choices, each with the sentence for this task. Tap **Done** to save, or **Cancel** to leave it as it was. Under the reminders a sentence always says what will happen.

With **and** the time step reads **From** instead of *Remind me*: the time is no longer a notification of its own, it is the moment from which the rest counts.

The choice is for the whole task. More than one place (or more than one trigger) on a task is still "any of them": *after 17:00 and at the DHL point or the post office*.

## What you can combine

| Combination | With "and" you get one notification… | Who decides |
|---|---|---|
| Time + place | when you arrive at (or leave) the place **after** the time. Already there when the time comes? Then you get it at the time. Leaving only counts if you really leave after the time. | Your Android phone |
| Time + trigger | when the trigger happens, but **not before** the time. Did it already happen earlier? Then the notification comes at the time. | Tick itself |
| Place + trigger (with or without a time) | when you are at (or leave) the place and the trigger has **already happened** (and the time has passed, if there is one). | Your Android phone |

For time + trigger, Home Assistant lets you choose per trigger how it counts (**Counts for a task with a time**, on the trigger's page in Home Assistant):

- **While it is so** (for example *Sam and Alex together*): it only counts as long as it is true. If they were together yesterday but not now, it doesn't count for this morning. The panel then says *‘Sam and Alex together’ is true now (since …)*.
- **Once it happened** (for example *Post delivered*): once it went off, it counts until the task notifies.

A **repeating** task starts again each time: a trigger from the previous time doesn't count for the next one.

## While it waits

When the time has passed but the place or trigger hasn't happened yet, the task is **not overdue**:

- In the list the time is grey: *from 17:00 · waiting for DHL point* (or *waiting for trigger*).
- On the **Today** screen and in the agenda it stays under **Today**, not under *Overdue*. It counts in the number on the Today button, but doesn't make it red.
- In the task panel the time is not red, and the sentence adds *The time has passed; Tick is now waiting for the rest.*
- It gets no morning *overdue* notification.

Once the last condition happens and the notification has gone out, it is a normal task whose time has passed. On the Android home-screen widget a waiting task is shown this way from the next app version; until then it may look overdue there.

## What you need

- **With a place** (time + place, or place + trigger), your Android phone decides, because only your phone knows where you are. You need the **Tick Android app**, linked to your account: version **1.15.7** or newer for time + place, **1.15.8** or newer for place + trigger. Without it the window says *With a place, this needs the latest Tick app on your Android phone.* and **and** can't be chosen (switching back to **or** always works).
- **Place + trigger:** Tick can't wake your phone, so the phone hears that the trigger went off at its next check, within about 15 minutes (or straight away when you open the app).
- **Time + trigger** needs no app: Tick sends the notification itself, to every device where you turned on notifications.
- Only on your own tasks, not on subtasks. Changing the choice needs a connection.

## See also

- [Places](places.md): arriving, leaving, the radius and the log.
- [Home Assistant triggers](home-assistant.md): setting up triggers.
- [Reminders](reminders.md): reminders by time and repeating.
