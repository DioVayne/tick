package nl.detussenpartij.tick.core.agenda

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.PickerIcons
import nl.detussenpartij.tick.core.pickers.isWideWindow
import nl.detussenpartij.tick.core.taskedit.PlainRemindSheet
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.logic.WeekGrid

/**
 * A feature whose object implements this next to `Feature` makes "Remind me…" open the week grid ([AgendaPicker])
 * everywhere; without one that is enabled it opens the plain picker of a day and a time.
 */
interface PicksInAgenda

/** From this width of the text on (1 is the usual size) the head of the grid takes two lines. */
private const val LARGE = 1.3f

/**
 * From this width on the grid is a dialog with seven days (`narrow` in public/popover.js is everything under it): on a
 * tablet that stands and a phone on its side it covers the screen, with three wide days.
 */
val WEEK_WINDOW: Dp = 1024.dp

/**
 * Picking a reminder in the week grid, as public/agendapick.js does for the web app: the days next to each other (three
 * on the whole screen, seven in the dialog of a wide window), each with its half hours, and between them the appointments of the linked
 * calendars and the tasks with a reminder. One tap on a half hour that is still to come picks it and closes; a tap on
 * an appointment shows a card with the whole title and a button to pick that half hour after all. At the top what is
 * set now, at the bottom Clear and "Other date…", which opens the plain picker of a day and a time.
 *
 * Everything on the first frame comes from the phone; when the appointments are older than a quarter of an hour the
 * server is asked for them next to it. Without a connection what there was stays, with a line that says so. Without
 * a linked calendar the grid is there too, with the tasks alone.
 *
 * Draw it as the last child of the screen, like a `PickerFrame`: under [WEEK_WINDOW] it covers the screen, from there
 * on it is a dialog. That goes by the room it gets where it is drawn, not by the window alone: seven days in a panel of
 * a tablet are too narrow to read or to tap. Where it stands survives a rotation, also from three days to seven and
 * back, and the system stopping the app.
 *
 * @param title what it says on top: "Remind me", or "Schedule" in Tidy up.
 * @param current the reminder there is now.
 * @param onPick the moment that was picked, or null for Clear; the caller closes the picker.
 * @param note a short line under the title (a repeating task: this only moves this one time).
 * @param zone the time zone the grid is drawn in; null for Tick's own setting.
 */
@Composable
fun AgendaPicker(
    title: String,
    current: Instant?,
    onPick: (Instant?) -> Unit,
    onDismiss: () -> Unit,
    note: String? = null,
    zone: ZoneId? = null,
) {
    // "Other date…" does not lead back to the grid.
    var other by rememberSaveable { mutableStateOf(false) }
    if (other) {
        PlainRemindSheet(title, current, onPick, onDismiss, note, quick = false, zone = zone)
        return
    }
    val repo = LocalRepository.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }

    val input by remember(repo, work, zone) { AgendaData.input(repo).map { if (zone == null) it else it.copy(zone = zone) }.flowOn(work) }.collectAsStateWithLifecycle(null)
    val opened = remember { clock() }
    val now = remember(clock) { AgendaData.minutes(clock) }.collectAsStateWithLifecycle(opened)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(repo, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                AgendaData.freshen(repo, clock())
                delay(Calendars.STALE_MS)
            }
        }
    }

    // The window at first, and what it really gets once that is known (not `BoxWithConstraints`: that puts off drawing
    // the grid until it is measured, and then it sometimes did not come at all).
    var narrow by remember { mutableStateOf(false) }
    val least = with(LocalDensity.current) { WEEK_WINDOW.roundToPx() }
    Box(Modifier.fillMaxSize().onSizeChanged { narrow = it.width < least }) {
        val wide = isWideWindow(WEEK_WINDOW) && !narrow
        AgendaFrame(title, wide, onDismiss) {
            val picked = current?.toEpochMilli()
            AgendaBody(title, note, picked, input, now, wide, onPick = { onPick(it?.let(Instant::ofEpochMilli)) }, onOther = { other = true }, onDismiss = onDismiss)
        }
    }
}

