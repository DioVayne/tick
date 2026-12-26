package nl.detussenpartij.tick.feature.lists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.lists.ListPickerSheet
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.LocalListActions

/**
 * The list picker for the task [taskId], over the screen below (what a swipe to the right and "Move to list…" open):
 * a tap on a list moves the task there with its open subtasks, a new name makes that list first. The list shows
 * "Moved to …" with Undo afterwards.
 *
 * @param naming for a screenshot: open on the field for a new list.
 */
@Composable
internal fun PickList(taskId: String, naming: Boolean = false) {
    val close = rememberClose()
    val repo = LocalRepository.current
    val actions = LocalListActions.current
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val open by repo.openTasks.collectAsStateWithLifecycle(null)
    val task = open?.firstOrNull { it.id == taskId }
    // Nothing to choose for yet; a task that is gone (ticked or deleted elsewhere meanwhile) closes the picker.
    if (open == null) return
    if (task == null || actions == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val errand = rememberErrand("pick-list:$taskId") { close }
    ListPickerSheet(
        names = lists.map { it.name },
        current = task.list,
        onPick = { list ->
            actions.move(task, list)
            close()
        },
        onNew = { name ->
            errand.run({ repo.createList(name)?.also { made -> actions.move(task, made) } }) { _, here, _ -> here() }
        },
        onDismiss = { close() },
        naming = naming,
    )
}
