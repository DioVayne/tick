package nl.detussenpartij.tick.core.tasklist

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlinx.coroutines.delay
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.design.mix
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

/** The task that is open beside the list, in the third column of a wide window; null where an open task lies over the list. */
val LocalSelectedTask = compositionLocalOf<String?> { null }

/** How far a subtask stands in under its parent (`--ind`). */
private val INDENT = 24.dp

/** From the edge of the card to its first part, and between the parts of a row. */
private val GAP = 6.dp

/** The tick box, and the smaller one of a subtask. */
private val BOX = 18.dp
private val BOX_SUB = 14.dp

/**
 * Where the parts of a row stand, from the left edge of the card (`.row`, `.grip`, `.check` and `ul.sub` in
 * public/style.css). In a list you can sort there is a column for the handle before the box, subtasks have theirs in
 * the same column; elsewhere the box is at the edge.
 */
private class RowPlaces(sub: Boolean, grips: Boolean, rem: Dp) {
    /** The two columns of dots: as wide as the letters "⋮⋮" are. */
    val dots = rem * 0.444f
    private val first = if (grips) dots + 26.dp else GAP + 4.dp

    /** The middle of the parent's box: the line to the subtasks runs down from there. */
    val stem = first + BOX / 2
    val box = if (sub) INDENT + first + 2.dp else first
    val boxMiddle = box + (if (sub) BOX_SUB else BOX) / 2
    val title = first + BOX + 4.dp + GAP + (if (sub) INDENT else 0.dp)

    /** The line under the title starts where its letters do; the web app is 3 dp short of that where there are handles. */
    val meta = title + (if (grips) (-1).dp else 2.dp)
}