/** The whole screen on a phone, a dialog in the middle of a wide window. */
@Composable
private fun AgendaFrame(title: String, wide: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val colors = agendaColors()
    val motion = LocalMotion.current
    val insets = WindowInsets.safeDrawing
    val shown = remember { MutableTransitionState(!motion).apply { targetState = true } }
    val shape = RoundedCornerShape(if (wide) 12.dp else 0.dp)
    BackHandler(onBack = onDismiss)
    val low = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 600.dp
    Box(Modifier.fillMaxSize()) {
        if (wide) {
            AnimatedVisibility(visibleState = shown, enter = fadeIn()) {
                Box(
                    Modifier.fillMaxSize().background(TickTheme.colors.scrim).clearAndSetSemantics { }
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
                )
            }
        }
        AnimatedVisibility(
            visibleState = shown,
            modifier = Modifier.align(Alignment.Center),
            enter = if (wide) fadeIn() + scaleIn(initialScale = 0.96f) else slideInVertically { it },
        ) {
            Box(
                Modifier
                    .then(if (wide) Modifier.windowInsetsPadding(insets).padding(horizontal = 16.dp, vertical = if (low) 8.dp else 40.dp).widthIn(max = 960.dp) else Modifier)
                    .fillMaxSize()
                    .then(if (wide) Modifier.shadow(12.dp, shape).clip(shape).border(1.dp, colors.pill, shape) else Modifier)
                    .background(colors.bg)
                    // A tap here is not a tap on what lies under it.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title }
                    .then(if (wide) Modifier.padding(1.dp) else Modifier.windowInsetsPadding(insets)),
                // The one place the content is drawn, screen or dialog: what is kept goes by the place of the call.
            ) { content() }
        }
    }
}

