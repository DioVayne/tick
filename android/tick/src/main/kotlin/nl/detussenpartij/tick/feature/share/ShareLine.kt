package nl.detussenpartij.tick.feature.share

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import nl.detussenpartij.tick.core.sharing.CopyRules
import nl.detussenpartij.tick.core.sharing.Invited
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.MemberRow
import nl.detussenpartij.tick.core.sharing.PeoplePick
import nl.detussenpartij.tick.core.sharing.ShareButton
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareMember
import nl.detussenpartij.tick.core.sharing.ShareMode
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

/** Whom a new task is shared with and how, as the composer keeps it in its draft until the task is made. */
internal object ShareDraft {
    fun of(person: Person, mode: ShareMode = ShareMode.SHARED): JsonObject = buildJsonObject { put("to_user", person.id); put("name", person.name); put("mode", mode.key) }

    fun of(typed: String, mode: ShareMode = ShareMode.SHARED): JsonObject = buildJsonObject { put("to", typed); put("name", typed); put("mode", mode.key) }

    /** What the server is told: `to_user` with an id, or `to` with the name or e-mail address that was typed. */
    fun who(draft: JsonObject): Pair<String, String>? =
        draft.text("to_user")?.let { "to_user" to it } ?: draft.text("to")?.takeIf { it.isNotBlank() }?.let { "to" to it }

    /** One task together, unless a copy was chosen (a draft from before the choice existed: together). */
    fun mode(draft: JsonObject?): ShareMode = if (draft?.text("mode") == ShareMode.COPY.key) ShareMode.COPY else ShareMode.SHARED

    /** The same person, in the other form. */
    fun with(draft: JsonObject, mode: ShareMode): JsonObject = JsonObject(draft + ("mode" to JsonPrimitive(mode.key)))
}

/** The line "Together with": in the composer whom the new task will be shared with, in a task who is on it. */
@Composable
internal fun ShareLine(taskId: String?) {
    val scope = LocalTimelineScope.current
    val task = scope.task
    if (taskId == null || task == null) NewShareLine(scope) else TaskShareLine(task, scope.readOnly)
}

/**
 * "How": one task for both, or a copy of their own (the two choices of the web app's share dialog), with under them
 * what the chosen one means. Under each other in large text. [modes] with one entry (a task in a shared list can
 * only be sent as a copy) shows no choice, only what it means.
 */
@Composable
internal fun ModePick(mode: ShareMode, modes: List<ShareMode>, enabled: Boolean, onMode: (ShareMode) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val hint = stringResource(if (mode == ShareMode.COPY) R.string.share_mode_copy_hint else R.string.share_mode_shared_hint)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (modes.size > 1) {
            Text(stringResource(R.string.share_mode_label), style = type.meta, color = colors.muted)
            val one: @Composable (ShareMode, Modifier) -> Unit = { m, modifier ->
                val selected = m == mode
                Box(
                    modifier
                        .clip(TickTheme.shapes.control)
                        .background(if (selected) colors.accent else colors.fill)
                        .border(1.dp, if (selected) colors.accent else colors.line, TickTheme.shapes.control)
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { if (!selected) onMode(m) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(if (m == ShareMode.COPY) R.string.share_mode_copy else R.string.share_mode_shared),
                        style = type.label,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) colors.accentText else colors.text,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            if (LocalDensity.current.fontScale > 1.3f) {
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) { for (m in modes) one(m, Modifier.fillMaxWidth()) }
            } else {
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in modes) one(m, Modifier.weight(1f)) }
            }
        }
        Text(hint, style = type.meta, color = colors.muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** In the composer: choose one person and how; the invitation goes out once the task exists. */
@Composable
private fun NewShareLine(scope: TimelineScope) {
    val repo = LocalRepository.current
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val draft = scope.fields[ShareFeature.DRAFT] as? JsonObject
    val chosen = draft?.text("name")
    var open by rememberSaveable { mutableStateOf(false) }
    // The form that is chosen before anyone is: kept here until a person is picked, then in the draft.
    var pending by rememberSaveable { mutableStateOf(ShareMode.SHARED) }
    val mode = if (draft != null) ShareDraft.mode(draft) else pending
    val lead = when {
        chosen == null -> R.string.add_share
        mode == ShareMode.COPY -> R.string.nat_copy_for
        else -> R.string.add_share_set
    }
    TimelineRow(
        icon = ShareIcons.Users,
        tint = StepColors.share,
        lead = stringResource(lead),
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
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ModePick(mode, ShareMode.entries, enabled = true) { m ->
                    pending = m
                    if (draft != null) scope.put(ShareFeature.DRAFT, ShareDraft.with(draft, m))
                }
                PeoplePick(
                    people = state.people,
                    label = stringResource(R.string.share_to_label),
                    hint = stringResource(if (state.people.isEmpty()) R.string.share_to_placeholder else R.string.share_to_placeholder_other),
                    // Not "Save": that is the button of the composer itself, right above.
                    send = stringResource(R.string.dp_done),
                    busy = false,
                    picked = chosen,
                    onPerson = { scope.put(ShareFeature.DRAFT, ShareDraft.of(it, mode)); open = false },
                    onTyped = { scope.put(ShareFeature.DRAFT, ShareDraft.of(it, mode)); open = false },
                )
            }
        }),
    )
}

