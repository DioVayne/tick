package nl.detussenpartij.tick.feature.sharedlists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.sharing.ConfirmBox
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.MemberRow
import nl.detussenpartij.tick.core.sharing.PeoplePick
import nl.detussenpartij.tick.core.sharing.ShareButton
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.TaskView

/** What the members sheet was opened with: the list, and whether it starts on the question to leave. */
internal object MembersArg {
    const val LEAVE = "\nleave"

    fun name(arg: String?): String = arg.orEmpty().substringBefore('\n')

    fun leaving(arg: String?): Boolean = arg.orEmpty().endsWith(LEAVE)
}

/** What an answer of the server changes in the sheet: see [MembersSheet]. */
private class MembersHere(val asking: MutableState<String?>, val error: MutableState<String?>, val close: () -> Unit)

/**
 * Who a list is shared with, over the screen below (the dialog of `openListShareDialog` in public/sharedlist.js, and
 * what the menu of a shared list offers there: its notifications and leaving). The owner invites people (a list that
 * is not shared yet becomes shared with the first invitation) and removes them; a member sees who is in it, sets the
 * notifications for themselves and can leave. Everything here needs the server.
 */
@Composable
internal fun MembersSheet(arg: String?) {
    val name = MembersArg.name(arg)
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val context = LocalContext.current
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val account by repo.account.collectAsStateWithLifecycle()
    val me = (account as? AccountState.LoggedIn)?.userId
    val shared = remember(lists, name) { ListShare.of(lists.firstOrNull { it.name == name }) }
    val owner = shared?.mine ?: true
    // The member whose removal is being asked about (a user id), or LEAVE for leaving yourself.
    val question = rememberSaveable { mutableStateOf(if (MembersArg.leaving(arg)) MembersArg.LEAVE else null) }
    var asking by question
    val trouble = rememberSaveable { mutableStateOf<String?>(null) }
    val error by trouble
    val offline = stringResource(R.string.share_online_only)
    val cancel = stringResource(R.string.dialog_cancel)
    val closing = rememberClose()
    val close = { closing(); Unit }
    // Who can be invited: asked again when it is a while ago.
    LaunchedEffect(Unit) { repo.sharing.refresh(force = false) }

    val errand = rememberErrand("members:$name") { MembersHere(question, trouble, close) }
    val busy = errand.busy

    fun invite(who: Pair<String, String>, to: String) = errand.run({ repo.sharing.shareList(name, who) }) { res, here, shown ->
        val why = res.trouble(offline)
        here.error.value = why
        if (why == null || !shown) context.toast(why ?: context.getString(R.string.share_sent, to))
    }

    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val tall = LocalConfiguration.current.screenHeightDp
    TickSheet(onDismiss = close, title = if (owner) stringResource(R.string.slist_share_title, name) else name) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = sp.page + sp.tight, end = sp.page, top = sp.page, bottom = sp.pad).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sp.block),
        ) {
            Icon(ShareIcons.Users, contentDescription = null, tint = colors.link, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (owner) stringResource(R.string.slist_share_title, name) else name,
                    style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (shared != null) Text(stringResource(R.string.slist_shared_list), style = type.meta, color = colors.muted)
            }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = (tall * 0.66f).dp).verticalScroll(rememberScrollState()).padding(start = sp.page + sp.tight, end = sp.page, bottom = sp.block),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (shared != null) {
                val you = stringResource(R.string.share_you)
                MemberRow(if (shared.mine) you else shared.owner.name, stringResource(R.string.share_owner))
                for (member in shared.members) {
                    val remove = stringResource(R.string.share_remove)
                    MemberRow(
                        name = if (member.userId == me) you else member.name,
                        state = stringResource(if (member.accepted) R.string.share_accepted else R.string.share_pending),
                        action = remove.takeIf { shared.mine && asking != member.userId },
                        actionSays = member.name + ": " + remove,
                        enabled = !busy,
                        onAction = { asking = member.userId },
                    )
                    if (asking == member.userId) {
                        ConfirmBox(
                            text = stringResource(if (member.accepted) R.string.slist_remove_confirm else R.string.slist_withdraw_confirm, member.name, name),
                            confirm = remove,
                            cancel = cancel,
                            busy = busy,
                            onConfirm = {
                                errand.run({ repo.sharing.removeMember(shared.id, member.userId) }) { res, here, _ ->
                                    here.asking.value = null
                                    res.trouble(offline)?.let(context::toast)
                                }
                            },
                            onCancel = { asking = null },
                        )
                    }
                }
            }
            if (owner) {
                val taken = remember(shared) { shared?.let { s -> s.members.map { it.userId } + s.owner.id }.orEmpty() }
                val offer = remember(state.people, taken) { ShareRules.offer(state.people, taken) }
                PeoplePick(
                    people = offer,
                    label = stringResource(R.string.slist_invite_label),
                    hint = stringResource(if (offer.isEmpty()) R.string.share_to_placeholder else R.string.share_to_placeholder_other),
                    send = stringResource(R.string.share_send),
                    busy = busy,
                    error = error,
                    modifier = Modifier.padding(top = sp.pad),
                    onPerson = { p -> ShareRules.who(p, "")?.let { invite(it, p.name) } },
                    onTyped = { typed -> ShareRules.who(null, typed)?.let { invite(it, typed.trim()) } },
                )
                Text(stringResource(R.string.slist_share_hint), style = type.meta, color = colors.muted, modifier = Modifier.padding(top = sp.tight))
            }
            if (shared != null) {
                // The notifications of this list, for yourself: every task that someone ticks off.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = shared.notifyDone, enabled = !busy, role = Role.Switch) { on ->
                            errand.run({ repo.sharing.setNotify(shared.id, on) }) { res, _, _ ->
                                context.toast(res.trouble(offline) ?: context.getString(if (on) R.string.slist_notify_on else R.string.slist_notify_off))
                            }
                        }
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.slist_notify), style = type.row, color = colors.text, modifier = Modifier.weight(1f))
                    Switch(checked = shared.notifyDone, onCheckedChange = null)
                }
            }
            if (shared != null && !shared.mine) {
                if (asking == MembersArg.LEAVE) {
                    ConfirmBox(
                        title = stringResource(R.string.slist_leave_title, name),
                        text = stringResource(R.string.slist_leave_text, shared.owner.name),
                        confirm = stringResource(R.string.slist_leave_button),
                        cancel = cancel,
                        busy = busy,
                        onConfirm = {
                            errand.run({ repo.sharing.leaveList(shared.id) }) { res, here, _ ->
                                val why = res.trouble(offline)
                                if (why != null) {
                                    here.asking.value = null
                                    context.toast(why)
                                } else {
                                    // The list is gone here: the sheet closes, and so does a screen of the list under it.
                                    here.close()
                                    nav.replace(Dest.TASKS, TaskView.OneList(name).arg, null)
                                }
                            }
                        },
                        onCancel = { asking = null },
                    )
                } else {
                    ShareButton(stringResource(R.string.slist_leave), modifier = Modifier.fillMaxWidth(), enabled = !busy) { asking = MembersArg.LEAVE }
                }
            }
            ShareButton(stringResource(R.string.slist_close), modifier = Modifier.fillMaxWidth().padding(top = sp.tight), onClick = close)
        }
    }
}
