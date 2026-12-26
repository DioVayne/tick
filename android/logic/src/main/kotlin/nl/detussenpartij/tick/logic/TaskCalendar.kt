package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** What the calendar needs to know about a task. The app's task model implements this. */
interface CalendarTask {
    /** Decides the order of tasks at the same moment. */
    val title: String

    /** The reminder time (`remind_at`), or null. */
    val remindAt: Instant?
    val done: Boolean

    /** In the trash (`deleted_at`). */
    val deleted: Boolean

    /** The server's `cond_wait` flag, see [CondWait]. */
    val condWait: Boolean

    /** The repeat of the task (`repeat`), or null. */
    val repeat: TaskRepeat?
}

/**
 * The repeat of a task as the API gives it: the [rule], the moment the series started ([start], `repeat.start`) and the
 * time of the rhythm the task is at now ([at], `repeat.at`; the reminder itself can have been moved away from it).
 * A moment that cannot be read is null. [zone]: on somebody else's task the zone the rule is counted in (`repeat.zone`),
 * null for the viewer's own.
 */
data class TaskRepeat(val rule: String, val start: Instant?, val at: Instant?, val zone: ZoneId? = null)

/** A task at one of its moments. */
data class TaskMoment<T>(val task: T, val at: Instant)

/** A cell of the month grid; [inMonth] is false for the days of the months before and after that fill the weeks. */
data class GridDay(val day: LocalDate, val inMonth: Boolean)

/** The quick buttons of the date picker. */
data class QuickDays(val today: LocalDate, val tomorrow: LocalDate, val nextWeek: LocalDate)

/** A day of the agenda: its tasks in order, and [at], the moment of the first one (for today not before the day started). */
data class AgendaDay<T>(val day: LocalDate, val at: Instant, val items: List<TaskMoment<T>>)

/** The agenda: what is overdue, and the coming days that have tasks. */
data class Agenda<T>(val overdue: List<TaskMoment<T>>, val days: List<AgendaDay<T>>)

/**
 * Calendar sums: a port of public/calendar.js. Days follow Tick's time zone, never that of the device. The JavaScript
 * reads the zone and the start of the week from globals and takes days as numbers or as `YYYY-MM-DD`; here they are
 * arguments and dates. The start of a day (`startOfDay`) is [WallClock.startOfDay].
 */
object TaskCalendar {
    /** The day of a moment in [zone], as `YYYY-MM-DD` (`dayKey`). (For the years 0-99 see [WallClock]: a year is the year here.) */
    fun dayKey(at: Instant, zone: ZoneId): String = key(dayOf(at.toEpochMilli(), zone))

    /** A day as the JavaScript writes it: `YYYY-MM-DD`, the year as it is (not filled up to four digits). */
    fun key(day: LocalDate): String = "${day.year}-${Js.pad(day.monthValue)}-${Js.pad(day.dayOfMonth)}"

    /**
     * The quick buttons of the date picker (`quickDays`). Next week is the first day of the next week (Monday or
     * Sunday, by the start of the week), so always 1 to 7 days on.
     */
    fun quickDays(today: LocalDate, weekStart: WeekStart): QuickDays {
        val toNext = 7 - (today.dayOfWeek.value - weekStart.days[0].value + 7) % 7
        return QuickDays(today, today.plusDays(1), today.plusDays(toNext.toLong()))
    }

    /**
     * Where an empty date picker starts (`pickerDefault`): today at the next whole hour; from 23:00 there is none
     * left, then it is tomorrow at the default time [def].
     */
    fun pickerDefault(now: LocalDateTime, def: LocalTime): LocalDateTime =
        if (now.hour < 23) now.toLocalDate().atTime(now.hour + 1, 0) else now.toLocalDate().plusDays(1).atTime(def.hour, def.minute)

