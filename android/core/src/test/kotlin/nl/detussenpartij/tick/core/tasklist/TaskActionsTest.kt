package nl.detussenpartij.tick.core.tasklist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Ticking and Undo as the screens do them, against the real data layer (in memory, offline). */
class TaskActionsTest {
    private fun rig(vararg tasks: JsonObject) = Rig(repeat = LogicRepeatEngine).also { rig ->
        runBlocking {
            rig.store.write { tx -> tasks.forEach { tx.putTask(it.asTask()) } }
            rig.server.offline = true
        }
    }

    // Everything runs on the calling thread, and the test moves the clock and expires by hand.
    private fun actions(rig: Rig) = TaskActions(rig.repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { rig.now }, autoExpire = false)

    private suspend fun rows(rig: Rig, actions: TaskActions, view: TaskView = TaskView.All) =
        TaskRows.list(view, rig.open(), rig.done(), actions.ticks.value, RowContext(TaskTimes(ZoneId.of("UTC"), "en"), rig.now))

    @Test fun `a tick shows at once, goes to the tray, and after five seconds the tray is empty`() = runBlocking {
        val rig = rig(task("a", "position" to num(1)), task("k", "parent_id" to str("a")), task("b", "position" to num(2)))
        val actions = actions(rig)
        val open = rig.open()
        actions.tick(open.first { it.id == "a" }, open.filter { it.parentId == "a" })

        assertTrue(rig.repo.task("a")!!.done)
        assertTrue("the open subtask went along", rig.repo.task("k")!!.done)
        var screen = rows(rig, actions)
        assertEquals(listOf("b"), screen.rows.map { it.id })
        assertEquals(listOf("a"), screen.tray.map { it.id })

        rig.now += Ticks.UNDO_MS - 1
        actions.expire()
        assertEquals(1, rows(rig, actions).tray.size)
        rig.now += 1
        actions.expire()
        screen = rows(rig, actions)
        assertTrue(screen.tray.isEmpty())
        assertEquals(listOf("b"), screen.rows.map { it.id })
    }

    @Test fun `Undo puts the task back where it was, with its subtasks, and it is open again in the data`() = runBlocking {
        val rig = rig(task("a", "position" to num(1)), task("k", "parent_id" to str("a")), task("b", "position" to num(2)))
        val actions = actions(rig)
        val open = rig.open()
        actions.tick(open.first { it.id == "a" }, open.filter { it.parentId == "a" })
        rig.now += 2_000
        actions.undo("a")

        val screen = rows(rig, actions)
        assertEquals(listOf("a", "k", "b"), screen.rows.map { it.id })
        assertTrue(screen.tray.isEmpty())
        assertFalse(rig.repo.task("a")!!.done)
        assertFalse(rig.repo.task("k")!!.done)
        assertNull("a second Undo has nothing to do", actions.undo("a"))
        rig.now += Ticks.RESTORE_MS
        actions.expire()
        assertTrue(actions.ticks.value.isEmpty())
    }

