package nl.detussenpartij.tick.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.ai.EstimateWatch
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.taskedit.TaskEdits
import nl.detussenpartij.tick.core.testing.JvmTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The features with AI against a real local Tick whose AI is made up (`src/test/smoke/ai-server.ts`): how long a task
 * takes, Split with AI, and sorting and clearer titles in Tidy up, with a slow answer, an error and a budget that is
 * used up. Skipped unless `TICK_SMOKE_AI=1` and what `ServerSmokeTest` needs: never against a Tick with a real AI.
 */
class AiSmokeTest {
    private val base = System.getenv("TICK_SMOKE_BASE").orEmpty()
    private val api = Api(JvmTransport())
    private val accounts = MemoryAccountStore()
    private val sessions = Sessions(accounts)
    private val store = MemoryStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engine = SyncEngine(api, sessions, store).also { it.repeatEngine = LogicRepeatEngine }
    private val repo = TickRepository(sessions, store, engine, Login(api, Login.deviceName("Smoke test")), scope)

    private fun post(path: String) {
        val c = URI(base + path).toURL().openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        assertEquals("not the server with the made-up AI", 200, c.responseCode)
    }

    private fun onServer(id: String): JsonObject {
        val res = api.call(accounts.load()!!.base, "GET", "/api/tasks", auth = Auth.Key(accounts.load()!!.token)) as ApiResult.Ok
        return res.array!!.map { it as JsonObject }.first { it.text("id") == id }
    }

    private suspend fun sync() {
        assertEquals(SyncResult.Ok, repo.refresh())
        assertEquals("changes still waiting", 0, repo.syncState.first { !it.syncing }.waiting)
    }

    /** Fetches until the task is as [ok] says: the server estimates after it answered. */
    private suspend fun until(id: String, ok: (Task) -> Boolean): Task {
        repeat(20) {
            sync()
            repo.task(id)?.takeIf(ok)?.let { return it }
            delay(250)
        }
        error("not so: ${repo.task(id)?.json}")
    }

    private fun length(task: Task?) = task?.let { it.durationMin to it.durationSource }
    private fun lengthOnServer(id: String) = onServer(id).let { it.number("duration_min")?.toInt() to it.text("duration_source") }

    @Test fun `durations, steps, sorting, titles and the budget, against a server with a made-up AI`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_AI=1 with a server that makes its AI up", base.isNotEmpty() && System.getenv("TICK_SMOKE_AI") == "1")
        val made = ArrayList<String>()
        suspend fun add(title: String, more: JsonObject = JsonObject(emptyMap()), at: Instant? = null) =
            repo.addTask("Smoke $title", remindAt = at, more = more)!!.also { made += it }
        try {
            post("/smoke/reset")
            val origin = (repo.checkAddress(base) as AddressCheck.Ok).base
            val login = repo.loginWithPassword(origin, System.getenv("TICK_SMOKE_EMAIL").orEmpty(), System.getenv("TICK_SMOKE_PASSWORD").orEmpty())
            assertTrue("login failed: $login", login is LoginResult.Ok)
            sync()
            val config = repo.serverConfig.first()
            for (flag in listOf("aiDuration", "makeSmaller", "aiManager")) assertTrue(flag, config.flag(flag))

            // --- how long it takes: estimated by the server, chosen by hand, and let go again ---
            // As the feature does: one more look after a round that brought a new task.
            val watch = EstimateWatch(scope) { repo.refresh() }
            engine.onRound = watch::afterRound
            // The estimate takes four seconds here, so it is not there yet when the server takes the task in.
            val shed = add("slow clean the shed")
            sync()
            assertNull(repo.task(shed)!!.durationSource)
            repeat(80) { if (length(repo.task(shed)) != 120 to "ai") delay(250) }
            assertEquals("estimated, and fetched by itself", 120 to "ai", length(repo.task(shed)))
            watch.stop()
            repo.editTask(shed) { put("duration_min", 45); put("duration_source", "user") }
            assertEquals("at once", 45 to "user", length(repo.task(shed)))
            sync()
            assertEquals(45 to "user", lengthOnServer(shed))
            repo.editTask(shed) { put("title", "Smoke clean the big shed") }
            sync()
            delay(1_000)
            sync()
            assertEquals("another title does not change what was chosen", 45 to "user", length(repo.task(shed)))
            repo.setDone(shed)
            sync()
            repo.undoDone(shed)
            sync()
            assertEquals("ticked and undone", 45 to "user", length(repo.task(shed)))
            repo.editTask(shed) { put("duration_min", JsonNull); put("duration_source", JsonNull) }
            until(shed) { length(it) == 120 to "ai" }

            val tomorrow = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES)
            val plants = add("water the plants", buildJsonObject { put("repeat", "FREQ=DAILY") }, tomorrow)
            until(plants) { length(it) == 10 to "ai" }
            repo.editTask(plants) { put("duration_min", 15); put("duration_source", "user") }
            repo.setDone(plants)
            sync()
            assertTrue("it moved on", repo.task(plants)!!.remindAt!! > tomorrow)
            assertEquals(15 to "user", length(repo.task(plants)))
            assertEquals(15 to "user", lengthOnServer(plants))