    /** The weeks of a month grid (`monthGrid`): always whole weeks, 4 to 6 rows. */
    fun monthGrid(month: YearMonth, weekStart: WeekStart): List<List<GridDay>> {
        val first = month.atDay(1)
        val lead = (first.dayOfWeek.value - weekStart.days[0].value + 7) % 7
        val rows = (lead + month.lengthOfMonth() + 6) / 7
        return List(rows) { r -> List(7) { c -> first.plusDays((r * 7 + c - lead).toLong()).let { GridDay(it, YearMonth.from(it) == month) } } }
    }

    /**
     * The moments at which a task falls in [from] up to but not including [to] (`taskMoments`). A repeating task
     * counts from the time it is at now (earlier times are not kept): first the reminder itself, also when it was
     * moved to a day outside the rhythm, then the next times of the rhythm after the reminder and after the time the
     * rhythm is at (`repeat.at`), as ticking it off moves it on too.
     *
     * A rhythm per hour or minute gives only its first time of every day (in [zone]), else one task fills the whole
     * calendar; a day that has the reminder already is skipped. A rule that cannot be read gives the reminder alone.
     */
    fun taskMoments(task: CalendarTask, from: Instant, to: Instant, zone: ZoneId): List<Instant> =
        moments(task, from.toEpochMilli(), to.toEpochMilli(), zone).map(Instant::ofEpochMilli)

    /**
     * The tasks per day in [from] up to [to] (`tasksByDay`), per day in order of time and at the same time of title
     * (as [Collation.compare] orders texts). The days come in the order in which the tasks brought them, not sorted.
     */
    fun <T : CalendarTask> tasksByDay(tasks: List<T>, from: Instant, to: Instant, zone: ZoneId): Map<LocalDate, List<TaskMoment<T>>> = byDay(tasks, from.toEpochMilli(), to.toEpochMilli(), zone)

    /**
     * The agenda (`agenda`): the overdue tasks, and the coming [days] days from today that have tasks (empty days are
     * left out). A task that still waits for a place or a trigger after its time ([CondWait]) is not overdue: it
     * stands with today, before today's own. A repeating task that is overdue also stands at its next times.
     * Subtasks count like any task.
     */
    fun <T : CalendarTask> agenda(tasks: List<T>, now: Instant, days: Int, zone: ZoneId): Agenda<T> {
        val day = dayOf(now.toEpochMilli(), zone)
        val today = WallClock.startOfDay(day, zone)
        val end = WallClock.startOfDay(day.plusDays(days.toLong()), zone)
        val overdue = mutableListOf<TaskMoment<T>>()
        val waiting = mutableListOf<TaskMoment<T>>()
        for (task in tasks) {
            val at = task.remindAt?.let { Instant.ofEpochMilli(it.toEpochMilli()) } ?: continue
            if (task.done || task.deleted) continue
            if (at.isBefore(today)) (if (CondWait.waits(task.condWait, at, now)) waiting else overdue).add(TaskMoment(task, at))
        }
        overdue.sortBy { it.at }
        val map = byDay(tasks, today.toEpochMilli(), end.toEpochMilli(), zone)
        if (waiting.isNotEmpty()) {
            val first = dayOf(today.toEpochMilli(), zone)
            map[first] = (waiting.sortedBy { it.at } + map[first].orEmpty()).toMutableList()
        }
        // In the order of the keys as texts, as the JavaScript sorts them.
        return Agenda(overdue, map.entries.sortedBy { key(it.key) }.map { (d, items) -> AgendaDay(d, maxOf(items[0].at, today), items) })
    }

