package nl.detussenpartij.tick.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.tasklist.Edge
import nl.detussenpartij.tick.core.tasklist.RowActions
import nl.detussenpartij.tick.core.tasklist.RowMark
import nl.detussenpartij.tick.core.tasklist.RowModel
import nl.detussenpartij.tick.core.tasklist.RowSlots
import nl.detussenpartij.tick.core.tasklist.TaskRow
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a finger on a task row hits: real touches at a place on the screen, not the action of an element. With real letters, for the widths. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowTouchTest {
    private val did = mutableListOf<String>()

    private val clip = RowSlots(listOf(TaskRowSlot(shows = { true }, content = { RowMark(EditIcons.Clip, says = "3 attachments", text = "3") })))

    /** One row, with room above and under it. */
    private fun row(list: String? = null, time: String? = null, place: String? = null, subs: Int = 0, marks: Boolean = false, act: AppStage.() -> Unit) {
        val tick = SampleTick("en")
        val task = runBlocking { checkNotNull(tick.repo.task("parcel")) }
        val row = RowModel(
            id = "parcel", task = task, title = "Pick up the parcel", sub = false, edge = Edge.Only, checked = false, pending = false, locked = false,
            time = time, timePast = false, late = false, repeat = false, place = place, subDone = 0, subTotal = subs, pinned = false, star = false, list = list, listColor = null,
        )
        val actions = RowActions(onTick = { did += "tick" }, onOpen = { did += "open" }, onList = { did += "list" })
        appStage(tick, content = {
            Column(Modifier.padding(16.dp, 100.dp)) { TaskRow(row, actions, slots = if (marks) clip else RowSlots.None, onHold = { did += "hold" }) }
        }) {
            settle()
            act()
        }
    }

    private fun AppStage.hits(what: String, x: Float, y: Float, hold: Boolean = false): String {
        did.clear()
        tap(x, y, hold)
        assertEquals("$what: one thing happens", 1, did.size)
        return did.single()
    }

    @Test fun `a finger anywhere on the title is for the task, also right above the list`() = row(list = "Inbox") {
        val title = spot("Pick up the parcel")
        val list = place("Inbox")
        assertTrue("the list is right under the title: $title $list", list.top >= title.bottom && list.top - title.bottom < 6f)
        for (y in listOf(title.top + 1f, title.center.y, title.bottom - 6f, title.bottom - 1f)) {
            for (x in listOf(title.left + 1f, list.center.x, list.right + 4f)) {
                assertEquals("tap at $x, $y", "open", hits("tap at $x, $y", x, y))
                assertEquals("hold at $x, $y", "hold", hits("hold at $x, $y", x, y, hold = true))
            }
        }
    }

    @Test fun `the list is easy to hit where the title is not`() = row(list = "A") {
        val list = place("A")
        assertTrue("a narrow one: $list", list.width < 40f && isButton("A"))
        assertEquals("list", hits("the middle", list.center.x, list.center.y))
        // As if it were 48 dp wide (on the left stands the tick box) where the title is not nearer, and down to the edge of the card.
        assertEquals("list", hits("right of it", list.center.x + 22f, list.bottom - 4f))
        assertEquals("list", hits("under it", list.center.x, list.bottom + 6f))
        assertEquals("open", hits("further to the right", list.center.x + 60f, list.center.y))
    }

    @Test fun `the time, the place, the subtasks and the paperclip next to a list are the task's own`() = row(list = "A", time = "Today 18:00", place = "Post office", subs = 4, marks = true) {
        val list = place("A")
        val subs = spot("Subtasks done: 0 of 4")
        val clip = spot("3 attachments")
        for ((what, at) in listOf("time" to spot("Today 18:00"), "place" to spot("Post office"), "subtasks" to subs, "paperclip" to clip)) {
            for (x in listOf(at.left + 1f, at.center.x, at.right - 1f)) assertEquals("$what at $x (list $list)", "open", hits(what, x, at.center.y))
        }
        assertEquals("list", hits("the list between them", list.center.x, list.center.y))
    }

    @Test fun `a list on the next line leaves the time above it to the task`() = row(list = "Inbox", time = "Wednesday 9 January 2030, 18:00", place = "The large post office") {
        val time = spot("Wednesday 9 January 2030, 18:00")
        val list = place("Inbox")
        assertTrue("on the next line: $time $list", list.top >= time.bottom)
        assertEquals("open", hits("the time", list.center.x, time.bottom - 2f))
    }

    @Test fun `the paperclip starts where the title starts, and keeps its distance to a list`() {
        row(marks = true) { assertEquals(spot("Pick up the parcel").left, spot("3 attachments").left, 0.5f) }
        row(list = "Inbox", marks = true) { assertTrue("${place("Inbox")} ${spot("3 attachments")}", spot("3 attachments").left - place("Inbox").right in 8f..12f) }
    }
}
