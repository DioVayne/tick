package nl.detussenpartij.tick.feature.makesmaller

import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.PillButton
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.StepRows
import nl.detussenpartij.tick.aiTrouble
import nl.detussenpartij.tick.core.ai.Split
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.taskedit.rememberTaskEdits
import nl.detussenpartij.tick.rememberSplit

/** Which question is open: none, "Splitting…", or the steps to choose from. */
internal enum class Asking { NO, WAITING, STEPS }

/**
 * The button "Split with AI" and its question (`openSmaller` and `preview` in public/makesmaller.js).
 *
 * The answer belongs to the task, not to this screen: closed while the AI was thinking, or going back from the steps,
 * the next tap shows them again as they were left, and asks the AI nothing. Cancel under the steps throws them away.
 */
@Composable
internal fun SplitButton(task: Task) {
    val context = LocalContext.current
    val help = LocalRepository.current.ai
    val edits = rememberTaskEdits()
    val question: MutableState<Asking> = rememberSaveable(task.id) { mutableStateOf(Asking.NO) }
    var open by question
    val split = rememberSplit(help, task.id)
    val errand = rememberErrand("split:${task.id}") { question }

    // The system stopped the app while the AI was thinking: there is nobody to wait for.
    LaunchedEffect(open, errand.busy) { if (open == Asking.WAITING && !errand.busy) open = if (split != null) Asking.STEPS else Asking.NO }
    // The steps went (another login, or they were used elsewhere).
    LaunchedEffect(open, split == null) { if (open == Asking.STEPS && split == null) open = Asking.NO }

    Pill {
        // Steps for the title it has now, thought of before and neither used nor thrown away.
        open = if (split != null && split.title == task.title && split.steps.isNotEmpty() && !errand.busy) Asking.STEPS else Asking.WAITING
        if (open == Asking.WAITING && !errand.busy) {
            errand.run({ help.split(task.id) }) { res, here, shown ->
                // Closed meanwhile: the steps wait for the next tap, and what went wrong is no news any more.
                if (!shown || here.value != Asking.WAITING) return@run
                here.value = if (res is Online.Ok) Asking.STEPS else Asking.NO
                if (res !is Online.Ok) Tell.show(context.applicationContext, context.aiTrouble(res, R.string.smaller_offline))
            }
        }
    }

    when (open) {
        Asking.NO -> Unit
        Asking.WAITING -> TimelineOverlay { Working { open = Asking.NO } }
        Asking.STEPS -> if (split != null) TimelineOverlay {
            Steps(
                title = task.title,
                split = split,
                onChange = { help.keepSplit(task.id, it) },
                onClose = { open = Asking.NO },
                onCancel = {
                    help.keepSplit(task.id, null)
                    open = Asking.NO
                },
                onAdd = add@{
                    // Two quick taps are one.
                    if (open != Asking.STEPS) return@add
                    edits.addSubtasks(task, split.chosen) { added ->
                        if (added.isNotEmpty()) Toast.makeText(context.applicationContext, context.getString(R.string.smaller_added, added.size), Toast.LENGTH_SHORT).show()
                    }
                    help.keepSplit(task.id, null)
                    open = Asking.NO
                },
            )
        }
    }
}

/** `.smaller-btn`: a small pill at the end of the heading, 48 dp to tap. */
@Composable
private fun Pill(onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.pill
    val hint = stringResource(R.string.smaller_button_hint)
    Box(
        Modifier.clip(shape).clickable(role = Role.Button, onClickLabel = hint, onClick = onClick).heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.clip(shape).border(1.dp, colors.line, shape).heightIn(min = 32.dp).padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(TickIcons.Blocks, contentDescription = null, tint = colors.link, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.smaller_button), style = TickTheme.type.meta, fontWeight = FontWeight.SemiBold, color = colors.link)
        }
    }
}

/** "Splitting…": the AI is thinking. */
@Composable
internal fun Working(onClose: () -> Unit) {
    val title = stringResource(R.string.smaller_working)
    TickDialogInScreen(onDismiss = onClose, title = title) {
        Text(
            stringResource(R.string.smaller_working_text), style = TickTheme.type.body, color = TickTheme.colors.muted,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Buttons { PillButton(stringResource(R.string.dialog_cancel), TickTheme.colors.danger, onClick = onClose) }
    }
}

/** "Add these steps as subtasks?": the steps to change or leave out. Nothing is in the task before Add. */
@Composable
internal fun Steps(title: String, split: Split, onChange: (Split) -> Unit, onClose: () -> Unit, onCancel: () -> Unit, onAdd: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val none = split.steps.isEmpty()
    TickDialogInScreen(onDismiss = if (none) onCancel else onClose, title = stringResource(if (none) R.string.smaller_none else R.string.smaller_preview)) {
        Text(title, style = type.body, fontWeight = FontWeight.SemiBold, color = colors.text)
        if (!none) {
            Text(stringResource(R.string.smaller_intro), style = type.meta, color = colors.muted)
            StepRows(split, onChange = onChange)
        }
        split.left?.let { Text(stringResource(R.string.ai_left_pct, it), style = type.meta, color = colors.muted) }
        Buttons {
            PillButton(stringResource(R.string.dialog_cancel), colors.danger, onClick = onCancel)
            if (!none) PillButton(stringResource(R.string.smaller_add), colors.bg, fill = colors.ok, enabled = split.chosen.isNotEmpty(), onClick = onAdd)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Buttons(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
