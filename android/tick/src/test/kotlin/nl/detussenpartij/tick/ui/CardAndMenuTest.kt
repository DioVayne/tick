package nl.detussenpartij.tick.ui

import android.view.KeyEvent
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.saveable.rememberSaveable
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
import org.robolectric.annotation.GraphicsMode

/** The card for a new task together with the bars, the drawer, the menu of a list and the menu beside the screen: fingers and letters. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CardAndMenuTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
    private val work = Screen.Destination(Dest.TASKS, TaskView.OneList("Work").arg)
    private val card = Screen.Destination(Dest.ADD, home.arg)
    private val field get() = s(R.string.ui_new_task)
    private val bar get() = s(R.string.sidebar_add_to_list, "Home")

    private lateinit var drawer: DrawerState

    private fun app(vararg screens: Screen, width: Int = 411, act: AppStage.(BackStack) -> Unit) {
        val tick = SampleTick("en")
        val stack = BackStack(screens.toList())
        appStage(tick, "en", width = width, content = {
            drawer = rememberSaveable(saver = DrawerState.Saver { true }) { DrawerState(DrawerValue.Closed) }
            Shell(tick.features, stack, drawer)
        }) { act(stack) }
    }

    /** With a real finger, so that a tap next to the card is one. */
    private fun AppStage.finger(name: String, last: Boolean = false) {
        val at = spot(name, last)
        tap(at.center.x, at.center.y)
        settle()
    }

    @Test fun `plus goes to the list from a page in front of it, in the bar and as the round button`() {
        for (page in listOf(Screen.Destination("calendar"), Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.TASKS, TaskView.Done.arg), Screen.Destination(Dest.TRASH), Screen.Destination(Dest.SEARCH, home.arg))) app(today, home, page) { stack ->
            finger(field)
            assertEquals("$page", listOf<Screen>(today, home, card), stack.screens)
            key(KeyEvent.KEYCODE_X)
            assertEquals("$page", "x", text(field).lowercase())
        }
        app(today, home, width = 800) { stack ->
            finger(field)
            assertEquals(listOf<Screen>(today, home, card), stack.screens)
            key(KeyEvent.KEYCODE_X)
            assertEquals("x", text(field).lowercase())
        }
    }

    @Test fun `the round buttons go while a new task is typed, and come back after it`() = app(today, home, width = 800) { _ ->
        assertTrue("the round button", isButton(field))
        finger(bar)
        assertFalse("only the field: ${all()}", isButton(field))
        key(KeyEvent.KEYCODE_X)
        assertFalse(isButton(field))
        // A tap in the empty space under the tasks ends the typing; the card stays, with what is in it.
        tap(400f, 880f)
        settle()
        assertEquals("x", text(field).lowercase())
        assertTrue(all().toString(), isButton(field))
    }

    @Test fun `beside the menu there is no round button, and the bar is on every list`() {
        for (screen in listOf(today, home, Screen.Destination(Dest.TASKS, TaskView.All.arg))) app(screen, width = 1280) { stack ->
            assertFalse("$screen", has(field))
            val here = all().first { it in setOf(s(R.string.today_add_placeholder), bar, s(R.string.ui_new_task_placeholder)) }
            finger(here)
            assertEquals(Dest.ADD, (stack.current as Screen.Destination).id)
        }
    }

    @Test fun `the drawer folds an empty card and leaves one with text, and back closes the drawer first`() = app(today, home) { stack ->
        finger(bar)
        assertEquals(listOf<Screen>(today, home, card), stack.screens)
        finger(s(R.string.bb_more))
        until("the drawer opens") { drawer.isOpen }
        assertEquals("nothing typed: folded", listOf<Screen>(today, home), stack.screens)
        back()
        until("the drawer closes") { drawer.isClosed }
        assertEquals(listOf<Screen>(today, home), stack.screens)

        finger(bar)
        type(field, "Sort the shed")
        finger(s(R.string.bb_more))
        until("the drawer opens") { drawer.isOpen }
        key(KeyEvent.KEYCODE_X)
        back()
        until("the drawer closes") { drawer.isClosed }
        assertEquals("first the drawer", listOf<Screen>(today, home, card), stack.screens)
        assertEquals("no letter under the drawer", "Sort the shed", text(field))
        key(KeyEvent.KEYCODE_X)
        assertEquals("as after every tap next to it", "Sort the shed", text(field))
        // One tap in the field and typing goes on.
        finger(field)
        key(KeyEvent.KEYCODE_S)
        assertEquals("Sort the sheds", text(field))
        back()
        assertEquals("then the list, and the card goes along", listOf(today.id, Dest.ADD), stack.screens.map { (it as Screen.Destination).id })
        assertEquals("Sort the sheds", text(field))
    }

    @Test fun `the menu of the list lies over the card, and back closes the menu first`() = app(today, home) { stack ->
        finger(bar)
        type(field, "Sort the shed")
        val menu = Screen.Destination(Dest.LIST_MENU, "Home")
        finger("Home")
        assertEquals(listOf<Screen>(today, home, card, menu), stack.screens)
        key(KeyEvent.KEYCODE_X)
        back()
        assertEquals(listOf<Screen>(today, home, card), stack.screens)
        assertEquals("Sort the shed", text(field))
        back()
        assertEquals("then the list", listOf(today.id, Dest.ADD), stack.screens.map { (it as Screen.Destination).id })
    }

    @Test fun `another list from the drawer keeps the card open, with its text`() = app(today, home) { stack ->
        finger(bar)
        type(field, "Sort the shed")
        finger(s(R.string.bb_more))
        until("the drawer opens") { drawer.isOpen }
        finger("Work")
        until("the drawer closes") { drawer.isClosed }
        assertEquals(listOf<Screen>(work, Screen.Destination(Dest.ADD, work.arg)), stack.screens)
        assertTrue(all().toString(), has("Save"))
        assertEquals("Sort the shed", text(field))
    }

    @Test fun `a tap in the menu beside the screen does what it says at once`() {
        for (typed in listOf("", "Sort the shed")) app(today, home, width = 1280) { stack ->
            finger(bar)
            if (typed.isNotEmpty()) type(field, typed)
            finger("Work")
            assertEquals("\"$typed\"", work, stack.screens.first())
            // With something in it the card came along; an empty one is opened there.
            assertEquals("\"$typed\"", typed.isNotEmpty(), has("Save"))
            if (typed.isEmpty()) finger(s(R.string.sidebar_add_to_list, "Work"))
            assertEquals(typed, text(field))
        }
        // Naming a list there: the letters are for the list.
        app(today, home, width = 1280) { stack ->
            finger(bar)
            type(field, "Sort the shed")
            finger(s(R.string.ui_new_list_button))
            key(KeyEvent.KEYCODE_G)
            assertEquals("g", text(s(R.string.ui_new_list_name)).lowercase())
            assertEquals("Sort the shed", text(field))
            assertEquals(listOf<Screen>(today, home, card), stack.screens)
        }
    }

    @Test fun `a tap in the top bar does what it says at once`() {
        for (width in listOf(411, 800, 1280)) app(today, home, width = width) { stack ->
            finger(bar)
            type(field, "Sort the shed")
            finger(s(R.string.set_title))
            assertEquals("$width", Dest.SETTINGS, (stack.current as Screen.Destination).id)
            back()
            assertEquals("$width", "Sort the shed", text(field))
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun `the bar, the card, the rows and the top bar keep one margin on every width`() {
        for (width in listOf(320, 411, 800, 1280)) app(today, home, width = width) { _ ->
            val menu = if (width == 1280) 221f else 0f
            val column = if (width == 1280) 385f else 0f
            // The web app: `#main` at most 720 wide, and from 1024 on all the room between the menu and the third column;
            // everything in it 8 from its edge.
            val room = width - menu - column
            val left = menu + if (width == 1280) 0f else ((room - 720f) / 2).coerceAtLeast(0f)
            val right = left + if (width == 1280) room else minOf(720f, room)
            val closed = place(bar)
            assertEquals("$width", left + 8f, closed.left, 0.5f)
            assertEquals("$width", right - 8f, closed.right, 0.5f)
            val light = place("Dark screen")
            assertEquals("$width: the last button of the top bar", right - 2f, light.right, 1f)
            finger(bar)
            type(field, "Sort")
            // The card stands exactly where the bar was.
            assertTrue("$width", spot(field).left > closed.left && place("Save").right <= closed.right)
        }
    }
}
