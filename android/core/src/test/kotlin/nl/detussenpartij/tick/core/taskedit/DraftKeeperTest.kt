package nl.detussenpartij.tick.core.taskedit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.write
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/**
 * A half-typed task is there again after the app was ended in any way (an update, a forced stop, a restart of the
 * phone), and never comes back once it was saved or thrown away. "Ended" here: a new [Rig] on the same store, with
 * nothing left in memory.
 */
class DraftKeeperTest {
    @Before fun start() = ComposerDrafts.clear()

    @After fun end() = ComposerDrafts.clear()

    private val full = ComposerDraft(
        title = "Call Sam", remind = Instant.parse("2030-01-11T14:00:00Z"), repeat = "FREQ=DAILY", list = "Work", description = "a\nb",
        subtasks = listOf("one", "two"),
        fields = mapOf(
            "location" to buildJsonObject { put("id", "p1"); put("trigger", "leave") },
            "@people" to buildJsonArray { add(JsonPrimitive("u2")) },
            "@hatrigger" to buildJsonArray { add(JsonPrimitive("t1")) },
        ),
        more = true, ignored = "morgen", subtask = "thr",
    )

    private fun Rig.type(draft: ComposerDraft, on: String? = "Home", ids: Map<String, String> = mapOf("Work" to "l1")) =
        ComposerDrafts.keep(sessions.current(), draft, on = on, ids = ids)

    /** The process ends and the app starts again. */
    private suspend fun Rig.ended(): Rig {
        ComposerDrafts.clear()
        return again().also { it.repo.load() }
    }

    private suspend fun Rig.stored(): StoredDraft? = StoredDraft.fromJson(store.read { it.meta(Meta.DRAFT) })

    private fun Rig.now(): ComposerDraft? = ComposerDrafts.of(sessions.peek())

    private suspend fun Rig.typed(draft: ComposerDraft = full): Rig {
        repo.load()
        type(draft)
        repo.drafts.write()
        return this
    }

    @Test fun `everything that was filled in is there after the app was ended`() = runBlocking {
        val next = Rig().typed().ended()
        assertEquals(full.asKept, next.now())
        assertEquals("the list it was typed on, and the ids of the lists", "Home" to mapOf("Work" to "l1"), ComposerDrafts.toStore(next.sessions.peek()!!)!!.let { it.on to it.ids })
    }

    @Test fun `a draft without a picked list keeps the one it was typed on when the screens start anew`() = runBlocking {
        val next = Rig().typed(ComposerDraft(title = "Milk")).ended()
        assertNull(next.now()!!.list)
        ComposerDrafts.pin(next.sessions.peek())
        assertEquals("Home", next.now()!!.list)
        // One that was picked stays, and Inbox is where a task goes anyway.
        val picked = Rig().typed().ended()
        ComposerDrafts.pin(picked.sessions.peek())
        assertEquals("Work", picked.now()!!.list)
    }

    @Test fun `what was thrown away does not come back`() = runBlocking {
        val rig = Rig().typed()
        rig.type(ComposerDraft())
        rig.repo.drafts.write()
        assertNull(rig.stored())
        assertNull(rig.ended().now())
    }

    @Test fun `saving makes the task and takes the draft away in one step`() = runBlocking {
        val rig = Rig().typed()
        rig.server.offline = true
        val saving = rig.repo.drafts.saving()
        rig.type(ComposerDraft())
        rig.repo.drafts.write()
        // Ended right here: no task yet, so the draft is there still.
        assertEquals(full.asKept, rig.stored()?.draft)
        val id = rig.repo.addTask("Call Sam", "Work", subtasks = listOf("one", " ", "two"), draft = true)!!
        assertNull("before anybody says that it is over", rig.stored())
        saving.over()
        val next = rig.ended()
        assertNull(next.now())
        assertEquals("one task, with its subtasks", listOf("Call Sam"), next.open().filter { it.parentId == null }.map { it.title })
        assertEquals(listOf("one", "two"), next.open().filter { it.parentId == id }.sortedBy { it.position }.map { it.title })
        assertEquals(3, next.store.read { it.ops() }.size)
    }

