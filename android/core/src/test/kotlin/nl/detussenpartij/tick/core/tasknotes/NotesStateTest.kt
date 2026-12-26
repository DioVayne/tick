package nl.detussenpartij.tick.core.tasknotes

import androidx.compose.runtime.saveable.SaverScope
import nl.detussenpartij.tick.logic.Markdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notes of a task: read view or field, what is saved when, and ticking a checklist line, as public/editor.js. */
class NotesStateTest {
    @Test fun `a tap opens the field with the text as it is`() {
        val state = NotesState("Buy **milk**")
        assertFalse(state.editing)
        state.edit()
        assertTrue(state.editing)
        assertEquals("Buy **milk**", state.draft)
        // A second tap changes nothing.
        state.change("Buy **oat milk**")
        state.edit()
        assertEquals("Buy **oat milk**", state.draft)
    }

    @Test fun `typing passes the text on, and the read view keeps the old text until writing ends`() {
        val state = NotesState("one")
        state.edit()
        assertEquals("one two", state.change("one two"))
        assertEquals("one", state.text)
        // Nothing changed: nothing to pass on.
        assertNull(state.change("one two"))
        assertEquals("one two", state.finish())
        assertFalse(state.editing)
        assertEquals("one two", state.text)
    }

    @Test fun `ending without a change still gives the text to save, once`() {
        val state = NotesState("same")
        state.edit()
        assertEquals("same", state.finish())
        // The field is gone: losing the focus after Done does not save again.
        assertNull(state.finish())
        assertNull(state.change("typed into nothing"))
        assertEquals("same", state.text)
    }

    @Test fun `a refresh never overwrites what is being typed`() {
        val state = NotesState("old")
        state.setValue("from the server")
        assertEquals("from the server", state.text)
        state.edit()
        state.change("my words")
        state.setValue("another refresh")
        assertEquals("my words", state.draft)
        assertEquals("my words", state.finish())
        assertEquals("my words", state.text)
    }

    @Test fun `notes are cut off at the length the server takes`() {
        val state = NotesState()
        state.edit()
        val long = "a".repeat(NotesState.MAX + 50)
        assertEquals(NotesState.MAX, state.change(long)?.length)
        // More of the same beyond the end changes nothing.
        assertNull(state.change(long + "b"))
        assertEquals(10_000, state.finish()?.length)
    }

    @Test fun `boxes that are ticked quickly stay ticked while the first is still being saved`() {
        val none = "- [ ] milk\n- [ ] bread"
        val state = NotesState(none)
        val milk = state.toggle(0)
        val both = state.toggle(1)
        assertTrue(state.saving)
        state.setValue(milk)
        assertEquals("the first comes back, the second is not taken away", both, state.text)
        assertEquals("and a third tap builds on it", "- [ ] milk\n- [x] bread", state.toggle(0))
        state.setValue(both)
        state.setValue("- [ ] milk\n- [x] bread")
        assertEquals("- [ ] milk\n- [x] bread", state.text)
        assertFalse(state.saving)
        // Someone else changes the notes: that shows.
        state.toggle(0)
        state.setValue("Sam wrote this")
        assertEquals("Sam wrote this", state.text)
        // What never came back does not count for ever.
        state.edit()
        state.finish()
        state.setValue(none)
        state.toggle(0)
        state.toggle(0)
        state.settle(none)
        assertFalse(state.saving)
        state.setValue(milk)
        assertEquals(milk, state.text)
    }

    @Test fun `a box ticks its own line and nothing else`() {
        val text = "Shopping\n\n- [ ] milk\n- [x] bread\n  - [ ] wholemeal\n\n1. [ ] call Sam"
        val state = NotesState(text)
        val boxes = boxes(text)
        assertEquals(listOf(false, true, false, false), boxes.map { it.checked })
        assertEquals("Shopping\n\n- [x] milk\n- [x] bread\n  - [ ] wholemeal\n\n1. [ ] call Sam", state.toggle(boxes[0].line))
        assertEquals("Shopping\n\n- [x] milk\n- [ ] bread\n  - [ ] wholemeal\n\n1. [ ] call Sam", state.toggle(boxes[1].line))
        assertEquals("Shopping\n\n- [x] milk\n- [ ] bread\n  - [x] wholemeal\n\n1. [ ] call Sam", state.toggle(boxes[2].line))
        assertEquals("Shopping\n\n- [x] milk\n- [ ] bread\n  - [x] wholemeal\n\n1. [x] call Sam", state.toggle(boxes[3].line))
        // And back again.
        for (box in boxes) state.toggle(box.line)
        assertEquals(text, state.text)
    }

    @Test fun `a line without a box is left alone`() {
        val state = NotesState("no box here\n- [ ] one")
        assertEquals("no box here\n- [ ] one", state.toggle(0))
        assertEquals("no box here\n- [x] one", state.toggle(1))
        assertEquals("no box here\n- [x] one", state.toggle(99))
    }

    @Test fun `what was being typed survives a rotation`() {
        val state = NotesState("saved")
        state.edit()
        state.change("saved and more")
        val saved = with(NotesState.Saver) { SaverScope { true }.save(state) }
        val back = NotesState.Saver.restore(saved!!)!!
        assertTrue(back.editing)
        assertEquals("saved", back.text)
        assertEquals("saved and more", back.draft)
        assertEquals("saved and more", back.finish())
    }

    private fun boxes(text: String): List<Markdown.Task> {
        fun of(items: List<Markdown.Item>): List<Markdown.Task> = items.flatMap { listOfNotNull(it.task) + of(it.children) }
        return Markdown.parse(text).filterIsInstance<Markdown.Block.Items>().flatMap { of(it.items) }
    }
}
