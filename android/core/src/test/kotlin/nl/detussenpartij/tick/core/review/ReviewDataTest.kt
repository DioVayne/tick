package nl.detussenpartij.tick.core.review

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.logic.Review
import nl.detussenpartij.tick.logic.ReviewPrefs
import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime

/**
 * [ReviewData] and the outbox change `reviewed`: what Tidy up does through the repository. "Looked at" is the op
 * `reviewed` of public/store.js (`applyLocal`, `toHttp` and `lightOp`; test/store.test.ts and
 * test/tickmanager-api.test.ts for the route); the lists and the days are `toggleList` and `saveDays` in
 * public/manager.js against `PUT /api/review/lists/:id` and `PATCH /api/settings`.
 */
class ReviewDataTest {
    private val old = "2029-10-01T09:00:00.000Z"

    private fun rig(vararg tasks: kotlinx.serialization.json.JsonObject) = Rig().also { rig ->
        runBlocking {
            rig.server.put(*tasks)
            rig.server.intercept = { r ->
                val id = r.line().removePrefix("POST /api/tasks/").substringBefore('/')
                when {
                    !r.line().endsWith("/reviewed") -> null
                    rig.server.tasks[id] == null -> refusal(404, "err.not_found")
                    else -> json("""{"ok":true,"reviewed_at":"2030-01-07T09:00:01.000Z"}""")
                }
            }
            rig.repo.refresh()
            rig.transport.clear()
        }
    }

    private suspend fun Rig.ops() = store.read { it.ops() }
    private suspend fun Rig.reviewedAt(id: String) = repo.task(id)?.json?.text("reviewed_at")

    // ---------- the change "looked at" ----------

    @Test fun `looked at shows at once, waits without a connection and goes as its own request`() = runBlocking {
        val rig = rig(task("a", "created_at" to str(old)))
        rig.server.offline = true
        rig.repo.review.markReviewed("a")
        assertEquals("2030-01-07T09:00:00.000Z", rig.reviewedAt("a"))
        assertEquals(listOf(OpType.REVIEWED), rig.ops().map { it.type })
        assertEquals(1, rig.state().waiting)
        rig.server.offline = false
        rig.transport.clear()
        rig.repo.refresh()
        assertEquals("POST /api/tasks/a/reviewed", rig.transport.writes().single())
        assertEquals("{}", rig.transport.requests.first { it.method == "POST" }.body)
        assertEquals(0, rig.state().waiting)
    }

    @Test fun `it is a light change - no new list of tasks is fetched for it`() = runBlocking {
        val rig = rig(task("a", "created_at" to str(old)))
        rig.repo.review.markReviewed("a")
        assertEquals(listOf("POST /api/tasks/a/reviewed"), rig.transport.lines())
        val op = OutboxOp(type = OpType.REVIEWED, taskId = "a", at = 1L, title = "a")
        assertTrue(SyncEngine.lightOp(op))
        assertEquals(Parts.NONE, SyncEngine.partsFor(op, listOf("Inbox")))
        assertEquals(OpType.REVIEWED, OpType.of("reviewed"))
    }

    @Test fun `a waiting looked-at stays on top of what the server gives meanwhile`() = runBlocking {
        val rig = rig(task("a", "created_at" to str(old)))
        rig.server.intercept = { r -> if (r.line().endsWith("/reviewed")) json("oops", 500) else null }
        rig.repo.review.markReviewed("a")
        rig.repo.refresh()
        assertEquals("the server's copy has no mark yet", "2030-01-07T09:00:00.000Z", rig.reviewedAt("a"))
        assertEquals(1, rig.state().waiting)
    }

    @Test fun `a task that is gone or unknown is not marked, and one deleted elsewhere lapses quietly`() = runBlocking {
        val rig = rig(task("a", "created_at" to str(old)), task("b", "created_at" to str(old)))
        rig.repo.review.markReviewed("nope")
        rig.repo.deleteTask("b")
        rig.transport.clear()
        rig.repo.review.markReviewed("b")
        assertEquals(emptyList<String>(), rig.transport.writes())
        // Deleted on another phone: the server answers 404 and nothing is set aside.
        rig.server.tasks.remove("a")
        rig.repo.review.markReviewed("a")
        assertEquals(0, rig.state().waiting)
        assertEquals(emptyList<Any>(), rig.state().aside)
    }

    // ---------- the task as the rule sees it ----------

