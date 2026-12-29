package nl.detussenpartij.tick.core.taskedit

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.net.ServerError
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

    @Test fun `a server that is still busy with it is asked again and again, and that is never the end of it`() = runBlocking {
        val rig = Rig()
        rig.chosen("@share")
        val rounds = 2 * AfterCreates.MOST_FAILS
        val share = Seen("@share", rig).apply {
            repeat(AfterCreates.MOST_FAILS - 1) { ends += AfterCreate.Sent.TROUBLE }
            repeat(rounds) { ends += AfterCreate.Sent.BUSY }
        }
        repeat(AfterCreates.MOST_FAILS - 1 + rounds) {
            rig.rest(share)
            rig.now += LaterChoice.MOST_MS
        }
        assertEquals("waits, and longer each time", AfterCreates.MOST_FAILS - 1 + rounds, rig.repo.later.all().single().tries)
        assertEquals("what failed before does not count any more", 0, rig.repo.later.all().single().failed)
        rig.rest(share)
        assertFalse(share.tries.last().last)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    /** The server keeps a file that is still being stored for two minutes; the try after that gets it there (Q-125). */
    @Test fun `the waits after a busy server are past two minutes at the fifth try, each asked for by the app itself`() = runBlocking {
        val rig = Rig()
        rig.chosen("@share")
        val start = rig.now
        val share = Seen("@share", rig).apply { repeat(4) { ends += AfterCreate.Sent.BUSY } }
        val at = ArrayList<Long>()
        while (rig.repo.later.all().isNotEmpty()) {
            at += (rig.now - start) / 1000
            rig.rest(share)
            rig.repo.later.all().firstOrNull()?.let { rig.now = it.due }
        }
        assertEquals(listOf(0L, 10L, 30L, 70L, 150L), at)
        assertEquals(listOf(10_000L, 20_000L, 40_000L, 80_000L), rig.soon)
    }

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

    @Test fun `a try that is due within three minutes gets a round of its own, a longer wait is for the usual rounds`() = runBlocking {
        val rig = Rig()
        rig.chosen("@share")
        val share = Seen("@share", rig).apply { repeat(6) { ends += AfterCreate.Sent.TROUBLE } }
        repeat(6) {
            rig.rest(share)
            rig.now += rig.repo.later.all().single().due - rig.now
        }
        assertEquals("up to 160 s, not 320 and more", listOf(10_000L, 20_000L, 40_000L, 80_000L, 160_000L), rig.soon)
        rig.rest(share)
        assertEquals("done: nothing to ask for", 5, rig.soon.size)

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

    /** A feature that is always told no. */
    private object Never : AfterCreate {
        override val draftField = "@never"
        override suspend fun send(context: Context, repo: TickRepository, later: Later) =
            later.notDone(listOf(later.value), ServerError("err.share_user_unknown", mapOf("max" to "3"))) { }
    }

    private suspend fun Rig.no(): String = repo.addTask("Plan the trip", later = mapOf("@never" to JsonPrimitive("alex")))!!.also { AfterCreates.run(context, repo, it, listOf(Never)) { } }
    private suspend fun Rig.lines() = repo.later.refused.first()

    @Test fun `what could not be done stays for the same person when the server ended the login, never for somebody else`() = runBlocking {
        for (who in listOf("u1", "u2")) {
            val rig = Rig()
            rig.repo.refresh()
            val id = rig.no()
            assertEquals(listOf(LaterRefused(id, "@never", JsonPrimitive("alex"), ServerError("err.share_user_unknown", mapOf("max" to "3")))), rig.lines())
            assertEquals("it does not wait", emptyList<LaterChoice>(), rig.repo.later.all())
            rig.server.token = "tick_other"
            rig.repo.refresh()
            assertNull(rig.sessions.current())
            val next = Rig(account = null, store = rig.store, firstId = 100)
            next.repo.load()
            next.server.intercept = { r ->
                if (r.line() == "GET /config.js") {
                    next.server.token = "tick_new"
                    json("""export default {"timeZone":"Europe/Amsterdam","userId":"$who","userName":"Sam"};""")
                } else null
            }
            val res = next.repo.loginWithKey("https://tick.test", "tick_new")
            assertTrue("nothing is lost, so nothing is asked: $res", res is LoginResult.Ok)
            assertEquals(who, if (who == "u1") listOf(id) else emptyList(), next.lines().map { it.task })
        }
    }

    @Test fun `what could not be done goes when the phone has not had its task for a month, not before`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        val id = rig.no()
        val mark = rig.sessions.current()!!
        val day = 24 * 60 * 60_000L
        rig.repo.later.sweep(mark, rig.now + 90 * day)
        assertEquals("as long as the task is there", 1, rig.lines().size)
        val task = rig.store.read { it.task(id) }!!
        rig.store.write(mark) { it.removeTask(id) }
        rig.repo.later.sweep(mark, rig.now + 100 * day)
        rig.repo.later.sweep(mark, rig.now + 129 * day)
        assertEquals("it may be in the trash", 1, rig.lines().size)
        rig.store.write(mark) { it.putTask(task) }
        rig.repo.later.sweep(mark, rig.now + 131 * day)
        assertEquals("and it came back", listOf(0L), rig.lines().map { it.gone })
        rig.store.write(mark) { it.removeTask(id) }
        rig.repo.later.sweep(mark, rig.now + 140 * day)
        rig.repo.later.sweep(mark, rig.now + 171 * day)
        assertEquals(emptyList<LaterRefused>(), rig.lines())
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

    // ---------- taken back ----------

    private val xy = JsonArray(listOf(JsonPrimitive("x"), JsonPrimitive("y")))

    /** A feature with parts, that [during] its call can be interfered with; the server [has] what it says. */
    private open class Parted(var has: AfterCreate.There? = AfterCreate.There.NO, var during: suspend () -> Unit = {}) : AfterCreate {
        override val draftField = "@parts"
        val sent = mutableListOf<List<String>>()
        val forgotten = mutableListOf<String>()
        var asked = 0
        var end = AfterCreate.Sent.DONE

        override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent {
            sent += (later.value as JsonArray).map { key(it) }
            during()
            return end
        }

        override suspend fun there(context: Context, repo: TickRepository, taskId: String, part: JsonElement) = has.also { asked++ }
        override suspend fun forget(context: Context, repo: TickRepository, taskId: String, part: JsonElement) { forgotten += (part as JsonPrimitive).content }
    }

    private suspend fun Rig.back(id: String, feature: AfterCreate, part: String, gone: () -> Unit = {}) = AfterCreates.withdraw(context, repo, id, feature, JsonPrimitive(part), gone)

    @Test fun `a part that never went is gone without a connection, and the server is not asked about it`() = runBlocking {
        val rig = Rig()
        rig.server.offline = true
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to xy))!!
        val feature = Parted()
        rig.back(id, feature, "x")
        assertEquals(listOf("x"), feature.forgotten)
        assertEquals(listOf(JsonPrimitive("y")), rig.repo.later.all().single().parts)
        rig.server.offline = false
        rig.repo.refresh()
        rig.rest(feature)
        assertEquals(listOf(listOf("y")), feature.sent)
        assertEquals(0, feature.asked)
        var gone = 0
        rig.back(id, feature, "y") { gone++ }
        assertEquals("it does not wait any more, and that is said", 1, gone)
    }

    @Test fun `taken back while its files are being copied - it is not sent, and the copy goes too`() = runBlocking {
        val rig = Rig()
        rig.server.offline = true
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to xy))!!
        val copying = CompletableDeferred<Unit>()
        val begun = CompletableDeferred<Unit>()
        val feature = object : Parted() {
            override fun key(part: JsonElement) = super.key(part).removePrefix("copy of ")
            override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement {
                begun.complete(Unit)
                copying.await()
                return JsonArray((value as JsonArray).map { JsonPrimitive("copy of " + key(it)) })
            }
        }
        val save = launch(Dispatchers.Default) { AfterCreates.run(context, rig.repo, id, listOf(feature)) {} }
        begun.await()
        val back = launch(Dispatchers.Default) { rig.back(id, feature, "x") }
        while (rig.repo.later.all().single().withdrawn.isEmpty()) delay(5)
        copying.complete(Unit)
        back.join()
        save.join()
        assertEquals(listOf("copy of x"), feature.forgotten)
        assertEquals(listOf(JsonPrimitive("copy of y")), rig.repo.later.all().single().parts)
    }

    @Test fun `what went is looked up, only what is not there is forgotten, and a server that cannot say is asked again`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to xy))!!
        rig.repo.refresh()
        val feature = Parted(has = null).apply { end = AfterCreate.Sent.OFFLINE }
        rig.rest(feature)
        rig.back(id, feature, "x")
        rig.rest(feature)
        assertEquals("the wish is kept", setOf("x"), rig.repo.later.all().single().withdrawn)
        assertEquals("the other one is not tried before its time", 1, feature.sent.size)
        feature.has = AfterCreate.There.NO
        feature.end = AfterCreate.Sent.DONE
        rig.now += LaterChoice.MOST_MS
        rig.rest(feature)
        assertEquals(listOf(listOf("x", "y"), listOf("y")), feature.sent)
        assertEquals(listOf("x"), feature.forgotten)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    /** With nobody there to hear it, it waits; the next run of the app still knows, and does not ask again. */
    @Test fun `taken back too late is kept until somebody is there to hear it`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to JsonArray(listOf(JsonPrimitive("x")))))!!
        rig.repo.refresh()
        val feature = Parted(has = AfterCreate.There.YES)
        feature.during = { rig.back(id, feature, "x") }
        rig.rest(feature)
        assertEquals(mapOf("x" to true), rig.repo.later.all().single().there)
        val next = rig.again()
        next.repo.load()
        next.rest(feature)
        assertEquals(1, feature.asked)
        assertEquals("sent once", 1, feature.sent.size)
        assertEquals(mapOf("x" to true), next.repo.later.all().single().there)
    }

    /** The next try is due while nobody can say yet whether the withdrawn part arrived: only the other one goes. */
    @Test fun `a try that is due leaves out what was taken back, also while its fate is unknown`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to xy))!!
        rig.repo.refresh()
        val feature = Parted(has = null).apply { end = AfterCreate.Sent.OFFLINE }
        rig.rest(feature)
        rig.back(id, feature, "x")
        rig.now += LaterChoice.MOST_MS
        rig.rest(feature)
        assertEquals(listOf(listOf("x", "y"), listOf("y")), feature.sent)
        assertEquals(setOf("x"), rig.repo.later.all().single().withdrawn)
    }

    /** One after the other: its turn comes between the wish and the moment its copy is gone. */
    @Test fun `a part whose turn comes while it is being thrown away does not go`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to xy))!!
        rig.repo.refresh()
        val throwing = CompletableDeferred<Unit>()
        val gone = CompletableDeferred<Unit>()
        val went = mutableListOf<String>()
        lateinit var back: Job
        val outer = this
        lateinit var me: AfterCreate
        val feature = object : Parted() {
            override val oneByOne = true
            override suspend fun forget(context: Context, repo: TickRepository, taskId: String, part: JsonElement) {
                throwing.complete(Unit)
                gone.await()
            }

            override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent {
                for (part in later.value as JsonArray) {
                    if (key(part) == "y") {
                        back = outer.launch(Dispatchers.Default) { rig.back(id, me, "y") }
                        throwing.await()
                    }
                    if (!later.begin(part)) continue
                    went += key(part)
                    later.done(part, arrived = true)
                }
                gone.complete(Unit)
                return AfterCreate.Sent.DONE
            }
        }
        me = feature
        rig.rest(feature)
        back.join()
        assertEquals(listOf("x"), went)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    // ---------- added to a task that is there ----------

    private fun parts(vararg names: String) = names.map(::JsonPrimitive)
    private fun LaterChoice.names() = parts.map { (it as JsonPrimitive).content }

    /** Sends one by one, and says what happened. [on] runs when a part goes. */
    private open class Files(val on: suspend (String) -> Unit = {}) : AfterCreate {
        override val draftField = "@parts"
        override val oneByOne = true
        val made = mutableListOf<List<String>>()
        val went = mutableListOf<String>()
        override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement? = value.also { made += (it as JsonArray).map(::key) }
        override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent {
            for (part in later.value as JsonArray) {
                if (!later.begin(part)) continue
                on(key(part))
                went += key(part)
                later.done(part, arrived = true)
            }
            return AfterCreate.Sent.DONE
        }
    }

    @Test fun `what is added to a task is stored before anything else, and the next run does it when the app ends`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip")!!
        rig.repo.refresh()
        val mark = rig.repo.sessions.peek()!!
        rig.transport.clear()
        assertTrue(rig.repo.later.add(mark, id, "@parts", parts("x", "y")) { (it as JsonPrimitive).content })
        assertEquals(emptyList<String>(), rig.transport.lines())
        val next = rig.again()
        next.repo.load()
        val files = Files()
        next.rest(files)
        assertEquals(listOf("x", "y"), files.went)
        assertEquals(emptyList<LaterChoice>(), next.repo.later.all())
    }

    @Test fun `without a connection it waits, with what waited already, and each is made ready once`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip")!!
        rig.repo.refresh()
        rig.server.offline = true
        val files = Files()
        var waits = 0
        AfterCreates.add(context, rig.repo, id, files, parts("x")) { waits++ }
        AfterCreates.add(context, rig.repo, id, files, parts("y", "z")) { waits++ }
        // The same part again is still one part.
        AfterCreates.add(context, rig.repo, id, files, parts("y")) { waits++ }
        assertEquals(3, waits)
        assertEquals(listOf("x", "y", "z"), rig.repo.later.all().single().names())
        assertEquals(listOf(listOf("x"), listOf("y", "z")), files.made)
        rig.server.offline = false
        AfterCreates.add(context, rig.repo, id, files, parts("w")) { waits++ }
        assertEquals("all of it went, so nobody hears that it follows", 3, waits)
        assertEquals(listOf("x", "y", "z", "w"), files.went)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    @Test fun `what is added while the others go is not lost with them, and goes only when it is made ready`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip")!!
        rig.repo.refresh()
        val mark = rig.repo.sessions.peek()!!
        val files = Files { if (it == "x") rig.repo.later.add(mark, id, "@parts", parts("y")) { p -> (p as JsonPrimitive).content } }
        AfterCreates.add(context, rig.repo, id, files, parts("x")) { }
        assertEquals(listOf("x"), files.went)
        assertEquals(listOf("y"), rig.repo.later.all().single().names())
        assertEquals(setOf("y"), rig.repo.later.all().single().fresh)
        rig.rest(files)
        assertEquals(listOf("x", "y"), files.went)
        assertEquals(listOf(listOf("x"), listOf("y")), files.made)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    @Test fun `what is added meanwhile and what is taken back meanwhile both keep their place while others are made ready`() = runBlocking {
        val rig = Rig()
        val id = rig.repo.addTask("Plan the trip", later = mapOf("@parts" to JsonArray(parts("x", "y"))))!!
        rig.repo.refresh()
        val mark = rig.repo.sessions.peek()!!
        var first = true
        val files = object : Files() {
            override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement? {
                if (first) {
                    first = false
                    repo.later.add(mark, id, "@parts", parts("z"), ::key)
                    repo.later.withdraw(mark, id, "@parts", "y", ::key)
                }
                return super.made(context, repo, taskId, value)
            }
        }
        rig.rest(files)
        rig.rest(files)
        assertEquals(listOf("x", "z"), files.went)
        assertEquals(listOf(listOf("x", "y"), listOf("z")), files.made)
        assertEquals(emptyList<LaterChoice>(), rig.repo.later.all())
    }

    @Test fun `a choice is read back as it was written, also one of an older version`() {
        val c = LaterChoice("t", "@parts", JsonArray(parts("x", "y")), ready = true, fresh = setOf("y"))
        assertEquals(c, LaterChoice.of(c.toJson()))
        val old = LaterChoice.of(Json.parseToJsonElement("""{"task":"t","field":"@parts","value":["x"],"ready":true,"tried":5,"tries":1,"begun":["x"]}""").jsonObject)!!
        assertEquals(emptySet<String>() to setOf("x"), old.fresh to old.begun)
    }
}
