package nl.detussenpartij.tick.core.sync

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.MapTable
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.testing.WEEKLY
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/**
 * The port of `applyLocal` (public/store.js): what a change does to the tasks on the phone. Tests name the test in
 * `test/store.test.ts` they mirror; rules without a JS test of their own name the lines in `applyLocal`.
 */
class LocalRulesTest {
    private val t0 = Instant.parse("2030-01-07T09:00:00Z").toEpochMilli()
    private val rules = LocalRules(repeat = { WEEKLY }, zone = { ZoneOffset.UTC }, me = { Me("u1", "Sam") }, clock = { t0 })
    private val table = MapTable()
    private val steps = HashMap<String, RepeatStep>()

    private fun put(vararg tasks: JsonObject) = tasks.forEach { table.putTask(it.asTask()) }
    private fun get(id: String) = table.task(id)!!
    private fun update(id: String, at: Long = t0, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        rules.apply(table, OutboxOp(type = OpType.UPDATE, taskId = id, body = buildJsonObject(body).toString(), at = at), steps)

    private val weekly = buildJsonObject {
        put("rule", "FREQ=WEEKLY")
        put("start", "2030-01-07T09:00:00.000Z")
        put("at", "2030-01-07T09:00:00.000Z")
    }

    /** Mirrors 'remind_at null wist het ritme, ook als er tegelijk een repeat-regel staat'. */
    @Test fun `remind_at null clears the rhythm, also when a repeat rule comes along`() {
        put(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly, "notified" to bool(true)))
        update("r") {
            put("remind_at", JsonNull)
            put("repeat", "FREQ=DAILY")
        }
        assertNull(get("r").repeat)
        assertNull(get("r").remindAt)
        assertFalse(get("r").notified)
    }

    /** Mirrors 'een lokaal gekozen ritme rekent start en at uit met de engine'. */
    @Test fun `a rhythm chosen on the phone gets its start and occurrence from the engine`() {
        put(task("a"))
        update("a") {
            put("remind_at", "2030-01-01T08:00:00.000Z")
            put("repeat", "FREQ=WEEKLY")
        }
        val r = get("a").repeat!!
        assertEquals("FREQ=WEEKLY", r.rule)
        assertEquals("2030-01-01T08:00:00.000Z", r.start)
        assertEquals("the first time after now", "2030-01-08T08:00:00.000Z", r.at)
        assertEquals(Instant.parse("2030-01-08T08:00:00Z"), get("a").remindAt)
    }

    /** Mirrors 'een subtaak-tik voor een andere keer van de parent (uit de outbox, na verversen) doet lokaal niets'. */
    @Test fun `a subtask tick for another occurrence of its parent does nothing`() {
        put(task("r", "remind_at" to str("2030-01-14T09:00:00.000Z"), "repeat" to JsonObject(weekly + ("at" to str("2030-01-14T09:00:00.000Z")))), task("k", "parent_id" to str("r")))
        update("k") {
            put("done", true)
            put("occurrence", "2030-01-07T09:00:00.000Z")
        }
        assertFalse(get("k").done)
        // The same moment written differently is the same occurrence (the server compares moments).
        update("k") {
            put("done", true)
            put("occurrence", "2030-01-14T09:00:00Z")
        }
        assertTrue(get("k").done)
    }