@Composable
private fun AgendaBody(
    title: String,
    note: String?,
    picked: Long?,
    input: AgendaInput?,
    now: State<Long>,
    wide: Boolean,
    onPick: (Long?) -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit,
) {
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current
    val motion = LocalMotion.current
    val texts = LocalAgendaTexts.current
    val resources = LocalResources.current
    val language = LocalConfiguration.current.locales[0].language
    val scope = rememberCoroutineScope()
    val lastLoad by repo.calendars.lastLoad.collectAsStateWithLifecycle()
    val scale = TickTheme.type.body.fontSize.value / 16f * LocalDensity.current.fontScale
    val sizes = remember(scale, wide) { AgendaSizes(scale, wide) }

    // The settings and the data of the phone, a moment after opening. The grid is made once they are known.
    if (input == null) {
        AgendaTop(title, null, null, onStep = null, scale = scale, wide = wide, texts = texts, onDismiss = onDismiss)
        return
    }
    val zone = input.zone
    val words = remember(texts, resources, zone, language) { AgendaWords(texts, resources, zone, language) }
    val place = rememberSaveable(saver = AgendaPlace.Saver) { AgendaPlace.open(picked, now.value, zone, wide) }
    val today by remember(now, zone) { derivedStateOf { WeekGrid.dateOf(now.value, zone) } }
    val model by produceState<AgendaModel?>(null, input, today, place.count) {
        val at = now.value
        val count = place.count
        value = withContext(work) { AgendaModel.of(input, at, count) }
    }
    val m = model
    var tapped by remember { mutableStateOf<Tapped?>(null) }
    // After "More days" the grid moves on by one day, so that you see something came.
    var step by remember { mutableStateOf(false) }
    LaunchedEffect(m) {
        if (step && m != null && m.days.size >= place.count) {
            step = false
            place.goTo(place.days.firstVisibleItemIndex + 1, motion = false)
        }
    }

    // Another number of days next to each other (a tablet is turned): the day that was first is first again.
    LaunchedEffect(place, sizes.columns) { place.days.scrollToItem(place.first) }
    LaunchedEffect(place) { place.follow() }

    val setTo = picked?.let { words.text(texts.current, words.whenText(it, now.value)) }
    val range by remember(m, words, sizes) {
        derivedStateOf {
            if (m == null) return@derivedStateOf null
            val list = place.days
            val half = (list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0) / 2
            val first = (list.firstVisibleItemIndex + if (half > 0 && list.firstVisibleItemScrollOffset > half) 1 else 0).coerceIn(0, m.days.size - 1)
            words.range(m.days[first].day.date, m.days[minOf(first + sizes.columns - 1, m.days.size - 1)].day.date)
        }
    }
    val card = tapped
    // The card at an appointment goes back first, and goes when the grid moves.
    BackHandler(enabled = card != null) { tapped = null }
    if (card != null) {
        LaunchedEffect(card) {
            val from = Triple(place.days.firstVisibleItemIndex, place.days.firstVisibleItemScrollOffset, place.topRow)
            snapshotFlow { Triple(place.days.firstVisibleItemIndex, place.days.firstVisibleItemScrollOffset, place.topRow) }.collect { if (it != from) tapped = null }
        }
    }

    Column(Modifier.fillMaxSize()) {
        val go = { n: Int ->
            scope.launch {
                place.goTo((place.days.firstVisibleItemIndex + n * 7).coerceIn(0, place.count - 1), motion)
            }
            Unit
        }
        AgendaTop(title, setTo, note, go, scale, wide, texts, onDismiss) { range }
        var room by remember { mutableStateOf(IntSize.Zero) }
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { room = it }) {
            if (m != null) {
                AgendaGrid(
                    model = m, place = place, sizes = sizes, words = words, now = now, picked = picked,
                    onPick = onPick, onTap = { tapped = it },
                    onMore = {
                        step = true
                        place.count = (place.count + WeekGrid.PAGE_DAYS).coerceAtMost(WeekGrid.MAX_DAYS)
                    },
                    // A finger on the grid closes the card; a tap then still does what it does.
                    modifier = Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            tapped = null
                        }
                    },
                )
            }
            if (card != null && m != null) {
                AppointmentCard(card, m.input.calendar, words, room, now.value, onPick = { onPick(it) })
            }
        }
        AgendaFoot(m, words, scale, wide, lastLoad.let(AgendaData::old), clear = if (picked != null) ({ onPick(null) }) else null, onOther = onOther)
    }
}

