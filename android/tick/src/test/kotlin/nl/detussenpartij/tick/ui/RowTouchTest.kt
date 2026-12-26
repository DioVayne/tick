package nl.detussenpartij.tick.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.tasklist.Edge
import nl.detussenpartij.tick.core.tasklist.MoreActions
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

    /** One row, with room above and under it: as it stands in Today, or with [grips] in a list that can be sorted. */
    private fun row(
        list: String? = null, time: String? = null, place: String? = null, subs: Int = 0, marks: Boolean = false, title: String = TITLE,
        pinned: Boolean = false, grips: Boolean = false, note: String? = null, act: AppStage.() -> Unit,
    ) {
        val tick = SampleTick("en")
        val task = runBlocking { checkNotNull(tick.repo.task("parcel")) }
        val row = RowModel(
            id = "parcel", task = task, title = title, sub = false, edge = Edge.Only, checked = false, pending = false, locked = false,
            time = time, timePast = false, late = false, repeat = false, place = place, subDone = 0, subTotal = subs, pinned = pinned, star = false, list = list, listColor = null, note = note,
        )
        val actions = RowActions(
            onTick = { did += "tick" }, onOpen = { did += "open" }, onList = { did += "list" },
            more = MoreActions(onDelete = {}, onPin = { _, on -> did += if (on) "pin" else "unpin" }),
        )
        val grip = Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume(); did += "grip"; waitForUpOrCancellation() } }
        appStage(tick, content = {
            Column(Modifier.padding(16.dp, 100.dp)) {
                TaskRow(row, actions, slots = if (marks) clip else RowSlots.None, onHold = { did += "hold" }, grips = grips, grip = grip.takeIf { grips })
            }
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

    @Test fun `the counter and the list stand at the right of the title, on its middle, and the list has round ends`() {
        for (title in listOf(TITLE, LONG)) row(list = "Inbox", subs = 4, title = title) {
            val words = spot(title)
            val list = place("Inbox")
            val subs = spot("Subtasks done: 0 of 4")
            assertEquals("the list on the middle of $words", words.center.y, list.center.y, 0.6f)
            assertEquals("the counter too", words.center.y, subs.center.y, 0.6f)
            assertEquals("6 dp from the edge of the card", CARD_RIGHT - 6f, list.right, 0.6f)
            assertEquals("the counter right before it", 6f, list.left - subs.right, 0.6f)
            assertTrue("the title before both: $words $subs", words.right <= subs.left)
        }
    }

    @Test fun `a finger anywhere on the title is for the task, also right before the list`() = row(list = "Inbox") {
        val title = spot(TITLE)
        val list = place("Inbox")
        for (y in listOf(title.top + 1f, title.center.y, title.bottom - 1f)) {
            for (x in listOf(title.left + 1f, title.center.x, list.left - 7f)) {
                assertEquals("tap at $x, $y", "open", hits("tap at $x, $y", x, y))
                assertEquals("hold at $x, $y", "hold", hits("hold at $x, $y", x, y, hold = true))
            }
        }
    }

    @Test fun `the list is easy to hit where the title is not`() = row(list = "A") {
        val list = place("A")
        assertTrue("a low one: $list", list.height < 24f && isButton("A"))
        // The whole height of the row, and to the edge of the card.
        for (y in listOf(list.center.y - 20f, list.center.y, list.center.y + 20f)) assertEquals("list", hits("at $y", list.center.x, y))
        assertEquals("list", hits("right of it", list.right + 4f, list.center.y))
    }

    @Test fun `everything in the line under the title, and the counter, is the task's own`() = row(time = "Today 18:00", place = "Post office", subs = 4, marks = true, list = "A", note = "Bring the slip") {
        for (what in listOf("Today 18:00", "Post office", "Subtasks done: 0 of 4", "3 attachments", "Bring the slip")) {
            val at = spot(what)
            for (x in listOf(at.left + 1f, at.center.x, at.right - 1f)) assertEquals("$what at $x", "open", hits(what, x, at.center.y))
        }
    }

    @Test fun `the box takes a finger 22 dp around its middle, and leaves the handle the edge of the row`() {
        row(grips = true, time = "Today 18:00") {
            val title = spot(TITLE)
            // As in public/style.css: the box starts 33 dp from the card, the title 63.
            assertEquals(CARD_LEFT + 63.1f, title.left, 0.6f)
            val middle = CARD_LEFT + 42.1f
            for (x in listOf(middle - 21f, middle, middle + 18f)) assertEquals("box at $x", "tick", hits("box", x, title.center.y))
            for (x in listOf(CARD_LEFT + 5f, CARD_LEFT + 13f, CARD_LEFT + 19f)) for (y in listOf(title.center.y - 20f, title.center.y + 20f)) assertEquals("handle at $x", "grip", hits("handle", x, y))
        }
        row {
            val title = spot(TITLE)
            assertEquals("no handle: the title moves to the left", CARD_LEFT + 40f, title.left, 0.6f)
            for (x in listOf(CARD_LEFT + 2f, CARD_LEFT + 19f, CARD_LEFT + 36f)) assertEquals("box at $x", "tick", hits("box", x, title.center.y))
        }
    }

    @Test fun `a tap on the pin lets go of the task`() = row(list = "Inbox", pinned = true) {
        val pin = place("Pinned to the top")
        assertEquals("the pin is the last one", CARD_RIGHT - 6f, pin.right, 0.6f)
        assertEquals("unpin", hits("pin", pin.center.x, pin.center.y))
        assertEquals("list", hits("list", place("Inbox").center.x, pin.center.y))
    }

    @Test fun `the line under the title starts where the title starts, in the order of the web app`() {
        row(marks = true) { assertEquals(spot(TITLE).left, spot("3 attachments").left, 0.6f) }
        row(marks = true, time = "18:00", place = "Station", note = "Bring it") {
            val lefts = listOf("18:00", "Station", "3 attachments", "Bring it").map { spot(it).left }
            assertEquals("time, place, files, notes", lefts.sorted(), lefts)
        }
    }

    private companion object {
        const val TITLE = "Pick up the parcel"
        const val LONG = "Pick up the parcel at the post office around the corner before it closes, and take the slip and a passport along"
        const val CARD_LEFT = 16f
        const val CARD_RIGHT = 411f - 16f
    }
}
