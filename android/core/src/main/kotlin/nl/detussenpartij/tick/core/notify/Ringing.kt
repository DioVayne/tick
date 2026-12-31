package nl.detussenpartij.tick.core.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * The one place that puts a notification on the phone and takes one away, whatever it is about: every one of them
 * rings, with whatever else standing there, except the answer to a button.
 *
 * Android 16 as it first came out groups notifications without a group by itself from the second one on, and marks the
 * new one as silent (`FLAG_SILENT`) before it decides about the sound: with any other notification of Tick standing, a
 * reminder made no sound and no banner (`notification_alert` with reason 2048;
 * `NotificationManagerService.addAutogroupKeyLocked`, repaired in 16 QPR1). So from Android 16 on they are in a group
 * of our own, with a summary. The summary is needed: a group without one is taken over by Android after three seconds,
 * which cuts the banner short, and two quick updates of one notification then took all of them away (measured).
 *
 * The summary ([SUMMARY]) never rings ([Notification.GROUP_ALERT_CHILDREN]), is not about a task and carries no
 * [Notices.EXTRA_NOTICE], so [TaskNotes] does not see it. It has to go with the last one, or it stands there empty; and
 * never before, because Android takes everything of the group along. What stands there comes from Android, which is a
 * moment behind, so what this app itself just did is remembered here ([fresh], [gone]). When the user swipes or taps the
 * last one away, Android takes the summary along; [tidy], in every round of the reminders, is for what still slips through.
 *
 * Before Android 16 they ring anyway, and Android puts four or more together by itself only when they have no group.
 */
object Ringing {
    internal const val GROUP = "tick"
    internal const val SUMMARY = "tick.group"
    internal const val SILENT_GROUP = "tick.silent"

    /** How long Android may need to show what was given to it (it takes 0.2 seconds, more when the phone is busy). */
    private const val UNDERWAY_MS = 10_000L

    private data class Key(val tag: String?, val id: Int)

    /** What was just put there, and when: it may not be in the list yet. */
    private val fresh = HashMap<Key, Long>()

    /** What was just taken away, and not put back since: it may still be in the list. */
    private val gone = HashMap<Key, Long>()

    private val later = Handler(Looper.getMainLooper())

    private val groups get() = Build.VERSION.SDK_INT >= 36
    private fun manager(context: Context): NotificationManager? = context.applicationContext.getSystemService(NotificationManager::class.java)

    /** [silent]: quiet on top of the one before it, and also when it is posted anew (the first one was taken away). */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun post(context: Context, tag: String?, id: Int, builder: Notification.Builder, silent: Boolean = false) {
        val nm = manager(context) ?: return
        // Quiet: a member of a group in which only the summary may ring, and ours does not. What androidx's setSilent does.
        if (silent) builder.setOnlyAlertOnce(true).setGroup(SILENT_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        if (groups) builder.setGroup(GROUP)
        val note = builder.build()
        if (groups) {
            // First the summary: a group is never without one. Not again while it stands there with others: Android drops
            // an update from an app that gives it more than five in a second, and that must not be a reminder.
            val (summary, others) = members(nm)
            if (summary.isEmpty() || others.isEmpty()) {
                nm.notify(SUMMARY, Notices.ID, Notification.Builder(context, note.channelId).setSmallIcon(note.smallIcon).setLocalOnly(true)
                    .setGroup(GROUP).setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).build())
                gone.remove(Key(SUMMARY, Notices.ID))
            }
        }
        nm.notify(tag, id, note)
        fresh[Key(tag, id)] = SystemClock.elapsedRealtime()
        gone.remove(Key(tag, id))
    }

    @JvmStatic
    @Synchronized
    fun cancel(context: Context, tag: String?, id: Int) {
        val nm = manager(context) ?: return
        nm.cancel(tag, id)
        fresh.remove(Key(tag, id))
        gone[Key(tag, id)] = SystemClock.elapsedRealtime()
        tidy(nm)
    }

    /** Everything of the app goes, the summary too. */
    @Synchronized
    fun cancelAll(context: Context) {
        val nm = manager(context) ?: return
        fresh.clear()
        val now = SystemClock.elapsedRealtime()
        for (one in nm.activeNotifications.orEmpty()) gone[Key(one.tag, one.id)] = now
        nm.cancelAll()
    }

    /** Takes a summary away that has nothing left to stand for. */
    @Synchronized
    fun tidy(context: Context) {
        manager(context)?.let(::tidy)
    }

    private fun tidy(nm: NotificationManager) {
        if (!groups) return
        val now = SystemClock.elapsedRealtime()
        for (list in listOf(fresh, gone)) list.values.removeAll { now - it !in 0..UNDERWAY_MS }
        val (summary, others) = members(nm)
        if (summary.isEmpty() || others.isNotEmpty()) return
        if (fresh.isEmpty()) {
            nm.cancel(SUMMARY, Notices.ID)
            gone[Key(SUMMARY, Notices.ID)] = now
        } else {
            // One that was just put there is not in the list: still under way, or already swiped away. Later it is clear which.
            later.removeCallbacksAndMessages(null)
            later.postDelayed({ synchronized(this) { tidy(nm) } }, UNDERWAY_MS + 1000)
        }
    }

    /** The summary and the notifications in our group that stand there, without what was just taken away. */
    private fun members(nm: NotificationManager) = nm.activeNotifications.orEmpty()
        .filter { it.notification.group == GROUP && Key(it.tag, it.id) !in gone }
        .partition { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
}
