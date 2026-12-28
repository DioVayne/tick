package nl.detussenpartij.tick.feature.condall

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.conditions.Combo
import nl.detussenpartij.tick.core.conditions.CondRules
import nl.detussenpartij.tick.core.conditions.CondState
import nl.detussenpartij.tick.core.conditions.CondView
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.LocalTimelinePlace
import nl.detussenpartij.tick.core.taskedit.TimelineChain
import nl.detussenpartij.tick.core.taskedit.TimelineLook
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.rememberTickZone
import nl.detussenpartij.tick.core.taskedit.rememberTimelineFormats
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.triggers.TriggerRules
import nl.detussenpartij.tick.core.triggers.TriggerState
import nl.detussenpartij.tick.logic.CondWait
import nl.detussenpartij.tick.logic.Lapse
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import nl.detussenpartij.tick.why

/**
 * The chain of [task] for the detail panel (`condState` and `chain` in public/condall.js), or null when there is
 * nothing to combine: a subtask, a task of someone else, a completed one, or one kind of condition only.
 */
@Composable
internal fun condChain(task: Task, readOnly: Boolean): TimelineChain? {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val work = LocalEditScope.current
    val cond by repo.conditions.state.collectAsState(CondState.NONE)
    val triggers by repo.triggers.state.collectAsState(TriggerState.NONE)
    val reset by repo.conditions.dayReset.collectAsState(Lapse.DEFAULT_RESET)
    // `refreshCond`: asked again whenever a task opens; what the phone had shows meanwhile.
    LaunchedEffect(task.id) { repo.conditions.refresh() }
    var asking by rememberSaveable(task.id) { mutableStateOf(false) }

    val names = triggers.names(triggers.links[task.id]?.ids.orEmpty())
    val view = CondRules.view(cond, task, owner = TriggerRules.mine(task), done = readOnly, trigger = names.isNotEmpty()) ?: return null

    val config = LocalConfiguration.current
    val text = remember(context, config) { CondText(context) }
    val formats = rememberTimelineFormats(during = false)
    val zone = rememberTickZone()
    val now = Instant.ofEpochMilli(LocalClock.current())
    val place = remember(task.raw) { PlaceRules.of(task) }
    val time = task.remindAt?.let(formats.time)
    val trigger = names.takeIf { it.isNotEmpty() }?.joinToString(" " + stringResource(R.string.hatrigger_or).trim() + " ")

    // The sentence under the conditions: what will happen, a trigger that already counts, that Tick still waits,
    // and when a repeating task gives up for this time.
    val sentence = buildList {
        add(text.summary(view.kind, view.all, time, place, trigger))
        view.held?.let { held -> text.held(view, held.at?.let(formats.time).orEmpty())?.let(::add) }
        if (view.all && CondWait.waits(task.condWait, task.remindAt, now)) add(stringResource(R.string.condall_waiting))
        lapse(task, view, zone, reset)?.let { add(stringResource(R.string.condall_lapse_note, formats.time(it))) }
    }.joinToString(" ")

    val word = stringResource(if (view.all) R.string.condall_and else R.string.condall_or)
    val chain = TimelineChain(
        kind = view.kind,
        all = view.all,
        word = word,
        says = stringResource(R.string.condall_conn_label, word),
        fromLead = stringResource(R.string.condall_from),
        on = buildSet {
            if (task.location != null) add(CondRules.PLACE)
            if (names.isNotEmpty()) add(CondRules.TRIGGER)
        },
        summary = remember(sentence) { TimelineLine(id = CondRules.SUMMARY, content = { Summary(sentence) }) },
        onClick = { asking = true },
    )

    if (asking) {
        val failedText = stringResource(R.string.map_something_wrong)
        val offlineText = stringResource(R.string.map_online_only)
        TimelineOverlay {
            ModeDialog(
                view = view,
                sentence = { all -> text.summary(view.kind, all, time, place, trigger) },
                notes = listOfNotNull(
                    stringResource(R.string.condall_from_note).takeIf { time != null },
                    stringResource(R.string.condall_both_note).takeIf { view.kind == Combo.BOTH },
                ).joinToString(" "),
                onDone = { all ->
                    asking = false
                    if (all != null && all != view.all) {
                        // In the scope that outlives the panel: closing it right after "Done" still saves the choice.
                        work.launch {
                            val said = when (val res = repo.conditions.setAll(task.id, all)) {
                                is Online.Ok -> null
                                Online.Offline -> offlineText
                                is Online.Refused -> context.why(res.error) ?: failedText
                            }
                            if (said != null) Tell.show(context, said)
                        }
                    }
                },
            )
        }
    }
    return chain
}

