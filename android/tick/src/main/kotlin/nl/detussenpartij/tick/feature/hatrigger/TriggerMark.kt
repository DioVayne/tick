package nl.detussenpartij.tick.feature.hatrigger

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.tasklist.LocalRowTask
import nl.detussenpartij.tick.core.tasklist.LocalRowWaits
import nl.detussenpartij.tick.core.tasklist.RowMark

/**
 * The bolt on the row of a task that waits for a Home Assistant trigger (`ha_wait` from the server, Q-51 in
 * public/render.js). Not when the row already says "waiting for trigger" (a task whose time has passed and that has
 * no place: the mark of "combining conditions").
 */
@Composable
internal fun TriggerMark() {
    val task = LocalRowTask.current ?: return
    if (!waitsForTrigger(task) || (LocalRowWaits.current && task.location == null)) return
    RowMark(EditIcons.Bolt, stringResource(R.string.render_ha_wait), tint = StepColors.homeAssistant)
}

/** `t.ha_wait && !done`. The JSON is only read for a task that has the field at all. */
internal fun waitsForTrigger(task: Task): Boolean = !task.done && HA_WAIT in task.raw

private const val HA_WAIT = "\"ha_wait\":true"
