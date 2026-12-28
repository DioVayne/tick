package nl.detussenpartij.tick.core.agenda

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.page
import nl.detussenpartij.tick.logic.WeekGrid
import kotlin.math.roundToInt

/**
 * Where the grid stands: how many days it has, the first day on the screen and the half hour at the top. In days and
 * half hours, not in pixels, so that it stays when the phone is turned.
 */
@Stable
internal class AgendaPlace(count: Int, first: Int, topRow: Float) {
    var count by mutableIntStateOf(count)
    var topRow by mutableFloatStateOf(topRow)
    val days = LazyListState(first, 0)

    /**
     * The day that was put first. Seven days next to each other can stop before it (there are no more days after them),
     * and three can not: so it is kept apart from where the row stands.
     */
    var first = first
        private set

    suspend fun goTo(day: Int, motion: Boolean) {
        first = day
        if (motion) days.animateScrollToItem(day) else days.scrollToItem(day)
    }

    /** A swipe puts another day first; standing still at the end because there are no more days does not. */
    suspend fun follow() = snapshotFlow { days.isScrollInProgress }.collect { moving ->
        val at = days.firstVisibleItemIndex
        if (!moving && days.layoutInfo.totalItemsCount > 0 && (at > first || days.canScrollForward)) first = at
    }

    companion object {
        val Saver: Saver<AgendaPlace, Any> = Saver(
            save = { arrayListOf<Any>(it.count, if (it.days.isScrollInProgress) it.days.firstVisibleItemIndex else it.first, it.topRow) },
            restore = { saved -> (saved as List<*>).let { AgendaPlace(it[0] as Int, it[1] as Int, it[2] as Float) } },
        )

        /**
         * Open at the reminder, or at now when there is none (or it is past): an hour before it, and on a phone with
         * the day before it next to it.
         */
        fun open(picked: Long?, now: Long, zone: java.time.ZoneId, wide: Boolean): AgendaPlace {
            val count = WeekGrid.countFor(picked, now, zone)
            val days = WeekGrid.days(now, count, zone)
            val ahead = picked?.takeIf { it > now && it < days.last().end }
            val col = if (ahead == null) 0 else days.indexOfFirst { ahead < it.end }.coerceAtLeast(0)
            return AgendaPlace(count, (col - if (wide) 0 else 1).coerceAtLeast(0), WeekGrid.openHour(ahead, now, zone) * 2f)
        }
    }
}

/** The measures of the grid, for the text as large as it is now. */
@Stable
internal class AgendaSizes(scale: Float, wide: Boolean) {
    private val grow = scale.coerceIn(1f, 1.75f)
    val row: Dp = (if (wide) 26.dp else 30.dp) * grow
    val times: Dp = (if (wide) 52.dp else 44.dp) * grow
    val more: Dp = 88.dp * grow
    val name: Dp = 17.dp * grow
    val number: Dp = 28.dp * grow
    val strip: Dp = 16.dp * grow

    /** So many days next to each other; fewer when the text is large, or nothing of it can be read. */
    val columns: Int = if (scale >= 1.5f) (if (wide) 4 else 2) else if (wide) 7 else 3

    fun head(above: Int): Dp = 12.dp + name + number + (strip + 4.dp) * above
}

/** An appointment that was tapped: its card says it all and offers the half hour under the finger ([at]), if that is still to come. */
internal class Tapped(val event: WeekGrid.Event, val at: Long?, val box: Rect, val y: Float)

/**
 * The grid itself: the hours at the side, the days next to each other, the head of a day above it. One day is one
 * item of a row, head and column together, and moving up and down only moves the layers of the columns: nothing is
 * drawn or measured again while a finger moves, and a head cannot come loose from its day.
 */
