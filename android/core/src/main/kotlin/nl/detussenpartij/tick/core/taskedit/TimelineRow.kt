package nl.detussenpartij.tick.core.taskedit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.model.Task

/**
 * How the timeline is drawn where a line stands: in the composer a rail (round dots joined by a line, as the card of
 * the web app), in the detail panel a card with a row per line (a tile with the icon, hairlines between the rows).
 */
enum class TimelineLook { Rail, Card }

/** Where a line is in its timeline; the timeline sets it around each line. */
data class TimelinePlace(val look: TimelineLook = TimelineLook.Rail, val first: Boolean = true, val last: Boolean = true)

val LocalTimelinePlace = compositionLocalOf { TimelinePlace() }

/**
 * What a line of a feature can read and change.
 *
 * @property task the task that is open, or null in the composer (the task does not exist yet).
 * @property fields in the composer: what lines of features have put on the new task so far.
 * @property readOnly the task is completed or in the trash: show, do not change.
 * @property list the list the task is in, or will be in (the composer).
 * @property put sets a field of the task by the name the server knows (`location`, …); null takes it away. In the
 *   composer the task gets it when it is made, in the detail panel the change is sent at once.
 * @property putAll as [put], for fields that belong together: in the detail panel one change.
 */
class TimelineScope(
    val task: Task? = null,
    val fields: Map<String, JsonElement> = emptyMap(),
    val readOnly: Boolean = false,
    val put: (field: String, value: JsonElement?) -> Unit = { _, _ -> },
    val list: String = task?.list ?: Task.INBOX,
    val putAll: (fields: Map<String, JsonElement?>) -> Unit = { all -> all.forEach { (field, value) -> put(field, value) } },
)

val LocalTimelineScope = compositionLocalOf { TimelineScope() }

/** A button of a [TimelineRow]. */
class RowAction(val label: String, val says: String = label, val icon: ImageVector? = null, val onClick: () -> Unit)

/**
 * One line of the timeline: the icon in the colour of the line, the sentence, and its buttons. Built-in lines and the
 * lines of features draw themselves with this, so they look the same; the look follows where the line stands
 * ([LocalTimelinePlace]).
 *
 * @param tint the colour of the line ([StepColors]): of the icon and the value once something is chosen ([on]).
 * @param lead the quiet words in front ("Remind me"); may be empty when [value] says it all.
 * @param value what was chosen; it stands out.
 * @param note small print behind the value ("from your text").
 * @param past the value is a time that has gone by: red.
 * @param plain the value is not coloured (the list, the notes).
 * @param stack in a card: the value on a line of its own under the lead.
 * @param onClick a tap on the line; null for a line that only tells.
 * @param actions buttons at the end of the line (Clear).
 * @param pills buttons on their own line under the sentence ("Remind me in 1 hour").
 * @param body what stands under the line while it is being filled in (the field for the notes).
 * @param chain the id of the line for "combining conditions" (`place`, `hatrigger`): when the conditions of the
 *   task are tied together and this line follows another one, the connecting word stands above it ([LocalChainWord]).
 * @param band colours the line itself, with [body] under it over the whole width ("Together with" in the panel); null for none.
 */
