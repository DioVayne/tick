package nl.detussenpartij.tick.core.tasklist

import nl.detussenpartij.tick.core.model.Task

/** What ticking a task does to where it stands for the next moments. */
enum class TickKind {
    /** A plain task: it goes to the tray at the bottom of the screen. */
    Plain,

    /** A subtask: it sinks to the bottom of its parent. */
    Sub,

    /** A repeating task: it moves on to its next time and stays where it is. */
    Repeat,
}

/**
 * A task that was ticked a moment ago, while Undo is still offered (`justDone` in public/store.js).
 *
 * @property task the task as it was before the tick, and [kids] its open subtasks then: what the screen draws while
 *   the database is not there yet (the tray, and the row that comes back after Undo).
 * @property at when it was ticked (ms), and [stays] how long Undo is offered from then on.
 * @property restoringSince Undo was tapped at this moment: the task is on its way back into the list.
 */
data class Tick(
    val task: Task,
    val kids: List<Task>,
    val at: Long,
    val kind: TickKind,
    val restoringSince: Long? = null,
    val stays: Long = Ticks.UNDO_MS,
) {
    val restoring: Boolean get() = restoringSince != null
}

/** The open tasks as the screen shows them while there are [Tick]s: see [Ticks.apply]. */
data class Shown(
    val tasks: List<Task>,
    /** Ids of rows that stand in the list as ticked, with Undo (a subtask, a repeating task). */
    val pending: Set<String>,
    /** The ticked tasks in the tray, the oldest first. */
    val tray: List<Tick>,
)

/**
 * The rules of "just ticked", as in public/render.js and store.js: a ticked task shows as done at once and can be
 * taken back for [UNDO_MS] (or longer, see `undoTime`). Pure: the screen state is the database's open tasks plus these.
 */
object Ticks {
    /** How long Undo is offered, unless the person set the phone to give them more time (`undoTime`). */
    const val UNDO_MS = 5_000L

    /** The longest Undo is offered, whatever the phone asks. */
    const val UNDO_MOST_MS = 2 * 60_000L

    /** How long a task that is on its way back may be drawn from memory, until the database has it open again. */
    const val RESTORE_MS = 3_000L

    /** How many ticked tasks the tray shows in full; older ones fold into one line "+2 done". */
    const val TRAY_MAX = 3

    fun kindOf(task: Task): TickKind = when {
        task.parentId != null -> TickKind.Sub
        task.repeat != null -> TickKind.Repeat
        else -> TickKind.Plain
    }

    /** [ticks] without the ones whose time is up at [now]; the same map when nothing is. */
    fun expire(ticks: Map<String, Tick>, now: Long): Map<String, Tick> {
        val kept = ticks.filterValues { now < deadline(it) }
        return if (kept.size == ticks.size) ticks else kept
    }

    /** The first moment at which [expire] has something to do, or null when there are no ticks. */
    fun nextExpiry(ticks: Map<String, Tick>): Long? = ticks.values.minOfOrNull(::deadline)

    private fun deadline(t: Tick): Long = t.restoringSince?.plus(RESTORE_MS) ?: (t.at + t.stays)

    /**
     * What the screen shows: [open] (the database's open tasks) with the [ticks] on top.
     * - A ticked plain task is gone from the list (with its subtasks) and stands in the tray, also when the database
     *   still has it open for a moment: the row does not flash back.
     * - A ticked subtask stays under its parent as ticked; a repeating task stays in place as ticked while it is
     *   still open (it moved on). When its rhythm ended it is done like a plain task.
     * - A task whose Undo was tapped is back in the list at once, drawn from the tick until the database has it.
     */
    fun apply(open: List<Task>, ticks: Map<String, Tick>): Shown {
        if (ticks.isEmpty()) return Shown(open, emptySet(), emptyList())
        val have = open.mapTo(HashSet()) { it.id }
        val hidden = HashSet<String>()
        val pending = LinkedHashSet<String>()
        val extra = ArrayList<Task>()
        val tray = ArrayList<Tick>()
        for (t in ticks.values.sortedBy { it.at }) {
            val id = t.task.id
            when {
                t.restoring -> if (id !in have) {
                    extra += t.task
                    t.kids.filterTo(extra) { it.id !in have }
                }
                t.kind == TickKind.Sub -> {
                    pending += id
                    if (id !in have) extra += t.task
                }
                t.kind == TickKind.Repeat && id in have -> pending += id
                else -> {
                    hidden += id
                    tray += t
                }
            }
        }
        val tasks = if (hidden.isEmpty() && extra.isEmpty()) open else (open + extra).filter { it.id !in hidden && it.parentId !in hidden }
        return Shown(tasks, pending, tray)
    }
}
