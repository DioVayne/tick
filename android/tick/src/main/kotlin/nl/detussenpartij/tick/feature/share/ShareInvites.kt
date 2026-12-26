package nl.detussenpartij.tick.feature.share

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.Reporting
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.offered
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.sharing.InviteBar
import nl.detussenpartij.tick.core.sharing.InvitesSheet
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareMark
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.TaskInvite
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.Errand
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.touchOfRow
import nl.detussenpartij.tick.reportsOn

/** The mark of a shared task on its row (`shareLabel` in public/trash.js); a task of a shared list has none. */
internal object ShareMarks {
    // The JSON is only read for a task that has the field at all.
    private const val SHARE = "\"share\":{"

    fun of(task: Task): ShareMark? = if (SHARE !in task.raw || ShareRules.inSharedList(task)) null else TaskShare.of(task)?.let(ShareRules::mark)
}

/** "Shared with Alex" or "Waiting for Alex", with the two people in front, in the line under the title. */
@Composable
internal fun ShareMarkView(task: Task) {
    val mark = remember(task.raw) { ShareMarks.of(task) } ?: return
    val colors = TickTheme.colors
    Row(Modifier.touchOfRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(ShareIcons.Users, contentDescription = null, tint = colors.muted, modifier = Modifier.size(13.dp))
        Text(
            text = stringResource(if (mark is ShareMark.With) R.string.share_with else R.string.share_waiting_for, mark.names),
            style = TickTheme.type.meta,
            color = colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The invitations to tasks that wait for an answer, each with Decline and Accept (`renderInvites` in public/share.js). */
@Composable
internal fun TaskInvites(modifier: Modifier = Modifier) {
    val repo = LocalRepository.current
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    if (state.invites.isEmpty()) return
    val context = LocalContext.current
    val offline = stringResource(R.string.share_online_only)
    val nav = LocalNavigator.current
    val report = stringResource(R.string.report_button).takeIf { reportsOn() && offered(Dest.REPORT) }

    // Finishes when the screen is left meanwhile: what was accepted is fetched, and the message comes.
    fun answer(errand: Errand<Unit>, invite: TaskInvite, accept: Boolean) = errand.run({ if (accept) repo.sharing.accept(invite.id) else repo.sharing.decline(invite.id) }) { res, _, _ ->
        context.toast(res.trouble(offline) ?: context.getString(if (accept) R.string.share_accepted_toast else R.string.nat_share_declined))
    }

    Column(modifier.fillMaxWidth()) {
        for (invite in state.invites) key(invite.id) {
            val errand = rememberErrand("invite:" + invite.id)
            InviteBar(
                text = stringResource(if (invite.copy) R.string.share_invite_copy else R.string.share_invite_shared, invite.from, invite.title),
                accept = stringResource(R.string.share_accept),
                decline = stringResource(R.string.share_decline),
                busy = errand.busy,
                report = report,
                onReport = { nav.open(Dest.REPORT, Reporting.arg(ReportTarget.invite(invite.id), invite.title, invite.from)) },
                onAccept = { answer(errand, invite, true) },
                onDecline = { answer(errand, invite, false) },
            )
        }
    }
}

/**
 * The invitations over the screen below: where a tap on the notification "Alex shares … with you" lands. They are
 * fetched again when it opens (the notification is newer than what the phone knew); when none is left it says so.
 */
@Composable
internal fun TaskInvitesSheet() {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repo.sharing.refresh()
        asked = true
    }
    InvitesSheet(
        title = stringResource(R.string.nat_invites_title),
        none = stringResource(R.string.nat_invites_none).takeIf { state.invites.isEmpty() && (asked || state.loaded) },
        onDismiss = { nav.back() },
    ) { TaskInvites() }
}