@Composable
fun TimelineRow(
    icon: ImageVector,
    tint: Color,
    lead: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    note: String? = null,
    on: Boolean = value != null,
    past: Boolean = false,
    plain: Boolean = false,
    stack: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    actions: List<RowAction> = emptyList(),
    pills: List<RowAction> = emptyList(),
    body: (@Composable () -> Unit)? = null,
    chain: String? = null,
    band: Color? = null,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val place = LocalTimelinePlace.current
    val word = LocalChainWord.current?.takeIf { chain != null && chain in it.linked }
    val rail = place.look == TimelineLook.Rail
    // A line is quiet until something is chosen (`.step` and `.step.on` in style.css); the value then stands out in the
    // colour of the line, a little darker so it reads well (`color-mix(in srgb, var(--c) 70%, var(--text))`).
    val quiet = if (on) colors.text else colors.muted
    val valueColor = when {
        past -> colors.danger
        plain || !on -> quiet
        else -> lerp(colors.text, tint, 0.7f)
    }
    val sentence = buildAnnotatedString {
        if (lead.isNotEmpty()) withStyle(SpanStyle(color = quiet)) { append(lead) }
        if (value != null) {
            if (lead.isNotEmpty()) append(if (stack) "\n" else " ")
            withStyle(SpanStyle(color = valueColor, fontWeight = if (plain) FontWeight.Medium else FontWeight.SemiBold)) { append(value) }
        }
        if (note != null) withStyle(SpanStyle(color = colors.muted, fontSize = type.meta.fontSize)) { append(" · $note") }
    }
    val spoken = listOfNotNull(lead.takeIf { it.isNotEmpty() }, value, note).joinToString(" ")
    Column(modifier.fillMaxWidth()) {
        if (word != null) ChainWordRow(word)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .then(if (band != null) Modifier.background(band) else Modifier)
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else Modifier)
                .heightIn(min = if (rail) RAIL_ROW else 50.dp)
                .padding(start = if (rail) 0.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (rail) Dot(icon, tint, on, place) else Tile(icon, tint, on)
            Text(
                sentence,
                style = type.row,
                maxLines = (if (stack) 3 else 2) + (if (largeText()) 2 else 0),
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = if (rail) 12.dp else 14.dp, top = 6.dp, bottom = 6.dp).semantics { contentDescription = spoken },
            )
            for (action in actions) ActionButton(action, rail)
        }
        if (pills.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().railOn(rail && !place.last).padding(start = if (rail) RAIL_TEXT else 58.dp, end = 8.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (pill in pills) Pill(pill, tint)
            }
        }
        if (body != null) Box(if (band != null) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().railOn(rail && !place.last).padding(start = if (rail) RAIL_TEXT else 12.dp, end = if (rail) 0.dp else 12.dp, bottom = 8.dp)) { body() }
    }
}

/** A built-in [Step] as a [TimelineRow]; [onAction] gets the id of the button that was tapped ([StepAction]). */
@Composable
fun StepRow(
    step: Step,
    onClick: () -> Unit,
    onAction: (id: String) -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    body: (@Composable () -> Unit)? = null,
) {
    TimelineRow(
        icon = stepIcon(step.kind),
        tint = StepColors.of(step.kind),
        lead = step.lead,
        modifier = modifier,
        value = step.value,
        note = step.note,
        on = step.on,
        past = step.past,
        plain = step.kind == Step.LIST || step.kind == Step.NOTES,
        stack = step.kind == Step.WHEN && LocalTimelinePlace.current.look == TimelineLook.Card,
        onClick = onClick.takeIf { step.opens },
        onClickLabel = onClickLabel,
        actions = step.actions.map { a -> RowAction(a.label, a.says) { onAction(a.id) } },
        pills = step.pills.map { a -> RowAction(a.label, a.says, icon = EditIcons.Clock.takeIf { a.id == StepAction.SNOOZE }) { onAction(a.id) } },
        body = body,
    )
}

/**
 * The lines of a timeline under each other, each told where it stands. In a card ([TimelineLook.Card]) a hairline
 * separates the rows; on a rail the dots are joined.
 *
 * @param id what line stands at an index, so a line keeps what it remembers (an open chooser, a question that is
 *   being asked) when the lines around it come, go or change places.
 */
