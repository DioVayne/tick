package nl.detussenpartij.tick.feature.calendar

import androidx.compose.runtime.Immutable
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.TaskOnCalendar
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.Edge
import nl.detussenpartij.tick.core.tasklist.RowModel
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.core.tasklist.TickKind
import nl.detussenpartij.tick.core.tasklist.Ticks
import nl.detussenpartij.tick.core.tasklist.TrayItem
import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.Appointments
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.DayPart
import nl.detussenpartij.tick.logic.GridDay
import nl.detussenpartij.tick.logic.TaskCalendar
import nl.detussenpartij.tick.logic.TaskMoment
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekStart
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * A mark under a day number in the month: a task (a dot), or an appointment (a stripe in the colour of its calendar).
 *
 * @property source the calendar of an appointment when there are two or more; null for a task, and for an appointment
 *   while one calendar is linked (grey then).
 * @property quiet an appointment that does not count as busy: drawn lighter.
 */
@Immutable
internal data class Mark(val event: Boolean, val source: CalendarSource? = null, val quiet: Boolean = false)

/** What is on one day of the month: how many tasks and appointments, and the first few as stripes. */
@Immutable
internal data class DayCell(val tasks: Int, val events: Int, val marks: List<Mark>) {
    /** How many are not drawn as a stripe. */
    val more: Int get() = tasks + events - marks.size
}

/** A line of the day's agenda. [key] is unique within the day. */
internal sealed interface DayItem {
    val key: String
    val at: Instant

    /**
     * A task at one of its moments, as the shared task row.
     *
     * @property later a coming time of a repeating task that is not the one it is at now: shown, not ticked.
     */
    @Immutable
    data class TaskItem(val row: RowModel, override val at: Instant, val later: Boolean = false, val nth: Int = 1) : DayItem {
        /** The task and the moment; [nth] only counts when the day holds that pair more than once ([CalendarRules.unique]). */
        override val key: String get() = "t:" + row.id + "@" + at.toEpochMilli() + if (nth > 1) "#$nth" else ""
    }

    /**
     * An appointment from a linked calendar on this day (`busyItem` in public/calendarview.js).
     *
     * @property part which part of this day it takes; one of several days starts on the first, goes on for whole days
     *   and ends on the last.
     * @property time what there is to say with [part]: "09:00–10:00", the start ([DayPart.FROM]), the end
     *   ([DayPart.UNTIL]), or null for a whole day.
     * @property source its calendar when there are two or more, and [sourceNumber] that calendar's place (from 1).
     * @property choice what a tap offers; null: nothing (an appointment without a title).
     */
    @Immutable
    data class EventItem(
        val event: Appointment,
        override val at: Instant,
        val part: DayPart,
        val time: String?,
        val source: CalendarSource?,
        val sourceNumber: Int,
        val choice: BusyChoice?,
        override val key: String,
    ) : DayItem
}

/**
 * The Calendar screen, ready to draw.
 *
 * @property cells what is on the days of the month on the screen and of the months next to it (a swipe shows those
 *   at once); a day without anything is not in the map.
 * @property day the chosen day, [dayTitle] its name, [items] what is on it in order of time.
 * @property overdue only when [day] is today: the tasks whose time has passed on an earlier day.
 * @property loaded the server has said which calendars are linked; [linked] one is.
 * @property fetchedAt when the appointments were fetched (ms).
 */
@Immutable
internal data class CalendarModel(
    val today: LocalDate,
    val day: LocalDate,
    val dayTitle: String,
    val cells: Map<LocalDate, DayCell>,
    val overdue: List<DayItem.TaskItem>,
    val items: List<DayItem>,
    val tray: List<TrayItem>,
    val loaded: Boolean,
    val linked: Boolean,
    val fetchedAt: Long?,
)

/**
 * What the Calendar shows, worked out without a screen: the month of public/calendarview.js (`monthView`) as stripes,
 * and under it the agenda of one day (`agendaView` for that day). The sums themselves are `TaskCalendar` and
 * `Appointments` in `:logic`.
 */
internal object CalendarRules {
    /** So many stripes a day shows at most (`MAX_CHIPS`). */
    const val MAX_MARKS = 3

    /** A month is drawn as this many weeks, so every month is as high. */
    const val WEEKS = 6

    /**
     * The weeks of [month] on the screen: `monthGrid`, filled up to [WEEKS] with the first days of the next month
     * (the web app's month is as high as its weeks; on a phone the agenda under it would jump).
     */
    fun weeks(month: YearMonth, weekStart: WeekStart): List<List<GridDay>> {
        val grid = TaskCalendar.monthGrid(month, weekStart)
        val next = grid.last().last().day
        return grid + List(WEEKS - grid.size) { w -> List(7) { d -> GridDay(next.plusDays((w * 7 + d + 1).toLong()), false) } }
    }