/**
 * Q-50: when a repeating task in "all at once" that still waits lapses for this time, or null. The occurrence is the
 * later of the reminder and `repeat.at` (`chain` in condall.js).
 */
private fun lapse(task: Task, view: CondView, zone: ZoneId, reset: LocalTime): Instant? {
    if (!view.all || task.repeat == null || !task.condWait) return null
    val occurrence = listOfNotNull(task.remindAt, IsoTime.parse(task.repeat?.at)).maxOrNull() ?: return null
    return Lapse.lapseAt(occurrence, zone, reset)
}

/** The sentence as a line of the timeline (`.condall-sum`): quiet, with the bell, under the last condition. */
@Composable
private fun Summary(sentence: String) {
    val colors = TickTheme.colors
    val rail = LocalTimelinePlace.current.look == TimelineLook.Rail
    Row(Modifier.fillMaxWidth().padding(start = if (rail) 8.dp else 20.dp, end = 12.dp, top = 6.dp, bottom = 10.dp)) {
        Icon(TickIcons.Bell, contentDescription = null, tint = colors.muted, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Spacer(Modifier.width(if (rail) 14.dp else 22.dp))
        Text(sentence, style = TickTheme.type.meta, color = colors.muted, modifier = Modifier.weight(1f))
    }
}

/**
 * "When do you want a notification?" (`chooseMode`): the two ways, each with the sentence for this task. Done saves
 * (it holds for every condition of the task), Cancel and back leave everything as it was.
 *
 * @param onDone the choice (true: all at once), or null for Cancel.
 */
@Composable
private fun ModeDialog(view: CondView, sentence: (all: Boolean) -> String, notes: String, onDone: (Boolean?) -> Unit) {
    var all by rememberSaveable { mutableStateOf(view.all) }
    TickDialogInScreen(onDismiss = { onDone(null) }, title = stringResource(R.string.condall_dialog_title), text = stringResource(R.string.condall_dialog_text)) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Option(stringResource(R.string.condall_each_title), null, sentence(false), selected = !all, enabled = true) { all = false }
            Option(
                title = stringResource(R.string.condall_all_title),
                tag = stringResource(R.string.condall_tricky),
                text = sentence(true) + if (notes.isEmpty()) "" else " $notes",
                selected = all,
                // With a place the phone decides: without an app that knows it, "all" cannot be chosen (set back, it can).
                enabled = !(view.blocked && !view.all),
            ) { all = true }
        }
        if (view.blocked) Text(stringResource(R.string.condall_need_app), style = TickTheme.type.meta, color = TickTheme.colors.muted)
        DialogButton(stringResource(R.string.condall_cancel), kind = ButtonKind.Ghost) { onDone(null) }
        DialogButton(stringResource(R.string.condall_done)) { onDone(all) }
    }
}

@Composable
private fun Option(title: String, tag: String?, text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.control
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, if (selected) colors.accent else colors.line, shape)
            .background(if (selected) colors.sel else colors.card)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.muted),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = type.label, fontWeight = FontWeight.SemiBold, color = if (enabled) colors.text else colors.muted, modifier = Modifier.weight(1f, fill = false))
                if (tag != null) {
                    Text(tag, style = type.tiny, color = colors.muted, modifier = Modifier.clip(TickTheme.shapes.pill).background(colors.fill).padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
            Text(text, style = type.meta, color = colors.muted)
        }
    }
}