    @Test fun `made and looked at are read from the task, and a task without a birthday is never old`() {
        val now = Instant.parse("2030-01-07T09:00:00Z")
        val seen = TaskInReview(task("a", "created_at" to str(old), "reviewed_at" to str("2029-12-20T09:00:00.000Z"), "list" to str("Home"), "pinned" to bool(true)).asTask(), now)
        assertEquals(Instant.parse(old), seen.createdAt)
        assertEquals(Instant.parse("2029-12-20T09:00:00Z"), seen.reviewedAt)
        assertEquals("Home", seen.list)
        assertTrue(seen.pinned)
        assertFalse(seen.isSubtask || seen.repeats || seen.done)
        val fresh = TaskInReview(task("b").asTask(), now)
        assertEquals(now, fresh.createdAt)
        assertNull(fresh.reviewedAt)
        assertFalse(Review.isStale(fresh, ReviewPrefs(), emptySet(), now))
        assertTrue(Review.isStale(TaskInReview(task("c", "created_at" to str(old)).asTask(), now), ReviewPrefs(), emptySet(), now))
    }

    // ---------- settings ----------

    @Test fun `the settings come from the server's config, with the defaults for what it does not say`() {
        assertEquals(PlanSettings(), PlanSettings.of(null))
        assertEquals(PlanSettings(), PlanSettings.of("not json"))
        assertEquals(PlanSettings(), PlanSettings.of("""{"timeZone":"Europe/Amsterdam"}"""))
        val s = PlanSettings.of("""{"tickmanager":false,"reviewNewDays":7,"reviewSeenDays":60,"weekStart":"sun","reminderTime":"07:30"}""")
        assertEquals(ReviewPrefs(on = false, newDays = 7, seenDays = 60), s.review)
        assertEquals(WeekStart.SUN, s.weekStart)
        assertEquals(LocalTime.of(7, 30), s.reminderTime)
    }

    @Test fun `saving the days asks the server and brings its settings back`() = runBlocking {
        val rig = rig()
        var days = 14
        rig.server.intercept = { r ->
            when (r.line()) {
                "PATCH /api/settings" -> json("{}").also { days = 21 }
                "GET /config.js" -> json("""export default {"timeZone":"Europe/Amsterdam","userId":"u1","reviewNewDays":$days,"reviewSeenDays":30};""")
                else -> null
            }
        }
        assertEquals(Online.Ok(), rig.repo.review.saveDays())
        assertEquals(Online.Ok(1), rig.repo.review.saveDays(newDays = 21))
        assertEquals("""{"reviewNewDays":21}""", rig.transport.requests.first { it.method == "PATCH" }.body)
        assertEquals(21, rig.repo.review.settings.first().review.newDays)
        rig.transport.clear()
        rig.repo.review.saveDays(seenDays = 45)
        assertEquals("""{"reviewSeenDays":45}""", rig.transport.requests.first { it.method == "PATCH" }.body)
    }

    @Test fun `a server that only takes settings from the web app says so, and offline says so too`() = runBlocking {
        val rig = rig()
        rig.server.intercept = { r -> if (r.line() == "PATCH /api/settings") refusal(403, "err.forbidden", "Not allowed with this sign-in") else null }
        assertEquals(Online.Refused("err.forbidden", "Not allowed with this sign-in"), rig.repo.review.saveDays(newDays = 21))
        assertEquals(14, rig.repo.review.settings.first().review.newDays)
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.review.saveDays(newDays = 21))
        assertEquals(0, rig.state().waiting)
    }

    // ---------- lists ----------

    @Test fun `a list the server marks as left alone is skipped`() {
        val lists = listOf(
            TaskList("Inbox"),
            TaskList("Home", "l1", raw = """{"name":"Home","id":"l1","review":true}"""),
            TaskList("Someday", "l2", raw = """{"name":"Someday","id":"l2","review":false}"""),
            TaskList("Old server", "l3", raw = """{"name":"Old server","id":"l3"}"""),
        )
        assertEquals(setOf("Someday"), ReviewData.skipped(lists))
        assertEquals(listOf(true, true, false, true), lists.map(ReviewData::included))
    }

    @Test fun `leaving a list alone asks the server and fetches the lists again`() = runBlocking {
        val rig = rig(task("a", "list" to str("Some day")))
        var review = true
        rig.server.intercept = { r ->
            when (r.line()) {
                "PUT /api/review/lists/list%20Some%20day" -> json("""{"ok":true}""").also { review = false }
                "GET /api/lists" -> json("""[{"name":"Some day","id":"list Some day","open":1,"review":$review}]""")
                else -> null
            }
        }
        rig.repo.refresh()
        assertEquals(emptySet<String>(), ReviewData.skipped(rig.repo.lists.first()))
        rig.transport.clear()
        assertEquals(Online.Ok(1), rig.repo.review.setListIncluded("list Some day", false))
        assertEquals("""{"include":false}""", rig.transport.requests.first { it.method == "PUT" }.body)
        assertEquals(setOf("Some day"), ReviewData.skipped(rig.repo.lists.first()))
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.review.setListIncluded("list Some day", true))
        assertEquals(setOf("Some day"), ReviewData.skipped(rig.repo.lists.first()))
    }
}