    /** The open tasks that stand on a calendar: those with a reminder, subtasks included (`tasks()` in calendarview.js). */
    fun onCalendar(open: List<Task>): List<TaskOnCalendar> = open.filter { it.remindAt != null && !it.done && !it.deleted }.map(::TaskOnCalendar)

    /**
     * The days the stripes are worked out for: every day the grids of [month], the month before and the month after
     * show. Returns the first day and the day after the last.
     */
    fun window(month: YearMonth, weekStart: WeekStart): Pair<LocalDate, LocalDate> {
        val first = weeks(month.minusMonths(1), weekStart).first().first().day
        val last = weeks(month.plusMonths(1), weekStart).last().last().day
        return first to last.plusDays(1)
    }

    /** What is on each day from [from] up to but not including [to]: tasks and appointments together, in order of time. */
    fun cells(tasks: List<TaskOnCalendar>, calendar: CalendarState, from: LocalDate, to: LocalDate, zone: ZoneId): Map<LocalDate, DayCell> {
        val start = WallClock.startOfDay(from, zone)
        val end = WallClock.startOfDay(to, zone)
        val byDay = TaskCalendar.tasksByDay(tasks, start, end, zone)
        val busy = Appointments.byDay(calendar.events.orEmpty(), start, end, zone)
        val out = HashMap<LocalDate, DayCell>()
        for (day in byDay.keys + busy.keys) {
            val mine = byDay[day].orEmpty()
            val theirs = busy[day].orEmpty()
            // Tasks before appointments at the same moment, as the web app puts them.
            val marks = (mine.map { it.at to Mark(event = false) } + theirs.map { it.at to Mark(true, calendar.sourceOf(it.appointment), it.appointment.free) })
                .sortedBy { it.first }.take(MAX_MARKS).map { it.second }
            out[day] = DayCell(mine.size, theirs.size, marks)
        }
        return out
    }

    /**
     * The agenda of [day]: its tasks as rows (from [rows], the rows of all open tasks by id) and its appointments,
     * in order of time. For today also what is overdue.
     *
     * - The reminder of a task is a row that ticks like anywhere else.
     * - A coming time of a repeating task is the same row with that time and a tick box that does nothing: the task
     *   is ticked at the time it is at now.
     * - A repeating task that was ticked a moment ago stays where it stood, with Undo, although its reminder has
     *   moved on already.
     */
    fun day(
        day: LocalDate,
        today: LocalDate,
        tasks: List<TaskOnCalendar>,
        rows: Map<String, RowModel>,
        ticks: Map<String, Tick>,
        calendar: CalendarState,
        now: Instant,
        zone: ZoneId,
        times: TaskTimes,
    ): Pair<List<DayItem.TaskItem>, List<DayItem>> {
        val start = WallClock.startOfDay(day, zone)
        val end = WallClock.startOfDay(day.plusDays(1), zone)
        // A repeating task that was ticked a moment ago has moved on to its next time already. It stays where it
        // was ticked, as ticked and with Undo; at its coming times it is an open task like before.
        val movedOn = ticks.values.filter { it.kind == TickKind.Repeat && !it.restoring && it.task.remindAt != null && rows[it.task.id]?.pending == true }.associateBy { it.task.id }
        fun ticked(t: Tick, time: String) = DayItem.TaskItem(rows.getValue(t.task.id).plain().copy(time = time, timePast = false, late = false), t.task.remindAt!!)
        fun open(id: String): RowModel? = rows[id]?.let { if (id in movedOn) it.copy(checked = false, pending = false) else it }

        val overdue = ArrayList<DayItem.TaskItem>()
        val moments: List<TaskMoment<TaskOnCalendar>>
        if (day == today) {
            val agenda = TaskCalendar.agenda(tasks, now, 1, zone)
            moments = agenda.days.firstOrNull { it.day == day }?.items.orEmpty()
            val was = movedOn.values.filter { it.task.remindAt!!.isBefore(start) }
            for (t in was) overdue += ticked(t, times.full(t.task.remindAt!!))
            for (m in agenda.overdue) if (was.none { it.task.id == m.task.task.id }) open(m.task.task.id)?.let { overdue += DayItem.TaskItem(it.plain(), m.at) }
            overdue.sortBy { it.at }
        } else {
            moments = TaskCalendar.tasksByDay(tasks, start, end, zone)[day].orEmpty()
        }
        val items = ArrayList<DayItem>()
        val here = HashSet<String>()
        for (t in movedOn.values) {
            val was = t.task.remindAt!!
            if (was.isBefore(start) || !was.isBefore(end)) continue
            here += t.task.id
            items += ticked(t, times.time(was))
        }
        for (m in moments) {
            val task = m.task.task
            if (task.id in here) continue
            val row = open(task.id) ?: continue
            val own = m.at == task.remindAt
            items += when {
                // Waiting for a place or a trigger since an earlier day: its own date stays in the row.
                own && m.at.isBefore(start) -> DayItem.TaskItem(row.plain(), m.at)
                own -> DayItem.TaskItem(row.plain().copy(time = times.time(m.at)), m.at)
                else -> DayItem.TaskItem(
                    row.plain().copy(
                        time = times.time(m.at), timePast = false, late = false, repeat = true, checked = false, pending = false, locked = true,
                        pinned = false, subDone = 0, subTotal = 0, place = null,
                    ),
                    m.at, later = true,
                )
            }
        }
        val seen = HashMap<String, Int>()
        for (b in Appointments.byDay(calendar.events.orEmpty(), start, end, zone)[day].orEmpty()) {
            val ev = b.appointment
            val base = "e:" + ev.feed + "|" + ev.title + "|" + ev.start.toEpochMilli() + "|" + ev.end.toEpochMilli()
            val n = seen.merge(base, 1, Int::plus) ?: 1
            val source = calendar.sourceOf(ev)
            val part = if (ev.allDay) DayPart.ALL_DAY else Appointments.part(ev.start.toEpochMilli(), ev.end.toEpochMilli(), start.toEpochMilli(), end.toEpochMilli())
            items += DayItem.EventItem(
                event = ev, at = b.at, part = part,
                time = when (part) {
                    DayPart.ALL_DAY -> null
                    DayPart.FROM -> times.time(ev.start)
                    DayPart.UNTIL -> times.time(ev.end)
                    DayPart.BETWEEN -> times.time(ev.start) + "–" + times.time(ev.end)
                },
                source = source, sourceNumber = source?.let(calendar::numberOf) ?: 0,
                choice = Appointments.choice(ev), key = if (n == 1) base else "$base#$n",
            )
        }
        // In order of time; at the same moment the tasks first (the sort keeps the order they have here).
        return unique(overdue) to unique(items.sortedBy { it.at })
    }

