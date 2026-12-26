package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** The Kotlin side of [TaskCalendar]: dates and times as types, zone and week start as arguments. The sums are in TaskCalendarGoldenTest. */
class TaskCalendarTest {
    private data class Task(
        override val title: String,
        override val remindAt: Instant?,
        override val done: Boolean = false,
        override val deleted: Boolean = false,
        override val condWait: Boolean = false,
        override val repeat: TaskRepeat? = null,
    ) : CalendarTask

    private val ams = ZoneId.of("Europe/Amsterdam")
    private fun at(text: String) = Instant.parse(text)

    @Test fun `a day is the day in the zone that is given`() {
        assertEquals("2026-10-20", TaskCalendar.dayKey(at("2026-10-19T23:30:00Z"), ams))
        assertEquals("2026-10-19", TaskCalendar.dayKey(at("2026-10-19T23:30:00Z"), ZoneId.of("UTC")))
        assertEquals("999-01-05", TaskCalendar.key(LocalDate.of(999, 1, 5)))
    }

    @Test fun `the month grid has whole weeks from the start of the week`() {
        val october = TaskCalendar.monthGrid(YearMonth.of(2026, 10), WeekStart.MON)
        assertEquals(5, october.size)
        assertEquals(GridDay(LocalDate.of(2026, 9, 28), inMonth = false), october[0][0])
        assertEquals(GridDay(LocalDate.of(2026, 11, 1), inMonth = false), october[4][6])
        assertEquals(GridDay(LocalDate.of(2026, 10, 1), inMonth = true), october[0][3])
        val sunday = TaskCalendar.monthGrid(YearMonth.of(2026, 10), WeekStart.SUN)
        assertEquals(LocalDate.of(2026, 9, 27), sunday[0][0].day)
        assertEquals(listOf(DayOfWeek.SUNDAY), sunday.map { it[0].day.dayOfWeek }.distinct())
        assertEquals(4, TaskCalendar.monthGrid(YearMonth.of(2027, 2), WeekStart.MON).size)
    }

