package nl.detussenpartij.tick.core.triggers

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * [Triggers] and [TriggerRules]: public/hatrigger.js (`refreshHa`, `save`, `armed`, `haStep`'s rule for whose task)
 * against the routes of src/hatrigger.ts (`GET /api/hatrigger`, `PUT /api/hatrigger/tasks/:id`;
 * test/hatrigger.test.ts). Keeping the answer on the phone is the app's own.
 */
class TriggersTest {
    private val answer = """{"triggers":[
        {"id":"t1","name":"Sam comes home","entity":"person.sam","last":"2030-01-06T17:42:00.000Z"},
        {"id":"t2","name":"Washing machine done","entity":null,"last":null},
        {"id":"t3","name":"Front door opens","entity":null,"last":null,"owner":{"id":"u2","name":"Alex"}}
      ],"tasks":{"a":{"ids":["t2","t1","gone"],"fired":"2030-01-06T17:42:00.000Z","rep":null,"by":"t1"}}}"""

    private fun rig() = Rig().also { rig ->
        rig.server.put(task("a"), task("b"))
        runBlocking { rig.repo.refresh() }
        rig.transport.clear()
        rig.server.intercept = { r ->
            val line = r.line()
            when {
                line == "GET /api/hatrigger" -> json(answer)
                line == "PUT /api/hatrigger/tasks/b" -> {
                    val ids = (TickJson.parseToJsonElement(r.body!!) as JsonObject)["ids"] as JsonArray
                    if (ids.isEmpty()) json("""{"link":null}""") else json("""{"link":{"ids":$ids,"fired":null,"rep":null,"by":null}}""")
                }
                line.startsWith("PUT /api/hatrigger/tasks/") -> refusal(404, "err.not_found", "not found")
                else -> null
            }
        }
    }

    @Test fun `triggers and choices as the server gave them, kept on the phone`() = runBlocking {
        val rig = rig()
        assertFalse(rig.repo.triggers.state.first().loaded)
        assertTrue(rig.repo.triggers.refresh() is Online.Ok)
        val s = rig.repo.triggers.state.first()
        assertTrue(s.loaded)
        assertEquals(listOf("Sam comes home", "Washing machine done", "Front door opens"), s.triggers.map { it.name })
        assertEquals(Instant.parse("2030-01-06T17:42:00Z"), s.triggers[0].last)
        // A shared one says whose it is; your own does not.
        assertEquals(listOf(null, null, "Alex"), s.triggers.map { it.owner })
        // In the order they were chosen; one that no longer exists is left out.
        assertEquals(listOf("Washing machine done", "Sam comes home"), s.chosen("a").map { it.name })
        assertEquals("t1", s.links.getValue("a").by)
        assertEquals(emptyList<Trigger>(), s.chosen("b"))
        assertEquals(listOf("Front door opens"), s.names(listOf("t3", "nope")))

        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.triggers.refresh())
        assertTrue(rig.repo.triggers.state.first().loaded)
    }

    @Test fun `choosing triggers goes straight to the server and the row's mark follows at once`() = runBlocking {
        val rig = rig()
        rig.repo.triggers.refresh()
        rig.transport.clear()

        assertTrue(rig.repo.triggers.link("b", listOf("t3", "t1")) is Online.Ok)
        assertEquals(listOf("PUT /api/hatrigger/tasks/b"), rig.transport.writes())
        assertEquals("""{"ids":["t3","t1"]}""", rig.transport.requests.last().body)
        assertEquals(listOf("t3", "t1"), rig.repo.triggers.state.first().links.getValue("b").ids)
        assertEquals(true, rig.repo.task("b")!!.json.flag("ha_wait"))

        // Clear: no choice left, and no bolt.
        assertTrue(rig.repo.triggers.link("b", emptyList()) is Online.Ok)
        assertNull(rig.repo.triggers.state.first().links["b"])
        assertEquals(false, rig.repo.task("b")!!.json.flag("ha_wait"))

        // The server says no: nothing changes on the phone.
        assertEquals(Online.Refused("err.not_found", "not found"), rig.repo.triggers.link("zzz", listOf("t1")))
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.triggers.link("b", listOf("t1")))
        assertNull(rig.repo.triggers.state.first().links["b"])
    }

    @Test fun `a task waits until it was notified, and a repeating task again once it has moved on`() {
        val plain = task("a").asTask()
        assertTrue(TriggerRules.armed(TriggerLink(listOf("t1")), plain))
        assertFalse(TriggerRules.armed(TriggerLink(listOf("t1"), fired = Instant.EPOCH), plain))
        val repeat = TickJson.parseToJsonElement("""{"rule":"FREQ=DAILY","start":"2030-01-01T08:00:00.000Z","at":"2030-01-08T08:00:00.000Z"}""")
        val repeating = task("a", "repeat" to repeat).asTask()
        assertFalse(TriggerRules.armed(TriggerLink(listOf("t1"), fired = Instant.EPOCH, rep = "2030-01-08T08:00:00.000Z"), repeating))
        assertTrue(TriggerRules.armed(TriggerLink(listOf("t1"), fired = Instant.EPOCH, rep = "2030-01-07T08:00:00.000Z"), repeating))
    }

    @Test fun `only your own top-level task can have triggers`() {
        assertTrue(TriggerRules.offered(task("a").asTask()))
        assertFalse(TriggerRules.offered(task("a", "parent_id" to str("p")).asTask()))
        val mine = TickJson.parseToJsonElement("""{"mine":true,"owner":"u1","with":[]}""")
        val theirs = TickJson.parseToJsonElement("""{"mine":false,"owner":"u2","with":[]}""")
        assertTrue(TriggerRules.offered(task("a", "share" to mine).asTask()))
        assertFalse(TriggerRules.offered(task("a", "share" to theirs).asTask()))
    }
}