@Composable
internal fun AgendaGrid(
    model: AgendaModel,
    place: AgendaPlace,
    sizes: AgendaSizes,
    words: AgendaWords,
    now: State<Long>,
    picked: Long?,
    onPick: (Long) -> Unit,
    onTap: (Tapped) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = agendaColors()
    val tick = TickTheme.type
    val type = remember(tick) { AgendaType(tick) }
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val density = LocalDensity.current
    val row = with(density) { sizes.row.roundToPx() }
    val vertical = remember(place, row) { ScrollState((place.topRow * row).roundToInt()) }
    LaunchedEffect(vertical, row) { snapshotFlow { vertical.value }.collect { place.topRow = it.toFloat() / row } }
    val head = sizes.head(model.above)
    Layout(
        modifier = modifier.fillMaxSize().background(TickTheme.page).clipToBounds().scrollable(vertical, Orientation.Vertical, reverseDirection = true),
        content = {
            Column(Modifier.clearAndSetSemantics { }) {
                Spacer(Modifier.fillMaxWidth().height(head).bottomLine(colors))
                Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(vertical, enabled = false)) {
                    Spacer(Modifier.fillMaxWidth().height(with(density) { (row * WeekGrid.SLOTS).toDp() }).drawWithCache { drawHours(row.toFloat(), colors, type, words, measurer) })
                }
            }
            LazyRow(state = place.days, flingBehavior = rememberSnapFlingBehavior(place.days, SnapPosition.Start)) {
                itemsIndexed(model.days, key = { _, d -> d.day.date.toString() }, contentType = { _, _ -> "day" }) { index, day ->
                    Column(Modifier.fillParentMaxWidth(1f / sizes.columns).fillMaxHeight().semantics { isTraversalGroup = true }) {
                        DayHead(index, day, sizes, words, colors, Modifier.fillMaxWidth().height(head).bottomLine(colors))
                        DayColumn(index, day, model, vertical, row, words, colors, type, measurer, now, picked, onPick, Modifier.weight(1f)) { event, at, box, y ->
                            val left = place.days.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset ?: 0
                            val move = with(density) { Offset(sizes.times.toPx() + left, head.toPx() - vertical.value) }
                            onTap(Tapped(event, at, box.translate(move), y + move.y))
                        }
                    }
                }
                if (place.count < WeekGrid.MAX_DAYS) {
                    item(key = "more", contentType = "more") {
                        Column(Modifier.width(sizes.more).fillMaxHeight()) {
                            Box(Modifier.fillMaxWidth().height(head).leftLine(colors).bottomLine(colors), contentAlignment = Alignment.Center) { MoreDays(words, colors, onMore) }
                            Spacer(Modifier.weight(1f).fillMaxWidth().leftLine(colors))
                        }
                    }
                }
            }
        },
    ) { (hours, days), constraints ->
        val side = sizes.times.roundToPx()
        val a = hours.measure(Constraints.fixed(side, constraints.maxHeight))
        val b = days.measure(Constraints.fixed(constraints.maxWidth - side, constraints.maxHeight))
        layout(constraints.maxWidth, constraints.maxHeight) {
            b.place(side, 0)
            a.place(0, 0)
        }
    }
}

