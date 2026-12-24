package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** What the Today screen needs to know about a task. The app's task model implements this. */
interface TodayTask {
    val id: String

    /** The reminder time (`remind_at`), or null. */
    val remindAt: Instant?
    val done: Boolean

    /** Has a parent (`parent_id`): subtasks never show in Today. */
    val isSubtask: Boolean

    /** In the trash (`deleted_at`). */
    val deleted: Boolean

    /** The server's `cond_wait` flag, see [CondWait]. */
    val condWait: Boolean
}

/** The blocks of the Today screen, earliest first, and the moment today started. */
data class TodaySections<T>(val late: List<T>, val today: List<T>, val dayStart: Instant)

/** Where the first slot of the bottom bar goes. */
enum class Slot { TODAY, TASKS }

/**
 * The Today screen: a port of public/today.js. The tasks are the ones behind the number on the app icon (open top-level
 * tasks with a reminder before midnight), in two blocks: overdue and today.
 */
object Today {
    /**
     * The blocks of the screen (`todaySections`).
     *
     * @param justDone ids of tasks ticked a moment ago, while Undo is still offered: they stay on the screen (a repeating
     *   task that already moved on stays under today).
     * @param now the current moment; [zone] is Tick's time zone setting, which decides where the day starts and ends.
     *
     * A just-ticked task without a time comes last. (The JavaScript compares such a task as "not a number", which
     * leaves the order to the browser.)
     */
    fun <T : TodayTask> sections(tasks: List<T>, justDone: Set<String>, now: Instant, zone: ZoneId): TodaySections<T> {
        val day = WallClock.parts(now, zone).toLocalDate()
        val start = WallClock.startOfDay(day, zone)
        val end = WallClock.startOfDay(day.plusDays(1), zone)
        val shown = tasks
            .filter { t ->
                val at = t.remindAt
                !t.isSubtask && !t.deleted && (t.id in justDone || (at != null && !t.done && at.isBefore(end)))
            }
            .sortedWith(compareBy(nullsLast()) { it.remindAt })
        // A task that still waits for a place or trigger after its time is not overdue.
        val (late, today) = shown.partition { t ->
            val at = t.remindAt
            at != null && at.isBefore(start) && !CondWait.waits(t.condWait, at, now)
        }
        return TodaySections(late, today, start)
    }

    /**
     * The time of a new task added in Today without a time of its own (`todayDefault`): the next full hour, but never
     * later than 23:59, as a wall-clock time in [zone].
     */
    fun defaultTime(now: Instant, zone: ZoneId): LocalDateTime {
        val p = WallClock.parts(now, zone)
        return if (p.hour >= 23) p.toLocalDate().atTime(23, 59) else p.toLocalDate().atTime(p.hour + 1, 0)
    }

    /**
     * Where the first slot of the bottom bar goes (`slotTarget`). Today and the task list exclude each other: on the
     * list it points to Today, on Today to Tasks. With a page in front ([page]: Calendar, Settings, …) it goes back to
     * the task screen underneath.
     */
    fun slotTarget(page: Boolean, today: Boolean): Slot =
        if (page) (if (today) Slot.TODAY else Slot.TASKS) else (if (today) Slot.TASKS else Slot.TODAY)
}
