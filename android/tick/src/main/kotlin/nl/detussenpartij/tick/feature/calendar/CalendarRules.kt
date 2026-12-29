package nl.detussenpartij.tick.feature.calendar

import androidx.compose.runtime.Immutable
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.TaskOnCalendar
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.core.tasklist.TickKind
import nl.detussenpartij.tick.core.tasklist.Ticks
import nl.detussenpartij.tick.core.tasklist.TrayItem
import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.Appointments
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.DayAppointment
import nl.detussenpartij.tick.logic.DayPart
import nl.detussenpartij.tick.logic.TaskCalendar
import nl.detussenpartij.tick.logic.TaskMoment
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekStart
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The two ways the Calendar shows itself (`S.mode` in public/calendarview.js). */
internal enum class CalendarMode { Month, Agenda }

/**
 * What of the Calendar is on the screen (`S` in public/calendarview.js).
 *
 * @property month the month of [CalendarMode.Month]; null: the month it is today, also after midnight.
 * @property day the day that was chosen in that month; null: today when it is in that month, else its first day.
 * @property from the first day of [CalendarMode.Agenda]; null: today, also after midnight.
 * @property days how many days the agenda shows from there on.
 */
internal data class CalendarView(val mode: CalendarMode, val month: YearMonth? = null, val from: LocalDate? = null, val days: Int = CalendarRules.STEP, val day: LocalDate? = null) {
    fun month(today: LocalDate): YearMonth = month ?: YearMonth.from(today)
    fun from(today: LocalDate): LocalDate = from ?: today

    /**
     * The chosen day: always one of the month on the screen. A day of another month (at midnight the month went on
     * with the date) counts for nothing any more.
     */
    fun day(today: LocalDate): LocalDate {
        val shown = month(today)
        return day?.takeIf { YearMonth.from(it) == shown } ?: today.takeIf { YearMonth.from(it) == shown } ?: shown.atDay(1)
    }
}

/** What the Calendar is drawn with before anything else is known: the day it is, how a week starts and the zone of the days. */
internal data class CalendarFrame(val today: LocalDate, val weekStart: WeekStart, val zone: ZoneId)

/** One of the first few things of a day in the month: a bar on a phone, its name on a wide screen. */
@Immutable
internal sealed interface CellItem {
    data class OfTask(val title: String) : CellItem

    /** @property source the calendar when there are two or more, else null. */
    data class OfEvent(val event: Appointment, val source: CalendarSource?) : CellItem
}

/** What is on one day of the month: how many tasks and appointments, and the first few of them. */
@Immutable
internal data class DayCell(val tasks: Int, val events: Int, val shown: List<CellItem>) {
    /** How many are not among the first few. */
    val more: Int get() = tasks + events - shown.size
}

/** A line of the agenda, or of the chosen day under the month. [key] is unique in the whole list. */
@Immutable
internal sealed interface AgendaLine {
    val key: String

    /** The name above a block: [day] with its [title], or "Overdue" when both are null. */
    data class Head(val day: LocalDate?, val title: String?, val today: Boolean) : AgendaLine {
        override val key: String get() = if (day == null) "late" else "d:$day"
    }

    /**
     * A task at one of its moments.
     *
     * @property time "09:00", and [date] "7 Jan" for an overdue one.
     * @property tickable it can be ticked here: not at a coming time of a repeating task (it is ticked at the time it is at
     *   now), and not when it is on someone else's name.
     */
    data class OfTask(override val key: String, val task: Task, val time: String, val date: String?, val tickable: Boolean) : AgendaLine

    /**
     * An appointment from a linked calendar on one of its days (`busyItem` in public/calendarview.js).
     *
     * @property part which part of this day it takes; one of several days starts on the first, goes on for whole days
     *   and ends on the last.
     * @property time what there is to say with [part]: "09:00–10:00", the start ([DayPart.FROM]), the end
     *   ([DayPart.UNTIL]), or null for a whole day.
     * @property source its calendar when there are two or more, and [sourceNumber] that calendar's place (from 1).
     * @property choice what a tap offers; null: nothing (an appointment without a title).
     */
    data class OfEvent(
        override val key: String,
        val event: Appointment,
        val part: DayPart,
        val time: String?,
        val source: CalendarSource?,
        val sourceNumber: Int,
        val choice: BusyChoice?,
    ) : AgendaLine

    /** The same line under another key. */
    fun keyed(key: String): AgendaLine = when (this) {
        is Head -> this
        is OfTask -> copy(key = key)
        is OfEvent -> copy(key = key)
    }
}

/** A calendar under the month and the agenda: which colour is which; [number] is its place, for one without a name. */
@Immutable
internal data class LegendKey(val source: CalendarSource, val number: Int)

/**
 * The Calendar screen, ready to draw. Only what [mode] shows is worked out: [cells] for the month.
 *
 * @property lines the agenda, or in the month the chosen day: always its name, and what is on it; with today first what is overdue.
 * @property month the month on the screen; [cells] has the days of the months next to it too (a swipe shows those at
 *   once); a day without anything is not in the map.
 * @property day the chosen day of [month].
 * @property loaded the server has said which calendars are linked; [linked] one is.
 * @property fetchedAt when the appointments were fetched (ms).
 */
