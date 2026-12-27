package nl.detussenpartij.tick.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.testing.LateAnswer
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.WEEKLY
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A slow server: what somebody does while an answer is on its way stays on the screen when that (older) answer
 * arrives, and the next tap is about what the screen shows. Each test holds the list the server gave after one change,
 * makes the next change, lets the list arrive and looks before that next change got its answer.
 */
class WaitingOnTopTest {
    private var rig = rig()
    private val server get() = rig.server

    private fun rig() = Rig(repeat = WEEKLY, io = Dispatchers.IO).also { it.server.repeat = WEEKLY }

    private val first = "2030-01-07T09:00:00.000Z"
    private val second = "2030-01-14T09:00:00.000Z"
    private val third = "2030-01-21T09:00:00.000Z"

    private fun repeating(id: String = "r") = task(id, "remind_at" to str(first), "notified" to bool(true), "repeat" to buildJsonObject {
        put("rule", "FREQ=WEEKLY")
        put("start", first)
        put("at", first)
    })

    private suspend fun shown(id: String = "r"): Task = rig.repo.task(id)!!
    private suspend fun at(id: String = "r"): String = shown(id).repeat!!.at
    private fun serverAt(id: String = "r"): String? = server.tasks.getValue(id).child("repeat")?.text("at")

    private val list = { r: HttpRequest -> r.line() == "GET /api/tasks" }
    private val patch = { r: HttpRequest -> r.method == "PATCH" }

    /** [before] is sent; the list that follows it is held while [after] is done; then it arrives and [look] looks. */
    private suspend fun during(before: suspend () -> Unit, after: suspend () -> Unit, next: (HttpRequest) -> Boolean = patch, look: suspend () -> Unit) {
        val fetched = LateAnswer(rig, list)
        before()
        fetched.await()
        val sent = LateAnswer(rig, next)
        rig.now += 3_000
        after()
        look()
        fetched.open()
        sent.await() // the round that brought the list is over, the change made meanwhile is on its way
        look()
        rig.now += 3_000
        sent.open()
    }

    /** Everything went out and came back: the phone and the server say the same. */
    private suspend fun settle() {
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(0, rig.state().waiting)
        for (t in rig.open()) assertEquals(server.tasks.getValue(t.id), t.json)
    }

    /** The trial of 2.0.0-m6e: tick, Undo and tick again on a server that takes 1 to 2 seconds lost the last tick. */
    @Test fun `tick, undo and tick again of a repeating task counts, and the date does not jump`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        val fetched = LateAnswer(rig, list)
        rig.repo.setDone("r", at())
        fetched.await()
        val undone = LateAnswer(rig, patch)
        rig.now += 3_000
        rig.repo.undoDone("r")
        assertEquals(first, at())
        fetched.open()
        undone.await()
        assertEquals("the list from before the undo came in", first, at())
        assertTrue("as it was, sent reminder included", shown().notified)

