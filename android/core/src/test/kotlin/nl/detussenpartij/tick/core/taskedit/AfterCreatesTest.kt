package nl.detussenpartij.tick.core.taskedit

import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.testing.Rig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The one hook for "after a new task" (`afterCreate` in public/composer.js): what is not a field of the task (sharing,
 * Home Assistant triggers, attachments) is done once the server has the task, and never before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AfterCreatesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** A feature that remembers what it was handed, and what the server had been sent by then. */
    private class Seen(override val draftField: String, private val rig: Rig) : AfterCreate {
        val got = mutableListOf<Pair<String, JsonElement>>()
        var writesBefore: List<String> = emptyList()

        override suspend fun created(context: Context, repo: TickRepository, taskId: String, value: JsonElement) {
            writesBefore = rig.transport.writes()
            got += taskId to value
        }
    }

    @Test fun `a new task is first sent, then every feature gets its own field of the draft`() = runBlocking {
        val rig = Rig()
        val share = Seen("@share", rig)
        val triggers = Seen("@hatrigger", rig)
        val id = rig.repo.addTask("Plan the trip")!!
        var offline = 0
        AfterCreates.run(context, rig.repo, id, mapOf("@share" to JsonPrimitive("alex"), "@other" to JsonPrimitive(1)), listOf(share, triggers)) { offline++ }
        assertEquals(listOf<Pair<String, JsonElement>>(id to JsonPrimitive("alex")), share.got)
        // The task was on the server before the feature did its own call.
        assertEquals(listOf("POST /api/tasks"), share.writesBefore)
        // A feature whose field is not in the draft is not asked, and nobody said "later".
        assertTrue(triggers.got.isEmpty())
        assertEquals(0, offline)
    }

    @Test fun `without a connection nothing is done and the app says to do it from the task later`() = runBlocking {
        val rig = Rig()
        val share = Seen("@share", rig)
        rig.server.offline = true
        val id = rig.repo.addTask("Plan the trip")!!
        var offline = 0
        AfterCreates.run(context, rig.repo, id, mapOf("@share" to JsonPrimitive("alex")), listOf(share)) { offline++ }
        assertTrue(share.got.isEmpty())
        assertEquals(1, offline)
    }

    @Test fun `a draft without such a field costs no round with the server`() = runBlocking {
        val rig = Rig()
        val share = Seen("@share", rig)
        val id = rig.repo.addTask("Plan the trip")!!
        rig.transport.clear()
        AfterCreates.run(context, rig.repo, id, emptyMap(), listOf(share)) { }
        assertEquals(emptyList<String>(), rig.transport.lines())
    }

    @Test fun `the fields for later are never sent with the task itself - TaskEdits add`() = runBlocking {
        val rig = Rig()
        val edits = TaskEdits(rig.repo, this)
        val more = buildJsonObject {
            put("description", JsonPrimitive("notes"))
            put("@share", JsonPrimitive("alex"))
        }
        var made: String? = null
        edits.add(NewTask(title = "Plan the trip", remind = null, list = "Inbox", more = more, subtasks = emptyList())) { made = it }.join()
        rig.repo.refresh()
        val sent = rig.transport.requests.first { it.method == "POST" && it.url.endsWith("/api/tasks") }.body!!
        assertTrue(sent, "\"description\":\"notes\"" in sent)
        assertTrue(sent, "@share" !in sent)
        assertTrue(made != null)
    }
}
