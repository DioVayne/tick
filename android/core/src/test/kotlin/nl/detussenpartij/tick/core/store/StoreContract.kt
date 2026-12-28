package nl.detussenpartij.tick.core.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.util.concurrent.CopyOnWriteArrayList

/** What a flow gave so far, for checking that it gives a new value when something changed and none when nothing did. */
class Seen<T>(flow: Flow<T>, scope: CoroutineScope) {
    val values = CopyOnWriteArrayList<T>()

    init {
        scope.launch { flow.collect { values += it } }
    }

    /** Waits until the flow gave [count] values, then a little longer, and checks it gave no more than that. */
    suspend fun exactly(count: Int): List<T> {
        withTimeout(10_000) { while (values.size < count) delay(10) }
        delay(QUIET_MS)
        assertEquals("values given by the flow: $values", count, values.size)
        return values.toList()
    }

    /** Waits until the newest value passes [check] (the values in between do not matter). */
    suspend fun eventually(check: (T) -> Boolean): T {
        withTimeout(10_000) { while (values.lastOrNull()?.let(check) != true) delay(10) }
        return values.last()
    }

    companion object {
        /** Long enough for the database to tell its flows about a write. */
        const val QUIET_MS = 300L
    }
}

/**
 * What every [LocalStore] must do: run by `MemoryStoreTest` on the store in memory and by `RoomStoreTest` on the Room
 * database, so the unit tests of the sync engine (which use the memory store) say something about the real one.
 */
object StoreContract {
    suspend fun check(store: LocalStore) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val open = Seen(store.openTasks(), scope)
            val done = Seen(store.doneTasks(), scope)
            val lists = Seen(store.lists(), scope)
            val outbox = Seen(store.outbox(), scope)
            val zone = Seen(store.meta(Meta.ZONE), scope)

            // An empty store answers at once.
            assertEquals(listOf(emptyList<Task>()), open.exactly(1))
            assertEquals(listOf<String?>(null), zone.exactly(1))

            // Tasks: the open ones in the list's order (pinned first, then position), done ones newest first, the trash in neither.
            val a = task("a", "position" to num(2)).asTask()
            val b = task("b", "position" to num(5), "pinned" to bool(true)).asTask()
            val kid = task("k", "position" to num(1), "parent_id" to str("a")).asTask()
            val old = task("d1", "done" to bool(true), "done_at" to str("2030-01-01T10:00:00.000Z")).asTask()
            val new = task("d2", "done" to bool(true), "done_at" to str("2030-01-02T10:00:00.000Z")).asTask()
            val gone = task("x", "deleted_at" to str("2030-01-03T10:00:00.000Z")).asTask()
            store.write { tx -> listOf(a, b, kid, old, new, gone).forEach(tx::putTask) }
            assertEquals(listOf(b, kid, a), open.exactly(2).last())
            assertEquals(listOf(new, old), done.exactly(2).last())
            assertEquals(a, store.read { it.task("a") })
            assertEquals(gone, store.read { it.task("x") })
            assertNull(store.read { it.task("nope") })
            assertEquals(listOf(kid), store.read { it.kids("a") })
            assertEquals(6, store.read { it.allTasks() }.size)

            // Nothing really changed for a flow: no new value. (Room looks again after every write to the table.)
            store.write { it.putTask(a) }
            store.write { it.putTask(old.edit { put("description", str("a note")) }) }
            store.write { it.setMeta(Meta.LAST_SYNC, "1") }
            open.exactly(2)
            assertEquals("a note", done.exactly(3).last().last().description)

            // The whole JSON comes back as it went in.
            val rich = task("a", "position" to num(2), "from_the_future" to str("kept"), "title" to str("Renamed")).asTask()
            store.write { it.putTask(rich) }
            assertEquals(rich.raw, store.read { it.task("a") }!!.raw)
            assertEquals("Renamed", open.exactly(3).last().last().title)

            // A write that fails changes nothing at all.
            try {
                store.write<Unit> { tx ->
                    tx.putTask(task("half").asTask())
                    tx.removeTask("a")
                    tx.setMeta(Meta.ZONE, "Europe/Amsterdam")
                    error("halfway")
                }
            } catch (_: IllegalStateException) {
            }
            assertNull(store.read { it.task("half") })
            assertEquals(rich, store.read { it.task("a") })
            assertNull(store.read { it.meta(Meta.ZONE) })

            store.write { it.removeTask("a") }
            assertEquals(listOf(b, kid), open.exactly(4).last())

