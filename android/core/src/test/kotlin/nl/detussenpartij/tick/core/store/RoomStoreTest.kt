package nl.detussenpartij.tick.core.store

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.store.room.TickDatabase
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The Room database (entities, DAOs, the exported schema) on Robolectric's SQLite.
 *
 * **A new schema version gets a test here**: make the old database with `helper.createDatabase(name, old)`, put a
 * row of every table in, run `helper.runMigrationsAndValidate(name, new, true, *TickDatabase.MIGRATIONS)` and read
 * the rows back through [RoomStore]. `the database of version 1 …` below is the start of that chain.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** Makes databases from the schemas in `android/core/schemas` (the test's assets). */
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TickDatabase::class.java)

    private fun memory() = Room.inMemoryDatabaseBuilder(context, TickDatabase::class.java).build()

    @Test fun `behaves as a LocalStore should`() = runBlocking {
        val db = memory()
        try {
            StoreContract.check(RoomStore { db })
        } finally {
            db.close()
        }
    }

    @Test fun `the columns follow the JSON`() {
        val row = RoomStore.row(task("k", "parent_id" to str("a"), "list" to str("Home"), "pinned" to bool(true), "done" to bool(true),
            "done_at" to str("2030-01-02T10:00:00.000Z"), "remind_at" to str("2030-01-03T10:00:00.000Z"), "deleted_at" to str("2030-01-04T10:00:00.000Z")).asTask())
        assertEquals("a", row.parentId)
        assertEquals("Home", row.list)
        assertTrue(row.pinned && row.done && row.deleted)
        assertEquals(1893578400000, row.doneAt)
        assertEquals(1893664800000, row.remindAt)
    }

    @Test fun `what was written is there after the app was closed`() = runBlocking {
        val first = RoomStore { TickDatabase.open(context, "reopen.db") }
        first.write { tx ->
            tx.putTask(task("a", "duration_min" to num(45), "duration_source" to str("user")).asTask())
            tx.addOp(OutboxOp(type = OpType.DELETE, taskId = "a", at = 5, title = "a"))
            tx.setMeta(Meta.DEVICE, "device-1")
        }
        first.close()
        val second = RoomStore { TickDatabase.open(context, "reopen.db") }
        val a = second.read { it.task("a") }!!
        assertEquals("a", a.id)
        assertEquals("how long it takes", 45 to "user", a.durationMin to a.durationSource)
        val op = second.read { it.ops() }.single()
        assertEquals(OpType.DELETE, op.type)
        assertEquals("device-1", second.read { it.meta(Meta.DEVICE) })
        // After emptying the store the numbers still go up: a number is never used twice in one file.
        second.wipe()
        assertTrue(second.write { it.addOp(OutboxOp(type = OpType.DELETE, taskId = "b", at = 6)) }.seq > op.seq)
        second.close()
    }

    @Test fun `the database of version 1, made from its exported schema, opens with this app`() = runBlocking {
        helper.createDatabase("v1.db", 1).use { db ->
            db.execSQL("INSERT INTO tasks (id, parentId, list, done, deleted, pinned, position, doneAt, remindAt, raw) VALUES ('a', NULL, 'Inbox', 0, 0, 1, 2.5, NULL, NULL, '{\"id\":\"a\",\"title\":\"Kept\",\"pinned\":true,\"position\":2.5}')")
            db.execSQL("INSERT INTO lists (name, ord, raw) VALUES ('Inbox', 0, '{\"name\":\"Inbox\",\"id\":\"L1\"}')")
            db.execSQL("INSERT INTO outbox (type, taskId, body, at, title, task, attempts, firstFailAt, asideStatus, asideKey, asideMessage, asideAt) VALUES ('update', 'a', '{\"title\":\"Kept\"}', 7, 'a', NULL, 2, 6, NULL, NULL, NULL, NULL)")
            db.execSQL("INSERT INTO meta (name, value) VALUES ('device', 'device-1')")
        }
        // Room checks the file against the entities when it opens: a difference without a migration fails here.
        val store = RoomStore { Room.databaseBuilder(context, TickDatabase::class.java, "v1.db").addMigrations(*TickDatabase.MIGRATIONS).build() }
        val a = store.read { it.task("a") }!!
        assertEquals("Kept", a.title)
        assertTrue(a.pinned)
        assertEquals(2.5, a.position, 0.0)
        assertEquals("L1", store.read { it.lists() }.single().id)
        val op = store.read { it.ops() }.single()
        assertEquals(OutboxOp(seq = 1, type = OpType.UPDATE, taskId = "a", body = """{"title":"Kept"}""", at = 7, title = "a", attempts = 2, firstFailAt = 6), op)
        assertEquals("device-1", store.read { it.meta(Meta.DEVICE) })
        assertEquals("one version, so no migrations yet", TickDatabase.VERSION - 1, TickDatabase.MIGRATIONS.size)
        store.close()
    }
}
