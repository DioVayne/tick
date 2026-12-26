package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Everything around the lists through the repository: moving, order, pin and the lists themselves (queued, as the web
 * app queues them), and clearing done tasks, the trash and searching done tasks (online only, as there). Tests that
 * have a counterpart among the JS tests (`test/lists.test.ts`, `test/zoeken-store.test.ts`) name it; the others name the function in `public/store.js` they port.
 */
class ListOpsTest {
    private fun rig(vararg tasks: kotlinx.serialization.json.JsonObject, offline: Boolean = false) = Rig().also { rig ->
        runBlocking {
            rig.server.put(*tasks)
            rig.repo.refresh()
            rig.transport.clear()
            rig.server.offline = offline
        }
    }

    private suspend fun Rig.lists() = repo.lists.first().map { it.name to it.open }
    private suspend fun Rig.ops() = store.read { it.ops() }
    private fun done(id: String, list: String = "Inbox", at: String = "2030-01-06T10:00:00.000Z", vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) =
        task(id, "list" to str(list), "done" to bool(true), "done_at" to str(at), *more)

    // ---------- moving, order, pin ----------

    /** `update(id, { list })` in store.js with the rule in `applyLocal` that open subtasks follow their parent. */
    @Test fun `moving a task takes its open subtasks along, shows at once and waits without a connection`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("k", "parent_id" to str("a"), "list" to str("Home")), task("b", "list" to str("Home")), offline = true)
        assertTrue(rig.repo.moveToList("a", " Work "))
        assertFalse("already there", rig.repo.moveToList("a", "Work"))
        assertEquals(mapOf("a" to "Work", "k" to "Work", "b" to "Home"), rig.open().associate { it.id to it.list })
        assertEquals(listOf("Inbox" to 0, "Home" to 1, "Work" to 2), rig.lists())
        assertEquals(listOf("""{"list":"Work"}"""), rig.ops().map { it.body })
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals("Work", rig.server.tasks.getValue("a")["list"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
        assertEquals(0, rig.state().waiting)
    }

    /** `onEnd` of the drag in public/render.js: half-way between two neighbours, a step past the last, a step before the first. */
    @Test fun `a dropped task gets the position the web app gives it`() {
        assertEquals(15.0, Positions.between(10.0, 20.0)!!, 0.0)
        assertEquals(10.0 + TickRepository.STEP, Positions.between(10.0, null)!!, 0.0)
        assertEquals(20.0 - TickRepository.STEP, Positions.between(null, 20.0)!!, 0.0)
        assertNull("alone in its part: nothing to do", Positions.between(null, null))
    }

    @Test fun `a new position reorders at once and goes to the server as one change`() = runBlocking {
        val rig = rig(task("a", "position" to num(1)), task("b", "position" to num(2)), task("c", "position" to num(3)))
        rig.repo.setPosition("c", Positions.between(1.0, 2.0)!!)
        assertEquals(listOf("a", "c", "b"), rig.open().map { it.id })
        assertEquals(1, rig.transport.writes().count { it == "PATCH /api/tasks/c" })
        assertEquals(1.5, (rig.server.tasks.getValue("c")["position"] as kotlinx.serialization.json.JsonPrimitive).content.toDouble(), 0.0)
        rig.transport.clear()
        rig.repo.setPosition("c", 1.5)
        assertEquals("the same place: nothing is sent", emptyList<String>(), rig.transport.lines())
    }

    /** `update(id, { pinned })`; the server only pins top-level tasks (`err.only_parents_pin`). */
    @Test fun `a pin goes to the top at once, a subtask does not pin`() = runBlocking {
        val rig = rig(task("a", "position" to num(1)), task("b", "position" to num(2)), task("k", "parent_id" to str("a")), offline = true)
        rig.repo.setPinned("b", true)
        rig.repo.setPinned("k", true)
        assertEquals(listOf("b", "k", "a"), rig.open().map { it.id })
        assertEquals(listOf("""{"pinned":true}"""), rig.ops().map { it.body })
        rig.repo.setPinned("b", false)
        assertEquals(listOf("a", "b", "k"), rig.open().map { it.id }.sorted())
    }

    // ---------- lists ----------

    /** `createList` in store.js: an existing spelling wins; a new list is there at once and the server keeps it empty. */
    @Test fun `a new list is there at once, also empty and offline, and an existing spelling wins`() = runBlocking {
        val rig = rig(task("a", "list" to str("Werk")), offline = true)
        assertEquals("Werk", rig.repo.createList(" werk "))
        assertEquals(emptyList<OpType>(), rig.ops().map { it.type })
        assertEquals("Tuin", rig.repo.createList(" Tuin "))
        assertEquals("Inbox", rig.repo.createList("  "))
        assertEquals(listOf("Inbox" to 0, "Tuin" to 0, "Werk" to 1), rig.lists())
        rig.transport.clear() // the attempts without a connection are in there too
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals(listOf("POST /api/lists"), rig.transport.writes())
        assertEquals(setOf("Tuin"), rig.server.lists)
        assertEquals("the server gave it back", listOf("Inbox" to 0, "Tuin" to 0, "Werk" to 1), rig.lists())
    }

    /** `renameList` after the question in listmenu.js; mirrors 'applyListOp hernoemen raakt alleen exact die lijst'. */
    @Test fun `renaming a list moves its tasks, and onto an existing name the two become one under that spelling`() = runBlocking {
        val rig = rig(task("a", "list" to str("Thuis")), task("b", "list" to str("Werk")), done("d", "Thuis"), offline = true)
        assertNull("Inbox keeps its name", rig.repo.renameList("Inbox", "Bak"))
        assertNull("the same name", rig.repo.renameList("Thuis", "Thuis"))
        assertEquals("Huis", rig.repo.renameList("Thuis", " Huis "))
        assertEquals(mapOf("a" to "Huis", "b" to "Werk"), rig.open().associate { it.id to it.list })
        assertEquals("done tasks move too", "Huis", rig.done().single().list)
        assertEquals("only capitals differ: a plain rename", "huis", rig.repo.renameList("Huis", "huis"))
        assertEquals("the spelling that was there wins", "Werk", rig.repo.renameList("huis", "WERK"))
        assertEquals(listOf("Inbox" to 0, "Werk" to 2), rig.lists())
        rig.transport.clear()
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals(List(3) { "POST /api/lists/rename" }, rig.transport.writes())
        assertEquals(listOf("Inbox" to 0, "Werk" to 2), rig.lists())
        assertEquals(0, rig.state().waiting)
    }

    /** `deleteList(name, tasks)` in store.js; mirrors 'applyListOp verwijderen: naar Inbox, of weg inclusief subtaken'. */
    @Test fun `deleting a list sends its tasks to Inbox or to the trash`() = runBlocking {
        val rig = rig(task("a", "list" to str("Thuis")), task("k", "parent_id" to str("a"), "list" to str("Thuis")), task("b", "list" to str("Werk")), offline = true)
        assertFalse(rig.repo.deleteList("Inbox", withTasks = true))
        assertTrue(rig.repo.deleteList("Thuis", withTasks = false))
        assertEquals(mapOf("a" to "Inbox", "k" to "Inbox", "b" to "Werk"), rig.open().associate { it.id to it.list })
        assertEquals(listOf("Inbox" to 2, "Werk" to 1), rig.lists())
        assertTrue(rig.repo.deleteList("Werk", withTasks = true))
        assertEquals(listOf("a", "k"), rig.open().map { it.id }.sorted())
        assertEquals(listOf("Inbox" to 2), rig.lists())
        rig.transport.clear()
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals(listOf("POST /api/lists/delete", "POST /api/lists/delete"), rig.transport.writes())
        assertEquals(listOf("a", "k"), rig.open().map { it.id }.sorted())
        assertTrue("in the server's trash", rig.server.tasks.getValue("b")["deleted_at"] is kotlinx.serialization.json.JsonPrimitive)
    }

    /** The list part of `loadOnce` in store.js: the queue is replayed over what the server gave. */
    @Test fun `a list change the server keeps failing on stays on the screen after a fetch`() = runBlocking {
        val rig = rig(task("a", "list" to str("Thuis")))
        rig.server.intercept = { r -> if (r.method == "POST" && "/api/lists" in r.url) json("{}", 503) else null }
        rig.repo.renameList("Thuis", "Huis")
        rig.repo.createList("Tuin")
        rig.repo.refresh()
        assertEquals(listOf("Inbox" to 0, "Huis" to 1, "Tuin" to 0), rig.lists())
        assertEquals(2, rig.state().waiting)
    }

    // ---------- only with a connection ----------

    /** `clearDone` in store.js: not queued; offline it says so and nothing waits. */
    @Test fun `clearing done tasks needs the server and takes them out of Completed`() = runBlocking {
        val rig = rig(task("a", "list" to str("Thuis")), done("d1", "Thuis"), done("d2", "Thuis"), done("w", "Werk"))
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.clearDone("Thuis", listOf("d1", "d2")))
        assertEquals(0, rig.state().waiting)
        rig.server.offline = false
        assertEquals(Online.Ok(2), rig.repo.clearDone("Thuis", listOf("d1", "d2")))
        assertEquals(listOf("w"), rig.done().map { it.id })
        assertEquals(Online.Ok(0), rig.repo.clearDone("Thuis", listOf("d1", "d2")))
        rig.server.intercept = { refusal(403, "err.forbidden", "Not allowed") }
        assertEquals(Online.Refused("err.forbidden", "Not allowed"), rig.repo.clearDone("Werk", listOf("w")))
    }

    /** `loadTrash`, `restoreTask`, `purgeTask` and `emptyTrash` in store.js. */
    @Test fun `the trash lists what was deleted, restores, deletes for good and empties`() = runBlocking {
        val rig = rig(
            task("a"),
            task("old", "deleted_at" to str("2030-01-01T10:00:00.000Z")),
            task("new", "deleted_at" to str("2030-01-05T10:00:00.000Z")),
            task("kid", "parent_id" to str("new"), "deleted_at" to str("2030-01-05T10:00:00.000Z")),
        )
        assertEquals(TrashState.Status.IDLE, rig.repo.trash.value.status)
        assertEquals("the newest first", listOf("new", "kid", "old"), rig.repo.loadTrash().tasks.map { it.id })
        assertEquals(TrashState.Status.OK, rig.repo.trash.value.status)

        rig.server.offline = true
        assertEquals("what was fetched stays", 3, rig.repo.loadTrash().tasks.size)
        assertEquals(TrashState.Status.OFFLINE, rig.repo.trash.value.status)
        assertEquals(Online.Offline, rig.repo.restoreFromTrash("old"))
        assertEquals(Online.Offline, rig.repo.purgeTask("old"))
        assertEquals(Online.Offline, rig.repo.emptyTrash(rig.repo.trash.value.tasks.map { it.id }))
        assertEquals(0, rig.state().waiting)

        rig.server.offline = false
        assertEquals(Online.Ok(1), rig.repo.restoreFromTrash("new"))
        assertEquals(listOf("old"), rig.repo.trash.value.tasks.map { it.id })
        assertEquals(listOf("a", "kid", "new"), rig.open().map { it.id }.sorted())
        assertEquals(Online.Ok(1), rig.repo.purgeTask("old"))
        assertNull(rig.server.tasks["old"])
        assertEquals(emptyList<Task>(), rig.repo.trash.value.tasks)

        rig.repo.deleteTask("a")
        rig.repo.refresh()
        assertEquals(listOf("a"), rig.repo.loadTrash().tasks.map { it.id })
        assertEquals(Online.Ok(1), rig.repo.emptyTrash(rig.repo.trash.value.tasks.map { it.id }))
        assertEquals(emptyList<Task>(), rig.repo.trash.value.tasks)
        assertNull("gone from the phone too", rig.repo.task("a"))
    }

    @Test fun `a task this phone deleted itself is restored through the queue, also without a connection`() = runBlocking {
        val rig = rig(task("a"))
        rig.repo.deleteTask("a")
        rig.repo.refresh()
        rig.repo.loadTrash()
        rig.server.offline = true
        assertEquals(Online.Ok(), rig.repo.restoreFromTrash("a"))
        assertEquals(listOf("a"), rig.open().map { it.id })
        assertEquals(listOf(OpType.RESTORE), rig.ops().map { it.type })
        assertEquals(emptyList<Task>(), rig.repo.trash.value.tasks)
    }

    /** Mirrors 'één gericht verzoek, met de gekozen lijst; geen hele laadronde' (test/zoeken-store.test.ts). */
    @Test fun `searching done tasks is one request, with the chosen list`() = runBlocking {
        val rig = rig(task("a"), done("d1", "Home", more = arrayOf("title" to str("Pay the rent"))), done("d2", "Work", more = arrayOf("title" to str("Rent a van"))), done("d3", "Home"))
        val all = rig.repo.searchDone("rent") as DoneSearch.Page
        assertEquals(setOf("d1", "d2"), all.tasks.map { it.id }.toSet())
        assertFalse(all.more)
        val home = rig.repo.searchDone("rent a", "Home") as DoneSearch.Page
        assertEquals(emptyList<String>(), home.tasks.map { it.id })
        assertEquals(
            listOf("GET /api/tasks?done=1&limit=50&offset=0&q=rent", "GET /api/tasks?done=1&limit=50&offset=0&q=rent%20a&list=Home"),
            rig.transport.lines(),
        )
    }

    /**
     * Mirrors 'een 503 geeft status error, geen lege "niets gevonden"-uitkomst', 'offline: status offline' and
     * '50 treffers: er is meer; Meer resultaten haalt de volgende pagina met offset'.
     */
    @Test fun `a failed search is not an empty one, and a full page means there is more`() = runBlocking {
        val many = (1..60).map { done("d%02d".format(it), at = "2030-01-06T10:%02d:00.000Z".format(it), more = arrayOf("title" to str("Rent $it"))) }
        val rig = rig(*many.toTypedArray())
        val first = rig.repo.searchDone("rent") as DoneSearch.Page
        assertEquals(50, first.tasks.size)
        assertTrue(first.more)
        assertEquals("d60", first.tasks.first().id)
        val second = rig.repo.searchDone("rent", offset = 50) as DoneSearch.Page
        assertEquals(10, second.tasks.size)
        assertFalse(second.more)
        assertTrue(rig.transport.lines().last().contains("offset=50"))
        rig.server.intercept = { json("{}", 503) }
        assertEquals(DoneSearch.Failed, rig.repo.searchDone("rent"))
        rig.server.offline = true
        assertEquals(DoneSearch.Offline, rig.repo.searchDone("rent"))
    }

    /** Not the web app's: `render` there draws the same task twice, a list on the phone may hold a row once. */
    @Test fun `an answer with a task in it twice gives it once`() = runBlocking {
        val rig = rig()
        val page = (1..50).map { done("d%02d".format(it), more = arrayOf("title" to str("Rent $it"))) }.toMutableList()
        page[1] = page[0]
        rig.server.intercept = { r ->
            when {
                "done=1" in r.url && "q=" in r.url -> json(page.toString())
                "deleted=1" in r.url -> json("[${page[0]},${page[0]},${page[2]}]")
                else -> null
            }
        }
        val found = rig.repo.searchDone("rent") as DoneSearch.Page
        assertEquals(listOf("d01") + (3..50).map { "d%02d".format(it) }, found.tasks.map { it.id })
        assertTrue("the page the server sent was full", found.more)
        assertEquals(listOf("d01", "d03"), rig.repo.loadTrash().tasks.map { it.id })
    }

    @Test fun `logged out, nothing of this does anything`() = runBlocking {
        val rig = Rig(account = null)
        assertNull(rig.repo.createList("Tuin"))
        assertNull(rig.repo.renameList("Thuis", "Huis"))
        assertFalse(rig.repo.deleteList("Thuis", withTasks = false))
        assertFalse(rig.repo.moveToList("a", "Werk"))
        assertEquals(Online.Refused(null, null), rig.repo.clearDone("Thuis", listOf("d1", "d2")))
        assertEquals(DoneSearch.Failed, rig.repo.searchDone("x"))
        assertEquals(emptyList<Task>(), rig.repo.loadTrash().tasks)
    }

    /** A done hit of a search is a row like every other: its tick box opens the task again (`setDone(id, false)` in store.js). */
    @Test fun `a done task the search found opens again, also when the phone did not have it`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        // Done long ago: not among what the phone keeps.
        rig.server.put(task("old", "title" to str("Rent paid"), "done" to bool(true), "done_at" to str("2029-03-01T10:00:00.000Z"), "list" to str("Home")))
        val found = (rig.repo.searchDone("rent") as DoneSearch.Page).tasks.single()
        rig.server.offline = true
        rig.repo.undoDone(found)
        assertEquals("open at once, without the server", listOf("old"), rig.open().map { it.id })
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals(false, rig.server.tasks.getValue("old").flag("done"))
        assertEquals(listOf("old"), rig.open().map { it.id })
        assertEquals(0, rig.state().waiting)
    }
}
