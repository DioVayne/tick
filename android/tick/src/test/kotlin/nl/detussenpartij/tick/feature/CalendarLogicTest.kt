package nl.detussenpartij.tick.feature

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.core.tasklist.Ticks
import nl.detussenpartij.tick.feature.calendar.AgendaLine
import nl.detussenpartij.tick.feature.calendar.CalendarFrame
import nl.detussenpartij.tick.feature.calendar.CalendarMode
import nl.detussenpartij.tick.feature.calendar.CalendarModel
import nl.detussenpartij.tick.feature.calendar.CalendarPlace
import nl.detussenpartij.tick.feature.calendar.CalendarRules
import nl.detussenpartij.tick.feature.calendar.CalendarText
import nl.detussenpartij.tick.feature.calendar.CalendarView
import nl.detussenpartij.tick.feature.calendar.CellItem
import nl.detussenpartij.tick.feature.calendar.CellSizes
import nl.detussenpartij.tick.feature.calendar.MonthLayout
import nl.detussenpartij.tick.feature.calendar.Words
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.DayPart
import nl.detussenpartij.tick.logic.TaskCalendar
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
 * `MAX_CHIPS` items a day) and its agenda (`agendaView`, `busyItem`, `openBusy`), and what its buttons do
 * ([CalendarPlace]). The sums under it are tested where they live: `TaskCalendar` after test/calendar.test.ts and
 * `Appointments` after test/kalender-afspraken.test.ts and test/agenda-bron.test.ts, in `:logic`.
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

    private fun content(ticks: Map<String, Tick> = emptyMap(), tasks: List<Task> = open, cal: CalendarState = calendar) = CalendarRules.content(tasks, ticks, cal, me = "u1")

    private fun model(view: CalendarView, ticks: Map<String, Tick> = emptyMap(), tasks: List<Task> = open, cal: CalendarState = calendar, today: LocalDate = this.today): CalendarModel =
        CalendarRules.model(content(ticks, tasks, cal), CalendarFrame(today, WeekStart.MON, zone), view, times)

    /** The agenda from [from] for [days] days. */
    private fun agenda(from: LocalDate? = null, days: Int = 30, ticks: Map<String, Tick> = emptyMap(), tasks: List<Task> = open, cal: CalendarState = calendar) =
        model(CalendarView(CalendarMode.Agenda, from = from, days = days), ticks, tasks, cal)

    /** The month with [day] in it. */
    private fun month(month: YearMonth? = null, ticks: Map<String, Tick> = emptyMap(), tasks: List<Task> = open, cal: CalendarState = calendar) = model(CalendarView(CalendarMode.Month, month), ticks, tasks, cal)

    /** What stands in the agenda on [day] alone. */
    private fun day(day: LocalDate, tasks: List<Task> = open, cal: CalendarState = calendar, ticks: Map<String, Tick> = emptyMap()): List<String> =
        agenda(day, 1, ticks, tasks, cal).says().filterNot { it.startsWith("== ") }

    private fun CalendarModel.says(): List<String> = lines.map {
        when (it) {
            is AgendaLine.Head -> "== " + (it.title ?: "Overdue") + if (it.today) " (today)" else ""
            is AgendaLine.OfTask -> listOfNotNull(it.time, it.task.title, it.date?.let { d -> "($d)" }, "later".takeIf { _ -> !it.tickable }).joinToString(" ")
            is AgendaLine.OfEvent -> listOfNotNull(it.whenSaid(), it.event.title.ifEmpty { "(busy)" }, it.source?.let { s -> "[" + s.name.ifEmpty { "#" + it.sourceNumber } + "]" }).joinToString(" ")
        }
    }

    private fun AgendaLine.OfEvent.whenSaid(): String = when (part) {
        DayPart.ALL_DAY -> "all day"
        DayPart.FROM -> "from $time"
        DayPart.UNTIL -> "until $time"
        DayPart.BETWEEN -> time!!
    }

    // ---------- the agenda ----------

    /**
     * `agendaView`: overdue first, then every day that has something, with its tasks (a subtask too) and its
     * appointments in order of time; tasks at the same moment by title (`tasksByDay`) and before an appointment.
     */
    @Test fun `the agenda is one list - what is overdue, and then the days that have something`() {
        val m = agenda(days = 8)
        assertEquals(
            listOf(
                "== Overdue", "09:00 bill (7 Jan)",
                "== Wednesday 9 January (today)", "all day Working from home [Work]", "08:00 vitamins", "10:00–11:00 Market day [#2]", "14:00 agenda", "14:00 meeting",
                "14:00–15:00 Project review [Work]", "16:00–17:00 (busy) [Work]",
                "== Thursday 10 January", "08:00 vitamins later", "== Friday 11 January", "08:00 vitamins later", "== Saturday 12 January", "08:00 vitamins later",
                "== Sunday 13 January", "08:00 vitamins later",
                "== Monday 14 January", "08:00 vitamins later", "from 22:00 Night shift [Work]",
                "== Tuesday 15 January", "until 06:00 Night shift [Work]", "08:00 vitamins later", "10:00 passport",
                "== Wednesday 16 January", "08:00 vitamins later",
            ),
            m.says(),
        )
        // Tasks without a reminder are not on a calendar.
        assertFalse(m.says().any { "someday" in it })
        assertTrue(m.loaded && m.linked && m.cells.isEmpty())
        assertEquals(5L, m.fetchedAt)
        // Without the daily task a day with nothing on it is not there at all.
        assertEquals(listOf("== Tuesday 15 January", "10:00 passport"), agenda(today.plusDays(1), tasks = open.filter { it.repeat == null }, cal = CalendarState.NONE).says())
        // Nothing at all: no lines (the screen says so).
        assertEquals(emptyList<AgendaLine>(), agenda(tasks = emptyList(), cal = CalendarState.NONE).lines)
    }

    /** `S.from === now.ms`: "Overdue" on top only while the agenda starts today. */
    @Test fun `what is overdue stands on top of an agenda from today only`() {
        assertFalse("== Overdue" in agenda(today.plusDays(1)).says())
        assertEquals(listOf("== Monday 7 January", "09:00 bill"), agenda(LocalDate.of(2030, 1, 7), 2).says())
        // In the zone and the language of the app: "7 jan", without the dot Java writes.
        val nl = CalendarRules.lines(content(), today, 1, today, zone, TaskTimes(zone, "nl")).filterIsInstance<AgendaLine.OfTask>().first()
        assertEquals("7 jan", nl.date)
    }

    /** `agenda` in calendar.js: a task that waits for a place after its time is not overdue, it stands with the first day. */
    @Test fun `a task that still waits for its place stands with the first day`() {
        val waiting = open + task("parcel", "2030-01-08T09:00:00.000Z", "cond_wait" to JsonPrimitive(true))
        assertEquals(listOf("== Overdue", "09:00 bill (7 Jan)", "== Wednesday 9 January (today)", "10:00 parcel"), agenda(tasks = waiting, cal = CalendarState.NONE).says().take(4))
    }

    /** `taskMoments`: a repeating task also stands at its coming times; there it cannot be ticked. */
    @Test fun `a repeating task stands on its coming days, to tick only at the time it is at`() {
        val vitamins = agenda().lines.filterIsInstance<AgendaLine.OfTask>().filter { it.task.id == "vitamins" }
        assertEquals(30, vitamins.size)
        assertEquals(listOf(true) + List(29) { false }, vitamins.map { it.tickable })
        // Before the time it is at: nothing (earlier times are not kept).
        assertEquals(emptyList<String>(), day(today.minusDays(1)))
    }

    /** As the lock of a row in a shared list (`claimedByOther` in store.js), its subtasks with it. */
    @Test fun `a task on someone else's name is not ticked here`() {
        fun by(id: String) = "claimed_by" to buildJsonObject { put("id", id); put("name", "Alex") }
        val tasks = listOf(
            task("theirs", "2030-01-09T13:00:00.000Z", by("u2")), task("under", "2030-01-09T13:00:00.000Z", "parent_id" to JsonPrimitive("theirs")),
            task("mine", "2030-01-09T13:00:00.000Z", by("u1")),
        )
        assertEquals(mapOf("mine" to true, "theirs" to false, "under" to false), agenda(tasks = tasks).lines.filterIsInstance<AgendaLine.OfTask>().associate { it.task.id to it.tickable })
    }

    /** Not "00:00–00:00" on the days in between, and not the end of another day on the first. */
    @Test fun `an appointment of several days says what is true on each of its days`() {
        val cal = calendarOf(
            listOf(
                event("work", "Conference", "2030-01-09T13:00:00.000Z", "2030-01-12T10:00:00.000Z"),
                event("home", "Until midnight", "2030-01-09T21:00:00.000Z", "2030-01-10T23:00:00.000Z"),
                event("home", "Evening", "2030-01-09T21:00:00.000Z", "2030-01-09T23:00:00.000Z"),
            ).joinToString(","),
        )
        fun day(n: Int) = day(LocalDate.of(2030, 1, n), tasks = emptyList(), cal = cal)
        assertEquals(setOf("from 14:00 Conference [Work]", "22:00–00:00 Evening [Home]", "from 22:00 Until midnight [Home]"), day(9).toSet())
        assertEquals(setOf("all day Conference [Work]", "all day Until midnight [Home]"), day(10).toSet())
        assertEquals(listOf("all day Conference [Work]"), day(11))
        assertEquals(listOf("until 11:00 Conference [Work]"), day(12))
        assertEquals(emptyList<String>(), day(13))
    }

    /** `busyChoice` per appointment, and `feedSources`: a name and a number per calendar when there are two. */
    @Test fun `an appointment knows what a tap offers and which calendar it is from`() {
        val events = agenda(days = 1).lines.filterIsInstance<AgendaLine.OfEvent>()
        assertEquals(listOf(BusyChoice.UNMARK, BusyChoice.FEED, BusyChoice.MARK, null), events.map { it.choice })
        assertEquals(listOf(1, 2, 1, 1), events.map { it.sourceNumber })
        assertEquals(events.size, events.map { it.key }.toSet().size)
        assertEquals(listOf("Work" to 1, "" to 2), agenda().legend.map { it.source.name to it.number })
        // One calendar: no source of its own.
        val single = Calendars.state(TickJson.parseToJsonElement("""{"feeds":[{"id":"a","name":"Work","color":null,"info":false}],"events":[
            {"feed":"a","title":"Stand-up","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T08:30:00.000Z","allDay":false,"free":false},
            {"feed":"a","title":"Stand-up","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T08:30:00.000Z","allDay":false,"free":false}],"freeTitles":[]}""") as JsonObject, 1L)
        val twice = agenda(cal = single).lines.filterIsInstance<AgendaLine.OfEvent>()
        assertEquals(listOf(null, null), twice.map { it.source })
        assertTrue("and nothing to explain under it", agenda(cal = single).legend.isEmpty())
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
    @Test fun `no two lines of the agenda share a key, whatever the data holds`() {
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
        for (from in listOf(null, today.minusDays(2), today.plusDays(1))) {
            val keys = agenda(from, cal = cal).lines.map { it.key }
            assertEquals("$from: $keys", keys.size, keys.toSet().size)
        }
        // All three of the same stand there, and the trip on each of its days.
        assertEquals(4, day(today, cal = cal).count { it.startsWith("09:00–09:15 Stand-up") })
        assertEquals(2, day(today, cal = cal).count { it.startsWith("all day Trip") })
        assertEquals(2, day(today.plusDays(3), cal = cal).count { it.startsWith("all day Trip") })
        assertEquals(0, day(today.plusDays(4), cal = cal).count { it.startsWith("all day Trip") })
        assertEquals(11, month(cal = cal).cells.getValue(today).events)
    }

    @Test fun `lines that would share a key get a number, and a list without doubles is left as it is`() {
        val m = agenda()
        assertTrue(CalendarRules.unique(m.lines) === m.lines)
        val task = m.lines.first { it is AgendaLine.OfTask } as AgendaLine.OfTask
        val event = m.lines.first { it is AgendaLine.OfEvent } as AgendaLine.OfEvent
        val doubled = CalendarRules.unique(listOf(task, event, task, task, event))
        assertEquals(listOf(task.key, event.key, task.key + "#2", task.key + "#3", event.key + "#2"), doubled.map { it.key })
        // The lines themselves are what they were.
        assertTrue(doubled[2] == task.copy(key = task.key + "#2"))
        // A key that looks like a numbered one is not taken twice either.
        assertEquals(3, CalendarRules.unique(listOf(event, event.copy(key = event.key + "#2"), event)).map { it.key }.toSet().size)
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
            val says = day(day, tasks, cal)
            assertEquals("$day", 1, says.count { "night" in it })
            assertEquals("$day", 1, says.count { "hourly" in it })
        }
        val short = day(LocalDate.of(2030, 3, 31), tasks, cal)
        assertEquals(setOf("all day Whole short day [Work]", "all day A week over the change [Home]", "01:30–03:30 Over the gap [Work]"), short.filter { "[" in it }.toSet())
        val long = day(LocalDate.of(2030, 10, 27), tasks, cal)
        assertEquals(listOf("all day Whole long day [Work]", "02:30–02:30 Twice on the clock [Work]"), long.filter { "[" in it })
        // The whole-day appointments stand on their own day only, and the week on each of its seven days, once.
        assertEquals(0, day(LocalDate.of(2030, 3, 30), tasks, cal).count { "Whole short day" in it })
        assertEquals(0, day(LocalDate.of(2030, 4, 1), tasks, cal).count { "Whole short day" in it })
        assertEquals(0, day(LocalDate.of(2030, 10, 28), tasks, cal).count { "Whole long day" in it })
        // The agenda that runs over the change has every day once, with its own name.
        val heads = agenda(LocalDate.of(2030, 3, 20), tasks = tasks, cal = cal).lines.filterIsInstance<AgendaLine.Head>().map { it.day }
        assertEquals((0L until 30L).map { LocalDate.of(2030, 3, 20).plusDays(it) }, heads)
        val march = month(YearMonth.of(2030, 3), tasks = tasks, cal = cal).cells
        assertEquals((28..31).map { LocalDate.of(2030, 3, it) } + (1..3).map { LocalDate.of(2030, 4, it) }, march.filter { it.value.events > 0 }.keys.sorted())
        assertEquals(3, march.getValue(LocalDate.of(2030, 3, 31)).events)
    }

    @Test fun `without linked calendars the tasks are all there is`() {
        val none = agenda(days = 1, cal = CalendarState.NONE)
        assertEquals(listOf("08:00 vitamins", "14:00 agenda", "14:00 meeting"), day(today, cal = CalendarState.NONE).drop(1))
        assertFalse(none.loaded || none.linked)
        assertNull(none.fetchedAt)
        // The server answered, nobody linked a calendar: loaded, not linked (the tip can show).
        val empty = agenda(cal = Calendars.state(TickJson.parseToJsonElement("""{"feeds":[],"events":[],"freeTitles":[]}""") as JsonObject, 1L))
        assertTrue(empty.loaded && !empty.linked)
    }

    // ---------- ticking ----------

    private fun ticked(task: Task, kids: List<Task> = emptyList()) = mapOf(task.id to Tick(task, kids, now.toEpochMilli(), Ticks.kindOf(task)))

    /** As in every list (`Ticks.apply`): a plain task is gone at once, with its subtasks, and stands in the tray with Undo. */
    @Test fun `a ticked task leaves the agenda and the month at once and waits in the tray`() {
        val meeting = open.first { it.id == "meeting" }
        val ticks = ticked(meeting, open.filter { it.parentId == "meeting" })
        val m = agenda(ticks = ticks)
        assertFalse(m.says().any { "meeting" in it || "agenda" in it })
        assertEquals(listOf("meeting"), m.tray.map { it.id })
        assertEquals("its bar is gone too", 1, month(ticks = ticks).cells.getValue(today).tasks)
        // Undo was tapped: back at once, and out of the tray.
        val back = agenda(ticks = ticks.mapValues { it.value.copy(restoringSince = now.toEpochMilli()) }, tasks = open - meeting)
        assertTrue("14:00 meeting" in back.says())
        assertTrue(back.tray.isEmpty())
    }

    /** The lists keep these in their place as ticked; the Calendar has no tick box to show that with. */
    @Test fun `a ticked subtask and a ticked repeating task leave their place too, with Undo in the tray`() {
        val sub = open.first { it.id == "agenda" }
        val m = agenda(ticks = ticked(sub))
        assertFalse(m.says().any { "agenda" in it })
        assertTrue("14:00 meeting" in m.says())
        assertEquals(listOf("agenda"), m.tray.map { it.id })

        val before = open.first { it.id == "vitamins" }
        // A moment long the phone still has it at the time it was ticked at: it does not flash back.
        assertFalse(day(today, ticks = ticked(before)).any { "vitamins" in it })
        // Then it moved on to tomorrow, and there it is, open.
        val after = open.map { if (it.id == "vitamins") task("vitamins", "2030-01-10T07:00:00.000Z", daily("2030-01-10T07:00:00.000Z")) else it }
        assertFalse(day(today, after, ticks = ticked(before)).any { "vitamins" in it })
        assertEquals(listOf("08:00 vitamins"), day(today.plusDays(1), after, ticks = ticked(before)))
        assertEquals(listOf("vitamins"), agenda(ticks = ticked(before), tasks = after).tray.map { it.id })
    }

    // ---------- the month ----------

    /** `monthView`: tasks and appointments of a day together in order of time, `MAX_CHIPS` shown, the rest counted. */
    @Test fun `a day of the month shows its first three and counts the rest`() {
        val m = month()
        val cell = m.cells.getValue(today)
        assertEquals(3, cell.tasks)
        assertEquals(4, cell.events)
        assertEquals(4, cell.more)
        // The whole day first (it starts at midnight), then the task of 08:00, then the informational appointment.
        val (home, vitamins, market) = cell.shown
        assertEquals(CellItem.OfTask("vitamins"), vitamins)
        home as CellItem.OfEvent
        market as CellItem.OfEvent
        assertEquals(CalendarSource("work", "Work", 0), home.source)
        assertEquals(listOf("Working from home", "Market day"), listOf(home.event.title, market.event.title))
        assertTrue("does not count as busy: drawn lighter", home.event.free && market.event.free)
        // A day with one task.
        assertEquals(listOf(CellItem.OfTask("bill")), m.cells.getValue(LocalDate.of(2030, 1, 7)).shown)
        assertNull("nothing on it: not in the map", month(tasks = emptyList(), cal = CalendarState.NONE).cells[today])
    }

    @Test fun `the days of the months next to the one on the screen are there too`() {
        val (from, to) = CalendarRules.window(YearMonth.of(2030, 1), WeekStart.MON)
        // December 2029 starts in the week of Monday 26 November; the last week of February 2030 ends on Sunday 3 March.
        assertEquals(LocalDate.of(2029, 11, 26), from)
        assertEquals(LocalDate.of(2030, 3, 4), to)
        assertEquals(LocalDate.of(2029, 11, 25), CalendarRules.window(YearMonth.of(2030, 1), WeekStart.SUN).first)
        val cells = month().cells
        assertEquals("the daily task on every coming day of the window", 1, cells.getValue(LocalDate.of(2030, 3, 3)).tasks)
        assertNull(cells[LocalDate.of(2030, 3, 4)])
        assertNull("not before the time it is at", cells[LocalDate.of(2030, 1, 8)])
    }

    /** Every week is as high as the others, whatever is on it; a finger has room, and six weeks leave room for the day on a small phone. */
    @Test fun `a month is low enough for the day under it`() {
        val phone = CellSizes(1f, wide = false)
        assertEquals(listOf(48.dp, 314.dp), listOf(phone.height, phone.month))
        assertEquals(101.dp, CellSizes(1f, wide = true).height)
        assertEquals("on a small phone", listOf(44.dp, 290.dp), CellSizes(1f, wide = false, low = true).let { listOf(it.height, it.month) })
        assertEquals("with large text the bars stay as they are", CellSizes(1.5f, false).height, CellSizes(1.5f, false, low = true).height)
        // Larger text gets more room, up to one and a half times, and then "+4" has a line of its own.
        assertEquals(CellSizes(1.5f, false).height, CellSizes(2f, false).height)
        assertTrue(CellSizes(1.5f, false).height > phone.height)
        assertEquals(listOf(false, true, false), listOf(phone.moreUnder, CellSizes(1.5f, false).moreUnder, CellSizes(1.5f, true).moreUnder))
        // The bars and what is under them stay inside the day.
        for (sizes in listOf(phone, CellSizes(0.8f, false), CellSizes(1.1f, false), CellSizes(1.5f, false), CellSizes(1f, false, low = true), CellSizes(1.5f, false, low = true), CellSizes(1f, true), CellSizes(1.5f, true))) assertTrue("$sizes", sizes.top(3) < sizes.height)
    }

    @Test fun `the day stands under the month, or next to it where there is no room under it`() {
        fun of(width: Int, height: Int, scale: Float = 1f) = MonthLayout.of(width.dp, height.dp, scale).let { (if (it.side) "side" else "under") + (if (it.wide) " names" else "") + if (it.low) " low" else "" }
        // Upright phones, also with the largest text: under it, and everything scrolls.
        assertEquals(listOf("under", "under low", "under low"), listOf(of(411, 750), of(360, 477), of(360, 477, 2f)))
        // A phone on its side; one too narrow for two.
        assertEquals(listOf("side low", "side low", "under low"), listOf(of(891, 300), of(640, 250), of(540, 250)))
        // A tablet upright, lying down, and lying down with a lot of width.
        assertEquals(listOf("under names", "side", "side names"), listOf(of(800, 1150), of(1000, 650), of(1280, 650)))
        assertEquals("larger text needs more", listOf("under names", "side"), listOf(of(800, 1000), of(800, 1000, 1.5f)))
    }

    // ---------- the chosen day ----------

    /** The month with [day] chosen. */
    private fun chosen(day: LocalDate?, tasks: List<Task> = open, cal: CalendarState = calendar, ticks: Map<String, Tick> = emptyMap(), today: LocalDate = this.today): CalendarModel =
        model(CalendarView(CalendarMode.Month, day?.let(YearMonth::from), day = day), ticks, tasks, cal, today)

    @Test fun `under the month stands the chosen day, today when none was chosen`() {
        assertEquals(
            listOf(
                "== Overdue", "09:00 bill (7 Jan)",
                "== Wednesday 9 January (today)", "all day Working from home [Work]", "08:00 vitamins", "10:00–11:00 Market day [#2]", "14:00 agenda", "14:00 meeting",
                "14:00–15:00 Project review [Work]", "16:00–17:00 (busy) [Work]",
            ),
            month().says(),
        )
        assertEquals(today, month().day)
        // The rows of the agenda, one for one: the same keys, the same to tick, the same behind a tap.
        assertEquals(agenda(days = 1).lines, month().lines)
        assertEquals(listOf("== Tuesday 15 January", "until 06:00 Night shift [Work]", "08:00 vitamins later", "10:00 passport"), chosen(LocalDate.of(2030, 1, 15)).says())
        // What is overdue stands on top of today and on its own day, nowhere else.
        assertEquals(listOf("== Monday 7 January", "09:00 bill"), chosen(LocalDate.of(2030, 1, 7)).says())
        // Nothing on it: its name alone (the screen says so).
        assertEquals(listOf("== Tuesday 8 January"), chosen(LocalDate.of(2030, 1, 8)).says())
        assertEquals(listOf("== Wednesday 9 January (today)"), chosen(null, emptyList(), CalendarState.NONE).says())
        // Today with only something overdue: its name still comes, last.
        assertEquals(listOf("== Overdue", "09:00 bill (7 Jan)", "== Wednesday 9 January (today)"), chosen(null, open.filter { it.id == "bill" }, CalendarState.NONE).says())
    }

    /** The bars of a day and the list under its name are the same things: on every day the grid shows, whatever is on it. Overdue, above the name of today, does not count. */
    @Test fun `the list of a day is what its cell counts`() {
        val tasks = open + listOf(
            task("parcel", "2030-01-07T09:00:00.000Z", "cond_wait" to JsonPrimitive(true)),
            task("tonight", "2030-01-09T19:00:00.000Z", "cond_wait" to JsonPrimitive(true)),
            task("hourly", "2030-01-09T06:00:00.000Z", "repeat" to buildJsonObject { put("rule", "FREQ=HOURLY"); put("start", "2030-01-01T06:00:00.000Z"); put("at", "2030-01-09T06:00:00.000Z") }),
            // Moved off its rhythm by hand, and overdue.
            task("weekly", "2030-01-05T09:00:00.000Z", "repeat" to buildJsonObject { put("rule", "FREQ=WEEKLY"); put("start", "2030-01-01T09:00:00.000Z"); put("at", "2030-01-08T09:00:00.000Z") }),
        )
        for (ticks in listOf(emptyMap(), ticked(open.first { it.id == "vitamins" }))) {
            val cells = month(ticks = ticks, tasks = tasks).cells
            for (grid in TaskCalendar.monthGrid(YearMonth.of(2030, 1), WeekStart.MON).flatten()) {
                val m = chosen(grid.day, tasks, ticks = ticks)
                assertEquals(grid.day, m.day)
                val cell = cells[grid.day]
                val lines = m.lines.dropWhile { (it as? AgendaLine.Head)?.day != grid.day }
                assertEquals("overdue above ${grid.day}", grid.day == today, lines.size < m.lines.size)
                assertEquals("tasks on ${grid.day}", cell?.tasks ?: 0, lines.count { it is AgendaLine.OfTask })
                assertEquals("appointments on ${grid.day}", cell?.events ?: 0, lines.count { it is AgendaLine.OfEvent })
                assertEquals("one name on ${grid.day}", 1, lines.count { it is AgendaLine.Head })
                assertEquals(m.lines.size, m.lines.map { it.key }.toSet().size)
            }
        }
    }

    /** The agenda puts it with the first day it is asked for; asked day by day it would come along with each of them. */
    @Test fun `a task that still waits for its place stands on the day of its time, not on every day that is tapped`() {
        val waiting = open + task("parcel", "2030-01-08T09:00:00.000Z", "cond_wait" to JsonPrimitive(true))
        fun has(day: Int) = chosen(LocalDate.of(2030, 1, day), waiting).says().any { "parcel" in it }
        assertEquals(listOf(8), (1..31).filter(::has))
        assertFalse(chosen(null, waiting).says().any { "parcel" in it })
    }

    @Test fun `another month has today chosen when it is in it, and else its first day`() {
        val place = CalendarPlace(CalendarView(CalendarMode.Month))
        assertEquals(today, place.day(today))
        place.step(1, today)
        assertEquals(LocalDate.of(2030, 2, 1), place.day(today))
        place.choose(LocalDate.of(2030, 2, 14), today)
        assertEquals(LocalDate.of(2030, 2, 14), place.day(today))
        // The same month once more (a swipe that comes back) changes nothing.
        place.showMonth(YearMonth.of(2030, 2), today)
        assertEquals(LocalDate.of(2030, 2, 14), place.day(today))
        place.step(-1, today)
        assertEquals("back in its own month: today", CalendarView(CalendarMode.Month), place.view)
        // Today, from another day of this month and from another month.
        place.choose(LocalDate.of(2030, 1, 20), today)
        place.today()
        assertEquals(today, place.day(today))
        place.step(5, today)
        place.today()
        assertEquals(CalendarView(CalendarMode.Month), place.view)
        // The agenda and back: the day is still chosen, and the agenda has its own first day.
        place.choose(LocalDate.of(2030, 1, 20), today)
        place.show(CalendarMode.Agenda)
        assertEquals(today, place.from(today))
        place.show(CalendarMode.Month)
        assertEquals(LocalDate.of(2030, 1, 20), place.day(today))
    }

    @Test fun `a grey day brings its month along`() {
        val place = CalendarPlace(CalendarView(CalendarMode.Month))
        place.choose(LocalDate.of(2030, 2, 2), today)
        assertEquals(YearMonth.of(2030, 2) to LocalDate.of(2030, 2, 2), place.month(today) to place.day(today))
        place.choose(LocalDate.of(2030, 1, 30), today)
        assertNull("its own month is \"this month\"", place.view.month)
        assertEquals(LocalDate.of(2030, 1, 30), place.day(today))
        place.choose(LocalDate.of(2029, 12, 31), today)
        assertEquals(YearMonth.of(2029, 12) to LocalDate.of(2029, 12, 31), place.month(today) to place.day(today))
    }

    @Test fun `at midnight a chosen today goes along, another day stays`() {
        val place = CalendarPlace(CalendarView(CalendarMode.Month))
        place.choose(today.plusDays(3), today)
        assertEquals(today.plusDays(3), place.day(today.plusDays(1)))
        place.choose(today, today)
        assertNull("kept as today", place.view.day)
        assertEquals(today.plusDays(1), place.day(today.plusDays(1)))
        assertTrue("== Thursday 10 January (today)" in model(place.view, today = today.plusDays(1)).says())
        // Over the end of the month: the month goes along, and a day of the old one is not in it any more.
        val last = LocalDate.of(2030, 1, 31)
        val first = LocalDate.of(2030, 2, 1)
        assertEquals(YearMonth.of(2030, 2) to first, place.month(first) to place.day(first))
        place.choose(LocalDate.of(2030, 1, 20), last)
        assertEquals(YearMonth.of(2030, 2) to first, place.month(first) to place.day(first))
        assertEquals(first, model(place.view, today = first).day)
    }

    @Test fun `where it is comes back after the system stopped the app, also from a version without a chosen day`() {
        fun saved(view: CalendarView): Any = with(CalendarPlace.Saver) { SaverScope { true }.save(CalendarPlace(view)) }!!
        for (view in listOf(
            CalendarView(CalendarMode.Month), CalendarView(CalendarMode.Month, day = LocalDate.of(2030, 1, 20)),
            CalendarView(CalendarMode.Month, YearMonth.of(2030, 2), LocalDate.of(2030, 3, 1), 60, LocalDate.of(2030, 2, 14)), CalendarView(CalendarMode.Agenda, from = LocalDate.of(2030, 3, 1)),
        )) assertEquals(view, CalendarPlace.Saver.restore(saved(view))!!.view)
        // Four texts: what every version before this one saved.
        assertEquals(CalendarView(CalendarMode.Month, YearMonth.of(2030, 2)), CalendarPlace.Saver.restore(arrayListOf("Month", "2030-02", "", "30"))!!.view)
        assertEquals(CalendarView(CalendarMode.Agenda, null, LocalDate.of(2030, 3, 1), 60), CalendarPlace.Saver.restore(arrayListOf("Agenda", "", "2030-03-01", "60"))!!.view)
    }

    // ---------- the buttons ----------

    /** `goToday`, `step` and `setMode`. */
    @Test fun `the arrows go by a month or by thirty days, and Today goes back`() {
        val place = CalendarPlace(CalendarView(CalendarMode.Month))
        place.step(-1, today)
        assertEquals(YearMonth.of(2029, 12), place.month(today))
        place.show(CalendarMode.Agenda)
        assertEquals("the agenda has its own first day", today, place.from(today))
        place.more()
        place.step(1, today)
        assertEquals(LocalDate.of(2030, 2, 8), place.from(today))
        assertEquals("thirty days at a time, however many are shown", 60, place.view.days)
        place.step(-1, today)
        assertEquals(CalendarView(CalendarMode.Agenda, YearMonth.of(2029, 12), null, 60), place.view)
        place.today()
        assertEquals(CalendarView(CalendarMode.Agenda), place.view)
        // Back on its own month or day it is "today" again, and goes along at midnight.
        place.step(1, LocalDate.of(2030, 1, 5))
        place.step(-1, LocalDate.of(2030, 1, 5))
        assertNull(place.view.from)
        assertEquals(LocalDate.of(2030, 2, 1), CalendarPlace(CalendarView(CalendarMode.Agenda)).from(LocalDate.of(2030, 2, 1)))
        assertEquals(YearMonth.of(2030, 2), CalendarPlace(CalendarView(CalendarMode.Month)).month(LocalDate.of(2030, 2, 1)))
    }

    /** At midnight the first day and what is overdue move on with the date. */
    @Test fun `an agenda from today is one from the new day after midnight`() {
        val m = model(CalendarView(CalendarMode.Agenda), today = today.plusDays(1))
        assertEquals(LocalDate.of(2030, 1, 10), m.from)
        assertEquals(listOf("09:00 bill (7 Jan)", "08:00 vitamins (9 Jan)", "14:00 meeting (9 Jan)", "14:00 agenda (9 Jan)"), m.says().drop(1).take(4))
        assertEquals("== Thursday 10 January (today)", m.says()[5])
    }

    // ---------- a lot of it ----------

    /**
     * 2,000 tasks with a reminder, a quarter of them repeating, and five calendars with 1,500 appointments. The sum is made
     * on a background thread; the bound is far above what it takes, and far under what going over every task for
     * every row would.
     */
    @Test fun `two thousand tasks and five calendars are added up in a moment`() {
        val rules = listOf("FREQ=DAILY", "FREQ=WEEKLY;BYDAY=MO,WE", "FREQ=MONTHLY", "FREQ=HOURLY")
        val tasks = List(2000) { i ->
            val at = Instant.parse("2030-01-05T06:00:00Z").plusSeconds(i * 1700L).toString()
            if (i % 4 == 0) task("t$i", at, "repeat" to buildJsonObject { put("rule", rules[i / 4 % 4]); put("start", "2029-12-01T07:00:00.000Z"); put("at", at) }) else task("t$i", at)
        }
        val feeds = (1..5).joinToString(",") { """{"id":"f$it","name":"Calendar $it","color":null,"info":false}""" }
        val events = List(1500) { i ->
            val at = Instant.parse("2030-01-06T08:00:00Z").plusSeconds(i * 2400L)
            event("f${i % 5 + 1}", "Appointment $i", at.toString(), at.plusSeconds(3600).toString())
        }.joinToString(",")
        val cal = Calendars.state(TickJson.parseToJsonElement("""{"feeds":[$feeds],"events":[$events],"freeTitles":[]}""") as JsonObject, 1L)
        val c = content(tasks = tasks, cal = cal)
        val frame = CalendarFrame(today, WeekStart.MON, zone)
        fun time(view: CalendarView): Pair<Long, CalendarModel> = System.nanoTime().let { t -> CalendarRules.model(c, frame, view, times).let { m -> (System.nanoTime() - t) / 1_000_000 to m } }
        time(CalendarView(CalendarMode.Agenda)) // the first time also loads the code
        val (a, agenda) = time(CalendarView(CalendarMode.Agenda))
        val (b, longer) = time(CalendarView(CalendarMode.Agenda, days = 120))
        val (d, _) = time(CalendarView(CalendarMode.Month))
        println("calendar with 2,000 tasks: agenda ${agenda.lines.size} lines in $a ms, 120 days ${longer.lines.size} lines in $b ms, month in $d ms")
        assertTrue(agenda.lines.size > 5000)
        assertEquals(longer.lines.size, longer.lines.map { it.key }.toSet().size)
        assertTrue("agenda $a ms, 120 days $b ms, month $d ms", a < 3000 && b < 6000 && d < 3000)
    }

    // ---------- words and colours ----------

    /** `openBusy`: the explanation and the one button that changes something. */
    @Test fun `the window of an appointment explains, and offers a change only where there is one`() {
        assertEquals(R.string.cal_mark_text, CalendarText.explain(BusyChoice.MARK))
        assertEquals(R.string.cal_unmark_text, CalendarText.explain(BusyChoice.UNMARK))
        assertEquals(R.string.cal_info_text, CalendarText.explain(BusyChoice.INFO))
        assertEquals(R.string.nat_cal_feed_text, CalendarText.explain(BusyChoice.FEED))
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
        assertEquals(Words(R.string.store_change_refused, listOf(Words(R.string.err_not_found))), CalendarText.marked(Online.Refused("err.not_found", "not found"), "Gym", true))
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
