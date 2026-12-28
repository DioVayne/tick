package nl.detussenpartij.tick.core.taskedit

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

        /** How the next tries end; DONE after these. */
        val ends = ArrayDeque<AfterCreate.Sent>()
        val tries = mutableListOf<Later>()

        override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent {
            writesBefore = rig.transport.writes()
            tries += later
            val end = ends.removeFirstOrNull() ?: AfterCreate.Sent.DONE
            if (end == AfterCreate.Sent.DONE) got += later.taskId to later.value
            return end
        }
    }

    @Test fun `a new task is first sent, then every feature gets its own field of the draft`() = runBlocking {
        val rig = Rig()
        val share = Seen("@share", rig)
        val triggers = Seen("@hatrigger", rig)
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@share" to JsonPrimitive("alex")))!!
        var offline = 0
        AfterCreates.run(context, rig.repo, id, listOf(share, triggers)) { offline++ }
        assertEquals(listOf<Pair<String, JsonElement>>(id to JsonPrimitive("alex")), share.got)
        // The task was on the server before the feature did its own call.
        assertEquals(listOf("POST /api/tasks"), share.writesBefore)
        // A feature whose field is not in the draft is not asked, and nobody said "later".
        assertTrue(triggers.got.isEmpty())
        assertEquals(0, offline)
    }

    @Test fun `without a connection nothing is done yet, the app says that it follows, and it does`() = runBlocking {
        val rig = Rig()
        val share = Seen("@share", rig)
        rig.server.offline = true
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@share" to JsonPrimitive("alex")))!!
        var offline = 0
        AfterCreates.run(context, rig.repo, id, listOf(share)) { offline++ }
        assertTrue(share.tries.isEmpty())
        assertEquals(1, offline)
        rig.server.offline = false
        rig.repo.refresh()
        AfterCreates.rest(context, rig.repo, listOf(share))
        assertEquals(listOf<Pair<String, JsonElement>>(id to JsonPrimitive("alex")), share.got)
        assertFalse("not sent before", share.tries.single().again)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    @Test fun `a draft without such a field costs no round with the server`() = runBlocking {
        val rig = Rig()
        val share = Seen("@share", rig)
        val id = rig.repo.addTask("Plan the trip")!!
        rig.transport.clear()
        AfterCreates.run(context, rig.repo, id, listOf(share)) { }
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

    private suspend fun Rig.chosen(vararg fields: String) = repo.addTask("Plan the trip", later = fields.associateWith { JsonPrimitive("x") })!!
    private suspend fun Rig.rest(vararg features: AfterCreate) = AfterCreates.rest(context, repo, features.toList())

    @Test fun `ended after the task was made - the next run of the app does it, also what was on its way`() = runBlocking {
        val rig = Rig()
        val id = rig.chosen("@share")
        val next = rig.again()
        next.repo.load()
        val share = Seen("@share", next).apply { ends += AfterCreate.Sent.OFFLINE }
        next.rest(share)
        assertFalse(share.tries.single().again)
        // On its way, and nobody knows how that ended: the next try knows so.
        val third = next.again().also { it.now += LaterChoice.FIRST_MS }
        val once = Seen("@share", third)
        third.rest(once)
        assertTrue(once.tries.single().again)
        assertEquals(listOf(id), once.got.map { it.first })
        third.rest(once)
        assertEquals("once", 1, once.tries.size)
    }

    @Test fun `a server that fails is asked again at growing intervals, and at last it counts as a no`() = runBlocking {
        val rig = Rig()
        rig.chosen("@share")
        val share = Seen("@share", rig).apply { repeat(AfterCreates.MOST_FAILS) { ends += AfterCreate.Sent.TROUBLE } }
        val waits = mutableListOf<Long>()
        var asked = rig.now
        rig.rest(share)
        repeat(AfterCreates.MOST_FAILS - 1) {
            val before = share.tries.size
            while (share.tries.size == before) {
                rig.now += 10_000
                rig.rest(share)
            }
            waits += rig.now - asked
            asked = rig.now
        }
        assertEquals(listOf(10_000L, 20_000L, 40_000L, 80_000L), waits.take(4))
        assertEquals("never longer than six hours", LaterChoice.MOST_MS, waits.max())
        assertEquals(List(AfterCreates.MOST_FAILS - 1) { false } + true, share.tries.map { it.last })
    }

    @Test fun `a try that is due within a minute gets a round of its own, a longer wait is for the usual rounds`() = runBlocking {
        val rig = Rig()
        rig.chosen("@share")
        val share = Seen("@share", rig).apply { repeat(6) { ends += AfterCreate.Sent.TROUBLE } }
        repeat(6) {
            rig.rest(share)
            rig.now += rig.repo.later.all().single().due - rig.now
        }
        assertEquals("10, 20 and 40 s, not 80 and more", listOf(10_000L, 20_000L, 40_000L), rig.soon)
        rig.rest(share)
        assertEquals("done: nothing to ask for", 3, rig.soon.size)

        // Ended while it was on its way, and started again at once: the first round is too early for it.
        rig.chosen("@share")
        rig.rest(Seen("@share", rig).apply { ends += AfterCreate.Sent.OFFLINE })
        rig.now += 4_000
        rig.soon.clear()
        AfterCreates.afterRound(context, rig.repo, { listOf(share) }, CoroutineScope(Dispatchers.Unconfined))
        assertEquals(listOf(6_000L), rig.soon)
    }

    @Test fun `a no that nobody saw waits until somebody is there`() = runBlocking {
        val rig = Rig()
        rig.chosen("@share")
        val share = Seen("@share", rig).apply { ends += AfterCreate.Sent.REFUSED }
        rig.rest(share)
        rig.now += LaterChoice.MOST_MS
        rig.rest(share)
        assertEquals("not asked again behind their back", 1, share.tries.size)
        assertTrue(rig.repo.later.all().single().refused)
    }

    @Test fun `a task that is in the trash waits, one that is back goes on, one that is gone is nobody's news`() = runBlocking {
        val rig = Rig()
        val id = rig.chosen("@share")
        rig.repo.refresh()
        rig.repo.deleteTask(id)
        val share = Seen("@share", rig)
        rig.rest(share)
        assertEquals(0, share.tries.size)
        assertEquals("and does not count as not sent", 0, rig.repo.later.waiting("@share"))
        rig.repo.restoreTask(id)
        assertEquals(1, rig.repo.later.waiting("@share"))
        rig.rest(share)
        assertTrue(share.tries.single().known)
        assertEquals(AfterCreate.Sent.DONE, Later(id, JsonPrimitive(1), known = false).refused { throw AssertionError("said") })
    }

    @Test fun `the task the server did not get yet, or did not want, is not carried out for`() = runBlocking {
        val rig = Rig()
        rig.server.offline = true
        rig.chosen("@share")
        val share = Seen("@share", rig)
        rig.rest(share)
        assertEquals(0, share.tries.size)
    }

    @Test fun `after the server ended the login it waits for the same person, never for somebody else`() = runBlocking {
        for (who in listOf("u1", "u2")) {
            val rig = Rig()
            rig.repo.refresh()
            rig.server.offline = true
            val id = rig.chosen("@share")
            rig.server.offline = false
            rig.server.token = "tick_other"
            rig.repo.refresh()
            assertNull(rig.sessions.current())
            val next = Rig(account = null, store = rig.store, firstId = 100)
            next.repo.load()
            assertEquals("asked about before somebody else logs in", 1, next.repo.later.waiting("@share"))
            val none = Seen("@share", next)
            next.rest(none)
            assertEquals("nothing goes without a login", 0, none.tries.size)
            next.server.intercept = { r ->
                if (r.line() == "GET /config.js") {
                    next.server.token = "tick_new"
                    json("""export default {"timeZone":"Europe/Amsterdam","userId":"$who","userName":"Sam"};""")
                } else null
            }
            val res = next.repo.loginWithKey("https://tick.test", "tick_new")
            // Somebody else is asked first: the task did not get there either.
            assertEquals(who, who == "u2", res is LoginResult.WouldLose)
            if (res is LoginResult.WouldLose) assertTrue(next.repo.loginAnyway(agreed = 99) is LoginResult.Ok) else assertTrue("$res", res is LoginResult.Ok)
            next.repo.refresh()
            val share = Seen("@share", next)
            next.rest(share)
            assertEquals(who, listOf(id).takeIf { who == "u1" }.orEmpty(), share.got.map { it.first })
        }
    }

    @Test fun `logging out takes it away`() = runBlocking {
        val rig = Rig()
        rig.repo.load()
        rig.server.offline = true
        rig.chosen("@share")
        assertTrue(rig.repo.logout(agreed = 99))
        assertEquals(0, rig.repo.later.all().size)
    }

    @Test fun `work for a login that is over changes nothing`() = runBlocking {
        val rig = Rig()
        rig.repo.load()
        val id = rig.chosen("@share")
        val mark = rig.sessions.current()!!
        assertTrue(rig.repo.logout(agreed = 99))
        assertNull(rig.repo.later.change(mark, id, "@share") { it.copy(tries = 5) })
    }

    @Test fun `a feature that breaks does not take the others along`() = runBlocking {
        val rig = Rig()
        rig.chosen("@bad", "@share")
        val bad = object : AfterCreate {
            override val draftField = "@bad"
            override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent = throw IllegalStateException("broken")
        }
        val share = Seen("@share", rig)
        rig.rest(bad, share)
        assertEquals(1, share.got.size)
        assertEquals(listOf("@bad" to 1), rig.repo.later.all().map { it.field to it.failed })
    }
}
