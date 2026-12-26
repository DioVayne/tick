package nl.detussenpartij.tick.core.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long a task takes, in the data of the phone: `watchEstimates` of public/store.js, and what keeps the two fields. */
class EstimateWatchTest {
    private fun op(type: OpType, body: String = "{}") = OutboxOp(type = type, taskId = "a", body = body, at = 0, title = "a")

    @Test fun `the server estimates after a new task, another title and when it is asked again, and after nothing else`() {
        assertTrue(EstimateWatch.estimated(op(OpType.CREATE, """{"title":"x"}""")))
        assertTrue(EstimateWatch.estimated(op(OpType.UPDATE, """{"title":"x"}""")))
        assertTrue(EstimateWatch.estimated(op(OpType.UPDATE, """{"duration_min":null,"duration_source":null}""")))
        assertFalse(EstimateWatch.estimated(op(OpType.UPDATE, """{"duration_min":15,"duration_source":"user"}""")))
        assertFalse(EstimateWatch.estimated(op(OpType.UPDATE, """{"description":"x"}""")))
        assertFalse("ticking", EstimateWatch.estimated(op(OpType.UPDATE, """{"done":true}""")))
        assertFalse(EstimateWatch.estimated(op(OpType.DELETE)))
    }

    @Test fun `the tasks are fetched once, a moment after the last such change, and not any more after stop`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var fetched = 0
        val watch = EstimateWatch(scope, waitMs = 60) { fetched++ }
        val made = SyncRound(SyncResult.Ok, Parts.TASKS, 0, listOf(op(OpType.CREATE)))
        watch.afterRound(SyncRound(SyncResult.Ok, Parts.TASKS, 0))
        watch.afterRound(SyncRound(SyncResult.Ok, Parts.TASKS, 0, listOf(op(OpType.UPDATE, """{"pinned":true}"""))))
        delay(150)
        assertEquals("nothing to wait for", 0, fetched)
        repeat(3) { watch.afterRound(made) }
        delay(300)
        assertEquals(1, fetched)
        watch.afterRound(made)
        watch.stop()
        delay(150)
        assertEquals(1, fetched)
        scope.cancel()
    }

    private fun Rig.length(id: String = "a"): Pair<Int?, String?> = runBlocking { repo.task(id)!!.let { it.durationMin to it.durationSource } }

    /** The body of every change that was sent, to look for a request too many. */
    private fun Rig.patches() = transport.requests.filter { it.method == "PATCH" }.map { it.body }

    @Test fun `a length chosen without a connection is there at once and goes in one change, also after a restart`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a", "duration_min" to num(45), "duration_source" to str("ai")))
        rig.repo.refresh()
        assertEquals(45 to "ai", rig.length())
        rig.server.offline = true
        rig.repo.editTask("a") { put("duration_min", 15); put("duration_source", "user") }
        assertEquals(15 to "user", rig.length())
        rig.server.offline = false
        rig.transport.clear()
        rig.repo.refresh()
        val sent = rig.patches().map { nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(it!!) as kotlinx.serialization.json.JsonObject }
        assertEquals("one change with both fields", listOf(listOf("15", "\"user\"")), sent.map { listOf(it["duration_min"].toString(), it["duration_source"].toString()) })
        assertEquals(15 to "user", rig.length())
    }

    @Test fun `another title, ticking, Undo and a new time leave the length alone`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a", "duration_min" to num(90), "duration_source" to str("user")))
        rig.repo.refresh()
        for (offline in listOf(false, true)) {
            rig.server.offline = offline
            rig.repo.editTask("a") { put("title", "Other") }
            rig.repo.editTask("a") { put("remind_at", JsonNull) }
            rig.repo.setDone("a")
            assertEquals(90 to "user", rig.repo.recentlyDoneOf("a"))
            rig.repo.undoDone("a")
            rig.repo.deleteTask("a")
            rig.repo.restoreTask("a")
            assertEquals("offline: $offline", 90 to "user", rig.length())
        }
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals(90 to "user", rig.length())
    }

    private suspend fun nl.detussenpartij.tick.core.data.TickRepository.recentlyDoneOf(id: String): Pair<Int?, String?> = task(id)!!.let {
        assertTrue(it.done)
        it.durationMin to it.durationSource
    }

    @Test fun `a repeating task keeps its length when it moves on to its next time`() = runBlocking {
        val rig = Rig(repeat = nl.detussenpartij.tick.core.testing.WEEKLY)
        val rep = kotlinx.serialization.json.buildJsonObject { put("rule", "FREQ=WEEKLY"); put("start", "2030-01-07T09:00:00.000Z"); put("at", "2030-01-07T09:00:00.000Z") }
        rig.server.put(task("a", "duration_min" to num(20), "duration_source" to str("ai"), "repeat" to rep, "remind_at" to str("2030-01-07T09:00:00.000Z")))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.setDone("a", "2030-01-07T09:00:00.000Z")
        assertEquals("2030-01-14T09:00:00.000Z", rig.repo.task("a")!!.repeat!!.at)
        assertEquals(20 to "ai", rig.length())
    }

    @Test fun `a length that is no length is none`() {
        fun of(min: kotlinx.serialization.json.JsonElement, source: kotlinx.serialization.json.JsonElement) = Task.fromJson(task("a", "duration_min" to min, "duration_source" to source))!!
        assertEquals(45, of(num(45), str("ai")).durationMin)
        assertNull(of(str("45"), str("ai")).durationMin)
        assertNull(of(bool(true), str("ai")).durationMin)
        assertNull(of(JsonNull, JsonNull).durationSource)
        assertNull(Task.fromJson(task("a"))!!.durationMin)
    }

    /** A round says which changes it brought to the server, so the feature knows when to look again. */
    @Test fun `a round of the sync names the changes that arrived, and only those`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        val rounds = ArrayList<List<OpType>>()
        rig.engine.onRound = { rounds += it.sent.map { op -> op.type } }
        rig.server.offline = true
        rig.repo.addTask("New")
        rig.repo.editTask("a") { put("title", "Other") }
        assertTrue("without a connection nothing arrived: $rounds", rounds.all { it.isEmpty() })
        rounds.clear()
        rig.server.offline = false
        rig.engine.sync(Parts.TASKS, byUser = true)
        assertEquals(setOf(OpType.CREATE, OpType.UPDATE), rounds.flatten().toSet())
        rounds.clear()
        rig.engine.sync(Parts.TASKS, byUser = true)
        assertEquals(listOf(emptyList<OpType>()), rounds)
    }
}
