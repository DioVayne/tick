package nl.detussenpartij.tick.ui

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.PlanServer
import nl.detussenpartij.tick.screenshots.PlanTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/**
 * The Calendar and Tidy up in the whole app on a (Robolectric) screen, with the app's real texts, shell, data layer
 * and sync, against a small Tick server in memory ([PlanServer]): what a tap does, on the screen and on the server.
 * What the rules decide is tested without a screen (CalendarLogicTest, ManagerLogicTest, `:core`, `:logic`); how it
 * looks in PlanScreenshotTest.
 *
 * A tap here is the action a screen reader would do on the element with that name: it finds the element by what it
 * says, so the tests also hold the two screens to their labels (a day of the month says its date and what is on it).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanFlowTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val webOnly = "For now this can only be changed in Tick in your browser."
    private val intro = "You go through old tasks one by one. You decide what happens to each."

    /** The time on the phone. */
    private var now = NOW

    @Before fun fresh() {
        // What the two features keep on the phone itself: nothing yet.
        val app = RuntimeEnvironment.getApplication()
        for (name in listOf("tick.manager", "tick.calendar")) app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        ShadowToast.reset()
    }

    private fun PlanTick.open(): List<Task> = runBlocking { tick.repo.openTasks.first() }
    private fun PlanTick.find(id: String): Task? = open().firstOrNull { it.id == id }

    // ── The Calendar ──

    @Test fun `the Calendar - an appointment of several days says when it starts, goes on and ends`() {
        stage(PlanTick()) {
            tab("Calendar")
            for ((day, time) in listOf("Tuesday 22 January 2030, 1 task" to "from 14:00", "Wednesday 23 January 2030, 2 tasks" to "All day", "Thursday 24 January 2030, 1 task" to "until 11:00")) {
                click("$day, 1 appointment")
                assertTrue("$day", has("Workshop week, $time, From your calendar Work"))
            }
        }
    }

    @Test fun `the Calendar - pick a day, tick a task and take it back`() {
        val plan = PlanTick()
        stage(plan) {
            tab("Calendar")
            assertTrue(has("January 2030"))
            // A day says its date and what is on it.
            assertTrue(isSelected("Wednesday 9 January 2030, Today, 4 tasks, 3 appointments"))
            assertTrue(has("Tuesday 1 January 2030, 1 appointment"))
            assertTrue(has("Thursday 3 January 2030"))
            assertTrue(has("Overdue"))
            assertTrue(has("Wednesday 9 January"))
            assertTrue(has("Working from home, All day, not busy, From your calendar Work"))

            // Another day: the coming time of the daily task (not to tick from here) and an appointment.
            click("Thursday 10 January 2030, 1 task, 1 appointment")
            assertTrue(isSelected("Thursday 10 January 2030, 1 task, 1 appointment"))
            assertFalse(isSelected("Wednesday 9 January 2030, Today, 4 tasks, 3 appointments"))
            assertTrue(has("Thursday 10 January"))
            assertFalse(has("Overdue"))
            assertTrue(has("Dentist, 09:00–09:45, From your calendar Family"))
            assertTrue(has("Complete: Take the vitamins"))
            assertFalse("a coming time of a repeating task is not ticked from here", canClick("Complete: Take the vitamins"))
            assertFalse(has("Complete: Call Sanne about the weekend"))

            // Back to today with the button, and tick a task: gone from the day, with Undo in the tray.
            click("Today")
            assertTrue(isSelected("Wednesday 9 January 2030, Today, 4 tasks, 3 appointments"))
            click("Complete: Call Sanne about the weekend")
            assertNull(plan.find("call"))
            assertFalse(has("Complete: Call Sanne about the weekend"))
            assertTrue(has("Wednesday 9 January 2030, Today, 3 tasks, 3 appointments"))
            click("Undo: Call Sanne about the weekend")
            assertNotNull(plan.find("call"))
            assertTrue(has("Complete: Call Sanne about the weekend"))
            assertTrue(has("Wednesday 9 January 2030, Today, 4 tasks, 3 appointments"))

            // A repeating task stays on its day as ticked, and moves on to tomorrow.
            click("Complete: Take the vitamins")
            assertTrue(has("Undo: Take the vitamins"))
            assertEquals(LocalDate.of(2030, 1, 10), plan.find("vitamins")!!.remindAt!!.atZone(zone).toLocalDate())

            // Back leaves the Calendar for the task screen it was opened from.
            back()
            assertFalse(has("January 2030"))
            assertTrue(canTab("Calendar"))
        }
    }

    @Test fun `the Calendar - other months with the arrows, and Today brings the month back`() {
        stage(PlanTick(), Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST)) {
            click("Next month")
            assertTrue(has("February 2030"))
            assertTrue("the daily task on every coming day", has("Monday 4 February 2030, 1 task"))
            assertFalse(has("Thursday 10 January 2030, 1 task, 1 appointment"))
            // The chosen day stays the chosen day: the agenda under the month does not change with the arrows.
            assertTrue(has("Wednesday 9 January"))
            click("Monday 4 February 2030, 1 task")
            assertTrue(has("Monday 4 February"))
            click("Previous month")
            click("Previous month")
            assertTrue(has("December 2029"))
            click("Today")
            assertTrue(has("January 2030"))
            assertTrue(isSelected("Wednesday 9 January 2030, Today, 4 tasks, 3 appointments"))
        }
    }

    @Test fun `the Calendar - what is old when the app comes back is asked again`() {
        val plan = PlanTick()
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST)) {
            fun asked() = plan.plan.asked.count { it == "POST /api/calendar/refresh" }
            val before = asked()
            away { now += Calendars.STALE_MS - 1 }
            assertEquals("not old yet", before, asked())
            away { now += 1 }
            assertEquals(before + 1, asked())
        }
    }

    @Test fun `the Calendar - asks again now and then, but not while the app is away`() {
        val plan = PlanTick()
        // On the main thread, where a test can let a quarter of an hour pass.
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST), on = Handler(Looper.getMainLooper()).asCoroutineDispatcher()) {
            fun asked() = plan.plan.events
            val before = asked()
            pass(Calendars.STALE_MS)
            assertEquals(before + 1, asked())
            pass(Calendars.STALE_MS)
            assertEquals(before + 2, asked())
            away { pass(4 * Calendars.STALE_MS) }
            assertEquals(before + 2, asked())
            pass(Calendars.STALE_MS)
            assertEquals("and on the screen it goes on", before + 3, asked())
        }
    }

    @Test fun `the Calendar - an appointment explains itself, and - does not count as busy - needs a server that takes it`() {
        // The server of today takes this from the web app only: the app says so.
        val today = PlanTick()
        stage(today, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-11")) {
            assertTrue(has("Friday 11 January"))
            click("Lunch with Alex, 12:30–13:30, From your calendar Work")
            assertTrue(has("Lunch with Alex"))
            click("Doesn't count as busy")
            assertEquals(webOnly, ShadowToast.getTextOfLatestToast())
            assertTrue("PUT /api/calendar/free" in today.plan.asked)
            assertTrue(has("Lunch with Alex, 12:30–13:30, From your calendar Work"))

            // An appointment of an informational calendar only explains.
            click("Tuesday 1 January 2030, 1 appointment")
            click("New Year's Day, All day, for info, From your calendar Holidays")
            assertFalse(has("Doesn't count as busy"))
            click("Close")
            assertFalse(has("Close"))
        }

        ShadowToast.reset()
        val later = PlanTick(setup = { keyMayChange = true })
        stage(later, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-11")) {
            click("Lunch with Alex, 12:30–13:30, From your calendar Work")
            click("Doesn't count as busy")
            assertEquals("\"Lunch with Alex\" no longer counts as busy", ShadowToast.getTextOfLatestToast())
            assertTrue("Lunch with Alex" in later.plan.freeTitles)
            assertTrue(has("Lunch with Alex, 12:30–13:30, not busy, From your calendar Work"))
            // And back again.
            click("Lunch with Alex, 12:30–13:30, not busy, From your calendar Work")
            click("Counts as busy again")
            assertEquals("\"Lunch with Alex\" counts as busy again", ShadowToast.getTextOfLatestToast())
            assertTrue(has("Lunch with Alex, 12:30–13:30, From your calendar Work"))
        }
    }

    @Test fun `the Calendar - on a Tick that takes it from the app, an older login is asked to log in again and the app's own key changes it`() {
        // Q-95, milestone 6A. An older login (or a pasted key): the line and the app's "log in again", not a button that would be refused.
        val old = PlanTick(setup = { appSettings = true; keyMayChange = true })
        stage(old, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-11")) {
            click("Lunch with Alex, 12:30–13:30, From your calendar Work")
            assertTrue(has("Log in again to change this."))
            assertFalse(has("Doesn't count as busy"))
            assertTrue(canClick("Log in again"))
            assertFalse("PUT /api/calendar/free" in old.plan.asked)
            // An appointment that only explains has nothing to change: no line either.
            click("Close")
            click("Tuesday 1 January 2030, 1 appointment")
            click("New Year's Day, All day, for info, From your calendar Holidays")
            assertFalse(has("Log in again to change this."))
            click("Close")
            // The button opens the app's own login for this Tick.
            click("Friday 11 January 2030, 1 task, 1 appointment")
            click("Lunch with Alex, 12:30–13:30, From your calendar Work")
            click("Log in again")
            assertFalse("the question closed", has("Log in again to change this."))
            assertFalse("the login screen is on top of the Calendar: ${says("Friday 11 January")}", has("Friday 11 January"))
        }

        ShadowToast.reset()
        val app = PlanTick(kind = Account.KIND_APP, setup = { appSettings = true; keyMayChange = true })
        stage(app, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-11")) {
            click("Lunch with Alex, 12:30–13:30, From your calendar Work")
            assertFalse(has("Log in again to change this."))
            click("Doesn't count as busy")
            assertEquals("\"Lunch with Alex\" no longer counts as busy", ShadowToast.getTextOfLatestToast())
            assertTrue("Lunch with Alex" in app.plan.freeTitles)
        }
    }

    @Test fun `the Calendar - a Tick without linked calendars shows the tasks alone, and the tip can be hidden`() {
        val none = PlanTick(fetch = false, setup = { calendars = false })
        stage(none, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST)) {
            assertTrue(has("Wednesday 9 January 2030, Today, 4 tasks"))
            assertTrue(has("Complete: Call Sanne about the weekend"))
            assertFalse(has("Link your calendar (Google, Outlook, iCloud)"))
            assertTrue("nothing is asked of a server without calendars", none.plan.asked.none { "calendar" in it })
        }
        // Calendars exist on this Tick, but nobody linked one: the tip, until it is hidden.
        val unlinked = PlanTick(setup = { linked = false })
        stage(unlinked, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-03")) {
            assertTrue(has("Nothing on this day."))
            assertTrue(has("Link your calendar (Google, Outlook, iCloud)"))
            click("Hide this tip")
            assertFalse(has("Link your calendar (Google, Outlook, iCloud)"))
        }
        stage(PlanTick(setup = { linked = false }), Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-03")) {
            assertFalse("hidden for good", has("Link your calendar (Google, Outlook, iCloud)"))
        }
    }

    @Test fun `the Calendar - without a connection the appointments of last time, a line that says so, and ticking still works`() {
        val plan = PlanTick()
        plan.tick.server.offline = true
        runBlocking { plan.tick.repo.calendars.refresh() }
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST, "2030-01-10")) {
            assertTrue(has("Dentist, 09:00–09:45, From your calendar Family"))
            assertTrue(has("No connection. These are the appointments of Wed 9 Jan, 11:15."))
            click("Today")
            click("Complete: Call Sanne about the weekend")
            assertNull(plan.find("call"))
            assertTrue(has("Undo: Call Sanne about the weekend"))
        }
    }

    // ── Tidy up ──

    @Test fun `Tidy up - a round of three cards - schedule, delete and move to top`() {
        val plan = PlanTick()
        val billAt = plan.find("bill")!!.position
        stage(plan) {
            // The bar says how many tasks are old.
            tab("Tidy up: 3 old tasks")
            assertTrue(has(intro))
            assertTrue(has("3 tasks have not been looked at in a while"))
            click("Start tidying up")

            // The round is over the whole app: no bar, nothing of the page under it.
            assertTrue(has("1 of 3"))
            assertFalse(has("More"))
            assertFalse(has("Tidy up: 3 old tasks"))
            assertFalse(has("Start tidying up"))
            // The one not looked at longest first.
            assertTrue(has("Plan Sam's birthday: order the cake, send the invitations and think of a present"))
            assertTrue(has("Not looked at for 4 months"))

            // Schedule: the picker for a day and a time. Cancel leaves the card; Done goes on.
            click("Schedule")
            click("Cancel")
            assertTrue(has("1 of 3"))
            click("Schedule")
            click("Tomorrow")
            click("Done")
            assertTrue(has("2 of 3"))
            assertEquals(LocalDate.of(2030, 1, 10), plan.find("birthday")!!.remindAt!!.atZone(zone).toLocalDate())

            // Delete: to the trash with its subtasks, with Undo at the bottom.
            assertTrue(has("Weekly shopping"))
            assertTrue(has("Not looked at for 7 weeks"))
            assertTrue(says("Check the list on the fridge first.") != null)
            click("Delete")
            assertTrue(has("3 of 3"))
            assertNull(plan.find("shopping"))
            assertNull(plan.find("milk"))
            assertTrue(has("Deleted."))
            assertTrue(canClick("Undo: Weekly shopping"))

            // Move to top: above the other tasks of its list.
            assertTrue(has("Pick up the parcel"))
            click("Move to top")
            assertTrue(plan.find("parcel")!!.position < billAt)

            // The summary, and back to the list the round was started from.
            assertTrue(has("Done tidying up"))
            assertTrue(has("1 scheduled, 1 moved to top, 1 deleted, 0 left as is"))
            assertFalse(has("More"))
            click("Back to your list")
            assertFalse(has("Done tidying up"))
            assertFalse(has("Start tidying up"))
            assertTrue(has("More"))
            // Nothing old is left: the bar entry has no number any more.
            assertFalse(has("Tidy up: 3 old tasks"))
            tab("Tidy up")
            assertTrue(has("All caught up"))
            assertFalse(has("Start tidying up"))
            // The first-time sentence stays for this session, as in the web app (`introShown`).
            assertTrue(has(intro))
        }
        // What the server heard: looked at (not the deleted one), the new time, the trash, the new place.
        assertEquals(setOf("birthday", "parcel"), plan.plan.reviewed.keys)
        val asked = plan.plan.asked
        assertTrue(asked.toString(), "PATCH /api/tasks/birthday" in asked && "DELETE /api/tasks/shopping" in asked && "PATCH /api/tasks/parcel" in asked)
        assertFalse("POST /api/tasks/shopping/reviewed" in asked)
    }

    @Test fun `Tidy up - leave it, a task that went away meanwhile is passed over, and Stop`() {
        val plan = PlanTick()
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            click("Start tidying up")
            click("Leave it")
            assertTrue(has("2 of 3"))
            assertTrue(has("Weekly shopping"))
            assertEquals(setOf("birthday"), plan.plan.reviewed.keys)
            assertNull("leaving it changes nothing else", plan.find("birthday")!!.remindAt)

            // Ticked somewhere else while its card is up: the next card, without counting.
            plan.tick.tick("shopping")
            settle()
            assertTrue(has("3 of 3"))
            assertTrue(has("Pick up the parcel"))

            // Stop: back on the start page; what was chosen stays chosen.
            click("Stop")
            assertFalse(has("3 of 3"))
            assertTrue(has("1 task has not been looked at in a while"))
            assertTrue(has("More"))
            assertTrue(has("Tidy up: 1 old task"))

            // The phone's back gesture closes a round too.
            click("Start tidying up")
            assertTrue(has("1 of 1"))
            back()
            assertFalse(has("1 of 1"))
            assertTrue(has("Start tidying up"))
            back()
            assertFalse(has("Start tidying up"))
        }
    }

    @Test fun `Tidy up - a round works without a connection, and is sent later`() {
        val plan = PlanTick()
        plan.tick.server.offline = true
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertTrue(has("3 tasks have not been looked at in a while"))
            click("Start tidying up")
            click("Leave it")
            click("Leave it")
            click("Move to top")
            assertTrue(has("0 scheduled, 1 moved to top, 0 deleted, 2 left as is"))
            click("Back to your list")
            // Looked at on the phone already: nothing is old any more.
            assertTrue(canTab("Tidy up"))
            assertFalse(has("Tidy up: 3 old tasks"))
        }
        assertEquals(emptySet<String>(), plan.plan.reviewed.keys)
        plan.tick.server.offline = false
        runBlocking { plan.tick.repo.refresh() }
        assertEquals(setOf("birthday", "shopping", "parcel"), plan.plan.reviewed.keys)
    }

    @Test fun `Tidy up - a list is left alone with its switch`() {
        val plan = PlanTick()
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertTrue(has(intro))
            assertTrue(isOn("Groceries", "1 old", "Include"))
            click("Groceries", "Include")
            assertEquals(setOf("Groceries"), plan.plan.skipped)
            assertFalse(isOn("Groceries", "1 old", "Include"))
            assertTrue("the row still says what including it would bring", has("2 tasks have not been looked at in a while"))
            assertTrue(has("Tidy up: 2 old tasks"))
            // The round leaves that list alone.
            click("Start tidying up")
            assertTrue(has("1 of 2"))
            click("Stop")
            click("Groceries", "Include")
            assertEquals(emptySet<String>(), plan.plan.skipped)
            assertTrue(has("3 tasks have not been looked at in a while"))
        }
        // Without a connection the switch goes back, and the page says why.
        val offline = PlanTick()
        offline.tick.server.offline = true
        stage(offline, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertFalse("the sentence about Tidy up only the first time", has(intro))
            click("Groceries", "Include")
            assertEquals("Saving failed: Can only be changed while online", ShadowToast.getTextOfLatestToast())
            assertTrue(isOn("Groceries", "1 old", "Include"))
        }
    }

    @Test fun `Tidy up - the number of days is saved when the field is left, by a server that takes it`() {
        val newDays = "A new task is old after (days)"
        // The server of today takes settings from the web app only: the old number comes back, with a sentence.
        val today = PlanTick()
        stage(today, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertEquals("30", typed(newDays))
            type(newDays, "45")
            assertEquals(webOnly, ShadowToast.getTextOfLatestToast())
            assertEquals("30", typed(newDays))
            assertEquals(30, today.plan.newDays)
            // Not a number of days: nothing is asked of the server.
            val before = today.plan.asked.size
            type(newDays, "0")
            assertEquals("Saving failed: The number of days must be a whole number from 1 to 365", ShadowToast.getTextOfLatestToast())
            assertEquals("30", typed(newDays))
            assertEquals(before, today.plan.asked.size)
        }

        ShadowToast.reset()
        val later = PlanTick(setup = { keyMayChange = true })
        stage(later, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertTrue(has("3 tasks have not been looked at in a while"))
            type(newDays, "45")
            assertEquals("Saved", ShadowToast.getTextOfLatestToast())
            assertEquals(45, later.plan.newDays)
            assertEquals("45", typed(newDays))
            // The parcel (made 39 days ago) is not old any more.
            assertTrue(has("2 tasks have not been looked at in a while"))
            assertTrue(has("Tidy up: 2 old tasks"))
        }
    }

    @Test fun `Tidy up - on a Tick that takes it from the app, an older login sees the days and is asked to log in again, the app's own key saves them`() {
        val newDays = "A new task is old after (days)"
        val seenDays = "A task you looked at is old again after (days)"
        // Q-95, milestone 6A. An older login (or a pasted key): the fields only show.
        val old = PlanTick(setup = { appSettings = true; keyMayChange = true })
        stage(old, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertTrue(has("Log in again to change this."))
            assertTrue(has("What you changed on this phone is sent first."))
            assertTrue(canClick("Log in again"))
            assertEquals("30", shown(newDays))
            assertEquals("90", shown(seenDays))
            assertFalse(canType(newDays))
            assertFalse(canType(seenDays))
            assertFalse("PATCH /api/settings" in old.plan.asked)
            // The rest of the screen works as always.
            assertTrue(has("3 tasks have not been looked at in a while"))
        }

        ShadowToast.reset()
        val app = PlanTick(kind = Account.KIND_APP, setup = { appSettings = true; keyMayChange = true })
        stage(app, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            assertFalse(has("Log in again to change this."))
            assertTrue(canType(newDays))
            type(newDays, "45")
            assertEquals("Saved", ShadowToast.getTextOfLatestToast())
            assertEquals(45, app.plan.newDays)
        }
    }

    // ── Both ──

    @Test fun `the chosen day and the place in a round survive turning the phone`() {
        val plan = PlanTick()
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST)) {
            click("Next month")
            click("Monday 4 February 2030, 1 task")
            turn()
            assertTrue(has("February 2030"))
            assertTrue(isSelected("Monday 4 February 2030, 1 task"))
            assertTrue(has("Monday 4 February"))
        }
        stage(plan, Screen.Destination(Dest.TODAY), Screen.Destination(ManagerFeature.DEST)) {
            click("Start tidying up")
            click("Leave it")
            assertTrue(has("2 of 3"))
            turn()
            assertTrue(has("2 of 3"))
            assertTrue(has("Weekly shopping"))
            assertFalse("still over the whole app", has("More"))
            // The picker of Schedule stays open too.
            click("Schedule")
            turn()
            click("Cancel")
            click("Leave it")
            turn()
            assertTrue(has("3 of 3"))
            click("Leave it")
            assertTrue(has("0 scheduled, 0 moved to top, 0 deleted, 3 left as is"))
            turn()
            assertTrue(has("0 scheduled, 0 moved to top, 0 deleted, 3 left as is"))
            click("Back to your list")
            assertFalse(has("Done tidying up"))
        }
        assertEquals(setOf("birthday", "shopping", "parcel"), plan.plan.reviewed.keys)
    }

    @Test fun `a Tick with the Tickmanager off has no Tidy up, the Calendar stays`() {
        val plan = PlanTick(setup = { tickmanager = false })
        // As the app does when it starts (TickApp): what the server says reaches the features.
        plan.tick.features.setServerConfig(runBlocking { plan.tick.repo.serverConfig.first() })
        stage(plan) {
            assertFalse(canTab("Tidy up"))
            assertFalse(has("Tidy up: 3 old tasks"))
            assertTrue(canTab("Calendar"))
        }
    }

    @Test fun `both screens speak Dutch`() {
        stage(PlanTick("nl"), Screen.Destination(Dest.TODAY), Screen.Destination(CalendarFeature.DEST), lang = "nl") {
            assertTrue(has("Januari 2030"))
            assertTrue(has("woensdag 9 januari 2030, Vandaag, 4 taken, 3 afspraken"))
            assertTrue(has("donderdag 10 januari 2030, 1 taak, 1 afspraak"))
            assertTrue(has("Thuiswerken, Hele dag, niet bezet, Uit je agenda Werk"))
            tab("Opruimen: 3 oude taken")
            assertTrue(has("3 taken zijn al een tijd niet bekeken"))
            click("Opruimen starten")
            assertTrue(has("1 van 3"))
            assertTrue(has("4 maanden niet bekeken"))
            click("Laten staan")
            assertTrue(has("7 weken niet bekeken"))
        }
    }

    /** The app's shell on the screens of [stack] (the last one on top) of [plan], nothing moving; [act] taps and looks. */
    private fun stage(plan: PlanTick, vararg stack: Screen.Destination = arrayOf(Screen.Destination(Dest.TODAY)), lang: String = "en", on: CoroutineDispatcher = Dispatchers.Unconfined, act: Stage.() -> Unit) {
        RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-notnight-420dpi")
        val tick = plan.tick
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + on + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        // The back stack outlives the activity here; in the app its own saver brings it back (BackStackTest).
        val backStack = BackStack(stack.first()).also { s -> stack.drop(1).forEach { s.push(it) } }
        Host.recomposer = recomposer
        Host.content = {
            TickTheme {
                CompositionLocalProvider(LocalMotion provides false, LocalClock provides { now }, LocalWorkDispatcher provides Dispatchers.Unconfined) {
                    TickLocals(tick.features, tick.repo, tick.actions, tick.look, tick.listActions) {
                        Shell(tick.features, backStack, remember { DrawerState(DrawerValue.Closed) })
                    }
                }
            }
        }
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            Stage(controller, frames).apply {
                settle()
                act()
            }
        } finally {
            controller.pause().stop().destroy()
            recomposer.cancel()
            scope.cancel()
            Host.content = {}
        }
    }

    /** The activity of a test. It draws the screen again when it is made again: the phone was turned ([Stage.turn]). */
    class Host : ComponentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContent(recomposer) { content() }
        }

        companion object {
            lateinit var recomposer: Recomposer
            var content: @Composable () -> Unit = {}
        }
    }

    /** The screen of one test, with its dialogs: the elements by what they say, as a screen reader finds them. */
    private class Stage(private val controller: ActivityController<Host>, private val frames: BroadcastFrameClock) {
        private val activity: ComponentActivity get() = controller.get()
        private var frame = 0L

        /**
         * Lets the screen come to rest: changed state, a frame, what the main thread still has to do, and the layout
         * (nothing draws here, and it is drawing that lays a changed screen out and composes the rows of a list).
         */
        fun settle() = repeat(12) {
            Snapshot.sendApplyNotifications()
            frame += 16_000_000
            frames.sendFrame(frame)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            roots().forEach { it.measureAndLayoutForTest() }
            Thread.sleep(1)
        }

        /** The clock of the main thread goes on by [ms]. */
        fun pass(ms: Long) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
            settle()
        }

        /** The app goes to the background, [meanwhile] happens, and it comes back. */
        fun away(meanwhile: () -> Unit) {
            controller.pause().stop()
            settle()
            meanwhile()
            controller.restart().resume()
            settle()
        }

        private fun roots(view: View): List<RootForTest> =
            (if (view is RootForTest) listOf(view) else emptyList()) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { roots(group.getChildAt(it)) } } ?: emptyList())

        /** Every window of the app: the activity and a dialog over it. */
        private fun roots(): List<RootForTest> = (WindowInspector.getGlobalWindowViews() + activity.window.decorView).distinct().flatMap(::roots)

        private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }

        private fun SemanticsNode.says(): List<String> =
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)

        private fun named(vararg names: String): List<SemanticsNode> = nodes().filter { node -> node.says().let { said -> names.all { it in said } } }

        private fun SemanticsNode.clickable(): Boolean = config.getOrNull(SemanticsActions.OnClick) != null && config.getOrNull(SemanticsProperties.Disabled) == null

        private fun SemanticsNode.isTab(): Boolean = config.getOrNull(SemanticsProperties.Role) == Role.Tab

        private fun screen(): String = nodes().flatMap { it.says() }.toString()

        /** Is there an element that says [name]? */
        fun has(name: String): Boolean = named(name).isNotEmpty()

        /** The first thing on the screen that starts with [start], whole. */
        fun says(start: String): String? = nodes().flatMap { it.says() }.firstOrNull { it.startsWith(start) }

        /** Can the element that says [name] be tapped? */
        fun canClick(name: String): Boolean = named(name).any { it.clickable() }

        /** Is the element that says [name] the chosen one (a day of the month, an entry of the bar)? */
        fun isSelected(name: String): Boolean = named(name).any { it.config.getOrNull(SemanticsProperties.Selected) == true }

        /** Is the switch that says all of [names] on? */
        fun isOn(vararg names: String): Boolean =
            (named(*names).firstOrNull { it.config.getOrNull(SemanticsProperties.ToggleableState) != null } ?: error("no switch that says ${names.toList()}; on the screen: ${screen()}"))
                .config[SemanticsProperties.ToggleableState] == ToggleableState.On

        /** Taps the element that says all of [names]. */
        fun click(vararg names: String) {
            // The element that says the least is the one meant: the button "Today" of the month, not the bar entry.
            val node = named(*names).filter { it.clickable() && !it.isTab() }.minByOrNull { it.says().size } ?: error("nothing to tap that says ${names.toList()}; on the screen: ${screen()}")
            checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
            settle()
        }

        /** Is there an entry in the bottom bar that says [name]? */
        fun canTab(name: String): Boolean = named(name).any { it.isTab() && it.clickable() }

        /** Taps the entry of the bottom bar that says [name]. */
        fun tab(name: String) {
            val node = named(name).firstOrNull { it.isTab() && it.clickable() } ?: error("no entry in the bar that says \"$name\"; on the screen: ${screen()}")
            checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
            settle()
        }

        private fun field(name: String): SemanticsNode = named(name).firstOrNull { it.config.getOrNull(SemanticsActions.SetText) != null } ?: error("no field that says \"$name\"; on the screen: ${screen()}")

        /** Can something be typed in the field that says [name]? Not in one that only shows. */
        fun canType(name: String): Boolean = named(name).any { it.config.getOrNull(SemanticsActions.SetText) != null && it.config.getOrNull(SemanticsProperties.Disabled) == null }

        /** What the field that says [name] holds, also when nothing can be typed in it. */
        fun shown(name: String): String? = named(name).firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }

        /** What stands in the field that says [name]. */
        fun typed(name: String): String = field(name).config[SemanticsProperties.EditableText].text

        /** Taps the field that says [name], types [text] in the place of what was there, and taps Done on the keyboard. */
        fun type(name: String, text: String) {
            checkNotNull(field(name).config[SemanticsActions.OnClick].action).invoke()
            settle()
            checkNotNull(field(name).config[SemanticsActions.SetText].action).invoke(AnnotatedString(text))
            settle()
            checkNotNull(field(name).config[SemanticsActions.OnImeAction].action).invoke()
            settle()
        }

        /** The back button or gesture of the phone. */
        fun back() {
            activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }

        /** The phone is turned: the activity is made again, with what it saved of the old one. */
        fun turn() {
            controller.recreate()
            settle()
        }
    }
}