    @Test fun `the quick days and the start of an empty picker`() {
        val wednesday = LocalDate.of(2026, 10, 21)
        assertEquals(QuickDays(wednesday, LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 26)), TaskCalendar.quickDays(wednesday, WeekStart.MON))
        assertEquals(LocalDate.of(2026, 10, 25), TaskCalendar.quickDays(wednesday, WeekStart.SUN).nextWeek)
        assertEquals(LocalDateTime.of(2026, 10, 21, 15, 0), TaskCalendar.pickerDefault(LocalDateTime.of(2026, 10, 21, 14, 37), LocalTime.of(9, 0)))
        assertEquals(LocalDateTime.of(2027, 1, 1, 8, 30), TaskCalendar.pickerDefault(LocalDateTime.of(2026, 12, 31, 23, 5), LocalTime.of(8, 30)))
    }

    @Test fun `a typed time`() {
        assertEquals(LocalTime.of(7, 15), TaskCalendar.parseTime("7.15"))
        assertEquals(LocalTime.of(19, 15), TaskCalendar.parseTime(" 1915 "))
        assertNull(TaskCalendar.parseTime("2400"))
        assertNull(TaskCalendar.parseTime(null))
    }

    /** test/calendar.test.ts (Q-96). */
    @Test fun `with a sign between them they are hours and minutes, also with one digit`() {
        val times = mapOf("1:5" to "01:05", "1.05" to "01:05", "10:5" to "10:05", "9 30" to "09:30", "12:60" to null, "25:1" to null, "7:5:1" to null, "7:" to null, ":7" to null)
        for ((text, time) in times) assertEquals(text, time?.let(LocalTime::parse), TaskCalendar.parseTime(text))
    }

    @Test fun `the agenda gives the tasks themselves back, per day`() {
        val old = Task("oud", at("2026-10-10T08:00:00Z"))
        val now = Task("nu", at("2026-10-19T12:00:00Z"))
        val waits = Task("wacht", at("2026-10-12T08:00:00Z"), condWait = true)
        val weekly = Task("elke week", at("2026-10-22T08:00:00Z"), repeat = TaskRepeat("FREQ=WEEKLY", at("2026-10-01T08:00:00Z"), at("2026-10-22T08:00:00Z")))
        val got = TaskCalendar.agenda(listOf(weekly, now, old, waits, Task("af", at("2026-10-19T12:00:00Z"), done = true)), at("2026-10-19T10:00:00Z"), 14, ams)
        assertSame(old, got.overdue.single().task)
        assertEquals(listOf(LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 29)), got.days.map { it.day })
        assertEquals(listOf(waits, now), got.days[0].items.map { it.task })
        assertEquals(at("2026-10-18T22:00:00Z"), got.days[0].at) // not before the day started
        assertEquals(at("2026-10-29T09:00:00Z"), got.days[2].items.single().at) // winter time: an hour later in UTC
    }

    @Test fun `moments are counted in whole milliseconds`() {
        val task = Task("t", at("2026-10-19T12:00:00.123456789Z"))
        assertEquals(listOf(at("2026-10-19T12:00:00.123Z")), TaskCalendar.taskMoments(task, at("2026-10-19T00:00:00Z"), at("2026-10-20T00:00:00Z"), ams))
        assertEquals(at("2026-10-19T12:00:00.123Z"), TaskCalendar.agenda(listOf(task), at("2026-10-20T12:00:00Z"), 1, ams).overdue.single().at)
    }

    /**
     * `taskMoments` in the JavaScript wraps everything in `try { … } catch { return current }`: whatever is wrong with a
     * rhythm, the task stands at the one time it has, and the calendar goes on.
     */
    @Test fun `a rhythm or a moment nobody can count with never stops the calendar`() {
        val from = at("2030-01-01T00:00:00Z")
        val to = at("2030-02-01T00:00:00Z")
        val own = at("2030-01-09T08:00:00Z")
        val odd = listOf(
            Task("no rule", own, repeat = TaskRepeat("", own, own)),
            Task("not a rule", own, repeat = TaskRepeat("EVERY=NOW;AND=THEN", own, own)),
            Task("a start beyond counting", own, repeat = TaskRepeat("FREQ=DAILY", Instant.MAX, own)),
            Task("a start before counting", own, repeat = TaskRepeat("FREQ=WEEKLY;BYDAY=MO", Instant.MIN, own)),
            Task("a rhythm beyond counting", own, repeat = TaskRepeat("FREQ=HOURLY", own, Instant.MAX)),
            Task("an interval of nothing", own, repeat = TaskRepeat("FREQ=DAILY;INTERVAL=0", own, own)),
            Task("a huge interval", own, repeat = TaskRepeat("FREQ=YEARLY;INTERVAL=999999999", own, own)),
            Task("the 31st of February", own, repeat = TaskRepeat("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=31", own, own)),
            Task("a moment beyond counting", Instant.MAX),
            Task("a moment before counting", Instant.MIN, repeat = TaskRepeat("FREQ=DAILY", own, own)),
        )
        val byDay = TaskCalendar.tasksByDay(odd, from, to, ams)
        // Each task that has a moment in the month stands at least at that moment; the two without one are on no day.
        val onOwnDay = byDay.getValue(LocalDate.of(2030, 1, 9)).filter { it.at == own }.map { it.task.title }.toSet()
        assertEquals(odd.take(8).map { it.title }.toSet(), onOwnDay)
        assertEquals(emptyList<String>(), byDay.values.flatten().map { it.task.title }.filter { it.startsWith("a moment") })
        // And the agenda of today, with what is overdue, goes on as well.
        val agenda = TaskCalendar.agenda(odd.take(8), at("2030-01-09T09:00:00Z"), 7, ams)
        assertEquals(8, agenda.overdue.size + agenda.days.sumOf { d -> d.items.count { it.at == own } })
    }

    /** test/calendar.test.ts, Q-100: 28 March 2027 has no midnight on the Azores. */
    @Test fun `a task of every hour stands on every day, also after a day without midnight`() {
        val azores = ZoneId.of("Atlantic/Azores")
        val hourly = Task("u", at("2027-03-26T12:00:00Z"), repeat = TaskRepeat("FREQ=HOURLY", at("2027-03-26T12:00:00Z"), at("2027-03-26T12:00:00Z")))
        val moments = TaskCalendar.taskMoments(hourly, WallClock.startOfDay(LocalDate.of(2027, 3, 26), azores), WallClock.startOfDay(LocalDate.of(2027, 3, 31), azores), azores)
        assertEquals(listOf("2027-03-26", "2027-03-27", "2027-03-28", "2027-03-29", "2027-03-30"), moments.map { TaskCalendar.dayKey(it, azores) })
    }
}
