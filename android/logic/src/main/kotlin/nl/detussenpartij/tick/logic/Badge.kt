package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.ZoneId

/** The tasks behind the number on the icon, earliest first; [today] is the start of today: what is before it is overdue. */
data class DueTasks<T>(val tasks: List<T>, val today: Instant)

/** The number on the icon: how many tasks are for today or overdue, and how many of those are overdue (then it is red). */
data class DueCount(val count: Int, val overdue: Int)

/**
 * The number on the app icon: a port of the rules of public/badge.js. How many tasks have to be done today, overdue
 * ones included: open tasks that are not subtasks, with a reminder before midnight in Tick's time zone, like the
 * widget "Today & overdue". Drawing the number (the app badge, the tab title, the favicon of the browser) and the
 * switch per device are the app's own; the switch is kept under [OFF_KEY] in the PWA.
 */
object Badge {
    /** Where the PWA keeps "no number on this device" (`BADGE_OFF_KEY`, in the storage of the browser; "1" is off). */
    const val OFF_KEY = "tick.badgeOff"

    private const val RED = "#dc2626"
    private const val DARK = "#1e293b"

    /**
     * How many tasks are behind the number, and how many are overdue (`dueCount`). A task that still waits for a place
     * or a trigger after its time ([CondWait]) counts, but is not overdue.
     */
    fun dueCount(tasks: List<TodayTask>, now: Instant, zone: ZoneId): DueCount {
        val due = dueTasks(tasks, now, zone)
        return DueCount(due.tasks.size, due.tasks.count { it.remindAt!!.isBefore(due.today) && !CondWait.waits(it.condWait, it.remindAt, now) })
    }

    /** The tasks behind the number (`dueTasks`), earliest first; tasks at the same moment keep their order. */
    fun <T : TodayTask> dueTasks(tasks: List<T>, now: Instant, zone: ZoneId): DueTasks<T> {
        val day = WallClock.parts(now, zone).toLocalDate()
        val end = WallClock.startOfDay(day.plusDays(1), zone)
        val due = tasks.filter { t -> t.remindAt.let { it != null && it.isBefore(end) } && !t.done && !t.deleted && !t.isSubtask }
        return DueTasks(due.sortedBy { it.remindAt }, WallClock.startOfDay(day, zone))
    }

    /** The number as it is shown (`badgeLabel`): above 99 it is "99+". */
    fun label(n: Int): String = if (n > 99) "99+" else n.toString()

    /**
     * The Tick icon as SVG (`faviconSvg`, like icon.svg), with a dot at the top right holding the number when [n] is
     * above 0; the dot is red when something is [late].
     */
    fun faviconSvg(n: Int, late: Boolean): String {
        val label = label(n)
        val size = when (label.length) { 1 -> 230; 2 -> 180; else -> 130 }
        val dot = if (n > 0) {
            """<circle cx="372" cy="140" r="140" fill="${if (late) RED else DARK}" stroke="#fff" stroke-width="16"/>""" +
                """<text x="372" y="140" fill="#fff" font-family="system-ui,sans-serif" font-weight="700" font-size="$size" text-anchor="middle" dominant-baseline="central">$label</text>"""
        } else {
            ""
        }
        return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">""" +
            """<g transform="translate(256 260) scale(1.5) translate(-256 -260)">""" +
            """<path d="M256 104C184 104 132 158 132 226C132 312 256 416 256 416C256 416 380 312 380 226C380 158 328 104 256 104Z" fill="#fcd34d" stroke="$DARK" stroke-width="16" stroke-linejoin="round"/>""" +
            """<path d="M200 228l40 40 76-86" fill="none" stroke="$DARK" stroke-width="46" stroke-linecap="round" stroke-linejoin="round"/>""" +
            "</g>$dot</svg>"
    }
}
