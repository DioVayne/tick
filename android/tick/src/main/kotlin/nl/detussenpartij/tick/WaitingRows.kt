package nl.detussenpartij.tick

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.PillButton
import nl.detussenpartij.tick.core.design.PillLook
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.LaterChoice
import nl.detussenpartij.tick.core.taskedit.LaterRefused
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.Waiting
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher

/** One thing that waits: [part] of the [choice] for [feature]. */
internal class WaitingPart(val feature: AfterCreate, val choice: LaterChoice, val part: JsonElement) {
    val key: String = feature.key(part)
    val id: String get() = choice.field + " " + key
    val withdrawn: Boolean get() = key in choice.withdrawn
}

/**
 * What waits for [task] and is shown in one place: in the block of [own] what that feature shows itself
 * ([AfterCreate.inOwnBlock]), or with null everything else. A feature that is switched off or not on this Tick (any more)
 * has no block, so what it would show there is with everything else: nothing waits unseen, and nothing is there twice.
 */
@Composable
internal fun waitingFor(task: Task, own: AfterCreate? = null): List<Pair<WaitingPart, Waiting>> {
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty()
    val parts by remember(repo, task.id, work) { repo.later.flow.map { all -> parts(all, task.id) }.flowOn(work) }.collectAsStateWithLifecycle(emptyList())
    return parts.filter { p -> own == p.feature.takeIf { it.inOwnBlock(p.part) && enabled.any { on -> on === it } } }
        .mapNotNull { p -> key(p.id) { p.feature.waiting(task, p.part)?.let { p to it } } }
}

private fun parts(all: List<LaterChoice>, task: String): List<WaitingPart> = all.filter { it.task == task }.flatMap { choice ->
    val feature = featureOf(choice.field) ?: return@flatMap emptyList()
    // Taken back before it ever went: gone, also while its file is still being cleared away.
    choice.parts.map { WaitingPart(feature, choice, it) }.filterNot { it.withdrawn && it.key !in choice.begun }
}

/**
 * The lines of [shown] ([waitingFor]) in a card: each with why it waits and a cross that takes that one thing back
 * ([AfterCreates]), and "Send again" for everything of the task.
 */
@Composable
internal fun WaitingRows(task: Task, shown: List<Pair<WaitingPart, Waiting>>) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val edit = LocalEditScope.current
    val sending by repo.later.sending.collectAsState()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    var asking by rememberSaveable(task.id) { mutableStateOf<String?>(null) }

    fun withdraw(p: WaitingPart, w: Waiting) {
        edit.launch { AfterCreates.withdraw(context.applicationContext, repo, task.id, p.feature, p.part) { Tell.show(context, context.getString(R.string.nat_later_gone, w.name)) } }
    }

    val aside = sync.aside.any { it.taskId == task.id && it.type == OpType.CREATE }
    shown.forEachIndexed { i, (p, w) ->
        key(p.id) {
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(TickTheme.colors.line))
            val trouble = p.choice.failed > 0 || p.choice.refused
            val state = when {
                p.withdrawn -> R.string.nat_later_withdrawing
                // One by one: also one that is next, or was added while others go. Not one that already failed.
                w.progress != null || (p.choice.task to p.choice.field) in sending && !(p.feature.oneByOne && trouble) -> R.string.nat_later_sending
                trouble -> R.string.nat_later_trouble
                sync.offline -> R.string.nat_later_wait_connection
                aside -> R.string.nat_later_wait_task
                p.choice.tries > 0 -> R.string.nat_later_trouble
                else -> R.string.nat_later_sending
            }
            WaitingRow(w, stringResource(state), onWithdraw = if (p.withdrawn) null else ({ if (w.only) asking = p.id else withdraw(p, w) }))
        }
    }
    // It goes by itself, but after a few failures not soon. Not while it is on its way.
    if (!sync.offline && shown.any { (p, _) -> p.choice.tries > 0 && !p.withdrawn && (p.choice.task to p.choice.field) !in sending }) AgainRow { edit.launch { AfterCreates.again(repo, task.id) } }

    val asked = shown.firstOrNull { it.first.id == asking }
    if (asked != null) {
        TimelineOverlay {
            ConfirmRemove(asked.second.name, onCancel = { asking = null }) {
                asking = null
                withdraw(asked.first, asked.second)
            }
        }
    }
}

