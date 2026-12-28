package nl.detussenpartij.tick.feature.hatrigger

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.conditions.CondRules
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.pickers.MENU_EDGE
import nl.detussenpartij.tick.core.pickers.MENU_WINDOW
import nl.detussenpartij.tick.core.pickers.MenuCancel
import nl.detussenpartij.tick.core.pickers.MenuCheck
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.pickers.isWideWindow
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.RowAction
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.taskedit.rememberTimelineFormats
import nl.detussenpartij.tick.core.triggers.Trigger
import nl.detussenpartij.tick.core.triggers.TriggerLink
import nl.detussenpartij.tick.core.triggers.TriggerRules
import nl.detussenpartij.tick.core.triggers.TriggerState
import java.time.Instant

/**
 * The line "Notify on a Home Assistant trigger" (`haStep` in public/hatrigger.js and the step of composer.js). It
 * has no icon in the composer's row of icons, as in the web app: it appears in the timeline once you have triggers.
 */
internal val HaTriggerTimelineLine = TimelineLine(
    id = CondRules.TRIGGER,
    order = TimelineOrder.HOME_ASSISTANT,
    content = { TriggerLine() },
)

@Composable
private fun TriggerLine() {
    val scope = LocalTimelineScope.current
    val repo = LocalRepository.current
    val context = LocalContext.current
    val task = scope.task
    val state by repo.triggers.state.collectAsState(TriggerState.NONE)
    // `refreshHa`: asked again whenever a task or the composer opens; what the phone had shows meanwhile.
    LaunchedEffect(task?.id) { repo.triggers.refresh() }

    var choosing by rememberSaveable { mutableStateOf(false) }
    val failure = remember { mutableStateOf<String?>(null) }
    val failed by failure
    val formats = rememberTimelineFormats(during = false)
    // " or ": the spaces are put back here, a text of the app does not keep them at its ends.
    val or = " " + stringResource(R.string.hatrigger_or).trim() + " "

    if (task == null) {
        // The composer: the choice waits in the draft until the task exists (HaTriggerFeature.created).
        if (state.triggers.isEmpty()) return
        val ids = HaTriggerFeature.ids(scope.fields[HaTriggerFeature.DRAFT])
        val names = state.names(ids)
        TimelineRow(
            icon = EditIcons.Bolt,
            tint = StepColors.homeAssistant,
            lead = stringResource(if (names.isEmpty()) R.string.hatrigger_add else R.string.hatrigger_lead),
            value = names.takeIf { it.isNotEmpty() }?.joinToString(or),
            onClick = { choosing = true },
            onClickLabel = stringResource(R.string.hatrigger_menu),
            actions = if (names.isEmpty()) emptyList() else listOf(
                RowAction(stringResource(R.string.detail_clear), stringResource(R.string.detail_clear) + ": " + stringResource(R.string.hatrigger_menu)) { scope.put(HaTriggerFeature.DRAFT, null) },
            ),
        )
        if (choosing) {
            TimelineOverlay {
                TriggerChooser(
                    triggers = state.triggers,
                    chosen = ids,
                    failed = null,
                    time = formats.time,
                    onToggle = { next -> scope.put(HaTriggerFeature.DRAFT, if (next.isEmpty()) null else JsonArray(next.map(::JsonPrimitive))) },
                    onDismiss = { choosing = false },
                )
            }
        }
        return
    }

    // The detail panel: only your own top-level task; nothing to show without triggers.
    if (!TriggerRules.offered(task)) return
    val link = state.links[task.id]
    // What was tapped and is on its way to the server counts already, so the next tap builds on it.
    val login = repo.sessions.peek()
    val wish = TriggerWishes.of(login, task.id)
    val ids = wish?.ids ?: link?.ids.orEmpty()
    val chosen = state.chosen(ids)
    val errand = rememberErrand("hatrigger:" + task.id) { failure }
    if (chosen.isEmpty() && (scope.readOnly || state.triggers.isEmpty())) return

    // Every choice goes to the server at once, as in the web app (not through the outbox), one after another: each
    // request replaces the whole choice, so the last one to arrive has to be the last one tapped.
    fun send() {
        val sent = TriggerWishes.of(login, task.id) ?: return
        errand.run({
            repo.triggers.link(task.id, sent.ids).also {
                // What was chosen when the task was made and still waits is not what counts any more.
                if (it is Online.Ok && login != null) repo.later.drop(login, task.id, HaTriggerFeature.DRAFT)
            }
        }) { res, screen, shown ->
            if (TriggerWishes.of(login, task.id) !== sent) return@run send()
            val why = HaTriggerFeature.failure(context, res)
            if (why == null && shown) sent.saved = true else TriggerWishes.done(login, task.id)
            screen.value = why
            if (why != null && !shown) Tell.show(context.applicationContext, why)
        }
    }

    // Saved: the wish goes once the line has the server's answer to show in its place.
    if (wish != null && wish.saved) LaunchedEffect(wish, link) {
        if (link?.ids.orEmpty() != wish.ids || link?.fired != null) delay(1000)
        if (TriggerWishes.of(login, task.id) === wish) TriggerWishes.done(login, task.id)
    }

    fun save(next: List<String>) {
        TriggerWishes.wish(login, task.id, next)
        send()
    }

    val fired = wish == null && link != null && chosen.isNotEmpty() && !TriggerRules.armed(link, task)
    TimelineRow(
        icon = EditIcons.Bolt,
        tint = StepColors.homeAssistant,
        lead = stringResource(if (chosen.isEmpty()) R.string.hatrigger_add else R.string.hatrigger_lead),
        value = chosen.takeIf { it.isNotEmpty() }?.joinToString(or) { it.name },
        onClick = { choosing = true }.takeIf { !scope.readOnly },
        onClickLabel = stringResource(R.string.hatrigger_menu),
        actions = if (chosen.isEmpty() || scope.readOnly) emptyList() else listOf(
            RowAction(stringResource(R.string.detail_clear), stringResource(R.string.detail_clear) + ": " + stringResource(R.string.hatrigger_menu)) { save(emptyList()) },
        ),
        body = when {
            // "Notified Wed, 25 Nov 18:42 · Sam comes home · Notify again": the same triggers saved again set it ready.
            fired && !scope.readOnly -> ({ FiredLine(firedText(link, state, formats.time), stringResource(R.string.detail_rearm_location)) { save(ids) } })
            failed != null && !choosing -> ({ Text(failed.orEmpty(), style = TickTheme.type.meta, color = TickTheme.colors.danger, modifier = Modifier.padding(start = 46.dp).semantics { liveRegion = LiveRegionMode.Polite }) })
            else -> null
        },
        chain = CondRules.TRIGGER,
    )
    if (choosing) {
        TimelineOverlay {
            TriggerChooser(
                triggers = state.triggers,
                chosen = ids,
                failed = failed,
                time = formats.time,
                onToggle = ::save,
                onDismiss = { choosing = false },
            )
        }
    }
}

