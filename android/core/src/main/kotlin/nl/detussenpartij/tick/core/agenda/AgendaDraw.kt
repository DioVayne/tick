package nl.detussenpartij.tick.core.agenda

import androidx.compose.runtime.Immutable
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.design.TickTypography
import nl.detussenpartij.tick.logic.WeekGrid
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The text styles in the grid (`.apick-slot`, `.apick-ev`, `.apick-tk`). */
@Immutable
internal class AgendaType(type: TickTypography) {
    val slot: TextStyle = type.small
    val strong: TextStyle = type.small.copy(fontWeight = FontWeight.SemiBold)
    val task: TextStyle = type.tiny.copy(fontStyle = FontStyle.Italic)
    val hour: TextStyle = type.tiny
    val title: TextStyle = type.tiny.copy(fontWeight = FontWeight.SemiBold, lineHeight = 1.25.em)
    val info: TextStyle = type.tiny.copy(fontStyle = FontStyle.Italic, lineHeight = 1.25.em)
    val span: TextStyle = type.tiny.copy(lineHeight = 1.25.em)
}

/** Where an appointment stands in the column of its day (px): [width] is the column's, [row] the height of a half hour. */
internal fun Density.eventRect(e: WeekGrid.Event, width: Float, row: Float): Rect {
    val room = width - 6.dp.toPx()
    val left = 3.dp.toPx() + room * e.lane / e.lanes
    val lane = room / e.lanes - 2.dp.toPx()
    // For information only: narrow, so that the free half hours under it can be read.
    val wide = if (e.appointment.info) minOf(lane, width * 0.34f) else lane
    val top = row * e.top.toFloat() + 1.dp.toPx()
    return Rect(left, top, left + wide, top + maxOf(row * e.len.toFloat() - 2.dp.toPx(), 2.dp.toPx()))
}

/** What a finger hits at [at] in the column of a day: the appointment on top there, or null. */
internal fun Density.eventAt(day: AgendaDay, at: Offset, width: Float, row: Float): WeekGrid.Event? =
    day.events.lastOrNull { it.appointment.info && eventRect(it, width, row).contains(at) } ?: day.events.lastOrNull { !it.appointment.info && eventRect(it, width, row).contains(at) }

/**
 * Draws one day: its half hours, its appointments, now, and what is picked on top of all. Everything that takes
 * measuring is done once; [now] is read while drawing, so a new minute only draws this column again.
 */
