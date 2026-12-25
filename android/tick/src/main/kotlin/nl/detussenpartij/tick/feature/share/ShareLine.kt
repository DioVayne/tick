package nl.detussenpartij.tick.feature.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sharing.ConfirmBox
import nl.detussenpartij.tick.core.sharing.MemberRow
import nl.detussenpartij.tick.core.sharing.PeoplePick
import nl.detussenpartij.tick.core.sharing.ShareButton
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareMember
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.RowAction
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.taskedit.TimelineScope

/** Whom a new task is shared with, as the composer keeps it in its draft until the task is made. */
internal object ShareDraft {
    fun of(person: Person): JsonObject = buildJsonObject { put("to_user", person.id); put("name", person.name) }

    fun of(typed: String): JsonObject = buildJsonObject { put("to", typed); put("name", typed) }

    /** What the server is told: `to_user` with an id, or `to` with the name or e-mail address that was typed. */
    fun who(draft: JsonObject): Pair<String, String>? =
        draft.text("to_user")?.let { "to_user" to it } ?: draft.text("to")?.takeIf { it.isNotBlank() }?.let { "to" to it }
}

/** The line "Together with": in the composer whom the new task will be shared with, in a task who is on it. */
@Composable
internal fun ShareLine(taskId: String?) {
    val scope = LocalTimelineScope.current
    val task = scope.task
    if (taskId == null || task == null) NewShareLine(scope) else TaskShareLine(task, scope.readOnly)
}

/** In the composer: choose one person; the invitation goes out once the task exists. */
@Composable
private fun NewShareLine(scope: TimelineScope) {
    val repo = LocalRepository.current
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val chosen = (scope.fields[ShareFeature.DRAFT] as? JsonObject)?.text("name")
    var open by rememberSaveable { mutableStateOf(false) }
    TimelineRow(
        icon = ShareIcons.Users,
        tint = StepColors.share,
        lead = stringResource(if (chosen != null) R.string.add_share_set else R.string.add_share),
        value = chosen,
        on = chosen != null,
        onClick = { open = !open },
        onClickLabel = stringResource(R.string.share_to_label),
        actions = if (chosen == null) emptyList() else listOf(
            RowAction(stringResource(R.string.detail_clear), says = chosen + ": " + stringResource(R.string.share_remove)) {
                scope.put(ShareFeature.DRAFT, null)
                open = false
            },
        ),
        body = if (!open) null else ({
            PeoplePick(
                people = state.people,
                label = stringResource(R.string.share_to_label),
                hint = stringResource(if (state.people.isEmpty()) R.string.share_to_placeholder else R.string.share_to_placeholder_other),
                // Not "Save": that is the button of the composer itself, right above.
                send = stringResource(R.string.dp_done),
                busy = false,
                picked = chosen,
                onPerson = { scope.put(ShareFeature.DRAFT, ShareDraft.of(it)); open = false },
                onTyped = { scope.put(ShareFeature.DRAFT, ShareDraft.of(it)); open = false },
            )
        }),
    )
}

/**
 * In a task (`drawShare` and the share dialog of public/share.js): who is on it and how it stands with each. The owner
 * invites and removes people; someone it is shared with sees the others and can stop sharing. Every change needs the
 * server; what went wrong is said in the server's words.
 */