@Composable
fun TimelineColumn(look: TimelineLook, count: Int, modifier: Modifier = Modifier, id: (index: Int) -> Any = { it }, line: @Composable (index: Int) -> Unit) {
    val colors = TickTheme.colors
    Column(modifier.fillMaxWidth()) {
        for (i in 0 until count) {
            key(id(i)) {
                if (look == TimelineLook.Card && i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                CompositionLocalProvider(LocalTimelinePlace provides TimelinePlace(look, first = i == 0, last = i == count - 1)) { line(i) }
            }
        }
    }
}

/** A line of the rail is as high as in the web app (`.step-head`); the lines touch, so a finger has no more than this. */
private val RAIL_ROW = 44.dp

/** Where the words of a line on the rail start: behind the dot (`.step-body`). */
private val RAIL_TEXT = 40.dp

/** The line that joins the dots (`.step::after`): the grey of the words, so that it is seen on the card. */
@Composable
private fun railColor(): Color = TickTheme.colors.muted.copy(alpha = 0.55f)

/** The line of the rail goes on beside what stands under a sentence. */
@Composable
private fun Modifier.railOn(on: Boolean): Modifier {
    if (!on) return this
    val color = railColor()
    return drawBehind { drawRect(color, Offset(13.dp.toPx(), 0f), Size(2.dp.toPx(), size.height)) }
}

/** The dot of a line on the rail (`.step-dot`): 28 dp round, joined to its neighbours by a line. */
@Composable
private fun Dot(icon: ImageVector, tint: Color, on: Boolean, place: TimelinePlace) {
    val colors = TickTheme.colors
    val line = railColor()
    Box(Modifier.width(28.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).width(2.dp).background(if (place.first) Color.Transparent else line))
            Box(Modifier.size(28.dp))
            Box(Modifier.weight(1f).width(2.dp).background(if (place.last) Color.Transparent else line))
        }
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (on) tint.copy(alpha = 0.2f).compositeOver(colors.card) else colors.card)
                .border(1.5.dp, if (on) tint else colors.muted.copy(alpha = 0.75f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (on) tint else colors.muted, modifier = Modifier.size(16.dp))
        }
    }
}

/** The tile of a row in a card (`.rstep .step-dot` on a phone): 32 dp with rounded corners. */
@Composable
private fun Tile(icon: ImageVector, tint: Color, on: Boolean) {
    val colors = TickTheme.colors
    val color = if (on) tint else colors.muted
    Box(
        Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(color.copy(alpha = if (on) 0.2f else 0.18f).compositeOver(colors.card)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(17.dp))
    }
}

/** A quiet text button at the end of a line (Clear, Ignore), with room for a finger; on the [rail] as high as its line. */
@Composable
private fun ActionButton(action: RowAction, rail: Boolean) {
    val colors = TickTheme.colors
    Box(
        Modifier
            .heightIn(min = if (rail) RAIL_ROW else 48.dp)
            .clip(TickTheme.shapes.control)
            .clickable(role = Role.Button, onClick = action.onClick)
            .padding(horizontal = if (rail) 8.dp else 12.dp)
            .semantics { contentDescription = action.says },
        contentAlignment = Alignment.Center,
    ) {
        Text(action.label, style = if (rail) TickTheme.type.label else TickTheme.type.meta, color = colors.muted, maxLines = 1)
    }
}

/**
 * A button as a pill under a line ("Remind me in 1 hour"), in the colour of the line (`.step-pill-in`). The pill is
 * what shows; the button around it has room for a finger.
 */
@Composable
private fun Pill(action: RowAction, tint: Color) {
    val colors = TickTheme.colors
    val ink = lerp(colors.text, tint, 0.6f)
    Box(Modifier.heightIn(min = 48.dp).clip(TickTheme.shapes.pill).clickable(role = Role.Button, onClick = action.onClick), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(TickTheme.shapes.pill)
                .background(tint.copy(alpha = 0.1f).compositeOver(colors.card))
                .border(1.dp, tint.copy(alpha = 0.45f), TickTheme.shapes.pill)
                .padding(start = 11.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (action.icon != null) Icon(action.icon, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
            Text(action.label, style = TickTheme.type.meta, color = ink, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
