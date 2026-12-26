package nl.detussenpartij.tick.core.store

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.store.room.TickDatabase
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.uuid
import nl.detussenpartij.tick.core.testing.write
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Rows larger than Android can hand over in one piece. A query gives its rows through a window of 2 MB; SQLite writes a
 * larger row without a word, and every read of it fails (`SQLiteBlobTooBigException`). Whatever is in the database
 * must stay readable: what waits in the outbox exists nowhere else, and one row that cannot be read used to close the
 * app at every start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BigRowTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val open = ArrayList<RoomStore>()

    private fun store(file: String) = RoomStore { TickDatabase.open(context, file) }.also { open += it }

    @After fun close() = open.forEach { it.close() }

    /** Text of one, two, three and four bytes a character, so a cut at any byte would show. */
    private fun long(chars: Int) = buildString { while (length < chars) append("aé語😀 \"quoted\"\n") }

    private fun op(id: String, body: String, task: String? = null) = OutboxOp(type = OpType.CREATE, taskId = id, body = body, at = 5, title = id, task = task)

    @Test fun `a named value of many megabytes is read as it was written`() = runBlocking {
        val value = long(3_000_000)
        val first = store("meta.db")
        first.write { it.setMeta("big", value) }
        assertTrue(value == first.read { it.meta("big") })
        assertTrue(value == first.meta("big").first())
        first.close()
        val again = store("meta.db")
        assertTrue(value == again.meta("big").first())
        // And it can be replaced and removed.
        again.write { it.setMeta("big", "small") }
        assertEquals("small", again.meta("big").first())
        again.write { it.setMeta("big", null) }
        assertEquals(null, again.meta("big").first())
    }

    @Test fun `a reader that is there while a value grows and shrinks sees every state`() = runBlocking {
        val store = store("grow.db")
        store.write { it.setMeta("big", "small") }
        val big = long(3_000_000)
        val seen = async(Dispatchers.IO) {
            val got = ArrayList<Int>()
            store.meta("big").first { got += it?.length ?: -1; it == "end" }
            got
        }
        while (!seen.isActive) Thread.sleep(5)
        Thread.sleep(300)
        store.write { it.setMeta("big", big) }
        Thread.sleep(1500)
        store.write { it.setMeta("big", "end") }
        assertEquals(listOf(5, big.length, 3), seen.await())
    }

    @Test fun `a change that is too large does not take the others along, and the order stays`() = runBlocking {
        val big = long(1_500_000)
        val first = store("outbox.db")
        first.write { tx ->
            tx.addOp(op("before", "{}"))
            tx.addOp(op("big", big, big))
            tx.addOp(op("after", "{}", task = "{}"))
        }
        first.close()
        val store = store("outbox.db")
        for (ops in listOf(store.read { it.ops() }, store.outbox().first())) {
            assertEquals(listOf("before", "big", "after"), ops.map { it.taskId })
            assertTrue(ops[1].body == big && ops[1].task == big)
            assertEquals(null, ops[0].task)
            assertEquals("{}", ops[2].task)
            assertEquals(listOf(5L, 5L, 5L), ops.map { it.at })
        }
        // It can be set aside and removed like any other.
        store.write { tx -> tx.updateOp(tx.ops()[1].copy(aside = Aside(400, "err.too_long", null, 9))) }
        assertEquals(Aside(400, "err.too_long", null, 9), store.read { it.ops() }[1].aside)
        store.write { tx -> tx.removeOp(tx.ops()[1].seq) }
        assertEquals(listOf("before", "after"), store.outbox().first().map { it.taskId })
    }

    @Test fun `a task with a note of megabytes stays readable, with the tasks around it`() = runBlocking {
        val note = long(1_800_000)
        val first = store("tasks.db")
        first.write { tx ->
            tx.putTask(task("a").asTask())
            tx.putTask(task("big", "description" to str(note)).asTask())
            tx.putTask(task("kid", "parent_id" to str("big"), "description" to str(note)).asTask())
            tx.putTask(task("done", "done" to bool(true), "done_at" to str("2030-01-02T10:00:00.000Z"), "description" to str(note)).asTask())
        }
        first.close()
        val store = store("tasks.db")
        assertEquals(setOf("a", "big", "kid"), store.openTasks().first().map { it.id }.toSet())
        assertTrue(store.openTasks().first().first { it.id == "big" }.description == note)
        assertEquals(listOf("done"), store.doneTasks().first().map { it.id })
        store.read { tx ->
            assertEquals(4, tx.allTasks().size)
            assertTrue(tx.task("big")!!.description == note)
            assertEquals(listOf("kid"), tx.kids("big").map { it.id })
        }
    }

    // ---------- the way there: what the app itself does ----------

    @Test fun `300 completed tasks with long notes in a shared list, and invitations with long notes`() = runBlocking {
        val note = "x".repeat(8_000)
        val done = JsonArray((1..300).map { task(uuid(it), "description" to str(note), "list" to str("Trip"), "done" to bool(true), "done_at" to str("2030-01-02T10:00:00.000Z"), "shared_list" to str("sl1")) })
        val invites = JsonArray((1..300).map { n ->
            buildJsonObject {
                put("id", "i$n")
                put("mode", "shared")
                putJsonObject("from") { put("name", "Alex") }
                putJsonObject("task") { put("title", "Task $n"); put("description", note) }
            }
        })
        val store = store("shared.db")
        val rig = Rig(wrap = { store })
        rig.server.intercept = { r ->
            when (r.line()) {
                "GET /api/shares/people" -> json("""[{"id":"u2","name":"Alex"}]""")
                "GET /api/shares/incoming" -> json(invites.toString())
                "GET /api/shared-lists/incoming" -> json("[]")
                "GET /api/tasks?shared_done=1" -> json(done.toString())
                "GET /api/lists" -> json("""[{"name":"Trip","id":"l1","open":0,"shared":{"id":"sl1","mine":true,"owner":{"id":"u1","name":"Sam"},"members":[{"user_id":"u2","name":"Alex","status":"accepted"}]}}]""")
                else -> null
            }
        }
        rig.repo.refresh()
        assertEquals(Online.Ok(), rig.repo.sharing.refresh())
        val state = rig.repo.sharing.state.first()
        assertEquals(300, state.sharedDone.size)
        assertEquals(300, state.invites.size)
        assertEquals("the notes are kept: a completed task that is opened again without a connection takes them along", note, state.sharedDone[7].description)
        // Once more, now over what the phone has.
        assertEquals(Online.Ok(), rig.repo.sharing.refresh())
        assertEquals(300, rig.repo.sharing.state.first().sharedDone.size)
        // Another start of the app.
        store.close()
        val later = Rig(wrap = { store("shared.db") })
        assertEquals(300, later.repo.sharing.state.first().sharedDone.size)
    }

    @Test fun `a change that is far too long does not hold up the ones before and after it`() = runBlocking {
        val store = store("send.db")
        val rig = Rig(wrap = { store })
        rig.repo.refresh()
        rig.server.offline = true
        val before = rig.repo.addTask("Before")
        val big = rig.repo.addTask("Much", more = buildJsonObject { put("description", "語".repeat(400_000)) })
        val after = rig.repo.addTask("After")
        assertEquals(3, rig.repo.syncState.first().waiting)
        store.close()

        val later = Rig(wrap = { store("send.db") })
        later.server.intercept = { r ->
            if (r.method == "POST" && (r.body?.length ?: 0) > 20_000) refusal(400, "err.too_long") else null
        }
        assertEquals(listOf(before, big, after), store("send.db").read { it.ops() }.map { it.taskId })
        assertEquals(SyncResult.Ok, later.repo.refresh())
        assertEquals(setOf("Before", "After"), later.server.tasks.values.map { it.text("title") }.toSet())
    }
}