    /**
     * [items] with a key that no other line of the list has, whatever the data says: a lazy list stops the app when
     * two of its lines share a key. A line whose key was taken already gets a number behind it.
     */
    @Suppress("UNCHECKED_CAST") // a line stays of its own kind: only its number changes
    fun <T : DayItem> unique(items: List<T>): List<T> {
        val taken = HashSet<String>()
        if (items.all { taken.add(it.key) }) return items
        taken.clear()
        return items.map { item ->
            val first: DayItem = item
            var out = first
            var n = 1
            while (!taken.add(out.key)) {
                n++
                out = when (first) {
                    is DayItem.TaskItem -> first.copy(nth = n)
                    is DayItem.EventItem -> first.copy(key = first.key + "#" + n)
                }
            }
            out as T
        }
    }

    fun model(
        open: List<Task>,
        rows: List<RowModel>,
        tray: List<TrayItem>,
        ticks: Map<String, Tick>,
        calendar: CalendarState,
        month: YearMonth,
        day: LocalDate,
        now: Instant,
        zone: ZoneId,
        weekStart: WeekStart,
        times: TaskTimes,
    ): CalendarModel {
        val today = WallClock.parts(now, zone).toLocalDate()
        // The tasks as every list shows them now: one that was ticked a moment ago is gone at once, one whose Undo
        // was tapped is back at once (see Ticks.apply).
        val tasks = onCalendar(Ticks.apply(open, ticks).tasks)
        val (from, to) = window(month, weekStart)
        val (overdue, items) = day(day, today, tasks, rows.associateBy { it.id }, ticks, calendar, now, zone, times)
        return CalendarModel(
            today = today, day = day, dayTitle = times.day(WallClock.startOfDay(day, zone).plusSeconds(12 * 3600)),
            cells = cells(tasks, calendar, from, to, zone), overdue = overdue, items = items, tray = tray,
            loaded = calendar.loaded, linked = calendar.linked, fetchedAt = calendar.at,
        )
    }

    // A row on its own in the agenda: no level, no card shared with a parent, no star.
    private fun RowModel.plain(): RowModel = copy(sub = false, edge = Edge.Only, star = false)
}