/**
 * A task in a list, as `.row` in public/style.css. On one line: the handle to drag it by (only in a list that can be
 * sorted), the tick box, a star for a task of today, the title, how many subtasks are done, the list, the pin, and
 * Undo while the task was ticked a moment ago. All of that is centred on the title, however long it is. Under it a
 * quiet line: the time (red when it has passed), the place, the marks of features and the first line of the notes. A
 * subtask is drawn one level in, inside the card of its parent, with a line that comes down from the parent's box.
 *
 * @param grips this list can be sorted: there is room for a handle, also on a row that has none now.
 * @param grip what takes the finger on the handle; null for a row that has no handle.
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
    grips: Boolean = false,
    grip: Modifier? = null,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalTaskTexts.current
    val rem = with(LocalDensity.current) { type.rem.toDp() }
    val at = remember(row.sub, grips, rem) { RowPlaces(row.sub, grips, rem) }
    val rowPad = if (row.sub) sp.rowPad / 2 else sp.rowPad
    val open = actions.onOpen
    val tickLabel = stringResource(if (row.pending) texts.undoNamed else if (row.checked) texts.reopenNamed else texts.check, row.title)
    // Ticked a moment ago and still in its place: the colours are turned around, and a line runs out with the time for Undo.
    val turned = row.pending
    val ink = if (turned) mix(colors.text, colors.bg, 0.72f) else colors.muted
    val left = if (turned) undoLeft(row.tickedAt, row.undoStays) else null
    // The open task beside its list, with its subtasks (`li.task.sel`): a trace of the accent colour and a thin line around it.
    val chosen = LocalSelectedTask.current
    val selected = chosen != null && !turned && chosen == (if (row.sub) row.task.parentId else row.id)
    val fill = if (selected) mix(colors.fill, colors.accent, 0.08f) else colors.fill
    val branch = mix(fill, colors.muted, 0.3f)
    // With very large letters the title needs the whole line; the counter and the list then stand under it.
    val large = largeText(from = 1.4f)
    val counts = row.subTotal > 0 && !row.checked
    // The marks of features (shared with, taken on by): only those that have something to say about this task.
    val marks = if (slots.slots.isEmpty()) emptyList() else remember(slots, row.task, row.checked) { slots.slots.filter { !(it.openOnly && row.checked) && it.shows(row.task) } }
    val under = large && (counts || row.list != null)
    val hasMeta = row.time != null || row.place != null || row.wait || row.note != null || marks.isNotEmpty() || under
    // As high as the handle with its room above and below. Without a handle as high as the title, and where nothing
    // stands under it as high as a finger needs.
    val minHeight = when {
        grips -> 28.dp + rem + rowPad * 2
        // The subtasks of a completed task stand close under each other (`ul.sub`).
        row.sub && row.checked && !row.pending -> 28.dp + rowPad
        hasMeta && !row.sub -> 38.dp + rowPad * 2
        else -> maxOf(sp.touch, 38.dp + rowPad * 2)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape(row.edge))
            .background(if (turned && !row.sub) colors.text else fill)
            .then(if (selected) Modifier.edged(row.edge, colors.accent.copy(alpha = 0.45f)) else Modifier)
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
            .then(if (left == null) Modifier else Modifier.drawBehind { turnedAround(row.sub, colors.text, colors.bg, left.value) })
            .padding(bottom = if (row.sub && row.edge == Edge.Last) 2.dp else 0.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = minHeight).drawBehind { branches(row, at, branch) },
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = at.title, end = GAP, top = rowPad, bottom = rowPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (row.star) RowIcon(TickIcons.Star, colors.bell, Modifier.padding(end = 4.dp), stringResource(texts.star))
                Text(
                    text = marked(row.title, row.needle, colors.mark),
                    // The whole line, so a finger behind a short title is on the task too.
                    modifier = Modifier
                        .weight(1f)
                        .touchOfRow()
                        .heightIn(min = if (row.sub) 28.dp else 38.dp)
                        .wrapContentHeight()
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    style = if (row.sub) type.rowMeta else type.rowTitle,
                    color = if (row.checked) ink else if (row.sub) mix(colors.muted, colors.text, 0.82f) else colors.text,
                    textDecoration = if (row.checked) TextDecoration.LineThrough else null,
                )
                if (!large) {
                    if (counts) SubCount(row, Modifier.padding(start = GAP))
                    if (row.list != null) ListPill(row.list, row.listColor, turned, actions.onList, Modifier.padding(start = GAP).atMostOfRow(at.title))
                }
                if (row.pinned) PinMark(row, actions.more)
                if (row.pending) {
                    val undo = stringResource(texts.undoNamed, row.title)
                    Box(
                        modifier = Modifier
                            .padding(start = GAP)
                            .clip(TickTheme.shapes.pill)
                            .clickable(role = Role.Button) { actions.onTick(row) }
                            .semantics { contentDescription = undo }
                            .heightIn(min = 32.dp)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(texts.undo), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.bg)
                    }
                }
            }
            if (grip != null) GripDots(at, ink, grip, Modifier.matchParentSize())
            TickBox(
                checked = row.checked,
                enabled = !row.locked,
                small = row.sub,
                label = tickLabel,
                // Around the middle of the drawn box: 44 dp to touch, over the edge of the handle but never on the title,
                // which is for opening the task.
                modifier = Modifier.matchParentSize().wrapContentWidth(Alignment.Start).padding(start = (at.boxMiddle - sp.touch / 2).coerceAtLeast(0.dp)),
                width = minOf(at.boxMiddle, sp.touch / 2) + minOf(at.title - at.boxMiddle, sp.touch / 2),
                boxAt = minOf(at.boxMiddle, sp.touch / 2),
                onToggle = { actions.onTick(row) },
            )
        }
        if (hasMeta) {
            val meta = rowMetaStyle()
            FlowRow(
                modifier = Modifier
                    .pulledUp(6.dp)
                    .drawBehind { if ((row.edge == Edge.First || row.edge == Edge.Middle) && !row.coversLine(at)) stem(at.stem, branch) }
                    .padding(start = at.meta, end = 10.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (under) {
                    if (row.list != null) ListPill(row.list, row.listColor, turned, actions.onList)
                    if (counts) SubCount(row)
                }
                // A mark can read the row's task and whether the row already says it waits (LocalRowWaits).
                val draw: @Composable (TaskRowSlot) -> Unit = { mark ->
                    CompositionLocalProvider(LocalRowTask provides row.task, LocalRowWaits provides row.wait, LocalRowInk provides ink) { mark.content(row.task) }
                }
                for (mark in marks) if (mark.order < TaskRowSlot.TRIGGER) draw(mark)
                if (row.time != null) {
                    // Only a time that has passed is red; what is still to come, today or later, is as quiet as the rest.
                    val tint = if (row.timePast) colors.danger else ink
                    // Still waiting for a place or a trigger after its time: "from 18:00", not late (condall).
                    val time = if (row.wait && texts.waitFrom != 0) stringResource(texts.waitFrom, row.time) else row.time
                    MetaPart(TickIcons.Bell, if (row.late) time + " · " + stringResource(texts.late) else time, tint, meta) {
                        if (row.repeat) RowIcon(TickIcons.Repeat, tint, Modifier.padding(start = 4.dp), stringResource(texts.repeats))
                    }
                }
                // What the task still waits for after its time asks for attention: in the colour of the bell.
                val waits = if (row.wait) colors.bell else ink
                val weight = if (row.wait) FontWeight.SemiBold else null
                if (row.place != null) {
                    val name = if (row.placeMore > 0 && texts.placeMore != 0) stringResource(texts.placeMore, row.place, row.placeMore.toString()) else row.place
                    MetaPart(TickIcons.Place, if (row.wait && texts.waitPlace != 0) stringResource(texts.waitPlace, name) else name, waits, meta, weight)
                } else if (row.wait && texts.waitTrigger != 0) {
                    // Waiting without a place: then for its trigger (`wait && !t.location` in public/render.js).
                    MetaPart(EditIcons.Bolt, stringResource(texts.waitTrigger), waits, meta, weight)
                }
                for (mark in marks) if (mark.order >= TaskRowSlot.TRIGGER) draw(mark)
                if (row.note != null) Text(marked(row.note, row.needle, colors.mark), Modifier.touchOfRow(), style = meta, color = ink)
            }
        }
    }
}

/** An icon with a few words behind it, in the line under the title. */
@Composable
private fun MetaPart(icon: ImageVector, text: String, tint: Color, style: TextStyle, weight: FontWeight? = null, after: @Composable () -> Unit = {}) {
    Row(Modifier.touchOfRow(), verticalAlignment = Alignment.CenterVertically) {
        RowIcon(icon, tint, Modifier.padding(end = 3.dp))
        Text(text, Modifier.weight(1f, fill = false), style = style, color = tint, fontWeight = weight)
        after()
    }
}

