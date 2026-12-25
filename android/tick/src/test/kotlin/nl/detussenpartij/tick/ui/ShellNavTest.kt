package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.sync.AsideChange
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.logic.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the bottom bar and the drawer lead, and what the mark in the top bar says. */
class ShellNavTest {
    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private val settings = Screen.Destination(Dest.SETTINGS)
    private val done = tasks(TaskView.Done)

    @Test fun `the first slot of the bar points at the other task screen`() {
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = null), ShellNav.slot(listOf(today)))
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = null), ShellNav.slot(listOf(tasks())))
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = null), ShellNav.slot(listOf(tasks(TaskView.OneList("Home")))))
        // A list opened from a pill on Today: you are looking at a list now.
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = null), ShellNav.slot(listOf(today, tasks(TaskView.OneList("Home")))))
    }

    @Test fun `with a page in front the slot goes back to the task screen underneath`() {
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = today), ShellNav.slot(listOf(today, settings)))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = tasks()), ShellNav.slot(listOf(tasks(), settings)))
        val home = tasks(TaskView.OneList("Home"))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = home), ShellNav.slot(listOf(today, home, settings)))
        // Completed came from the drawer and is the only screen: no task screen to go back to, so on to the tasks.
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = null), ShellNav.slot(listOf(done)))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = null), ShellNav.slot(listOf(done, settings)))
    }

    @Test fun `Today and the lists are task screens, Completed and Settings are pages behind More`() {
        assertTrue(ShellNav.isTaskScreen(today))
        assertTrue(ShellNav.isTaskScreen(tasks()))
        assertTrue(ShellNav.isTaskScreen(Screen.Destination(Dest.TASKS)))
        assertFalse(ShellNav.isTaskScreen(done))
        assertFalse(ShellNav.isTaskScreen(settings))
        assertEquals(listOf(false, false, true, true), listOf(today, tasks(), done, settings).map(ShellNav::moreSelected))
    }

    @Test fun `plus adds to the screen you are on, or the one under the page in front`() {
        assertEquals(TaskView.Today, ShellNav.addView(listOf(today)))
        assertEquals(TaskView.OneList("Home"), ShellNav.addView(listOf(today, tasks(TaskView.OneList("Home")))))
        assertEquals(TaskView.Today, ShellNav.addView(listOf(today, settings)))
        assertEquals(TaskView.All, ShellNav.addView(listOf(tasks())))
        assertEquals(TaskView.All, ShellNav.addView(listOf(done)))
    }

    @Test fun `a view and its screen are each other's reverse`() {
        for (view in listOf(TaskView.Today, TaskView.All, TaskView.Done, TaskView.Inbox, TaskView.OneList("Home"))) {
            assertEquals(view, ShellNav.view(ShellNav.screen(view)))
        }
        assertEquals(today, ShellNav.screen(TaskView.Today))
        assertNull(ShellNav.view(settings))
    }

    @Test fun `the sync mark is quiet until there is something to say`() {
        val aside = AsideChange(seq = 1, type = OpType.UPDATE, taskId = "a", title = "Call Sam", status = 403, errorKey = "err.forbidden", message = null, at = 0)
        fun mark(s: SyncState, slowSync: Boolean = false, slowSave: Boolean = false) = ShellNav.syncMark(s, slowSync, slowSave)
        assertEquals(SyncMark.None, mark(SyncState()))
        assertEquals("a quick round shows nothing", SyncMark.None, mark(SyncState(syncing = true)))
        assertEquals(SyncMark.Syncing, mark(SyncState(syncing = true), slowSync = true))
        assertEquals("a change that is sent at once shows nothing", SyncMark.None, mark(SyncState(waiting = 1)))
        assertEquals(SyncMark.Saving, mark(SyncState(waiting = 1, syncing = true), slowSync = true, slowSave = true))
        assertEquals(SyncMark.Offline, mark(SyncState(offline = true)))
        assertEquals(SyncMark.OfflineWaiting, mark(SyncState(offline = true, waiting = 2)))
        assertEquals("a refused change comes before everything", SyncMark.Refused, mark(SyncState(offline = true, waiting = 2, aside = listOf(aside))))
    }

    @Test fun `a badge shows at most two digits and nothing for zero`() {
        assertEquals(listOf(null, "1", "99", "99+"), listOf(0, 1, 99, 100).map(ShellNav::badge))
    }
}
