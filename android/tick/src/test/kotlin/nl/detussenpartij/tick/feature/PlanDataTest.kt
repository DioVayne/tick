package nl.detussenpartij.tick.feature

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.calendar.CalendarLoad
import nl.detussenpartij.tick.core.crash.Shown
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.feature.calendar.AgendaLine
import nl.detussenpartij.tick.feature.calendar.CalendarData
import nl.detussenpartij.tick.feature.calendar.CalendarFrame
import nl.detussenpartij.tick.feature.calendar.CalendarMode
import nl.detussenpartij.tick.feature.calendar.CalendarModel
import nl.detussenpartij.tick.feature.calendar.CalendarView
import nl.detussenpartij.tick.feature.manager.ListLine
import nl.detussenpartij.tick.feature.manager.ManagerData
import nl.detussenpartij.tick.feature.manager.ManagerPage
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.PlanTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The two state holders, [CalendarData] and [ManagerData], on the app's real data layer and sync against a small Tick
 * server in memory ([PlanTick]): what the screens are given, and when they are given something new.
 *
 * [CalendarData] is what `render` in public/calendarview.js reads together (the open tasks, `calendarOn` and the
 * appointments of public/agenda.js); [ManagerData] is `buildPage` and `staleShown` in public/manager.js. The sums
 * behind them have their own tests (CalendarLogicTest, ManagerLogicTest, and `:logic` after test/calendar.test.ts,
 * test/agenda.test.ts and test/review.test.ts).
 */
class PlanDataTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val month = CalendarView(CalendarMode.Month)
    private val agenda = CalendarView(CalendarMode.Agenda, days = 1)
    private val today = LocalDate.of(2030, 1, 9)

    @After fun stop() = scope.cancel()

    private fun calendar(plan: PlanTick): CalendarData {
        val t = plan.tick
        return CalendarData(t.repo, t.actions.ticks, { NOW }, "en", Dispatchers.Unconfined)
    }

    /** Everything [flow] gives from now on, as a screen that stays open sees it. */
    private fun <T> seen(flow: Flow<T>): List<T> = ArrayList<T>().also { all -> scope.launch { flow.collect { all += it } } }

    /** The screens of the Calendar, when it can be worked out (it can, in every test but the one that says so). */
    private fun CalendarData.models(view: Flow<CalendarView>): Flow<CalendarModel> = model(view).map { (it as Shown.Ready).value }

    /** What stands in the agenda, without the names of the days and what is overdue. */
    private fun CalendarModel.titles(): List<String> = lines.mapNotNull { if (it is AgendaLine.OfTask) it.task.title.takeIf { _ -> it.date == null } else (it as? AgendaLine.OfEvent)?.event?.title }
    private fun CalendarModel.overdue(): List<String> = lines.mapNotNull { (it as? AgendaLine.OfTask)?.takeIf { t -> t.date != null }?.task?.title }

    // ---------- the Calendar ----------

    /**
     * Whatever fails while the Calendar is worked out (here what was ticked a moment ago, and the clock), the screen
     * gets that to show and the app goes on. Also for an error of the code itself: a class that could not be made is
     * what stopped the app when a pattern in `:logic` was one Android refuses.
     */
    @Test fun `a Calendar that cannot be worked out is a failure to show, not the end of the app`() = runBlocking {
        val t = PlanTick().tick
        val view = MutableStateFlow(month)
        for (error in listOf(IllegalStateException("a sum"), ExceptionInInitializerError(IllegalArgumentException("a pattern")), NoClassDefFoundError("Js"), StackOverflowError())) {
            val broken = CalendarData(t.repo, flow { throw error }, { NOW }, "en", Dispatchers.Unconfined)
            // (With assertions on, as in a test, coroutines hand over a copy of the error with the place it was caught.)
            assertEquals(error.javaClass, (broken.model(view).first() as Shown.Failed).error.javaClass)
            // The month can still be drawn: it does not need what failed.
            assertTrue(broken.frame.first() is Shown.Ready)
        }
        val noClock = CalendarData(t.repo, t.actions.ticks, { error("no clock") }, "en", Dispatchers.Unconfined)
        assertTrue(noClock.frame.first() is Shown.Failed)
        assertTrue(noClock.model(view).first() is Shown.Failed)
        // Collected anew (what "Try again" does) with what works again, it is there.
        assertTrue(calendar(PlanTick()).model(view).first() is Shown.Ready)
    }

    @Test fun `the Calendar starts from what the phone has - the day it is, the month and the agenda`() = runBlocking {
        val data = calendar(PlanTick())
        assertEquals(CalendarFrame(today, WeekStart.MON, ZoneId.of("Europe/Amsterdam")), (data.frame.first() as Shown.Ready).value)
        val m = data.models(MutableStateFlow(agenda)).first()
        assertEquals(today to today, m.today to m.from)
        assertEquals("Wednesday 9 January", m.lines.filterIsInstance<AgendaLine.Head>().last().title)
        assertEquals(listOf("Pay the energy bill"), m.overdue())
        assertEquals(
            listOf("Working from home", "Take the vitamins", "Call Sanne about the weekend", "Prepare the team meeting", "Project review", "Water the plants", "Choir rehearsal"),
            m.titles(),
        )
        assertTrue(m.loaded && m.linked)
        assertEquals(NOW, m.fetchedAt)
        assertEquals(listOf("Work", "Family", "Holidays"), m.legend.map { it.source.name })
        assertTrue(m.tray.isEmpty())
        val cells = data.models(MutableStateFlow(month)).first().cells
        assertEquals(4 to 3, cells.getValue(today).let { it.tasks to it.events })
        assertEquals(1 to 1, cells.getValue(LocalDate.of(2030, 1, 10)).let { it.tasks to it.events })
    }

    @Test fun `another day or month gives a new screen, the same view does not`() {
        val view = MutableStateFlow(agenda)
        val plan = PlanTick()
        val models = seen(calendar(plan).models(view))
        assertEquals(1, models.size)
        view.value = agenda.copy(from = LocalDate.of(2030, 1, 10))
        assertEquals(2, models.size)
        assertEquals(listOf("Take the vitamins", "Dentist"), models.last().titles())
        assertTrue(models.last().overdue().isEmpty())
        view.value = month
        assertEquals(3, models.size)
        view.value = month.copy(month = YearMonth.of(2030, 4))
        assertEquals(4, models.size)
        assertEquals(1, models.last().cells.getValue(LocalDate.of(2030, 4, 15)).tasks)
        assertNull(models[2].cells[LocalDate.of(2030, 4, 15)])
        // Fetching again what the phone already has changes nothing on the screen.
        runBlocking {
            plan.tick.repo.refresh()
            plan.tick.repo.calendars.refresh()
        }
        assertEquals(4, models.size)
    }

    @Test fun `a tick moves a task to the tray, Undo brings it back`() {
        val plan = PlanTick()
        val data = calendar(plan)
        val models = seen(data.models(MutableStateFlow(agenda)))
        val months = seen(data.models(MutableStateFlow(month)))
        plan.tick.tick("call")
        assertFalse("Call Sanne about the weekend" in models.last().titles())
        assertEquals(listOf("Call Sanne about the weekend"), models.last().tray.map { it.title })
        assertEquals(3, months.last().cells.getValue(today).tasks)
        plan.tick.actions.undo("call")
        assertTrue("Call Sanne about the weekend" in models.last().titles())
        assertTrue(models.last().tray.isEmpty())
    }

    /** `calendarOn` in public/agenda.js: appointments the phone kept count only while this Tick has linked calendars. */
    @Test fun `appointments count only while the Tick has linked calendars`() {
        val plan = PlanTick()
        val data = calendar(plan)
        val models = seen(data.models(MutableStateFlow(agenda)))
        val months = seen(data.models(MutableStateFlow(month)))
        assertEquals(3, months.last().cells.getValue(today).events)
        // The administrator turned linked calendars off: the kept appointments are not shown any more.
        plan.plan.calendars = false
        runBlocking { plan.tick.repo.refresh() }
        assertEquals(0, months.last().cells.getValue(today).events)
        assertEquals(listOf("Take the vitamins", "Call Sanne about the weekend", "Prepare the team meeting", "Water the plants"), models.last().titles())
        assertFalse(models.last().linked)
        assertEquals(CalendarLoad.OFF, runBlocking { plan.tick.repo.calendars.refresh() })
    }

    @Test fun `without a connection the Calendar shows the tasks and the appointments of last time`() = runBlocking {
        val plan = PlanTick()
        plan.tick.server.offline = true
        assertEquals(CalendarLoad.OFFLINE, plan.tick.repo.calendars.refresh())
        val m = calendar(plan).models(MutableStateFlow(agenda.copy(from = LocalDate.of(2030, 1, 10)))).first()
        assertEquals(listOf("Take the vitamins", "Dentist"), m.titles())
        assertEquals(NOW, m.fetchedAt)
        assertEquals(CalendarLoad.OFFLINE, plan.tick.repo.calendars.lastLoad.value)
        // A phone that never reached the server: the tasks it has, no appointments, not "loaded".
        val never = PlanTick(fetch = false, setup = { linked = true })
        never.tick.server.offline = true
        val first = calendar(never).models(MutableStateFlow(month)).first()
        assertFalse(first.loaded)
        assertEquals(0, first.cells.getValue(today).events)
        assertEquals(4, first.cells.getValue(today).tasks)
    }

    // ---------- Tidy up ----------

    @Test fun `Tidy up counts the old tasks of the phone, the one seen longest ago first`() = runBlocking {
        val page = ManagerData(PlanTick().tick.repo, { NOW }, Dispatchers.Unconfined).page.first()
        assertEquals(listOf("birthday", "shopping", "parcel"), page.stale)
        assertEquals(30 to 90, page.newDays to page.seenDays)
        assertEquals(
            listOf(ListLine("Inbox", "list-Inbox", 1, true), ListLine("Groceries", "list-Groceries", 1, true), ListLine("Home", "list-Home", 1, true), ListLine("Work", "list-Work", 0, true)),
            page.lists,
        )
    }

    @Test fun `a task that was looked at, a list that is left alone and other day settings change the page`() {
        val plan = PlanTick(fetch = false, setup = { keyMayChange = true })
        val repo = plan.tick.repo
        val pages: List<ManagerPage> = seen(ManagerData(repo, { NOW }, Dispatchers.Unconfined).page)
        assertEquals(1, pages.size)
        runBlocking { repo.review.markReviewed("birthday") }
        assertEquals(listOf("shopping", "parcel"), pages.last().stale)
        assertEquals(listOf("POST /api/tasks/birthday/reviewed"), plan.plan.asked)

        assertTrue(runBlocking { repo.review.setListIncluded("list-Groceries", false) } is Online.Ok)
        assertEquals(listOf("parcel"), pages.last().stale)
        // The row still says what including it would bring.
        assertEquals(ListLine("Groceries", "list-Groceries", 1, false), pages.last().lists.first { it.name == "Groceries" })

        assertTrue(runBlocking { repo.review.saveDays(newDays = 45) } is Online.Ok)
        assertEquals(emptyList<String>(), pages.last().stale)
        assertEquals(45, pages.last().newDays)
        // Nothing new on the screen when the server says the same again.
        val before = pages.size
        runBlocking { repo.refresh() }
        assertEquals(before, pages.size)
    }

    @Test fun `Tidy up works from the phone's own data without a connection`() {
        val plan = PlanTick(fetch = false)
        plan.tick.server.offline = true
        val repo = plan.tick.repo
        val pages = seen(ManagerData(repo, { NOW }, Dispatchers.Unconfined).page)
        assertEquals(listOf("birthday", "shopping", "parcel"), pages.last().stale)
        runBlocking { repo.review.markReviewed("birthday") }
        assertEquals(listOf("shopping", "parcel"), pages.last().stale)
        assertTrue(plan.plan.asked.isEmpty())
        // The settings need the server, as in the web app.
        assertEquals(Online.Offline, runBlocking { repo.review.setListIncluded("list-Groceries", false) })
        assertEquals(Online.Offline, runBlocking { repo.review.saveDays(newDays = 45) })
        assertEquals(30, pages.last().newDays)
        // Sent as soon as the server is there again.
        plan.tick.server.offline = false
        runBlocking { repo.refresh() }
        assertEquals(setOf("birthday"), plan.plan.reviewed.keys)
        assertEquals(listOf("shopping", "parcel"), pages.last().stale)
    }
}