/** The top line: the title, the days on the screen with the arrows of a week, and the cross; under it what is set now. */
@Composable
private fun AgendaTop(
    title: String,
    setTo: String?,
    note: String?,
    onStep: ((Int) -> Unit)?,
    scale: Float,
    wide: Boolean,
    texts: AgendaTexts,
    onDismiss: () -> Unit,
    range: () -> String? = { null },
) {
    val colors = agendaColors()
    val type = TickTheme.type
    val large = scale >= LARGE && !wide
    val heading = @Composable { modifier: Modifier -> Text(title, style = type.body, fontWeight = FontWeight.Bold, color = colors.ink, modifier = modifier.semantics { heading() }) }
    val steps = @Composable { modifier: Modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            RoundButton(PickerIcons.ChevronLeft, stringResource(texts.prev), colors) { onStep?.invoke(-1) }
            Text(range().orEmpty(), style = type.small, color = colors.muted, maxLines = 1, softWrap = false, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            RoundButton(PickerIcons.ChevronRight, stringResource(texts.next), colors) { onStep?.invoke(1) }
        }
    }
    Column(Modifier.fillMaxWidth().drawBehind { drawRect(colors.pill, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }.padding(start = if (wide) 16.dp else 12.dp, end = if (wide) 8.dp else 4.dp, top = 4.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            heading(Modifier.weight(1f))
            if (!large) steps(Modifier)
            RoundButton(TickIcons.Close, stringResource(texts.close), colors, onClick = onDismiss)
        }
        // Large text: the days and their arrows get a line of their own.
        if (large) steps(Modifier.fillMaxWidth())
        val sub = listOfNotNull(setTo, note).joinToString(" · ")
        if (sub.isNotEmpty()) {
            Text(sub, style = type.meta, fontWeight = if (setTo != null) FontWeight.Medium else null, color = if (setTo != null) colors.link else colors.muted, modifier = Modifier.padding(end = 8.dp, bottom = 6.dp))
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, says: String, colors: AgendaColors, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = says }, contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
    }
}

/**
 * The bottom: what the colours mean, and the buttons Clear and "Other date…": under it over the whole width, or in the
 * dialog of a [wide] window small beside it at the right.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgendaFoot(model: AgendaModel?, words: AgendaWords, scale: Float, wide: Boolean, old: Boolean, clear: (() -> Unit)?, onOther: () -> Unit) {
    val colors = agendaColors()
    val type = TickTheme.type
    val texts = words.texts
    val calendar = model?.input?.calendar ?: CalendarState.NONE
    val legend = @Composable { modifier: Modifier ->
        // With large text one line of it: the half hours need the room.
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), maxLines = if (scale >= LARGE) 1 else Int.MAX_VALUE) {
            Key(words.text(texts.free), colors) { box(colors.freeFill, colors.freeLine) }
            if (calendar.linked) Key(words.text(texts.busy), colors) { bar(colors.side(null), colors.area(null)) }
            if (model?.tips?.isNotEmpty() == true) Key(words.text(texts.tip), colors) { box(colors.tipFill, colors.tipLine) }
            if (calendar.events?.any { it.info } == true) Key(words.text(texts.info), colors) { bar(colors.muted, colors.muted.copy(alpha = 0.3f), info = true) }
            for (source in calendar.sources.values) Key(words.name(source, calendar), colors) { bar(colors.side(source), colors.area(source)) }
            val task = buildAnnotatedString {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("· ${words.text(texts.taskWord)}") }
                append(" ${words.text(texts.task)}")
            }
            Text(task, style = type.small, color = colors.muted)
        }
    }
    val buttons = @Composable { modifier: Modifier, otherModifier: Modifier ->
        val shape = RoundedCornerShape(10.dp)
        // In the dialog 40 high, as in the web app, and still 48 for a finger.
        val button = if (wide) Modifier.minimumInteractiveComponentSize().heightIn(min = 40.dp) else Modifier.heightIn(min = 48.dp)
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (clear != null) {
                Box(button.clip(shape).border(1.dp, colors.pill, shape).clickable(role = Role.Button, onClick = clear).padding(horizontal = 14.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(LocalPickerTexts.current.clear), style = type.label, color = colors.ink)
                }
            }
            Row(
                otherModifier.then(button).clip(shape).background(colors.button).border(1.5.dp, colors.accent, shape).clickable(role = Role.Button, onClick = onOther).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(TickIcons.Calendar, contentDescription = null, tint = colors.link, modifier = Modifier.size(18.dp))
                Text(words.text(texts.other), style = type.row, fontWeight = FontWeight.SemiBold, color = colors.link, textAlign = TextAlign.Center)
            }
        }
    }
    Column(Modifier.fillMaxWidth().drawBehind { drawRect(colors.pill, Offset.Zero, Size(size.width, 1.dp.toPx())) }.padding(start = 12.dp, end = 12.dp, top = if (wide) 4.dp else 8.dp, bottom = if (wide) 6.dp else 10.dp)) {
        val at = calendar.at
        if (old && calendar.linked && at != null) {
            Text(
                words.text(texts.asOf, words.formats.summary(WeekGrid.dateOf(at, words.zone)) + ", " + words.time(at)),
                style = type.meta, color = colors.ink, modifier = Modifier.padding(top = if (wide) 4.dp else 0.dp, bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                legend(Modifier.weight(1f))
                buttons(Modifier, Modifier)
            }
        } else {
            legend(Modifier)
            buttons(Modifier.fillMaxWidth().padding(top = 8.dp), Modifier.fillMaxWidth())
        }
    }
}

/** What a colour in the grid means. */
@Composable
private fun Key(text: String, colors: AgendaColors, draw: KeyDraw.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(width = 14.dp, height = 10.dp).drawWithCache { onDrawBehind { KeyDraw(this).draw() } })
        Text(text, style = TickTheme.type.small, color = colors.muted)
    }
}

