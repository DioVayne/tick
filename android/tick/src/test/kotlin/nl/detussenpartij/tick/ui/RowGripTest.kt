package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.RowSection
import nl.detussenpartij.tick.core.tasklist.TaskList
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberTaskData
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The six dots before a task: dragging by them starts at once, as in the web app, and nothing else happens there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowGripTest {
    private fun list(sortable: Boolean = true, act: AppStage.(SampleTick) -> Unit) {
        val tick = SampleTick("en")
        appStage(tick, content = {
            val data = rememberTaskData()
            val model by remember(data) { data.list(HOME) }.collectAsState(null)
            model?.let { m ->
                CompositionLocalProvider(LocalListActions provides tick.listActions) {
                    TaskList(remember(m.rows) { listOf(RowSection("open", m.rows)) }, m.tray, rememberRowActions(data, HOME, sortable), onUndo = {}, onRefresh = {})
                }
            }
        }) { act(tick) }
    }

    private fun order(tick: SampleTick) = runBlocking { tick.repo.openTasks.first().filter { it.list == "Home" && it.parentId == null }.sortedBy { it.position }.map { it.id } }

    @Test fun `a finger on the dots drags the task to another place at once`() = list { tick ->
        assertEquals(listOf("call", "vitamins", "plants", "birthday"), order(tick))
        val from = spot("Call Sanne about the weekend")
        val to = spot("Water the plants")
        move(GRIP, from.center.y, GRIP, to.center.y + 6f)
        assertEquals(listOf("vitamins", "plants", "call", "birthday"), order(tick))
        assertFalse("no menu: ${all()}", has("Delete"))
    }

    @Test fun `it goes sideways without the row going along`() = list { tick ->
        val row = spot("Call Sanne about the weekend")
        move(GRIP, row.center.y, 330f, row.center.y)
        assertEquals("still in its list", listOf("call", "vitamins", "plants", "birthday"), order(tick))
        assertEquals(row.left, spot("Call Sanne about the weekend").left, 0.5f)
    }

    @Test fun `a tap on the dots does nothing, and holding the row still opens its menu`() = list { tick ->
        val row = spot("Call Sanne about the weekend")
        tap(GRIP, row.center.y)
        tap(GRIP, row.center.y, hold = true)
        assertFalse(has("Delete"))
        assertEquals("not ticked either", 4, order(tick).size)
        tap(row.center.x, row.center.y, hold = true)
        assertTrue("the row is loose and let go: its menu", menuOpen())
    }

    @Test fun `a list that is not in its own order has no dots, and the box stands at the edge`() {
        var sorted = 0f
        list { sorted = spot("Water the plants").left }
        list(sortable = false) { tick ->
            val row = spot("Water the plants")
            assertEquals("the column of the dots is gone", 23.1f, sorted - row.left, 0.6f)
            move(GRIP, spot("Call Sanne about the weekend").center.y, GRIP, row.center.y + 6f)
            assertEquals(listOf("call", "vitamins", "plants", "birthday"), order(tick))
        }
    }

    // The menu is a window of its own.
    private fun AppStage.menuOpen(): Boolean = android.view.inspector.WindowInspector.getGlobalWindowViews().size > 1

    private companion object {
        val HOME = TaskView.OneList("Home")

        /** The middle of the dots: 8 dp beside the list and 13 in the card. */
        const val GRIP = 21f
    }
}
