package nl.detussenpartij.tick.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What gives way when the text is large: the words of the mark in the top bar, and a field with a long hint. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LargeTextTest {
    private val hint = "Name or email address of someone else"

    /** A list on a phone of 360 dp without a connection, with a change waiting when [waiting]. */
    private fun bar(large: Boolean, waiting: Boolean, act: AppStage.() -> Unit) {
        val tick = SampleTick("en")
        tick.server.offline = true
        if (large) tick.look.change { it.copy(textSize = TextSize.XL) }
        val stack = BackStack(listOf(Screen.Destination(Dest.TASKS, TaskView.OneList("Groceries").arg)))
        if (waiting) tick.tick("call") else runBlocking { tick.repo.refresh() }
        appStage(tick, fontScale = if (large) 1.5f else 1f, width = 360, content = { Shell(tick.features, stack) }, act = act)
    }

    @Test fun `without a connection the title keeps its room - the mark is a dot, that still says what it is`() {
        bar(large = false, waiting = false) { assertTrue(all().toString(), has("offline")) }
        lateinit var wide: Rect
        bar(large = true, waiting = false) {
            assertTrue("said by the dot: ${all()}", has("offline"))
            wide = place("Groceries", heading = true)
        }
        // The words would take a third of what the title has now; the ▾ of the list menu stands beside it.
        assertTrue("the title is ${wide.width} dp wide", wide.width > 120f)
        bar(large = true, waiting = true) {
            assertTrue(all().toString(), has("Not saved yet – no connection"))
            assertEquals(wide.width, place("Groceries", heading = true).width, 1f)
        }
    }

    private fun field(large: Boolean, act: AppStage.() -> Unit) {
        val tick = SampleTick("en")
        if (large) tick.look.change { it.copy(textSize = TextSize.XL) }
        appStage(tick, fontScale = if (large) 1.5f else 1f, content = {
            var value by remember { mutableStateOf(TextFieldValue("")) }
            Box(Modifier.width(330.dp)) { TickField(value, { value = it }, label = "Who", hint = hint) }
        }, act = act)
    }

    @Test fun `a hint that does not fit goes on to the next line, and the field does not jump when typing starts`() {
        lateinit var before: Rect
        field(large = true) {
            assertTrue(has(hint))
            assertEquals(emptyList<String>(), cut())
            before = place("Who")
            type("Who", "A")
            assertFalse("only what was typed is said", has(hint))
            assertEquals(before, place("Who"))
        }
        // At the normal size everything stands where it did: one line of text in a box of 48 dp.
        field(large = false) {
            assertTrue(has(hint))
            assertEquals(emptyList<String>(), cut())
            assertTrue("${place("Who")}", place("Who").bottom <= 38f)
        }
    }

    @Test fun `a long title in a list, a line with places and the Undo bar are whole`() {
        val tick = SampleTick("en")
        tick.look.change { it.copy(textSize = TextSize.XL) }
        val stack = BackStack(listOf(Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)))
        appStage(tick, fontScale = 1.5f, content = {
            Column {
                TimelineRow(EditIcons.Users, TickTheme.colors.accent, lead = "When I arrive at", value = "Lindenfield station, Work, Garden centre", note = "3 places")
                Box(Modifier.weight(1f)) { Shell(tick.features, stack) }
            }
        }) {
            assertTrue(all().toString(), all().any { it.startsWith("Plan Sam's birthday") })
            assertEquals(emptyList<String>(), cut())
            click("Complete: Call Sanne about the weekend")
            assertTrue(all().toString(), has("Undo"))
            assertEquals(emptyList<String>(), cut())
        }
    }
}
