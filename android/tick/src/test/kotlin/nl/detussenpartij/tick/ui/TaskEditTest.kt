package nl.detussenpartij.tick.ui

import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.withSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The composer and the detail panel in the app, tapped by what their elements say (as a screen reader finds them), in
 * English and Dutch: making a task with a time and a rhythm, a time found in the title, and opening a task to change
 * its time, tick a subtask, write notes, duplicate and delete it. The phone has no connection in these tests: what is
 * checked is what the phone shows and keeps at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TaskEditTest {
    private val zone = ZoneId.of("Europe/Amsterdam")

    private fun tick(lang: String) = SampleTick(lang).also { it.server.offline = true }
    private fun SampleTick.open(): List<Task> = runBlocking { repo.openTasks.first() }
    private fun SampleTick.stored(id: String): Task? = runBlocking { repo.task(id) }

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun stack(vararg over: Screen) = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)) + over)

    private fun app(tick: SampleTick, lang: String, stack: BackStack = stack(), act: AppStage.() -> Unit) =
        appStage(tick, lang, content = {
            Shell(tick.features, stack)
            TellNote(R.string.nat_ok, null)
        }, act = act)

    // ---------- the composer ----------

    @Test fun `a new task with a time and a rhythm, in English`() {
        val tick = tick("en")
        app(tick, "en") {
            click("New task")
            // Nothing typed yet: the lines are a row of icons.
            assertTrue(has("Remind me…") && has("Repeat") && has("List") && has("Description or subtasks"))
            type("New task", "Water the garden")
            assertTrue("the sentences: ${all()}", has("Remind me…") && has("Repeat") && has("In Inbox"))
            // The week grid: one tap picks (AgendaFlowTest has the rest of it).
            click("Remind me…")
            click("tomorrow 12:00")
            assertTrue(all().toString(), has("Remind me Thu, 10 Jan, 12:00"))
            click("Repeat")
            click("Every day")
            assertTrue(all().toString(), has("Every day"))
            click("Save")
            val made = tick.open().single { it.title == "Water the garden" }
            assertEquals(Instant.parse("2030-01-10T11:00:00Z"), made.remindAt)
            assertEquals("FREQ=DAILY", made.repeat?.rule)
            assertEquals(Task.INBOX, made.list)
            // Closed, and empty the next time.
            assertFalse(all().toString(), has("Every day") || has("Save"))
            click("New task")
            assertEquals("", text("New task"))
            assertFalse(has("Every day"))
        }
    }

    @Test fun `a new task with a time and a rhythm, in Dutch, in the list on the screen`() {
        val tick = tick("nl")
        app(tick, "nl", stack(Screen.Destination(Dest.TASKS, TaskView.OneList("Thuis").arg))) {
            click(s(R.string.ui_new_task))
            type("Nieuwe taak", "Tuin sproeien")
            assertTrue(all().toString(), has("Herinner me…") && has("Herhalen") && has("In Thuis"))
            click("Herinner me…")
            click("morgen 12:00")
            assertTrue(all().toString(), has("Herinner me do 10 jan, 12:00"))
            click("Herhalen")
            click(s(R.string.rep_daily_one))
            click("Opslaan")
            val made = tick.open().single { it.title == "Tuin sproeien" }
            assertEquals(Instant.parse("2030-01-10T11:00:00Z"), made.remindAt)
            assertEquals("FREQ=DAILY", made.repeat?.rule)
            assertEquals("Thuis", made.list)
        }
    }

    /** The card stands in the list, so "+" goes there first, as in the web app; closing the card shows that list. */
    @Test fun `the plus leads to the tasks from every screen, and there the card opens and closes`() {
        val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
        val screens = listOf(
            Screen.Destination(Dest.TODAY) to null,
            home to null,
            Screen.Destination(Dest.TASKS, TaskView.Done.arg) to home,
            Screen.Destination(CalendarFeature.DEST) to home,
            Screen.Destination(ManagerFeature.DEST) to home,
            Screen.Destination(Dest.SETTINGS) to home,
            Screen.Destination(Dest.TRASH) to home,
            Screen.Destination(Dest.SEARCH, home.arg) to home,
        )
        for ((screen, under) in screens) {
            val tick = tick("en")
            val stack = if (under == null) stack(screen) else stack(under, screen)
            val list = if (under == null) stack.screens else stack.screens.dropLast(1)
            app(tick, "en", stack) {
                click("New task")
                assertEquals("from $screen", list, stack.screens.dropLast(1))
                assertEquals(Dest.ADD, (stack.current as Screen.Destination).id)
                type("New task", "Water the garden")
                click("Cancel")
                assertEquals("after Cancel", list, stack.screens)
                click("New task")
                type("New task", "Water the garden")
                click("Save")
                assertEquals("after Save", list, stack.screens)
                assertTrue("the new task is in the list: ${all()}", has("Water the garden"))
            }
            val made = tick.open().single { it.title == "Water the garden" }
            assertEquals("$screen", if (screen.id == Dest.TODAY) Task.INBOX else "Home", made.list)
        }
    }

    @Test fun `a new task from a day of the Calendar gets that day, at the usual time`() {
        val tick = tick("en")
        app(tick, "en", stack(Screen.Destination(AddOnDay.DEST, AddOnDay.arg(LocalDate.of(2030, 1, 15))))) {
            type("New task", "Bring the cake")
            assertTrue(all().toString(), has("Remind me Tue, 15 Jan, 09:00"))
            click("Save")
            assertEquals(Instant.parse("2030-01-15T08:00:00Z"), tick.open().single { it.title == "Bring the cake" }.remindAt)
        }
    }

    @Test fun `a new task from a day of the Calendar follows the usual time and the time zone of Tick`() {
        // Tick counts in New York and reminds at 08:00; the phone is somewhere else.
        val tick = SampleTick("en", wrap = { inner -> withSettings(inner, """"timeZone":"America/New_York","reminderTime":"08:00"""") })
        app(tick, "en", stack(Screen.Destination(AddOnDay.DEST, AddOnDay.arg(LocalDate.of(2030, 1, 15))))) {
            type("New task", "Bring the cake")
            click("Save")
            assertEquals(Instant.parse("2030-01-15T13:00:00Z"), tick.open().single { it.title == "Bring the cake" }.remindAt)
        }
    }

    @Test fun `a time in the title is the reminder, and Ignore leaves the title as it is`() {
        val tick = tick("en")
        app(tick, "en") {
            click("New task")
            // Dutch words work in the English app too.
            type("New task", "Call the dentist morgen 15:00")
            assertTrue(all().toString(), has("Remind me Thu, 10 Jan, 15:00 from your text"))
            click("Save")
            val made = tick.open().single { it.title == "Call the dentist" }
            assertEquals(Instant.parse("2030-01-10T14:00:00Z"), made.remindAt)

            click("New task")
            type("New task", "Read about tomorrow 15:00")
            click("Ignore")
            assertTrue(has("Remind me…"))
            click("Save")
            assertNull(tick.open().single { it.title == "Read about tomorrow 15:00" }.remindAt)
        }
    }

    @Test fun `on Today a new task gets a time for today, with notes and subtasks`() {
        val tick = tick("en")
        app(tick, "en", BackStack(listOf<Screen>(Screen.Destination(Dest.TODAY)))) {
            click("New task")
            type("New task", "Pack for the trip")
            assertTrue(all().toString(), has("Remind me Wed, 9 Jan, 12:00 for today"))
            click("Description or subtasks")
            click("Description")
            type("Description", "Passport and tickets")
            click("Subtasks")
            type("Subtasks", "Charger")
            enter("Subtasks")
            type("Subtasks", "Jumper")
            enter("Subtasks")
            assertTrue(all().toString(), has("2 subtasks") && has("Passport and tickets"))
            click("Remove Jumper")
            assertTrue(has("1 subtask"))
            click("Save")
            val made = tick.open().single { it.title == "Pack for the trip" }
            assertEquals(Instant.parse("2030-01-09T11:00:00Z"), made.remindAt)
            assertEquals("Passport and tickets", made.description)
            assertEquals(listOf("Charger"), tick.open().filter { it.parentId == made.id }.map { it.title })
        }
    }

    @Test fun `back keeps the composer with what was typed, the cross throws it away`() {
        val tick = tick("en")
        app(tick, "en") {
            click("New task")
            type("New task", "Half a thought")
            back()
            assertTrue("the composer stays", has("Save"))
            assertEquals("Half a thought", text("New task"))
            assertEquals("going on typing adds to it, not in front of it", "Half a thought".length, cursor("New task"))
            click("Cancel")
            assertFalse(has("Save"))
            click("New task")
            assertEquals("", text("New task"))
            // The keyboard's button on an empty title closes the composer.
            enter("New task")
            assertFalse(has("Save"))
        }
        assertEquals("nothing was made", emptyList<Task>(), tick.open().filter { it.title == "Half a thought" })
    }

    // ---------- the detail panel ----------

    @Test fun `open a task, change the time, tick a subtask, write notes, duplicate and delete, in English`() = editATask("en", "Weekly shopping", "Milk")

    @Test fun `open a task, change the time, tick a subtask, write notes, duplicate and delete, in Dutch`() = editATask("nl", "Weekboodschappen", "Melk")

    private fun editATask(lang: String, title: String, kid: String) {
        val tick = tick(lang)
        val times = TaskTimes(zone, lang)
        app(tick, lang) {
            click(title)
            assertEquals(title, text(s(R.string.detail_title)))
            assertTrue(all().toString(), has(s(R.string.add_when)) && has(s(R.string.add_repeat)) && has(s(R.string.add_in) + " " + tick.stored("shopping")!!.list))

            // The time: tomorrow at noon, one tap in the week grid.
            click(s(R.string.add_when))
            click(if (lang == "nl") "morgen 12:00" else "tomorrow 12:00")
            val at = Instant.parse("2030-01-10T11:00:00Z")
            assertEquals(at, tick.stored("shopping")!!.remindAt)
            assertTrue(all().toString(), has(s(R.string.add_when_set) + " " + times.full(at)))
            assertTrue("Add to calendar is there once there is a time", has(s(R.string.detail_add_cal)))

            // A subtask.
            click(s(R.string.render_check_named, kid))
            assertTrue(tick.stored("milk")!!.done)
            assertTrue("the ticked subtask stays where it was", has(s(R.string.render_undo_named, kid)))

            // The notes.
            click(s(R.string.detail_add_description))
            type(s(R.string.detail_description), "Oat milk, **not** soy")
            click(s(R.string.dp_done))
            assertEquals("Oat milk, **not** soy", tick.stored("shopping")!!.description)

            // A copy opens in the place of the task, with all subtasks open again.
            val said = ArrayList<Pair<String, Boolean>>()
            val ear = CoroutineScope(Dispatchers.Unconfined).launch { Tell.note.collect { note -> note?.let { said += it.text to it.ok } } }
            click(s(R.string.detail_duplicate))
            ear.cancel()
            assertEquals("said as what it is, something that went well (`ok` in public/detail.js): ${saidLast()}", listOf(s(R.string.detail_duplicated) to true), said)
            val copy = tick.open().single { it.title == title && it.id != "shopping" }
            assertEquals(at, copy.remindAt)
            assertEquals("Oat milk, **not** soy", copy.description)
            assertEquals(3, tick.open().count { it.parentId == copy.id })
            assertTrue(all().toString(), has(s(R.string.render_check_named, kid)))

            // Delete asks nothing (DeleteFlowTest: the bar with Undo).
            click(s(R.string.detail_delete))
            assertTrue(tick.stored(copy.id)!!.deleted)
            assertFalse("the panel is closed", has(s(R.string.detail_title)))
            assertFalse("the original is still there", tick.stored("shopping")!!.deleted)
        }
    }

    @Test fun `the title is saved when the field is left, and an empty title is not`() {
        val tick = tick("en")
        app(tick, "en") {
            click("Renew the passport")
            type("Title", "Renew my passport")
            enter("Title")
            rest(900)
            assertEquals("Renew my passport", tick.stored("passport")!!.title)
            type("Title", "")
            rest(900)
            assertEquals("an empty title is never saved", "Renew my passport", tick.stored("passport")!!.title)
            back()
            assertEquals("Renew my passport", tick.stored("passport")!!.title)
            assertTrue("back in the list", has("Renew my passport"))
        }
    }

    @Test fun `an overdue task can be moved an hour on, a rhythm cleared, and a completed task only reopened`() {
        val tick = tick("en")
        app(tick, "en") {
            click("Pay the energy bill")
            click("Remind me in 1 hour")
            assertEquals(Instant.parse("2030-01-09T11:15:00Z"), tick.stored("bill")!!.remindAt)
            assertFalse("no longer late", has("Remind me in 1 hour"))
            click("Remove reminder")
            assertNull(tick.stored("bill")!!.remindAt)
            back()

            click("Water the plants")
            assertTrue(all().toString(), has("Every week on Wed"))
            click("Clear: Repeat")
            assertNull(tick.stored("plants")!!.repeat)
            click("In Home")
            click("Work")
            assertEquals("Work", tick.stored("plants")!!.list)
            click("Pin to the top")
            assertTrue(tick.stored("plants")!!.pinned)
            // Ticking it here shows it as completed, with Reopen.
            click("Complete: Water the plants")
            assertTrue(tick.stored("plants")!!.done)
            assertFalse("nothing to change on a completed task", canClick("In Work"))
            click("Reopen")
            assertFalse(tick.stored("plants")!!.done)
        }
    }

    @Test fun `a subtask opens from its parent and goes back to it`() {
        val tick = tick("en")
        app(tick, "en") {
            click("Weekly shopping")
            type("Add subtask", "Cheese")
            enter("Add subtask")
            assertNotNull(tick.open().singleOrNull { it.title == "Cheese" && it.parentId == "shopping" })
            click("Bread")
            assertEquals("Bread", text("Title"))
            assertTrue("the list of a subtask is its parent's", has("In Groceries Follows the parent task"))
            assertFalse("a subtask does not repeat", has("Repeat"))
            click("\u2039 Weekly shopping")
            assertEquals("Weekly shopping", text("Title"))
            back()
            assertFalse(has("Title"))
        }
    }

    // ---------- from a notification ----------

    @Test fun `a task keeps what was typed in it while a subtask lies over it, and starts anew once it was closed`() {
        val tick = tick("en")
        app(tick, "en", stack(Screen.Destination(Dest.TASK, "shopping"))) {
            val field = s(R.string.detail_add_subtask)
            type(field, "Chee")
            click(s(R.string.render_check_named, "Bread"))
            click("Milk")
            assertEquals("Milk", text(s(R.string.detail_title)))
            back()
            assertEquals("Weekly shopping", text(s(R.string.detail_title)))
            assertEquals("Chee", text(field))
            assertTrue("the subtask that was just ticked: ${all()}", has("Bread"))
            back()
            click("Weekly shopping")
            assertEquals("a panel that was closed starts empty", "", text(field))
        }
    }

    @Test fun `a tap on a notification opens its task, and the button Another time its picker`() {
        val tick = tick("en")
        app(tick, "en") {
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "bill"))
            settle()
            assertEquals("Pay the energy bill", text("Title"))
            assertNull(OpenRequests.task.value)
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "passport").putExtra(Notices.EXTRA_WHEN, true))
            settle()
            assertTrue("the reminder picker is open: ${all()}", canClick(s(R.string.apick_other)))
            click(s(R.string.apick_close))
            assertEquals("Renew the passport", text("Title"))
            back()
            assertEquals("back to the task that was open", "Pay the energy bill", text("Title"))
        }
    }

    @Test fun `a task that opens over the composer leaves what was typed for when you are back`() {
        val tick = tick("en")
        app(tick, "en") {
            click("New task")
            type("New task", "Half a thought")
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "bill"))
            settle()
            assertEquals("Pay the energy bill", text("Title"))
            back()
            assertEquals("Half a thought", text("New task"))
        }
    }

    @Test fun `a notification of a place alert opens its task, and one of a task that is gone opens the list`() {
        val tick = tick("en")
        app(tick, "en") {
            OpenRequests.accept(Intent().putExtra(OpenRequests.EXTRA_PLACE_TASK, "parcel"))
            settle()
            assertEquals("Pick up the parcel", text("Title"))
            back()
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "no-such-task"))
            settle()
            assertFalse(has("Title"))
            assertNull(OpenRequests.task.value)
            assertTrue("the list is where you land", has("Pick up the parcel"))
        }
    }
}