            // --- Split with AI ---
            val party = add("party for Alex")
            assertEquals("a task that was not sent yet goes first", Online.Ok(4), repo.ai.split(party))
            val split = repo.ai.splits.value.getValue(party)
            assertNull("plenty left", split.left)
            TaskEdits(repo, scope).addSubtasks(repo.task(party)!!, split.chosen) { made += it }.join()
            sync()
            val steps = repo.openTasks.first().filter { it.parentId == party }.sortedBy { it.position }
            assertEquals(listOf("Write down who comes", "Choose a cake", "Order the cake", "Send the invitations"), steps.map { it.title })
            assertEquals("a step has no steps", "err.subtask_no_children", (repo.ai.split(steps[0].id) as? Online.Refused)?.key)
            assertEquals("a slow answer", Online.Ok(4), repo.ai.split(add("slow party")))
            assertEquals("err.ai_failed", (repo.ai.split(add("broken")) as Online.Refused).key)
            assertEquals("err.ai_quota", (repo.ai.split(add("quota")) as Online.Refused).key)
            repo.ai.look()
            assertEquals("the person's own budget is not used up by that", false, repo.ai.sorting.value!!.rest)

            // --- Tidy up: sorting, and a clearer title ---
            val milk = add("milk for later")
            val thing = add("that thing for later")
            sync()
            delay(1_000)
            post("/smoke/old")
            sync()
            assertNull(repo.task(milk)!!.durationSource)
            repo.ai.sort()
            val sorted = repo.ai.sorting.value!!
            assertEquals("all have their place", 0, sorted.left)
            assertTrue(thing in sorted.unclear && milk !in sorted.unclear)
            assertEquals(10 to "ai", length(repo.task(milk)))
            assertEquals(Online.Ok(3), repo.ai.titles(thing))
            assertEquals("Order a cake for Sam", repo.ai.ideas.value.getValue(thing).ideas.first())
            repo.ai.clear(thing)
            repo.ai.look()
            assertTrue("the server knows too", thing !in repo.ai.sorting.value!!.unclear)

            // --- the budget of the day ---
            val costly = add("costly party")
            assertEquals(Online.Ok(4), repo.ai.split(costly))
            assertNotNull("little left is said", repo.ai.splits.value.getValue(costly).left)
            repo.ai.split(costly)
            assertEquals("err.ai_limit", (repo.ai.split(costly) as Online.Refused).key)
            assertTrue(repo.ai.sorting.value!!.rest)
            assertEquals("the steps of before are still there", 4, repo.ai.splits.value.getValue(costly).steps.size)
            assertEquals(Online.Ok(1), repo.ai.loadUsage())
            assertTrue(repo.ai.usage.value!!.let { it.used >= it.budget && it.resetAt.isAfter(Instant.now()) })
        } finally {
            made.forEach { repo.deleteTask(it) }
            repo.refresh()
            repo.logout(agreed = 99)
            scope.cancel()
        }
    }
}
