package nl.detussenpartij.tick.core.tasklist

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.taskedit.EditIcons

/** The marks the enabled features draw on a task row, in the line under its title. */
@Immutable
class RowSlots(val slots: List<TaskRowSlot>) {
    companion object {
        val None = RowSlots(emptyList())
    }
}

/**
 * What the rows of a list do. Make one per screen and keep it (`remember`): a row whose task did not change is then
 * not drawn again.
 *
 * @property onTick the tick box was tapped (a tick, or Undo on a row that is [RowModel.pending], or Reopen).
 * @property onOpen the row itself was tapped; null when nothing opens a task yet (the row is then not a button).
 * @property onList the list pill was tapped, with the name of the list; null when it goes nowhere.
 */
@Stable
class RowActions(
    val onTick: (RowModel) -> Unit,
    val onOpen: ((RowModel) -> Unit)? = null,
    val onList: ((String) -> Unit)? = null,
    /** What a swipe, a drag and the menu of a row do; null where rows only tick (Completed, a preview). */
    val more: MoreActions? = null,
)

/**
 * What a row does besides ticking.
 *
 * @property onDelete to the trash (a swipe to the left, or the menu).
 * @property onMove asks for another list for the task (a swipe to the right, or the menu); null when nothing draws
 *   the list picker.
 * @property onPin pins or unpins.
 * @property onPlace the task was dragged between the neighbours with these positions (null: none on that side); null
 *   on a screen whose order is not the list's own (Today, a search).
 */
@Stable
class MoreActions(
    val onDelete: (RowModel) -> Unit,
    val onMove: ((RowModel) -> Unit)? = null,
    val onPin: (RowModel, Boolean) -> Unit,
    val onPlace: ((id: String, prev: Double?, next: Double?) -> Unit)? = null,
)

private val CARD = 12.dp
private val INDENT = 24.dp

