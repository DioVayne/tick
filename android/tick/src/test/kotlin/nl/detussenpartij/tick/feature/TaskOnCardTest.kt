package nl.detussenpartij.tick.feature

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.TaskOnCard
import nl.detussenpartij.tick.Words
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.core.tasklist.TickKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a card of Tidy up shows of its task, without a screen: the rules of public/taskcard.js. */
class TaskOnCardTest {
    private fun task(id: String, parent: String? = null, position: Int = 1, done: Boolean = false) = Task.fromJson(buildJsonObject {
        put("id", id)
        put("title", id)
        put("list", "Inbox")
        put("position", position)
        put("done", done)
        if (parent != null) put("parent_id", parent)
    })!!

    private fun tick(task: Task, restoring: Boolean = false) = task.id to Tick(task, emptyList(), 0, TickKind.Sub, restoringSince = if (restoring) 1 else null)

    @Test fun `only the open subtasks of this task count, in their own order`() {
        val open = listOf(task("a"), task("a2", "a", 2), task("a1", "a", 1), task("a3", "a", 3, done = true), task("b1", "b"), task("b"))
        fun subs(vararg ticks: Pair<String, Tick>) = TaskOnCard.openSubs("a", open, mapOf(*ticks)).map { it.id }
        assertEquals(listOf("a1", "a2"), subs())
        assertEquals("just ticked is not open", listOf("a2"), subs(tick(open[2])))
        assertEquals("on its way back is open", listOf("a1", "a2"), subs(tick(open[2], restoring = true)))
        assertEquals(emptyList<Task>(), TaskOnCard.openSubs("a1", open, emptyMap()))
    }

    @Test fun `the line has its own word for one, and only what there is`() {
        val sub = Words(R.string.mgr_subs_one)
        val file = Words(R.string.mgr_files_one)
        assertEquals(emptyList<Words>(), TaskOnCard.counts(0, 0))
        assertEquals(listOf(sub), TaskOnCard.counts(1, 0))
        assertEquals(listOf(file), TaskOnCard.counts(0, 1))
        assertEquals(listOf(Words(R.string.mgr_subs, listOf(3)), Words(R.string.mgr_files, listOf(2))), TaskOnCard.counts(3, 2))
        assertEquals(listOf(sub, file), TaskOnCard.counts(1, 1))
    }

    @Test fun `folded it is about four lines, on a wider window six`() {
        // A line is 1.5 times the text high.
        assertEquals(4.27f, TaskOnCard.foldedHeight(15f, 411f, 891f) / 22.5f, 0.01f)
        assertEquals(4.27f, TaskOnCard.foldedHeight(15f, 599f, 891f) / 22.5f, 0.01f)
        assertEquals(6.4f, TaskOnCard.foldedHeight(15f, 600f, 891f) / 22.5f, 0.01f)
        assertEquals("with a large font as many lines", 4.27f, TaskOnCard.foldedHeight(30f, 411f, 891f) / 45f, 0.01f)
    }

    @Test fun `unfolded it is at most 36 percent of the window, and never less than folded`() {
        assertEquals(320.76f, TaskOnCard.unfoldedHeight(891f), 0.01f)
        assertEquals("on a tall tablet 512", 512f, TaskOnCard.unfoldedHeight(1600f), 0.01f)
        // A phone on its side with large letters: six lines would be more than what it unfolds to.
        assertEquals(TaskOnCard.unfoldedHeight(411f), TaskOnCard.foldedHeight(30f, 891f, 411f), 0.01f)
    }

    @Test fun `there is something to unfold when more than two pixels are left out`() {
        assertFalse(TaskOnCard.isLong(100, 100))
        assertFalse(TaskOnCard.isLong(102, 100))
        assertTrue(TaskOnCard.isLong(103, 100))
        assertFalse(TaskOnCard.isLong(20, 100))
    }

    @Test fun `the next card closes the task beside it, unless it is its own or was just ticked`() {
        val open = listOf(task("a"), task("a1", "a"), task("b"), task("b1", "b"))
        fun closes(selected: String?, vararg ticks: Pair<String, Tick>) = TaskOnCard.closes(selected, "b", open, mapOf(*ticks))
        assertFalse(closes(null))
        assertFalse(closes("b"))
        assertFalse("its subtask", closes("b1"))
        assertTrue(closes("a"))
        assertTrue(closes("a1"))
        assertFalse("Undo stays", closes("a", tick(open[0])))
        assertTrue(closes("a", tick(open[0], restoring = true)))
    }
}
