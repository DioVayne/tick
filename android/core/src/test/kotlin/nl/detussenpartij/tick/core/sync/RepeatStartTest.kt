package nl.detussenpartij.tick.core.sync

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Repeat
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * From when a rhythm counts and in which time zone, on the phone as on the server: a rhythm without a reminder starts
 * the day it was set (`withStart` in public/store.js), and somebody else's task is counted in its owner's zone
 * (`repeat.zone`). The expected times come out of public/repeat.js.
 */
class RepeatStartTest {
    private fun rig(vararg tasks: JsonObject, zone: String = "Europe/Amsterdam", now: String = "2030-01-07T09:00:00Z") = Rig(repeat = LogicRepeatEngine).also { rig ->
        rig.now = Instant.parse(now).toEpochMilli()
        rig.server.timeZone = zone
        rig.server.put(*tasks)
        runBlocking { rig.repo.refresh() }
        rig.server.offline = true
    }

    private suspend fun Rig.bodies() = store.read { it.ops() }.map { it.bodyJson }
    private fun shared(rule: String, at: String) = task(
        "t", "user_id" to str("u2"), "remind_at" to str(at),
        "repeat" to buildJsonObject { put("rule", rule); put("start", at); put("at", at); put("zone", "Europe/Amsterdam") },
    )

    @Test fun `a new task with a rhythm and no time starts today at the default time, also when it arrives days later`() = runBlocking {
        val rig = rig()
        val id = rig.repo.addTask("Water the plants", more = buildJsonObject { put("repeat", "FREQ=WEEKLY") })!!
        assertEquals("2030-01-07T08:00:00.000Z", rig.bodies().single().text("remind_at"))
        val t = rig.repo.task(id)!!
        assertEquals(Repeat("FREQ=WEEKLY", "2030-01-07T08:00:00.000Z", "2030-01-14T08:00:00.000Z"), t.repeat)
        // Ticked before the server has it: on to the next time, with its occurrence and a name for the step, so a
        // resend or an undo is about this step only.
        rig.repo.setDone(id)
        assertEquals("2030-01-21T08:00:00.000Z", rig.repo.task(id)!!.repeat!!.at)
        val tick = rig.bodies().last()
        assertEquals("2030-01-14T08:00:00.000Z", tick.text("occurrence"))
        assertNotNull(tick.text("action"))
        rig.repo.undoDone(id)
        assertEquals("2030-01-14T08:00:00.000Z", rig.repo.task(id)!!.repeat!!.at)
        assertEquals(tick.text("action"), rig.bodies().last().text("undo"))
    }

    @Test fun `a rhythm on a task without a reminder too, one with a reminder counts from that`() = runBlocking {
        val rig = rig(task("a"), task("b", "remind_at" to str("2030-01-09T10:00:00.000Z")))
        rig.repo.editTask("a") { put("repeat", "FREQ=DAILY") }
        rig.repo.editTask("b") { put("repeat", "FREQ=DAILY") }
        assertEquals(listOf("2030-01-07T08:00:00.000Z", null), rig.bodies().map { it.text("remind_at") })
        assertEquals("2030-01-08T08:00:00.000Z", rig.repo.task("a")!!.repeat!!.at)
        assertEquals("2030-01-09T10:00:00.000Z", rig.repo.task("b")!!.repeat!!.at)
        rig.repo.editTask("a") { put("repeat", kotlinx.serialization.json.JsonNull) }
        assertNull(rig.repo.task("a")!!.repeat)
    }

    /** The server takes the default time and the zone of the owner, which this phone does not know. */
    @Test fun `on somebody else's task the server picks the start`() = runBlocking {
        val rig = rig(task("a", "user_id" to str("u2")))
        rig.repo.editTask("a") { put("repeat", "FREQ=DAILY") }
        assertEquals("""{"repeat":"FREQ=DAILY"}""", rig.bodies().single().toString())
        assertNotNull("the phone shows a guess meanwhile", rig.repo.task("a")!!.repeat)
    }

    @Test fun `the rhythm of somebody else follows the clock of its owner, both nights it changes`() = runBlocking {
        for ((rule, at, next) in listOf(
            Triple("FREQ=DAILY", "2026-03-28T08:00:00.000Z", listOf("2026-03-29T07:00:00.000Z", "2026-03-30T07:00:00.000Z")),
            Triple("FREQ=DAILY", "2026-10-24T07:00:00.000Z", listOf("2026-10-25T08:00:00.000Z", "2026-10-26T08:00:00.000Z")),
            Triple("FREQ=WEEKLY;BYDAY=SU", "2026-03-22T08:00:00.000Z", listOf("2026-03-29T07:00:00.000Z", "2026-04-05T07:00:00.000Z")),
            Triple("FREQ=WEEKLY;BYDAY=SU", "2026-10-18T07:00:00.000Z", listOf("2026-10-25T08:00:00.000Z", "2026-11-01T08:00:00.000Z")),
        )) {
            val rig = rig(
                shared(rule, at),
                task("kid", "user_id" to str("u2"), "parent_id" to str("t"), "done" to bool(true), "done_at" to str(at)),
                zone = "UTC", now = at,
            )
            rig.repo.setDone("t")
            assertEquals("$rule from $at", next[0], rig.repo.task("t")!!.repeat!!.at)
            assertEquals("the zone stays", "Europe/Amsterdam", rig.repo.task("t")!!.repeat!!.zone)
            // A subtask that opened again with it, ticked before anything was sent: for the time the server has too.
            rig.repo.setDone("kid")
            assertEquals(next[0], rig.bodies().last().text("occurrence"))
            rig.repo.setDone("t")
            assertEquals(listOf(at, next[0], next[0]), rig.bodies().map { it.text("occurrence") })
            assertEquals(next[1], rig.repo.task("t")!!.repeat!!.at)
        }
    }

    @Test fun `another rhythm on somebody else's task is worked out in their zone`() = runBlocking {
        val rig = rig(shared("FREQ=DAILY", "2026-03-28T08:00:00.000Z"), zone = "UTC", now = "2026-03-28T09:00:00Z")
        rig.repo.editTask("t") { put("repeat", "FREQ=DAILY;INTERVAL=2") }
        assertEquals(Repeat("FREQ=DAILY;INTERVAL=2", "2026-03-28T08:00:00.000Z", "2026-03-30T07:00:00.000Z", "Europe/Amsterdam"), rig.repo.task("t")!!.repeat)
    }
}
