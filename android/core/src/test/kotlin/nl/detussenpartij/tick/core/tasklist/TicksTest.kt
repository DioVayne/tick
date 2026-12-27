package nl.detussenpartij.tick.core.tasklist

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Just ticked": how long Undo is offered and where a ticked task stands meanwhile (the tray rules of public/render.js). */
class TicksTest {
    private fun plain(id: String, pos: Int = 0) = task(id, "position" to num(pos)).asTask()
    private fun sub(id: String, parent: String, pos: Int = 0) = task(id, "parent_id" to str(parent), "position" to num(pos)).asTask()
    private fun repeating(id: String) = task(
        id, "remind_at" to str("2030-01-07T09:00:00.000Z"),
        "repeat" to buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2030-01-07T09:00:00.000Z"); put("at", "2030-01-07T09:00:00.000Z") },
    ).asTask()

    private fun tick(t: Task, at: Long = 1_000, kids: List<Task> = emptyList(), restoring: Long? = null) =
        t.id to Tick(t, kids, at, Ticks.kindOf(t), restoring)

    @Test fun `a task is plain, a subtask or repeating`() {
        assertEquals(TickKind.Plain, Ticks.kindOf(plain("a")))
        assertEquals(TickKind.Sub, Ticks.kindOf(sub("k", "a")))
        assertEquals(TickKind.Repeat, Ticks.kindOf(repeating("r")))
    }

    @Test fun `undo is offered for five seconds`() {
        val ticks = mapOf(tick(plain("a"), at = 1_000), tick(plain("b"), at = 3_000))
        assertSame("nothing to drop: the same map, so nothing is drawn again", ticks, Ticks.expire(ticks, 5_999))
        assertEquals(setOf("b"), Ticks.expire(ticks, 6_000).keys)
        assertEquals(setOf("b"), Ticks.expire(ticks, 7_999).keys)
        assertTrue(Ticks.expire(ticks, 8_000).isEmpty())
        assertEquals(6_000L, Ticks.nextExpiry(ticks))
        assertNull(Ticks.nextExpiry(emptyMap()))
    }

    @Test fun `a task on its way back is forgotten three seconds after Undo, whenever it was ticked`() {
        val ticks = mapOf(tick(plain("a"), at = 1_000, restoring = 5_500))
        assertEquals(8_500L, Ticks.nextExpiry(ticks))
        assertEquals(1, Ticks.expire(ticks, 8_499).size)
        assertTrue(Ticks.expire(ticks, 8_500).isEmpty())
    }

    @Test fun `without ticks the open tasks are shown as they are`() {
        val open = listOf(plain("a"), plain("b"))
        val shown = Ticks.apply(open, emptyMap())
        assertSame(open, shown.tasks)
        assertTrue(shown.pending.isEmpty() && shown.tray.isEmpty())
    }

    @Test fun `a ticked plain task leaves the list with its subtasks and stands in the tray, also while the database still has it open`() {
        val a = plain("a")
        val open = listOf(a, sub("k", "a"), plain("b"))
        val shown = Ticks.apply(open, mapOf(tick(a, kids = listOf(sub("k", "a")))))
        assertEquals(listOf("b"), shown.tasks.map { it.id })
        assertEquals(listOf("a"), shown.tray.map { it.task.id })
        // and the same when the database has caught up
        assertEquals(listOf("b"), Ticks.apply(listOf(plain("b")), mapOf(tick(a))).tasks.map { it.id })
    }

    @Test fun `the tray holds the oldest first`() {
        val shown = Ticks.apply(emptyList(), mapOf(tick(plain("late"), at = 3_000), tick(plain("early"), at = 1_000), tick(plain("mid"), at = 2_000)))
        assertEquals(listOf("early", "mid", "late"), shown.tray.map { it.task.id })
    }

    @Test fun `a ticked subtask stays under its parent as ticked, also when the database no longer has it open`() {
        val a = plain("a")
        val k = sub("k", "a")
        val before = Ticks.apply(listOf(a, k), mapOf(tick(k)))
        assertEquals(listOf("a", "k"), before.tasks.map { it.id })
        assertEquals(setOf("k"), before.pending)
        val after = Ticks.apply(listOf(a), mapOf(tick(k)))
        assertEquals(listOf("a", "k"), after.tasks.map { it.id })
        assertEquals(setOf("k"), after.pending)
        assertTrue(after.tray.isEmpty())
    }

    @Test fun `a ticked subtask goes along when its parent is ticked after it`() {
        val a = plain("a")
        val k = sub("k", "a")
        val shown = Ticks.apply(emptyList(), mapOf(tick(k, at = 1_000), tick(a, at = 2_000)))
        assertTrue(shown.tasks.isEmpty())
        assertEquals(listOf("a"), shown.tray.map { it.task.id })
    }

    @Test fun `a repeating task stays in place as ticked while it is open, and goes to the tray when its rhythm ended`() {
        val r = repeating("r")
        val moved = Ticks.apply(listOf(r, plain("b")), mapOf(tick(r)))
        assertEquals(listOf("r", "b"), moved.tasks.map { it.id })
        assertEquals(setOf("r"), moved.pending)
        assertTrue(moved.tray.isEmpty())
        val ended = Ticks.apply(listOf(plain("b")), mapOf(tick(r)))
        assertEquals(listOf("b"), ended.tasks.map { it.id })
        assertEquals(listOf("r"), ended.tray.map { it.task.id })
    }

    @Test fun `after Undo a repeating task shows the day it goes back to at once, not first the next one`() {
        fun on(day: String, title: String = "r") = task(
            "r", "title" to str(title), "remind_at" to str(day),
            "repeat" to buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2030-01-07T09:00:00.000Z"); put("at", day) },
        ).asTask()
        val (first, next, later) = listOf("2030-01-07T09:00:00.000Z", "2030-01-08T09:00:00.000Z", "2030-01-20T09:00:00.000Z")
        fun shown(database: Task, movedTo: String?): Task {
            val back = mapOf("r" to Tick(on(first), emptyList(), 1_000, TickKind.Repeat, restoringSince = 2_000, movedTo = movedTo))
            val all = Ticks.apply(listOf(plain("a"), database, plain("b")), back)
            assertEquals("in its place, once", listOf("a", "r", "b"), all.tasks.map { it.id })
            assertTrue(all.pending.isEmpty() && all.tray.isEmpty())
            return all.tasks[1]
        }
        assertEquals("the undo is not in the database yet", first, shown(on(next), movedTo = next).repeat!!.at)
        assertEquals("nor is the tick", first, shown(on(next), movedTo = null).repeat!!.at)
        assertEquals("it is: what the database has", "new title", shown(on(first, "new title"), movedTo = next).title)
        assertEquals("a new time given since counts at once", later, shown(on(later), movedTo = next).repeat!!.at)
    }

    @Test fun `after Undo the task is back at once with its subtasks, drawn from the tick until the database has it`() {
        val a = task("a", "pinned" to bool(true)).asTask()
        val k = sub("k", "a")
        val waiting = Ticks.apply(listOf(plain("b")), mapOf(tick(a, kids = listOf(k), restoring = 2_000)))
        assertEquals(setOf("a", "b", "k"), waiting.tasks.map { it.id }.toSet())
        assertTrue(waiting.tray.isEmpty() && waiting.pending.isEmpty())
        // the database has it again: nothing is drawn twice
        val back = Ticks.apply(listOf(a, k, plain("b")), mapOf(tick(a, kids = listOf(k), restoring = 2_000)))
        assertEquals(listOf("a", "k", "b"), back.tasks.map { it.id })
    }
}
