package nl.detussenpartij.tick.core.taskedit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.uuid
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Every change the detail panel and the composer make, by what is put in the outbox for the server: exactly the
 * fields `save(update(id, {…}))` in public/detail.js and `duplicateTask`, `addSubtask` and `createTop` in
 * public/store.js send. The phone has no connection here, so everything stays in the outbox to be read.
 */
class TaskEditsTest {
    private val weekly = buildJsonObject {
        put("rule", "FREQ=WEEKLY")
        put("start", "2030-01-07T09:00:00.000Z")
        put("at", "2030-01-07T09:00:00.000Z")
    }

    /** A phone with [tasks] on it and no connection; the clock stands at Monday 7 January 2030, 09:00 UTC. */
    private fun rig(vararg tasks: JsonObject) = Rig().also { rig ->
        runBlocking {
            rig.store.write { tx -> tasks.forEach { tx.putTask(it.asTask()) } }
            rig.server.offline = true
        }
    }

    private fun Rig.edits() = TaskEdits(repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)) { now }
    private fun Rig.bodies(): List<String> = runBlocking { store.read { it.ops() }.map { it.body } }
    private fun Rig.get(id: String): Task = runBlocking { repo.task(id)!! }
    private fun Job?.done() = runBlocking { this@done?.join() }

    /** The bodies in the outbox after one change to the task "a". */
    private fun sent(task: JsonObject = task("a"), change: TaskEdits.(Task) -> Job?): List<String> {
        val rig = rig(task)
        rig.edits().change(rig.get("a")).done()
        return rig.bodies()
    }

    // ---------- one field at a time ----------

    @Test fun `the title is sent clean, and not when it is empty or the same`() {
        assertEquals(listOf("""{"title":"Call Sam back"}"""), sent { title(it, "  Call Sam\n back ") })
        assertEquals(emptyList<String>(), sent { title(it, "   ") })
        assertEquals(emptyList<String>(), sent { title(it, " a ") })
        assertEquals(500, TaskEdits.cleanTitle("x".repeat(700)).length)
    }

    @Test fun `the notes are sent as they are, and not when they did not change`() {
        assertEquals(listOf("""{"description":"- [ ] one\n\n**two** "}"""), sent { description(it, "- [ ] one\n\n**two** ") })
        assertEquals(listOf("""{"description":""}"""), sent(task("a", "description" to str("old"))) { description(it, "") })
        assertEquals(emptyList<String>(), sent(task("a", "description" to str("old"))) { description(it, "old") })
    }

    @Test fun `a reminder is set and removed with remind_at`() {
        assertEquals(listOf("""{"remind_at":"2030-01-11T14:00:00.000Z"}"""), sent { remind(it, Instant.parse("2030-01-11T14:00:00Z")) })
        assertEquals(listOf("""{"remind_at":null}"""), sent(task("a", "remind_at" to str("2030-01-11T14:00:00.000Z"))) { remind(it, null) })
    }

    @Test fun `an hour more is an hour from now, as a moment`() {
        // 09:00 on the clock of the test: 10:00, whatever the old time was.
        assertEquals(listOf("""{"remind_at":"2030-01-07T10:00:00.000Z"}"""), sent(task("a", "remind_at" to str("2030-01-05T08:00:00.000Z"))) { snoozeHour(it) })
    }

    @Test fun `a rhythm is set and cleared with repeat`() {
        assertEquals(listOf("""{"repeat":"FREQ=DAILY"}"""), sent(task("a", "remind_at" to str("2030-01-11T14:00:00.000Z"))) { repeat(it, "FREQ=DAILY") })
        assertEquals(listOf("""{"repeat":null}"""), sent(task("a", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly)) { repeat(it, null) })
    }

    @Test fun `another list is sent, the same list is not`() {
        assertEquals(listOf("""{"list":"Work"}"""), sent { list(it, "Work") })
        assertEquals(emptyList<String>(), sent { list(it, "Inbox") })
    }

    @Test fun `the pin turns over`() {
        assertEquals(listOf("""{"pinned":true}"""), sent { pin(it) })
        assertEquals(listOf("""{"pinned":false}"""), sent(task("a", "pinned" to bool(true))) { pin(it) })
    }

    @Test fun `a line of a feature sets its own field`() {
        assertEquals(listOf("""{"location":{"id":"p1","on":"arrive"}}"""), sent { field(it, "location", buildJsonObject { put("id", "p1"); put("on", "arrive") }) })
        assertEquals(listOf("""{"location":null}"""), sent { field(it, "location", null) })
    }

    @Test fun `delete moves the task to the trash`() {
        val rig = rig(task("a"), task("k", "parent_id" to str("a")))
        rig.edits().delete(rig.get("a")).done()
        assertTrue(rig.get("a").deleted && rig.get("k").deleted)
        assertEquals(1, rig.bodies().size)
    }

    // ---------- new tasks ----------

    @Test fun `a subtask is added at the bottom of its parent`() {
        val rig = rig(task("a", "list" to str("Home")), task("k", "parent_id" to str("a"), "position" to num(5), "list" to str("Home")))
        val edits = rig.edits()
        edits.addSubtask(rig.get("a"), "  Bread\n").done()
        assertNull(edits.addSubtask(rig.get("a"), "   "))
        assertEquals(listOf("""{"id":"${uuid(1)}","title":"Bread","parent_id":"a"}"""), rig.bodies())
        val made = rig.get(uuid(1))
        assertEquals("Home", made.list)
        assertTrue(made.position > 5)
    }

    @Test fun `Save of the composer makes the task and then its subtasks`() {
        val rig = rig()
        var added: String? = null
        val more = buildJsonObject {
            put("description", "Front and back")
            put("repeat", "FREQ=DAILY")
        }
        rig.edits().add(NewTask("Water the garden", Instant.parse("2030-01-11T14:00:00Z"), "Home", more, listOf("Hose", "Can"))) { added = it }.done()
        assertEquals(uuid(1), added)
        assertEquals(
            listOf(
                """{"id":"${uuid(1)}","title":"Water the garden","remind_at":"2030-01-11T14:00:00.000Z","list":"Home","description":"Front and back","repeat":"FREQ=DAILY"}""",
                """{"id":"${uuid(2)}","title":"Hose","parent_id":"${uuid(1)}"}""",
                """{"id":"${uuid(3)}","title":"Can","parent_id":"${uuid(1)}"}""",
            ),
            rig.bodies(),
        )
        // A task with nothing but a title: no empty fields.
        val plain = rig()
        plain.edits().add(NewTask("Call Sam", null, Task.INBOX, buildJsonObject { put("description", "") }, emptyList())).done()
        assertEquals(listOf("""{"id":"${uuid(1)}","title":"Call Sam","list":"Inbox"}"""), plain.bodies())
    }

    // ---------- duplicate ----------

    @Test fun `a copy has the notes, the place and all subtasks, open again and in their order`() {
        val place = buildJsonObject { put("id", "p1") }
        val rig = rig(
            task("a", "title" to str("Trip"), "list" to str("Home"), "description" to str("Pack"), "location" to place, "pinned" to bool(true), "remind_at" to str("2030-01-11T14:00:00.000Z")),
            task("k2", "title" to str("Tickets"), "parent_id" to str("a"), "position" to num(20), "list" to str("Home")),
            task("k1", "title" to str("Passport"), "parent_id" to str("a"), "position" to num(10), "list" to str("Home"), "done" to bool(true)),
        )
        var copy: String? = null
        rig.edits().duplicate(rig.get("a"), listOf(rig.get("k2"), rig.get("k1"))) { copy = it }.done()
        assertEquals(uuid(1), copy)
        assertEquals(
            listOf(
                // The time is still to come: it comes along. Not the pin.
                """{"id":"${uuid(1)}","title":"Trip","remind_at":"2030-01-11T14:00:00.000Z","list":"Home","description":"Pack","location":{"id":"p1"}}""",
                """{"id":"${uuid(2)}","title":"Passport","parent_id":"${uuid(1)}"}""",
                """{"id":"${uuid(3)}","title":"Tickets","parent_id":"${uuid(1)}"}""",
            ),
            rig.bodies(),
        )
        assertEquals("the original is as it was", "Trip", rig.get("a").title)
    }

    @Test fun `a copy is stored with all its subtasks in one step, so the app can be ended at any moment`() {
        val steps = ArrayList<List<String>>()
        val rig = Rig(wrap = { inner ->
            object : LocalStore by inner {
                override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? = inner.write(mark, block).also {
                    steps += inner.read { tx -> tx.allTasks().filter { it.parentId == uuid(1) }.map { it.title } }
                }
            }
        })
        runBlocking {
            val kids = (1..3).map { task("k$it", "title" to str("Part $it"), "parent_id" to str("a"), "position" to num(it)) }
            rig.store.write { tx -> (kids + task("a")).forEach { tx.putTask(it.asTask()) } }
        }
        rig.server.offline = true
        rig.edits().duplicate(rig.get("a"), (1..3).map { rig.get("k$it") }).done()
        assertEquals("a process that ends after the first step leaves a whole copy", listOf("Part 1", "Part 2", "Part 3"), steps.first())
    }

    @Test fun `a copy keeps a time that has gone by only with a rhythm`() {
        val late = rig(task("a", "remind_at" to str("2030-01-05T08:00:00.000Z")))
        late.edits().duplicate(late.get("a"), emptyList()).done()
        assertEquals(listOf("""{"id":"${uuid(1)}","title":"a","list":"Inbox"}"""), late.bodies())

        val repeating = rig(task("a", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly))
        repeating.edits().duplicate(repeating.get("a"), emptyList()).done()
        assertEquals(listOf("""{"id":"${uuid(1)}","title":"a","remind_at":"2030-01-07T09:00:00.000Z","list":"Inbox","repeat":"FREQ=WEEKLY"}"""), repeating.bodies())
    }
}
