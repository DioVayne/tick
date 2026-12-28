package nl.detussenpartij.tick.feature.drive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.AccountSwitch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.drive.DrivePoint
import nl.detussenpartij.tick.core.drive.DriveRules
import nl.detussenpartij.tick.core.drive.DriveTasks
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.rememberTickZone
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.rememberAddButtons
import java.time.Instant

/**
 * What the shell runs while the app is shown (`startDriveMode` and `startWatch` in driveview.js): the phone's
 * locations go to [DriveState] for as long as the app is on the screen, and the driving screen opens when a drive
 * begins.
 */
@Composable
internal fun DriveWatch() {
    val context = LocalContext.current.applicationContext
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val work = LocalWorkDispatcher.current
    // Off for the account (Settings, or "Never"): the phone does not look where it is, as `startWatch`
    // of the web app does not with `CONFIG.driveMode === false`.
    val start = LocalFeatures.current?.context?.server ?: ServerConfig.NONE
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(start)
    val on = DriveFeature.on(config)
    LaunchedEffect(on) { if (!on) DriveState.reset() }
    if (!on) return
    // Only while Tick is visible (`visibilitychange`); back on the screen the watching starts again, and a
    // permission given meanwhile counts from then.
    LifecycleResumeEffect(Unit) {
        var watching: AutoCloseable? = null
        val starting = scope.launch {
            withContext(work) { DriveState.ahead(context) }
            watching = DriveState.watch(context, scope)
        }
        onPauseOrDispose {
            starting.cancel()
            watching?.close()
        }
    }
    val active by DriveState.active.collectAsState()
    LaunchedEffect(active) { if (active && DriveState.opens()) nav.open(DriveFeature.DEST) }
    // A minute of watching without one location: say what to look at, once.
    val noFix by DriveState.noFix.collectAsState()
    if (noFix) {
        TickDialog(onDismiss = DriveState::noFixSeen, title = stringResource(R.string.set_drive), text = stringResource(R.string.nat_drive_no_fix)) {
            DialogButton(stringResource(R.string.drive_no_fix_ok), onClick = DriveState::noFixSeen)
        }
    }
}

/**
 * "Driving mode" in Settings, under "On the road" (`driveRow` in public/settingsview.js): on the account, so for every device.
 * Switched on while Tick may not use the location, it says where to allow that; it never asks itself.
 */
@Composable
internal fun DriveSettings() {
    val context = LocalContext.current.applicationContext
    AccountSwitch(
        name = stringResource(R.string.set_drive),
        note = stringResource(R.string.nat_drive_note),
        read = { it.driveMode },
        save = { settings, on -> settings.setDriveMode(on) },
        after = { on, res ->
            if (on && res is Online.Ok && !DriveState.mayLocate(context)) Tell.show(context, context.getString(R.string.set_drive_no_location))
        },
    )
}

/**
 * The screen of driving mode (`paint` in driveview.js), all of it very large: the bar with "Not now" and "Never", that
 * stays in sight, then "New task…", the tasks nearby and of today with a big button each, how many other tasks there
 * are, and a big "Add task". There is no bottom bar (`Destination.alone`). It closes itself when the drive is over.
 */
@Composable
internal fun DriveScreen() {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val close = rememberClose()
    val actions = LocalTaskActions.current
    val features = LocalFeatures.current
    val settings = repo.settings
    val edits = LocalEditScope.current
    val zone = rememberTickZone()
    val clock = LocalClock.current
    val tasks by repo.openTasks.collectAsState(emptyList())
    val position by DriveState.position.collectAsState()
    val active by DriveState.active.collectAsState()
    // The drive is over, or "Not now": back to where you were. A task or "Add task" that was opened from here stays.
    var driven by rememberSaveable { mutableStateOf(false) } // seen a drive on this screen
    LaunchedEffect(active) {
        if (active) driven = true else if (driven) close()
    }

    val now = Instant.ofEpochMilli(clock())
    val shown = remember(tasks, position, now.epochSecond / 60, zone) { DriveRules.tasks(tasks, now, zone, position) }
    DriveContent(
        tasks = shown,
        position = position,
        now = now,
        onTick = { task -> actions.tick(task, tasks.filter { it.parentId == task.id && !it.done }) },
        onOpen = { task -> nav.open(Dest.TASK, task.id) },
        onAdd = { nav.open(Dest.ADD, TaskView.All.arg) },
        onNotNow = {
            DriveState.notNow(context)
            close()
        },
        // "Never" (`never` in driveview.js): off for this drive at once, and off on the account for every device.
        // Where the app may not change the account's settings (an older Tick, an older login) the feature goes off
        // on this phone instead, and Settings → Features brings it back.
        onNever = {
            DriveState.notNow(context)
            close()
            val app = context.applicationContext
            edits.launch {
                var done = true
                val said = if (settings.access.first() == SettingsAccess.OK) {
                    val res = settings.setDriveMode(false)
                    done = res is Online.Ok
                    when (res) {
                        is Online.Ok -> app.getString(R.string.drive_off_done)
                        Online.Offline -> app.getString(R.string.drive_off_failed, app.getString(R.string.set_online_only))
                        is Online.Refused -> app.getString(R.string.drive_off_failed, res.message?.takeIf { it.isNotBlank() } ?: res.key.orEmpty())
                    }
                } else {
                    features?.context?.user?.set(DriveFeature.id, false)
                    app.getString(R.string.nat_drive_off_phone)
                }
                Tell.show(app, said, ok = done)
            }
        },
    )
}

