package nl.detussenpartij.tick.feature.lists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.lists.ListPickerSheet
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * Asks the name of a new list, over the screen below, and opens the list: empty, ready for its first task. A name
 * that exists already (capitals aside) opens that list. The list is there at once, also without a connection.
 *
 * @param typed for a screenshot: a name that is typed already.
 */
@Composable
internal fun NewList(typed: String = "") {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(typed, TextRange(typed.length))) }
    var busy by remember { mutableStateOf(false) }
    val closing = rememberClose()
    val close = { closing(); Unit }
    val save = {
        val value = name.text.trim()
        if (value.isEmpty()) close()
        else if (!busy) {
            busy = true
            scope.launch {
                val made = repo.createList(value)
                val here = closing()
                if (made != null && here) nav.open(Dest.TASKS, TaskView.OneList(made).arg)
            }
        }
    }
    TickDialogInScreen(onDismiss = close, title = stringResource(R.string.ui_new_list_name)) {
        TickField(name, { name = it }, label = stringResource(R.string.ui_list_name), maxLength = ListRules.MAX_NAME, focus = true, onDone = save)
        DialogButton(stringResource(R.string.ui_add), enabled = name.text.isNotBlank() && !busy, onClick = save)
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = close)
    }
}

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
    val scope = rememberCoroutineScope()
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val open by repo.openTasks.collectAsStateWithLifecycle(null)
    val task = open?.firstOrNull { it.id == taskId }
    // Nothing to choose for yet; a task that is gone (ticked or deleted elsewhere meanwhile) closes the picker.
    if (open == null) return
    if (task == null || actions == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    ListPickerSheet(
        names = lists.map { it.name },
        current = task.list,
        onPick = { list ->
            actions.move(task, list)
            close()
        },
        onNew = { name ->
            scope.launch {
                val made = repo.createList(name)
                if (made != null) actions.move(task, made)
                close()
            }
        },
        onDismiss = { close() },
        naming = naming,
    )
}