    @Test fun `the task, its subtasks and the end of the draft are one write`() = runBlocking {
        val rig = Rig().typed()
        var at = -1
        // Everything a screen could see on the way: never a task next to its draft, never a task without its subtasks.
        val seen = ArrayList<Triple<Int, Int, Boolean>>()
        rig.store.beforeWrite = {
            val now = runBlocking { rig.store.read { Triple(it.allTasks().size, it.ops().size, it.meta(Meta.DRAFT) != null) } }
            if (at != rig.store.writes) seen += now
            at = rig.store.writes
        }
        rig.server.offline = true
        rig.type(ComposerDraft())
        rig.repo.addTask("Call Sam", subtasks = listOf("one", "two"), draft = true)
        rig.repo.addTask("Another")
        assertEquals(listOf(Triple(0, 0, true), Triple(3, 3, false)), seen.map { it }.distinct().take(2))
    }

    @Test fun `the next task that is typed while this one is saved stays`() = runBlocking {
        val rig = Rig().typed()
        val saving = rig.repo.drafts.saving()
        rig.type(ComposerDraft(title = "And milk"))
        rig.repo.addTask("Call Sam", draft = true)
        saving.over()
        assertEquals("And milk", rig.ended().now()?.title)
    }

    @Test fun `a task that was not made after all leaves the draft`() = runBlocking {
        val rig = Rig().typed()
        val saving = rig.repo.drafts.saving()
        rig.type(ComposerDraft())
        rig.server.token = "tick_other"
        rig.repo.refresh()
        assertNull("the server ended the login in that very moment", rig.repo.addTask("Call Sam", draft = true))
        saving.over()
        assertEquals(full.asKept, rig.stored()?.draft)
    }

    @Test fun `logging out takes it away, and nobody else ever gets it`() = runBlocking {
        val out = Rig().typed()
        assertTrue(out.repo.logout(agreed = 0))
        assertNull(out.stored())
        out.repo.drafts.write() // late, of the login that is over
        assertNull(out.stored())

        val other = Rig().typed()
        other.somebody("u2")
        assertTrue(other.repo.loginWithKey("https://tick.test", "tick_new") is LoginResult.Ok)
        assertNull(other.now())
        other.repo.drafts.write()
        assertNull(other.stored())
        assertNull(other.ended().now())
    }

    @Test fun `after the server ended the login it waits for the same person, also when the app was ended`() = runBlocking {
        for (who in listOf("u1", "u2")) {
            val rig = Rig().typed(ComposerDraft(title = "Ha"))
            rig.type(ComposerDraft(title = "Half a task")) // the last letters were not written yet
            rig.server.token = "tick_other"
            rig.repo.refresh()
            assertNull(rig.sessions.current())
            ComposerDrafts.clear()
            val next = Rig(account = null, store = rig.store, firstId = 100)
            next.repo.load()
            assertNull(next.now())
            assertTrue("asked about before somebody else logs in", next.repo.drafts.waits())
            next.somebody(who)
            assertTrue(next.repo.loginWithKey("https://tick.test", "tick_new") is LoginResult.Ok)
            assertEquals(who, "Half a task".takeIf { who == "u1" }, next.now()?.title)
            assertEquals(who, who == "u1", next.repo.drafts.waits())
        }
    }

    @Test fun `a draft of somebody else that is there all the same is not shown, and goes`() = runBlocking {
        val rig = Rig()
        rig.store.write { it.setMeta(Meta.DRAFT, StoredDraft("https://tick.test|u2", ComposerDraft(title = "Of Alex")).toJson()) }
        rig.repo.load()
        assertNull(rig.now())
        rig.repo.drafts.write()
        assertNull(rig.stored())
    }