    /** `applyLocal`: "rolling && occurrence !== t.repeat.at → return": a tick for an occurrence that has passed does nothing. */
    @Test fun `a tick for an occurrence the task has left does nothing`() {
        put(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly))
        update("r") {
            put("done", true)
            put("occurrence", "2029-12-31T09:00:00.000Z")
        }
        assertEquals("2030-01-07T09:00:00.000Z", get("r").repeat!!.at)
    }

    /** `applyLocal`: moving on reopens the done subtasks, and undo within 15 minutes puts them back as they were. */
    @Test fun `moving on reopens the done subtasks, undo puts them back`() {
        val doneAt = "2030-01-06T10:00:00.000Z"
        put(
            task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly, "notified" to bool(true)),
            task("k", "parent_id" to str("r"), "done" to bool(true), "done_at" to str(doneAt)),
        )
        update("r") {
            put("done", true)
            put("occurrence", "2030-01-07T09:00:00.000Z")
            put("action", "A")
        }
        assertFalse(get("k").done)
        assertFalse(get("r").notified)
        assertEquals("FREQ=WEEKLY", get("r").json.child("repeat")!!.text("rule"))

        // An undo for another tick does nothing.
        update("r", at = t0 + 1000) {
            put("done", false)
            put("undo", "other")
        }
        assertEquals("2030-01-14T09:00:00.000Z", get("r").repeat!!.at)

        update("r", at = t0 + 1000) {
            put("done", false)
            put("undo", "A")
        }
        assertEquals("2030-01-07T09:00:00.000Z", get("r").repeat!!.at)
        assertTrue(get("r").notified)
        assertTrue(get("k").done)
        assertEquals(doneAt, get("k").json.text("done_at"))
    }

    /** `applyLocal`: REPEAT_UNDO_MS: after 15 minutes the step no longer goes back (as on the server). */
    @Test fun `after fifteen minutes a step is not turned back`() {
        put(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly))
        update("r") {
            put("done", true)
            put("action", "A")
        }
        update("r", at = t0 + LocalRules.REPEAT_UNDO_MS) {
            put("done", false)
            put("undo", "A")
        }
        assertEquals("2030-01-14T09:00:00.000Z", get("r").repeat!!.at)
    }

    /** `applyLocal`: after the end date there is no next time and ticking simply finishes the task. */
    @Test fun `a rhythm that has ended is simply done`() {
        put(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to JsonObject(weekly + ("rule" to str("ONCE")))))
        update("r") { put("done", true) }
        assertTrue(get("r").done)
        assertEquals(IsoTime.format(t0), get("r").json.text("done_at"))
    }

    /** Mirrors 'lokaal afvinken in een gedeelde lijst zet done_by'. */
    @Test fun `ticking in a shared list says who did it`() {
        put(task("a", "shared_list" to str("L1")), task("k", "parent_id" to str("a")), task("plain"))
        update("k") { put("done", true) }
        update("plain") { put("done", true) }
        assertEquals("u1", get("k").json.child("done_by")!!.text("id"))
        assertEquals("Sam", get("k").json.child("done_by")!!.text("name"))
        assertNull(get("plain").json["done_by"])
        update("k") { put("done", false) }
        assertEquals(JsonNull, get("k").json["done_by"])
    }

    /** Mirrors 'claim zet claimed_by lokaal en staat in de outbox'. */
    @Test fun `claiming puts your name on the task`() {
        put(task("a"))
        update("a") { put("claimed", true) }
        assertEquals("u1", get("a").json.child("claimed_by")!!.text("id"))
        assertNull("claimed itself is not a field of the task", get("a").json["claimed"])
        update("a") { put("claimed", false) }
        assertEquals(JsonNull, get("a").json["claimed_by"])
    }

    /** `applyLocal`: "a reopened subtask also opens its parent". */
    @Test fun `reopening a subtask opens its done parent too`() {
        val at = "2030-01-06T10:00:00.000Z"
        put(task("a", "done" to bool(true), "done_at" to str(at)), task("k", "parent_id" to str("a"), "done" to bool(true), "done_at" to str(at)))
        update("k") { put("done", false) }
        assertFalse(get("k").done)
        assertFalse(get("a").done)
    }

    /** `applyLocal`: "'parent_id' in fields && fields.parent_id !== null → t.repeat = null": a subtask has no rhythm. */
    @Test fun `a task that becomes a subtask loses its rhythm`() {
        put(task("p"), task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly))
        update("r") { put("parent_id", "p") }
        assertNull(get("r").repeat)
        assertEquals("p", get("r").parentId)
    }

    /** The trash on the phone: delete and restore work on the task and the subtasks that went with it (as `trashStmts` on the server). */
    @Test fun `delete marks the task and its subtasks, restore brings back those that went together`() {
        val earlier = "2030-01-01T00:00:00.000Z"
        put(task("a"), task("k1", "parent_id" to str("a")), task("k2", "parent_id" to str("a"), "deleted_at" to str(earlier)))
        rules.apply(table, OutboxOp(type = OpType.DELETE, taskId = "a", at = t0), steps)
        assertEquals(listOf(IsoTime.format(t0), IsoTime.format(t0), earlier), listOf("a", "k1", "k2").map { get(it).json.text("deleted_at") })
        rules.apply(table, OutboxOp(type = OpType.RESTORE, taskId = "a", at = t0 + 5), steps)
        assertFalse(get("a").deleted)
        assertFalse(get("k1").deleted)
        assertTrue("deleted before, on its own: stays in the trash", get("k2").deleted)
    }

    /** `applyLocal` for create: "if (find(op.task.id)) return": a new task that is already there is left alone. */
    @Test fun `a create for a task that is already there changes nothing`() {
        put(task("a", "title" to str("From the server")))
        rules.apply(table, OutboxOp(type = OpType.CREATE, taskId = "a", body = """{"id":"a","title":"Mine"}""", at = t0, task = task("a", "title" to str("Mine")).toString()), steps)
        assertEquals("From the server", get("a").title)
        rules.apply(table, OutboxOp(type = OpType.CREATE, taskId = "b", body = """{"id":"b","title":"New"}""", at = t0, task = task("b", "title" to str("New")).toString()), steps)
        assertEquals("New", get("b").title)
    }
}