internal fun CacheDrawScope.drawDay(
    day: AgendaDay,
    first: Boolean,
    calendar: CalendarState,
    picked: Long?,
    row: Float,
    colors: AgendaColors,
    type: AgendaType,
    words: AgendaWords,
    measurer: TextMeasurer,
    now: () -> Long,
): DrawResult {
    val width = size.width
    fun text(s: String, style: TextStyle, room: Float, lines: Int = 1): TextLayoutResult =
        measurer.measure(s, style, overflow = TextOverflow.Ellipsis, softWrap = lines > 1, maxLines = lines, constraints = Constraints(maxWidth = room.roundToInt().coerceAtLeast(0)))

    val hair = 1.dp.toPx()
    val inset = 3.dp.toPx()
    val gap = 4.dp.toPx()
    val round = CornerRadius(6.dp.toPx())
    val slotWidth = width - 2 * inset

    class SlotText(val time: TextLayoutResult?, val task: TextLayoutResult?)

    val texts = day.slots.map { s ->
        val on = s.at == picked
        val time = if (s.busy != null && !on) null else text((if (s.tip && !on) "★  " else "") + words.formats.time(s.time), if (on || s.tip) type.strong else type.slot, slotWidth - 2 * gap)
        val room = slotWidth - 2 * gap - (time?.let { it.size.width + gap } ?: 0f)
        SlotText(time, s.task?.takeIf { room > 0 }?.let { text("· $it", type.task, room) })
    }

    class EventText(val event: WeekGrid.Event, val box: Rect, val title: TextLayoutResult, val span: TextLayoutResult?)

    val padTop = 2.dp.toPx()
    val padLeft = 3.dp.toPx() + 6.dp.toPx()
    val events = day.events.map { e ->
        val box = eventRect(e, width, row)
        val info = e.appointment.info
        val room = (if (info) box.width - 3.dp.toPx() - 2 * gap else box.width - padLeft - gap).coerceAtLeast(0f)
        val span = if (e.len >= 2) text(words.span(e.appointment), type.span, room) else null
        // Two lines when there is also room for the time under them, three from an hour and a half; never more than fit.
        val fit = ((box.height - 2 * padTop - (span?.size?.height ?: 0)) / with(this) { type.title.fontSize.toPx() * 1.25f }).toInt()
        val lines = if (info) 1 else (if (e.len >= 3) 3 else if (e.len >= 2) 2 else 1).coerceAtMost(maxOf(fit, 1))
        EventText(e, box, text(words.title(e.appointment), if (info) type.info else type.title, room, lines), span)
    }

    fun DrawScope.slotText(t: SlotText, top: Float, time: Color, task: Color) {
        val wide = (t.time?.size?.width ?: 0) + (t.task?.size?.width ?: 0) + if (t.time != null && t.task != null) gap else 0f
        var x = inset + (slotWidth - wide) / 2
        t.time?.let {
            drawText(it, time, Offset(x, top + (row - it.size.height) / 2))
            x += it.size.width + gap
        }
        t.task?.let { drawText(it, task, Offset(x, top + (row - it.size.height) / 2)) }
    }

    fun DrawScope.box(top: Float, fill: Color, line: Color?) {
        val at = Offset(inset, top + hair)
        val area = Size(slotWidth, row - 2 * hair)
        drawRoundRect(fill, at, area, round)
        if (line != null) drawRoundRect(line, at + Offset(hair / 2, hair / 2), Size(area.width - hair, area.height - hair), round, style = Stroke(hair))
    }

    fun DrawScope.event(t: EventText) {
        val source = calendar.sourceOf(t.event.appointment)
        val info = t.event.appointment.info
        val box = t.box
        val side = 3.dp.toPx()
        clipPath(Path().apply { addRoundRect(RoundRect(box, CornerRadius(4.dp.toPx()))) }) {
            if (info) {
                infoArea(colors.info(source), box.topLeft, box.size, side)
            } else {
                drawRect(colors.area(source), box.topLeft, box.size)
                drawRect(colors.side(source), box.topLeft, Size(side, box.height))
            }
            val x = box.left + if (info) side + gap else padLeft
            drawText(t.title, if (info) colors.muted else colors.ink, Offset(x, box.top + padTop))
            if (t.span != null) drawText(t.span, colors.muted, Offset(x, box.top + padTop + t.title.size.height))
        }
    }

    return onDrawBehind {
        val at = now()
        if (day.day.weekend) drawRect(colors.weekend)
        day.slots.forEachIndexed { i, s -> if (s.past(at)) drawRect(colors.past, Offset(0f, i * row), Size(width, row)) }
        for (i in 0 until WeekGrid.SLOTS step 2) drawRect(colors.pill, Offset(0f, i * row), Size(width, hair))
        drawRect(colors.pill, Offset.Zero, Size(hair, size.height))
        day.slots.forEachIndexed { i, s ->
            if (s.past(at) || s.at == picked) return@forEachIndexed
            val top = i * row
            when {
                s.busy != null -> slotText(texts[i], top, Color.Transparent, colors.muted)
                s.tip -> {
                    box(top, colors.tipFill, colors.tipLine)
                    slotText(texts[i], top, colors.tipText, colors.muted)
                }
                s.time.hour < 6 || s.time.hour >= 23 -> {
                    box(top, Color.Transparent, colors.nightLine)
                    slotText(texts[i], top, colors.nightText, colors.muted)
                }
                else -> {
                    box(top, colors.freeFill, colors.freeLine)
                    slotText(texts[i], top, colors.freeText, colors.muted)
                }
            }
        }
        for (e in events) if (!e.event.appointment.info) event(e)
        if (first) {
            val y = WeekGrid.rowOf(at, day.day, words.zone).toFloat() * row
            drawRect(colors.now, Offset(0f, y - hair), Size(width, 2 * hair))
            drawCircle(colors.now, 4.dp.toPx(), Offset(inset, y))
        }
        for (e in events) if (e.event.appointment.info) event(e)
        // What is picked lies on top of everything, also of an appointment.
        day.slots.forEachIndexed { i, s ->
            if (s.at != picked || s.past(at)) return@forEachIndexed
            box(i * row, colors.accent, null)
            slotText(texts[i], i * row, colors.accentText, colors.accentText)
        }
    }
}

/** Draws the hours at the side, each at its line. */
internal fun CacheDrawScope.drawHours(row: Float, colors: AgendaColors, type: AgendaType, words: AgendaWords, measurer: TextMeasurer): DrawResult {
    val hours = (0 until WeekGrid.SLOTS step 2).map { measurer.measure(words.formats.time(WeekGrid.timeOf(it)), type.hour, softWrap = false, maxLines = 1) }
    return onDrawBehind {
        hours.forEachIndexed { i, t ->
            val y = if (i == 0) 2.dp.toPx() else i * 2 * row - t.size.height / 2f
            drawText(t, colors.muted, Offset(size.width - 6.dp.toPx() - t.size.width, y))
        }
    }
}

/** An appointment for information only ([AgendaColors.info]): stripes you look through, and a broken line of [side] px at the side (`.apick-ev.info`). */
fun DrawScope.infoArea(color: Color, at: Offset, area: Size, side: Float) {
    val shade = color.copy(alpha = 0.16f)
    val step = 10.dp.toPx() / sqrt(2f)
    drawRect(
        Brush.linearGradient(0f to shade, 0.5f to shade, 0.5f to Color.Transparent, 1f to Color.Transparent, start = at, end = at + Offset(step, step), tileMode = TileMode.Repeated),
        at, area,
    )
    drawLine(color, at + Offset(side / 2, 0f), at + Offset(side / 2, area.height), side, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * side, side)))
}