    @Test fun `what cannot be read is no draft and stops nothing`() = runBlocking {
        for (json in listOf("not json {", "[]", "{}", """{"owner":"x","draft":[]}""", """{"draft":{"title":3,"subtasks":{},"remind":"nonsense","fields":[]}}""")) {
            ComposerDrafts.clear()
            val rig = Rig()
            rig.store.write { it.setMeta(Meta.DRAFT, json) }
            rig.repo.load()
            rig.now()
            rig.type(ComposerDraft(title = "Milk"))
            rig.repo.drafts.write()
            assertEquals(json, "Milk", rig.stored()?.draft?.title)
        }
    }

    @Test fun `what was typed in this run goes before what was stored, and nothing is written before that was read`() = runBlocking {
        val rig = Rig().typed(ComposerDraft(title = "Old"))
        ComposerDrafts.clear()
        val next = rig.again()
        next.repo.drafts.write()
        assertEquals("not read yet: not lost either", "Old", next.stored()?.draft?.title)
        next.type(ComposerDraft(title = "New"))
        next.repo.load()
        assertEquals("New", next.now()?.title)
    }

    @Test fun `it is written once in a while and not for every letter, but an emptied one goes at once`() = runBlocking {
        val rig = Rig()
        rig.repo.load()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val keeper = DraftKeeper(rig.store, scope, pause = 60_000)
        try {
            keeper.load(rig.sessions.current()!!)
            suspend fun until(what: String, ok: suspend () -> Boolean) = repeat(500) { if (ok()) return else delay(10) }.also { error(what) }
            // Typed before the keeper starts: one that starts first finds nothing to write, and then pauses as after any write.
            rig.type(ComposerDraft(title = "M"))
            keeper.start(null)
            until("the first letter is stored") { rig.stored()?.draft?.title == "M" }
            val writes = rig.store.writes
            for (n in 1..50) rig.type(ComposerDraft(title = "M" + "i".repeat(n)))
            delay(100)
            assertEquals("the rest waits", writes, rig.store.writes)
            keeper.write() // the app goes to the background
            assertEquals(51, rig.stored()?.draft?.title?.length)
            rig.type(ComposerDraft())
            until("the emptied one is gone") { rig.stored() == null }
        } finally {
            scope.cancel()
        }
    }

    @Test fun `after the pause the last letters are written too`() = runBlocking {
        val rig = Rig()
        rig.repo.load()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val keeper = DraftKeeper(rig.store, scope, pause = 50)
        try {
            keeper.load(rig.sessions.current()!!)
            keeper.start(null)
            for (n in 1..20) {
                rig.type(ComposerDraft(title = "a".repeat(n)))
                delay(3)
            }
            repeat(500) { if (rig.stored()?.draft?.title?.length != 20) delay(10) }
            assertEquals(20, rig.stored()?.draft?.title?.length)
            assertTrue("not one write per letter: ${rig.store.writes}", rig.store.writes < 12)
        } finally {
            scope.cancel()
        }
    }

    @Test fun `a half-typed subtask is part of it, and only Enter makes it one`() {
        val state = ComposerState(ComposerRules(today = false, defaultList = "Inbox"))
        state.typeSubtask("Buy\npaint")
        assertFalse("nothing else is filled in, and still it is something", state.draft.empty)
        assertEquals("Buy paint", state.draft.subtask)
        assertEquals("the box stands open, or nobody sees it", Editing.SUBTASKS, state.draft.asKept.editing)
        assertTrue(state.addSubtask())
        assertEquals(listOf("Buy paint") to "", state.draft.subtasks to state.draft.subtask)
        assertNull(state.draft.asKept.editing)
        state.typeSubtask("More")
        state.clearSubtasks()
        assertTrue(state.draft.empty)
    }

    private fun Rig.somebody(user: String) {
        server.intercept = { r ->
            if (r.line() == "GET /config.js") {
                server.token = "tick_new"
                json("""export default {"timeZone":"Europe/Amsterdam","userId":"$user","userName":"Sam"};""")
            } else null
        }
    }
}
