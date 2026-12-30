package nl.detussenpartij.tick.core.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import nl.detussenpartij.tick.core.R
import nl.detussenpartij.tick.core.account.SessionMark

/**
 * The texts of notifications, as string resources of the app (every text comes from `public/i18n.js`, and those
 * resources live in the app module, not in `:core`). The feature that shows reminders registers them once in
 * [Notices.texts]; while nothing is registered the app shows no notifications at all.
 */
class NoticeTexts(
    val channelName: Int,
    val channelDescription: Int,
    val done: Int,
    val snooze: Int,
    val failedOffline: Int,
    val failedAuth: Int,
    val failedServer: Int,
)

/** What the notification code shares across the app. */
object Notices {
    /** Set by the reminders feature when its object is made, which is in every start of the process. */
    @Volatile var texts: NoticeTexts? = null

    /** The channel of every reminder and task notification of the native app (the current app uses `locatie`). */
    const val CHANNEL = "herinneringen"

    /**
     * What a tap on a notification gives the launcher activity, as intent extras. The shell reads them in `onCreate`
     * and `onNewIntent`: [EXTRA_TASK] is the id of the task to open, [EXTRA_WHEN] (boolean) asks for its reminder
     * picker, and [EXTRA_URL] is the server's own target (`/?share=<id>`, `/?task=<id>&geo=1`, `/`) for what is not a task.
     * [EXTRA_LIST] comes from the home-screen widget (its title, and with [EXTRA_TASK] a row): the screen to show, as
     * the widget names its view: a list name, `@today` for Today, or an empty text for all tasks. [EXTRA_SCREEN] comes
     * from an app shortcut: the id of a screen to open on top (`settings`).
     */
    const val EXTRA_TASK = "tick.open.task"
    const val EXTRA_WHEN = "tick.open.when"
    const val EXTRA_URL = "tick.open.url"
    const val EXTRA_LIST = "tick.open.list"
    const val EXTRA_SCREEN = "tick.open.screen"

    /** The whole [Notice] as JSON, in the notification itself and in the intent of each button. */
    const val EXTRA_NOTICE = "tick.notice"
    const val EXTRA_KIND = "tick.notice.kind"
    const val ACTION_BUTTON = "nl.detussenpartij.tick.core.NOTICE_BUTTON"

    // Every notification has this number; the tag tells them apart (Android's own pair of tag and id), see TaskNotes.
    internal const val ID = 1
}

/**
 * A notification that is on the screen now, under the name [tag] and [id].
 *
 * @property browser one the browser handed over, now or to the app before this one: [notice] only says which task and,
 *   by its tag, what kind.
 * @property swiped what happens when it is swiped away (a place alert).
 */
data class ActiveNotice(
    val notice: Notice,
    val postedAt: Long,
    val tag: String? = TaskNotes.slot(notice),
    val id: Int = Notices.ID,
    val browser: Boolean = false,
    val swiped: PendingIntent? = null,
)

/** Where notifications go: the phone's notification shade in the app, a list in tests. */
interface NoticeBoard {
    /** The user allows notifications of the app (and of the reminder channel). */
    fun allowed(): Boolean

    /**
     * Shows [notice] in place of what stands there of the same task, or under the same tag when it is not about a task.
     * False when it was not shown: not allowed, no texts, or the answer to a button while something newer stands there.
     */
    fun show(notice: Notice): Boolean

    /** Takes [notice] away, and what is older of the same task. Something newer stays: a late answer is not about that. */
    fun cancel(notice: Notice)

    /** Takes exactly this one away, unless something else came in its place meanwhile. */
    fun remove(active: ActiveNotice)

    /** Takes every notification of the app away (logging out). */
    fun cancelAll()

    /** The notifications that are on the screen now. [tasks]: the open tasks, to recognise a place alert of an older version. */
    fun active(tasks: Set<String> = emptySet()): List<ActiveNotice>
}

/**
 * [board] for the login the work is pinned to: what was worked out for somebody who has gone meanwhile is not shown
 * any more. Work that is pinned to no login (a test notification) shows as always.
 */
internal class SessionBoard(private val board: NoticeBoard) : NoticeBoard by board {
    override fun show(notice: Notice): Boolean {
        var shown = false
        SessionMark.guarded { shown = board.show(notice) }
        return shown
    }
}