/**
 * A task in a list, as `.row` in public/style.css: the tick box, the title, under it the time (red when it has passed),
 * the repeat mark, the place, the subtask counter and the list; at the end the marks of features, the pin, and Undo
 * while the task was ticked a moment ago. A subtask is drawn one level in, inside the card of its parent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskRow(
    row: RowModel,
    actions: RowActions,
    modifier: Modifier = Modifier,
    slots: RowSlots = RowSlots.None,
    onHold: (() -> Unit)? = null,
    holdLabel: String? = null,
    more: List<CustomAccessibilityAction> = emptyList(),
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalTaskTexts.current
    val minHeight = if (row.sub) 44.dp else 52.dp
    val open = actions.onOpen
    val line = colors.text.copy(alpha = 0.16f)
    val tickLabel = stringResource(if (row.pending) texts.undoNamed else if (row.checked) texts.reopenNamed else texts.check, row.title)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape(row.edge))
            .background(colors.fill)
            .then(
                // Holding a row lifts it (to drag it, or for its menu). Without a screen to open, the row is no button.
                when {
                    open != null && onHold != null -> Modifier.combinedClickable(onLongClickLabel = holdLabel, onLongClick = onHold, onClick = { open(row) })
                    open != null -> Modifier.clickable { open(row) }
                    onHold != null -> Modifier.pointerInput(onHold) { detectTapGestures(onLongPress = { onHold() }) }
                    else -> Modifier
                },
            )
            .then(if (more.isEmpty()) Modifier else Modifier.semantics { customActions = more })
            .then(
                // The line that ties subtasks to their parent, down from the parent's tick box.
                if (!row.sub) Modifier else Modifier.drawBehind {
                    val x = INDENT.toPx()
                    drawLine(line, Offset(x, 0f), Offset(x, if (row.edge == Edge.Last) size.height / 2 else size.height), strokeWidth = 1.dp.toPx())
                },
            )
            .heightIn(min = minHeight)
            .padding(end = sp.pad),
    ) {
        if (row.sub) Spacer(Modifier.width(INDENT))
        TickBox(
            checked = row.checked,
            enabled = !row.locked,
            small = row.sub,
            label = tickLabel,
            height = minHeight,
            onToggle = { actions.onTick(row) },
        )
        if (row.star) {
            Mark(TickIcons.Star, stringResource(texts.star), colors.bell, 14.dp, Modifier.height(minHeight).padding(end = sp.tight))
        }
        Column(
            modifier = Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = sp.rowPad + sp.gap),
            verticalArrangement = Arrangement.spacedBy(sp.hair),
        ) {
            Text(
                text = row.title,
                // The whole line, so a finger behind a short title is on the task too.
                modifier = Modifier.fillMaxWidth().touchOfRow(),
                style = if (row.sub) type.meta else type.row,
                color = if (row.checked) colors.muted else colors.text,
                textDecoration = if (row.checked) TextDecoration.LineThrough else null,
                maxLines = if (largeText()) 6 else 3,
                overflow = TextOverflow.Ellipsis,
            )
            // The marks of features (shared with, taken on by): only those that have something to say about this task.
            val marks = if (slots.slots.isEmpty()) emptyList() else remember(slots, row.task, row.checked) { slots.slots.filter { !(it.openOnly && row.checked) && it.shows(row.task) } }
            if (row.time != null || row.place != null || row.subTotal > 0 || row.list != null || marks.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(sp.pad),
                    verticalArrangement = Arrangement.spacedBy(sp.hair),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (row.time != null) {
                        val tint = if (row.timePast) colors.danger else if (row.wait) colors.muted else colors.bell
                        Row(Modifier.touchOfRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Mark(TickIcons.Bell, null, tint, 13.dp)
                            // Still waiting for a place or a trigger after its time: "from 18:00", not late (condall).
                            val time = if (row.wait && texts.waitFrom != 0) stringResource(texts.waitFrom, row.time) else row.time
                            Text(
                                text = if (row.late) time + " · " + stringResource(texts.late) else time,
                                style = type.meta,
                                color = tint,
                                fontWeight = if (row.late) FontWeight.SemiBold else null,
                                maxLines = 1,
                            )
                            if (row.repeat) Mark(TickIcons.Repeat, stringResource(texts.repeats), tint, 13.dp)
                        }
                    }
                    if (row.place != null) {
                        Row(Modifier.touchOfRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Mark(TickIcons.Place, null, colors.muted, 13.dp)
                            val name = if (row.placeMore > 0 && texts.placeMore != 0) stringResource(texts.placeMore, row.place, row.placeMore.toString()) else row.place
                            val place = if (row.wait && texts.waitPlace != 0) stringResource(texts.waitPlace, name) else name
                            Text(place, style = type.meta, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = if (row.wait) 220.dp else 160.dp))
                        }
                    } else if (row.wait && texts.waitTrigger != 0) {
                        // Waiting without a place: then for its trigger (`wait && !t.location` in public/render.js).
                        Row(Modifier.touchOfRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Mark(EditIcons.Bolt, null, colors.muted, 13.dp)
                            Text(stringResource(texts.waitTrigger), style = type.meta, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Marks(marks, row, early = true)
                    if (row.subTotal > 0) {
                        val progress = stringResource(texts.subsProgress, row.subDone, row.subTotal)
                        Text(
                            text = "${row.subDone}/${row.subTotal}",
                            style = type.meta,
                            color = colors.muted,
                            modifier = Modifier.touchOfRow().semantics { contentDescription = progress },
                        )
                    }
                    if (row.list != null) ListPill(row.list, row.listColor, actions.onList)
                    Marks(marks, row, early = false)
                }
            }
        }
        if (row.pinned) {
            Mark(TickIcons.Pin, stringResource(texts.pinned), colors.muted, 16.dp, Modifier.align(Alignment.CenterVertically).padding(start = sp.tight))
        }
        if (row.pending) {
            val undo = stringResource(texts.undoNamed, row.title)
            Text(
                text = stringResource(texts.undo),
                style = type.label,
                fontWeight = FontWeight.SemiBold,
                color = colors.link,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .clip(TickTheme.shapes.control)
                    .clickable(role = Role.Button) { actions.onTick(row) }
                    .semantics { contentDescription = undo }
                    .heightIn(min = minHeight)
                    .padding(horizontal = sp.pad)
                    .padding(top = (minHeight - 20.dp) / 2),
            )
        }
    }
}

/** The marks of features that belong here in the line. A mark can read the row's task and whether the row already says it waits (LocalRowWaits). */
@Composable
private fun Marks(marks: List<TaskRowSlot>, row: RowModel, early: Boolean) {
    if (marks.none { it.early == early }) return
    CompositionLocalProvider(LocalRowTask provides row.task, LocalRowWaits provides row.wait) {
        for (mark in marks) if (mark.early == early) mark.content(row.task)
    }
}

