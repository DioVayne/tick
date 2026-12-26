package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.CopyOnWriteArraySet

/** The lists with their numbers: counting goes through all tasks, so once for everybody and never where the screen is drawn. */
class MergedListsTest {
    /** Tasks that remember on which threads they were gone through. */
    private class Watched(private val tasks: List<Task>) : AbstractList<Task>() {
        val on = CopyOnWriteArraySet<Thread>()
        var times = 0
        override val size get() = tasks.size
        override fun get(index: Int) = tasks[index]
        override fun iterator(): Iterator<Task> = tasks.iterator().also { on += Thread.currentThread(); times++ }
    }

    private val open = Watched(listOf(task("a", "list" to str("Home")).asTask(), task("b", "list" to str("Home")).asTask(), task("c").asTask()))

    @Test fun `counted once for the same tasks, and again for others`() {
        val lists = MergedLists(Sessions(MemoryAccountStore()))
        val done = emptyList<Task>()
        val first = lists.of(emptyList(), open, done)
        assertEquals(listOf("Inbox" to 1, "Home" to 2), first.map { it.name to it.open })
        val times = open.times
        repeat(5) { assertSame(first, lists.of(emptyList(), open, done)) }
        assertEquals(times, open.times)
        assertEquals(listOf("Inbox" to 1), lists.of(emptyList(), listOf(task("c").asTask()), done).map { it.name to it.open })
    }

    @Test fun `not counted on the thread that asks`() = runBlocking {
        val rig = Rig(io = Dispatchers.IO, wrap = { inner ->
            object : LocalStore by inner {
                override fun openTasks(): Flow<List<Task>> = MutableStateFlow(open)
            }
        })
        assertEquals(listOf("Inbox", "Home"), rig.repo.lists.first().map { it.name })
        assertEquals(false, Thread.currentThread() in open.on)
    }
}
