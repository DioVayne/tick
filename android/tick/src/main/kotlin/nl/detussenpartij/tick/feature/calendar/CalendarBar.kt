package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme

/** How wide the window is, as the two widths of style.css that change the Calendar (600 and 360 px). */
internal enum class CalendarWidth { Narrow, Phone, Wide }

/**
 * The top of the Calendar (`.cal-bar`): what is on the screen, ‹ and ›, "Today", and the choice Month / Agenda at the
 * end of the line. On a phone [title] has a line of its own above them; on a wide screen it stands between them. What
 * does not fit next to each other (large text) goes to a line of its own.
 */
@Composable
internal fun CalendarBar(title: String, mode: CalendarMode, width: CalendarWidth, onStep: (Int) -> Unit, onToday: () -> Unit, onMode: (CalendarMode) -> Unit, modifier: Modifier = Modifier) {
    val type = TickTheme.type
    val wide = width == CalendarWidth.Wide
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Text(
                text = title,
                style = type.heading.copy(fontSize = type.body.fontSize * 1.0625f).asWeb(),
                color = TickTheme.colors.text,
                modifier = Modifier.padding(horizontal = 4.dp).semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(if (wide) 6.dp else 4.dp)) {
                val month = mode == CalendarMode.Month
                BarButton("‹", stringResource(if (month) R.string.dp_prev else R.string.cal_prev)) { onStep(-1) }
                BarButton("›", stringResource(if (month) R.string.dp_next else R.string.cal_next)) { onStep(1) }
                BarButton(stringResource(R.string.cal_today), null, width) { onToday() }
            }
            Modes(mode, width, onMode)
        },
    ) { (name, nav, modes), constraints ->
        val room = constraints.maxWidth
        val gap = (if (wide) 6.dp else 4.dp).roundToPx()
        val loose = Constraints(maxWidth = room)
        val left = nav.measure(loose)
        val right = modes.measure(loose)
        val between = room - left.width - right.width - gap * 2
        val inline = wide && between >= name.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(160.dp.roundToPx())
        val text = name.measure(Constraints(maxWidth = if (inline) between else room))
        val top = if (inline) 0 else text.height + gap + 4.dp.roundToPx()
        val together = left.width + gap + right.width <= room
        val line = if (together) maxOf(left.height, right.height, if (inline) text.height else 0) else left.height
        layout(room, top + line + if (together) 0 else gap + right.height) {
            left.placeRelative(0, top + (line - left.height) / 2)
            right.placeRelative(room - right.width, if (together) top + (line - right.height) / 2 else top + line + gap)
            text.placeRelative(if (inline) left.width + gap else 0, if (inline) (line - text.height) / 2 else 0)
        }
    }
}

/** ‹, › or "Today" (`.cal-nav`); [label] is what a screen reader says for an arrow. */
@Composable
private fun BarButton(text: String, label: String?, width: CalendarWidth = CalendarWidth.Phone, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.control
    Box(
        modifier = Modifier
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (label != null) Modifier.clearAndSetSemantics { contentDescription = label } else Modifier)
            .heightIn(min = 44.dp)
            .widthIn(min = 44.dp)
            .padding(horizontal = if (label != null) 0.dp else if (width == CalendarWidth.Wide) 13.dp else if (width == CalendarWidth.Narrow) 9.dp else 11.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        val style = if (label != null) type.body.copy(fontSize = type.body.fontSize * 1.125f) else if (width == CalendarWidth.Narrow) type.label else type.body
        Text(text, style = style, color = colors.text, maxLines = 1)
    }
}

/** Month / Agenda, the chosen one filled (`.cal-modes`). */
@Composable
private fun Modes(mode: CalendarMode, width: CalendarWidth, onMode: (CalendarMode) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val outer = TickTheme.shapes.card
    val inner = TickTheme.shapes.control
    Row(
        modifier = Modifier.clip(outer).background(colors.fill).border(1.dp, colors.muted.copy(alpha = 0.45f), outer).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((value, name) in listOf(CalendarMode.Month to R.string.cal_month, CalendarMode.Agenda to R.string.cal_agenda)) {
            val on = value == mode
            Box(
                modifier = Modifier
                    .clip(inner)
                    .background(if (on) colors.accent else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onMode(value) }
                    .heightIn(min = 36.dp)
                    .padding(horizontal = when (width) { CalendarWidth.Wide -> 12.dp; CalendarWidth.Phone -> 10.dp; CalendarWidth.Narrow -> 8.dp }, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(name),
                    style = if (width == CalendarWidth.Narrow) type.meta else type.label,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) colors.accentText else colors.text,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Which colour is which calendar (`sourceLegend` in public/todayagenda.js); there only with two calendars or more. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Legend(keys: List<LegendKey>, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (key in keys) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(CalendarText.color(key.source, colors.accent, colors.muted)))
                Text(CalendarText.name(key.source, key.number), style = TickTheme.type.small.copy(lineHeight = TickTheme.type.body.lineHeight), color = colors.muted)
            }
        }
    }
}

/**
 * The tip for someone without a linked calendar (`linkTip` in public/calendarview.js): one quiet line under the
 * buttons. A tap opens the settings of the calendars, the cross hides it for good.
 */
@Composable
internal fun LinkTip(modifier: Modifier = Modifier, onOpen: () -> Unit, onHide: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.card
    val hide = stringResource(R.string.cal_link_tip_hide)
    Row(modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpen).heightIn(min = 46.dp).padding(start = 13.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(TickIcons.Calendar, contentDescription = null, tint = colors.link, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.cal_link_tip), style = type.row, color = colors.link, modifier = Modifier.weight(1f))
            Text("›", style = type.title.copy(fontWeight = FontWeight.Normal), color = colors.link, modifier = Modifier.clearAndSetSemantics { })
        }
        Box(
            modifier = Modifier.size(46.dp).clickable(role = Role.Button, onClick = onHide).semantics { contentDescription = hide },
            contentAlignment = Alignment.Center,
        ) {
            Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
        }
    }
}
