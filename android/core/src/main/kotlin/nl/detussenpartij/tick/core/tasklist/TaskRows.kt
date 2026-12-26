package nl.detussenpartij.tick.core.tasklist

import androidx.compose.runtime.Immutable
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.logic.CondWait
import nl.detussenpartij.tick.logic.Today
import nl.detussenpartij.tick.logic.WallClock

/** Where a row stands in its card: a task and its subtasks share one card. */
enum class Edge { Only, First, Middle, Last }

/**
 * One row of a task list, ready to draw: every text is worked out, so drawing a row computes nothing and a row whose
 * task did not change is equal to the one before (and is not drawn again).
 *
 * @property sub drawn as a subtask, one level under its parent.
 * @property checked done, or ticked a moment ago.
 * @property pending ticked a moment ago and still in the list: the row offers Undo.
 * @property locked on someone else's name in a shared list: only that person ticks it.
 * @property time the reminder as text, or null; [timePast] when that moment has passed, [late] when it was before
 *   today (the row then says so after the time, outside Today).
 * @property subDone and [subTotal]: the counter "1/3" of a task with subtasks; no counter when [subTotal] is 0.
 * @property pinned stands on top of its list; the pin behind the title lets go of it.
 * @property star due today or overdue (in the lists; Today itself shows nothing else).
 * @property list the name on the list pill, or null when the screen is that list; [listColor] its colour
 *   (0xAARRGGBB) or null for grey.
 */
@Immutable
data class RowModel(
    val id: String,
    val task: Task,
    val title: String,
    val sub: Boolean,
    val edge: Edge,
    val checked: Boolean,
    val pending: Boolean,
    val locked: Boolean,
    val time: String?,
    val timePast: Boolean,
    val late: Boolean,
    val repeat: Boolean,
    val place: String?,
    /** How many places the task has besides [place] ("Station +2"). */
    val placeMore: Int = 0,
    /** The time has passed but the task still waits for its place or trigger ("combining conditions"): not late. */
    val wait: Boolean = false,
    val subDone: Int,
    val subTotal: Int,
    val pinned: Boolean,
    val star: Boolean,
    val list: String?,
    val listColor: Long?,
    /** The first line of the notes, or around what is searched for; null for none. */
    val note: String? = null,
    /** What is searched for, in small letters: marked in the title and the [note]. Empty: no search. */
    val needle: String = "",
    /** [pending]: when it was ticked, and how long Undo stays (the line that runs out). */
    val tickedAt: Long = 0,
    val undoStays: Long = Ticks.UNDO_MS,
)

/** A ticked task in the tray: Undo is offered until [at] + [stays]; [list] and its colour where the rows have them too. */
@Immutable
data class TrayItem(val id: String, val title: String, val at: Long, val stays: Long = Ticks.UNDO_MS, val list: String? = null, val listColor: Long? = null)

/** A block of rows with an optional heading ("Overdue 2"); [quiet]: a small grey one ("Completed" under what a search found). */
@Immutable
data class RowSection(val key: String, val rows: List<RowModel>, val title: String? = null, val count: Int = 0, val danger: Boolean = false, val quiet: Boolean = false)

/** A list screen: its rows, top to bottom, and the tray. */
@Immutable
data class ListModel(val rows: List<RowModel>, val tray: List<TrayItem>)

/** The Today screen: the date on top, the two blocks (top-level tasks counted in [lateCount] and [todayCount]) and the tray. */
@Immutable
data class TodayModel(
    val day: String,
    val late: List<RowModel>,
    val today: List<RowModel>,
    val lateCount: Int,
    val todayCount: Int,
    val tray: List<TrayItem>,
)

/** The numbers on the bottom bar and in the drawer. */
@Immutable
data class Counts(
    /** Open top-level tasks with a reminder before midnight: the number on the app icon. */
    val due: Int = 0,
    /** How many of [due] are overdue (before today). */
    val late: Int = 0,
    /** Every open task, subtasks included. */
    val open: Int = 0,
)

/**
 * What the rows of one screen have in common.
 *
 * @param now the current moment (ms); [times] holds Tick's time zone.
 * @param names all list names, for the colours of the pills.
 * @param me the id of who is logged in, for tasks on someone else's name.
 */
class RowContext(val times: TaskTimes, val now: Long, val names: List<String> = emptyList(), val me: String? = null) {
    val moment: Instant = Instant.ofEpochMilli(now)
    private val today = WallClock.parts(moment, times.zone).toLocalDate()
    val dayStart: Instant = WallClock.startOfDay(today, times.zone)
    val dayEnd: Instant = WallClock.startOfDay(today.plusDays(1), times.zone)
    internal val colors: Map<String, Long> by lazy(LazyThreadSafetyMode.NONE) { ListColors.map(names) }
    internal fun color(list: String): Long? = colors[list] ?: ListColors.of(list, names)
}