/** How many subtasks are done: "12/13". */
@Composable
private fun SubCount(row: RowModel, modifier: Modifier = Modifier) {
    val progress = stringResource(LocalTaskTexts.current.subsProgress, row.subDone, row.subTotal)
    Text(
        text = "${row.subDone}/${row.subTotal}",
        style = TickTheme.type.rowSmall.copy(fontFeatureSettings = "tnum"),
        color = rowInk(),
        maxLines = 1,
        modifier = modifier.touchOfRow().semantics { contentDescription = progress },
    )
}

/** The pin of a task that stands on top; a tap lets go of it, where the row does more than tick. */
@Composable
private fun PinMark(row: RowModel, more: MoreActions?) {
    val label = stringResource(LocalTaskTexts.current.pinned)
    val tint = TickTheme.colors.muted
    if (more == null) {
        RowIcon(TickIcons.Pin, tint, Modifier.padding(start = GAP + 4.dp, end = 4.dp), label)
        return
    }
    val unpin = stringResource(LocalListTexts.current.unpin)
    Box(
        Modifier
            .padding(start = GAP)
            .clip(TickTheme.shapes.small)
            .clickable(role = Role.Button, onClickLabel = unpin) { more.onPin(row, false) }
            .semantics { contentDescription = label }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) { RowIcon(TickIcons.Pin, tint) }
}

/** The six dots a row is dragged by. Not for a screen reader: that has "Move up" and "Move down" on the row. */
@Composable
private fun GripDots(at: RowPlaces, tint: Color, grip: Modifier, modifier: Modifier) {
    val rem = with(LocalDensity.current) { TickTheme.type.rem.toDp() }
    Box(
        modifier.wrapContentWidth(Alignment.Start).fillMaxHeight().width(10.dp + at.dots + 12.dp).then(grip).drawBehind {
            val step = at.dots.toPx() / 2
            val radius = rem.toPx() * 0.055f
            for (column in 0..1) for (line in -1..1) {
                drawCircle(tint, radius, Offset(10.dp.toPx() + step * (column + 0.5f), size.height / 2 + line * rem.toPx() * 0.285f))
            }
        },
    )
}

