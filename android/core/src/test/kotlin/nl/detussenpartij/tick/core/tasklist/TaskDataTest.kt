package nl.detussenpartij.tick.core.tasklist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the task screens collect: the repository's flows turned into rows. */
class TaskDataTest {
    private fun rig() = Rig().also { rig ->
        runBlocking {
            rig.store.write { tx ->
                tx.putTask(task("a", "position" to num(1), "remind_at" to str("2030-01-07T08:00:00.000Z")).asTask())
                tx.putTask(task("k", "parent_id" to str("a")).asTask())
                tx.putTask(task("b", "position" to num(2), "list" to str("Home")).asTask())
                tx.putTask(task("d", "done" to kotlinx.serialization.json.JsonPrimitive(true), "done_at" to str("2030-01-06T08:00:00.000Z")).asTask())
            }
            rig.server.offline = true
        }
    }

    private fun data(rig: Rig, ticks: MutableStateFlow<Map<String, Tick>> = MutableStateFlow(emptyMap())) =
        TaskData(rig.repo, ticks, clock = { rig.now }, language = "en", work = Dispatchers.Unconfined)

    @Test fun `every screen gets what the phone has at once, also offline and before any sync`() = runBlocking {
        val rig = rig()
        val data = data(rig)
        withTimeout(5_000) {
            assertEquals(listOf("a", "k", "b"), data.list(TaskView.All).first().rows.map { it.id })
            assertEquals(listOf("b"), data.list(TaskView.OneList("Home")).first().rows.map { it.id })
            assertEquals(listOf("a", "k"), data.today().first().today.map { it.id })
            assertEquals(listOf("d"), data.done().first().map { it.id })
            assertEquals(Counts(due = 1, late = 0, open = 3), data.counts().first())
        }
    }

    @Test fun `the open subtasks of a task are those the screen showed last`() = runBlocking {
        val rig = rig()
        val data = data(rig)
        assertTrue("nothing collected yet", data.openKids("a").isEmpty())
        withTimeout(5_000) { data.list(TaskView.All).first() }
        assertEquals(listOf("k"), data.openKids("a").map { it.id })
    }

    @Test fun `a tick changes the rows without waiting for the database`() = runBlocking {
        val rig = rig()
        val ticks = MutableStateFlow<Map<String, Tick>>(emptyMap())
        val data = data(rig, ticks)
        val b = rig.open().first { it.id == "b" }
        ticks.value = mapOf("b" to Tick(b, emptyList(), rig.now, TickKind.Plain))
        val model = withTimeout(5_000) { data.list(TaskView.All).first() }
        assertEquals(listOf("a", "k"), model.rows.map { it.id })
        assertEquals(listOf("b"), model.tray.map { it.id })
    }
}