/**
 * Turns tasks into the rows of a screen, the way public/render.js does: pinned first, then by position; subtasks under
 * their parent (a subtask whose parent is not on the screen stands on its own); what was ticked a moment ago where
 * [Ticks.apply] puts it.
 */
object TaskRows {
    private val TOP_ORDER = compareByDescending<Task> { it.pinned && it.parentId == null }.thenBy { it.position }.thenBy { it.id }

    /**
     * A list of open tasks: [TaskView.All] or one list. [done] is what was done recently (for the subtask counters).
     * With a [needle] (see [TaskSearch]) only the tasks that match.
     */
    fun list(view: TaskView, open: List<Task>, done: List<Task>, ticks: Map<String, Tick>, c: RowContext, needle: String = ""): ListModel {
        val shown = Ticks.apply(open, ticks)
        val name = (view as? TaskView.OneList)?.name
        val inView = TaskSearch.open(if (name == null) shown.tasks else shown.tasks.filter { it.list == name }, needle)
        val ids = inView.mapTo(HashSet()) { it.id }
        val (tops, kids) = inView.partition { it.parentId == null || it.parentId !in ids }
        val build = Build(c, open, done, shown.pending, kids.groupBy { it.parentId!! }, todayView = false, pill = name == null, star = due(shown, c), ticks = ticks, needle = needle)
        val tray = shown.tray.filter { name == null || it.task.list == name }
        return ListModel(build.rows(tops.sortedWith(TOP_ORDER)), tray.map { trayItem(it, c, pill = name == null) })
    }

    /** The Today screen (`renderToday`): overdue and today from every list, the earliest first. A [needle] is only marked here. */
    fun today(open: List<Task>, done: List<Task>, ticks: Map<String, Tick>, c: RowContext, needle: String = ""): TodayModel {
        val shown = Ticks.apply(open, ticks)
        val s = Today.sections(shown.tasks, shown.pending, c.moment, c.times.zone)
        val kids = shown.tasks.filter { it.parentId != null }.groupBy { it.parentId!! }
        val build = Build(c, open, done, shown.pending, kids, todayView = true, pill = true, star = emptySet(), ticks = ticks, needle = needle)
        return TodayModel(c.times.day(c.moment), build.rows(s.late), build.rows(s.today), s.late.size, s.today.size, shown.tray.map { trayItem(it, c, pill = true) })
    }

    /** What was done recently, the newest first; a done subtask stands under its parent when that is done too. */
    fun done(done: List<Task>, c: RowContext, needle: String = ""): List<RowModel> {
        val ids = done.mapTo(HashSet()) { it.id }
        val (tops, kids) = done.partition { it.parentId == null || it.parentId !in ids }
        val build = Build(c, emptyList(), emptyList(), emptySet(), kids.groupBy { it.parentId!! }, todayView = false, pill = true, star = emptySet(), needle = needle)
        return build.rows(tops)
    }

    /**
     * A search (`render` and `renderToday` in public/render.js with a search text): from a list or all tasks the open
     * tasks that match, and under them the done ones the server found ([hits], when they belong to this [needle]);
     * from Today only Today's own tasks.
     */
    fun search(view: TaskView, open: List<Task>, done: List<Task>, ticks: Map<String, Tick>, hits: DoneHits, needle: String, c: RowContext): SearchModel {
        if (view == TaskView.Today) {
            val m = today(open, done, ticks, c, needle)
            var keep = false
            val rows = (m.late + m.today).filter { row ->
                if (!row.sub) keep = needle.isEmpty() || TaskSearch.matches(row.task, needle)
                keep
            }
            return SearchModel(rows, emptyList(), m.tray)
        }
        val scope = view as? TaskView.OneList ?: TaskView.All
        val m = list(scope, open, done, ticks, c, needle)
        val shown = m.rows.mapTo(HashSet()) { it.id }.apply { addAll(ticks.keys) }
        val mine = needle.isNotEmpty() && TaskSearch.needle(hits.query) == needle
        val found = if (mine) TaskSearch.done(hits.tasks, shown, (scope as? TaskView.OneList)?.name) else emptyList()
        return SearchModel(m.rows, done(found, c, needle), m.tray)
    }

    /** The numbers behind the bottom bar and the drawer (`dueCount` in public/badge.js). */
    fun counts(open: List<Task>, c: RowContext): Counts {
        val s = Today.sections(open, emptySet(), c.moment, c.times.zone)
        return Counts(due = s.late.size + s.today.size, late = s.late.size, open = open.size)
    }

