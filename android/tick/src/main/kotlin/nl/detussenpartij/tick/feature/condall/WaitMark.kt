package nl.detussenpartij.tick.feature.condall

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.tasklist.LocalRowTask
import nl.detussenpartij.tick.core.tasklist.LocalRowWaits
import nl.detussenpartij.tick.core.tasklist.RowMark

/**
 * "waiting for trigger" on the row of a task whose time has passed and that has no place: it then waits for its
 * Home Assistant trigger (`wait && !t.location` in public/render.js). With a place the row says "waiting for
 * <place>" itself.
 */
@Composable
internal fun WaitMark() {
    val task = LocalRowTask.current ?: return
    if (!LocalRowWaits.current || task.location != null || task.done) return
    val text = stringResource(R.string.condall_wait_trigger)
    RowMark(EditIcons.Bolt, text, text = text)
}
