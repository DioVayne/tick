package nl.detussenpartij.tick.core.tasklist

import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.data.Positions
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Dragging a row to another place: the rules of the sortable lists in public/render.js (`taskList`: `onMove` only
 * between rows of the same kind, `onEnd` takes the neighbours of the same part for the new position).
 */
class ReorderTest {
    private val now = Instant.parse("2030-01-09T11:00:00Z").toEpochMilli()
    private val c = RowContext(TaskTimes(ZoneId.of("Europe/Amsterdam"), "en"), now, listOf("Inbox", "Home"), "u1")
    private fun t(id: String, position: Int, vararg more: Pair<String, JsonElement>): Task = task(id, "position" to num(position), *more).asTask()

    // p (pinned), q (pinned), a with subtasks a1 a2 a3, b, c with subtask c1, d
    private val tasks = listOf(
        t("p", 50, "pinned" to bool(true)), t("q", 60, "pinned" to bool(true)),
        t("a", 10), t("a1", 1, "parent_id" to str("a")), t("a2", 2, "parent_id" to str("a")), t("a3", 3, "parent_id" to str("a")),
        t("b", 20), t("c", 30), t("c1", 1, "parent_id" to str("c")), t("d", 40),
    )
    private val rows = TaskRows.list(TaskView.All, tasks, emptyList(), emptyMap(), c).rows
    private fun ids(rows: List<RowModel>?) = rows?.joinToString(" ") { it.id }

    @Test fun `the rows start in the order of the list`() {
        assertEquals("p q a a1 a2 a3 b c c1 d", ids(rows))
        assertEquals(listOf("pinned", "pinned", "open", "sub:a", "sub:a", "sub:a", "open", "open", "sub:c", "open"), rows.map(Reorder::part))
    }

    @Test fun `a top-level task takes its subtasks along, past the whole block of its neighbour`() {
        assertEquals("p q b a a1 a2 a3 c c1 d", ids(Reorder.swap(rows, "a", "b")))
        assertEquals("p q a a1 a2 a3 c c1 b d", ids(Reorder.swap(rows, "b", "c")))
        assertEquals("p q c c1 a a1 a2 a3 b d", ids(Reorder.swap(rows, "c", "a")))
        assertEquals("further than one place", "p q b c c1 d a a1 a2 a3", ids(Reorder.swap(rows, "a", "d")))
    }

    @Test fun `a subtask only moves among the subtasks of its parent, and the card keeps its corners`() {
        val moved = Reorder.swap(rows, "a1", "a3")!!
        assertEquals("p q a a2 a3 a1 b c c1 d", ids(moved))
        assertEquals(listOf(Edge.First, Edge.Middle, Edge.Middle, Edge.Last), moved.subList(2, 6).map { it.edge })
        assertNull("not to another parent", Reorder.swap(rows, "a1", "c1"))
        assertNull("not among the top-level tasks", Reorder.swap(rows, "a1", "b"))
        assertNull(Reorder.swap(rows, "b", "a1"))
    }

    @Test fun `a pinned task only changes places with pinned ones`() {
        assertEquals("q p a a1 a2 a3 b c c1 d", ids(Reorder.swap(rows, "p", "q")))
        assertNull(Reorder.swap(rows, "p", "a"))
        assertNull(Reorder.swap(rows, "a", "q"))
        assertNull(Reorder.swap(rows, "a", "a"))
        assertNull(Reorder.swap(rows, "a", "nobody"))
    }

    /** `onEnd` in render.js: previous and next row of the same part; `Positions.between` makes the number. */
    @Test fun `the new position comes from the neighbours of the same part`() {
        fun place(rows: List<RowModel>, id: String) = Reorder.neighbours(rows, id).let { (prev, next) -> Positions.between(prev, next) }
        assertEquals("between c and d", 35.0, place(Reorder.swap(rows, "a", "b")!!.let { Reorder.swap(it, "a", "c")!! }, "a")!!, 0.0)
        assertEquals("past the last", 40.0 + 1_000_000, place(Reorder.swap(rows, "a", "d")!!, "a")!!, 0.0)
        assertEquals("before the first: the pinned ones do not count", 10.0 - 1_000_000, place(Reorder.swap(rows, "d", "a")!!, "d")!!, 0.0)
        assertEquals("a subtask among its siblings", 2.5, place(Reorder.swap(rows, "a1", "a2")!!, "a1")!!, 0.0)
        assertEquals("pinned among pinned", 60.0 + 1_000_000, place(Reorder.swap(rows, "p", "q")!!, "p")!!, 0.0)
        assertNull("the only subtask has no neighbour", place(rows, "c1"))
    }

    @Test fun `one place up or down for a screen reader, and nothing at the edge`() {
        assertEquals("p q b a a1 a2 a3 c c1 d", ids(Reorder.step(rows, "a", down = true)))
        assertEquals("p q a a1 a2 a3 c c1 b d", ids(Reorder.step(rows, "c", down = false)))
        assertNull("the first unpinned task does not go up into the pinned ones", Reorder.step(rows, "a", down = false))
        assertNull(Reorder.step(rows, "d", down = true))
        assertEquals("p q a a2 a1 a3 b c c1 d", ids(Reorder.step(rows, "a2", down = false)))
        assertNull(Reorder.step(rows, "c1", down = true))
    }

    @Test fun `a row that was ticked a moment ago, and a subtask without its parent on the screen, stay where they are`() {
        val a1 = tasks.first { it.id == "a1" }
        val ticked = TaskRows.list(TaskView.All, tasks, emptyList(), mapOf("a1" to Tick(a1, emptyList(), now, Ticks.kindOf(a1))), c).rows
        assertNull(Reorder.part(ticked.first { it.id == "a1" }))
        assertNull(Reorder.swap(ticked, "a2", "a1"))
        assertEquals("a ticked row is no neighbour", null to 3.0, Reorder.neighbours(ticked, "a2"))
        // A subtask whose parent is in another list stands on its own: its place is among its siblings, not here.
        val alone = TaskRows.list(TaskView.OneList("Home"), listOf(t("h", 1, "list" to str("Home")), t("k", 5, "list" to str("Home"), "parent_id" to str("elsewhere"))), emptyList(), emptyMap(), c).rows
        assertNull(Reorder.part(alone.first { it.id == "k" }))
        assertEquals(null to null, Reorder.neighbours(alone, "h"))
    }
}
