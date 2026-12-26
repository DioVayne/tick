package nl.detussenpartij.tick.core.tasklist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a swipe, a drag and the menu of a row do, with Undo: public/swipe.js (`deleteWithUndo`, `swipeMove`,
 * `confirmShared`) on top of the repository.
 */
class ListActionsTest {
    private fun rig(vararg tasks: JsonObject, offline: Boolean = false) = Rig().also { rig ->
        runBlocking {
            rig.server.put(*tasks)
            rig.repo.refresh()
            rig.server.offline = offline
        }
    }

    private fun actions(rig: Rig) = ListActions(rig.repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { rig.now }, autoExpire = false)
    private suspend fun Rig.counts() = repo.lists.first().associate { it.name to it.open }

    /** `deleteWithUndo` in swipe.js: gone at once, "Deleted." with Undo for five seconds. */
    @Test fun `a deleted task is gone at once with its subtasks, and Undo brings them back, also without a connection`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("k", "parent_id" to str("a"), "list" to str("Home")), task("b"), offline = true)
        val actions = actions(rig)
        val a = rig.open().first { it.id == "a" }
        actions.delete(a)
        assertEquals(listOf("b"), rig.open().map { it.id })
        assertEquals("the counts follow without the server", mapOf("Inbox" to 1, "Home" to 0), rig.counts())
        val notice = actions.notices.value.single()
        assertEquals(Notice.Kind.DELETED, notice.kind)
        assertEquals("a", notice.title)
        actions.undo(notice.id)
        assertEquals(listOf("a", "b", "k"), rig.open().map { it.id }.sorted())
        assertEquals(emptyList<Notice>(), actions.notices.value)
        assertEquals(listOf(OpType.DELETE, OpType.RESTORE), rig.store.read { it.ops() }.map { it.type })
        rig.server.offline = false
        rig.repo.refresh()
        assertEquals("the server has it back too", listOf("a", "b", "k"), rig.open().map { it.id }.sorted())
        assertEquals(0, rig.state().waiting)
    }

    /** The toast of swipe.js runs out after `UNDO_MS`. */
    @Test fun `Undo is offered for five seconds`() = runBlocking {
        val rig = rig(task("a"), task("b"))
        val actions = actions(rig)
        actions.delete(rig.open().first { it.id == "a" })
        rig.now += Ticks.UNDO_MS - 1
        actions.expire()
        assertEquals(1, actions.notices.value.size)
        rig.now += 2
        actions.expire()
        val gone = actions.notices.value
        assertEquals(emptyList<Notice>(), gone)
        assertNull("too late: nothing happens", actions.undo(1))
        assertEquals(listOf("b"), rig.open().map { it.id })
    }

    @Test fun `who asked the phone for more time to act has that long for a swipe and Delete too`() = runBlocking {
        val rig = rig(task("a"), task("b", "list" to str("Home")))
        val actions = ListActions(rig.repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { rig.now }, autoExpire = false, undoMs = { 30_000 })
        actions.delete(rig.open().first { it.id == "a" })
        actions.move(rig.open().first { it.id == "b" }, "Inbox")
        rig.now += 29_000
        actions.expire()
        assertEquals(2, actions.notices.value.size)
        actions.notices.value.forEach { actions.undo(it.id) }
        assertEquals(mapOf("a" to "Inbox", "b" to "Home"), rig.open().associate { it.id to it.list })
        actions.delete(rig.open().first { it.id == "a" })
        rig.now += 30_000
        actions.expire()
        assertEquals(emptyList<Notice>(), actions.notices.value)
    }

    /** `swipeMove` in swipe.js: "Moved to {list}." with Undo, which moves it back. */
    @Test fun `a task moves to the picked list, and Undo moves it back`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("k", "parent_id" to str("a"), "list" to str("Home")), offline = true)
        val actions = actions(rig)
        val a = rig.open().first { it.id == "a" }
        assertNull("the list it is in: nothing", actions.move(a, "Home"))
        actions.move(a, "Work")
        assertEquals(mapOf("Inbox" to 0, "Home" to 0, "Work" to 2), rig.counts())
        val notice = actions.notices.value.single()
        assertEquals(Notice.Kind.MOVED to "Work", notice.kind to notice.list)
        actions.undo(notice.id)
        assertEquals(setOf("Home"), rig.open().map { it.list }.toSet())
    }

    @Test fun `a second change to the same task replaces its line, and at most three lines stand`() = runBlocking {
        val rig = rig(task("a"), task("b"), task("c"), task("d"))
        val actions = actions(rig)
        val a = rig.open().first { it.id == "a" }
        actions.move(a, "Work")
        actions.delete(a)
        assertEquals(listOf(Notice.Kind.DELETED), actions.notices.value.map { it.kind })
        for (id in listOf("b", "c", "d")) actions.delete(rig.repo.task(id)!!)
        assertEquals(listOf("b", "c", "d"), actions.notices.value.map { it.taskId })
    }

    @Test fun `a pin and a new place go through to the data`() = runBlocking {
        val rig = rig(task("a", "position" to num(10)), task("b", "position" to num(20)), task("c", "position" to num(30)))
        val actions = actions(rig)
        actions.pin("c", true)
        assertEquals(listOf("c", "a", "b"), rig.open().map { it.id })
        actions.pin("c", false)
        actions.place("c", 10.0, 20.0)
        assertEquals(listOf("a", "c", "b"), rig.open().map { it.id })
        assertEquals(15.0, rig.repo.task("c")!!.position, 0.0)
        assertNull("no neighbour: nothing to do", actions.place("c", null, null))
    }

    /** `confirmShared` in swipe.js. */
    @Test fun `deleting asks first when the task is shared with someone who accepted`() {
        fun share(mine: Boolean, vararg status: String) = "share" to buildJsonObject {
            put("mine", mine)
            put("members", JsonArray(status.map { s -> buildJsonObject { put("id", "u2"); put("status", s) } }))
        }
        assertFalse(ListActions.sharedWithOthers(task("a").asTask()))
        assertFalse("shared, but nobody accepted yet", ListActions.sharedWithOthers(task("a", share(true, "pending")).asTask()))
        assertTrue(ListActions.sharedWithOthers(task("a", share(true, "pending", "accepted")).asTask()))
        assertTrue("someone else's task", ListActions.sharedWithOthers(task("a", share(false)).asTask()))
        val parent = task("p", share(true, "accepted")).asTask()
        assertTrue("a subtask goes by its parent", ListActions.sharedWithOthers(task("k", "parent_id" to str("p")).asTask(), parent))
        assertFalse(ListActions.sharedWithOthers(task("k", "parent_id" to str("p")).asTask(), null))
    }
}