    @Test fun `who asked the phone for more time to act has Undo that long, also for a repeating task`() = runBlocking {
        val rig = rig(task("a"), task("r", "remind_at" to str("2026-01-05T08:00:00.000Z"), "repeat" to buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2026-01-05T08:00:00.000Z"); put("at", "2026-01-05T08:00:00.000Z") }))
        val actions = TaskActions(rig.repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { rig.now }, autoExpire = false, undoMs = { 30_000 })
        rig.open().forEach { actions.tick(it) }
        val moved = rig.repo.task("r")!!.repeat!!.at
        rig.now += 29_000
        actions.expire()
        assertEquals(setOf("a", "r"), actions.ticks.value.keys)
        actions.undo("a")
        actions.undo("r")
        assertFalse(rig.repo.task("a")!!.done)
        assertTrue("its time is back", rig.repo.task("r")!!.repeat!!.at != moved)
        actions.tick(rig.repo.task("a")!!)
        rig.now += 30_000
        actions.expire()
        assertTrue(actions.ticks.value.isEmpty())
    }

    @Test fun `a task that came back is not drawn from memory longer because another one still has Undo`() = runBlocking {
        val rig = rig(task("a"), task("b"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val start = System.nanoTime()
        val actions = TaskActions(rig.repo, scope, clock = { (System.nanoTime() - start) / 1_000_000 }, undoMs = { 60_000 })
        rig.open().forEach { actions.tick(it)!!.join() }
        actions.undo("a")!!.join()
        withTimeout(Ticks.RESTORE_MS + 2_000) { actions.ticks.first { "a" !in it } }
        assertEquals(setOf("b"), actions.ticks.value.keys)
        scope.cancel()
    }

    @Test fun `Undo after its time does nothing`() = runBlocking {
        val rig = rig(task("a"))
        val actions = actions(rig)
        actions.tick(rig.open().single())
        rig.now += Ticks.UNDO_MS
        actions.expire()
        assertNull(actions.undo("a"))
        assertTrue(rig.repo.task("a")!!.done)
    }

    @Test fun `a ticked subtask stays under its parent with Undo`() = runBlocking {
        val rig = rig(task("a"), task("k1", "parent_id" to str("a"), "position" to num(1)), task("k2", "parent_id" to str("a"), "position" to num(2)))
        val actions = actions(rig)
        actions.tick(rig.open().first { it.id == "k1" })
        var screen = rows(rig, actions)
        assertEquals(listOf("a", "k2", "k1"), screen.rows.map { it.id })
        assertTrue(screen.rows.last().pending)
        assertEquals(1 to 2, screen.rows[0].subDone to screen.rows[0].subTotal)

        actions.undo("k1")
        screen = rows(rig, actions)
        assertEquals(listOf("a", "k1", "k2"), screen.rows.map { it.id })
        assertFalse(screen.rows.any { it.pending })
    }

    @Test fun `a repeating task moves on at once and stays in the list with Undo`() = runBlocking {
        val every = buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", "2030-01-07T09:00:00.000Z")
            put("at", "2030-01-07T09:00:00.000Z")
        }
        val rig = rig(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to every))
        val actions = actions(rig)
        actions.tick(rig.open().single())

        var row = rows(rig, actions).rows.single()
        assertTrue(row.pending && row.checked)
        assertEquals(Instant.parse("2030-01-08T09:00:00Z"), row.task.remindAt)
        assertEquals(TickKind.Repeat, actions.ticks.value.getValue("r").kind)
        assertEquals("2030-01-08T09:00:00.000Z", actions.ticks.value.getValue("r").movedTo)

        actions.undo("r")
        row = rows(rig, actions).rows.single()
        assertFalse(row.pending)
        assertEquals(Instant.parse("2030-01-07T09:00:00Z"), row.task.remindAt)
    }

    @Test fun `a tick on a time that has passed meanwhile does not tick the next one`() = runBlocking {
        val weekly = buildJsonObject {
            put("rule", "FREQ=WEEKLY")
            put("start", "2030-01-07T09:00:00.000Z")
            put("at", "2030-01-07T09:00:00.000Z")
        }
        val rig = rig(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly))
        val actions = actions(rig)
        val onScreen = rig.open().single()
        rig.repo.setDone("r") // ticked in the widget; this screen has not drawn it yet
        val next = rig.open().single()
        assertEquals("2030-01-14T09:00:00.000Z", next.repeat!!.at)
        actions.tick(onScreen)
        assertEquals("2030-01-14T09:00:00.000Z", rig.open().single().repeat!!.at)
        assertTrue("no Undo for what did not happen", actions.ticks.value.isEmpty())
        actions.tick(next)
        assertEquals("2030-01-21T09:00:00.000Z", rig.open().single().repeat!!.at)
    }

    @Test fun `a tick that the data layer does not take is taken back on the screen`() = runBlocking {
        val theirs = task("t", "claimed_by" to buildJsonObject { put("id", "u2"); put("name", "Alex") })
        val rig = rig(theirs)
        val actions = actions(rig)
        actions.tick(rig.open().single())
        assertTrue("not ticked: only Alex ticks it", actions.ticks.value.isEmpty())
        assertFalse(rig.repo.task("t")!!.done)
        assertNull("a done task is not ticked again", actions.tick(task("d", "done" to kotlinx.serialization.json.JsonPrimitive(true)).asTask()))
    }

    @Test fun `a new task and reopening a done one go through to the data`() = runBlocking {
        val rig = rig(task("d", "done" to kotlinx.serialization.json.JsonPrimitive(true), "done_at" to str("2030-01-07T08:00:00.000Z")))
        val actions = actions(rig)
        actions.add("Call Sam", "Home", Instant.parse("2030-01-07T10:00:00Z"))
        val made = rig.repo.openTasks.first().single()
        assertEquals(listOf("Call Sam", "Home"), listOf(made.title, made.list))
        assertEquals(Instant.parse("2030-01-07T10:00:00Z"), made.remindAt)
        actions.reopen("d")
        assertFalse(rig.repo.task("d")!!.done)
    }
}
