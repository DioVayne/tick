package nl.detussenpartij.tick.feature.calendar

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.CouldNotShow
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.crash.Shown
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.pickers.DatePickerState
import nl.detussenpartij.tick.core.pickers.PickerFormats
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.TaskRow
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberRowSlots
import nl.detussenpartij.tick.core.tasklist.rememberTaskData
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.logic.Appointments
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.DayPart
import java.time.Instant
import java.time.LocalDate

/** The name the Calendar keeps its own small things under on this phone (the tip that was hidden). */
private const val PREFS = "tick.calendar"
private const val TIP_HIDDEN = "linkTipHidden"

private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

/**
 * The Calendar: the month on top and under it the chosen day, in one list that scrolls as a whole. The tasks are the
 * rows of every other screen (they tick, with Undo in the tray, and open the task); the appointments of the linked
 * calendars stand between them, quiet, in the colour of their calendar.
 *
 * Everything on the first frame comes from the phone: the tasks, and the appointments the server gave last time. They
 * are fetched again quietly when the screen opens and they are older than a quarter of an hour, every quarter while
 * it stays open, and on pulling down. Without a connection what there was stays, with a line that says so.
 *
 * The chosen day and the month survive a rotation and the system stopping the app.
 *
 * @param open the day the screen starts on; null for today.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarScreen(open: LocalDate? = null) {
    val repo = LocalRepository.current
    val tasks = rememberTaskData()
    val actions = LocalTaskActions.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    val language = LocalConfiguration.current.locales[0].language
    // "Try again" after the screen could not be worked out: the data is read and added up anew.
    var attempt by remember { mutableIntStateOf(0) }
    val data = remember(repo, tasks, actions, clock, work, language, attempt) { CalendarData(repo, tasks, actions.ticks, clock, language, work) }
    // Until the phone's own data is read (a moment after the start) nothing is drawn: no month that fills up later.
    val frame by remember(data) { data.frame }.collectAsStateWithLifecycle(null)
    val f = when (val shown = frame) {
        null -> return
        is Shown.Failed -> return CouldNotShow(shown.error) { attempt++ }
        is Shown.Ready -> shown.value
    }
    val state = rememberSaveable(f.today, f.weekStart, saver = DatePickerState.saver(f.today, f.weekStart)) { DatePickerState(f.today, f.weekStart, open ?: f.today) }
    val model by remember(data, state) { data.model(snapshotFlow { CalendarView(state.month, state.selected ?: state.today) }) }.collectAsStateWithLifecycle(null)
    // Read next to the data, so the disk is not waited for while drawing.
    val context = LocalContext.current
    val tipGone by produceState<Boolean?>(null, context) { value = withContext(work) { prefs(context).getBoolean(TIP_HIDDEN, false) } }
    val m = when (val shown = model) {
        null -> return
        is Shown.Failed -> return CouldNotShow(shown.error) { attempt++ }
        is Shown.Ready -> shown.value
    }
    val hidden = tipGone ?: return
    var tipHidden by remember { mutableStateOf(hidden) }

    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val edits = LocalEditScope.current
    val settingsAccess by remember(repo) { repo.settings.access }.collectAsStateWithLifecycle(SettingsAccess.OK)
    val relogin = rememberRelogin()
    val formats = remember(language) { PickerFormats(language) }
    val times = remember(f.zone, language) { TaskTimes(f.zone, language) }
    val rowActions = rememberRowActions(tasks, TaskView.All, sortable = false)
    val slots = rememberRowSlots()
    val nav = LocalNavigator.current
    val features = LocalFeatures.current
    val enabled = features?.enabledFlow?.collectAsState()?.value
    // "A new task on this day" is the work of whoever draws the sheet for a new task: see AddOnDay.
    val canAdd = remember(enabled) { features?.destination(AddOnDay.DEST) != null }

    // The appointments: asked of the server only when this Tick has linked calendars at all.
    val config by repo.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    val calendarOn = config.flag(CalendarData.CALENDAR_FLAG)
    // Did the last fetch fail? Then what is shown may be old, and a line under the day says of when it is.
    val lastLoad by repo.calendars.lastLoad.collectAsStateWithLifecycle()
    val old = lastLoad?.let(CalendarText::old) == true
    var refreshing by remember { mutableStateOf(false) }
    val shown = LocalLifecycleOwner.current
    LaunchedEffect(calendarOn, shown) {
        if (!calendarOn) return@LaunchedEffect
        // Only while the app is on the screen; when it comes back, what the phone has may be old.
        shown.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val at = repo.calendars.state.first().at
            if (at == null || clock() - at >= Calendars.STALE_MS) repo.calendars.refresh()
            while (true) {
                delay(Calendars.STALE_MS)
                repo.calendars.refresh(renew = false)
            }
        }
    }
    val tip = Appointments.linkTipShown(on = calendarOn, loaded = m.loaded, linked = m.linked, dismissed = tipHidden)
    var asked by remember { mutableStateOf<DayItem.EventItem?>(null) }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            scope.launch {
                refreshing = true
                try {
                    repo.refresh()
                    if (calendarOn) repo.calendars.refresh()
                } finally {
                    refreshing = false
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = sp.tight, bottom = 80.dp)) {
            item(key = "month", contentType = "month") { MonthBlock(state, m.cells, formats) }
            if (m.overdue.isNotEmpty()) {
                item(key = "late", contentType = "head") { Heading(stringResource(R.string.cal_overdue), danger = true, modifier = if (motion) Modifier.animateItem() else Modifier) }
                items(m.overdue, key = { "late:" + it.key }, contentType = { "task" }) { item ->
                    Box((if (motion) Modifier.animateItem() else Modifier).padding(horizontal = sp.pad).padding(top = sp.gap)) {
                        TaskRow(row = item.row, actions = rowActions, slots = slots)
                    }
                }
            }
            item(key = "day", contentType = "head") {
                Heading(m.dayTitle, modifier = if (motion) Modifier.animateItem() else Modifier) {
                    if (canAdd) {
                        val add = stringResource(R.string.nat_cal_add)
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { nav.open(AddOnDay.DEST, AddOnDay.arg(m.day)) }
                                .semantics { contentDescription = add },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(TickIcons.Plus, contentDescription = null, tint = colors.link, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
            items(m.items, key = { it.key }, contentType = { if (it is DayItem.TaskItem) "task" else "event" }) { item ->
                val place = if (motion) Modifier.animateItem() else Modifier
                when (item) {
                    is DayItem.TaskItem -> Box(place.padding(horizontal = sp.pad).padding(top = sp.gap)) {
                        TaskRow(row = item.row, actions = rowActions, slots = slots)
                    }
                    is DayItem.EventItem -> EventRow(item, place.padding(horizontal = sp.pad).padding(top = sp.gap), onClick = if (item.choice != null) ({ asked = item }) else null)
                }
            }
            if (m.items.isEmpty()) {
                item(key = "empty", contentType = "text") {
                    Text(
                        text = stringResource(R.string.nat_cal_day_empty),
                        style = type.body,
                        color = colors.muted,
                        modifier = (if (motion) Modifier.animateItem() else Modifier).padding(horizontal = sp.page, vertical = sp.block),
                    )
                }
            }
            val at = m.fetchedAt
            if (old && m.linked && at != null) {
                item(key = "old", contentType = "text") {
                    Text(
                        text = stringResource(R.string.nat_cal_as_of, times.full(Instant.ofEpochMilli(at))),
                        style = type.meta,
                        color = colors.muted,
                        modifier = (if (motion) Modifier.animateItem() else Modifier).padding(horizontal = sp.page, vertical = sp.block),
                    )
                }
            }
            if (tip) {
                item(key = "tip", contentType = "tip") {
                    LinkTip(if (motion) Modifier.animateItem() else Modifier) {
                        tipHidden = true
                        prefs(context).edit().putBoolean(TIP_HIDDEN, true).apply()
                    }
                }
            }
        }
        // Also what was deleted or moved on another screen a moment ago keeps its Undo here.
        val listActions = LocalListActions.current
        val notices = listActions?.notices?.collectAsState()?.value.orEmpty()
        UndoTray(m.tray, onUndo = { actions.undo(it) }, modifier = Modifier.align(Alignment.BottomCenter), notices = notices, onNoticeUndo = { listActions?.undo(it) })
    }

    val event = asked
    val choice = event?.choice
    if (event != null && choice != null) {
        val title = event.event.title
        val change = CalendarText.button(choice)
        TickDialog(onDismiss = { asked = null }, title = title.ifEmpty { stringResource(R.string.cal_busy) }, text = stringResource(CalendarText.explain(choice))) {
            if (change != null && settingsAccess == SettingsAccess.NEEDS_LOGIN) {
                // "Does not count as busy" is a setting of the account. A login from before the
                // app's own key (or a pasted key) cannot change it: the app's "log in again" instead of the button.
                Text(stringResource(R.string.nat_set_relogin), style = TickTheme.type.body, color = TickTheme.colors.text)
                DialogButton(stringResource(R.string.nat_web_relogin_button)) {
                    asked = null
                    relogin()
                }
            } else if (change != null) {
                val free = choice == BusyChoice.MARK
                DialogButton(stringResource(change)) {
                    asked = null
                    edits.launch {
                        val res = repo.calendars.setFree(title, free)
                        Toast.makeText(context.applicationContext, context.text(CalendarText.marked(res, title, free)), Toast.LENGTH_LONG).show()
                    }
                }
            }
            DialogButton(stringResource(R.string.cal_close), kind = ButtonKind.Ghost) { asked = null }
        }
    }
}

/** The name of a block: the chosen day, or "Overdue"; [end] stands at the end of the line. */
@Composable
private fun Heading(text: String, modifier: Modifier = Modifier, danger: Boolean = false, end: @Composable () -> Unit = {}) {
    val sp = TickTheme.spacing
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = sp.page, end = sp.pad, top = sp.pad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = TickTheme.type.label,
            fontWeight = FontWeight.Bold,
            color = if (danger) TickTheme.colors.danger else TickTheme.colors.text,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        end()
    }
}

