package nl.detussenpartij.tick.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.attachments.AttachResult
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.testing.LateAnswer
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * What goes straight to the server (attachments, Home Assistant triggers, the lengths of the AI) is on the phone at
 * once and not in the outbox. A list that was asked for before it and comes in after it does not have it yet, and may
 * not take it away.
 */
class ToldDirectlyTest {
    private val rig = Rig(io = Dispatchers.IO)
    private val server get() = rig.server

    /** [work] is done while the list of tasks, as it was before, is still on its way. */
    private fun during(work: suspend () -> Unit) = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        val late = LateAnswer(rig) { r: HttpRequest -> r.line() == "GET /api/tasks" }
        val round = async(Dispatchers.IO) { rig.engine.sync(Parts.TASKS) }
        late.await()
        work()
        late.open()
        assertEquals(SyncResult.Ok, round.await())
    }

    private suspend fun shown() = rig.repo.task("a")!!

    @Test fun `an older list does not take a trigger away`() = during {
        server.intercept = { r ->
            when (r.line()) {
                "GET /api/hatrigger" -> json("""{"triggers":[{"id":"t1","name":"Sam comes home"}],"tasks":{}}""")
                "PUT /api/hatrigger/tasks/a" -> json("""{"link":{"ids":["t1"],"fired":null,"rep":null,"by":null}}""")
                else -> null
            }
        }
        rig.repo.triggers.refresh()
        assertTrue(rig.repo.triggers.link("a", listOf("t1")) is Online.Ok)
        assertEquals(true, shown().json.flag("ha_wait"))
    }.also { runBlocking { assertEquals(true, shown().json.flag("ha_wait")) } }

    @Test fun `an older list does not take a length of the AI away`() = during {
        server.intercept = { r ->
            if (r.line() == "GET /api/aimanager") json("""{"unclear":[],"durations":{"a":{"min":25}},"progress":{"total":1,"done":1,"left":0},"rest":false}""") else null
        }
        assertTrue(rig.repo.ai.look() is Online.Ok)
        assertEquals(25, shown().durationMin)
    }.also { runBlocking { assertEquals(25, shown().durationMin) } }

    @Test fun `an older list does not take an attachment away`() {
        val dir = Files.createTempDirectory("tick-told").toFile()
        val file = java.io.File(dir, "photo.txt").apply { writeText("hello") }
        during {
            server.intercept = { r -> if ("/attachments" in r.url) json("""{"id":"att-1","name":"photo.txt","mime":"text/plain","size":5}""") else null }
            assertTrue(rig.repo.attachments.upload("a", file, "photo.txt", "text/plain") is AttachResult.Ok)
        }
        dir.deleteRecursively()
        runBlocking { assertEquals(listOf("att-1"), Attachment.of(shown()).map { it.id }) }
    }

    @Test fun `the answer to a change that was sent before it does not take it away either`() = runBlocking {
        server.put(task("a", "attachments" to JsonArray(listOf(TickJson.parseToJsonElement("""{"id":"att-1","name":"n","mime":"text/plain","size":5}""")))))
        rig.repo.refresh()
        server.intercept = { r -> if (r.method == "DELETE") json("{}") else null }
        val late = LateAnswer(rig) { it.method == "PATCH" }
        rig.repo.editTask("a") { put("title", "Call Sam") }
        late.await()
        assertTrue(rig.repo.attachments.delete("a", "att-1") is AttachResult.Ok)
        val after = async(Dispatchers.IO) { rig.engine.sync(Parts.NONE) }
        late.open()
        after.await()
        assertEquals("Call Sam", shown().title)
        assertEquals(emptyList<Attachment>(), Attachment.of(shown()))
    }

    @Test fun `the next list is believed again`() {
        `an older list does not take a trigger away`()
        runBlocking {
            server.put(task("a", "title" to str("a"))) // taken away on another phone
            rig.engine.sync(Parts.TASKS)
            assertEquals(null, shown().json.flag("ha_wait"))
        }
    }
}
