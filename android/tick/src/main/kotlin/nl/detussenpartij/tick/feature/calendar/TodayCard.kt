package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.agenda.AgendaColors
import nl.detussenpartij.tick.core.agenda.AgendaData
import nl.detussenpartij.tick.core.agenda.agendaColors
import nl.detussenpartij.tick.core.agenda.infoArea
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.ColumnScroll
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.logic.TodayAgenda
import nl.detussenpartij.tick.logic.WeekGrid
import java.time.ZoneId

/** Half an hour (`SLOT_PX` in public/todayagenda.js), and the room for the hours at the left (`--gut`). */
private val HALF = 22.dp
private val GUTTER = 46.dp

/** Is there an appointment calendar to show (`hasTodayAgenda`)? Null while the phone's own data is still read. Asks for new appointments when what there is, is old. */
@Composable
internal fun hasToday(): Boolean? {
    val repo = LocalRepository.current
    val clock = LocalClock.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(repo, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                AgendaData.freshen(repo, clock())
                delay(Calendars.STALE_MS)
            }
        }
    }
    val kept by remember(repo) { AgendaData.calendar(repo) }.collectAsStateWithLifecycle(null)
    return kept?.linked
}

/**
 * The appointments of today beside a list (public/todayagenda.js): the working day in half hours, with the line of now.
 * Only appointments: the tasks are in the list. A tap on one opens the Calendar with it in view, "Calendar" opens it on
 * today.
 */
@Composable
internal fun TodayCard(scroll: ColumnScroll) {
    val repo = LocalRepository.current
    val clock = LocalClock.current
    val known by remember(repo) { combine(repo.timeZone, AgendaData.calendar(repo), ::Pair) }.collectAsStateWithLifecycle(null)
    val minute by remember(clock) { AgendaData.minutes(clock) }.collectAsStateWithLifecycle(null)
    val (zone, calendar) = known ?: return
    val now = minute ?: return
    val today = remember(calendar, now, zone) { TodayAgenda.of(calendar.events, now, zone) }
    val nav = LocalNavigator.current
    val colors = agendaColors()
    val type = TickTheme.type
    val shape = TickTheme.shapes.card
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.bg).border(1.dp, colors.pill, shape).padding(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.tagenda_title), style = type.body, fontWeight = FontWeight.Bold, color = colors.ink, modifier = Modifier.weight(1f).semantics { heading() })
            Row(
                Modifier.clip(TickTheme.shapes.control).clickable(role = Role.Button) { nav.open(CalendarFeature.DEST) }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(TickIcons.Calendar, contentDescription = null, tint = colors.link, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.cal_open), style = type.meta, color = colors.link)
            }
        }
        Text(stringResource(R.string.tagenda_sub), style = type.meta, color = colors.muted, modifier = Modifier.padding(bottom = 10.dp))
        for (note in today.notes) {
            Text(
                note.ifEmpty { stringResource(R.string.tagenda_untitled) }, style = type.meta, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(TickTheme.shapes.small).background(colors.pill).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (today.events.isEmpty()) {
            Text(stringResource(R.string.tagenda_empty), style = type.label, color = colors.muted, modifier = Modifier.padding(top = 10.dp))
        } else {
            Hours(today, calendar, zone, colors, scroll) { nav.open(CalendarFeature.DEST, CalendarFocus.ask(today.day.date, it.appointment)) }
            val here = today.events.map { it.appointment.feed }.toSet()
            val legend = calendar.sources.values.filter { it.id in here }
            if (legend.isNotEmpty()) Legend(legend.map { LegendKey(it, calendar.numberOf(it)) }, Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun Hours(today: TodayAgenda, calendar: CalendarState, zone: ZoneId, colors: AgendaColors, scroll: ColumnScroll, onOpen: (WeekGrid.Event) -> Unit) {
    val type = TickTheme.type
    // Larger letters need higher hours.
    val scale = (type.body.fontSize.value / 16f * LocalDensity.current.fontScale).coerceAtLeast(1f)
    val half = HALF * scale
    val gutter = GUTTER * scale
    val language = LocalConfiguration.current.locales[0].language
    val times = remember(zone, language) { TaskTimes(zone, language) }
    val line = today.now?.let { half * (it - today.from * 2).toFloat() }
    // A window that is too low for the whole day starts at now, with an hour above it; only once, not while you scroll.
    var drawn by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        val hours = snapshotFlow { drawn }.filterNotNull().first()
        if (line != null) with(density) { scroll.show(hours, line.toPx(), (half * 2 + 16.dp).toPx()) }
    }
    BoxWithConstraints(Modifier.padding(top = 8.dp).fillMaxWidth().height(half * ((today.to - today.from) * 2)).onGloballyPositioned { drawn = it }) {
        val room = maxWidth - gutter
        for (hour in today.from until today.to) {
            Text(
                hour.toString().padStart(2, '0') + ":00", style = type.tiny, color = colors.muted,
                modifier = Modifier.offset(y = half * ((hour - today.from) * 2)).fillMaxWidth().drawBehind { drawRect(colors.pill, size = Size(size.width, 1.dp.toPx())) }.padding(top = 3.dp).clearAndSetSemantics { },
            )
        }
        for (event in today.events) {
            Box(
                Modifier
                    .offset(gutter + room * event.lane / event.lanes, half * (event.top - today.from * 2).toFloat())
                    .size(room / event.lanes - 3.dp, maxOf(half * event.len.toFloat(), half) - 2.dp),
            ) { EventBox(event, today.past(event), calendar, times, colors) { onOpen(event) } }
        }
        if (line != null) {
            Box(
                Modifier.offset(gutter - 6.dp, line).size(maxWidth - gutter + 6.dp, 2.dp).drawBehind {
                    drawRect(colors.now)
                    drawCircle(colors.now, 4.dp.toPx(), Offset(0f, size.height / 2))
                },
            )
        }
    }
}

/** One appointment (`.tagenda-ev`): its start and its title, in the colour of its calendar; quieter once it has been. */
@Composable
private fun EventBox(event: WeekGrid.Event, past: Boolean, calendar: CalendarState, times: TaskTimes, colors: AgendaColors, onClick: () -> Unit) {
    val ev = event.appointment
    val source = calendar.sourceOf(ev)
    val title = ev.title.ifEmpty { stringResource(R.string.tagenda_untitled) }
    val named = listOfNotNull(title, source?.let { CalendarText.name(it, calendar.numberOf(it)) }, if (ev.info) stringResource(R.string.cal_info_label) else null).joinToString(" · ")
    val says = stringResource(R.string.tagenda_open_event, named, times.time(ev.start) + "–" + times.time(ev.end))
    val style = TickTheme.type.meta
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = colors.muted, fontFeatureSettings = "tnum")) { append(times.time(ev.start)) }
            append(" ")
            withStyle(if (ev.info) SpanStyle(color = colors.muted, fontStyle = FontStyle.Italic) else SpanStyle(fontWeight = FontWeight.SemiBold)) { append(title) }
        },
        style = style.copy(lineHeight = style.fontSize * 1.3f), color = if (ev.info) colors.muted else colors.ink, maxLines = if (event.len >= 2) 2 else 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxSize()
            .alpha(if (past) 0.55f else 1f)
            .clip(RoundedCornerShape(4.dp))
            .drawBehind {
                val side = 3.dp.toPx()
                if (ev.info) infoArea(colors.info(source), Offset.Zero, size, side) else {
                    drawRect(colors.area(source))
                    drawRect(colors.side(source), size = Size(side, size.height))
                }
            }
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = says }
            .padding(start = 9.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
    )
}