/**
 * An appointment from a linked calendar (`busyItem` in public/calendarview.js): read-only and quiet next to the tasks,
 * with a bar in the colour of its calendar where a task has its tick box. An appointment that does not count as busy
 * says so; one from an informational calendar has a broken bar. A screen reader hears it as one sentence.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventRow(item: DayItem.EventItem, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val ev = item.event
    val title = ev.title.ifEmpty { stringResource(R.string.cal_busy) }
    val time = when (item.part) {
        DayPart.ALL_DAY -> stringResource(R.string.apick_allday)
        DayPart.FROM -> stringResource(R.string.condall_wait_from, item.time.orEmpty())
        DayPart.UNTIL -> stringResource(R.string.nat_cal_until, item.time.orEmpty())
        DayPart.BETWEEN -> item.time.orEmpty()
    }
    val free = if (ev.info) stringResource(R.string.cal_info_label) else if (ev.free) stringResource(R.string.cal_not_busy) else null
    val calendar = item.source?.let { it.name.ifEmpty { stringResource(R.string.cal_src_n, item.sourceNumber) } }
    val from = if (calendar != null) stringResource(R.string.cal_from_calendar_name, calendar) else stringResource(R.string.cal_from_calendar)
    val label = listOfNotNull(title, time, free, from).joinToString(", ")
    val bar = CalendarText.color(item.source, colors.accent, colors.muted).copy(alpha = if (ev.free) 0.55f else 1f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = label }
            .heightIn(min = 48.dp)
            .height(IntrinsicSize.Min)
            .padding(end = sp.pad),
    ) {
        Box(Modifier.width(48.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.width(4.dp).fillMaxHeight().padding(vertical = 9.dp).drawBehind {
                    val radius = CornerRadius(size.width / 2)
                    if (!ev.info) {
                        drawRoundRect(bar, cornerRadius = radius)
                    } else {
                        // Informational: a broken bar.
                        val dash = 5.dp.toPx()
                        var y = 0f
                        while (y < size.height) {
                            drawRoundRect(bar, Offset(0f, y), Size(size.width, minOf(dash, size.height - y)), radius)
                            y += dash * 1.7f
                        }
                    }
                },
            )
        }
        Column(Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = sp.gap), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(title, style = type.row, fontStyle = FontStyle.Italic, color = colors.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(sp.pad), verticalArrangement = Arrangement.spacedBy(sp.hair), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(time, style = type.meta, color = colors.muted, maxLines = 1)
                if (free != null) Text(free, style = type.meta, color = colors.muted, maxLines = 1)
                if (calendar != null) {
                    Text(
                        text = calendar,
                        style = type.small,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(TickTheme.shapes.small).background(bar.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

/**
 * The tip for someone without a linked calendar (`linkTip` in public/calendarview.js). Linking is done in the web
 * app; the tip says where, and can be hidden for good.
 */
@Composable
private fun LinkTip(modifier: Modifier = Modifier, onHide: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = sp.pad, vertical = sp.block).clip(RoundedCornerShape(12.dp)).background(colors.fill).padding(start = sp.page, end = sp.pad, top = sp.block),
        verticalArrangement = Arrangement.spacedBy(sp.hair),
    ) {
        Text(stringResource(R.string.cal_link_tip), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text)
        Text(stringResource(R.string.nat_cal_link_where), style = type.meta, color = colors.muted)
        Box(
            modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onHide).padding(horizontal = sp.block),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.cal_link_tip_hide), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.link)
        }
    }
}