/**
 * The choice of triggers per task that was tapped and that the server has not answered for yet. It is kept for the
 * process, so it is still there when the screen is drawn again; when saving fails, the old choice shows again. It is
 * kept with the login it was made under: a shared task can be on the phone for the next person too.
 */
internal object TriggerWishes {
    class Wish(val ids: List<String>) {
        /** The server has it. */
        var saved by mutableStateOf(false)
    }

    private val wishes = mutableStateMapOf<Pair<SessionMark?, String>, Wish>()

    fun of(login: SessionMark?, taskId: String): Wish? = wishes[login to taskId]

    fun wish(login: SessionMark?, taskId: String, ids: List<String>) {
        wishes.keys.filter { it.first?.live == false }.forEach(wishes::remove)
        wishes[login to taskId] = Wish(ids)
    }

    fun done(login: SessionMark?, taskId: String) {
        wishes.remove(login to taskId)
    }
}

/** `firedText`: "Notified Wed, 25 Nov 18:42 · Sam comes home"; without a time "Already notified". */
@Composable
private fun firedText(link: TriggerLink?, state: TriggerState, time: (Instant) -> String): String {
    val at = link?.fired ?: return stringResource(R.string.detail_already_notified)
    val name = state.triggers.firstOrNull { it.id == link.by }?.name
    return if (name != null) stringResource(R.string.hatrigger_notified_by, time(at), name) else stringResource(R.string.hatrigger_notified, time(at))
}

@Composable
private fun FiredLine(text: String, button: String, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Column(Modifier.padding(start = 46.dp)) {
        Text(text, style = type.meta, color = colors.muted)
        Box(
            Modifier.clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(end = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(button, style = type.meta, color = colors.link, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * The triggers to tick on and off (`pickTriggers`): yours with when each last went off, the shared ones with whose
 * they are. Every tap gives the new choice to [onToggle] at once; "Done" and "Cancel" only close, as in the web app.
 *
 * @param failed why the last choice was not saved, shown in the chooser.
 * @param time how a moment is written.
 */
@Composable
internal fun TriggerChooser(triggers: List<Trigger>, chosen: List<String>, failed: String?, time: (Instant) -> String, onToggle: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val title = stringResource(R.string.hatrigger_menu)
    PickerFrame(title = title, onDismiss = onDismiss, wide = isWideWindow(MENU_WINDOW), edge = MENU_EDGE) {
        Text(stringResource(R.string.hatrigger_menu_hint), style = type.body, color = colors.text, modifier = Modifier.padding(bottom = 2.dp))
        for (trigger in triggers) {
            val on = trigger.id in chosen
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(TickTheme.shapes.small)
                    .background(if (on) colors.sel else colors.card)
                    .toggleable(value = on, role = Role.Checkbox) { now -> onToggle(if (now) chosen + trigger.id else chosen - trigger.id) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(EditIcons.Bolt, contentDescription = null, tint = StepColors.homeAssistant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(trigger.name, style = type.body, color = colors.text, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (on) MenuCheck()
                }
                Text(
                    text = when {
                        trigger.owner != null -> stringResource(R.string.hatrigger_from, trigger.owner.orEmpty())
                        trigger.last != null -> stringResource(R.string.hatrigger_last, trigger.last?.let(time).orEmpty())
                        else -> stringResource(R.string.hatrigger_never)
                    },
                    style = type.meta,
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 26.dp),
                )
            }
        }
        if (failed != null) {
            Text(failed, style = type.label, color = colors.danger, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        Row(
            Modifier
                .padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 4.dp)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(TickTheme.shapes.small)
                .background(colors.accent)
                .clickable(role = Role.Button, onClick = onDismiss)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(TickIcons.Done, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.hatrigger_done), style = type.body, color = colors.accentText, fontWeight = FontWeight.SemiBold)
        }
        MenuCancel(onDismiss)
    }
}
