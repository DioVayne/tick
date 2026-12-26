package nl.detussenpartij.tick.feature.today

import androidx.activity.compose.ReportDrawn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.RowSection
import nl.detussenpartij.tick.core.tasklist.TaskList
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.TodayModel
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberListParts
import nl.detussenpartij.tick.core.tasklist.rememberRowSlots
import nl.detussenpartij.tick.core.tasklist.rememberTaskData

/**
 * Today, as `renderToday` in public/render.js: the date, then Overdue and Today from every list, the earliest first,
 * each with the list it is in. What is ticked goes to the tray at the bottom, with Undo.
 *
 * Until the phone's own tasks are read (a moment after the start) nothing is drawn: no spinner that flashes by.
 */
@Composable
internal fun TodayScreen() {
    val data = rememberTaskData()
    val model: TodayModel? by remember(data) { data.today() }.collectAsStateWithLifecycle(null)
    val parts = rememberListParts(TaskView.Today)
    val m = model ?: return
    // The bars above the tasks come with them, not a frame later.
    if (!parts.known) return
    // The first list is on the screen: the start is complete.
    ReportDrawn()
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    val late = stringResource(R.string.today_late)
    val today = stringResource(R.string.today_title)
    val sections = remember(m, late, today) {
        listOf(
            RowSection("late", m.late, late, m.lateCount, danger = true),
            RowSection("today", m.today, today, m.todayCount),
        )
    }
    TaskList(
        sections = sections,
        tray = m.tray,
        actions = rememberRowActions(data, TaskView.Today),
        onUndo = remember(actions) { { id: String -> actions.undo(id); Unit } },
        onRefresh = remember(repo) { suspend { repo.refresh(); Unit } },
        slots = rememberRowSlots(),
        top = m.day,
        empty = stringResource(R.string.today_empty),
        hint = stringResource(R.string.today_hint),
        parts = parts,
    )
}
