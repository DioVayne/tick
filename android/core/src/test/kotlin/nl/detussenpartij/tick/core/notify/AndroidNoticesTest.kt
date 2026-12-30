package nl.detussenpartij.tick.core.notify

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import nl.detussenpartij.tick.core.R
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** The Android side of notifications: the channel, the notification itself, the alarm and what the manifest declares. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AndroidNoticesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val board get() = AndroidNoticeBoard(context)

    private val reminder = Notice(
        tag = "t1", title = "Call Sam", body = "About the trip", taskId = "t1", remindAt = "2030-01-07T09:00:00.000Z", check = true, url = "/",
        actions = listOf(NoticeAction(Notice.DONE, "Done"), NoticeAction(Notice.SNOOZE, "In 1 hour")),
    )

    @Before fun texts() {
        // Any two texts will do for the channel: the real ones are the app's (`reminders.channel`, …).
        Notices.texts = NoticeTexts(android.R.string.ok, android.R.string.cancel, android.R.string.ok, android.R.string.ok, android.R.string.ok, android.R.string.ok, android.R.string.ok)
    }

    @After fun noTexts() {
        Notices.texts = null
    }

    @Test fun `the channel herinneringen is made with sound and a banner`() {
        assertTrue(board.ensureChannel())
        val channel = manager.getNotificationChannel("herinneringen")
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(context.getString(android.R.string.ok), channel.name.toString())
        assertEquals(context.getString(android.R.string.cancel), channel.description)
    }

    @Test fun `a reminder is one notification per task, with the pin icon and its buttons`() {
        assertTrue(board.show(reminder))
        assertTrue(board.show(reminder.copy(body = "Changed")))
        val posted = manager.activeNotifications.single()
        assertEquals("t1", posted.tag)
        assertEquals(Notices.ID, posted.id)
        val n = posted.notification
        assertEquals("herinneringen", n.channelId)
        assertEquals(R.drawable.ic_stat_tick, n.smallIcon.resId)
        assertEquals("Call Sam", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Changed", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Done", "In 1 hour"), n.actions.map { it.title.toString() })
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(java.time.Instant.parse("2030-01-07T09:00:00Z").toEpochMilli(), n.`when`)

        // A second task is a second notification.
        board.show(reminder.copy(tag = "t2", taskId = "t2"))
        assertEquals(setOf("t1", "t2"), manager.activeNotifications.map { it.tag }.toSet())
        assertEquals(setOf("t1", "t2"), board.active().map { it.notice.tag }.toSet())
        assertEquals(reminder.copy(body = "Changed"), board.active().single { it.notice.tag == "t1" }.notice.copy(at = 0))

        board.cancel(board.active().single { it.notice.taskId == "t1" }.notice)
        assertEquals(listOf("t2"), manager.activeNotifications.map { it.tag })
        board.cancelAll()
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun `each button is its own broadcast to the app, carrying the notification`() {
        board.show(reminder)
        val actions = manager.activeNotifications.single().notification.actions
        val intents = actions.map { shadowOf(it.actionIntent) }
        assertTrue(actions.all { it.actionIntent.isBroadcast })
        val sent = intents.map { it.savedIntent }
        assertEquals(listOf(Notice.DONE, Notice.SNOOZE), sent.map { it.getStringExtra(Notices.EXTRA_KIND) })
        assertTrue(sent.all { it.component == ComponentName(context, NoticeButtonReceiver::class.java) && it.action == Notices.ACTION_BUTTON })
        assertEquals("with the moment it rang", board.active().single().notice, Notice.fromJson(sent.first().getStringExtra(Notices.EXTRA_NOTICE)))
        assertEquals(reminder, board.active().single().notice.copy(at = 0))
        assertFalse("two buttons are two different intents", sent[0].filterEquals(sent[1]))
        // The buttons of another task do not overwrite these.
        board.show(reminder.copy(tag = "t2", taskId = "t2"))
        val other = manager.activeNotifications.single { it.tag == "t2" }.notification.actions.first().actionIntent
        assertFalse(shadowOf(other).savedIntent.filterEquals(sent[0]))
    }

    @Test fun `a tap opens the app with the task in the intent`() {
        // The app module has the launcher activity; here one is registered by hand.
        val launcher = ComponentName(context, "nl.detussenpartij.tick.core.notify.FakeLauncher")
        shadowOf(context.packageManager).addActivityIfNotPresent(launcher)
        shadowOf(context.packageManager).addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })

        board.show(reminder)
        val open = shadowOf(manager.activeNotifications.single().notification.contentIntent)
        assertTrue(manager.activeNotifications.single().notification.contentIntent.isActivity)
        assertEquals("t1", open.savedIntent.getStringExtra(Notices.EXTRA_TASK))
        assertFalse(open.savedIntent.getBooleanExtra(Notices.EXTRA_WHEN, false))
        assertEquals("/", open.savedIntent.getStringExtra(Notices.EXTRA_URL))

        // A clash with the calendar: the tap and "Reschedule" both open the task with its time picker.
        val clash = Notice(
            tag = "clash-t1", title = "Clash", taskId = "t1", url = "/?task=t1&when=1",
            actions = listOf(NoticeAction(Notice.RESCHEDULE, "Reschedule"), NoticeAction(Notice.FREE, "To free moment")),
        )
        board.show(clash)
        val n = manager.activeNotifications.single { it.tag == "t1" }.notification
        assertTrue(shadowOf(n.contentIntent).savedIntent.getBooleanExtra(Notices.EXTRA_WHEN, false))
        val reschedule = shadowOf(n.actions[0].actionIntent)
        assertTrue(n.actions[0].actionIntent.isActivity)
        assertTrue(reschedule.savedIntent.getBooleanExtra(Notices.EXTRA_WHEN, false))
        assertTrue(n.actions[1].actionIntent.isBroadcast)
    }

    @Test fun `when notifications are not allowed nothing is shown and nothing breaks`() {
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(board.allowed())
        assertFalse(board.show(reminder))
        assertEquals(0, manager.activeNotifications.size)
        shadowOf(manager).setNotificationsEnabled(true)
        assertTrue(board.allowed())
        assertTrue(board.show(reminder))
    }

    @Test fun `the answer to a button does not ring, also when it is posted anew`() {
        board.show(reminder.copy(body = "That didn't work: no connection. Try again.", silent = true))
        val n = manager.activeNotifications.single().notification
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, n.groupAlertBehavior)
        assertFalse("it is not the summary of its group, so it stays quiet", n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        // A reminder itself rings.
        board.show(reminder.copy(tag = "t2", taskId = "t2"))
        val loud = manager.activeNotifications.single { it.tag == "t2" }.notification
        assertEquals(Notification.GROUP_ALERT_ALL, loud.groupAlertBehavior)
        assertNull(loud.group)
    }

    @Test fun `without the app's texts nothing is shown`() {
        Notices.texts = null
        assertFalse(board.show(reminder))
        assertNull(manager.getNotificationChannel("herinneringen"))
    }

    // ---------- the alarm ----------

    @Suppress("DEPRECATION") // Robolectric's own fields of a scheduled alarm
    @Test fun `with exact alarms allowed the alarm is exact and also rings while the phone sleeps`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarm = AndroidReminderAlarm(context)
        assertTrue(alarm.exact())
        alarm.set(1_900_000_000_000L)
        val set = alarms.scheduledAlarms.minBy { it.triggerAtMs }
        assertEquals(1_900_000_000_000L, set.triggerAtMs)
        assertEquals(AlarmManager.RTC_WAKEUP, set.type)
        assertTrue(set.isAllowWhileIdle)
        assertEquals("exact: no window", 0L, set.windowLengthMs)
        assertEquals(ReminderReceiver.ACTION_ALARM, shadowOf(set.operation).savedIntent.action)

        // A new time replaces the alarm (and the one behind it, see below).
        alarm.set(1_900_000_600_000L)
        assertEquals(listOf(1_900_000_600_000L, 1_900_000_900_000L), alarms.scheduledAlarms.map { it.triggerAtMs }.sorted())
        alarm.set(null)
        assertEquals(0, alarms.scheduledAlarms.size)
    }

    @Suppress("DEPRECATION") // Robolectric's own fields of a scheduled alarm
    @Test fun `without the permission the alarm is still set, just not exact`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val alarm = AndroidReminderAlarm(context)
        assertFalse(alarm.exact())
        alarm.set(1_900_000_000_000L)
        val set = alarms.scheduledAlarms.single()
        assertEquals(1_900_000_000_000L, set.triggerAtMs)
        assertTrue(set.isAllowWhileIdle)
        assertTrue("Android may deliver it a little late", set.windowLengthMs != 0L)

        // The user allows exact alarms: the same time is set anew, exact this time.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        alarm.set(1_900_000_000_000L)
        assertEquals(0L, alarms.scheduledAlarms.minBy { it.triggerAtMs }.windowLengthMs)

        // The same time again tells the system nothing; after the alarm went off it is set again.
        context.getSystemService(AlarmManager::class.java).cancel(alarms.scheduledAlarms.minBy { it.triggerAtMs }.operation!!)
        alarm.set(1_900_000_000_000L)
        assertEquals(1, alarms.scheduledAlarms.size)
        alarm.forget()
        alarm.set(1_900_000_000_000L)
        assertEquals(2, alarms.scheduledAlarms.size)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        alarm.set(1_900_000_000_000L)
        assertEquals("an inexact alarm needs none behind it", 1, alarms.scheduledAlarms.size)
    }

    @Suppress("DEPRECATION") // Robolectric's own fields of a scheduled alarm
    @Test fun `behind an exact alarm stands an inexact one, for when the permission is withdrawn`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarm = AndroidReminderAlarm(context)
        alarm.set(1_900_000_000_000L)
        assertEquals(listOf(true, false), alarms.scheduledAlarms.sortedBy { it.triggerAtMs }.map { it.windowLengthMs == 0L })
        val backup = alarms.scheduledAlarms.maxBy { it.triggerAtMs }
        assertTrue("a few minutes later", backup.triggerAtMs - 1_900_000_000_000L in 60_000L..600_000L)
        assertTrue(backup.isAllowWhileIdle)
        assertEquals("it does the same", ReminderReceiver.ACTION_ALARM, shadowOf(backup.operation).savedIntent.action)

        // What the withdrawal does: Android drops the exact alarm. The other still rings.
        context.getSystemService(AlarmManager::class.java).cancel(alarms.scheduledAlarms.minBy { it.triggerAtMs }.operation!!)
        assertEquals(1, alarms.scheduledAlarms.size)

        // The next reminder takes both along, and without a reminder both go.
        alarm.set(1_900_000_600_000L)
        assertEquals(2, alarms.scheduledAlarms.size)
        assertTrue(alarms.scheduledAlarms.all { it.triggerAtMs >= 1_900_000_600_000L })
        alarm.set(null)
        assertEquals(0, alarms.scheduledAlarms.size)
    }

    @Test fun `no alarm when there never was one`() {
        AndroidReminderAlarm(context).set(null)
        assertEquals(0, alarms.scheduledAlarms.size)
    }

    // ---------- kept over restarts ----------

    @Test fun `the list of shown reminders and the switch are kept`() {
        val ledger = PrefsReminderLedger(context)
        assertTrue("reminders are on until switched off", ledger.enabled)
        assertEquals(emptyMap<String, Long>(), ledger.all())
        ledger.add("a|1", 1L)
        ledger.add("b|2", 2L)
        ledger.replace(mapOf("b|2" to 2L, "c|3" to 3L))
        ledger.enabled = false
        val again = PrefsReminderLedger(context)
        assertEquals(mapOf("b|2" to 2L, "c|3" to 3L), again.all())
        assertFalse(again.enabled)
    }

    /** Such a phone kept "on" while the switch said off; an alarm or a push starts the app without any screen. */
    @Test fun `reminders are off when the user's switch says so, also when the feature never heard it`() {
        PrefsReminderLedger(context).enabled = true
        val switches = PrefsUserSwitches(context)
        switches.set(Reminders.FEATURE, false)
        assertFalse(PrefsReminderLedger(context).enabled)
        switches.set(Reminders.FEATURE, true)
        assertTrue(PrefsReminderLedger(context).enabled)
    }

    // ---------- the manifest ----------

    @Test fun `the manifest asks for notifications and exact alarms and declares the receivers`() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS)
        val asked = info.requestedPermissions!!.toList()
        assertTrue(asked.containsAll(listOf("android.permission.POST_NOTIFICATIONS", "android.permission.SCHEDULE_EXACT_ALARM", "android.permission.RECEIVE_BOOT_COMPLETED")))
        assertFalse("the user keeps the switch", "android.permission.USE_EXACT_ALARM" in asked)
        val receivers = info.receivers!!.associateBy { it.name }
        assertFalse(receivers.getValue(ReminderReceiver::class.java.name).exported)
        assertFalse(receivers.getValue(NoticeButtonReceiver::class.java.name).exported)
        for (action in listOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )) {
            val found = context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(context.packageName), 0)
            assertNotNull(action, found.singleOrNull { it.activityInfo.name == ReminderReceiver::class.java.name })
        }
    }
}
