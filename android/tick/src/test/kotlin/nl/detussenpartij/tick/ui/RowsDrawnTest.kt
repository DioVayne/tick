package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.RowSection
import nl.detussenpartij.tick.core.tasklist.RowSlots
import nl.detussenpartij.tick.core.tasklist.TaskList
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberTaskData
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When one task of a list changes, the rows of the others are left alone: how many rows are composed again is counted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RowsDrawnTest {
    /** No marks, but each row that is composed asks once whether there are any. */
    private class Asked : AbstractList<TaskRowSlot>() {
        var times = 0
        override val size get() = 0
        override fun get(index: Int) = throw IndexOutOfBoundsException()
        override fun isEmpty(): Boolean = true.also { times++ }
    }

    @Test fun `a tick composes the row that goes and its neighbours, not the whole screen`() {
        val asked = Asked()
        val slots = RowSlots(asked)
        val tick = SampleTick("en")
        appStage(tick, content = {
            val data = rememberTaskData()
            val model by remember(data) { data.list(TaskView.All) }.collectAsState(null)
            model?.let { m ->
                // With all a row can do in the app: swipe, hold, drag.
                CompositionLocalProvider(LocalListActions provides tick.listActions) {
                    TaskList(remember(m.rows) { listOf(RowSection("open", m.rows)) }, m.tray, rememberRowActions(data, TaskView.All), onUndo = tick.actions::undo, onRefresh = {}, slots = slots)
                }
            }
        }) {
            val rows = asked.times
            assertTrue("the rows are there: $rows", rows >= 8)
            asked.times = 0
            tick.tick("passport")
            settle()
            assertTrue("${asked.times} of $rows rows", asked.times <= 2)
            asked.times = 0
            tick.actions.undo("passport")
            settle()
            assertTrue("${asked.times} of $rows rows", asked.times <= 3)
        }
    }
}
