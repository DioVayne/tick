package nl.detussenpartij.tick.core.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.service.notification.StatusBarNotification
import nl.detussenpartij.tick.core.model.IsoTime
import java.util.function.Function

/**
 * The one place that says which notification is which: **a task has one notification**, whatever it is about (its time,
 * a push of the server, a trigger, a place, overdue, a clash). Everything of the app that shows or takes away a
 * notification of a task does it here.
 *
 * The identity on the phone is [slot] with [Notices.ID]. A newer notification takes the place of the older one and
 * rings; [Notice.at] says which of two is newer, so a late answer to an older one leaves the newer alone.
 *
 * Notifications made under other names are known too, and go when a new one comes or the task is done: those of the
 * versions up to 2.0.0-m6k (the server's tag; a place under the hash of the task's id), and those the app before this
 * one left after the switch-over or the browser still hands over ([BROWSER]).
 *
 * Takes only its own lock, never that of the login: call it inside `SessionMark.guarded`, not the other way round.
 */
object TaskNotes {
    /** The notifications of a task are under its id; what is not of one task keeps the name the server gave it (`share-…`, `tick`). */
    internal fun slot(notice: Notice): String = notice.taskId ?: notice.tag

    /**
     * Shows [notice] in place of what stands there of the same task. [build] gets the notice as it is shown (for the
     * buttons) and gives the notification. False when it was not shown: the answer to a button ([Notice.silent]) while
     * something newer stands there.
     */
    @JvmStatic
    @Synchronized
    fun show(context: Context, notice: Notice, build: Function<Notice, Notification.Builder>): Boolean {
        val nm = manager(context) ?: return false
        val slot = slot(notice)
        val before = standing(nm, setOfNotNull(notice.taskId)).filter { slot(it.notice) == slot }
        val newest = before.maxOfOrNull { it.notice.at } ?: 0
        if (notice.silent && newest > notice.at) return false
        val now = if (notice.silent) notice else notice.copy(at = maxOf(System.currentTimeMillis(), newest + 1))
        val note = build.apply(now).addExtras(Bundle().apply { putString(Notices.EXTRA_NOTICE, now.toJson()) })
        // Swiping a place alert away sets the place again. What comes in its place takes that along.
        if (note.build().deleteIntent == null) note.setDeleteIntent(before.firstNotNullOfOrNull { it.swiped })
        // The answer to a button (also one that failed) does not ring again.
        Ringing.post(context, slot, Notices.ID, note, now.silent)
        before.filterNot { it.tag == slot && it.id == Notices.ID }.forEach { Ringing.cancel(context, it.tag, it.id) }
        return true
    }

    /** Takes away what stands there of the task (or under the name) of [notice], up to and with [notice] itself: a newer one stays. */
    @Synchronized
    internal fun cancel(context: Context, notice: Notice) {
        val nm = manager(context) ?: return
        standing(nm, setOfNotNull(notice.taskId)).filter { slot(it.notice) == slot(notice) && it.notice.at <= notice.at }.forEach { Ringing.cancel(context, it.tag, it.id) }
    }

    /** Takes [active] away, unless something else came in its place meanwhile. */
    @Synchronized
    internal fun remove(context: Context, active: ActiveNotice) = remove(context, active.tag, active.id, active.postedAt)

    /** As above, for a notification of the app as Android gives it. */
    @JvmStatic
    @Synchronized
    fun remove(context: Context, note: StatusBarNotification) = remove(context, note.tag, note.id, note.postTime)

    private fun remove(context: Context, tag: String?, id: Int, postedAt: Long) {
        val nm = manager(context) ?: return
        if (nm.activeNotifications.any { it.tag == tag && it.id == id && it.postTime == postedAt }) Ringing.cancel(context, tag, id)
    }

    /**
     * The task was ticked: every notification of it goes. [occurrence] is the time of a repeating task that was ticked;
     * a notification that is about a later one stays.
     */
    @JvmStatic
    @Synchronized
    fun ticked(context: Context, taskId: String, occurrence: String?) {
        val nm = manager(context) ?: return
        val done = IsoTime.parse(occurrence)
        standing(nm, setOf(taskId)).filter { it.notice.taskId == taskId }.forEach { note ->
            val about = note.notice.occurrenceInstant
            if (done == null || about == null || about <= done) Ringing.cancel(context, note.tag, note.id)
        }
    }

    /** The browser's notification [tag] was just put there under its own name (the browser looks for it): the others of that task go. */
    @JvmStatic
    @Synchronized
    fun handedOver(context: Context, tag: String?, id: Int) {
        val nm = manager(context) ?: return
        val task = browserTask(tag) ?: return
        standing(nm, setOf(task)).filter { it.notice.taskId == task && !(it.tag == tag && it.id == id) }.forEach { Ringing.cancel(context, it.tag, it.id) }
    }

    /** The task the browser's notification [tag] reminds of, or null: something else, such as a message about sharing. */
    @JvmStatic
    fun browserTask(tag: String?): String? = tag?.let(BROWSER::find)?.groupValues?.get(2)

    /** What stands on the screen. [tasks]: the tasks a place alert of an older version may be of (it only has the hash of the id). */
    internal fun active(context: Context, tasks: Set<String>): List<ActiveNotice> = manager(context)?.let { standing(it, tasks) }.orEmpty()

    private fun standing(nm: NotificationManager, tasks: Set<String>): List<ActiveNotice> = nm.activeNotifications.orEmpty().mapNotNull { n ->
        val extras = n.notification.extras
        val own = Notice.fromJson(extras?.getString(Notices.EXTRA_NOTICE))
        if (own != null) return@mapNotNull ActiveNotice(own, n.postTime, n.tag, n.id, swiped = n.notification.deleteIntent)
        BROWSER.find(n.tag.orEmpty())?.let {
            return@mapNotNull ActiveNotice(Notice(tag = it.groupValues[1], title = "", taskId = it.groupValues[2], check = true), n.postTime, n.tag, n.id, browser = true)
        }
        if (n.tag != null || extras?.getString(PLACE_KEY) == null) return@mapNotNull null
        val task = tasks.firstOrNull { it.hashCode() == n.id } ?: return@mapNotNull null
        ActiveNotice(place(task, extras.getString(PLACE_OCCURRENCE), "", ""), n.postTime, n.tag, n.id, swiped = n.notification.deleteIntent)
    }

    /** A place alert, as a notice of its task. */
    @JvmStatic
    fun place(taskId: String, occurrence: String?, title: String, text: String): Notice =
        Notice(tag = "place-$taskId", title = title, body = text, taskId = taskId, occurrence = occurrence, check = true)

    private fun manager(context: Context): NotificationManager? = context.applicationContext.getSystemService(NotificationManager::class.java)

    /** In a place alert (`Notify`), also of the app before this one: the place, and the time of a repeating task. */
    const val PLACE_KEY = "tick_key"
    const val PLACE_OCCURRENCE = "tick_occurrence"

    /**
     * The name the browser gives a notification of the web app: `p#https://tick.example.com/#1<tag>`, with the tags of
     * `src/` that are about one task. Not `share-<task>`: that is about what somebody else did.
     */
    private val BROWSER = Regex("""^p#.*#[01]?((?:overdue-|hatrigger-|clash-)?([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}))$""")
}
