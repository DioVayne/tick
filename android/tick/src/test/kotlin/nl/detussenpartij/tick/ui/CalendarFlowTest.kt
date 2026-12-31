package nl.detussenpartij.tick.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.screenshots.PlanTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * The Calendar in the whole app: Month with the chosen day under it, and Agenda, the arrows and Today, what a tap on a
 * day, a task and an appointment does, and what is only in this app and not to be seen (a long press). What it
 * asks of the server and the window of an appointment: PlanFlowTest. The sums: CalendarLogicTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarFlowTest {
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("tick.calendar", Context.MODE_PRIVATE)
    private val today = "Wednesday 9 January 2030, Today, 4 tasks, 3 appointments"

    @Before fun fresh() {
        prefs.edit().clear().commit()
    }

    private fun PlanTick.find(id: String): Task? = runBlocking { tick.repo.openTasks.first() }.firstOrNull { it.id == id }

    /** The app on the Calendar (opened with [day]); [act] gets its back stack too. */
    private fun calendar(plan: PlanTick = PlanTick(), day: String? = null, width: Int = 411, height: Int = 891, fontScale: Float = 1f, dialogs: Boolean = false, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(listOf(Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, day)))
        appStage(plan.tick, width = width, height = height, fontScale = fontScale, dialogs = dialogs, content = { Shell(plan.tick.features, stack) }) { act(stack) }
    }

    private val BackStack.top get() = (current as Screen.Destination).let { it.id to it.arg }

    // ---------- Month and Agenda ----------

    /** `S.mode` and `tick.calMode`: the choice stays, and the Calendar opens on today every time. */
    @Test fun `it opens on the month of today, and remembers Month or Agenda`() {
        calendar {
            assertEquals(true, selected("Month"))
            assertEquals(false, selected("Agenda"))
            assertTrue(isHeading("January 2030"))
            assertTrue(has(today))
            assertTrue("what is overdue is on top of today", isHeading("Overdue"))
            // Which colour is which calendar.
            scroll(20_000f)
            assertTrue(all().toString(), has("Work") && has("Family") && has("Holidays"))
            scroll(-20_000f)

            click("Agenda")
            assertEquals(true, selected("Agenda"))
            assertTrue(isHeading("Overdue"))
            assertTrue(isHeading("Wednesday 9 January"))
            assertFalse(has("January 2030"))
            click("Next")
            assertTrue(isHeading("Friday 8 February"))
        }
        calendar {
            assertEquals("remembered", true, selected("Agenda"))
            assertTrue("from today again", isHeading("Overdue"))
            click("Month")
        }
        calendar { assertEquals(true, selected("Month")) }
    }

    /** `agendaView`: overdue with its date, the days one after the other, and thirty more. */
    @Test fun `the agenda runs on over the coming days, thirty at a time`() {
        calendar(PlanTick(setup = { calendars = false })) {
            click("Agenda")
            assertTrue(all().toString(), has("09:00 Pay the energy bill") && has("7 Jan"))
            assertTrue(has("08:00 Take the vitamins") && has("14:00 Prepare the team meeting"))
            assertTrue(has("Thursday 10 January"))
            fun last(): String = all().last { Regex("^\\w+day \\d+ \\w+$").matches(it) }
            scroll(20_000f)
            assertEquals("thirty days, today with them", "Thursday 7 February", last())
            assertFalse("no colours to explain without calendars", has("Holidays"))
            click("Show 30 more days")
            scroll(20_000f)
            assertEquals("Saturday 9 March", last())
        }
    }

    /** `step` and `goToday`. */
    @Test fun `the arrows turn the month or go thirty days, and Today brings it back`() {
        calendar {
            click("Next month")
            assertTrue(has("February 2030"))
            assertTrue("the daily task on every coming day", has("Monday 4 February 2030, 1 task"))
            click("Previous month")
            click("Previous month")
            assertTrue(has("December 2029"))
            click("Agenda")
            assertTrue("the agenda has its own place", isHeading("Overdue"))
            click("Previous")
            assertTrue(isHeading("Monday 10 December"))
            assertFalse("overdue only from today", has("Overdue"))
            click("Today")
            assertTrue(isHeading("Overdue"))
            assertEquals("Today leaves the choice as it is", true, selected("Agenda"))
            click("Month")
            assertTrue(has("January 2030"))
        }
    }

    // ---------- a tap ----------

    /** The rows under the month, without the "Show 30 more days" of the agenda; what is overdue stands with today only. */
    @Test fun `under the month stands today, and a tap on another day shows that one`() {
        calendar {
            assertTrue(isHeading("Wednesday 9 January"))
            assertTrue(has("08:00 Take the vitamins") && has("Project review, 15:00–16:00, From your calendar Work"))
            assertTrue(isHeading("Overdue") && has("09:00 Pay the energy bill") && has("7 Jan"))
            assertTrue("above the name of the day", place("09:00 Pay the energy bill").bottom <= spot("Wednesday 9 January").top)
            assertFalse(has("Show 30 more days"))
            assertEquals("a screen reader hears which day it is", true, selected(today))
            assertNull("and nothing on the others", selected("Tuesday 15 January 2030, 2 tasks"))

            click("Tuesday 15 January 2030, 2 tasks")
            assertEquals("the month stays", true, selected("Month"))
            assertFalse("overdue only with today", has("Overdue") || has("09:00 Pay the energy bill"))
            assertTrue(isHeading("Tuesday 15 January"))
            assertFalse(has("Wednesday 9 January"))
            assertEquals(true, selected("Tuesday 15 January 2030, 2 tasks"))
            assertNull(selected(today))
            assertNull("nothing to remember: the Calendar opens in the month again", prefs.getString("mode", null))
        }
        calendar {
            assertEquals(true, selected("Month"))
            assertTrue("and on today", isHeading("Wednesday 9 January"))
        }
    }

    @Test fun `another month has its first day chosen, and Today brings today back`() {
        calendar {
            click("Next month")
            assertTrue(isHeading("Friday 1 February"))
            assertEquals(true, selected("Friday 1 February 2030, 1 task"))
            click("Monday 4 February 2030, 1 task")
            assertTrue(isHeading("Monday 4 February"))
            click("Today")
            assertTrue(isHeading("January 2030") && isHeading("Wednesday 9 January"))
            click("Tuesday 15 January 2030, 2 tasks")
            click("Today")
            assertTrue("also within the month", isHeading("Wednesday 9 January"))
            click("Next month")
            click("Previous month")
            assertTrue("today is in it", isHeading("Wednesday 9 January"))
        }
    }

    @Test fun `a grey day goes to its own month with that day chosen`() {
        calendar {
            click("Friday 1 February 2030, 1 task")
            assertTrue(isHeading("February 2030") && isHeading("Friday 1 February"))
            assertEquals(true, selected("Friday 1 February 2030, 1 task"))
            click("Thursday 31 January 2030, 1 task")
            assertTrue(isHeading("January 2030") && isHeading("Thursday 31 January"))
        }
    }

    /** The bars are part of the day: what is on it opens from the list. */
    @Test fun `a finger anywhere on a day chooses it, and the rows open the task or the appointment`() {
        calendar(dialogs = true) { stack ->
            click("Tuesday 15 January 2030, 2 tasks")
            for (down in listOf(10f, 30f, 36f, 42f, 46f)) {
                place(today).let { tap(it.left + 10, it.top + down) }
                assertEquals("$down", CalendarFeature.DEST to null, stack.top)
                assertTrue("$down: ${all()}", isHeading("Wednesday 9 January"))
                click("Tuesday 15 January 2030, 2 tasks")
            }
            click(today)
            click("Working from home, All day, not busy, From your calendar Work")
            assertTrue(all().toString(), has("Counts as busy again"))
            click("Close")
            click("08:00 Take the vitamins")
            assertEquals(Dest.TASK to "vitamins", stack.top)
        }
    }

    @Test fun `back from a task the chosen day is still there`() {
        calendar { stack ->
            click("Next month")
            click("Monday 4 February 2030, 1 task")
            click("08:00 Take the vitamins")
            assertEquals(Dest.TASK to "vitamins", stack.top)
            back()
            assertTrue(isHeading("February 2030") && isHeading("Monday 4 February"))
            assertEquals(true, selected("Monday 4 February 2030, 1 task"))
        }
    }

    @Test fun `a day without anything says so, with a button for a task on that day`() {
        calendar { stack ->
            click("Tuesday 8 January 2030")
            assertTrue(isHeading("Tuesday 8 January") && has("Nothing on this day."))
            click("New task on this day")
            assertEquals(AddOnDay.DEST to "2030-01-08", stack.top)
        }
    }

    @Test fun `a task is ticked under the month as in the agenda, with Undo, and its bar goes with it`() {
        val plan = PlanTick()
        calendar(plan, dialogs = true) {
            fun hold(name: String) = place(name).let { tap(it.left + 60, it.center.y, hold = true) }
            hold("09:30 Call Sanne about the weekend")
            click("Complete: Call Sanne about the weekend")
            assertNull(plan.find("call"))
            assertFalse(has("09:30 Call Sanne about the weekend"))
            assertTrue(has("Wednesday 9 January 2030, Today, 3 tasks, 3 appointments"))
            click("Undo: Call Sanne about the weekend")
            assertNotNull(plan.find("call"))
            assertTrue(has("09:30 Call Sanne about the weekend") && has(today))
        }
    }

    /** With everything moving, as on a phone: a list whose rows share a key, or come back while they go, stops the app. */
    @Test fun `days tapped one after the other while the list still moves`() {
        val plan = PlanTick(setup = { busy = true })
        val stack = BackStack(listOf(Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST)))
        appStage(plan.tick, content = { CompositionLocalProvider(LocalMotion provides true) { Shell(plan.tick.features, stack) } }) {
            fun press(start: String) = place(all().first { it.startsWith(start) }).let { tap(it.left + 10, it.top + 10) }
            for (round in 1..3) for (day in listOf("Thursday 10 January 2030", "Wednesday 9 January 2030", "Thursday 10 January 2030", "Tuesday 8 January 2030", "Friday 11 January 2030")) {
                press(day)
                frames(round) { }
            }
            plan.tick.tick("vitamins")
            press("Wednesday 9 January 2030")
            frames(60) { }
            assertTrue(isHeading("Wednesday 9 January"))
            assertFalse(has("08:00 Take the vitamins"))
            assertTrue(has("Project review, 15:00–16:00, From your calendar Work"))
        }
    }

    // ---------- room ----------

    /** December 2029 has six weeks. The heights are those of a phone less its own bars (24 dp on top, 24 below). */
    @Test fun `on a phone the day is in view under a month of six weeks, without scrolling`() {
        for ((width, height) in listOf(411 to 866, 360 to 592)) calendar(width = width, height = height) {
            click("Previous month")
            assertTrue(isHeading("Saturday 1 December"))
            val bar = place("More").top
            val last = place(all().first { it.startsWith("Sunday 6 January 2030") })
            val head = spot("Saturday 1 December")
            assertTrue("$width: under the month, $last $head", head.top >= last.bottom - 0.5f)
            assertTrue("$width: $head is above the bar at $bar, with room for a row", head.bottom + 40 <= bar)
            assertTrue("a finger has room: ${place(all().first { it.startsWith("Sunday 6 January 2030") })}", last.height >= 43.5f && last.width >= 44f)
        }
    }

    @Test fun `the last row scrolls clear of the button for a new task`() {
        for ((width, height, scale) in listOf(Triple(411, 866, 1f), Triple(360, 592, 1f), Triple(360, 592, 2f), Triple(843, 363, 1f), Triple(640, 312, 2f))) calendar(width = width, height = height, fontScale = scale) {
            scroll(20_000f, if (has("Wednesday 9 January")) "Wednesday 9 January" else "January 2030")
            // The last row, "Choir rehearsal", and nothing of it is behind the bar or off the screen.
            val row = place("Choir rehearsal, 19:30–21:00, From your calendar Family")
            assertTrue("$width x $height at $scale: $row", row.height >= 39.5f && row.bottom <= height - 56)
        }
    }

    @Test fun `with the phone on its side the month and the day stand next to each other`() {
        for ((width, height, scale) in listOf(Triple(843, 363, 1f), Triple(640, 312, 1f), Triple(843, 363, 2f))) calendar(width = width, height = height, fontScale = scale) {
            val grid = place(all().first { it.startsWith("Sunday 6 January 2030") })
            val head = spot("Wednesday 9 January")
            val overdue = spot("Overdue")
            assertTrue("$width at $scale: $grid $overdue $head", overdue.left >= grid.right && overdue.top < height / 2 && overdue.height > 10 && head.left >= grid.right)
            scroll(5_000f, "January 2030")
            click("Thursday 31 January 2030, 1 task")
            assertTrue(isHeading("Thursday 31 January"))
            assertTrue("the other half stays where it was", spot("Thursday 31 January").top < height / 2)
        }
    }

    @Test fun `with large text everything is there, a swipe further down`() {
        for (scale in listOf(1.5f, 2f)) calendar(width = 360, height = 592, fontScale = scale) {
            assertTrue(isHeading("January 2030"))
            click("Tuesday 15 January 2030, 2 tasks")
            scroll(20_000f, "January 2030")
            assertTrue("$scale: ${all()}", isHeading("Tuesday 15 January") && inView("Tuesday 15 January"))
            assertEquals("nothing is cut off", emptyList<String>(), cut())
        }
    }

    @Test fun `on a wide screen the days hold names, and the day is still under them`() {
        calendar(width = 800, height = 1232) { stack ->
            // Heading, buttons and choice on one line.
            assertEquals(place("Today").center.y, spot("January 2030").center.y, 3f)
            assertTrue("the names of what is on a day", has("Working from home") || place(today).height > 90f)
            click("Tuesday 15 January 2030, 2 tasks")
            assertTrue(spot("Tuesday 15 January").bottom < 1100)
            // A tap on a name is a tap on the day.
            place(today).let { tap(it.left + 30, it.top + 60) }
            assertEquals(CalendarFeature.DEST to null, stack.top)
            assertTrue(isHeading("Wednesday 9 January"))
        }
    }

    @Test fun `in the agenda a tap opens the task or explains the appointment`() {
        calendar(PlanTick(setup = { busy = true }), "2030-01-10", dialogs = true) { stack ->
            assertNull("opened on a day: not a choice to remember", prefs.getString("mode", null))
            assertTrue(isHeading("Thursday 10 January"))
            assertTrue(has("Paper bin at the road, 07:00–08:00, for info, From your calendar Holidays"))
            click("Dentist, 09:00–09:45, From your calendar Family")
            assertTrue(has("Doesn't count as busy"))
            click("Close")
            // Without a name there is nothing to choose: it would hold for every appointment without one.
            assertTrue(has("Busy, 14:00–15:00, From your calendar Work"))
            assertFalse(canClick("Busy, 14:00–15:00, From your calendar Work"))
            click("08:00 Take the vitamins")
            assertEquals(Dest.TASK to "vitamins", stack.top)
            back()
            assertTrue("back where it was", isHeading("Thursday 10 January"))
        }
    }

    @Test fun `an appointment of several days says when it starts, goes on and ends`() {
        calendar(day = "2030-01-22") {
            for (time in listOf("from 14:00", "All day", "until 11:00")) assertTrue("$time: ${all()}", has("Workshop week, $time, From your calendar Work"))
        }
    }

    // ---------- only in this app ----------

    @Test fun `a long press on a task offers to tick it, with Undo`() {
        val plan = PlanTick()
        calendar(plan, dialogs = true) {
            click("Agenda")
            fun hold(name: String) = place(name).let { tap(it.left + 60, it.center.y, hold = true) }
            hold("09:30 Call Sanne about the weekend")
            click("Complete: Call Sanne about the weekend")
            assertNull(plan.find("call"))
            assertFalse(has("09:30 Call Sanne about the weekend"))
            click("Undo: Call Sanne about the weekend")
            assertNotNull(plan.find("call"))
            assertTrue(has("09:30 Call Sanne about the weekend"))

            // A repeating task goes on to its next time.
            hold("08:00 Take the vitamins")
            click("Complete: Take the vitamins")
            assertEquals(LocalDate.of(2030, 1, 10), plan.find("vitamins")!!.remindAt!!.atZone(ZoneId.of("Europe/Amsterdam")).toLocalDate())
            assertTrue(has("Undo: Take the vitamins"))
        }
        // A coming time of a repeating task is not ticked from here: the task is ticked at the time it is at.
        calendar(day = "2030-01-10", dialogs = true) { stack ->
            place("08:00 Take the vitamins").let { tap(it.left + 60, it.center.y, hold = true) }
            assertEquals("no menu: it opens, as with a tap", Dest.TASK to "vitamins", stack.top)
        }
    }

    @Test fun `a long press on a day starts a new task there`() {
        calendar { stack ->
            place("Tuesday 15 January 2030, 2 tasks").let { tap(it.left + 10, it.bottom - 6, hold = true) }
            assertEquals(AddOnDay.DEST to "2030-01-15", stack.top)
            assertTrue(all().toString(), has("Remind me Tue, 15 Jan, 09:00"))
        }
        calendar(day = "2030-01-11") { stack ->
            spot("Friday 11 January").let { tap(it.left + 30, it.center.y, hold = true) } // the name above the buttons is no day
            assertEquals(CalendarFeature.DEST, stack.top.first)
        }
    }

    // ---------- the tip, no connection, turning ----------

    /** `linkTip`: a tap opens the settings of the calendars, the cross hides it for good. */
    @Test fun `without a linked calendar there is a tip, until it is hidden`() {
        val none = PlanTick(fetch = false, setup = { calendars = false })
        calendar(none) {
            assertTrue(has("Wednesday 9 January 2030, Today, 4 tasks"))
            assertTrue("nothing is asked of a server without calendars", none.plan.asked.none { "calendar" in it })
            assertFalse("not on a Tick that has no calendars", has("Link your calendar (Google, Outlook, iCloud)"))
        }
        val unlinked = { PlanTick(setup = { linked = false }).also { it.tick.features.setServerConfig(ServerConfig(flags = mapOf("webLogin" to true, "appSettings" to true, "calendarFeeds" to true))) } }
        calendar(unlinked()) { stack ->
            click("Link your calendar (Google, Outlook, iCloud)")
            assertEquals(Dest.SETTINGS to "group-calendars", stack.top)
            assertTrue(all().toString(), has("All calendars in Tick"))
            back()
            click("Hide this tip")
            assertFalse(has("Link your calendar (Google, Outlook, iCloud)"))
        }
        calendar(unlinked()) { assertFalse("hidden for good", has("Link your calendar (Google, Outlook, iCloud)")) }
        // An older Tick has no settings of calendars for the app: the start of Settings, not a screen that closes at once.
        fresh()
        calendar(PlanTick(setup = { linked = false })) { stack ->
            click("Link your calendar (Google, Outlook, iCloud)")
            assertEquals(Dest.SETTINGS to null, stack.top)
        }
    }

    @Test fun `without a connection the appointments of last time, with a line that says so`() {
        val plan = PlanTick()
        plan.tick.server.offline = true
        runBlocking { plan.tick.repo.calendars.refresh() }
        calendar(plan, dialogs = true) {
            assertTrue(has("No connection. These are the appointments of Wed, 9 Jan, 11:15."))
            assertTrue(has(today))
            click("Agenda")
            assertTrue(has("No connection. These are the appointments of Wed, 9 Jan, 11:15."))
            assertTrue(has("Project review, 15:00–16:00, From your calendar Work"))
            // Ticking works without a connection too, as everywhere in the app.
            place("09:30 Call Sanne about the weekend").let { tap(it.left + 60, it.center.y, hold = true) }
            click("Complete: Call Sanne about the weekend")
            assertNull(plan.find("call"))
            assertTrue(has("Undo: Call Sanne about the weekend"))
        }
    }

    @Test fun `with nothing planned it says so`() {
        calendar(PlanTick(empty = true, setup = { calendars = false })) {
            click("Agenda")
            assertTrue(has("Nothing planned. Tasks with a date show up here."))
            assertTrue(canClick("Show 30 more days"))
        }
    }

    @Test fun `today with only something overdue says that nothing is on it`() {
        val plan = PlanTick(setup = { calendars = false })
        calendar(plan) {
            for (id in listOf("vitamins", "call", "meeting", "plants")) plan.tick.tick(id)
            click("Today")
            assertTrue(all().toString(), has("Overdue") && has("09:00 Pay the energy bill"))
            assertTrue(all().toString(), isHeading("Wednesday 9 January") && has("Nothing on this day.") && canClick("New task on this day"))
        }
    }

    @Test fun `where it is survives turning the phone`() {
        calendar {
            click("Next month")
            click("Monday 4 February 2030, 1 task")
            turn(891)
            assertTrue(has("February 2030") && isHeading("Monday 4 February"))
            assertEquals(true, selected("Monday 4 February 2030, 1 task"))
            click("Agenda")
            click("Next")
            turn(411)
            assertEquals(true, selected("Agenda"))
            assertTrue(isHeading("Friday 8 February"))
            click("Month")
            assertTrue(has("February 2030") && isHeading("Monday 4 February"))
        }
    }

    @Test fun `the week starts on the day of the settings`() {
        calendar(PlanTick(setup = { weekStart = "sun" })) {
            val sunday = place("Sunday 6 January 2030")
            assertTrue(sunday.left < place("Monday 7 January 2030, 1 task").left)
            assertEquals(sunday.top, place("Saturday 12 January 2030, 1 task").top, 1f)
        }
    }

    /** Everything a finger can hit on the bar is large enough, and nothing of it is cut off with the largest text. */
    @Test fun `the buttons keep their room with large text`() {
        for (scale in listOf(1f, 1.5f, 2f)) calendar(fontScale = scale) {
            for (name in listOf("Previous month", "Next month", "Today", "Month", "Agenda")) {
                // The two words stand in one frame of 44 dp, as in the web app (less a part of a pixel).
                assertTrue("$name at $scale: ${place(name)}", place(name).height >= if (name == "Month" || name == "Agenda") 35.5f else 43.5f)
                assertTrue("$name at $scale stays on the screen: ${place(name)}", place(name).right <= 411f)
            }
        }
    }
}