@Immutable
internal data class CalendarModel(
    val today: LocalDate,
    val mode: CalendarMode,
    val month: YearMonth,
    val from: LocalDate,
    val day: LocalDate,
    val cells: Map<LocalDate, DayCell>,
    val lines: List<AgendaLine>,
    val legend: List<LegendKey>,
    val tray: List<TrayItem>,
    val loaded: Boolean,
    val linked: Boolean,
    val fetchedAt: Long?,
)

/** The tasks and the appointments as the Calendar counts with them, whatever part of it is on the screen. */
internal class CalendarContent(val tasks: List<TaskOnCalendar>, val locked: Set<String>, val tray: List<TrayItem>, val calendar: CalendarState)

/**
 * What the Calendar shows, worked out without a screen: the month (`monthView` in public/calendarview.js) and the
 * agenda (`agendaView`). The sums themselves are `TaskCalendar` and `Appointments` in `:logic`.
 */
internal object CalendarRules {
    /** So many things a day of the month shows at most (`MAX_CHIPS`). */
    const val MAX_SHOWN = 3

    /** The agenda shows so many days, and so many more each time (`AGENDA_STEP`). */
    const val STEP = 30

    private const val CLAIM = "\"claimed_by\":{"

    /**
     * What there is to show: the open tasks with a reminder, subtasks included (`tasks()` in calendarview.js), without
     * what was ticked a moment ago. All of that stands in the tray, with Undo: a row that stays as ticked, as in the
     * lists, the Calendar does not have. A repeating task that was ticked is back at once at its next time.
     *
     * @param me who is logged in: a task on someone else's name is not ticked here.
     */
    fun content(open: List<Task>, ticks: Map<String, Tick>, calendar: CalendarState, me: String?): CalendarContent {
        val shown = Ticks.apply(open, ticks)
        val here = shown.tasks.filter { t ->
            if (t.remindAt == null || t.done || t.deleted) return@filter false
            val tick = if (t.id in shown.pending) ticks[t.id] else null
            tick == null || (tick.kind == TickKind.Repeat && t.remindAt != tick.task.remindAt)
        }
        val claimed = open.filter { CLAIM in it.raw && ShareRules.lockedBy(it, null, me) != null }.mapTo(HashSet()) { it.id }
        val locked = if (claimed.isEmpty()) claimed else here.filter { it.id in claimed || it.parentId in claimed }.mapTo(HashSet()) { it.id }
        val tray = ticks.values.filter { !it.restoring }.sortedBy { it.at }.map { TrayItem(it.task.id, it.task.title, it.at, it.stays) }
        return CalendarContent(here.map(::TaskOnCalendar), locked, tray, calendar)
    }