@Composable
private fun TaskShareLine(task: Task, readOnly: Boolean) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val account by repo.account.collectAsStateWithLifecycle()
    val me = (account as? AccountState.LoggedIn)?.userId
    val share = remember(task.raw) { TaskShare.of(task) }
    val owner = share?.mine ?: true
    val names = remember(share, me) { share?.let { ShareRules.names(it, me) }.orEmpty() }
    var open by rememberSaveable(task.id) { mutableStateOf(false) }
    // The share whose end is being asked about.
    var asking by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var error by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val offline = stringResource(R.string.share_online_only)
    val cancel = stringResource(R.string.dialog_cancel)
    // A task someone else shared with you can be reported, on a Tick that has reporting (`reportableTask` in report.js).
    val reportable = share != null && !share.mine && reportsOn()
    var reporting by rememberSaveable(task.id) { mutableStateOf(false) }
    var reportError by remember { mutableStateOf<String?>(null) }

    /** Reports or only blocks; when it went well the server ended the sharing, so the task leaves this Tick. */
    fun send(done: Int, work: suspend () -> Online) {
        if (busy) return
        busy = true
        val who = share?.owner?.name.orEmpty()
        scope.launch {
            val res = work()
            busy = false
            reportError = res.trouble(offline)
            if (reportError == null) {
                reporting = false
                context.toast(context.getString(done, who))
            }
        }
    }

    fun invite(who: Pair<String, String>, name: String) {
        if (busy) return
        busy = true
        scope.launch {
            val res = repo.sharing.invite(task.id, who)
            busy = false
            error = res.trouble(offline)
            if (error == null) {
                open = false
                context.toast(context.getString(R.string.share_sent, name))
            }
        }
    }

    fun stop(member: ShareMember) {
        if (busy) return
        busy = true
        scope.launch {
            val res = repo.sharing.stop(member.shareId)
            busy = false
            asking = null
            res.trouble(offline)?.let(context::toast)
        }
    }

    val editable = owner && !readOnly
    TimelineRow(
        icon = ShareIcons.Users,
        tint = StepColors.share,
        lead = stringResource(if (names.isNotEmpty()) R.string.add_share_set else R.string.add_share),
        value = names.joinToString(", ").ifEmpty { null },
        on = share != null,
        onClick = if (editable) ({ open = !open; error = null }) else null,
        onClickLabel = stringResource(R.string.share_to_label),
        body = if (share == null && !(open && editable)) null else ({
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (share != null) {
                    Text(stringResource(R.string.share_hint), style = TickTheme.type.meta, color = TickTheme.colors.muted)
                    if (!share.mine) MemberRow(share.owner.name, stringResource(R.string.share_owner))
                    for (member in share.members) {
                        val self = member.userId == me
                        val who = if (self) stringResource(R.string.share_you) else member.name
                        val action = stringResource(if (self) R.string.share_leave else R.string.share_remove)
                        MemberRow(
                            name = who,
                            state = stringResource(if (member.accepted) R.string.share_accepted else R.string.share_pending),
                            action = action.takeIf { !readOnly && (owner || self) && asking != member.shareId },
                            actionSays = "$who: $action",
                            enabled = !busy,
                            onAction = { asking = member.shareId },
                        )
                        if (asking == member.shareId) {
                            ConfirmBox(
                                text = if (self) stringResource(R.string.share_leave_confirm, task.title) else stringResource(R.string.share_remove_confirm, member.name, task.title),
                                confirm = action,
                                cancel = cancel,
                                busy = busy,
                                onConfirm = { stop(member) },
                                onCancel = { asking = null },
                            )
                        }
                    }
                    if (reportable) {
                        val label = stringResource(R.string.report_button)
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            ShareButton(label, enabled = !busy, says = "$label: ${share.owner.name}") {
                                reportError = null
                                reporting = true
                            }
                        }
                    }
                }
                if (open && editable) {
                    val offer = remember(state.people, share) { ShareRules.offer(state.people, share?.members.orEmpty().map { it.userId }) }
                    PeoplePick(
                        people = offer,
                        label = stringResource(R.string.share_to_label),
                        hint = stringResource(if (offer.isEmpty()) R.string.share_to_placeholder else R.string.share_to_placeholder_other),
                        send = stringResource(R.string.share_send),
                        busy = busy,
                        error = error,
                        onPerson = { p -> ShareRules.who(p, "")?.let { invite(it, p.name) } },
                        onTyped = { typed -> ShareRules.who(null, typed)?.let { invite(it, typed.trim()) } },
                    )
                }
            }
        }),
    )
    if (reporting && share != null) {
        TimelineOverlay {
            ReportSheet(
                title = task.title,
                name = share.owner.name,
                busy = busy,
                error = reportError,
                onReport = { reason, note, block -> send(R.string.report_thanks) { repo.sharing.report(task.id, reason, note, block) } },
                onBlock = { send(R.string.report_blocked) { repo.sharing.block(task.id) } },
                onDismiss = { reporting = false },
            )
        }
    }
}
