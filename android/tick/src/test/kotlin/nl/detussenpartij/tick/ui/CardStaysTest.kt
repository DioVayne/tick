package nl.detussenpartij.tick.ui

import android.view.KeyEvent
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * A card for a new task with something in it stays open, as in the web app: after back, on another list, behind a page
 * and after it. Only Save, the cross and an empty card close it; and back always leads on, in the end out of the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CardStaysTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val all = tasks(TaskView.All)
    private val home = tasks(TaskView.OneList("Home"))
    private val work = tasks(TaskView.OneList("Work"))
    private val field get() = s(R.string.ui_new_task)
    private val save get() = s(R.string.ui_add)
    private lateinit var drawer: DrawerState

    private fun tasks(view: TaskView) = Screen.Destination(Dest.TASKS, view.arg)

    private fun app(vararg screens: Screen, tick: SampleTick = SampleTick("en"), width: Int = 411, height: Int = 891, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, "en", width = width, height = height, content = {
            drawer = rememberSaveable(saver = DrawerState.Saver { true }) { DrawerState(DrawerValue.Closed) }
            Shell(tick.features, stack, drawer)
        }) { act(stack) }
    }

    private fun SampleTick.made(title: String): Task = runBlocking { repo.openTasks.first() }.single { it.title == title }

    /** The task screen that is shown, whatever lies over it. */
    private val BackStack.list: Screen.Destination get() = screens.filterIsInstance<Screen.Destination>().last(ShellNav::isTaskScreen)

    private fun AppStage.start(text: String = "Sort the shed") {
        if (!has(save)) click(field, last = true)
        type(field, text)
    }

    private fun AppStage.stays(how: String, text: String = "Sort the shed") {
        assertTrue("$how: the card is open: ${all()}", has(save) && inView(field))
        assertEquals(how, text, text(field))
    }

    @Test fun `back leaves the card with its text, and the next back leaves the app`() {
        for (gesture in listOf(false, true)) app(all) { _ ->
            start()
            if (gesture) swipeBack() else back()
            assertTrue("no trap: the app is left", left)
            stays("gesture: $gesture")
        }
    }

    @Test fun `back goes to the screen under the list, and the card goes along`() = app(today, home) { stack ->
        start()
        back()
        assertFalse(left)
        assertEquals(today, stack.list)
        stays("on Today")
        back()
        assertTrue(left)
    }

    @Test fun `an empty card closes with back, and then the app is left`() = app(all) { stack ->
        click(field, last = true)
        back()
        assertFalse(left)
        assertEquals(listOf<Screen>(all), stack.screens)
        assertFalse(has(save))
        // Typed and taken out again is empty too.
        start()
        type(field, "")
        back()
        assertFalse(left)
        assertEquals(listOf<Screen>(all), stack.screens)
        back()
        assertTrue(left)
    }

    @Test fun `another list from the drawer or the menu keeps the card open, and the task goes there`() {
        for (width in listOf(411, 1280)) {
            val tick = SampleTick("en")
            app(home, tick = tick, width = width) { stack ->
                click(if (width == 1280) s(R.string.sidebar_add_to_list, "Home") else field, last = true)
                type(field, "Sort the shed")
                assertTrue(all().toString(), has("In Home"))
                if (width == 411) {
                    click(s(R.string.bb_more))
                    until("the drawer opens") { drawer.isOpen }
                }
                click("Work")
                until("the drawer closes") { drawer.isClosed }
                assertEquals(work, stack.list)
                stays("$width")
                assertTrue("$width: ${all()}", has("In Work"))
                // It came along without the cursor: nothing is typed by itself, and no keyboard comes up.
                key(KeyEvent.KEYCODE_X)
                stays("$width: no letters by themselves")
                click(save)
                assertFalse(has(save))
            }
            assertEquals("Work", tick.made("Sort the shed").list)
        }
    }

    @Test fun `a list that was picked by hand stays the list of the task, wherever the card goes`() {
        val tick = SampleTick("en")
        app(home, tick = tick) { stack ->
            start()
            click("In Home")
            click("Work")
            click(s(R.string.bb_today))
            assertEquals(today, stack.list)
            stays("on Today")
            assertTrue(all().toString(), has("In Work"))
            click(save)
        }
        assertEquals("Work", tick.made("Sort the shed").list)
    }

    @Test fun `a page and a task lie over the card, and it is there after them`() = app(all) { stack ->
        start()
        for (page in listOf(s(R.string.bb_calendar), s(R.string.set_title))) {
            click(page)
            assertFalse("$page: ${all()}", has(save))
            back()
            stays("after $page")
        }
        click("Pay the energy bill")
        assertEquals(Dest.TASK, (stack.current as Screen.Destination).id)
        back()
        stays("after a task")
        back()
        assertTrue("and back leads on", left)
    }

    @Test fun `the cross and Save close it for good`() = app(today, home) { stack ->
        for (button in listOf(s(R.string.dialog_cancel), save)) {
            start()
            click(button)
            assertFalse("$button: ${all()}", has(save))
            assertEquals(listOf<Screen>(today, home), stack.screens)
        }
        back()
        assertEquals("nothing comes back on another list", listOf<Screen>(today), stack.screens)
        click(field, last = true)
        assertEquals("", text(field))
    }

    @Test fun `with a task beside the list back closes that task, and the card stays`() {
        val task = Screen.Destination(Dest.TASK, "passport")
        app(all, task, width = 1280, height = 800) { stack ->
            click(s(R.string.ui_new_task_placeholder))
            type(field, "Sort the shed")
            back()
            assertFalse("the task closed: ${stack.screens}", task in stack.screens)
            stays("beside the menu")
            back()
            assertTrue(left)
        }
    }

    @Test fun `the card on another list survives a turn, with what was picked`() = app(home) { stack ->
        start()
        click(s(R.string.add_when))
        click("tomorrow 12:00")
        click(s(R.string.bb_today))
        assertEquals(today, stack.list)
        val set = all().first { it.startsWith("Remind me Thu, 10 Jan, 12:00") }
        for (width in listOf(891, 411)) {
            turn(width)
            stays("$width")
            assertTrue("$width: ${all()}", has(set))
        }
    }

    @Test fun `what was typed in the sheet of a day is in the card of the list, and an untouched one leaves nothing`() {
        val calendar = Screen.Destination(CalendarFeature.DEST)
        val day = Screen.Destination(AddOnDay.DEST, AddOnDay.arg(LocalDate.of(2030, 1, 15)))
        app(all, calendar, day) { stack ->
            assertTrue(all().toString(), has("Remind me Tue, 15 Jan, 09:00"))
            back()
            assertEquals("the sheet closes", calendar, stack.current)
            back()
            assertEquals(listOf<Screen>(all), stack.screens)
            assertFalse("nothing was made: ${all()}", has(save))
        }
        app(all, calendar, day) { stack ->
            type(field, "Bring the cake")
            back()
            assertEquals("the sheet closes", calendar, stack.current)
            back()
            stays("on the list", "Bring the cake")
            assertTrue(all().toString(), has("Remind me Tue, 15 Jan, 09:00"))
            click(save)
            assertFalse(has(save))
        }
    }

    @Test fun `a card that is saved in the sheet of a day does not come back in the list`() {
        val tick = SampleTick("en")
        app(all, tick = tick) { stack ->
            start()
            click(s(R.string.bb_calendar))
            stack.push(Screen.Destination(AddOnDay.DEST, AddOnDay.arg(LocalDate.of(2030, 1, 15))))
            settle()
            assertEquals("Sort the shed", text(field))
            click(save)
            back()
            assertEquals(listOf<Screen>(all), stack.screens)
            assertFalse(all().toString(), has(save))
        }
        tick.made("Sort the shed")
    }
}