    /**
     * The days the month is worked out for: every day the grids of [month], the month before and the month after show.
     * Returns the first day and the day after the last.
     */
    fun window(month: YearMonth, weekStart: WeekStart): Pair<LocalDate, LocalDate> {
        val first = TaskCalendar.monthGrid(month.minusMonths(1), weekStart).first().first().day
        val last = TaskCalendar.monthGrid(month.plusMonths(1), weekStart).last().last().day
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
            val shown = (mine.map { it.at to CellItem.OfTask(it.task.title) } +
                theirs.map { it.at to CellItem.OfEvent(it.appointment, calendar.sourceOf(it.appointment)) })
                .sortedBy { it.first }.take(MAX_SHOWN).map { it.second }
            out[day] = DayCell(mine.size, theirs.size, shown)
        }
        return out
    }

    /**
     * The agenda of [days] days from [from] on (`agendaView`): what is overdue when it starts today, and then every
     * day that has something, with its tasks and appointments in order of time. A task that still waits for a place or
     * a trigger after its time stands with the first day.
     */
    fun lines(content: CalendarContent, from: LocalDate, days: Int, today: LocalDate, zone: ZoneId, times: TaskTimes): List<AgendaLine> {
        val start = WallClock.startOfDay(from, zone)
        val end = WallClock.startOfDay(from.plusDays(days.toLong()), zone)
        val agenda = TaskCalendar.agenda(content.tasks, start, days, zone)
        val out = ArrayList<AgendaLine>()
        if (from == today) overdue(out, agenda.overdue, content, zone, times)
        val byDay = agenda.days.associate { it.day to it.items }
        val busy = Appointments.byDay(content.calendar.events.orEmpty(), start, end, zone)
        for (day in (byDay.keys + busy.keys).sorted()) block(out, content, day, byDay[day].orEmpty(), busy[day].orEmpty(), today, zone, times)
        return unique(out)
    }

    /**
     * What stands under the month for the chosen [day]: its name, and exactly what its cell counts ([cells]). With
     * today what is overdue comes first, as in the agenda ([lines]); the cell does not count that. A task that still
     * waits for a place or a trigger after its time is not overdue and stands on the day of that time: in the agenda
     * it would come along with every day that is asked for.
     */
    fun dayLines(content: CalendarContent, day: LocalDate, today: LocalDate, zone: ZoneId, times: TaskTimes): List<AgendaLine> {
        val start = WallClock.startOfDay(day, zone)
        val end = WallClock.startOfDay(day.plusDays(1), zone)
        val tasks = TaskCalendar.tasksByDay(content.tasks, start, end, zone)[day].orEmpty()
        val busy = Appointments.byDay(content.calendar.events.orEmpty(), start, end, zone)[day].orEmpty()
        val out = ArrayList<AgendaLine>()
        if (day == today) overdue(out, TaskCalendar.agenda(content.tasks, start, 1, zone).overdue, content, zone, times)
        block(out, content, day, tasks, busy, today, zone, times)
        return unique(out)
    }

    /** "Overdue" into [out], with the tasks and their dates; nothing when there are none. */
    private fun overdue(out: MutableList<AgendaLine>, tasks: List<TaskMoment<TaskOnCalendar>>, content: CalendarContent, zone: ZoneId, times: TaskTimes) {
        if (tasks.isEmpty()) return
        val short = DateTimeFormatter.ofPattern("d MMM", times.locale).withZone(zone)
        out += AgendaLine.Head(null, null, today = false)
        tasks.mapTo(out) { taskLine(it, content, times, short.format(it.at).replace(".", "")) }
    }

    private fun taskLine(m: TaskMoment<TaskOnCalendar>, content: CalendarContent, times: TaskTimes, date: String? = null): AgendaLine {
        val task = m.task.task
        return AgendaLine.OfTask("t:" + task.id + "@" + m.at.toEpochMilli(), task, times.time(m.at), date, tickable = m.at == task.remindAt && task.id !in content.locked)
    }

    /** One day into [out]: its name, and its [tasks] and appointments ([busy]) in order of time. */
    private fun block(out: MutableList<AgendaLine>, content: CalendarContent, day: LocalDate, tasks: List<TaskMoment<TaskOnCalendar>>, busy: List<DayAppointment>, today: LocalDate, zone: ZoneId, times: TaskTimes) {
        val calendar = content.calendar
        val dayStart = WallClock.startOfDay(day, zone)
        val dayEnd = WallClock.startOfDay(day.plusDays(1), zone)
        out += AgendaLine.Head(day, times.day(dayStart.plusSeconds(12 * 3600)), today = day == today)
        val items = ArrayList<Pair<Instant, AgendaLine>>()
        for (m in tasks) items += m.at to taskLine(m, content, times)
        for (b in busy) {
            val ev = b.appointment
            val source = calendar.sourceOf(ev)
            val part = if (ev.allDay) DayPart.ALL_DAY else Appointments.part(ev.start.toEpochMilli(), ev.end.toEpochMilli(), dayStart.toEpochMilli(), dayEnd.toEpochMilli())
            items += b.at to AgendaLine.OfEvent(
                key = CalendarFocus.key(CalendarFocus.of(day, ev)),
                event = ev, part = part,
                time = when (part) {
                    DayPart.ALL_DAY -> null
                    DayPart.FROM -> times.time(ev.start)
                    DayPart.UNTIL -> times.time(ev.end)
                    DayPart.BETWEEN -> times.time(ev.start) + "–" + times.time(ev.end)
                },
                source = source, sourceNumber = source?.let(calendar::numberOf) ?: 0, choice = Appointments.choice(ev),
            )
        }
        // In order of time; at the same moment the tasks first (the sort keeps the order they have here).
        items.sortedBy { it.first }.mapTo(out) { it.second }
    }

    /**
     * [lines] with a key that no other line of the list has, whatever the data says: a lazy list stops the app when
     * two of its lines share a key. A line whose key was taken already gets a number behind it.
     */
    fun unique(lines: List<AgendaLine>): List<AgendaLine> {
        val taken = HashSet<String>()
        if (lines.all { taken.add(it.key) }) return lines
        taken.clear()
        return lines.map { line ->
            var out = line
            var n = 1
            while (!taken.add(out.key)) out = line.keyed(line.key + "#" + ++n)
            out
        }
    }

    fun model(content: CalendarContent, frame: CalendarFrame, view: CalendarView, times: TaskTimes): CalendarModel {
        val month = view.month(frame.today)
        val from = view.from(frame.today)
        val calendar = content.calendar
        return CalendarModel(
            today = frame.today, mode = view.mode, month = month, from = from, day = view.day(frame.today),
            cells = if (view.mode == CalendarMode.Month) window(month, frame.weekStart).let { (a, b) -> cells(content.tasks, calendar, a, b, frame.zone) } else emptyMap(),
            lines = when (view.mode) {
                CalendarMode.Month -> dayLines(content, view.day(frame.today), frame.today, frame.zone, times)
                CalendarMode.Agenda -> lines(content, from, view.days, frame.today, frame.zone, times)
            },
            legend = calendar.sources.values.mapIndexed { i, s -> LegendKey(s, i + 1) },
            tray = content.tray, loaded = calendar.loaded, linked = calendar.linked, fetchedAt = calendar.at,
        )
    }
}