    private fun trayItem(t: Tick, c: RowContext, pill: Boolean) =
        (pill && t.task.parentId == null).let { named -> TrayItem(t.task.id, t.task.title, t.at, t.stays, t.task.list.takeIf { named }, if (named) c.color(t.task.list) else null) }

    // The tasks with a star in the lists: open, top-level, with a reminder before midnight (`dueTasks` in badge.js).
    private fun due(shown: Shown, c: RowContext): Set<String> = shown.tasks
        .filter { t -> t.parentId == null && !t.done && t.id !in shown.pending && t.remindAt?.isBefore(c.dayEnd) == true }
        .mapTo(HashSet()) { it.id }

    private class Build(
        val c: RowContext,
        open: List<Task>,
        done: List<Task>,
        val pending: Set<String>,
        val kids: Map<String, List<Task>>,
        val todayView: Boolean,
        val pill: Boolean,
        val star: Set<String>,
        val ticks: Map<String, Tick> = emptyMap(),
        val needle: String = "",
    ) {
        // The counter "1/3" counts what the database has: its open subtasks, and the done ones the server counted
        // (`sub_done`) or that are among the recently done, whichever is more (a tick made offline is in the second).
        private val openKids: Map<String, List<Task>> = open.filter { it.parentId != null }.groupBy { it.parentId!! }
        private val doneKids: Map<String, Int> = done.filter { it.parentId != null }.groupingBy { it.parentId!! }.eachCount()
        private val kidOrder = compareBy<Task> { it.id in pending }.thenBy { it.position }.thenBy { it.id }

        fun rows(tops: List<Task>): List<RowModel> {
            val out = ArrayList<RowModel>(tops.size)
            for (t in tops) {
                val under = kids[t.id].orEmpty().sortedWith(kidOrder)
                out += row(t, sub = false, edge = if (under.isEmpty()) Edge.Only else Edge.First)
                under.forEachIndexed { i, k -> out += row(k, sub = true, edge = if (i == under.lastIndex) Edge.Last else Edge.Middle) }
            }
            return out
        }

        private fun row(t: Task, sub: Boolean, edge: Edge): RowModel {
            val isPending = t.id in pending
            val done = t.done || isPending
            val top = t.parentId == null
            val at = t.remindAt
            val wait = !done && CondWait.waits(t.condWait, at, c.moment)
            var time: String? = null
            var past = false
            var late = false
            if (at != null && !t.done) {
                past = at.isBefore(c.moment) && !wait
                late = !done && top && at.isBefore(c.dayStart) && !wait
                time = if (todayView && !late && !at.isBefore(c.dayStart)) c.times.time(at) else c.times.full(at)
            }
            val place = t.location?.takeIf { !t.locationNotified && !done }?.name?.takeIf { it.isNotBlank() }
            var subDone = 0
            var subTotal = 0
            if (top && !t.done) {
                val stillOpen = openKids[t.id].orEmpty()
                val base = maxOf(t.subDone, doneKids[t.id] ?: 0)
                subTotal = base + stillOpen.size
                subDone = base + stillOpen.count { it.id in pending }
            }
            val tick = if (isPending) ticks[t.id] else null
            return RowModel(
                id = t.id, task = t, title = t.title, sub = sub, edge = edge,
                checked = done, pending = isPending, locked = locked(t),
                time = time, timePast = past, late = late && !todayView, repeat = time != null && t.repeat != null,
                place = place, subDone = subDone, subTotal = subTotal,
                placeMore = if (place != null && MORE in t.raw) ((t.json.child("location")?.get("more") as? JsonArray)?.size ?: 0) else 0,
                wait = wait,
                pinned = t.pinned && top && !t.done, star = t.id in star,
                list = if (pill && top) t.list else null,
                listColor = if (pill && top) c.color(t.list) else null,
                note = if (needle.isEmpty()) t.note else TaskSearch.note(t, needle), needle = needle,
                tickedAt = tick?.at ?: 0, undoStays = tick?.stays ?: Ticks.UNDO_MS,
            )
        }

        // On someone else's name. The JSON is only read for a task that has the field at all.
        private fun locked(t: Task): Boolean {
            if (CLAIM !in t.raw) return false
            val by = t.json.child("claimed_by") ?: return false
            return by.text("id") != c.me
        }
    }

    private const val CLAIM = "\"claimed_by\":{"

    // More places than one. The JSON is only read for a task that has the field at all.
    private const val MORE = "\"more\":["
}
