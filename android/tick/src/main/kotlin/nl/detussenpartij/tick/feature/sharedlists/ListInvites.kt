package nl.detussenpartij.tick.feature.sharedlists

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.Reporting
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.isOffline
import nl.detussenpartij.tick.core.data.offered
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.sharing.InviteBar
import nl.detussenpartij.tick.core.sharing.InvitesSheet
import nl.detussenpartij.tick.core.sharing.ListInvite
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.Errand
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.reportsOn

/** The invitations to lists that wait for an answer (`renderInvites` in public/share.js draws them first). [first]: what is known already, for the first frame. */
@Composable
internal fun ListInvites(modifier: Modifier = Modifier, offlineToo: Boolean = false, first: SharingState? = null) {
    val repo = LocalRepository.current
    val state by repo.sharing.state.collectAsStateWithLifecycle(first ?: SharingState.NONE)
    if (state.listInvites.isEmpty()) return
    // Answering needs a connection, so without one the list has no bar that only says no (`renderInvites`).
    if (!offlineToo && isOffline()) return
    val context = LocalContext.current
    val offline = stringResource(R.string.share_online_only)
    val nav = LocalNavigator.current
    val report = stringResource(R.string.report_button).takeIf { reportsOn() && offered(Dest.REPORT) }

    // Finishes when the screen is left meanwhile: what was accepted is fetched, and the message comes.
    fun answer(errand: Errand<Unit>, invite: ListInvite, accept: Boolean) = errand.run({ if (accept) repo.sharing.acceptList(invite.id) else repo.sharing.declineList(invite.id) }) { res, _, _ ->
        context.toast(res.trouble(offline) ?: if (accept) context.getString(R.string.slist_accepted_toast, invite.name) else context.getString(R.string.nat_share_declined), ok = res is Online.Ok)
    }

    Column(modifier.fillMaxWidth()) {
        for (invite in state.listInvites) key(invite.id) {
            val errand = rememberErrand("invite:" + invite.id)
            InviteBar(
                text = stringResource(R.string.slist_invite, invite.from, invite.name, invite.open),
                accept = stringResource(R.string.share_accept),
                decline = stringResource(R.string.share_decline),
                busy = errand.busy,
                report = report,
                onReport = { nav.open(Dest.REPORT, Reporting.arg(ReportTarget.list(invite.id), invite.name, invite.from)) },
                onAccept = { answer(errand, invite, true) },
                onDecline = { answer(errand, invite, false) },
            )
        }
    }
}

/** The same over the screen below: where a tap on the notification "Sanne shares the list … with you" lands. */
@Composable
internal fun ListInvitesSheet() {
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
        none = stringResource(R.string.nat_invites_none).takeIf { state.listInvites.isEmpty() && (asked || state.loaded) },
        onDismiss = { nav.back() },
    ) { ListInvites(offlineToo = true) }
}
