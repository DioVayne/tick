package nl.detussenpartij.tick.feature.sharedlists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sharing.ConfirmBox
import nl.detussenpartij.tick.core.sharing.ShareButton
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import java.time.ZoneId

/**
 * Under the open tasks of a shared list: what was ticked off, by whom and when, newest first (`doneBlock` in
 * public/sharedlist.js). Unticking a row opens the task again; "Clear" moves them to the trash for everyone, after a
 * question, and needs the server.
 */
@Composable
internal fun TickedBlock(view: String) {
    val name = (TaskView.parse(view) as? TaskView.OneList)?.name ?: return
    val repo = LocalRepository.current
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    if (lists.none { it.shared && it.name == name }) return
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val recent by repo.recentlyDone.collectAsStateWithLifecycle(emptyList())
    val open by repo.openTasks.collectAsStateWithLifecycle(emptyList())
    val done = remember(name, state.sharedDone, recent, open) { ShareRules.doneInList(name, state.sharedDone, recent, open.mapTo(HashSet()) { it.id }) }
    if (done.isEmpty()) return

    val context = LocalContext.current
    val actions = LocalTaskActions.current
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val language = LocalConfiguration.current.locales[0].language
    val times = remember(zone, language) { TaskTimes(zone, language) }
    var asking by rememberSaveable(name) { mutableStateOf(false) }
    val errand = rememberErrand("ticked:$name")
    val busy = errand.busy
    val offline = stringResource(R.string.share_online_only)
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing

    Column(Modifier.fillMaxWidth().padding(start = sp.page, end = sp.page, top = sp.page, bottom = sp.block)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
            Text(
                stringResource(R.string.slist_done_head, done.size),
                style = type.label, fontWeight = FontWeight.SemiBold, color = colors.muted,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (!asking) ShareButton(stringResource(R.string.slist_clear), enabled = !busy) { asking = true }
        }
        if (asking) {
            ConfirmBox(
                title = stringResource(R.string.slist_clear_title),
                text = if (done.size == 1) stringResource(R.string.slist_clear_text_one) else stringResource(R.string.slist_clear_text, done.size),
                confirm = stringResource(R.string.slist_clear),
                cancel = stringResource(R.string.dialog_cancel),
                busy = busy,
                modifier = Modifier.padding(vertical = sp.tight),
                onConfirm = {
                    asking = false
                    // What is on the screen, and nothing that somebody else ticks off meanwhile.
                    val seen = done.map { it.id }
                    errand.run({ repo.clearDone(name, seen) }) { res, _, _ ->
                        val n = (res as? Online.Ok)?.count ?: 0
                        val waits = (res as? Online.Refused)?.key == TickRepository.CHANGE_WAITS
                        context.toast(if (waits) context.getString(R.string.nat_change_waits) else res.trouble(offline) ?: if (n == 1) context.getString(R.string.slist_cleared_one) else context.getString(R.string.slist_cleared, n), ok = res is Online.Ok)
                    }
                },
                onCancel = { asking = false },
            )
        }
        for (task in done) key(task.id) { DoneRow(task, times) { actions.reopen(task) } }
    }
}

/** A ticked task of the block: its box (unticking opens it again), the title, and who ticked it when. */
@Composable
private fun DoneRow(task: Task, times: TaskTimes, onReopen: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val (who, at) = remember(task.raw) { ShareRules.doneBy(task) }
    val time = at?.let(times::full)
    val by = when {
        who != null && time != null -> stringResource(R.string.slist_done_by, who, time)
        else -> who ?: time
    }
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = true, role = Role.Checkbox) { onReopen() }.heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(22.dp).clip(TickTheme.shapes.small).background(colors.accent), contentAlignment = Alignment.Center) {
            Icon(TickIcons.Check, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(15.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(task.title, style = type.row, color = colors.muted, textDecoration = TextDecoration.LineThrough, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (by != null) Text(by, style = type.meta, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