/** [text] with every [needle] in it on a yellow ground (`<mark>`); the text itself when nothing is searched for. */
@Composable
private fun marked(text: String, needle: String, ground: Color): AnnotatedString = remember(text, needle, ground) {
    val hits = TaskSearch.hits(text, needle)
    if (hits.isEmpty()) AnnotatedString(text) else buildAnnotatedString {
        append(text)
        for (hit in hits) addStyle(SpanStyle(background = ground), hit.first, hit.last + 1)
    }
}

/** What is left of the time for Undo, 1 to 0; read it while drawing only, so the row is not composed again every frame. */
@Composable
internal fun undoLeft(at: Long, stays: Long): State<Float> {
    val clock = LocalClock.current
    val motion = LocalMotion.current
    val left = remember(at) { (at + stays - clock()).coerceIn(0, stays) }
    val bar = remember(at) { Animatable(left / stays.toFloat()) }
    if (motion) LaunchedEffect(at) { bar.animateTo(0f, tween(left.toInt(), easing = LinearEasing)) }
    return bar.asState()
}

/** The ground of a row that was ticked a moment ago (a subtask has a bar of its own in the card) and the line that runs out. */
internal fun DrawScope.turnedAround(sub: Boolean, ground: Color, line: Color, left: Float) {
    val x = if (sub) INDENT.toPx() else 0f
    if (sub) drawRoundRect(ground, Offset(x, 0f), Size(size.width - x, size.height), CornerRadius(8.dp.toPx()))
    val inset = 12.dp.toPx()
    val high = 2.dp.toPx()
    drawRoundRect(line, Offset(x + inset, size.height - 2 * high), Size((size.width - x - 2 * inset) * left, high), CornerRadius(high / 2), alpha = 0.45f)
}

/** The line from a task to its subtasks: down from under its box, and from there a branch to the box of each one, round at the last. */
private fun DrawScope.branches(row: RowModel, at: RowPlaces, color: Color) {
    val x = at.stem.toPx()
    val middle = size.height / 2
    val wide = 1.dp.toPx()
    if (!row.sub) {
        if (row.edge == Edge.First) drawLine(color, Offset(x, middle + (BOX / 2 + 3.dp).toPx()), Offset(x, size.height), wide)
        return
    }
    if (row.pending) {
        // Its dark ground lies over the line, or beside it where there are no handles.
        if (row.edge != Edge.Last && !row.coversLine(at)) stem(at.stem, color)
        return
    }
    val end = (at.box - 2.dp).toPx()
    if (row.edge != Edge.Last) {
        stem(at.stem, color)
        drawLine(color, Offset(x, middle), Offset(end, middle), wide)
        return
    }
    val round = 5.dp.toPx()
    drawLine(color, Offset(x, 0f), Offset(x, middle - round), wide)
    drawArc(color, startAngle = 180f, sweepAngle = -90f, useCenter = false, topLeft = Offset(x, middle - 2 * round), size = Size(2 * round, 2 * round), style = Stroke(wide))
    drawLine(color, Offset(x + round, middle), Offset(end, middle), wide)
}

private fun RowModel.coversLine(at: RowPlaces): Boolean = sub && pending && at.stem > INDENT

private fun DrawScope.stem(at: Dp, color: Color) = drawLine(color, Offset(at.toPx(), 0f), Offset(at.toPx(), size.height), 1.dp.toPx())

/** Stands [by] higher than its place, over the empty foot of what is above it. */
private fun Modifier.pulledUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val up = by.roundToPx()
    layout(placeable.width, (placeable.height - up).coerceAtLeast(0)) { placeable.place(0, -up) }
}

/** At most 40% of the row (`.lpill`); [before] is the part of the row before the title, which is no part of the room there is. */
private fun Modifier.atMostOfRow(before: Dp): Modifier = layout { measurable, constraints ->
    val most = ((constraints.maxWidth + before.roundToPx()) * 0.4f).toInt().coerceIn(0, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = most))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** A thin line around the card this row is a part of: the sides, and the top or the bottom where the card has them. */
internal fun Modifier.edged(edge: Edge, line: Color, width: Dp = 1.dp): Modifier = drawWithContent {
    drawContent()
    val w = width.toPx()
    val round = CARD.toPx() - w / 2
    // Where the card goes on, the line runs on outside the row, which cuts it off.
    val up = if (edge == Edge.First || edge == Edge.Only) 0f else 2 * round
    val down = if (edge == Edge.Last || edge == Edge.Only) 0f else 2 * round
    drawRoundRect(line, Offset(w / 2, w / 2 - up), Size(size.width - w, size.height - w + up + down), CornerRadius(round), style = Stroke(w))
}

