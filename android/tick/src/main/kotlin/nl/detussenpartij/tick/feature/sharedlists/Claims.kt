package nl.detussenpartij.tick.feature.sharedlists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sharing.Claim
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.tasklist.touchOfRow

/** Whose name a task of a shared list is on (`claimControl` in public/sharedlist.js). */
internal object Claims {
    // The JSON is only read for a task that says it is in a shared list.
    private const val IN_LIST = "\"shared_list\":\""

    /** An open task of a shared list, not a subtask: it can be taken on. */
    fun onRow(task: Task): Boolean = !task.done && task.parentId == null && IN_LIST in task.raw && ShareRules.inSharedList(task)
}

@Composable
private fun me(): String? {
    val account by LocalRepository.current.account.collectAsStateWithLifecycle()
    return (account as? AccountState.LoggedIn)?.userId
}

/**
 * On the row, in the line under the title: "Take it" (a pill that asks for something), "You're on it" (tap to let
 * go) or "Alex is on it". Taking on and letting go show at once and are sent like every change of a task.
 */
@Composable
internal fun ClaimMark(task: Task) {
    val me = me()
    val claim = remember(task.raw, me) { ShareRules.claim(task, me) } ?: return
    val repo = LocalRepository.current
    val scope = LocalEditScope.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    when (claim) {
        Claim.Free -> Row(
            modifier = Modifier
                .clip(TickTheme.shapes.pill)
                .background(lerp(colors.fill, colors.accent, 0.32f))
                .clickable(role = Role.Button) { scope.launch { repo.sharing.claim(task.id, true) } }
                .heightIn(min = 24.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(TickIcons.Plus, contentDescription = null, tint = lerp(colors.text, colors.accent, 0.22f), modifier = Modifier.size(13.dp))
            Text(stringResource(R.string.slist_i_take), style = type.meta, fontWeight = FontWeight.Medium, color = lerp(colors.text, colors.accent, 0.22f), maxLines = 1)
        }
        Claim.Mine -> Row(
            modifier = Modifier
                .clip(TickTheme.shapes.small)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.slist_release)) { scope.launch { repo.sharing.claim(task.id, false) } }
                .heightIn(min = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(TickIcons.User, contentDescription = null, tint = colors.muted, modifier = Modifier.size(13.dp))
            Text(stringResource(R.string.slist_you_take), style = type.meta, color = colors.muted, maxLines = 1)
        }
        is Claim.Other -> Row(Modifier.touchOfRow().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(TickIcons.User, contentDescription = null, tint = colors.muted, modifier = Modifier.size(13.dp))
            Text(stringResource(R.string.slist_takes, claim.name), style = type.meta, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The same in the task itself, as a line of its own with room for a finger. */
@Composable
internal fun ClaimLine() {
    val scope = LocalTimelineScope.current
    val task = scope.task ?: return
    val me = me()
    val claim = remember(task.raw, me) { ShareRules.claim(task, me) } ?: return
    val repo = LocalRepository.current
    val work = LocalEditScope.current
    val tint = TickTheme.colors.link
    when (claim) {
        Claim.Free -> TimelineRow(
            icon = TickIcons.User, tint = tint, lead = stringResource(R.string.slist_i_take),
            onClick = { work.launch { repo.sharing.claim(task.id, true) }; Unit }.takeIf { !scope.readOnly },
        )
        Claim.Mine -> TimelineRow(
            icon = TickIcons.User, tint = tint, lead = "", value = stringResource(R.string.slist_you_take), note = stringResource(R.string.slist_release).takeIf { !scope.readOnly }, on = true,
            onClick = { work.launch { repo.sharing.claim(task.id, false) }; Unit }.takeIf { !scope.readOnly },
            onClickLabel = stringResource(R.string.slist_release),
        )
        is Claim.Other -> TimelineRow(icon = TickIcons.User, tint = tint, lead = "", value = stringResource(R.string.slist_claimed_by, claim.name), on = true, plain = true)
    }
}

/** "Notify me when this is ticked off", for this one task: a tap switches it. */
@Composable
internal fun WatchLine() {
    val scope = LocalTimelineScope.current
    val task = scope.task ?: return
    val repo = LocalRepository.current
    val work = LocalEditScope.current
    val on = ShareRules.watched(task)
    TimelineRow(
        icon = if (on) TickIcons.Eye else TickIcons.EyeOff,
        tint = TickTheme.colors.link,
        lead = if (on) "" else stringResource(R.string.slist_watch),
        value = stringResource(R.string.slist_watch).takeIf { on },
        on = on,
        onClick = { work.launch { repo.sharing.watch(task.id, !on) }; Unit }.takeIf { !scope.readOnly },
    )
}
