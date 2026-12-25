package nl.detussenpartij.tick.core.taskedit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.conditions.Combo
import nl.detussenpartij.tick.core.conditions.CondRules
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.model.Task

/**
 * How the conditions of the task in the detail panel are tied together ("combining conditions", `chain` in
 * public/condall.js): the word "or" or "and" above every condition that follows another one, a sentence under the
 * conditions that says what will happen, and what is not a condition moved below that. The feature that knows the
 * choice ([ChainsTimeline]) makes one; the panel applies it to its lines.
 *
 * @property kind which conditions the task combines.
 * @property all "all at once": the time then reads [fromLead] ("From") and "Remind me in 1 hour" is not offered.
 * @property word the connecting word, and [says] what a screen reader says for its button.
 * @property on the lines of features that have something chosen, by their id (`place`, `hatrigger`).
 * @property summary the sentence, drawn as a line of its own.
 * @property onClick a tap on a connecting word: the question "When do you want a notification?".
 */
class TimelineChain(
    val kind: Combo,
    val all: Boolean,
    val word: String,
    val says: String,
    val fromLead: String,
    val on: Set<String>,
    val summary: TimelineLine,
    val onClick: () -> Unit,
) {
    /** The built-in lines as they read under this choice. */
    fun steps(steps: List<Step>): List<Step> =
        if (!all) steps else steps.map { if (it.kind == Step.WHEN && it.on) it.copy(lead = fromLead, pills = emptyList()) else it }

    /** The lines in the order of the chain, and which of them get the word above; null leaves the timeline as it is. */
    fun arrange(entries: List<TimelineEntry>): Pair<List<TimelineEntry>, Set<String>>? {
        val byId = entries.associateBy { it.id }
        val filled = on + entries.filterIsInstance<TimelineEntry.Built>().filter { it.step.on }.map { it.step.kind }
        val chained = CondRules.chain(entries.map { it.id }, filled, kind) ?: return null
        val sum = TimelineEntry.Added(summary)
        return chained.order.map { if (it == CondRules.SUMMARY) sum else byId.getValue(it) } to chained.linked
    }
}

/** The name the rules of the chain know a line by: the kind of a built-in line, the id of a feature's line. */
val TimelineEntry.id: String
    get() = when (this) {
        is TimelineEntry.Built -> step.kind
        is TimelineEntry.Added -> line.id
    }

/**
 * A feature whose object implements this next to `Feature` ties the conditions of a task together in the detail
 * panel. Only one enabled feature should; the panel takes the first.
 */
interface ChainsTimeline {
    /** The chain of [task], or null when there is nothing to choose. Called in the panel's own composition. */
    @Composable
    fun chain(task: Task, readOnly: Boolean): TimelineChain?
}

/** The connecting word of the chain a line stands in, when it gets one above it. */
class ChainWord(val word: String, val says: String, val all: Boolean, val linked: Set<String>, val onClick: () -> Unit)

val LocalChainWord = compositionLocalOf<ChainWord?> { null }

/**
 * The connecting word above a line (`.condall-conn`): a small pill under the icons, a button with room for a finger.
 * "and" stands out in the accent colour, "or" is quiet.
 */
@Composable
internal fun ChainWordRow(chain: ChainWord) {
    val colors = TickTheme.colors
    val tint = if (chain.all) colors.accent else colors.muted
    Box(
        Modifier
            .padding(start = 4.dp)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(TickTheme.shapes.control)
            .clickable(role = Role.Button, onClick = chain.onClick)
            .semantics { contentDescription = chain.says },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(TickTheme.shapes.pill)
                .background(tint.copy(alpha = if (chain.all) 0.14f else 0.1f).compositeOver(colors.card))
                .border(1.dp, tint.copy(alpha = 0.5f), TickTheme.shapes.pill)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(chain.word, style = TickTheme.type.meta, color = if (chain.all) colors.accent else colors.text, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