        rig.now += 3_000
        assertTrue(rig.repo.setDone("r", at()))
        assertEquals(second, at())
        undone.open()
        settle()
        assertEquals(second, at())
        assertEquals(second, serverAt())
        val ticks = rig.transport.requests.filter { it.method == "PATCH" }.map { it.json() }
        assertEquals(listOf(first, null, first), ticks.map { it.text("occurrence") })
    }

    @Test fun `an undo of the second tick goes back to the second time, whatever older lists say`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        rig.repo.setDone("r")
        settle()
        during(before = { rig.repo.setDone("r", second) }, after = { rig.repo.undoDone("r") }) { assertEquals(second, at()) }
        settle()
        assertEquals(second, serverAt())
    }

    @Test fun `several taps that wait together are all put on top of an older list`() = runBlocking {
        server.put(repeating(), task("k", "parent_id" to str("r"), "done" to bool(true), "done_at" to str("2030-01-06T10:00:00.000Z")))
        rig.repo.refresh()
        during(
            before = { rig.repo.setDone("r") },
            after = {
                rig.repo.undoDone("r")
                assertTrue("a subtask that was done is done again", shown("k").done)
                rig.repo.setDone("r")
                rig.repo.undoDone("r")
            },
        ) {
            assertEquals(first, at())
            assertTrue(shown("k").done)
        }
        settle()
        assertEquals(first, serverAt())
        assertEquals(true, server.tasks.getValue("k").flag("done"))
    }

    /** The widget keeps its row with Undo when Android stops the app; the step has to be known then too. */
    @Test fun `an undo after the app was stopped and started turns that step back at once`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        rig.repo.setDone("r")
        settle()
        val before = rig
        rig = before.again(repeat = WEEKLY, io = Dispatchers.IO)
        rig.repo.load()
        before.server.offline = true
        rig.repo.undoDone("r")
        assertEquals(first, at())
        assertTrue(rig.repo.setDone("r", at()))
        before.server.offline = false
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(second, at())
        assertEquals(second, before.server.tasks.getValue("r").child("repeat")!!.text("at"))
    }

    @Test fun `an undo that waits stays on top when the app was stopped meanwhile`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        rig.repo.setDone("r")
        settle()
        val before = rig
        before.server.offline = true
        rig.repo.undoDone("r")
        rig.repo.refresh()
        rig = before.again(repeat = WEEKLY, io = Dispatchers.IO)
        // The list comes in, the changes do not get through yet.
        before.server.offline = false
        before.server.intercept = { r -> if (r.method == "PATCH") json("{}", 503) else null }
        rig.repo.refresh()
        assertEquals(1, rig.state().waiting)
        assertEquals(first, at())
        before.server.intercept = { null }
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(first, before.server.tasks.getValue("r").child("repeat")!!.text("at"))
    }

    @Test fun `a later step made on another device is not turned back`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        val fetched = LateAnswer(rig, list)
        // The list the phone gets is already of after the tick on the other device.
        server.intercept = { r ->
            if (list(r)) server.put(repeating().let { JsonObject(it + mapOf("remind_at" to str(third), "repeat" to JsonObject(it.child("repeat")!! + ("at" to str(third))))) })
            null
        }
        rig.repo.setDone("r")
        fetched.await()
        server.intercept = { null }
        val undone = LateAnswer(rig, patch)
        rig.repo.undoDone("r")
        fetched.open()
        undone.await()
        assertEquals(third, at())
        undone.open()
        settle()
        assertEquals(third, serverAt())
    }

    @Test fun `a new time set after a tick stays, and the tick after it counts`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        val moved = "2030-01-15T10:00:00.000Z"
        during(before = { rig.repo.setDone("r") }, after = { rig.repo.editTask("r") { put("remind_at", moved) } }) {
            assertEquals(moved, shown().json.text("remind_at"))
            assertEquals(second, at())
        }
        assertTrue(rig.repo.setDone("r", at()))
        settle()
        assertEquals(third, serverAt())
        assertEquals(third, shown().json.text("remind_at"))
    }

    @Test fun `tick, undo and tick again of a plain task with subtasks`() = runBlocking {
        server.put(task("a"), task("k", "parent_id" to str("a")), task("old", "parent_id" to str("a"), "done" to bool(true), "done_at" to str("2030-01-01T10:00:00.000Z")))
        rig.repo.refresh()
        during(before = { rig.repo.setDone("a") }, after = { rig.repo.undoDone("a") }) {
            assertEquals(listOf(false, false, true), listOf("a", "k", "old").map { shown(it).done })
        }
        assertTrue(rig.repo.setDone("a"))
        assertTrue(shown("k").done)
        settle()
        assertEquals(listOf(true, true, true), listOf("a", "k", "old").map { server.tasks.getValue(it).flag("done") })
    }

    /** The background round asks for the open tasks only (`Parts.TASKS`): a task just taken back is not among them, nor among the done ones here. */
    @Test fun `a task taken back stays there when only the open tasks were fetched`() = runBlocking {
        server.put(task("a"), task("k", "parent_id" to str("a")))
        rig.repo.refresh()
        // The tick goes out with a round that fetches the open tasks and nothing else.
        server.offline = true
        rig.repo.setDone("a")
        rig.repo.refresh()
        server.offline = false
        val fetched = LateAnswer(rig, list)
        val round = Thread { runBlocking { rig.engine.sync(Parts.TASKS, byUser = true) } }.also { it.start() }
        fetched.await()
        val undone = LateAnswer(rig, patch)
        rig.repo.undoDone("k")
        assertFalse(shown("a").done)
        fetched.open()
        undone.await()
        round.join()
        assertEquals("opening a subtask opens its task", listOf(false, false), listOf("a", "k").map { rig.repo.task(it)?.done })
        assertTrue(rig.repo.setDone("a"))
        undone.open()
        settle()
        assertEquals(listOf(true, true), listOf("a", "k").map { server.tasks.getValue(it).flag("done") })
    }

    /** Opened again from a search: the server has it among the done ones, but not among the newest hundred the phone asks for. */
    @Test fun `an old done task opened again stays while that waits`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        val old = task("old", "done" to bool(true), "done_at" to str("2020-01-01T10:00:00.000Z"))
        server.put(old)
        server.intercept = { r -> if ("done=1" in r.url) json("[]") else null }
        during(before = { rig.repo.setDone("a") }, after = { rig.repo.undoDone(Task.fromJson(old)!!) }) {
            assertFalse(shown("old").done)
        }
        settle()
        assertEquals(false, server.tasks.getValue("old").flag("done"))
    }

    @Test fun `a title changed twice keeps the last one, also when the answer to the first comes later`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        val one = LateAnswer(rig, patch)
        rig.repo.editTask("a") { put("title", "One") }
        one.await()
        val two = LateAnswer(rig) { patch(it) && it.json().text("title") == "Two" }
        rig.repo.editTask("a") { put("title", "Two") }
        one.open()
        two.await()
        assertEquals("Two", shown("a").title)
        rig.repo.editTask("a") { put("title", "Three") }
        two.open()
        settle()
        assertEquals("Three", server.title("a"))
        assertEquals("light changes fetch no list", 1 + 1, rig.transport.lines().count { it == "GET /api/tasks" })
    }

    @Test fun `delete, put back and delete again`() = runBlocking {
        server.put(task("a"), task("k", "parent_id" to str("a")))
        rig.repo.refresh()
        during(before = { rig.repo.deleteTask("a") }, after = { rig.repo.restoreTask("a") }, next = { it.url.endsWith("/restore") }) {
            assertEquals(listOf(false, false), listOf("a", "k").map { shown(it).deleted })
        }
        rig.repo.deleteTask("a")
        assertTrue(shown("a").deleted)
        settle()
        assertTrue(shown("a").deleted)
        assertNotNull(server.tasks.getValue("a").text("deleted_at"))
    }

    @Test fun `a task put back and ticked meanwhile is ticked once`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        during(
            before = { rig.repo.deleteTask("r") },
            after = {
                rig.repo.restoreTask("r")
                rig.repo.setDone("r", at())
            },
            next = { it.url.endsWith("/restore") },
        ) {
            assertFalse(shown().deleted)
            assertEquals(second, at())
        }
        settle()
        assertEquals(second, serverAt())
    }

    @Test fun `what another device changed comes in beside what waits here`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        server.intercept = { r ->
            if (list(r)) server.put(JsonObject(server.tasks.getValue("r") + ("title" to str("Renamed elsewhere"))))
            null
        }
        val fetched = LateAnswer(rig, list)
        rig.repo.setDone("r")
        fetched.await()
        val undone = LateAnswer(rig, patch)
        rig.repo.undoDone("r")
        fetched.open()
        undone.await()
        assertEquals("Renamed elsewhere", shown().title)
        assertEquals(first, at())
        undone.open()
        settle()
    }

    @Test fun `ticks and undos made without a connection arrive as they were made`() = runBlocking {
        server.put(repeating())
        rig.repo.refresh()
        server.offline = true
        rig.repo.setDone("r")
        rig.now += 2_000
        rig.repo.undoDone("r")
        rig.now += 2_000
        rig.repo.setDone("r")
        assertEquals(second, at())
        server.offline = false
        settle()
        assertEquals(second, serverAt())
        assertNull(rig.state().errorKey)
    }

    @Test fun `subtasks of a repeating task ticked while the undo of that task waits`() = runBlocking {
        server.put(repeating(), task("k", "parent_id" to str("r")))
        rig.repo.refresh()
        during(
            before = { rig.repo.setDone("r") },
            after = {
                rig.repo.undoDone("r")
                rig.repo.setDone("k")
            },
        ) {
            assertEquals(first, at())
            assertTrue(shown("k").done)
        }
        settle()
        assertEquals(true, server.tasks.getValue("k").flag("done"))
        assertEquals(JsonNull, server.tasks.getValue("r")["done_at"])
    }
}
