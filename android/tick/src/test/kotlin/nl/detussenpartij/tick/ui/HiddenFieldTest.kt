package nl.detussenpartij.tick.ui

import android.view.KeyEvent
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.runBlocking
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

/** What opens over a field that was being typed in ends the typing there: no letter goes into a field nobody sees. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HiddenFieldTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun dest(id: String, arg: String? = null) = Screen.Destination(id, arg)

    private fun app(vararg screens: Screen, act: AppStage.(BackStack, DrawerState) -> Unit) {
        val tick = SampleTick("en")
        val stack = BackStack(screens.toList())
        val drawer = DrawerState(DrawerValue.Closed)
        appStage(tick, content = { Shell(tick.features, stack, remember { drawer }) }) {
            settle()
            act(stack, drawer)
        }
    }

    private val tasks = dest(Dest.TASKS, TaskView.All.arg)
    private val search = dest(Dest.SEARCH, TaskView.All.arg)

    @Test fun `a task opened from the search takes the typing away, and going back finds the words and the results`() = app(tasks, search) { stack, _ ->
        val field = s(R.string.ui_search)
        type(field, "parce")
        key(KeyEvent.KEYCODE_L)
        assertEquals("typed in the field itself", "parcel", text(field))
        click("Pick up the parcel")
        assertEquals(dest(Dest.TASK, "parcel"), stack.current)
        key(KeyEvent.KEYCODE_X)
        back()
        assertEquals(search, stack.current)
        assertEquals("parcel", text(field))
        assertTrue(all().toString(), canClick("Pick up the parcel"))
        key(KeyEvent.KEYCODE_X)
        assertEquals("the keyboard does not come back by itself", "parcel", text(field))
    }

    @Test fun `a list opened from the search and back - the words are there, without the keyboard`() = app(tasks, search) { stack, _ ->
        val field = s(R.string.ui_search)
        type(field, "parcel")
        stack.push(dest(Dest.TASKS, TaskView.OneList("Inbox").arg))
        settle()
        back()
        assertEquals("parcel", text(field))
        key(KeyEvent.KEYCODE_X)
        assertEquals("parcel", text(field))
    }

    @Test fun `the menu pulled open over a search takes the typing away`() {
        for ((screen, name) in listOf(search to R.string.ui_search, dest(Dest.SETTINGS) to R.string.nat_set_search)) app(tasks, screen) { _, drawer ->
            type(s(name), "parce")
            key(KeyEvent.KEYCODE_L)
            assertEquals("parcel", text(s(name)))
            runBlocking { drawer.snapTo(DrawerValue.Open) }
            settle()
            key(KeyEvent.KEYCODE_X)
            assertEquals("$screen", "parcel", text(s(name)))
        }
    }

    @Test fun `what opens over the search of Settings takes the typing away`() = app(tasks, dest(Dest.SETTINGS)) { stack, _ ->
        val field = s(R.string.nat_set_search)
        type(field, "theme")
        stack.push(dest(Dest.TASK, "parcel"))
        settle()
        key(KeyEvent.KEYCODE_X)
        back()
        assertEquals("theme", text(field))
    }

    @Test fun `a new subtask that was being typed stays as it was when another task opens over it`() = app(tasks, dest(Dest.TASK, "shopping")) { stack, _ ->
        val field = s(R.string.detail_add_subtask)
        type(field, "Chees")
        key(KeyEvent.KEYCODE_E)
        assertEquals("Cheese", text(field))
        stack.push(dest(Dest.TASK, "milk"))
        settle()
        key(KeyEvent.KEYCODE_X)
        back()
        assertEquals("Cheese", text(field))
    }

    @Test fun `a field that opens with the keyboard still gets it - the search, a new list, a new task`() {
        app(tasks) { stack, _ ->
            stack.push(search)
            settle()
            key(KeyEvent.KEYCODE_X)
            assertEquals("x", text(s(R.string.ui_search)).lowercase())
            stack.push(dest(Dest.NEW_LIST))
            settle()
            key(KeyEvent.KEYCODE_Y)
            assertEquals("y", text(s(R.string.ui_list_name)).lowercase())
        }
        app(tasks, search) { stack, _ ->
            type(s(R.string.ui_search), "parcel")
            stack.push(dest(Dest.ADD, TaskView.All.arg))
            settle()
            key(KeyEvent.KEYCODE_Z)
            assertTrue("in the new task: ${all()}", all().any { it.lowercase() == "z" })
            back()
            assertEquals("parcel", text(s(R.string.ui_search)))
        }
    }

    @Test fun `the card for a new task and the search never get each other's letters`() = app(tasks) { stack, _ ->
        val field = s(R.string.ui_search)
        val card = s(R.string.ui_new_task)
        click(s(R.string.ui_new_task_placeholder))
        type(card, "Shed")
        // Searching with the card open: the letters are for the search.
        click(field)
        key(KeyEvent.KEYCODE_X)
        assertEquals("x", text(field).lowercase())
        back()
        assertEquals("Shed", text(card))
        // The card has the typing back, and the search is gone.
        key(KeyEvent.KEYCODE_Y)
        assertEquals("shedy", text(card).lowercase())
        assertFalse(all().toString(), all().contains("x"))
        // "+" during a search: the search closes, and the letters are for the card.
        click(field)
        type(field, "parcel")
        click(s(R.string.ui_new_task))
        key(KeyEvent.KEYCODE_Z)
        assertEquals("shedyz", text(card).lowercase())
        assertFalse(stack.screens.contains(search))
    }
}