/** The screen from its state alone, so a test or a screenshot can show it without a drive. */
@Composable
internal fun DriveContent(
    tasks: DriveTasks,
    position: DrivePoint?,
    now: Instant,
    onTick: (Task) -> Unit,
    onOpen: (Task) -> Unit,
    onAdd: () -> Unit,
    onNotNow: () -> Unit,
    onNever: () -> Unit,
) {
    val colors = TickTheme.colors
    val zone = rememberTickZone()
    val language = LocalConfiguration.current.locales[0].language
    val times = remember(zone, language) { TaskTimes(zone, language) }
    val startOfToday = remember(now.epochSecond / 60, zone) { now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant() }
    Column(Modifier.fillMaxSize()) {
        // The bar (`.drive-bar`) stays at the top while the tasks scroll under it.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 6.dp)) {
            val beside = maxWidth >= 560.dp && LocalDensity.current.fontScale < 1.3f
            val card = Modifier.fillMaxWidth().clip(TickTheme.shapes.sheet).background(colors.accent.copy(alpha = 0.16f).compositeOver(colors.bg)).padding(horizontal = 14.dp, vertical = 12.dp)
            val says = @Composable { modifier: Modifier ->
                Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                    Icon(DriveIcons.Car, contentDescription = null, tint = colors.link, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.drive_detected), fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = colors.link, modifier = Modifier.semantics { heading() })
                }
            }
            val buttons = @Composable { modifier: Modifier ->
                Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BarButton(stringResource(R.string.drive_not_now), Modifier.weight(1f), onNotNow)
                    BarButton(stringResource(R.string.drive_never), Modifier.weight(1f), onNever)
                }
            }
            if (beside) {
                Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    says(Modifier.weight(1f))
                    buttons(Modifier.weight(1f))
                }
            } else {
                Column(card, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    says(Modifier)
                    buttons(Modifier)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 6.dp, bottom = 32.dp)) {
            // "New task…" at the top, as the bar above every list (`#add`).
            Row(
                Modifier.fillMaxWidth().clip(TickTheme.shapes.sheet).background(colors.accent.copy(alpha = 0.14f).compositeOver(colors.bg)).clickable(role = Role.Button, onClick = onAdd).heightIn(min = 62.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(26.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(TickIcons.Plus, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.ui_new_task) + "…", fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = colors.link, modifier = Modifier.weight(1f))
                // The microphone, as in the bar above every list.
                for (button in rememberAddButtons()) button(Task.INBOX)
            }

            if (tasks.near.isNotEmpty() && position != null) {
                Section(stringResource(R.string.drive_near))
                for (task in tasks.near) {
                    val place = remember(task.raw, position) { PlaceRules.of(task)?.let { DriveRules.nearest(position, it.spots) }?.first?.name }
                    DriveRow(task, place, onTick, onOpen)
                }
            }
            if (tasks.today.isNotEmpty()) {
                Section(stringResource(R.string.drive_today))
                for (task in tasks.today) {
                    // The time of today; one that is late with its date (`when`).
                    val at = task.remindAt
                    DriveRow(task, at?.let { if (it.isBefore(startOfToday)) times.full(it) else times.time(it) }, onTick, onOpen)
                }
            }
            if (tasks.near.isEmpty() && tasks.today.isEmpty()) Quiet(stringResource(R.string.drive_empty))
            if (tasks.rest > 0) Quiet(stringResource(R.string.drive_rest, tasks.rest.toString()))

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth().clip(TickTheme.shapes.sheet).background(colors.accent).clickable(role = Role.Button, onClick = onAdd).heightIn(min = 60.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(TickIcons.Plus, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.drive_add), fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText)
            }
        }
    }
}

@Composable
private fun BarButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier.clip(TickTheme.shapes.control).background(colors.card).clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = colors.text, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.muted, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 4.dp).semantics { heading() })
}

@Composable
private fun Quiet(text: String) {
    Text(text, fontSize = 21.sp, lineHeight = 28.sp, color = TickTheme.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 16.dp))
}

/** One task (`.drive-task`): the big round button ticks it off, the title opens it. */
@Composable
private fun DriveRow(task: Task, meta: String?, onTick: (Task) -> Unit, onOpen: (Task) -> Unit) {
    val colors = TickTheme.colors
    val check = stringResource(R.string.drive_check, task.title)
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).clickable(role = Role.Button) { onTick(task) }.semantics { contentDescription = check },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(48.dp).border(3.dp, colors.muted, CircleShape))
            }
            Spacer(Modifier.width(8.dp))
            Column(
                Modifier.weight(1f).clip(TickTheme.shapes.control).clickable(role = Role.Button) { onOpen(task) }.heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(task.title, fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                if (meta != null) Text(meta, fontSize = 18.sp, lineHeight = 23.sp, color = colors.muted)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
    }
}

/** The car of public/icons.js. */
internal object DriveIcons {
    val Car: ImageVector by lazy {
        ImageVector.Builder(name = "car", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes("M5 11l1.5-4.5A2 2 0 0 1 8.4 5h7.2a2 2 0 0 1 1.9 1.5L19 11M3 16v-3a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v3H3zM5 16v2h3v-2M16 16v2h3v-2M7 13.5h.01M17 13.5h.01"),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }
}
