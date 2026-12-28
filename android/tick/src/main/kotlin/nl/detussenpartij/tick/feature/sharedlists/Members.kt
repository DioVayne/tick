package nl.detussenpartij.tick.feature.sharedlists

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.sharing.AskWindow
import nl.detussenpartij.tick.core.sharing.DialogButtons
import nl.detussenpartij.tick.core.sharing.Invitee
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.MemberLine
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.WhoDesk
import nl.detussenpartij.tick.core.sharing.WhoPick
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.openTick
import nl.detussenpartij.tick.recipientHint
import nl.detussenpartij.tick.trouble

/** What the window with the members was opened with: the list, or the question to leave it. */
internal object MembersArg {
    const val LEAVE = "\nleave"

    fun name(arg: String?): String = arg.orEmpty().substringBefore('\n')

    fun leaving(arg: String?): Boolean = arg.orEmpty().endsWith(LEAVE)
}

/** What an answer of the server changes in the window: see [MembersSheet]. */
private class MembersHere(val desk: WhoDesk, val asking: MutableState<String?>, val close: () -> Unit)

/**
 * Who a list is shared with, in a window over the screen below (`openListShareDialog` in public/sharedlist.js). The
 * owner invites people (a list that is not shared yet becomes shared with the first invitation; the window stays open
 * for the next one) and removes them; a member sees who is in it. The notifications of the list and leaving it are in
 * its menu; leaving only asks its question here. Everything needs the server.
 */
@Composable
internal fun MembersSheet(arg: String?) {
    val name = MembersArg.name(arg)
    if (MembersArg.leaving(arg)) return LeaveQuestion(name)
    val repo = LocalRepository.current
    val context = LocalContext.current
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val account by repo.account.collectAsStateWithLifecycle()
    val me = (account as? AccountState.LoggedIn)?.userId
    val shared = remember(lists, name) { ListShare.of(lists.firstOrNull { it.name == name }) }
    val owner = shared?.mine ?: true
    val desk = rememberSaveable(saver = WhoDesk.Saver) { WhoDesk() }
    // The member whose removal is being asked about (a user id).
    val question = rememberSaveable { mutableStateOf<String?>(null) }
    var asking by question
    val offline = stringResource(R.string.share_online_only)
    val closing = rememberClose()
    val close = { closing(); Unit }
    // Who can be invited: asked again when it is a while ago.
    LaunchedEffect(Unit) { repo.sharing.refresh(force = false) }

    val errand = rememberErrand("members:$name") { MembersHere(desk, question, close) }
    val busy = errand.busy
    val taken = remember(shared) { shared?.let { s -> s.members.map { it.userId } + s.owner.id }.orEmpty() }
    val offer = remember(state.people, taken) { ShareRules.offer(state.people, taken) }

    fun invite(who: Invitee) = errand.run({ repo.sharing.shareList(name, who.field) }) { res, here, shown ->
        val why = context.trouble(res, offline)
        // Open for the next one: in a group you often invite more people.
        if (why == null) here.desk.clear() else here.desk.error = why
        if (why == null || !shown) context.toast(why ?: context.getString(R.string.share_sent, who.name), ok = why == null)
    }

    val out = shared?.members?.firstOrNull { it.userId == asking }
    Box(Modifier.covered(out != null)) {
        TickDialogInScreen(onDismiss = close, title = if (owner) stringResource(R.string.slist_share_title, name) else name) {
            if (shared != null) Column(Modifier.fillMaxWidth()) {
                val you = stringResource(R.string.share_you)
                MemberLine(if (shared.mine) you else shared.owner.name, stringResource(R.string.share_owner))
                for (member in shared.members) {
                    val remove = stringResource(R.string.share_remove)
                    MemberLine(
                        name = if (member.userId == me) you else member.name,
                        state = stringResource(if (member.accepted) R.string.share_accepted else R.string.share_pending),
                        action = remove.takeIf { shared.mine },
                        actionSays = member.name + ": " + remove,
                        enabled = !busy,
                        onAction = { asking = member.userId },
                    )
                }
            }
            if (owner) {
                val who = desk.who(offer)
                val nobody = stringResource(R.string.nat_share_who_first)
                val send = {
                    when {
                        busy -> Unit
                        who == null -> desk.error = nobody
                        else -> invite(who)
                    }
                }
                WhoPick(
                    desk,
                    offer,
                    label = stringResource(R.string.slist_invite_label),
                    hint = recipientHint(others = offer.isNotEmpty()),
                    enabled = !busy,
                    email = openTick(),
                    onDone = send,
                )
                Text(stringResource(R.string.slist_share_hint), style = TickTheme.type.meta, color = TickTheme.colors.muted)
                DialogButtons { BoxButton(stringResource(R.string.share_send), send, kind = BoxKind.Primary, enabled = !busy) }
            }
            DialogButtons { BoxButton(stringResource(R.string.slist_close), close) }
        }
    }
    if (shared != null && out != null) {
        AskWindow(
            title = stringResource(R.string.share_remove),
            text = stringResource(if (out.accepted) R.string.slist_remove_confirm else R.string.slist_withdraw_confirm, out.name, name),
            confirm = stringResource(R.string.share_remove),
            cancel = stringResource(R.string.dialog_cancel),
            busy = busy,
            onConfirm = {
                errand.run({ repo.sharing.removeMember(shared.id, out.userId) }) { res, here, _ ->
                    here.asking.value = null
                    context.trouble(res, offline)?.let(context::toast)
                }
            },
            onCancel = { asking = null },
        )
    }
}

/** What to do with the screens when a list was left: see [LeaveQuestion]. */
private class LeaveHere(val close: () -> Unit)

/** The question before you leave someone else's list (`confirmLeave` in public/listmenu.js). */
@Composable
private fun LeaveQuestion(name: String) {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val context = LocalContext.current
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val shared = remember(lists, name) { ListShare.of(lists.firstOrNull { it.name == name }) } ?: return
    val offline = stringResource(R.string.share_online_only)
    val closing = rememberClose()
    val close = { closing(); Unit }
    val errand = rememberErrand("leave:$name") { LeaveHere(close) }
    AskWindow(
        title = stringResource(R.string.slist_leave_title, name),
        text = stringResource(R.string.slist_leave_text, shared.owner.name),
        confirm = stringResource(R.string.slist_leave_button),
        cancel = stringResource(R.string.dialog_cancel),
        busy = errand.busy,
        onConfirm = {
            errand.run({ repo.sharing.leaveList(shared.id) }) { res, here, _ ->
                context.trouble(res, offline)?.let(context::toast)
                here.close()
                // The list is gone here, and so is a screen of it under the question.
                if (res is Online.Ok) nav.replace(Dest.TASKS, TaskView.OneList(name).arg, null)
            }
        },
        onCancel = close,
    )
}