    /**
     * A typed time (`parseTime`), or null when it is not a time. Generous: "7" is 07:00, "715" and "7.15" are 07:15,
     * "1915" and "19:15" are 19:15.
     *
     * With a colon, full stop or space between them they are hours and minutes, also with one digit: "1:5" is 01:05.
     */
    fun parseTime(text: String?): LocalTime? {
        val trimmed = Js.trim(text ?: return null)
        val cut = trimmed.indexOfFirst { it == ':' || it == '.' || Js.isSpace(it) }
        val s = if (cut in 1..2 && trimmed.length - cut in 2..3) trimmed.take(cut) + trimmed.drop(cut + 1).padStart(2, '0') else trimmed
        if (s.length !in 1..4 || !s.all { it in '0'..'9' }) return null
        val h = (if (s.length <= 2) s else s.dropLast(2)).toInt()
        val m = if (s.length <= 2) 0 else s.takeLast(2).toInt()
        return if (h <= 23 && m <= 59) LocalTime.of(h, m) else null
    }

    private fun dayOf(ms: Long, zone: ZoneId): LocalDate = WallClock.parts(Instant.ofEpochMilli(ms), zone).toLocalDate()

    /** `taskMoments` in milliseconds, as the JavaScript counts. */
    private fun moments(task: CalendarTask, fromMs: Long, toMs: Long, zone: ZoneId): List<Long> {
        if (task.done || task.deleted) return emptyList()
        // A moment nobody can count with (the JavaScript's `NaN`) is on no day.
        val at = try { task.remindAt?.toEpochMilli() } catch (_: ArithmeticException) { null } ?: return emptyList()
        val current = if (at in fromMs until toMs) listOf(at) else emptyList()
        val repeat = task.repeat ?: return current
        // As the JavaScript (`try { … } catch { return current }`): whatever is wrong with a rhythm (a rule that is
        // not known, one without a next time, a start nobody can count with), the task stands at the one time it has.
        return try {
            val freq = RepeatRule.parse(repeat.rule).freq
            val start = repeat.start ?: return current
            val from = maxOf(fromMs, maxOf(at, repeat.at?.toEpochMilli() ?: at) + 1)
            if (freq.isSubDay) {
                current + firstPerDay(repeat.rule, start, from, toMs, current, zone)
            } else {
                current + Repeat.occurrencesBetween(repeat.rule, start, Instant.ofEpochMilli(from), Instant.ofEpochMilli(toMs), repeat.zone ?: zone).map { it.toEpochMilli() }
            }
        } catch (_: RuntimeException) {
            current
        }
    }

    /** A rhythm per hour or minute: only the first time of every day in [zone]; a day [taken] has a time on already is skipped. */
    private fun firstPerDay(rule: String, start: Instant, fromMs: Long, toMs: Long, taken: List<Long>, zone: ZoneId): List<Long> {
        val out = mutableListOf<Long>()
        val seen = taken.mapTo(HashSet()) { dayOf(it, zone) }
        var after = fromMs - 1
        repeat(MAX_DAYS) {
            val ms = Repeat.nextOccurrence(rule, start, Instant.ofEpochMilli(after), zone)?.toEpochMilli() ?: return out
            if (ms >= toMs) return out
            val day = dayOf(ms, zone)
            if (seen.add(day)) out += ms
            after = WallClock.startOfDay(day.plusDays(1), zone).toEpochMilli() - 1 // on to the next day
        }
        return out
    }

    private fun <T : CalendarTask> byDay(tasks: List<T>, fromMs: Long, toMs: Long, zone: ZoneId): MutableMap<LocalDate, MutableList<TaskMoment<T>>> {
        val map = LinkedHashMap<LocalDate, MutableList<TaskMoment<T>>>()
        for (task in tasks) {
            for (ms in moments(task, fromMs, toMs, zone)) map.getOrPut(dayOf(ms, zone)) { mutableListOf() }.add(TaskMoment(task, Instant.ofEpochMilli(ms)))
        }
        for (list in map.values) list.sortWith { a, b -> a.at.compareTo(b.at).takeIf { it != 0 } ?: Collation.compare(a.task.title, b.task.title) }
        return map
    }

    /** How many days a rhythm per hour or minute is followed at most. */
    private const val MAX_DAYS = 400
}
