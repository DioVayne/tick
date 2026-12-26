package nl.detussenpartij.tick.ui

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.first
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The shell on a wide screen (a phone on its side, a tablet), held to public/style.css and public/sidebar.js. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WideFrameTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
    private val newList: String get() = s(R.string.ui_new_list_button)
    private val nameField: String get() = s(R.string.ui_new_list_name)

    private lateinit var drawer: DrawerState

    private fun app(tick: SampleTick, vararg screens: Screen, width: Int, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, width = width, fontScale = fontScale, content = {
            drawer = rememberSaveable(saver = DrawerState.Saver { true }) { DrawerState(DrawerValue.Closed) }
            Shell(tick.features, stack, drawer)
        }) { act(stack) }
    }

    @Test fun `the borders are those of the web app`() {
        assertEquals(Frame.Bar, ShellNav.frame(320f, 470f))
        assertEquals(Frame.Bar, ShellNav.frame(599f, 900f))
        assertEquals("a phone on its side", Frame.Floating, ShellNav.frame(568f, 320f))
        assertEquals(Frame.Floating, ShellNav.frame(600f, 960f))
        assertEquals(Frame.Floating, ShellNav.frame(1023f, 700f))
        assertEquals(Frame.Beside, ShellNav.frame(1024f, 768f))
    }

    @Test fun `without the bar the menu button, the switch and the round buttons take over`() = app(SampleTick(), today, home, width = 800) { stack ->
        assertFalse(all().toString(), has(s(R.string.bb_more)))
        // The switch: Today, and back to the list that was open.
        click(all().first { it.startsWith(s(R.string.bb_today) + ":") })
        assertEquals(today, stack.current)
        click(s(R.string.bb_tasks))
        assertEquals(home, stack.current)
        // Tickmanager at the left, "+" at the right.
        val plus = spot(s(R.string.ui_new_task))
        assertTrue("$plus", plus.right > 770f)
        click(s(R.string.ui_new_task))
        assertEquals(Dest.ADD, (stack.current as Screen.Destination).id)
        back()
        click(s(R.string.ui_menu))
        until("the menu opens") { drawer.isOpen }
        assertTrue(canTap(newList))
    }

    @Test fun `the round buttons are only over the tasks`() {
        val plus = s(R.string.ui_new_task)
        for (screen in listOf(Screen.Destination("calendar"), Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.TASKS, TaskView.Done.arg), Screen.Destination(Dest.TRASH))) {
            app(SampleTick(), today, screen, width = 800) {
                assertFalse("$screen", has(plus))
                assertTrue("$screen", has(s(R.string.ui_menu)))
            }
        }
    }

    @Test fun `on a large tablet the menu stands beside the screen`() = app(SampleTick(), today, home, width = 1280) { stack ->
        assertFalse(all().toString(), has(s(R.string.ui_menu)) && canTap(s(R.string.ui_menu)))
        assertTrue(spot("Work").left < 60f && spot("Work").right <= 221f)
        click("Work")
        assertEquals(Screen.Destination(Dest.TASKS, TaskView.OneList("Work").arg), stack.current)
        // The menu of a list, at its row.
        val row = spot("Home")
        tap(row.center.x, row.center.y, hold = true)
        settle()
        assertEquals(Screen.Destination(Dest.LIST_MENU, "Home"), stack.current)
        val first = place(s(R.string.lists_rename))
        assertTrue("$row $first", first.top >= row.bottom && first.left < 60f)
        back()
        assertFalse(drawer.isOpen)
        assertTrue(has(newList))
    }

    @Test fun `a list being named beside the screen goes on in the drawer after turning the tablet`() {
        val tick = SampleTick()
        app(tick, today, width = 1280) {
            click(newList)
            type(nameField, "Gard")
            turn(800)
            rest(600)
            assertTrue(drawer.isOpen)
            assertEquals("Gard", text(nameField))
            turn(1280)
            rest(600)
            assertFalse(drawer.isOpen)
            assertEquals("Gard", text(nameField))
        }
    }

    @Test fun `a small phone on its side with large text keeps its title and its buttons`() = app(SampleTick(), today, width = 640, fontScale = 2f) {
        assertFalse(all().toString(), s(R.string.bb_today) in cut())
        // The switch has only its icons then, and still says what they are.
        assertTrue(canTap(s(R.string.bb_tasks)))
        assertTrue(all().toString(), has(s(R.string.set_title)) && spot(s(R.string.set_title)).right <= 640f)
    }

    @Test fun `on a phone on its side the name of a list is typed beside the switch, not over it`() = app(SampleTick(), home, width = 640) {
        click("Home", last = false)
        click(s(R.string.lists_rename))
        val field = spot(s(R.string.lists_new_name))
        val switch = spot(s(R.string.today_switch))
        // With the edge of the field around what is typed.
        assertTrue("$field $switch", field.right + 8f <= switch.left + 0.5f)
    }

    @Test fun `with a camera in the screen everything stands beside it, as wide as without one`() = app(SampleTick(), home, width = 891) {
        val before = place(s(R.string.sidebar_add_to_list, "Home"))
        notch(48f)
        val now = place(s(R.string.sidebar_add_to_list, "Home"))
        assertEquals("$before $now", before.width, now.width, 0.6f)
        assertEquals("in the middle of the room that is left", before.left + 24f, now.left, 0.6f)
    }
}
