package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.crash.Shown
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.pickers.PickerFormats
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.Appointments
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.WallClock
import java.time.Instant
import java.time.LocalDate

/** So far from the edge the content of the web app starts (`#main`). */
private const val PAGE_EDGE = 8

/** The argument of [Dest.SETTINGS] that opens the settings of the calendars (`SettingsBlocks.arg` in the feature `settings`). */
private val CALENDAR_SETTINGS = "group-" + SettingsGroup.Calendars.name.lowercase()

/**
 * The Calendar: a month with what is on the chosen day under it (or next to it, see [MonthLayout]), or the agenda, one
 * running list of the coming days, as public/calendarview.js. The tasks open on a tap, the appointments of the linked
 * calendars explain themselves. Which of the two was chosen last is kept
 * on this phone; the Calendar always opens on today.
 *
 * Everything on the first frame comes from the phone: the tasks, and the appointments the server gave last time. They
 * are fetched again quietly when the screen opens and they are older than a quarter of an hour, every quarter while
 * it stays open, and on pulling down. Without a connection what there was stays, with a line that says so.
 *
 * What the web app does not have: the day under the month (there a tap on a day opens the agenda). And what nothing on
 * the screen shows: a swipe goes to another month, a long press on a
 * day starts a new task there, and a long press on a task offers to tick it (Undo is in the tray).
 *
 * Where it is, the chosen day too, survives a rotation and the system stopping the app.
 *
 * @param open the day the screen starts on, in the agenda; null: today, as it was left (month or agenda).
 * @param focus the key of the appointment it was opened for: marked, and in the middle of the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarScreen(open: LocalDate? = null, focus: String? = null) {
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    val config = LocalConfiguration.current
    val language = config.locales[0].language
    val context = LocalContext.current
    // "Try again" after the screen could not be worked out: the data is read and added up anew.
    var attempt by remember { mutableIntStateOf(0) }
    val data = remember(repo, actions, clock, work, language, attempt) { CalendarData(repo, actions.ticks, clock, language, work) }
    // Until the phone's own data is read (a moment after the start) nothing is drawn: no month that fills up later.
    val frame by remember(data) { data.frame }.collectAsStateWithLifecycle(null)
    // Read next to the data, so the disk is not waited for while drawing.
    val kept by produceState<CalendarKept?>(null, context) { value = withContext(work) { CalendarKept.read(context) } }
    val f = when (val shown = frame) {
        null -> return
        is Shown.Failed -> return CouldNotShow(shown.error) { attempt++ }
        is Shown.Ready -> shown.value
    }
    val had = kept ?: return
    val place = rememberSaveable(saver = CalendarPlace.Saver) {
        CalendarPlace(if (open == null) CalendarView(had.mode) else CalendarView(CalendarMode.Agenda, from = open.takeIf { it != f.today }))
    }
    var tipHidden by remember { mutableStateOf(had.tipHidden) }
    val model by remember(data, place) { data.model(snapshotFlow { place.view }) }.collectAsStateWithLifecycle(null)
    val m = when (val shown = model) {
        null -> return
        is Shown.Failed -> return CouldNotShow(shown.error) { attempt++ }
        is Shown.Ready -> shown.value
    }

    val colors = TickTheme.colors
    val type = TickTheme.type
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val edits = LocalEditScope.current
    val settingsAccess by remember(repo) { repo.settings.access }.collectAsStateWithLifecycle(SettingsAccess.OK)
    val relogin = rememberRelogin()
    val formats = remember(language) { PickerFormats(language) }
    val times = remember(f.zone, language) { TaskTimes(f.zone, language) }
    val nav = LocalNavigator.current
    val features = LocalFeatures.current
    val enabled = features?.enabledFlow?.collectAsState()?.value
    val opensTask = remember(enabled) { features?.destination(Dest.TASK) != null }
    // "A new task on this day" is the work of whoever draws the sheet for a new task: see AddOnDay.
    val canAdd = remember(enabled) { features?.destination(AddOnDay.DEST) != null }

    val server by repo.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    // A Tick from before the app's own login has nothing in that group of Settings: then its start screen.
    val hasSettings = remember(enabled, server) { enabled.orEmpty().any { feature -> feature.settings(server).any { it.group == SettingsGroup.Calendars } } }

    // The appointments: asked of the server only when this Tick has linked calendars at all.
    val calendarOn = server.flag(CalendarData.CALENDAR_FLAG)
    // Did the last fetch fail? Then what is shown may be old, and a line under the buttons says of when it is.
    val lastLoad by repo.calendars.lastLoad.collectAsStateWithLifecycle()
    val old = lastLoad?.let(CalendarText::old) == true
    var refreshing by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(calendarOn, owner) {
        if (!calendarOn) return@LaunchedEffect
        // Only while the app is on the screen; when it comes back, what the phone has may be old.
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val at = repo.calendars.state.first().at
            if (at == null || clock() - at >= Calendars.STALE_MS) repo.calendars.refresh()
            while (true) {
                delay(Calendars.STALE_MS)
                repo.calendars.refresh(renew = false)
            }
        }
    }
    val tip = Appointments.linkTipShown(on = calendarOn, loaded = m.loaded, linked = m.linked, dismissed = tipHidden)
    // A linked calendar that fell away, went silent or misses appointments of this phone.
    val notice = rememberLinkNotice(on = calendarOn && enabled.orEmpty().any { it.id == PhoneCalFeature.id })
    var asked by remember { mutableStateOf<Appointment?>(null) }

    val onMode = { mode: CalendarMode ->
        place.show(mode)
        CalendarKept.mode(context, mode)
    }
    val onAdd: ((LocalDate) -> Unit)? = if (canAdd) ({ day -> nav.open(AddOnDay.DEST, AddOnDay.arg(day)) }) else null
    val month = remember(place, f.today, canAdd, nav) {
        MonthActions(onDay = { place.choose(it, f.today) }, onAdd = onAdd)
    }
    val width = config.screenWidthDp.let { if (it > 600) CalendarWidth.Wide else if (it < 360) CalendarWidth.Narrow else CalendarWidth.Phone }
    val side = PAGE_EDGE.dp
    // The chosen day next to the month (MonthLayout.side): another day starts at its top.
    val dayList = rememberSaveable(m.day, saver = LazyListState.Saver) { LazyListState() }
    // Another view or another first day starts at its top; more days, a tick and midnight leave the list where it is.
    val list = rememberSaveable(m.mode, place.view.from.takeIf { m.mode == CalendarMode.Agenda }, saver = LazyListState.Saver) { LazyListState() }

    val marked = remember(m.lines, m.mode, focus) { if (focus == null || m.mode != CalendarMode.Agenda) -1 else m.lines.indexOfFirst { it.key == focus } }
    // What stands above the days in the list.
    val before = 1 + (if (old && m.linked && m.fetchedAt != null) 1 else 0) + (if (notice != null) 1 else 0) + (if (tip) 1 else 0)
    if (marked >= 0) LaunchedEffect(CalendarFocus.asked) {
        list.scrollToItem(before + marked)
        val seen = list.layoutInfo
        val row = seen.visibleItemsInfo.firstOrNull { it.key == focus } ?: return@LaunchedEffect
        list.scrollBy(row.offset - ((seen.viewportEndOffset + seen.viewportStartOffset - row.size) / 2f))
    }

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
        val space = PaddingValues(start = side, end = side, top = TickTheme.spacing.hair, bottom = 96.dp)
        val at = m.fetchedAt
        /** What both views have on top: the buttons, and a line or a tip when there is one. */
        fun LazyListScope.top(width: CalendarWidth) {
            item(key = "bar", contentType = "bar") {
                val title = if (place.view.mode == CalendarMode.Month) formats.month(place.month(f.today)) else times.day(WallClock.startOfDay(place.from(f.today), f.zone).plusSeconds(12 * 3600))
                CalendarBar(title, place.view.mode, width, onStep = { place.step(it, f.today) }, onToday = { place.today() }, onMode = onMode, modifier = Modifier.padding(bottom = 12.dp))
            }
            if (old && m.linked && at != null) {
                item(key = "old", contentType = "text") {
                    Text(stringResource(R.string.nat_cal_as_of, times.full(Instant.ofEpochMilli(at))), style = type.meta, color = colors.muted, modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp))
                }
            }
            if (notice != null) {
                item(key = "links", contentType = "links") {
                    LinkNoticeCard(notice, Modifier.padding(bottom = 14.dp), onOpen = if (hasSettings) ({ nav.open(Dest.SETTINGS, CALENDAR_SETTINGS) }) else null)
                }
            }
            if (tip) {
                item(key = "tip", contentType = "tip") {
                    LinkTip(Modifier.padding(top = 10.dp, bottom = 14.dp), onOpen = { nav.open(Dest.SETTINGS, CALENDAR_SETTINGS.takeIf { hasSettings }) }) {
                        tipHidden = true
                        CalendarKept.hideTip(context)
                    }
                }
            }
        }
        /** The rows, the same in both views. [move]: how a row moves when the list changes. */
        fun LazyListScope.rows(focus: String?, move: @Composable LazyItemScope.() -> Modifier) {
            items(m.lines, key = { it.key }, contentType = { it.javaClass }) { line ->
                val here = if (motion) move() else Modifier
                when (line) {
                    is AgendaLine.Head -> DayHead(line, first = line === m.lines.first(), here, onAdd = if (line.day != null && onAdd != null) ({ onAdd(line.day) }) else null)
                    is AgendaLine.OfTask -> TaskLine(
                        line, here,
                        onOpen = if (opensTask) ({ nav.open(Dest.TASK, line.task.id) }) else null,
                        onTick = if (line.tickable) ({ actions.tick(line.task, data.openKids(line.task.id)) }) else null,
                    )
                    is AgendaLine.OfEvent -> EventLine(line, if (line.key == focus) here.border(2.dp, colors.accent, TickTheme.shapes.small) else here, onClick = if (line.choice != null) ({ asked = line.event }) else null)
                }
            }
        }
        fun LazyListScope.legend() {
            if (m.legend.isNotEmpty()) item(key = "legend", contentType = "legend") { Legend(m.legend, Modifier.padding(top = 12.dp)) }
        }
        fun LazyListScope.grid(layout: MonthLayout) {
            item(key = "month", contentType = "month") {
                MonthGrid(place.month(f.today), place.day(f.today), f.today, f.weekStart, m.cells, formats, layout, month, onMonth = { place.showMonth(it, f.today) })
            }
        }
        /** The chosen day. Its rows only move up when one is ticked: another day is there at once, not through the old one. */
        fun LazyListScope.day() {
            rows(focus = null) { Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) }
            // The name of the day is the last line: nothing is on it (what is overdue may stand above it).
            if (m.lines.lastOrNull() is AgendaLine.Head) item(key = "empty", contentType = "text") { NothingOnDay(onAdd = if (onAdd != null) ({ onAdd(m.day) }) else null) }
        }
        if (m.mode == CalendarMode.Agenda) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = space) {
                top(width)
                rows(focus) { Modifier.animateItem() }
                if (m.lines.isEmpty()) {
                    item(key = "empty", contentType = "text") { Text(stringResource(R.string.cal_empty), style = type.body, color = colors.muted, modifier = Modifier.padding(vertical = 16.dp)) }
                }
                item(key = "more", contentType = "more") { MoreDays { place.more() } }
                legend()
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val layout = MonthLayout.of(maxWidth, maxHeight, textScale())
                if (layout.side) {
                    val pane = maxWidth * MonthLayout.SHARE
                    Row(Modifier.fillMaxSize()) {
                        LazyColumn(Modifier.width(pane).fillMaxHeight(), state = list, contentPadding = space) {
                            top(if (layout.wide) CalendarWidth.Wide else if (pane < 360.dp) CalendarWidth.Narrow else CalendarWidth.Phone)
                            grid(layout)
                            legend()
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = dayList, contentPadding = space) { day() }
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = space) {
                        top(width)
                        grid(layout)
                        day()
                        legend()
                    }
                }
            }
        }
        // Also what was deleted or moved on another screen a moment ago keeps its Undo here.
        val listActions = LocalListActions.current
        val notices = listActions?.notices?.collectAsState()?.value.orEmpty()
        Box(Modifier.align(Alignment.BottomCenter)) {
            UndoTray(m.tray, onUndo = { actions.undo(it) }, notices = notices, onNoticeUndo = { listActions?.undo(it) })
        }
    }

    val event = asked
    val choice = event?.let(Appointments::choice)
    if (event != null && choice != null) {
        val title = event.title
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
                        Tell.show(context.applicationContext, context.text(CalendarText.marked(res, title, free)), ok = res is Online.Ok)
                    }
                }
            }
            DialogButton(stringResource(R.string.cal_close), kind = ButtonKind.Ghost) { asked = null }
        }
    }
}