            // The outbox: in order, numbers never used twice, a change that is gone is not written back.
            assertEquals(listOf(emptyList<OutboxOp>()), outbox.exactly(1))
            val first = store.write { it.addOp(OutboxOp(type = OpType.CREATE, taskId = "n", body = """{"id":"n","title":"New","parent_id":"p"}""", at = 10, title = "New", task = """{"id":"n"}""")) }
            val second = store.write { it.addOp(OutboxOp(type = OpType.UPDATE, taskId = "b", body = """{"title":"B"}""", at = 11, title = "b")) }
            assertTrue(first.seq > 0 && second.seq > first.seq)
            assertEquals(listOf(first, second), store.read { it.ops() })
            assertEquals("p", first.parentId)
            assertEquals("New", store.read { it.ops() }.first().title)
            val failed = second.copy(attempts = 3, firstFailAt = 99, aside = Aside(400, "err.too_long", "Too long", 100))
            assertTrue(store.write { it.updateOp(failed) })
            assertEquals(failed, store.read { it.ops() }.last())
            assertFalse(failed.waiting)
            // With what goes into the app's own sentence, and a sentence of the server that only looks like an answer.
            for (aside in listOf(
                Aside(400, "err.too_long", "Too long", 100, mapOf("field" to "title", "max" to "500")),
                Aside(400, "err.too_long", null, 100, mapOf("max" to "500")),
                Aside(502, null, "{\"error\":\"x\"}", 100),
                Aside(502, null, "{x", 100),
            )) {
                store.write { it.updateOp(failed.copy(aside = aside)) }
                assertEquals(aside, store.read { it.ops() }.last().aside)
            }
            store.write { it.removeOp(second.seq) }
            assertFalse("gone means gone", store.write { it.updateOp(failed) })
            val third = store.write { it.addOp(OutboxOp(type = OpType.DELETE, taskId = "b", at = 12)) }
            assertTrue("a number is never handed out twice", third.seq > second.seq)
            store.write { it.addOp(OutboxOp(type = OpType.RESTORE, taskId = "b", at = 13)) }
            outbox.eventually { ops -> ops.map { it.type } == listOf(OpType.CREATE, OpType.DELETE, OpType.RESTORE) }

            // Lists keep the server's order and its JSON.
            val home = TaskList("Home", "L2", 3, raw = """{"name":"Home","id":"L2","open":3}""")
            val inbox = TaskList("Inbox", "L1", 1, raw = """{"name":"Inbox","id":"L1","open":1}""")
            store.write { it.replaceLists(listOf(home, inbox)) }
            assertEquals(listOf(home, inbox), lists.exactly(2).last())
            // Only the id the server knows it by is another one: that is a change too.
            val other = home.copy(id = "L9", raw = """{"name":"Home","id":"L9","open":3}""")
            store.write { it.replaceLists(listOf(other, inbox)) }
            assertEquals(listOf(other, inbox), lists.exactly(3).last())
            store.write { it.replaceLists(listOf(inbox)) }
            assertEquals(listOf(inbox), store.read { it.lists() })

            // Named values.
            store.write { it.setMeta(Meta.ZONE, "Europe/Amsterdam") }
            store.write { it.setMeta(Meta.ZONE, "Europe/Amsterdam") }
            assertEquals(listOf(null, "Europe/Amsterdam"), zone.exactly(2))
            store.write { it.setMeta(Meta.ZONE, null) }
            assertNull(store.read { it.meta(Meta.ZONE) })
            assertEquals("1", store.read { it.meta(Meta.LAST_SYNC) })

            // More was not sent than somebody agreed to lose: nothing goes at all.
            assertFalse(store.wipe(atMost = 2))
            assertEquals(3, store.read { it.ops() }.size)
            assertEquals("1", store.read { it.meta(Meta.LAST_SYNC) })
            assertTrue(store.read { it.allTasks() }.isNotEmpty())

            // The server ended the login: only what was not sent stays, with whose it is.
            store.write { tx ->
                tx.setMeta(Meta.OWNER, "https://tick.test|u1")
                tx.setMeta(Meta.DEVICE, "device-1")
                tx.setMeta(Meta.FIRST_SYNC, "1")
                tx.setMeta(Meta.DRAFT, "half a task")
            }
            store.wipeButUnsent()
            assertEquals(emptyList<Task>(), store.read { it.allTasks() })
            assertEquals(emptyList<TaskList>(), store.read { it.lists() })
            assertNull(store.read { it.meta(Meta.LAST_SYNC) })
            assertNull("reminders start anew", store.read { it.meta(Meta.FIRST_SYNC) })
            assertEquals(listOf("https://tick.test|u1", "device-1", "half a task"), store.read { listOf(it.meta(Meta.OWNER), it.meta(Meta.DEVICE), it.meta(Meta.DRAFT)) })
            val kept = store.read { it.ops() }
            assertEquals(listOf(OpType.CREATE, OpType.DELETE, OpType.RESTORE), kept.map { it.type })
            assertTrue("the numbers go on", store.write { it.addOp(OutboxOp(type = OpType.DELETE, taskId = "b", at = 14)) }.seq > kept.last().seq)

            // Logged out: everything goes.
            assertTrue(store.wipe(atMost = 4))
            assertEquals(emptyList<Task>(), store.read { it.allTasks() })
            assertEquals(emptyList<OutboxOp>(), store.read { it.ops() })
            assertEquals(emptyList<TaskList>(), store.read { it.lists() })
            assertNull(store.read { it.meta(Meta.LAST_SYNC) })
            assertNull("also what was being typed", store.read { it.meta(Meta.DRAFT) })
            assertEquals(emptyList<Task>(), open.exactly(5).last())
        } finally {
            scope.cancel()
        }
    }
}
