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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.ReportThing
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sharing.AskWindow
import nl.detussenpartij.tick.core.sharing.Invited
import nl.detussenpartij.tick.core.sharing.Invitee
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.PeoplePick
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.sharing.PersonRow
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareMember
import nl.detussenpartij.tick.core.sharing.ShareMode
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.RowAction
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.taskedit.TimelineScope
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.isEmail
import nl.detussenpartij.tick.openTick
import nl.detussenpartij.tick.recipientHint
import nl.detussenpartij.tick.reportsOn
import nl.detussenpartij.tick.trouble

/** Whom a new task is shared with and how, as the composer keeps it in its draft until the task is made. */
internal object ShareDraft {
    fun of(person: Person, mode: ShareMode = ShareMode.SHARED): JsonObject = buildJsonObject { put("to_user", person.id); put("name", person.name); put("mode", mode.key) }

    fun of(typed: String, mode: ShareMode = ShareMode.SHARED): JsonObject = buildJsonObject { put("to", typed); put("name", typed); put("mode", mode.key) }

    /** What the server is told: `to_user` with an id, or `to` with the name or e-mail address that was typed. */
    fun who(draft: JsonObject): Pair<String, String>? =
        draft.text("to_user")?.let { "to_user" to it } ?: draft.text("to")?.takeIf { it.isNotBlank() }?.let { "to" to it }

    /** One task together, unless a copy was chosen (a draft from before the choice existed: together). */
    fun mode(draft: JsonObject?): ShareMode = if (draft?.text("mode") == ShareMode.COPY.key) ShareMode.COPY else ShareMode.SHARED

    /** Is [part] about [who], by id or by what was typed? */
    fun isFor(part: JsonElement, who: Invitee): Boolean = (part as? JsonObject)?.let { who(it) == who.field || it.text("name").equals(who.name, ignoreCase = true) } == true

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
    val byEmail = openTick()
    val emailNeeded = stringResource(R.string.err_share_email_needed)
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
                    hint = recipientHint(others = state.people.isNotEmpty()),
                    // Not "Save": that is the button of the composer itself, right above.
                    send = stringResource(R.string.dp_done),
                    busy = false,
                    picked = chosen,
                    email = byEmail,
                    // Said here and now, not only once the task is made (`pickShare` in public/composer.js).
                    refuse = { typed -> emailNeeded.takeIf { byEmail && !isEmail(typed) } },
                    onPerson = { scope.put(ShareFeature.DRAFT, ShareDraft.of(it, mode)); open = false },
                    onTyped = { scope.put(ShareFeature.DRAFT, ShareDraft.of(it, mode)); open = false },
                )
            }
        }),
    )
}

/** Someone the owner is asked about before they get a copy instead of the shared task. */
private data class Asked(val who: Invitee, val mode: ShareMode)

/**
 * In a task (`fillShareBox` in public/share.js): who is on it and how it stands with each, as a block of its own. A
 * tap on the line opens the share window ([ShareWindow]), where the owner invites people and chooses per invitation:
 * one task together or a copy of their own. Someone it is shared with sees the others and can stop sharing. In a
 * shared list the line says whose task it is too, but the people with their states are with the list; the task is
 * everyone's already, so only a copy can be sent. Every change needs the server; what went
 * wrong is said in the server's words.
 */
