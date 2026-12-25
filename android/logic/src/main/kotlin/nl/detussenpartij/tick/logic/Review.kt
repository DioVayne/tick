package nl.detussenpartij.tick.logic

import java.time.Instant

/** The Tickmanager settings: is it on, and after how many days a task is old when it was never looked at, and when it was. */
data class ReviewPrefs(val on: Boolean = true, val newDays: Int = DEFAULT_NEW_DAYS, val seenDays: Int = DEFAULT_SEEN_DAYS) {
    companion object {
        const val DEFAULT_NEW_DAYS = 14
        const val DEFAULT_SEEN_DAYS = 30

        /**
         * The settings as the app's configuration gives them (`reviewPrefsOf`: `tickmanager`, `reviewNewDays`,
         * `reviewSeenDays`); what an older cache does not have yet is null and gets the default.
         */
        fun of(tickmanager: Boolean?, reviewNewDays: Int?, reviewSeenDays: Int?): ReviewPrefs =
            ReviewPrefs(on = tickmanager != false, newDays = reviewNewDays ?: DEFAULT_NEW_DAYS, seenDays = reviewSeenDays ?: DEFAULT_SEEN_DAYS)
    }
}

/** What the rule for old tasks needs to know about a task. The app's task model implements this. */
interface ReviewTask {
    val id: String

    /** The name of its list, as the person sees it. */
    val list: String

    /** Has a parent (`parent_id`). */
    val isSubtask: Boolean
    val done: Boolean
    val pinned: Boolean

    /** Has a repeat rule (`repeat`). */
    val repeats: Boolean

    /** The reminder time (`remind_at`), or null. */
    val remindAt: Instant?

    /** When it was made (`created_at`). */
    val createdAt: Instant

    /** When it was last looked at in a round (`reviewed_at`), or null: never. */
    val reviewedAt: Instant?

    /** Its place in its list (`position`); lower is higher up. */
    val position: Double
}

/**
 * The rule for old tasks (the Tickmanager): a port of public/review.js. The app decides itself what is old, so that
 * the number and the round work without a connection.
 */
object Review {
    /** A day in milliseconds (`DAY`). */
    const val DAY_MS = 86_400_000L

    /** How far above the highest task "to the top" puts a task. */
    private const val GAP = 1_000_000.0

    /** When the task was last seen: looked at, else made (never `updated_at`). */
    private fun seenAt(task: ReviewTask): Long = (task.reviewedAt ?: task.createdAt).toEpochMilli()

    /**
     * Is this task old (`isStale`)? Exactly N days counts as old. A task that is finished, a subtask, pinned or
     * repeating is never old, nor one in a list of [skipped] (names as the person sees them), nor one whose reminder
     * is still to come.
     */
    fun isStale(task: ReviewTask, prefs: ReviewPrefs, skipped: Set<String>, now: Instant): Boolean {
        if (task.done || task.isSubtask || task.pinned || task.repeats || task.list in skipped) return false
        if (task.remindAt.let { it != null && it.isAfter(now) }) return false
        val limit = (if (task.reviewedAt != null) prefs.seenDays else prefs.newDays) * DAY_MS
        return now.toEpochMilli() - seenAt(task) >= limit
    }

    /** All old tasks (`staleTasks`), the one seen longest ago first; at the same moment by id. */
    fun <T : ReviewTask> staleTasks(tasks: List<T>, prefs: ReviewPrefs, skipped: Set<String>, now: Instant): List<T> =
        tasks.filter { isStale(it, prefs, skipped, now) }.sortedWith(compareBy<T> { seenAt(it) }.thenBy { it.id })

    /** Whole days since the task was last seen (`staleDays`), rounded down. */
    fun staleDays(task: ReviewTask, now: Instant): Long = Math.floorDiv(now.toEpochMilli() - seenAt(task), DAY_MS)

    /**
     * The position for "to the top" (`topOf`): just above the other open, unpinned tasks of the same list that are
     * not subtasks. When there are none, or the task is the highest already, its position stays what it was. (A task
     * that shares the top place with another still moves up.)
     */
    fun topOf(task: ReviewTask, tasks: List<ReviewTask>): Double {
        val top = tasks.filter { it.id != task.id && it.list == task.list && !it.done && !it.pinned && !it.isSubtask }.minOfOrNull { it.position }
            ?: return task.position
        return if (top > task.position) task.position else top - GAP
    }

    /**
     * The first place from [from] on whose task is still open (`nextIndex`); `ids.size` when there is none left (or
     * [from] itself when that is further).
     */
    fun nextIndex(ids: List<String>, from: Int, openIds: Set<String>): Int {
        var i = from
        while (i < ids.size && (i < 0 || ids[i] !in openIds)) i++
        return i
    }
}
