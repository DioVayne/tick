package nl.detussenpartij.tick.core.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.store.MapTable
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * List names and what a change to a list does on the phone: the ports of `public/lists.js` and of the list part of
 * `applyLocal` in `public/store.js`. Each test names the test in `test/lists.test.ts` it mirrors.
 */
class ListRulesTest {
    private val t0 = Instant.parse("2030-01-07T09:00:00Z").toEpochMilli()
    private val rules = LocalRules(clock = { t0 })
    private val table = MapTable()

    private fun put(vararg tasks: JsonObject) = tasks.forEach { table.putTask(it.asTask()) }
    private fun op(type: OpType, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        OutboxOp(type = type, taskId = "", body = buildJsonObject(body).toString(), at = t0)
    private fun rename(from: String, to: String) = op(OpType.LIST_RENAME) { put("from", from); put("to", to) }
    private fun delete(name: String, tasks: String) = op(OpType.LIST_DELETE) { put("name", name); put("tasks", tasks) }
    private fun lists() = table.allTasks().associate { it.id to it.list }

    /** Mirrors 'sameName negeert hoofdletters en spaties eromheen'. */
    @Test fun `the same name, capitals and spaces around it aside`() {
        assertTrue(ListRules.same("Werk", " werk "))
        assertTrue(ListRules.same("INBOX", "Inbox"))
        assertFalse(ListRules.same("Werk", "Werken"))
        assertFalse("an accent is another name", ListRules.same("Cafe", "Café"))
        assertEquals("Werk", ListRules.find(listOf("Inbox", "Werk"), "WERK "))
        assertNull(ListRules.find(listOf("Inbox", "Werk"), "Thuis"))
        assertEquals("Inbox", ListRules.norm("   "))
        assertEquals("Thuis", ListRules.norm(" Thuis "))
    }

    /** Mirrors 'applyListOp hernoemen raakt alleen exact die lijst'. */
    @Test fun `renaming touches only exactly that list`() {
        put(task("1", "list" to str("Wekr")), task("2", "list" to str("wekr")))
        rules.apply(table, rename("Wekr", "Werk"), HashMap())
        assertEquals(mapOf("1" to "Werk", "2" to "wekr"), lists())
    }

    /** Mirrors 'applyListOp verwijderen: naar Inbox, of weg inclusief subtaken'. */
    @Test fun `deleting a list, its tasks to Inbox or to the trash with their subtasks`() {
        val tasks = arrayOf(task("1", "list" to str("Thuis")), task("2", "list" to str("Thuis"), "parent_id" to str("1")), task("3", "list" to str("Werk")))
        put(*tasks)
        rules.apply(table, delete("Thuis", ListRules.TO_INBOX), HashMap())
        assertEquals(mapOf("1" to "Inbox", "2" to "Inbox", "3" to "Werk"), lists())

        table.tasks.clear()
        put(*tasks, task("4", "list" to str("Thuis"), "done" to bool(true)))
        rules.apply(table, delete("Thuis", ListRules.WITH_TASKS), HashMap())
        // Where store.js drops them, the phone keeps them with the moment they went (like any deleted task).
        assertEquals(listOf("3"), table.allTasks().filter { !it.deleted }.map { it.id })
        assertEquals(setOf(Instant.ofEpochMilli(t0)), table.allTasks().filter { it.deleted }.map { it.deletedAt }.toSet())
    }

    /** Mirrors 'een create in de oude lijst vóór de hernoeming eindigt in de nieuwe lijst': the outbox is replayed in order. */
    @Test fun `a task made in the old list before the rename ends in the new list`() {
        val made = task("1", "list" to str("Wekr"))
        rules.apply(table, OutboxOp(type = OpType.CREATE, taskId = "1", body = made.toString(), at = t0, task = made.toString()), HashMap())
        rules.apply(table, rename("Wekr", "Werk"), HashMap())
        assertEquals("Werk", table.task("1")!!.list)
    }

    /** `applyLocal` in store.js, 'list-create' and the lines after `applyListOp`: what the list of lists itself becomes. */
    @Test fun `the lists follow a change, a rename keeps the id unless it merges`() {
        val server = listOf(TaskList("Inbox", "L0"), TaskList("Thuis", "L1"), TaskList("Werk", "L2"))
        val made = ListRules.apply(server, op(OpType.LIST_CREATE) { put("name", "Tuin") })
        assertEquals(listOf("Inbox", "Thuis", "Werk", "Tuin"), made.map { it.name })
        assertNull("made on this phone: no id yet", made.last().id)
        assertEquals("knowing it twice changes nothing", made, ListRules.apply(made, op(OpType.LIST_CREATE) { put("name", "Tuin") }))

        val renamed = ListRules.apply(server, rename("Thuis", "Huis"))
        assertEquals(listOf("Inbox" to "L0", "Huis" to "L1", "Werk" to "L2"), renamed.map { it.name to it.id })
        val merged = ListRules.apply(server, rename("Thuis", "Werk"))
        assertEquals(listOf("Inbox" to "L0", "Werk" to "L2"), merged.map { it.name to it.id })
        assertEquals(listOf("Inbox", "Werk"), ListRules.apply(server, delete("Thuis", ListRules.TO_INBOX)).map { it.name })
        // A change to a task is none of the lists' business.
        assertEquals(server, ListRules.apply(server, OutboxOp(type = OpType.UPDATE, taskId = "1", at = t0)))
    }
}
