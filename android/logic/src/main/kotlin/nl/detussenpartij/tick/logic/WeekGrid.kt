package nl.detussenpartij.tick.logic

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The sums of the week grid, in which a reminder is picked between your appointments: ports of `gridDays`,
 * `daySlots`, `dayEvents`, `allDayTitles`, `tipSet` and `openHour` (public/agendagrid.js) and of `busyAt` and
 * `calendarSlots` (public/planner.js). Which days, which half hours, which appointment stands where and which half
 * hours are suggested. Everything in Tick's time zone. An appointment blocks nothing: every half hour that is still
 * to come can be picked, the grid only shows what is there.
 *
 * Two things differ from the JavaScript, both only on the day the clock changes:
 *
 * - The moment of a half hour is the one a browser would take for that time ([WallClock.pickedToInstant]): of an hour
 *   that comes twice the first. The web app draws the grid with the second and then sets the first.
 * - An appointment and the line of now stand at their time on the clock. The web app counts the hours that passed
 *   since midnight, and is an hour off for the rest of that day.
 */
object WeekGrid {
    /** Half hours in a day: the whole day, 00:00 to 24:00. */
    const val SLOTS = 48

    /** So many days at once, and so many more with "More days". */
    const val PAGE_DAYS = 14

    /** So far the grid looks ahead at most: as far as the server keeps appointments. */
    const val MAX_DAYS = 42

    /** Without a reminder the grid opens here, or an hour before now when that is later. */
    const val OPEN_HOUR = 6

    /** A half hour. */
    const val BLOCK_MS = 30 * 60_000L

    /** Suggestions: no office hours, but no night either. */
    private const val TIPS_FROM = 8 * 60
    private const val TIPS_TO = 22 * 60
    private const val EVENING = 18 * 60
    private const val TIPS_LEAD_MS = 15 * 60_000L
    private const val TIPS_HORIZON_MS = 14 * 86_400_000L

    /** A day of the grid with the moments it starts and ends (ms). */
    data class Day(val date: LocalDate, val start: Long, val end: Long) {
        val weekend: Boolean get() = date.dayOfWeek >= DayOfWeek.SATURDAY
    }

    /** A task with a reminder, for the half hour it falls in. */
    data class TaskAt(val at: Long, val title: String)

    /**
     * A half hour of a day.
     *
     * @property at its moment (ms).
     * @property busy the appointment at that moment, for the eye only.
     * @property tip a suggestion: a free half hour.
     * @property task the title of a task with a reminder in this half hour.
     */
    data class Slot(val row: Int, val at: Long, val busy: Appointment?, val tip: Boolean, val task: String?) {
        /** Its time on the clock. */
        val time: LocalTime get() = timeOf(row)

        /** It has started, so it cannot be picked any more: a reminder in the past goes off at once. */
        fun past(now: Long): Boolean = at <= now
    }

    /**
     * An appointment on one day, cut off at that day. Appointments at the same time stand next to each other.
     *
     * @property top where it starts, in half hours from midnight; [len] how long it is, half a half hour at least.
     * @property lane its place next to the others, of [lanes].
     * @property part which part of the day it takes: what there is to say about its time on this day.
     */
    data class Event(val appointment: Appointment, val top: Double, val len: Double, val lane: Int, val lanes: Int, val part: DayPart)

    /** The time on the clock of a half hour of the day. */
    fun timeOf(row: Int): LocalTime = LocalTime.of(row / 2, row % 2 * 30)

    /** [count] days from today (`gridDays`). */
    fun days(now: Long, count: Int, zone: ZoneId): List<Day> {
        val today = dateOf(now, zone)
        return List(count) { i -> day(today.plusDays(i.toLong()), zone) }
    }

    fun day(date: LocalDate, zone: ZoneId): Day =
        Day(date, WallClock.startOfDay(date, zone).toEpochMilli(), WallClock.startOfDay(date.plusDays(1), zone).toEpochMilli())

    /** The day it is at [at] (ms). */
    fun dateOf(at: Long, zone: ZoneId): LocalDate = WallClock.parts(Instant.ofEpochMilli(at), zone).toLocalDate()

    /**
     * How many days the grid starts with: a page, or as many pages as it takes to have [picked] in it (at most
     * [MAX_DAYS]).
     */
    fun countFor(picked: Long?, now: Long, zone: ZoneId): Int {
        var count = PAGE_DAYS
        if (picked == null) return count
        val today = dateOf(now, zone)
        while (count < MAX_DAYS && picked >= WallClock.startOfDay(today.plusDays(count.toLong()), zone).toEpochMilli()) count += PAGE_DAYS
        return count
    }

    /**
     * The half hours of a day (`daySlots`). On the day of a clock change the rows follow the clock on the wall.
     *
     * @param tasks with their moments, in the order of the app; the first of a half hour is shown.
     */
    fun slots(day: Day, busy: List<Appointment>?, tasks: List<TaskAt>, tips: Set<Long>, zone: ZoneId): List<Slot> {
        // Only what touches this day: forty-two days times forty-eight half hours is a lot of looking otherwise.
        val near = busy.orEmpty().filter { !it.allDay && !it.free && it.start.toEpochMilli() < day.end + BLOCK_MS && it.end.toEpochMilli() > day.start - BLOCK_MS }
        val mine = tasks.filter { it.at >= day.start - BLOCK_MS && it.at < day.end + BLOCK_MS }
        return List(SLOTS) { row ->
            val at = slotAt(day.date, row, zone)
            Slot(row, at, busyAt(at, near), at in tips, mine.firstOrNull { it.at >= at && it.at < at + BLOCK_MS }?.title)
        }
    }