/** What could not be done for [task]: not what it has by now after all, and nothing while it is in the trash. */
@Composable
internal fun refusedFor(task: Task): List<Pair<LaterRefused, Waiting>> {
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current
    val lines by remember(repo, task.id, work) { repo.later.refused.map { all -> all.filter { it.task == task.id } }.flowOn(work) }.collectAsStateWithLifecycle(emptyList())
    if (task.deleted) return emptyList()
    return lines.mapNotNull { line -> key(line.field, line.part) { featureOf(line.field)?.refused(task, line.part, line.name)?.let { line to it } } }
}

private fun featureOf(field: String): AfterCreate? = TickCore.setup.afterCreates().firstOrNull { it.draftField == field }

/**
 * The lines of [refusedFor], as that of a file that was refused: a warning in the words of the message about it. It waits
 * for nothing; the cross takes only the line away, and "Send again" is there where that can help.
 */
@Composable
internal fun RefusedRows(task: Task, lines: List<Pair<LaterRefused, Waiting>>) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val edit = LocalEditScope.current
    lines.forEachIndexed { i, (line, what) -> key(line.field, line.part) {
        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(TickTheme.colors.line))
        Row(Modifier.fillMaxWidth().background(TickTheme.colors.warning).padding(start = 12.dp, end = 3.dp, top = 4.dp, bottom = 8.dp)) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(what.icon, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f).padding(start = 10.dp, top = 12.dp, end = 4.dp)) {
                val why = context.why(line.why) ?: stringResource(R.string.map_something_wrong)
                Text(stringResource(R.string.att_failed, what.name, why), style = TickTheme.type.body, color = TickTheme.colors.text)
                if (line.again) {
                    val says = stringResource(R.string.nat_att_retry_named, what.name)
                    PillButton(RowButton(stringResource(R.string.nat_att_retry)) {
                        featureOf(line.field)?.let { edit.launch { AfterCreates.retry(repo, task.id, it) } }
                    }, PillLook.White, modifier = Modifier.semantics { contentDescription = says })
                }
            }
            FileButton(TickIcons.Close, stringResource(R.string.map_remove_place_label, what.name), 14.dp) {
                edit.launch { repo.sessions.work { mark -> repo.later.forget(mark, line.task, line.field) { it == line.part } } }
            }
        }
    } }
}

@Composable
private fun WaitingRow(waiting: Waiting, state: String, onWithdraw: (() -> Unit)?) {
    val colors = TickTheme.colors
    val lines = if (largeText()) 4 else 2
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = 3.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            waiting.picture?.invoke() ?: Icon(waiting.icon, contentDescription = null, tint = waiting.tint, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 4.dp).semantics(mergeDescendants = true) {}) {
            Text(waiting.name, style = TickTheme.type.row, color = colors.text, maxLines = lines, overflow = TextOverflow.Ellipsis)
            Text(state, style = TickTheme.type.meta, color = colors.muted)
            if (waiting.progress != null) {
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.accent.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxWidth(waiting.progress!!.coerceIn(0f, 1f)).height(4.dp).background(colors.accent))
                }
            }
        }
        if (onWithdraw != null) FileButton(TickIcons.Close, stringResource(R.string.nat_later_withdraw, waiting.name), 14.dp, onWithdraw)
    }
}

/** "Send again", as under a photo that was not sent. */
@Composable
private fun AgainRow(onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
    Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
        Text(stringResource(R.string.nat_att_retry), style = TickTheme.type.label, color = colors.link, fontWeight = FontWeight.SemiBold)
    }
}