internal fun cardShape(edge: Edge): Shape = when (edge) {
    Edge.Only -> RoundedCornerShape(CARD)
    Edge.First -> RoundedCornerShape(topStart = CARD, topEnd = CARD)
    Edge.Last -> RoundedCornerShape(bottomStart = CARD, bottomEnd = CARD)
    Edge.Middle -> RoundedCornerShape(0.dp)
}

/**
 * The list a task is in, in the colour of that list (`.lpill`); a tap opens the list. The pill is low, so Compose
 * takes a finger near it as well, up to 48 dp across; not on the title or another mark ([touchOfRow]).
 */
@Composable
internal fun ListPill(name: String, argb: Long?, turned: Boolean, onList: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val base = argb?.let { Color(it) } ?: colors.muted
    val label = stringResource(LocalTaskTexts.current.openList, name)
    Text(
        text = name,
        style = TickTheme.type.rowSmall,
        color = if (turned) colors.bg else mix(colors.text, base, 0.7f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(TickTheme.shapes.pill)
            .background((if (turned) colors.bg else base).copy(alpha = 0.18f))
            .then(if (onList != null) Modifier.clickable(role = Role.Button, onClickLabel = label) { onList(name) } else Modifier)
            .padding(horizontal = 8.dp, vertical = 1.dp),
    )
}

/**
 * The tick box: a rounded square that fills with the accent colour and draws its check, quickly. It shows the tick
 * the moment it is tapped, before the list has moved the row, with a light tap of the phone.
 */
@Composable
private fun TickBox(checked: Boolean, enabled: Boolean, small: Boolean, label: String, width: Dp, boxAt: Dp, onToggle: () -> Unit, modifier: Modifier = Modifier) {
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
    val side = if (small) BOX_SUB else BOX
    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(width)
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
        contentAlignment = Alignment.CenterStart,
    ) {
        TickSquare(fill, Modifier.padding(start = boxAt - side / 2).size(side).then(if (enabled) Modifier else Modifier.alpha(0.45f)))
    }
}

/** The square of a tick box: empty at a [fill] of 0, in the accent colour with its check at 1. */
@Composable
fun TickSquare(fill: Float, modifier: Modifier) {
    val shapes = TickTheme.shapes
    val border = TickTheme.colors.muted
    val accent = TickTheme.colors.accent
    Canvas(modifier) {
        // The corners and the line of the colour theme: a rounded square, or round in Retro. The small box of a
        // subtask has the same shape, smaller.
        val radius = CornerRadius(shapes.check.topStart.toPx(Size(18.dp.toPx(), 18.dp.toPx()), this) * size.width / 18.dp.toPx())
        // Whole pixels, rounded down, as a browser draws a border.
        val stroke = floor(shapes.checkBorder.toPx()).coerceAtLeast(1f)
        if (fill < 1f) {
            drawRoundRect(border, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), radius, Stroke(stroke))
        }
        if (fill > 0f) {
            drawRoundRect(accent.copy(alpha = fill), cornerRadius = radius)
            check(Color.White, fill)
        }
    }
}

/**
 * The check mark, drawn as far as [progress] (0..1): first the short stroke down, then the long one up. Where
 * `.check[aria-checked="true"]::after` (two borders of a turned rectangle) has its corners.
 */
private fun DrawScope.check(color: Color, progress: Float) {
    val a = Offset(size.width * 0.19f, size.height * 0.47f)
    val b = Offset(size.width * 0.41f, size.height * 0.69f)
    val c = Offset(size.width * 0.80f, size.height * 0.30f)
    val first = (b - a).getDistance()
    val second = (c - b).getDistance()
    val drawn = (first + second) * progress
    val width = size.width * 0.112f
    val down = (b - a) / first
    val up = (c - b) / second
    // Each stroke goes on for half its width at the corner, so that is filled.
    drawLine(color, a, a + down * (drawn.coerceAtMost(first) + width / 2), width)
    if (drawn > first) drawLine(color, b - up * (width / 2), b + up * (drawn - first), width)
}