/**
 * [NoticeBoard] on the phone. One channel ([Notices.CHANNEL], high importance: sound and a banner), one notification
 * per task ([TaskNotes]). A tap opens the app (see [Notices.EXTRA_TASK]); the buttons go to [NoticeButtonReceiver], except
 * "Reschedule", which opens the task (Android does not let a button start a screen by way of a receiver).
 *
 * Nothing here throws when notifications are not allowed: [show] says false.
 */
class AndroidNoticeBoard(context: Context) : NoticeBoard {
    private val app = context.applicationContext
    private val manager: NotificationManager? get() = app.getSystemService(NotificationManager::class.java)

    /** Makes the channel, or updates its name after a change of language. Cheap; safe to call often. */
    fun ensureChannel(): Boolean {
        val texts = Notices.texts ?: return false
        val nm = manager ?: return false
        val channel = NotificationChannel(Notices.CHANNEL, app.getString(texts.channelName), NotificationManager.IMPORTANCE_HIGH).apply {
            description = app.getString(texts.channelDescription)
            setShowBadge(true)
        }
        nm.createNotificationChannel(channel)
        return true
    }

    override fun allowed(): Boolean {
        val nm = manager ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val channel = nm.getNotificationChannel(Notices.CHANNEL) ?: return true // not made yet: it will be allowed
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    override fun show(notice: Notice): Boolean {
        try {
            if (!ensureChannel() || !allowed()) return false
            return TaskNotes.show(app, notice, ::build)
        } catch (_: RuntimeException) {
            // A phone that refuses (a full notification list, an odd build): the reminder is lost, the app is not.
            return false
        }
    }

    override fun cancel(notice: Notice) {
        try {
            TaskNotes.cancel(app, notice)
        } catch (_: RuntimeException) {
        }
    }

    override fun remove(active: ActiveNotice) {
        try {
            TaskNotes.remove(app, active)
        } catch (_: RuntimeException) {
        }
    }

    override fun cancelAll() {
        try {
            manager?.cancelAll()
        } catch (_: RuntimeException) {
        }
    }

    override fun active(tasks: Set<String>): List<ActiveNotice> = try {
        TaskNotes.active(app, tasks)
    } catch (_: RuntimeException) {
        emptyList()
    }

    private fun build(notice: Notice): Notification.Builder {
        val builder = Notification.Builder(app, Notices.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_tick)
            .setContentTitle(notice.title)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setShowWhen(true)
            .setWhen(notice.remindInstant?.toEpochMilli() ?: System.currentTimeMillis())
            // The same notification again (a button that failed, the answer to a button) does not ring twice.
            .setOnlyAlertOnce(notice.silent)
            .setContentIntent(open(notice, whenPicker = notice.openWhen))
        if (notice.body.isNotEmpty()) builder.setContentText(notice.body).setStyle(Notification.BigTextStyle().bigText(notice.body))
        // Quiet also when it is posted anew (the first one was taken away): a member of a group in which only the
        // summary may ring, and there is no summary. What androidx's setSilent does.
        if (notice.silent) builder.setGroup(SILENT_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        for (action in notice.actions.take(MAX_BUTTONS)) {
            val intent = if (action.kind == Notice.RESCHEDULE) open(notice, whenPicker = true) else button(notice, action.kind)
            builder.addAction(Notification.Action.Builder(null, action.title, intent).build())
        }
        return builder
    }

    // Each PendingIntent needs its own identity (extras do not count): the task (or the tag), and the button,
    // as the data of the intent. So a button of a notification that was replaced is one of the newest as well.
    private fun identity(notice: Notice, part: String): Uri = Uri.Builder().scheme("ticknotice").authority(part).appendPath(TaskNotes.slot(notice)).build()

    private fun open(notice: Notice, whenPicker: Boolean): PendingIntent? {
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return null
        launch.data = identity(notice, if (whenPicker) "when" else "open")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        notice.openTask?.let { launch.putExtra(Notices.EXTRA_TASK, it) }
        if (whenPicker) launch.putExtra(Notices.EXTRA_WHEN, true)
        notice.url?.let { launch.putExtra(Notices.EXTRA_URL, it) }
        return PendingIntent.getActivity(app, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun button(notice: Notice, kind: String): PendingIntent {
        val intent = Intent(Notices.ACTION_BUTTON, identity(notice, kind), app, NoticeButtonReceiver::class.java)
            .putExtra(Notices.EXTRA_KIND, kind)
            .putExtra(Notices.EXTRA_NOTICE, notice.toJson())
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private companion object {
        /** Android shows at most three buttons. */
        const val MAX_BUTTONS = 3
        const val SILENT_GROUP = "tick.silent"
    }
}
