package nl.detussenpartij.tick.feature.tasks

import androidx.activity.compose.ReportDrawn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.ListModel
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.RowModel
import nl.detussenpartij.tick.core.tasklist.RowSection
import nl.detussenpartij.tick.core.tasklist.TaskList
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberListParts
import nl.detussenpartij.tick.core.tasklist.rememberRowSlots
import nl.detussenpartij.tick.core.tasklist.rememberTaskData

/**
 * A list of tasks: all open tasks, one list, or what was done recently ([TaskView.Done], where the tick box opens a
 * task again). Pinned tasks first, then the order of the list; subtasks under their parent. What is ticked goes to the
 * tray at the bottom, with Undo.
 */
@Composable
internal fun TasksScreen(view: TaskView) {
    if (view == TaskView.Done) DoneScreen() else OpenScreen(view)
}

@Composable
private fun OpenScreen(view: TaskView) {
    val data = rememberTaskData()
    val model: ListModel? by remember(data, view) { data.list(view) }.collectAsStateWithLifecycle(null)
    val m = model ?: return
    ReportDrawn()
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    TaskList(
        sections = remember(m.rows) { listOf(RowSection("open", m.rows)) },
        tray = m.tray,
        actions = rememberRowActions(data, view),
        onUndo = remember(actions) { { id: String -> actions.undo(id); Unit } },
        onRefresh = remember(repo) { suspend { repo.refresh(); Unit } },
        slots = rememberRowSlots(),
        empty = stringResource(Empty.open(view)),
        parts = rememberListParts(view),
    )
}

@Composable
private fun DoneScreen() {
    val data = rememberTaskData()
    val rows: List<RowModel>? by remember(data) { data.done() }.collectAsStateWithLifecycle(null)
    val shown = rows ?: return
    ReportDrawn()
    val repo = LocalRepository.current
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    TaskList(
        sections = remember(shown) { listOf(RowSection("done", shown)) },
        tray = emptyList(),
        actions = rememberRowActions(data, TaskView.Done),
        onUndo = {},
        onRefresh = remember(repo) { suspend { repo.refresh(); Unit } },
        slots = rememberRowSlots(),
        empty = stringResource(Empty.done(sync.lastSync != null, sync.offline)),
    )
}

/** What an empty list says (the texts of public/render.js). */
internal object Empty {
    /** All tasks done is something to cheer about; an empty list is just empty. */
    fun open(view: TaskView): Int = if (view is TaskView.OneList) R.string.render_list_empty else R.string.render_nothing_to_do

    /** Nothing done yet, or nothing known yet: the done tasks come from the server and were never fetched. */
    fun done(synced: Boolean, offline: Boolean): Int = when {
        synced -> R.string.render_nothing_done
        offline -> R.string.render_done_offline
        else -> R.string.render_loading
    }
}
