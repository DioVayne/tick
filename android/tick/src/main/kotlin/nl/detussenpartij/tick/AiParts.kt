package nl.detussenpartij.tick

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.ai.AiHelp
import nl.detussenpartij.tick.core.ai.Split
import nl.detussenpartij.tick.core.ai.SplitStep
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.taskedit.ComposerRules
import nl.detussenpartij.tick.logic.TextCut

/*
 * What the features that let the AI help have in common (`makesmaller` and `aimanager`): the steps it thought of, as
 * something to change before they are added, and what to say when it did not work.
 */

/** Why the AI did not help (`errorText(data, t('err.ai_failed'))`): in the app's own language when it knows the reason. */
internal fun Context.aiTrouble(res: Online, offline: Int): String = when (res) {
    Online.Offline -> getString(offline)
    is Online.Refused -> when (res.key) {
        "err.ai_limit" -> getString(R.string.err_ai_limit)
        "err.ai_quota" -> getString(R.string.err_ai_quota)
        "err.ai_failed" -> getString(R.string.err_ai_failed)
        "err.smaller_done" -> getString(R.string.err_smaller_done)
        TickRepository.CHANGE_WAITS -> getString(R.string.nat_change_waits)
        else -> res.message?.takeIf { it.isNotBlank() } ?: getString(R.string.err_ai_failed)
    }
    is Online.Ok -> ""
}

/** Keeps the steps when the system stops the app: the title they were made for, what is left, and each step with its tick. */
private val SplitSaver: Saver<Split?, Any> = Saver(
    save = { split -> split?.let { s -> ArrayList<Any>().apply { add(s.title); add(s.left ?: -1); for (step in s.steps) { add(step.text); add(step.on) } } } },
    restore = { saved ->
        val all = saved as List<*>
        Split(all[0] as String, all.drop(2).chunked(2) { SplitStep(it[0] as String, it[1] as Boolean) }, (all[1] as Int).takeIf { it >= 0 })
    },
)

/**
 * The steps the AI thought of for this task and what was changed in them, or null. They are kept with the login
 * ([AiHelp.splits]), so a rotation and closing the screen do not touch them; here also when the system stops the app.
 */
@Composable
internal fun rememberSplit(help: AiHelp, taskId: String): Split? {
    var saved by rememberSaveable(taskId, stateSaver = SplitSaver) { mutableStateOf<Split?>(null) }
    remember(help, taskId) { saved?.takeIf { taskId !in help.splits.value }?.let { help.keepSplit(taskId, it) } }
    val all by help.splits.collectAsState()
    val now = all[taskId]
    SideEffect { if (saved != now) saved = now }
    return now
}

/**
 * The steps to choose from (`.smaller-list`, `.aim-steps`): each can be changed or left out. The first is the smallest
 * and stands out; [first] is what is said under it. [tick]: the colour of the ticked boxes.
 */
@Composable
internal fun StepRows(split: Split, first: String? = null, tick: Color = TickTheme.colors.accent, onChange: (Split) -> Unit) {
    val colors = TickTheme.colors
    // In the window of "Split with AI" the steps are the lines of a list (`.smaller-step`); in a round they stand apart.
    val list = first == null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (list) 0.dp else 8.dp)) {
        split.steps.forEachIndexed { i, step ->
            key(split.nr, i) {
                if (list) HorizontalDivider(thickness = 1.dp, color = colors.line)
                StepRow(i, step, first.takeIf { i == 0 }, tick, list, border = if (i == 0) lerp(colors.line, colors.ok, 0.55f) else colors.line) { changed ->
                    onChange(split.copy(steps = split.steps.mapIndexed { at, old -> if (at == i) changed else old }))
                }
            }
        }
    }
}

@Composable
private fun StepRow(i: Int, step: SplitStep, under: String?, tick: Color, list: Boolean, border: Color, onChange: (SplitStep) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val keep = stringResource(R.string.smaller_keep)
    val label = stringResource(R.string.smaller_step, i + 1)
    // What the keyboard writes in is of this row alone; every letter is passed on.
    var text by remember { mutableStateOf(step.text) }
    val shape = if (list) TickTheme.shapes.small else TickTheme.shapes.control
    Row(verticalAlignment = Alignment.CenterVertically) {
        // In the list the box begins at the edge; a finger has the 48 dp around it.
        Box(
            (if (list) Modifier.size(28.dp, 45.dp) else Modifier.size(48.dp)).toggleable(value = step.on, role = Role.Checkbox) { onChange(SplitStep(text, it)) }.semantics { contentDescription = "$keep: $label" },
            contentAlignment = if (list) Alignment.CenterStart else Alignment.Center,
        ) {
            Checkbox(step.on, onCheckedChange = null, modifier = if (list) Modifier.offset(x = (-2).dp) else Modifier, colors = CheckboxDefaults.colors(checkedColor = tick, checkmarkColor = colors.accentText.takeIf { tick == colors.accent } ?: colors.bg, uncheckedColor = colors.muted))
        }
        Column(
            Modifier.weight(1f).then(if (list) Modifier.padding(vertical = 6.dp) else Modifier).clip(shape).background(colors.bg)
                .border(if (i == 0 && !list) 1.5.dp else 1.dp, border, shape).padding(horizontal = if (list) 9.dp else 10.dp, vertical = if (list) 6.dp else 8.dp),
        ) {
            BasicTextField(
                value = text,
                onValueChange = {
                    text = TextCut.to(it.replace('\n', ' '), ComposerRules.MAX_TITLE)
                    onChange(SplitStep(text, step.on))
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = if (list) 20.dp else 32.dp).semantics { contentDescription = label },
                textStyle = type.body.copy(color = if (step.on) colors.text else colors.muted, fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { field() } },
            )
            if (under != null) Text(under, style = type.meta, fontWeight = FontWeight.SemiBold, color = colors.ok)
        }
    }
}

/** A round button with a word: filled in [fill], or with only a line around it in the colour of the word. */
@Composable
internal fun PillButton(label: String, ink: Color, modifier: Modifier = Modifier, fill: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = TickTheme.shapes.pill
    val fade = if (enabled) 1f else 0.5f
    Box(
        // Looks 40 dp high as in the web app; a finger has the 48 dp around it.
        modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .then(if (fill != null) Modifier.background(fill.copy(alpha = fade)) else Modifier.border(1.dp, ink.copy(alpha = 0.45f), shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.body, fontWeight = if (fill != null) FontWeight.SemiBold else FontWeight.Normal, color = ink, textAlign = TextAlign.Center)
    }
}
