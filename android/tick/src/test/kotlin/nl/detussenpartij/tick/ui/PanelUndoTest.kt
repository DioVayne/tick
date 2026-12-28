package nl.detussenpartij.tick.ui

import kotlinx.coroutines.CompletableDeferred
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Undo in the open task of a repeating task: the day it goes back to is there at once, not first the next one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PanelUndoTest {
    /** A database that is busy: what is written waits for [go]. */
    private class BusyStore(private val inner: LocalStore = MemoryStore()) : LocalStore by inner {
        @Volatile var go: CompletableDeferred<Unit>? = null

        override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? {
            go?.await()
            return inner.write(mark, block)
        }
    }

    @Test fun `after undo the panel shows the day it goes back to, also while the database is busy`() {
        val store = BusyStore()
        val tick = SampleTick("en", store = store)
        val stack = BackStack(listOf(Screen.Destination(Dest.TASKS, TaskView.All.arg), Screen.Destination(Dest.TASK, "plants")))
        appStage(tick, content = { Shell(tick.features, stack) }) {
            // The lines of the panel that say when.
            fun days() = all().filter { "Jan" in it }.toSet()
            val before = days()
            tick.tick("plants")
            settle()
            assertNotEquals("it moved on: ${days()}", before, days())
            val go = CompletableDeferred<Unit>().also { store.go = it }
            tick.actions.undo("plants")
            settle()
            assertEquals("the undo is not in the database yet", before, days())
            store.go = null
            go.complete(Unit)
            settle()
            assertEquals(before, days())
        }
    }
}