private class KeyDraw(private val scope: androidx.compose.ui.graphics.drawscope.DrawScope) {
    fun box(fill: Color, line: Color) = with(scope) {
        val round = CornerRadius(3.dp.toPx())
        val hair = 1.dp.toPx()
        drawRoundRect(fill, cornerRadius = round)
        drawRoundRect(line, Offset(hair / 2, hair / 2), Size(size.width - hair, size.height - hair), round, style = Stroke(hair))
    }

    /** [info]: striped, with a dashed side, as such an appointment stands in the grid. */
    fun bar(side: Color, area: Color, info: Boolean = false) = with(scope) {
        val wide = 3.dp.toPx()
        clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(wide))) }) {
            if (info) {
                val step = 4.5.dp.toPx()
                drawRect(Brush.linearGradient(0f to area, 0.5f to area, 0.5f to Color.Transparent, 1f to Color.Transparent, start = Offset.Zero, end = Offset(step, step), tileMode = TileMode.Repeated))
            } else {
                drawRect(area)
            }
            drawLine(side, Offset(wide / 2, 0f), Offset(wide / 2, size.height), wide, pathEffect = if (info) PathEffect.dashPathEffect(floatArrayOf(wide, wide)) else null)
        }
    }
}

/**
 * The card at an appointment that was tapped: its whole title, its time, which calendar it is from, and a button for
 * the half hour under the finger when that is still to come. Under the appointment, or above it when there is no room.
 */
@Composable
private fun AppointmentCard(tapped: Tapped, calendar: CalendarState, words: AgendaWords, room: IntSize, now: Long, onPick: (Long) -> Unit) {
    val colors = agendaColors()
    val type = TickTheme.type
    val ev = tapped.event.appointment
    val source = calendar.sourceOf(ev)
    val shape = RoundedCornerShape(10.dp)
    val name = words.title(ev)
    Column(
        modifier = Modifier
            .layout { measurable, constraints ->
                val edge = 8.dp.roundToPx()
                val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = minOf(300.dp.roundToPx(), room.width - 2 * edge).coerceAtLeast(0)))
                val box: Rect = tapped.box
                val gap = 6.dp.toPx()
                val near = 40.dp.toPx()
                val left = box.left.roundToInt().coerceIn(edge, maxOf(edge, room.width - p.width - edge))
                val below = minOf(box.bottom, tapped.y + near) + gap
                val top = if (below + p.height > room.height - edge) maxOf(edge.toFloat(), maxOf(box.top, tapped.y - near) - p.height - gap) else below
                layout(p.width, p.height) { p.place(left, top.roundToInt()) }
            }
            .shadow(8.dp, shape)
            .clip(shape)
            .background(colors.bg)
            .border(1.dp, colors.pill, shape)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = name }
            .drawBehind { if (source != null) drawRect(colors.side(source), Offset.Zero, Size(4.dp.toPx(), size.height)) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(name, style = type.meta.copy(lineHeight = 1.35.em), fontWeight = FontWeight.Bold, color = colors.ink)
        val about = listOfNotNull(words.span(ev), source?.let { words.name(it, calendar) }, if (ev.info) words.text(words.texts.infoLabel) else null)
        Text(about.joinToString(" · "), style = type.meta, color = colors.muted, modifier = Modifier.padding(top = 2.dp))
        if (tapped.at != null && tapped.at > now) {
            val button = RoundedCornerShape(8.dp)
            Box(
                Modifier.padding(top = 8.dp).heightIn(min = 48.dp).clip(button).background(colors.button).border(1.dp, colors.accent, button).clickable(role = Role.Button) { onPick(tapped.at) }.padding(horizontal = 14.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(words.text(words.texts.pickAt, words.time(tapped.at)), style = type.meta, fontWeight = FontWeight.SemiBold, color = colors.link)
            }
        }
    }
}