@Composable
private fun TaskShareLine(task: Task, readOnly: Boolean) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val colors = TickTheme.colors
    val state by repo.sharing.state.collectAsStateWithLifecycle(SharingState.NONE)
    val account by repo.account.collectAsStateWithLifecycle()
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val me = (account as? AccountState.LoggedIn)?.userId
    // The names always come from the task itself (`shareNames`). In a shared list only the block with the people is
    // left out, as they are with the list (`fillShareBox`), and only a copy can be sent.
    val inList = ShareRules.inSharedList(task)
    val listShare = remember(lists, task.list, inList) { if (inList) ListShare.of(lists.firstOrNull { it.shared && it.name == task.list }) else null }
    val with = remember(task.raw) { TaskShare.of(task) }
    val share = with.takeIf { !inList }
    val owner = with?.mine ?: true
    val names = remember(with, me) { with?.let { ShareRules.names(it, me) }.orEmpty() }
    val modes = if (inList) listOf(ShareMode.COPY) else ShareMode.entries
    val desk = rememberSaveable(task.id, saver = ShareDesk.Saver) { ShareDesk() }
    // The share whose end is being asked about.
    val question = rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var asking by question
    // Who gets a copy instead of the shared task, once that is confirmed.
    val copying = remember(task.id) { mutableStateOf<Asked?>(null) }
    var converting by copying
    val errand = rememberErrand("share:" + task.id) { ShareHere(desk, question, copying) }
    val busy = errand.busy
    val offline = stringResource(R.string.share_online_only)
    val cancel = stringResource(R.string.dialog_cancel)
    // A task someone else shared with you can be reported, on a Tick that has reporting (`reportableTask` in report.js).
    val reportable = share != null && !share.mine && reportsOn()
    var reporting by rememberSaveable(task.id) { mutableStateOf(false) }

    fun invite(who: Invitee, mode: ShareMode, convert: Boolean = false) = errand.run({
        val login = repo.sessions.peek()
        repo.sharing.invite(task.id, who.field, mode, convert).also {
            // That they could not be invited when the task was made is over.
            if (it is Invited.Done && login != null) repo.later.forget(login, task.id, ShareFeature.DRAFT) { part -> ShareDraft.isFor(part, who) }
        }
    }) { res, here, shown ->
        here.desk.who.error = null
        here.converting.value = null
        when (res) {
            is Invited.Done -> {
                here.desk.close()
                val said = when (res.change) {
                    Invited.Change.COPY -> R.string.share_converted
                    Invited.Change.MODE -> R.string.share_changed
                    Invited.Change.SENT -> R.string.share_sent
                }
                context.toast(context.getString(said, who.name), ok = true)
            }
            // Typed, so the app could not know: the server says the person is on the task, and wants a yes. It asks
            // when the window is opened again; nothing happened yet.
            Invited.Confirm -> here.converting.value = Asked(who, mode)
            is Invited.Failed -> {
                val why = context.trouble(res.why, offline)
                here.desk.who.error = why
                if (!shown) why?.let(context::toast)
            }
        }
    }

    fun stop(member: ShareMember) = errand.run({ repo.sharing.stop(member.shareId) }) { res, here, _ ->
        here.asking.value = null
        context.trouble(res, offline)?.let(context::toast)
    }

    val editable = owner && !readOnly
    val lead = when {
        names.isNotEmpty() -> R.string.add_share_set
        inList -> R.string.share_with_someone
        else -> R.string.add_share
    }
    // The head of the block, with what ticking means: light blue, right to the edges of the card.
    val on = share != null || names.isNotEmpty()
    val band = colors.accent.copy(alpha = 0.08f).compositeOver(colors.card)
    TimelineRow(
        icon = ShareIcons.Users,
        tint = StepColors.share,
        lead = stringResource(lead),
        value = names.joinToString(", ").ifEmpty { null },
        on = on,
        onClick = if (editable) desk::open else null,
        onClickLabel = stringResource(R.string.share_to_label),
        band = band.takeIf { on },
        body = if (share == null) null else ({
            Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.share_hint), style = TickTheme.type.meta, color = colors.muted,
                    modifier = Modifier.fillMaxWidth().background(band).padding(start = 58.dp, end = 14.dp, bottom = 12.dp),
                )
                val row = Modifier.padding(start = 12.dp, end = 14.dp)
                if (!share.mine) {
                    HorizontalDivider(thickness = 1.dp, color = colors.line)
                    PersonRow(share.owner.name, stringResource(R.string.share_owner), me = false, modifier = row)
                }
                for (member in share.members) {
                    val self = member.userId == me
                    val who = if (self) stringResource(R.string.share_you) else member.name
                    val action = stringResource(if (self) R.string.share_leave else R.string.share_remove)
                    HorizontalDivider(thickness = 1.dp, color = colors.line)
                    PersonRow(
                        name = who,
                        state = stringResource(if (member.accepted) R.string.share_accepted else R.string.share_pending),
                        me = self,
                        modifier = row,
                        action = action.takeIf { !readOnly && (owner || self) },
                        actionSays = "$who: $action",
                        enabled = !busy,
                        onAction = { asking = member.shareId },
                    )
                }
                if (reportable) {
                    val label = stringResource(R.string.report_button)
                    HorizontalDivider(thickness = 1.dp, color = colors.line)
                    BoxButton(label, { reporting = true }, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), enabled = !busy, says = "$label: ${share.owner.name}")
                }
            }
        }),
    )
    if (desk.open && editable) TimelineOverlay {
        Box(Modifier.covered(converting != null)) {
            ShareWindow(
                // In a shared list too everybody of this Tick, as on the web: also who shares the list can have a copy.
                desk, task, state.people, modes, busy,
                onSend = { who, mode, current ->
                    // Someone who joined the shared task gets a copy of their own: first ask, as the web app does.
                    if (mode == ShareMode.COPY && current?.mode == ShareMode.SHARED && current.accepted) converting = Asked(who, mode) else invite(who, mode)
                },
                onDismiss = desk::close,
            )
        }
        converting?.let { ask ->
            AskWindow(
                title = stringResource(R.string.share_to_copy_title),
                text = stringResource(R.string.share_to_copy_confirm, ask.who.name, task.title),
                confirm = stringResource(R.string.share_to_copy_button),
                cancel = cancel,
                busy = busy,
                danger = false,
                onConfirm = { invite(ask.who, ask.mode, convert = true) },
                onCancel = { converting = null },
            )
        }
    }
    share?.members?.firstOrNull { it.shareId == asking }?.let { member ->
        TimelineOverlay {
            val self = member.userId == me
            val action = stringResource(if (self) R.string.share_leave else R.string.share_remove)
            AskWindow(
                title = action,
                text = if (self) stringResource(R.string.share_leave_confirm, task.title) else stringResource(R.string.share_remove_confirm, member.name, task.title),
                confirm = action,
                cancel = cancel,
                busy = busy,
                onConfirm = { stop(member) },
                onCancel = { asking = null },
            )
        }
    }
    if (reporting && share != null) {
        TimelineOverlay {
            ReportThing(ReportTarget.task(task.id), task.title, share.owner.name, onDismiss = { reporting = false }, onDone = { reporting = false })
        }
    }
}

/** What an answer of the server changes in the line of a task: see [TaskShareLine]. */
private class ShareHere(val desk: ShareDesk, val asking: MutableState<String?>, val converting: MutableState<Asked?>)