/** Someone the owner is asked about before they get a copy instead of the shared task: who, and what to call them. */
private data class Asked(val field: String, val value: String, val name: String)

/**
 * In a task (`drawShare` and the share dialog of public/share.js): who is on it and how it stands with each. The owner
 * invites and removes people, and chooses per invitation: one task together or a copy of their own. Someone it is
 * shared with sees the others and can stop sharing. In a shared list the task is everyone's already: the owner of the
 * list can only send a copy to someone outside it. Every change needs the server; what went wrong is said in the
 * server's words.
 */
@Composable
private fun TaskShareLine(task: Task, readOnly: Boolean) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val account by repo.account.collectAsStateWithLifecycle()
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val me = (account as? AccountState.LoggedIn)?.userId
    // In a shared list the people are with the list (`fillShareBox`): no names here, and only a copy can be sent.
    val inList = ShareRules.inSharedList(task)
    val listShare = remember(lists, task.list, inList) { if (inList) ListShare.of(lists.firstOrNull { it.shared && it.name == task.list }) else null }
    val share = remember(task.raw, inList) { if (inList) null else TaskShare.of(task) }
    val owner = share?.mine ?: true
    val names = remember(share, me) { share?.let { ShareRules.names(it, me) }.orEmpty() }
    val modes = if (inList) listOf(ShareMode.COPY) else ShareMode.entries
    var open by rememberSaveable(task.id) { mutableStateOf(false) }
    var mode by rememberSaveable(task.id) { mutableStateOf(modes.first()) }
    // The share whose end is being asked about.
    var asking by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    // Who gets a copy instead of the shared task, once that is confirmed.
    var converting by remember(task.id) { mutableStateOf<Asked?>(null) }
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

    fun invite(who: Pair<String, String>, name: String, convert: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch {
            val res = repo.sharing.invite(task.id, who, mode, convert)
            busy = false
            when (res) {
                is Invited.Done -> {
                    error = null
                    converting = null
                    open = false
                    val said = when (res.change) {
                        Invited.Change.COPY -> R.string.share_converted
                        Invited.Change.MODE -> R.string.share_changed
                        Invited.Change.SENT -> R.string.share_sent
                    }
                    context.toast(context.getString(said, name))
                }
                // Typed, so the app could not know: the server says the person is on the task, and wants a yes.
                Invited.Confirm -> {
                    error = null
                    converting = Asked(who.first, who.second, name)
                }
                is Invited.Failed -> {
                    converting = null
                    error = res.why.trouble(offline)
                }
            }
        }
    }

    // Someone who joined the shared task gets a copy of their own: first ask, as the web app does.
    fun choose(who: Pair<String, String>, id: String?, name: String) {
        val current = CopyRules.current(task, id, name)
        if (mode == ShareMode.COPY && current?.mode == ShareMode.SHARED && current.accepted) {
            error = null
            converting = Asked(who.first, who.second, name)
        } else {
            invite(who, name)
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
    val lead = when {
        names.isNotEmpty() -> R.string.add_share_set
        inList -> R.string.share_with_someone
        else -> R.string.add_share
    }
    TimelineRow(
        icon = ShareIcons.Users,
        tint = StepColors.share,
        lead = stringResource(lead),
        value = names.joinToString(", ").ifEmpty { null },
        on = share != null,
        onClick = if (editable) ({ open = !open; error = null; converting = null }) else null,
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
                    val ask = converting
                    if (ask != null) {
                        ConfirmBox(
                            title = stringResource(R.string.share_to_copy_title),
                            text = stringResource(R.string.share_to_copy_confirm, ask.name, task.title),
                            confirm = stringResource(R.string.share_to_copy_button),
                            cancel = cancel,
                            busy = busy,
                            danger = false,
                            onConfirm = { invite(ask.field to ask.value, ask.name, convert = true) },
                            onCancel = { converting = null },
                        )
                    } else {
                        ModePick(mode, modes, enabled = !busy) { mode = it; error = null }
                        // Who a tap can do something for in this form: not who has it in this form already.
                        val offer = remember(state.people, task.raw, mode, listShare) {
                            CopyRules.offer(state.people, task, mode, inList = listShare?.let { l -> l.members.map { it.userId } + l.owner.id }.orEmpty())
                        }
                        PeoplePick(
                            people = offer,
                            label = stringResource(R.string.share_to_label),
                            hint = stringResource(if (offer.isEmpty()) R.string.share_to_placeholder else R.string.share_to_placeholder_other),
                            send = stringResource(R.string.share_send),
                            busy = busy,
                            error = error,
                            onPerson = { p -> ShareRules.who(p, "")?.let { choose(it, p.id, p.name) } },
                            onTyped = { typed -> ShareRules.who(null, typed)?.let { choose(it, null, typed.trim()) } },
                        )
                    }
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