    /** The moment of a half hour (ms). */
    fun slotAt(date: LocalDate, row: Int, zone: ZoneId): Long =
        WallClock.pickedToInstant(LocalDateTime.of(date, timeOf(row)), zone).toEpochMilli()

    /** The appointment (no whole day, and one that counts) that touches the [len] ms from [at], or null (`busyAt`). */
    fun busyAt(at: Long, busy: List<Appointment>?, len: Long = BLOCK_MS): Appointment? =
        busy?.firstOrNull { !it.allDay && !it.free && it.start.toEpochMilli() < at + len && it.end.toEpochMilli() > at }

    /**
     * The appointments with a time on this day and their place in it (`dayEvents`). One of an informational calendar
     * is there too, at its time; it does not count as busy.
     */
    fun events(day: Day, busy: List<Appointment>?, zone: ZoneId): List<Event> {
        class Cut(val ev: Appointment, val from: Long, val to: Long)

        val cuts = busy.orEmpty()
            .filter { !it.allDay && (!it.free || it.info) && it.start.toEpochMilli() < day.end && it.end.toEpochMilli() > day.start }
            .map { Cut(it, maxOf(it.start.toEpochMilli(), day.start), minOf(it.end.toEpochMilli(), day.end)) }
            .sortedWith(compareBy<Cut> { it.from }.thenByDescending { it.to })
        val out = ArrayList<Event>(cuts.size)
        // Groups that hang together; within a group every appointment gets the first lane that is free.
        var from = 0
        var groupEnd = Long.MIN_VALUE
        val lanes = ArrayList<Long>()
        fun flush() {
            for (i in from until out.size) out[i] = out[i].copy(lanes = lanes.size)
            from = out.size
            lanes.clear()
        }
        for (c in cuts) {
            if (c.from >= groupEnd) {
                flush()
                groupEnd = Long.MIN_VALUE
            }
            var lane = lanes.indexOfFirst { it <= c.from }
            if (lane < 0) {
                lane = lanes.size
                lanes += c.to
            } else {
                lanes[lane] = c.to
            }
            val top = rowOf(c.from, day, zone)
            val len = maxOf(rowOf(c.to, day, zone) - top, 0.5)
            out += Event(c.ev, top, len, lane, 1, Appointments.part(c.ev.start.toEpochMilli(), c.ev.end.toEpochMilli(), day.start, day.end))
            groupEnd = maxOf(groupEnd, c.to)
        }
        flush()
        return out
    }

    /** Where a moment stands on a day, in half hours from midnight: by the clock on the wall. */
    fun rowOf(at: Long, day: Day, zone: ZoneId): Double = when {
        at <= day.start -> 0.0
        at >= day.end -> SLOTS.toDouble()
        else -> {
            val time = WallClock.parts(Instant.ofEpochMilli(at), zone).toLocalTime()
            time.toNanoOfDay() / 1_000_000.0 / BLOCK_MS
        }
    }

    /**
     * What stands above a day (`allDayTitles`): appointments of a whole day, and those that do not count as busy (they
     * block nothing). One of an informational calendar stands at its time, so here only when it takes the whole day.
     */
    fun above(day: Day, busy: List<Appointment>?): List<Appointment> =
        busy.orEmpty().filter { (it.allDay || (it.free && !it.info)) && it.start.toEpochMilli() < day.end && it.end.toEpochMilli() > day.start }

    /**
     * The half hours that are suggested (`tipSet`, `calendarSlots`): the first free one, the first on a weekday
     * evening and the first in the weekend, between 08:00 and 22:00, the coming two weeks. Without a linked calendar
     * ([busy] is null) none.
     */
    fun tips(busy: List<Appointment>?, now: Long, zone: ZoneId): Set<Long> {
        if (busy == null) return emptySet()
        val timed = busy.filter { !it.allDay && !it.free }.sortedBy { it.start }
        val out = LinkedHashSet<Long>()
        var soon = false
        var evening = false
        var weekend = false
        var j = 0
        var at = -Math.floorDiv(-(now + TIPS_LEAD_MS), BLOCK_MS) * BLOCK_MS // rounded up
        while (at < now + TIPS_HORIZON_MS && !(soon && evening && weekend)) {
            val p = WallClock.parts(Instant.ofEpochMilli(at), zone)
            val min = p.hour * 60 + p.minute
            if (min >= TIPS_FROM && min + 30 <= TIPS_TO) {
                while (j < timed.size && timed[j].end.toEpochMilli() <= at) j++
                var free = true
                var k = j
                while (k < timed.size && timed[k].start.toEpochMilli() < at + BLOCK_MS) {
                    if (timed[k].end.toEpochMilli() > at) {
                        free = false
                        break
                    }
                    k++
                }
                if (free) {
                    val offDay = p.dayOfWeek >= DayOfWeek.SATURDAY
                    when {
                        !soon -> { soon = true; out += at }
                        !evening && min >= EVENING && !offDay -> { evening = true; out += at }
                        !weekend && offDay -> { weekend = true; out += at }
                    }
                }
            }
            at += BLOCK_MS
        }
        return out
    }

    /**
     * The hour the grid opens at (`openHour`): an hour before the reminder; without one an hour before now, but not
     * before 06:00 (except at night: then the hour it is).
     */
    fun openHour(picked: Long?, now: Long, zone: ZoneId): Int {
        if (picked != null) return maxOf(WallClock.parts(Instant.ofEpochMilli(picked), zone).hour - 1, 0)
        val h = WallClock.parts(Instant.ofEpochMilli(now), zone).hour
        return if (h < OPEN_HOUR) h else maxOf(h - 1, OPEN_HOUR)
    }
}
