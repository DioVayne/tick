package nl.detussenpartij.tick.feature

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.calendar.CalendarLoad
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.tasklist.RowContext
import nl.detussenpartij.tick.core.tasklist.TaskRows
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.core.tasklist.Ticks
import nl.detussenpartij.tick.feature.calendar.CalendarModel
import nl.detussenpartij.tick.feature.calendar.CalendarRules
import nl.detussenpartij.tick.feature.calendar.CalendarText
import nl.detussenpartij.tick.feature.calendar.DayItem
import nl.detussenpartij.tick.feature.calendar.Mark
import nl.detussenpartij.tick.feature.calendar.Words
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.DayPart
import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * What the Calendar shows, without a screen ([CalendarRules]): the month of public/calendarview.js (`monthView`, with
 * `MAX_CHIPS` items a day) and the agenda of one day (`agendaView`, `busyItem`, `openBusy`). The sums under it are
 * tested where they live: `TaskCalendar` after test/calendar.test.ts and `Appointments` after
 * test/kalender-afspraken.test.ts and test/agenda-bron.test.ts, in `:logic`.
 */
class CalendarLogicTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val times = TaskTimes(zone, "en")

    /** Wednesday 9 January 2030, 11:15 in Amsterdam. */
    private val now = Instant.parse("2030-01-09T10:15:00Z")
    private val today = LocalDate.of(2030, 1, 9)
    private var position = 0

    private fun task(id: String, at: String? = null, vararg more: Pair<String, JsonElement>): Task = Task.fromJson(buildJsonObject {
        put("id", id)
        put("title", id)
        put("list", "Home")
        put("position", ++position)
        if (at != null) put("remind_at", at)
        for ((k, v) in more) put(k, v)
    })!!

    private fun daily(at: String) = "repeat" to buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2030-01-01T07:00:00.000Z"); put("at", at) }

    private val open = listOf(
        task("meeting", "2030-01-09T13:00:00.000Z"),
        task("bill", "2030-01-07T08:00:00.000Z", "notified" to JsonPrimitive(true)),
        task("vitamins", "2030-01-09T07:00:00.000Z", daily("2030-01-09T07:00:00.000Z")),
        task("passport", "2030-01-15T09:00:00.000Z"),
        task("someday"),
        task("agenda", "2030-01-09T13:00:00.000Z", "parent_id" to JsonPrimitive("meeting")),
    )

    private val calendar = Calendars.state(
        TickJson.parseToJsonElement(
            """{"feeds":[{"id":"work","name":"Work","color":null,"info":false},{"id":"days","name":"","color":"#C08A00","info":true}],"events":[
            {"feed":"work","title":"Working from home","start":"2030-01-08T23:00:00.000Z","end":"2030-01-09T23:00:00.000Z","allDay":true,"free":false},
            {"feed":"work","title":"Project review","start":"2030-01-09T13:00:00.000Z","end":"2030-01-09T14:00:00.000Z","allDay":false,"free":false},
            {"feed":"work","title":"","start":"2030-01-09T15:00:00.000Z","end":"2030-01-09T16:00:00.000Z","allDay":false,"free":false},
            {"feed":"days","title":"Market day","start":"2030-01-09T09:00:00.000Z","end":"2030-01-09T10:00:00.000Z","allDay":false,"free":true,"info":true},
            {"feed":"work","title":"Night shift","start":"2030-01-14T21:00:00.000Z","end":"2030-01-15T05:00:00.000Z","allDay":false,"free":false}
            ],"freeTitles":["Working from home"]}""",
        ) as JsonObject,
        at = 5L,
    )

    private fun model(day: LocalDate = today, ticks: Map<String, Tick> = emptyMap(), tasks: List<Task> = open, cal: CalendarState = calendar, month: YearMonth = YearMonth.from(day)): CalendarModel {
        val list = TaskRows.list(TaskView.All, tasks, emptyList(), ticks, RowContext(times, now.toEpochMilli()))
        return CalendarRules.model(tasks, list.rows, list.tray, ticks, cal, month, day, now, zone, WeekStart.MON, times)
    }

    private fun CalendarModel.says(): List<String> = items.map {
        when (it) {
            is DayItem.TaskItem -> listOfNotNull(it.row.time, it.row.title, "later".takeIf { _ -> it.later }, "ticked".takeIf { _ -> it.row.pending }).joinToString(" ")
            is DayItem.EventItem -> listOfNotNull(it.whenSaid(), it.event.title.ifEmpty { "(busy)" }, it.source?.let { s -> "[" + s.name.ifEmpty { "#" + it.sourceNumber } + "]" }).joinToString(" ")
        }
    }

    private fun DayItem.EventItem.whenSaid(): String = when (part) {
        DayPart.ALL_DAY -> "all day"
        DayPart.FROM -> "from $time"
        DayPart.UNTIL -> "until $time"
        DayPart.BETWEEN -> time!!
    }

    // ---------- the day ----------

    /** Not "00:00–00:00" on the days in between, and not the end of another day on the first. */
    @Test fun `an appointment of several days says what is true on each of its days`() {
        val cal = calendarOf(
            listOf(
                event("work", "Conference", "2030-01-09T13:00:00.000Z", "2030-01-12T10:00:00.000Z"),
                event("home", "Until midnight", "2030-01-09T21:00:00.000Z", "2030-01-10T23:00:00.000Z"),
                event("home", "Evening", "2030-01-09T21:00:00.000Z", "2030-01-09T23:00:00.000Z"),
            ).joinToString(","),
        )
        fun day(n: Int) = model(LocalDate.of(2030, 1, n), tasks = emptyList(), cal = cal).says()
        assertEquals(setOf("from 14:00 Conference [Work]", "22:00–00:00 Evening [Home]", "from 22:00 Until midnight [Home]"), day(9).toSet())
        assertEquals(setOf("all day Conference [Work]", "all day Until midnight [Home]"), day(10).toSet())
        assertEquals(listOf("all day Conference [Work]"), day(11))
        assertEquals(listOf("until 11:00 Conference [Work]"), day(12))
        assertEquals(emptyList<String>(), day(13))
    }

    /**
     * `agendaView` for one day: tasks with a reminder (a subtask too), appointments between them, in order of time;
     * tasks at the same moment by title (`tasksByDay`).
     */
    @Test fun `a day is its tasks and its appointments in order of time, the tasks first at the same moment`() {
        val m = model()
        assertEquals(
            listOf(
                "all day Working from home [Work]", "08:00 vitamins", "10:00–11:00 Market day [#2]", "14:00 agenda", "14:00 meeting",
                "14:00–15:00 Project review [Work]", "16:00–17:00 (busy) [Work]",
            ),
            m.says(),
        )
        assertEquals("Wednesday 9 January", m.dayTitle)
        assertEquals(today, m.today)
        // Tasks without a reminder are not on a calendar.
        assertFalse(m.items.any { it is DayItem.TaskItem && it.row.id == "someday" })
        assertTrue(m.loaded && m.linked)
        assertEquals(5L, m.fetchedAt)
    }

    /** `agendaView`: "Overdue" on top when the agenda starts today; another day has none. */
    @Test fun `what is overdue stands with today only, with its own day in the row`() {
        val m = model()
        assertEquals(listOf("bill"), m.overdue.map { it.row.id })
        assertEquals(times.full(Instant.parse("2030-01-07T08:00:00Z")), m.overdue[0].row.time)
        assertTrue(m.overdue[0].row.late)
        assertEquals(emptyList<DayItem.TaskItem>(), model(today.plusDays(1)).overdue)
        // On its own day in the past the task simply stands there.
        assertEquals(listOf("09:00 bill"), model(LocalDate.of(2030, 1, 7)).says())
    }

    /** `taskMoments`: a repeating task also stands at its coming times; there it cannot be ticked. */
    @Test fun `a repeating task stands on its coming days too, as a row that does not tick`() {
        val m = model(today.plusDays(1))
        assertEquals(listOf("08:00 vitamins later"), m.says())
        val row = (m.items[0] as DayItem.TaskItem).row
        assertTrue(row.locked && row.repeat && !row.checked && !row.pending)
        // Today it is the task itself.
        val own = model().items.filterIsInstance<DayItem.TaskItem>().first { it.row.id == "vitamins" }
        assertFalse(own.later || own.row.locked)
        // Before the time it is at: nothing (earlier times are not kept).
        assertEquals(emptyList<String>(), model(today.minusDays(1)).says())
    }

    @Test fun `an appointment over midnight stands on both days, each with its own time`() {
        assertEquals(listOf("08:00 vitamins later", "from 22:00 Night shift [Work]"), model(LocalDate.of(2030, 1, 14)).says())
        assertEquals(listOf("until 06:00 Night shift [Work]", "08:00 vitamins later", "10:00 passport"), model(LocalDate.of(2030, 1, 15)).says())
    }

    /** `busyChoice` per appointment, and `feedSources`: a name and a number per calendar when there are two. */
    @Test fun `an appointment knows what a tap offers and which calendar it is from`() {
        val events = model().items.filterIsInstance<DayItem.EventItem>()
        assertEquals(listOf(BusyChoice.UNMARK, BusyChoice.FEED, BusyChoice.MARK, null), events.map { it.choice })
        assertEquals(listOf(1, 2, 1, 1), events.map { it.sourceNumber })
        assertEquals(events.size, events.map { it.key }.toSet().size)
        // One calendar: no source of its own.
        val single = Calendars.state(TickJson.parseToJsonElement("""{"feeds":[{"id":"a","name":"Work","color":null,"info":false}],"events":[
            {"feed":"a","title":"Stand-up","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T08:30:00.000Z","allDay":false,"free":false},
            {"feed":"a","title":"Stand-up","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T08:30:00.000Z","allDay":false,"free":false}],"freeTitles":[]}""") as JsonObject, 1L)
        val twice = model(cal = single).items.filterIsInstance<DayItem.EventItem>()
        assertEquals(listOf(null, null), twice.map { it.source })
        assertEquals("the same appointment twice still has two keys", 2, twice.map { it.key }.toSet().size)
    }

    // ---------- whatever the data holds ----------

    private fun calendarOf(events: String) = Calendars.state(
        TickJson.parseToJsonElement("""{"feeds":[{"id":"work","name":"Work","color":null,"info":false},{"id":"home","name":"Home","color":3,"info":false}],"events":[$events],"freeTitles":[]}""") as JsonObject,
        at = 5L,
    )

    private fun event(feed: String, title: String, start: String, end: String, allDay: Boolean = false) =
        """{"feed":"$feed","title":"$title","start":"$start","end":"$end","allDay":$allDay,"free":false}"""

    /**
     * A lazy list stops the app when two of its lines have the same key. The same appointment can be there more than
     * once (two accounts on a phone that hold the same calendar; the instances of a repeating appointment that share
     * everything but the day), and nothing says a task cannot come twice.
     */
    @Test fun `no two lines of a day share a key, whatever the data holds`() {
        val same = event("work", "Stand-up", "2030-01-09T08:00:00.000Z", "2030-01-09T08:15:00.000Z")
        val cal = calendarOf(
            listOf(
                same, same, same,
                event("home", "Stand-up", "2030-01-09T08:00:00.000Z", "2030-01-09T08:15:00.000Z"),
                event("work", "", "2030-01-09T08:00:00.000Z", "2030-01-09T08:15:00.000Z"),
                event("work", "", "2030-01-09T08:00:00.000Z", "2030-01-09T08:15:00.000Z"),
                event("work", "A|title#2 with marks", "2030-01-09T08:00:00.000Z", "2030-01-09T08:15:00.000Z"),
                event("work", "Trip", "2030-01-07T23:00:00.000Z", "2030-01-12T23:00:00.000Z", allDay = true),
                event("work", "Trip", "2030-01-07T23:00:00.000Z", "2030-01-12T23:00:00.000Z", allDay = true),
                event("work", "No length", "2030-01-09T09:00:00.000Z", "2030-01-09T09:00:00.000Z"),
                event("work", "Ends before it starts", "2030-01-09T12:00:00.000Z", "2030-01-09T11:00:00.000Z"),
            ).joinToString(","),
        )
        for (day in listOf(today.minusDays(2), today.minusDays(1), today, today.plusDays(1), today.plusDays(3), today.plusDays(4))) {
            val m = model(day, cal = cal)
            val keys = m.overdue.map { "late:" + it.key } + m.items.map { it.key }
            assertEquals("$day: $keys", keys.size, keys.toSet().size)
        }
        // All three of the same stand there, and the trip on each of its days.
        val m = model(cal = cal)
        assertEquals(4, m.says().count { it.startsWith("09:00–09:15 Stand-up") })
        assertEquals(2, m.says().count { it.startsWith("all day Trip") })
        assertEquals(2, model(today.plusDays(3), cal = cal).says().count { it.startsWith("all day Trip") })
        assertEquals(0, model(today.plusDays(4), cal = cal).says().count { it.startsWith("all day Trip") })
        assertEquals(11, m.cells.getValue(today).events)
    }

    @Test fun `lines that would share a key get a number, and a list without doubles is left as it is`() {
        val m = model()
        assertTrue(CalendarRules.unique(m.items) === m.items)
        val task = m.items.first { it is DayItem.TaskItem }
        val event = m.items.first { it is DayItem.EventItem }
        val doubled = CalendarRules.unique(listOf(task, event, task, task, event))
        assertEquals(listOf(task.key, event.key, task.key + "#2", task.key + "#3", event.key + "#2"), doubled.map { it.key })
        // The lines themselves are what they were.
        assertEquals(listOf(task, event, task, task, event).map { it.at }, doubled.map { it.at })
        assertTrue(doubled[2] is DayItem.TaskItem && (doubled[2] as DayItem.TaskItem).row == (task as DayItem.TaskItem).row)
        // A key that looks like a numbered one is not taken twice either.
        val e = event as DayItem.EventItem
        val tricky = CalendarRules.unique(listOf(e, e.copy(key = e.key + "#2"), e))
        assertEquals(3, tricky.map { it.key }.toSet().size)
    }

    /** In Amsterdam 31 March 2030 has 23 hours and 27 October 2030 has 25. */
    @Test fun `a day of 23 or 25 hours is a day like any other`() {
        val tasks = open + listOf(
            // 02:30 in winter time: on 31 March that time is not on the clock.
            task("night", "2030-01-09T01:30:00.000Z", "repeat" to buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2030-01-01T01:30:00.000Z"); put("at", "2030-01-09T01:30:00.000Z") }),
            task("hourly", "2030-01-09T06:00:00.000Z", "repeat" to buildJsonObject { put("rule", "FREQ=HOURLY"); put("start", "2030-01-01T06:00:00.000Z"); put("at", "2030-01-09T06:00:00.000Z") }),
        )
        val cal = calendarOf(
            listOf(
                event("work", "Whole short day", "2030-03-30T23:00:00.000Z", "2030-03-31T22:00:00.000Z", allDay = true),
                event("work", "Over the gap", "2030-03-31T00:30:00.000Z", "2030-03-31T01:30:00.000Z"),
                event("work", "Whole long day", "2030-10-26T22:00:00.000Z", "2030-10-27T23:00:00.000Z", allDay = true),
                event("work", "Twice on the clock", "2030-10-27T00:30:00.000Z", "2030-10-27T01:30:00.000Z"),
                event("home", "A week over the change", "2030-03-27T23:00:00.000Z", "2030-04-03T22:00:00.000Z", allDay = true),
            ).joinToString(","),
        )
        for (day in listOf(LocalDate.of(2030, 3, 30), LocalDate.of(2030, 3, 31), LocalDate.of(2030, 4, 1), LocalDate.of(2030, 10, 26), LocalDate.of(2030, 10, 27), LocalDate.of(2030, 10, 28))) {
            val m = model(day, tasks = tasks, cal = cal)
            assertEquals("$day", 1, m.items.count { it is DayItem.TaskItem && it.row.id == "night" })
            assertEquals("$day", 1, m.items.count { it is DayItem.TaskItem && it.row.id == "hourly" })
            assertEquals("$day", m.items.size, m.items.map { it.key }.toSet().size)
            assertEquals("$day", day, m.day)
        }
        val short = model(LocalDate.of(2030, 3, 31), tasks = tasks, cal = cal)
        assertEquals(setOf("all day Whole short day [Work]", "all day A week over the change [Home]", "01:30–03:30 Over the gap [Work]"), short.says().filter { "[" in it }.toSet())
        val long = model(LocalDate.of(2030, 10, 27), tasks = tasks, cal = cal)
        assertEquals(listOf("all day Whole long day [Work]", "02:30–02:30 Twice on the clock [Work]"), long.says().filter { "[" in it })
        // The whole-day appointments stand on their own day only, and the week on each of its seven days, once.
        assertEquals(0, model(LocalDate.of(2030, 3, 30), tasks = tasks, cal = cal).says().count { "Whole short day" in it })
        assertEquals(0, model(LocalDate.of(2030, 4, 1), tasks = tasks, cal = cal).says().count { "Whole short day" in it })
        assertEquals(0, model(LocalDate.of(2030, 10, 28), tasks = tasks, cal = cal).says().count { "Whole long day" in it })
        val march = model(LocalDate.of(2030, 3, 31), tasks = tasks, cal = cal).cells
        assertEquals((28..31).map { LocalDate.of(2030, 3, it) } + (1..3).map { LocalDate.of(2030, 4, it) }, march.filter { it.value.events > 0 }.keys.sorted())
        assertEquals(3, march.getValue(LocalDate.of(2030, 3, 31)).events)
        // The grid of a month with a change of the clock has its 42 days in a row.
        for (month in listOf(YearMonth.of(2030, 3), YearMonth.of(2030, 10))) {
            val days = CalendarRules.weeks(month, WeekStart.MON).flatten().map { it.day }
            assertEquals(42, days.size)
            assertEquals(days, (0 until 42).map { days.first().plusDays(it.toLong()) })
        }
    }

    @Test fun `without linked calendars the tasks are all there is`() {
        val none = model(cal = CalendarState.NONE)
        assertEquals(listOf("08:00 vitamins", "14:00 agenda", "14:00 meeting"), none.says())
        assertFalse(none.loaded || none.linked)
        assertNull(none.fetchedAt)
        // The server answered, nobody linked a calendar: loaded, not linked (the tip can show).
        val empty = model(cal = Calendars.state(TickJson.parseToJsonElement("""{"feeds":[],"events":[],"freeTitles":[]}""") as JsonObject, 1L))
        assertTrue(empty.loaded && !empty.linked)
    }

    // ---------- ticking ----------

    /** As in every list (`Ticks.apply`): a plain task is gone at once and stands in the tray with Undo. */
    @Test fun `a ticked task leaves the day at once and waits in the tray`() {
        val meeting = open.first { it.id == "meeting" }
        val ticks = mapOf("meeting" to Tick(meeting, open.filter { it.parentId == "meeting" }, now.toEpochMilli(), Ticks.kindOf(meeting)))
        val m = model(ticks = ticks)
        assertFalse(m.items.any { it is DayItem.TaskItem && (it.row.id == "meeting" || it.row.id == "agenda") })
        assertEquals(listOf("meeting"), m.tray.map { it.id })
        assertEquals("its stripe is gone too", 1, m.cells.getValue(today).tasks)
    }

    @Test fun `a ticked repeating task stays where it was ticked with Undo, and is open at its next time`() {
        val before = open.first { it.id == "vitamins" }
        // What the phone has after the tick: the task moved on to tomorrow.
        val after = open.map { if (it.id == "vitamins") task("vitamins", "2030-01-10T07:00:00.000Z", daily("2030-01-10T07:00:00.000Z")) else it }
        val ticks = mapOf("vitamins" to Tick(before, emptyList(), now.toEpochMilli(), Ticks.kindOf(before)))
        val day = model(ticks = ticks, tasks = after)
        assertEquals("08:00 vitamins ticked", day.says().first { "vitamins" in it })
        assertEquals(1, day.items.count { it is DayItem.TaskItem && it.row.id == "vitamins" })
        val next = model(today.plusDays(1), ticks = ticks, tasks = after).items.filterIsInstance<DayItem.TaskItem>().single()
        assertFalse(next.row.pending || next.row.checked || next.later)
        // An overdue one that was ticked stays under Overdue until Undo is gone.
        val late = task("pills", "2030-01-06T07:00:00.000Z", daily("2030-01-06T07:00:00.000Z"))
        val moved = task("pills", "2030-01-09T07:00:00.000Z", daily("2030-01-09T07:00:00.000Z"))
        val m = model(ticks = mapOf("pills" to Tick(late, emptyList(), now.toEpochMilli(), Ticks.kindOf(late))), tasks = listOf(moved))
        assertEquals(listOf("pills"), m.overdue.map { it.row.id })
        assertTrue(m.overdue[0].row.pending)
        assertEquals(times.full(Instant.parse("2030-01-06T07:00:00Z")), m.overdue[0].row.time)
        assertEquals("and open again at its time of today", listOf("08:00 pills"), m.says().filter { "pills" in it })
    }

    // ---------- the month ----------

    /** `monthView`: tasks and appointments of a day together in order of time, `MAX_CHIPS` shown, the rest counted. */
    @Test fun `a day of the month shows its first three as stripes and counts the rest`() {
        val cell = model().cells.getValue(today)
        assertEquals(3, cell.tasks)
        assertEquals(4, cell.events)
        assertEquals(CalendarRules.MAX_MARKS, cell.marks.size)
        assertEquals(4, cell.more)
        val work = CalendarSource("work", "Work", 0)
        // The whole day first (it starts at midnight), then the task of 08:00, then the informational appointment.
        assertEquals(listOf(true, false, true), cell.marks.map { it.event })
        assertEquals(work, cell.marks[0].source)
        assertTrue("does not count as busy: drawn lighter", cell.marks[0].quiet && cell.marks[2].quiet)
        assertEquals(Mark(event = false), cell.marks[1])
        // A day with one task.
        assertEquals(listOf(Mark(false)), model().cells.getValue(LocalDate.of(2030, 1, 7)).marks)
        assertNull("nothing on it: not in the map", model(tasks = emptyList(), cal = CalendarState.NONE).cells[today])
    }

    /** `monthGrid`, and what the phone adds: every month six weeks high, so the agenda under it does not jump. */
    @Test fun `a month is always six whole weeks, the last ones into the next month`() {
        val january = CalendarRules.weeks(YearMonth.of(2030, 1), WeekStart.MON)
        assertEquals(6, january.size)
        assertEquals(LocalDate.of(2029, 12, 31), january.first().first().day)
        assertEquals(LocalDate.of(2030, 2, 10), january.last().last().day)
        assertEquals(31, january.flatten().count { it.inMonth })
        // February 2027 is four weeks exactly (it starts on a Monday): two more from March.
        val february = CalendarRules.weeks(YearMonth.of(2027, 2), WeekStart.MON)
        assertEquals(listOf(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 3, 14)), listOf(february.first().first().day, february.last().last().day))
        assertEquals(28, february.flatten().count { it.inMonth })
        assertEquals(LocalDate.of(2029, 12, 30), CalendarRules.weeks(YearMonth.of(2030, 1), WeekStart.SUN).first().first().day)
    }

    @Test fun `the marks are there for the months next to the one on the screen too`() {
        val (from, to) = CalendarRules.window(YearMonth.of(2030, 1), WeekStart.MON)
        // December 2029 starts in the week of Monday 26 November; the six weeks of February 2030 end on Sunday 10 March.
        assertEquals(LocalDate.of(2029, 11, 26), from)
        assertEquals(LocalDate.of(2030, 3, 11), to)
        assertEquals(LocalDate.of(2029, 11, 25), CalendarRules.window(YearMonth.of(2030, 1), WeekStart.SUN).first)
        val cells = model().cells
        assertEquals("the daily task on every coming day of the window", 1, cells.getValue(LocalDate.of(2030, 3, 10)).tasks)
        assertNull(cells[LocalDate.of(2030, 3, 11)])
        assertNull("not before the time it is at", cells[LocalDate.of(2030, 1, 8)])
    }

    // ---------- words and colours ----------

    /** `openBusy`: the explanation and the one button that changes something. */
    @Test fun `the window of an appointment explains, and offers a change only where there is one`() {
        assertEquals(R.string.cal_mark_text, CalendarText.explain(BusyChoice.MARK))
        assertEquals(R.string.cal_unmark_text, CalendarText.explain(BusyChoice.UNMARK))
        assertEquals(R.string.cal_info_text, CalendarText.explain(BusyChoice.INFO))
        assertEquals(R.string.cal_feed_text, CalendarText.explain(BusyChoice.FEED))
        assertEquals(R.string.cal_mark_free, CalendarText.button(BusyChoice.MARK))
        assertEquals(R.string.cal_unmark_free, CalendarText.button(BusyChoice.UNMARK))
        assertNull(CalendarText.button(BusyChoice.INFO))
        assertNull(CalendarText.button(BusyChoice.FEED))
    }

    /** `setFreeTitle` and its toasts (cal.marked_free, cal.marked_busy, set.online_only). */
    @Test fun `what the app says after doesn't count as busy`() {
        assertEquals(Words(R.string.cal_marked_free, listOf("Gym")), CalendarText.marked(Online.Ok(), "Gym", free = true))
        assertEquals(Words(R.string.cal_marked_busy, listOf("Gym")), CalendarText.marked(Online.Ok(), "Gym", free = false))
        assertEquals(Words(R.string.set_online_only), CalendarText.marked(Online.Offline, "Gym", true))
        // The server of today takes this from the web app only.
        assertEquals(Words(R.string.nat_web_only), CalendarText.marked(Online.Refused("err.forbidden", "Forbidden"), "Gym", true))
        assertEquals(Words(R.string.store_change_refused, listOf("Too many")), CalendarText.marked(Online.Refused("err.rate", "Too many"), "Gym", true))
    }

    @Test fun `only a fetch that failed makes what is shown old`() {
        assertTrue(CalendarText.old(CalendarLoad.OFFLINE) && CalendarText.old(CalendarLoad.FAILED))
        assertFalse(CalendarText.old(CalendarLoad.OK) || CalendarText.old(CalendarLoad.OFF))
    }

    /** `--src-0` … `--src-7` in public/style.css, and a colour of the person's own. */
    @Test fun `a calendar has its fixed colour or its own, and one calendar alone is grey`() {
        val accent = Color(0xFF112233)
        val plain = Color(0xFF777777)
        assertEquals(plain, CalendarText.color(null, accent, plain))
        assertEquals(accent, CalendarText.color(CalendarSource("a", "A", 0), accent, plain))
        assertEquals(Color(0xFF2F9E44), CalendarText.color(CalendarSource("a", "A", 1), accent, plain))
        assertEquals(Color(0xFF5C7CFA), CalendarText.color(CalendarSource("a", "A", 7), accent, plain))
        assertEquals(Color(0xFFA1B2C3), CalendarText.color(CalendarSource("a", "A", null, "#A1B2C3"), accent, plain))
    }
}