internal fun cardShape(edge: Edge): Shape = when (edge) {
    Edge.Only -> RoundedCornerShape(CARD)
    Edge.First -> RoundedCornerShape(topStart = CARD, topEnd = CARD)
    Edge.Last -> RoundedCornerShape(bottomStart = CARD, bottomEnd = CARD)
    Edge.Middle -> RoundedCornerShape(0.dp)
}

/**
 * A small icon in a row; with [label] it is read out, without it is decoration next to a text. It grows with the text
 * size the user set on the phone, so it stays in proportion to the words next to it.
 */
@Composable
private fun Mark(icon: ImageVector, label: String?, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(size * scale))
    }
}

/**
 * The list a task is in, in the colour of that list (`.list-pill`); a tap opens the list. The pill is low, so Compose
 * takes a finger near it as well, up to 48 dp across; not on the title or another mark ([touchOfRow]).
 */
@Composable
private fun ListPill(name: String, argb: Long?, onList: ((String) -> Unit)?) {
    val colors = TickTheme.colors
    val base = argb?.let { Color(it) }
    val label = stringResource(LocalTaskTexts.current.openList, name)
    Text(
        text = name,
        style = TickTheme.type.small,
        color = if (base != null) lerp(colors.text, base, 0.7f) else colors.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 180.dp)
            .clip(TickTheme.shapes.small)
            .background((base ?: colors.muted).copy(alpha = 0.18f))
            .then(if (onList != null) Modifier.clickable(role = Role.Button, onClickLabel = label) { onList(name) } else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * The tick box: a rounded square that fills with the accent colour and draws its check, quickly. It shows the tick
 * the moment it is tapped, before the list has moved the row, with a light tap of the phone.
 */
@Composable
private fun TickBox(checked: Boolean, enabled: Boolean, small: Boolean, label: String, height: Dp, onToggle: () -> Unit) {
    val colors = TickTheme.colors
    val shapes = TickTheme.shapes
    val haptics = LocalHapticFeedback.current
    val motion = LocalMotion.current
    var tapped by remember { mutableStateOf(false) }
    if (tapped) {
        // When the tick did not go through after all, the box is empty again.
        LaunchedEffect(Unit) {
            delay(700)
            tapped = false
        }
    }
    val fill by animateFloatAsState(if (checked || tapped) 1f else 0f, if (motion) tween(140) else snap(), label = "tick")
    val border = colors.muted.copy(alpha = if (enabled) 1f else 0.4f)
    val accent = colors.accent
    val mark = colors.accentText
    Box(
        modifier = Modifier
            .width(if (small) 40.dp else 48.dp)
            .height(height)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = {
                    if (!checked) {
                        tapped = true
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                    onToggle()
                },
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(if (small) 14.dp else 18.dp)) {
            // The corners and the line of the colour theme: a rounded square, or round in Retro. The small box of a
            // subtask has the same shape, smaller.
            val radius = CornerRadius(shapes.check.topStart.toPx(Size(18.dp.toPx(), 18.dp.toPx()), this) * size.width / 18.dp.toPx())
            val stroke = shapes.checkBorder.toPx()
            if (fill < 1f) {
                drawRoundRect(border, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), radius, Stroke(stroke))
            }
            if (fill > 0f) {
                drawRoundRect(accent.copy(alpha = fill), cornerRadius = radius)
                check(mark, fill)
            }
        }
    }
}

/** The check mark, drawn as far as [progress] (0..1): first the short stroke down, then the long one up. */
private fun DrawScope.check(color: Color, progress: Float) {
    val a = Offset(size.width * 0.24f, size.height * 0.53f)
    val b = Offset(size.width * 0.43f, size.height * 0.71f)
    val c = Offset(size.width * 0.77f, size.height * 0.31f)
    val first = (b - a).getDistance()
    val second = (c - b).getDistance()
    val drawn = (first + second) * progress
    val width = size.width * 0.12f
    val p = (drawn / first).coerceAtMost(1f)
    drawLine(color, a, a + (b - a) * p, width, StrokeCap.Round)
    if (drawn > first) drawLine(color, b, b + (c - b) * ((drawn - first) / second), width, StrokeCap.Round)
}