private fun Modifier.bottomLine(colors: AgendaColors): Modifier = drawBehind { drawRect(colors.pill, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }

private fun Modifier.leftLine(colors: AgendaColors): Modifier = drawBehind { drawRect(colors.pill, Offset.Zero, Size(1.dp.toPx(), size.height)) }

/** The head of a day: its name, its number, the month where that says something, and what takes the whole day. */
@Composable
private fun DayHead(index: Int, day: AgendaDay, sizes: AgendaSizes, words: AgendaWords, colors: AgendaColors, modifier: Modifier) {
    val type = TickTheme.type
    val date = day.day.date
    val says = remember(day, words) {
        words.formats.day(date) + if (day.above.isEmpty()) "" else ", ${words.text(words.texts.allDay)}: ${day.above.joinToString(", ") { words.title(it) }}"
    }
    Column(
        modifier = modifier.padding(horizontal = 4.dp, vertical = 6.dp).clearAndSetSemantics {
            contentDescription = says
            heading()
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(sizes.name), contentAlignment = Alignment.Center) {
            Text(words.dayName(index, date), style = type.small, color = if (index == 0) colors.link else if (day.day.weekend) colors.weekendName else colors.muted, maxLines = 1, softWrap = false)
        }
        Row(Modifier.height(sizes.number), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(date.dayOfMonth.toString(), style = type.row, fontWeight = FontWeight.SemiBold, color = if (index == 0) colors.link else colors.ink, maxLines = 1)
            if (index == 0 || date.dayOfMonth == 1) Text(words.month(date), style = type.small, color = colors.muted, maxLines = 1, softWrap = false)
        }
        for (ev in day.above.take(AgendaModel.MAX_ABOVE)) {
            Box(
                modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 4.dp).height(sizes.strip).fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(colors.pill).padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(words.title(ev), style = type.tiny, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MoreDays(words: AgendaWords, colors: AgendaColors, onMore: () -> Unit) {
    val type = TickTheme.type
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier.padding(4.dp).fillMaxSize().clip(shape).border(1.dp, colors.moreLine, shape).clickable(role = Role.Button, onClick = onMore).padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(words.text(words.texts.more), style = type.small, fontWeight = FontWeight.SemiBold, color = colors.link, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(words.text(words.texts.moreSub), style = type.tiny, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The half hours of a day. They are drawn on one surface that also takes the taps; for a screen reader every half hour
 * that can be picked is a button of its own, and each day scrolls by itself, so that going on from the last half hour
 * on the screen leads to the next one of the same day.
 */
@Composable
private fun DayColumn(
    index: Int,
    day: AgendaDay,
    model: AgendaModel,
    vertical: ScrollState,
    row: Int,
    words: AgendaWords,
    colors: AgendaColors,
    type: AgendaType,
    measurer: TextMeasurer,
    now: State<Long>,
    picked: Long?,
    onPick: (Long) -> Unit,
    modifier: Modifier,
    onTap: (WeekGrid.Event, at: Long?, box: Rect, y: Float) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pick by rememberUpdatedState(onPick)
    val tap by rememberUpdatedState(onTap)
    val calendar = model.input.calendar
    // The half hours that are over: only another number of them changes the buttons.
    val over by remember(day, now) { derivedStateOf { day.slots.count { it.past(now.value) } } }
    Box(
        modifier.fillMaxWidth().clipToBounds().semantics {
            verticalScrollAxisRange = ScrollAxisRange({ vertical.value.toFloat() }, { vertical.maxValue.toFloat() })
            scrollBy { _, y ->
                scope.launch { vertical.animateScrollBy(y) }
                true
            }
        },
    ) {
        val open = day.slots.drop(over)
        Layout(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val p = measurable.measure(Constraints.fixed(constraints.maxWidth, row * WeekGrid.SLOTS))
                    layout(p.width, constraints.maxHeight) { p.placeWithLayer(0, 0) { translationY = -vertical.value.toFloat() } }
                }
                .drawWithCache { drawDay(day, index == 0, calendar, picked, row.toFloat(), colors, type, words, measurer) { now.value } }
                .pointerInput(day, row, picked) {
                    detectTapGestures { at ->
                        val slot = day.slots.getOrNull((at.y / row).toInt())
                        val free = slot?.takeIf { !it.past(now.value) }?.at
                        // What is picked lies on top; an appointment is asked about, not picked.
                        val event = if (free != null && free == picked) null else eventAt(day, at, size.width.toFloat(), row.toFloat())
                        if (event != null) tap(event, free, eventRect(event, size.width.toFloat(), row.toFloat()), at.y) else if (free != null) pick(free)
                    }
                },
            content = {
                for (slot in open) {
                    key(slot.row) {
                        Spacer(
                            Modifier.semantics {
                                contentDescription = words.slot(day, slot, calendar, now.value)
                                role = Role.Button
                                if (slot.at == picked) selected = true
                                onClick {
                                    pick(slot.at)
                                    true
                                }
                            },
                        )
                    }
                }
            },
        ) { slots, constraints ->
            val size = Constraints.fixed(constraints.maxWidth, row)
            val placed = slots.map { it.measure(size) }
            layout(constraints.maxWidth, constraints.maxHeight) { placed.forEachIndexed { i, p -> p.place(0, open[i].row * row) } }
        }
    }
}
