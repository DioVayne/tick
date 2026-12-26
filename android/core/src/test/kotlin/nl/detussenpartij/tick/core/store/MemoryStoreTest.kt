package nl.detussenpartij.tick.core.store

import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Test

/** The same checks as `RoomStoreTest` runs on the real database: both stores must behave alike. */
class MemoryStoreTest {
    @Test fun `behaves as a LocalStore should`() = runBlocking { StoreContract.check(MemoryStore()) }

    @Test fun `a write that changed nothing is not a write`() = runBlocking {
        val store = MemoryStore()
        store.write { it.putTask(task("a").asTask()) }
        val writes = store.writes
        store.write { it.putTask(task("a").asTask()) }
        store.write { it.setMeta("x", null) }
        org.junit.Assert.assertEquals(writes, store.writes)
    }
}
