package nl.detussenpartij.tick.core.store.room

import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** One reading for everybody ([SharedRead]), and nobody who gets to see what is not true any more. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SharedReadTest {
    private val asked = CopyOnWriteArrayList<String>()
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), TickDatabase::class.java)
        .setQueryCallback({ sql, _ -> asked += sql }, Runnable::run).build()
    private val store = RoomStore { db }

    @After fun close() = db.close()

    private fun asked(what: String) = asked.count { it.startsWith("SELECT") && what in it }
    private fun task(n: Int, title: String = "Task $n") = task("t$n", "title" to str(title), "position" to num(n)).asTask()

    /** Runs [act] while [count] others follow [flow], once all of them have seen what [there] says, and again after it. */
    private fun <T> followed(flow: Flow<T>, count: Int, there: (T) -> Boolean, then: (T) -> Boolean, act: suspend () -> Unit) = runBlocking {
        val seen = List(count) { CompletableDeferred<Unit>() }
        val done = List(count) { CompletableDeferred<Unit>() }
        val jobs = List(count) { i ->
            launch(Dispatchers.Default) {
                flow.collect {
                    if (there(it)) seen[i].complete(Unit)
                    if (then(it)) done[i].complete(Unit)
                }
            }
        }
        withTimeout(20_000) {
            seen.forEach { it.await() }
            act()
            done.forEach { it.await() }
        }
        jobs.forEach { it.cancelAndJoin() }
    }

    @Test fun `ten who follow the open tasks cost one reading, and one more after a change`() {
        runBlocking { store.write { tx -> (1..30).forEach { tx.putTask(task(it)) } } }
        followed(store.openTasks(), 10, there = { it.size == 30 }, then = { it.size == 31 }) {
            assertEquals(1, asked("done = 0"))
            store.write { it.putTask(task(31)) }
        }
        assertEquals(2, asked("done = 0"))
        assertEquals("nobody looks at the completed ones", 0, asked("done = 1"))
    }

    @Test fun `a change of one task parses that task and no other`() = runBlocking {
        store.write { tx -> (1..30).forEach { tx.putTask(task(it)) } }
        val before = store.openTasks().first().associateBy { it.id }
        store.write { it.putTask(task(7, "Another title")) }
        val after = store.openTasks().first()
        assertEquals("Another title", after.single { it.id == "t7" }.title)
        assertEquals((1..30).map { "t$it" }, after.map { it.id })
        for (t in after) if (t.id != "t7") assertSame(before[t.id], t)
    }

    @Test fun `a named value is read when it was written, not when another one was`() = runBlocking {
        store.write { it.setMeta(Meta.ZONE, "Europe/Amsterdam") }
        val zone = store.meta(Meta.ZONE)
        assertEquals("Europe/Amsterdam", zone.first())
        val reads = asked("FROM meta")
        repeat(5) { n -> store.write { it.setMeta(Meta.LAST_SYNC, "$n") } }
        assertEquals("Europe/Amsterdam", zone.first())
        assertEquals(reads, asked("FROM meta"))
        store.write { it.setMeta(Meta.ZONE, "Asia/Tokyo") }
        assertEquals("Asia/Tokyo", zone.first())
    }

    @Test fun `who writes and then looks sees what was written, however many follow`() {
        followed(store.openTasks(), 4, there = { true }, then = { it.size == 200 }) {
            for (n in 1..200) {
                store.write { it.putTask(task(n)) }
                assertEquals(n, store.openTasks().first().size)
            }
        }
    }

    @Test fun `after the account is gone nobody who comes gets its tasks`() {
        followed(store.openTasks(), 3, there = { true }, then = { it.isEmpty() }) {
            repeat(50) { n ->
                store.write { tx ->
                    tx.putTask(task(n))
                    tx.putTask(task("d$n", "done" to bool(true)).asTask())
                    tx.setMeta("answer", "$n")
                }
                assertEquals(1, store.openTasks().first().size)
                store.wipe(owner = "somebody else")
                assertEquals(emptyList<Task>(), store.openTasks().first())
                assertEquals(emptyList<Task>(), store.doneTasks().first())
                assertEquals(null, store.meta("answer").first())
                assertEquals("somebody else", store.meta(Meta.OWNER).first())
            }
        }
    }

    @Test fun `who begins to follow a value while the account goes hears that it is gone`() {
        val app = RuntimeEnvironment.getApplication()
        var meanwhile: () -> Unit = {}
        // In a file, as on the phone: there a reading goes on next to a transaction, and gives what was there before it.
        // It comes at the very end of the transaction: all is done, and nobody else can see it yet.
        val file = Room.databaseBuilder(app, TickDatabase::class.java, "wipe.db").setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .setQueryCallback({ sql, _ -> if (sql == "TRANSACTION SUCCESSFUL") meanwhile.also { meanwhile = {} }() }, Runnable::run).build()
        val phone = RoomStore { file }
        try {
            runBlocking {
                // Written by another store, so this one does not know the value yet.
                RoomStore { file }.write { it.setMeta("late", "of Sam") }
                val before = CompletableDeferred<String?>()
                val after = CompletableDeferred<Unit>()
                val follower = launch(Dispatchers.Default, CoroutineStart.LAZY) {
                    phone.meta("late").collect { if (!before.complete(it) && it == null) after.complete(Unit) }
                }
                meanwhile = {
                    follower.start()
                    runBlocking { withTimeout(20_000) { before.await() } }
                }
                phone.wipe(owner = "Alex")
                assertEquals("read before the account was gone", "of Sam", before.await())
                withTimeout(20_000) { after.await() }
                follower.cancelAndJoin()
            }
        } finally {
            file.close()
            app.deleteDatabase("wipe.db")
        }
    }

    // ---------- the reading itself ----------

    @Test fun `what was being read while it changed is not given to who comes after the change`() = runBlocking {
        val began = CountDownLatch(1)
        val go = CountDownLatch(1)
        val value = AtomicInteger(1)
        val reads = AtomicInteger()
        val shared = SharedRead<Int>(Dispatchers.IO) {
            val found = value.get()
            if (reads.incrementAndGet() == 1) {
                began.countDown()
                go.await()
            }
            found
        }
        val early = async(Dispatchers.Default) { shared.flow.first() }
        began.await()
        value.set(2)
        shared.changed()
        val late = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { shared.flow.first() }
        go.countDown()
        assertEquals(2, late.await())
        assertTrue(early.await() in 1..2)
    }

    @Test fun `a reading that fails is for who looked, and the next one tries again`() = runBlocking {
        var broken = true
        val shared = SharedRead<Int>(Dispatchers.IO) { if (broken) error("the database does not open") else 5 }
        assertEquals("the database does not open", runCatching { shared.flow.first() }.exceptionOrNull()?.message)
        broken = false
        assertEquals(5, shared.flow.first())
    }

    @Test fun `what was found leaves the memory with the account`() = runBlocking {
        val given = ArrayList<String?>()
        val shared = SharedRead<String>(Dispatchers.IO) { before -> given += before; "tasks" }
        shared.flow.first()
        shared.changed()
        shared.flow.first()
        shared.changed()
        shared.forget()
        shared.flow.first()
        assertEquals(listOf(null, "tasks", null), given)
    }
}
