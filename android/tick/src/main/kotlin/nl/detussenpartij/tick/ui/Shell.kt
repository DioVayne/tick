package nl.detussenpartij.tick.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.Keep
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.CrashBar
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.RightsWatch
import nl.detussenpartij.tick.WatchRights
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.agenda.LocalAgendaTexts
import nl.detussenpartij.tick.core.crash.CrashLog
import nl.detussenpartij.tick.core.crash.LocalCrashLog
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalBackdrop
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.LocalTellRoom
import nl.detussenpartij.tick.core.design.LookStore
import nl.detussenpartij.tick.core.design.PHOTO_EDGE
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.design.TellRoom
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickColors
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.aboveKeyboard
import nl.detussenpartij.tick.core.design.backdrop
import nl.detussenpartij.tick.core.design.barOnPhoto
import nl.detussenpartij.tick.core.design.buttonOnPhoto
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.design.lineOnPhoto
import nl.detussenpartij.tick.core.design.mix
import nl.detussenpartij.tick.core.design.photoCard
import nl.detussenpartij.tick.core.design.sideOnPhoto
import nl.detussenpartij.tick.core.design.titleOnPhoto
import nl.detussenpartij.tick.core.feature.BarMark
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.WatchesShell
import nl.detussenpartij.tick.core.nav.BarWish
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalBarWish
import nl.detussenpartij.tick.core.nav.LocalMenuPlace
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalOverScreen
import nl.detussenpartij.tick.core.nav.LocalOwnBar
import nl.detussenpartij.tick.core.nav.LocalPlace
import nl.detussenpartij.tick.core.nav.LocalScreenWidth
import nl.detussenpartij.tick.core.nav.LocalSideColumn
import nl.detussenpartij.tick.core.nav.LocalTitleBar
import nl.detussenpartij.tick.core.nav.LocalUnderneath
import nl.detussenpartij.tick.core.nav.MenuPlace
import nl.detussenpartij.tick.core.nav.Navigator
import nl.detussenpartij.tick.core.nav.OWN_BAR_FIELD
import nl.detussenpartij.tick.core.nav.OverScreen
import nl.detussenpartij.tick.core.nav.Place
import nl.detussenpartij.tick.core.nav.SideColumn
import nl.detussenpartij.tick.core.nav.TaskArg
import nl.detussenpartij.tick.core.nav.TitleBar
import nl.detussenpartij.tick.core.nav.Under
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.ForLogin
import nl.detussenpartij.tick.core.taskedit.LocalTaskEditTexts
import nl.detussenpartij.tick.core.taskedit.rememberDraftWaits
import nl.detussenpartij.tick.core.tasklist.Counts
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalListTexts
import nl.detussenpartij.tick.core.tasklist.LocalSelectedTask
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskTexts
import nl.detussenpartij.tick.core.tasklist.LocalTopCard
import nl.detussenpartij.tick.core.tasklist.LocalTrayRoom
import nl.detussenpartij.tick.core.tasklist.TaskActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.TopCard
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.core.tasklist.rememberTaskData
import nl.detussenpartij.tick.core.tasknotes.LocalNotesTexts
import nl.detussenpartij.tick.logic.Slot
import java.io.Serializable

/**
 * The whole app, from the first frame: the look the user chose, then by who is logged in nothing yet (the login is
 * still being read: an empty page, no spinner that flashes), the login screens, or the [Shell] with the tasks.
 *
 * @param fixedBase the only address this build logs in on (`BuildAddress.fixed`), or empty: the user may choose one.
 */
@Composable
fun AppRoot(
    features: FeatureRegistry,
    repo: TickRepository,
    actions: TaskActions,
    look: LookStore,
    fixedBase: String = "",
    lists: ListActions? = null,
    crashes: CrashLog? = null,
) {
    val chosen by look.look.collectAsState()
    TickTheme(mode = chosen.mode, palette = TickPalettes.byId(chosen.palette), textSize = chosen.textSize, density = chosen.density) {
        TickLocals(features, repo, actions, look, lists) {
            CompositionLocalProvider(LocalCrashLog provides crashes, LocalTellRoom provides remember { TellRoom() }) {
                val account by repo.account.collectAsStateWithLifecycle()
                // What was kept of the last time the app stopped by itself (CrashLog); without one there is nothing to wait for.
                val crash = crashes?.state?.collectAsStateWithLifecycle()?.value ?: CrashLog.State(loaded = true)
                val report = crash.report
                val featuresKnown by features.loaded.collectAsState()
                Column(Modifier.fillMaxSize().background(TickTheme.colors.bg)) {
                    if (report != null && crashes != null) CrashBar(report, onDismiss = crashes::dismiss)
                    // The bar stands under the status bar already: what is under the bar keeps no room for it again.
                    val under = if (report != null) Modifier.consumeWindowInsets(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)) else Modifier
                    Box(Modifier.weight(1f).fillMaxWidth().then(under)) {
                        when {
                            // Nothing yet: who is logged in, which features are on and whether the app stopped last time
                            // are still being read.
                            account == AccountState.Loading || !featuresKnown || !crash.loaded -> Unit
                            account is AccountState.LoggedOut -> {
                                SideEffect { crashes?.screen(Dest.LOGIN) }
                                features.destination(Dest.LOGIN)?.content?.invoke(fixedBase)
                            }
                            // For somebody else everything starts anew: what a screen remembers (what was typed in the
                            // composer, what a search found, the screens that were open) is of whoever was there.
                            else -> key(whose(repo, account)) {
                                // Stopped twice in a row with the same screen open: this time the task list, or Today when
                                // it was the task list that stopped, and not what was open. Its screens are kept at this
                                // place in the code, so never mixed up with those of the start that stopped (what is kept
                                // goes by the place of the call).
                                ForLogin {
                                    if (crash.safeStart) {
                                        Shell(features, backStack = rememberSaveable(saver = BackStack.Saver) { BackStack(ShellNav.safeStart(crash.avoid)) })
                                    } else {
                                        Shell(features)
                                    }
                                }
                            }
                        }
                        Leaving(repo)
                        ListTakenNote(repo)
                        TellNote(R.string.nat_ok, repo.sessions.peek())
                    }
                }
            }
        }
    }
}

/**
 * Who is logged in, as a key for what the screens keep: the same after the app was stopped by the system, and the same
 * for the whole of one login (a server may say only later whose key it is).
 */
@Composable
private fun whose(repo: TickRepository, account: AccountState): String {
    val now = (account as? AccountState.LoggedIn)?.let { it.base + "|" + it.userId }.orEmpty()
    return remember(repo.sessions.peek()) { now }
}

/**
 * Logging out is busy: says so over everything when it takes longer than a moment (it sends what waits and ends the
 * key first), and keeps the screen under it from being used meanwhile.
 */
@Composable
private fun Leaving(repo: TickRepository) {
    val leaving by repo.leaving.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(leaving) {
        shown = false
        if (leaving) {
            delay(LEAVING_SHOWN_AFTER_MS)
            shown = true
        }
    }
    if (!shown) return
    Box(
        modifier = Modifier.fillMaxSize().background(TickTheme.colors.bg.copy(alpha = 0.92f)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.nat_leaving), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

private const val LEAVING_SHOWN_AFTER_MS = 400L

/**
 * A task did not go to the list it was meant for: that list is gone and its name now belongs to a list that is shared
 * with others. Said over everything and until it was read, since it was done long ago, perhaps without a connection.
 */
@Composable
internal fun ListTakenNote(repo: TickRepository) {
    val taken by repo.listsTaken.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val now = taken
    if (now.isEmpty()) return
    val told = { scope.launch { repo.toldListTaken(now) }; Unit }
    val lines = now.map { stringResource(if (it.made) R.string.store_list_changed else R.string.nat_list_changed_stay, it.title, it.list) }
    TickDialog(onDismiss = told, title = stringResource(R.string.nat_list_changed_title), text = lines.joinToString("\n\n")) {
        DialogButton(stringResource(R.string.nat_ok), onClick = told)
    }
}

/**
 * What every screen finds around it: the data, ticking and Undo, the features, the look and the texts of a task row.
 * With [lists] a row can also be swiped, dragged and held for its menu; without it rows only tick and open.
 */
@Composable
fun TickLocals(features: FeatureRegistry, repo: TickRepository, actions: TaskActions, look: LookStore, lists: ListActions? = null, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalRepository provides repo,
        LocalTaskActions provides actions,
        LocalListActions provides lists,
        LocalFeatures provides features,
        LocalLookStore provides look,
        LocalTaskTexts provides AppTexts.task,
        LocalPickerTexts provides EditTexts.pickers,
        LocalAgendaTexts provides EditTexts.agenda,
        LocalRepeatTexts provides EditTexts.repeat,
        LocalNotesTexts provides EditTexts.notes,
        LocalListTexts provides AppTexts.list,
        LocalTaskEditTexts provides TimelineTexts.edit,
        content = content,
    )
}

/**
 * The frame around every screen, as the web app on a phone: the title with a quiet mark for the sync, the gear and the
 * button light/dark on top, the current screen, the bottom bar, and the drawer with the lists behind "More"; on a wide
 * screen without the bar, as the web app there ([Frame]), and from 1024 dp on with the open task in a third column
 * beside the list (ThirdColumn.kt). It knows no feature: the screens come
 * from the enabled features in [features] by the ids in [Dest], and an entry whose screen does not exist is not shown.
 *
 * The back stack, the open drawer, each screen's own state (where its list was scrolled to) and a sheet on top (the
 * text typed in it) survive a rotation and the system stopping the app. Draws edge to edge.
 */
@Composable
fun Shell(
    features: FeatureRegistry,
    backStack: BackStack = rememberBackStack(FeatureList.START),
    drawer: DrawerState = rememberDrawerState(DrawerValue.Closed),
) {
    val enabled by features.enabledFlow.collectAsState()
    val byId = remember(enabled) { FeatureRegistry.destinations(enabled).associateBy { it.id } }
    val repo = LocalRepository.current
    // What the phone does not allow while Tick needs it: for the dot on the gear, and for the screens.
    val phone = LocalContext.current.applicationContext
    val rights = remember(phone) { RightsWatch(phone) }
    rights.enabled = remember(enabled) { enabled.mapTo(mutableSetOf()) { it.id } }
    WatchRights(rights)
    val data = rememberTaskData()
    val counts by remember(data) { data.counts() }.collectAsStateWithLifecycle(Counts())
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val net = rememberNetLine(sync)
    val scope = rememberCoroutineScope()
    val holder = rememberSaveableStateHolder()
    val menuPlace = rememberSaveable(saver = MenuPlace.Saver) { MenuPlace() }
    val titleBar = remember { TitleBar() }
    val overScreen = remember { OverScreen() }
    val barWish = remember { BarWish() }
    val column = remember { SideColumn() }
    // The layout of this window: with the bar at the bottom, or wider (public/style.css).
    val frame = LocalWindowInfo.current.containerDpSize.let { ShellNav.frame(it.width.value, it.height.value) }
    val naming = rememberSaveable(saver = NewListName.Saver) { NewListName() }
    // A tablet that is turned: the menu beside the screen needs no drawer, and a list that was being named there goes on in the drawer.
    var wasBeside by rememberSaveable { mutableStateOf(frame == Frame.Beside) }
    val beside = frame == Frame.Beside
    LaunchedEffect(beside) {
        if (beside) drawer.snapTo(DrawerValue.Closed) else if (wasBeside && naming.on) drawer.snapTo(DrawerValue.Open)
        wasBeside = beside
    }

    // The card for a new task with something in it stays open, on whatever list is shown.
    val card = remember { TopCard() }
    val filled = rememberDraftWaits(repo.sessions.peek()) && Dest.ADD in byId
    val asked = backStack.screens.map { it.destination() }
    val screens = ShellNav.withCard(asked, filled, card.quiet)
    val cardAt = asked.indexOfLast { it.id == Dest.ADD }
    if (cardAt < asked.indexOfLast(ShellNav::isTaskScreen)) {
        // It is brought to that list; without anything in it there is only one when somebody opens it.
        if (filled) card.quiet = true else if (cardAt < 0) card.quiet = false
    }
    // Unless something else opened or closed a screen in this same frame: then the next one brings the card along.
    if (screens != asked) SideEffect { if (backStack.screens == asked) backStack.show(screens) }

    // The screens that exist now, the start screen first. When the start screen's feature is off: the tasks.
    val stack = screens.filter { it.id in byId }
        .ifEmpty { listOfNotNull(Screen.Destination(Dest.TASKS).takeIf { it.id in byId } ?: byId.keys.firstOrNull()?.let { Screen.Destination(it) }) }
    if (stack.isEmpty()) return
    // In a wide window the open task stands beside the screens, in the third column; everywhere else it lies over them.
    val inColumn = { it: Screen.Destination -> beside && byId[it.id]?.column == true }
    val open = stack.filter(inColumn).takeIf { it.size < stack.size }.orEmpty()
    val task = open.lastOrNull()
    val rest = if (task == null) stack else stack.filterNot(inColumn)
    // The screen that is drawn is the topmost that is not an overlay; an overlay (a sheet) is drawn over it.
    val at = rest.indexOfLast { byId[it.id]?.overlay != true }.coerceAtLeast(0)
    val below = rest.subList(0, at + 1)
    val shown = below.last()
    val over = rest.drop(at + 1)
    // The card for a new task stands in the list itself (TopCard); a task that is opened from that list lies over both.
    val inList = over.firstOrNull()?.takeIf { byId.getValue(it.id).inList && ShellNav.isTaskScreen(shown) }
    // A task that came after a sheet (from a notification) is what you see, as where it lies over everything.
    val overlay = over.lastOrNull()?.takeIf { it != inList && (task == null || stack.lastIndexOf(it) > stack.lastIndexOf(task)) }
    val screen = byId.getValue(shown.id)
    // The page it is a part of (a round of Tidy up): that is where you are, for the title and the bars.
    val whole = byId[screen.within] ?: screen
    // The screen a search lies in; it is the chosen one in the menu still.
    val places = below.filterNot(ShellNav::isSearch).ifEmpty { below }
    // On a phone the top bar is for Settings alone while you are in it, and there is no bar at the bottom.
    val ownBar = frame == Frame.Bar && !screen.alone && ShellNav.inSettings(below, byId.values.filter { it.place == NavPlace.BottomBar }.map { it.id })
    val bar = frame == Frame.Bar && !screen.alone && !ownBar && (!screen.noBar || barWish.bar)

    // The list "Tasks" goes back to from Today: the one that was open last.
    var lastList by rememberSaveable { mutableStateOf(TaskView.All.arg) }
    val view = ShellNav.view(shown)
    SideEffect { if (shown.id == Dest.TASKS && view != null && view != TaskView.Done) lastList = view.arg }
    // A list that is renamed or deleted elsewhere while it is on the screen: the screen goes along, or to all tasks.
    var knownLists by rememberSaveable { mutableStateOf(emptyMap<String, String>()) }
    // Going somewhere else is a reason to try again what could not be sent yet.
    val top = stack.last().key()
    LaunchedEffect(top) { repo.screenOpened() }
    LaunchedEffect(lists, stack) { knownLists = ShellNav.followLists(backStack, lists, knownLists) }
    // A sheet that was closed starts empty the next time; one that lies under another (a task under its subtask) is
    // still there when you come back. Screens keep their state anyway.
    val overlays = stack.filter { byId[it.id]?.overlay == true }.map { it.key() }.toSet()
    val lastOverlays = remember { mutableSetOf<String>() }
    SideEffect {
        (lastOverlays - overlays).forEach(holder::removeState)
        lastOverlays.clear()
        lastOverlays += overlays
    }
    // So does a screen that says so (Settings with its search), once it is not in the stack any more.
    val fresh = stack.filter { byId.getValue(it.id).fresh }.map { it.key() }
    var lastFresh by remember { mutableStateOf(fresh) }
    SideEffect {
        for (old in lastFresh - fresh.toSet()) holder.removeState(ShownKey(old))
        lastFresh = fresh
    }

    // What stands in the third column while no task is open there.
    val parts = remember(enabled) { enabled.flatMap { it.columnParts() }.sortedBy { it.order } }

    val hasToday = Dest.TODAY in byId
    val hasTasks = Dest.TASKS in byId
    // The list that was open last may be gone or have another name by now: then all tasks.
    fun tasks() = Screen.Destination(Dest.TASKS, ShellNav.listOrAll(lastList, lists.map { it.name }))
    fun go(to: Screen.Destination) {
        // The list that is there already leaves the task beside it open; another one closes it.
        val stays = if (to == below.lastOrNull { ShellNav.view(it) != null }) open else emptyList()
        ShellNav.go(backStack, to, tasks())
        stays.forEach(backStack::push)
        scope.launch { drawer.close() }
    }
    // The screens features put in the bar (the Calendar, Tidy up), from the bar or the drawer: a page in front of what
    // was there, as in the web app, so back goes there again.
    // An entry its feature does not offer right now is left out (Destination.offered: Tidy up, switched off for the account).
    val pages = remember(byId) { byId.values.filter { it.place == NavPlace.BottomBar && it.id != Dest.TODAY && it.id != Dest.TASKS }.sortedBy { it.order } }
        .filter { it.offered?.invoke() ?: true }
    // The other screens features put in the menu (Help), under Settings.
    val sidebar = remember(byId) { byId.values.filter { it.place == NavPlace.Sidebar && it.id != Dest.SETTINGS && it.id != Dest.TRASH }.sortedBy { it.order } }
    // Something new waits in the menu (the dot of "What's new" at Settings): "More" shows it too.
    val menuMark = (listOfNotNull(byId[Dest.SETTINGS]) + sidebar).firstNotNullOfOrNull { entry -> entry.mark?.invoke()?.takeIf { it.dot } }
    // Not a round of Tidy up: Settings opened there takes its place, and back leads to the page it was started from.
    val isPage = { it: Screen.Destination -> byId[it.id]?.let { page -> !page.overlay && page.within == null } == true }
    fun page(id: String, arg: String? = null) {
        when {
            id == Dest.TRASH -> ShellNav.go(backStack, Screen.Destination(id), tasks())
            // A page that is open stays as it is, also in a round of Tidy up.
            arg == null && (shown == Screen.Destination(id) || screen.within == id) && overlay == null -> Unit
            else -> ShellNav.openPage(backStack, Screen.Destination(id, arg), keep = inColumn, under = isPage)
        }
        scope.launch { drawer.close() }
    }

    fun add() {
        if (inList == null) {
            // A page in front of the tasks goes first: the card is in the list.
            val leaves = ShellNav.addLeaves(shown)
            val home = if (leaves) below.lastOrNull { ShellNav.isTaskScreen(it) || !ShellNav.addLeaves(it) } ?: tasks() else shown
            if (leaves && !backStack.popTo(home)) backStack.switchTo(home)
            card.quiet = false
            backStack.open(Dest.ADD, (ShellNav.view(home) ?: ShellNav.addView(below)).arg)
        }
        card.ask()
    }

    // For the report of a stop (CrashRecorder): which screen is open, by its id; never what is on it.
    val phoneBack = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val crashes = LocalCrashLog.current
    SideEffect { crashes?.screen(listOfNotNull(shown, overlay ?: task ?: inList).joinToString("+") { it.id }) }

    val gate = remember { FieldGate() }
    HiddenFieldEffect(stack.last(), drawer, gate)
    val lies = rememberUpdatedState(overlay != null || (task != null && !beside))
    val underneath = remember<() -> Boolean>(gate, drawer) { { gate.closed || lies.value || column.covered || drawer.targetValue == DrawerValue.Open } }
    // Back leaves a card with something in it open: it goes from the screen under it, and from the last one out of the app.
    val stays = filled && inList != null && stack.last() == inList
    val canGoBack = if (stays) screens.size > 2 else backStack.canGoBack
    fun back() {
        if (stays) backStack.show(screens.dropLast(2)) else backStack.pop()
    }
    BackHandler(enabled = canGoBack) { back() }
    // The widget and the app shortcuts name a screen to show, a notification its task (OpenRequests).
    fun navigator(own: Screen.Destination): Navigator = if (beside && !inColumn(own)) BesideNavigator(backStack, own) { byId[it]?.column == true } else backStack
    OpenRequestEffect(backStack, openTask = { navigator(shown).open(Dest.TASK, it) }) { it in byId }

    // The menu of a list that was held in the drawer lies over the drawer, and so does what it leads to (sharing the
    // list, reporting it). Every other sheet lies under it.
    val overDrawer = overlay != null && drawer.isOpen && menuPlace.list != null && frame != Frame.Beside
    // Where back leads from it, by name: a task says so on its back button (from over the card: to the list it is in).
    val under = (if (task != null && overlay == null) open.getOrNull(open.lastIndex - 1) ?: shown else stack.getOrNull(stack.lastIndex - 1)?.takeIf { overlay != null })
        ?.let { if (it == inList) shown else it }?.let { s -> byId.getValue(s.id).let { Under(s.id, s.arg, it.backTo?.invoke() ?: it.title?.invoke(s.arg) ?: it.label(), sentence = it.backTo != null) } }
    // Where a message stands (Tell): above the bar or the round buttons, unless a task lies over them (`.toast` in style.css).
    val tell = LocalTellRoom.current
    val floats = frame == Frame.Floating && !screen.alone && ShellNav.floats(shown) && !card.typing
    SideEffect {
        tell.under = when {
            (overlay ?: task)?.id == Dest.TASK || beside -> TellRoom.EDGE
            bar -> 80.dp
            floats -> 88.dp
            else -> TellRoom.EDGE
        }
    }
    // The card in the list hands what it draws there to [card]; what it opens (a picker) lies over the screen.
    // By its key, so a card that was a sheet over driving mode goes on in the list when the drive is over, and one in the
    // list goes on in another list.
    val layers: @Composable (List<Screen.Destination>) -> Unit = { shownLayers ->
        for (layer in shownLayers) key(layer.key()) {
            val aside = layer == task
            // After the screen under it: what that does with back (Settings ends its search) waits until the sheet is gone.
            // Beside a screen that was opened later the task waits for its turn.
            BackHandler(enabled = if (layer == inList && stays) canGoBack else !aside || layer == stack.last()) { back() }
            // What one of them opens over the window lies over the other: the picker of the task, or of the card in the list.
            val height = when {
                layer == overlay -> SHEET
                (aside && column.covered) || (layer == inList && card.covered) -> OPENED
                else -> 0f
            }
            // The same boxes for a task over the screen and one beside it, so it goes on when a tablet is turned.
            Box(Modifier.fillMaxSize().zIndex(height)) {
                Box(if (aside) Modifier.align(Alignment.CenterEnd).width(columnWidth()).fillMaxHeight().covered(overlay != null || overScreen.content != null || card.covered) else Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalTopCard provides card.takeIf { layer == inList }, LocalSideColumn provides column.takeIf { aside }, LocalNavigator provides navigator(layer)) {
                        holder.SaveableStateProvider(layer.key()) { InPlace(layer, under.takeIf { layer == overlay || aside }) { byId.getValue(layer.id).content(layer.arg) } }
                    }
                }
            }
        }
    }

    val onAdd: (() -> Unit)? = if (Dest.ADD !in byId) null else ({ add() })
    // Today | Tasks, where there is no bar at the bottom: on top and in the menu.
    val switch: @Composable (Color, Boolean, Modifier) -> Unit = { tray, fill, modifier ->
        val onTasks = view != null && view != TaskView.Today && view != TaskView.Done
        ViewSwitch(
            counts, today = view == TaskView.Today, tasks = onTasks, tray = tray, modifier = modifier, fill = fill,
            // With very large letters on a small screen the icons do, so the title keeps its room.
            names = if (fill) LocalDensity.current.fontScale <= 1.4f else LocalWindowInfo.current.containerDpSize.width / LocalDensity.current.fontScale >= 480.dp,
            onToday = { go(Screen.Destination(Dest.TODAY)) },
            onTasks = { if (onTasks) scope.launch { drawer.close() } else go(tasks()) },
        )
    }
    val menu: @Composable (Boolean) -> Unit = { closed ->
        DrawerContent(
            counts = counts,
            lists = lists,
            current = ShellNav.view(places.last()).takeIf { overlay == null || overDrawer || beside },
            hasToday = hasToday,
            hasTasks = hasTasks,
            settings = byId[Dest.SETTINGS],
            trash = byId[Dest.TRASH],
            more = sidebar,
            open = (screen.within ?: shown.id).takeIf { overlay == null || overDrawer || beside },
            closed = closed,
            onView = { go(ShellNav.screen(it)) },
            onOpen = { page(it.id) },
            pages = pages,
            onPage = { page(it.id) },
            onAccount = if (Dest.SETTINGS in byId) ({ page(Dest.SETTINGS, ShellNav.ACCOUNT) }) else null,
            onNewList = if (hasTasks) ({ name -> go(ShellNav.screen(TaskView.OneList(name))) }) else null,
            // The menu opens at the row, over the drawer, which stays as it is.
            onListMenu = if (Dest.LIST_MENU in byId) ({ name -> backStack.open(Dest.LIST_MENU, name) }) else null,
            sharedMark = Dest.LIST_SHARE in byId,
            naming = naming,
            switch = if (frame == Frame.Bar || !(hasToday && hasTasks)) null else ({ switch(sideBlock(), true, Modifier.padding(bottom = 8.dp)) }),
        )
    }

    // The photo behind the app (core/design/Backdrop.kt): it lies still, whatever happens on it.
    val backdrop = enabled.firstNotNullOfOrNull { feature -> feature.backdrop?.let { photo -> key(feature.id) { photo() } } }
    CompositionLocalProvider(LocalNavigator provides backStack, LocalMenuPlace provides menuPlace, LocalBackdrop provides backdrop, LocalRights provides rights) {
        // Features that watch while the app is shown and open a screen of their own (driving mode).
        for (watcher in remember(enabled) { enabled.filterIsInstance<WatchesShell>() }) watcher.Watch()
        ModalNavigationDrawer(
            drawerState = drawer,
            // Over a task or another sheet a sideways swipe is not for the menu, which lies under it.
            gesturesEnabled = !beside && (overlay == null && overScreen.content == null || drawer.isOpen),
            drawerContent = {
                // As wide as the web app's (`min(280px, 85vw)`); with large text a little wider, for the names.
                val width = (LocalWindowInfo.current.containerDpSize.width * 0.85f).coerceAtMost(280.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.2f))
                val says = stringResource(R.string.ui_menu)
                ModalDrawerSheet(
                    drawerState = drawer,
                    drawerShape = RectangleShape,
                    modifier = Modifier.width(width).semantics { contentDescription = says }.covered(overDrawer),
                    drawerContainerColor = TickTheme.colors.side,
                    drawerContentColor = TickTheme.colors.text,
                ) {
                    // Out of sight it is not there for the keys of a keyboard either: Tab would go through all its rows first.
                    OnlyInSight(drawer) { menu(drawer.isClosed && !wasBeside) }
                }
            },
        ) {
            // Where the screen was touched last, for what a feature draws over the app (the confetti of a tick).
            val tap = remember { TapPlace() }
            val focus = LocalFocusManager.current
            Box(
                Modifier.fillMaxSize().backdrop().pointerInput(tap) { tap.follow(this) }
                    // A tap next to the card for a new task (in the list, the bars or the menu beside them) ends the typing, as in a web page.
                    .then(if (inList != null && overlay == null && !column.covered) Modifier.pointerInput(card) { card.besides(this) { focus.clearFocus() } } else Modifier),
            ) {
                // Under a sheet or a panel the screen is not there for a screen reader, as it is not for a finger.
                Row(Modifier.fillMaxSize().covered(overlay != null || overScreen.content != null || (inList != null && card.covered) || (task != null && column.covered))) {
                    val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    if (beside) SideMenu(Modifier.windowInsetsPadding(edges.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))) { menu(false) }
                    // With nothing that stands in a third column there is none, and the screen has its room.
                    val third = beside && (parts.isNotEmpty() || byId.values.any { it.column })
                    var room by remember { mutableStateOf<Dp?>(null) }
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalUnderneath provides underneath, LocalNavigator provides navigator(shown), LocalScreenWidth provides room.takeIf { beside }, LocalSelectedTask provides task?.takeIf { it.id == Dest.TASK }?.let { TaskArg.parse(it.arg)?.id }) {
                    // Its own colour also under the bar and beside it, but nothing over a photo.
                    val page = if (backdrop == null) screen.page?.invoke() else null
                    Box(
                        Modifier.weight(1f).fillMaxHeight().then(if (page == null) Modifier else Modifier.background(page))
                            .then(if (beside) Modifier.onSizeChanged { room = with(density) { it.width.toDp() } }.consumeWindowInsets(edges.only(if (third) WindowInsetsSides.Horizontal else WindowInsetsSides.Start)) else Modifier),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        // Not beside the menu: the bar "New task…" is there (`#fab` is for windows under 1024 px), and not while a new task is typed.
                        val floating = floats
                        // The card on a photo is as wide as the page without one, with the photo beside it.
                        Column(Modifier.fillMaxHeight().then(if (frame == Frame.Bar) Modifier else Modifier.windowInsetsPadding(edges.only(WindowInsetsSides.Horizontal)).then(if (beside) Modifier else Modifier.widthIn(max = if (backdrop == null) WIDE_CONTENT else WIDE_CONTENT + PHOTO_EDGE * 2))).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            // The screen a search lies over: what it shows before anything is typed.
                            val searched = below.dropLast(1).lastOrNull { byId[it.id]?.overlay != true }?.takeIf { ShellNav.isSearch(shown) }?.let { Under(it.id, it.arg, byId.getValue(it.id).label()) }
                            // A screen without the bottom bar (driving mode) stands in the task screen under it: its name, its search,
                            // and the menu instead of the way back.
                            val named = below.lastOrNull(ShellNav::isTaskScreen)?.takeIf { screen.alone } ?: shown
                            val own = LocalDensity.current
                            CompositionLocalProvider(LocalDensity provides if (screen.alone) Density(own.density, own.fontScale * ALONE_TEXT) else own) {
                                // On a phone on its side the keyboard leaves one line under the bar: it makes room for the card.
                                if (inList != null && onlyTheCard(card.typing)) Spacer(Modifier.windowInsetsPadding(edges.only(WindowInsetsSides.Top)))
                                else TopBar(
                                    modifier = if (frame != Frame.Floating) Modifier else Modifier.widthIn(max = WIDE_CONTENT),
                                    // Beside the menu nothing goes under the bar, so there it has no surface of its own.
                                    bare = beside,
                                    title = (if (named == shown) whole else byId.getValue(named.id)).let { it.title?.invoke(named.arg) ?: it.label() },
                                    color = page ?: TickTheme.colors.bg,
                                    // In Settings on a phone it does what the phone's own back does: first the search ends.
                                    onBack = if (ownBar) ({ if (at > 0) phoneBack?.onBackPressed() else go(tasks()) }) else if (at > 0 && !screen.alone && ShellNav.hasBack(shown, whole.place)) ({ if (task == null) backStack.popTo(below[at - 1]) else backStack.close(shown.id, shown.arg) }) else null,
                                    onMenu = if (!beside && (screen.alone || frame == Frame.Floating)) ({ scope.launch { drawer.open() }; Unit }) else null,
                                    // While a sheet or the menu lies over it the field cannot be typed in (LocalUnderneath).
                                    field = if (ownBar && ShellNav.hasField(shown)) titleBar.content ?: { Spacer(Modifier.height(OWN_BAR_FIELD)) } else titleBar.content.takeIf { ShellNav.isSearch(shown) }?.let { inBar ->
                                        { Box(Modifier.focusProperties { canFocus = !underneath() }) { inBar() } }
                                    },
                                    // The name of a list of your own opens its menu.
                                    onTitle = ShellNav.view(named)?.let(ShellNav::menuList)?.takeIf { Dest.LIST_MENU in byId }?.let { name ->
                                        {
                                            menuPlace.atTitle()
                                            backStack.open(Dest.LIST_MENU, name)
                                        }
                                    },
                                    menuPlace = menuPlace,
                                    mark = {
                                if (!ownBar) SyncMarkView(sync, onRefused = { if (Dest.SETTINGS in byId) backStack.open(Dest.SETTINGS) })
                                if (frame == Frame.Floating && !screen.alone && hasToday && hasTasks && !ShellNav.isSearch(shown)) switch(TickTheme.colors.onBar(page), false, Modifier.padding(end = 2.dp))
                            },
                            menuMark = menuMark,
                                    net = net,
                                    buttons = if (ownBar) emptyList() else buildList {
                                        // Searching starts from a screen with tasks, or from the trash.
                                        val search = ShellNav.search(named)?.takeIf { it.id in byId }
                                        if (search != null) add(BarButton(TickIcons.Search, stringResource(R.string.ui_search)) { backStack.open(search.id, search.arg) })
                                        else if (ShellNav.isSearch(shown)) add(BarButton(TickIcons.Search, stringResource(R.string.nat_search_close)) { if (task == null) backStack.pop() else backStack.close(shown.id, shown.arg) })
                                        // Settings in one tap, as `#btn-gear` of the web app: directly left of light/dark, blue while
                                        // Settings is open, with the dot of "What's new", or a more pressing one while the phone
                                        // does not allow something Tick needs.
                                        val settings = byId[Dest.SETTINGS]
                                        if (settings != null && ShellNav.hasGear(shown)) {
                                            val news = settings.mark?.invoke()?.takeIf { it.dot }
                                            val missing = rights.rights.isNotEmpty()
                                            val says = if (missing) stringResource(R.string.nat_need_gear) else news?.description ?: settings.label()
                                            val dot = if (missing) BarDot.Missing else if (news != null) BarDot.News else null
                                            add(BarButton(TickIcons.Settings, says, selected = shown.id == Dest.SETTINGS, dot = dot) { ShellNav.openSettings(backStack, keep = inColumn, under = isPage) })
                                        }
                                        // Light or dark in one tap, as the web app has it at the right end of its top bar: always the
                                        // last one, so it stands in the same place on every screen. It changes the same choice as
                                        // Settings → Display (the look kept on this phone), so the whole app follows at once.
                                        val look = LocalLookStore.current
                                        ShellNav.themeSwitch(shown, dark = TickTheme.colors.isDark)?.let { switch ->
                                            add(BarButton(switch.icon, stringResource(switch.label)) { look.setMode(switch.to) })
                                        }
                                    },
                                )
                            }
                            Column(
                                Modifier.weight(1f).fillMaxWidth()
                                    .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(if (!bar) WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal))
                                    .photoCard(loose = frame != Frame.Bar),
                            ) {
                                // The whole card for a new task can be scrolled into view while the keyboard is there.
                                Box(Modifier.weight(1f).fillMaxWidth().then(if (inList != null) Modifier.aboveKeyboard() else Modifier)) {
                                    holder.SaveableStateProvider(ShownKey(shown.key())) { CompositionLocalProvider(LocalTitleBar provides titleBar, LocalTopCard provides card, LocalOverScreen provides overScreen, LocalBarWish provides barWish, LocalOwnBar provides ownBar, LocalTrayRoom provides if (floating) 66.dp else 0.dp) { InPlace(shown, searched) { screen.content(shown.arg) } } }
                                    // A task that was opened over a screen without task rows (from a notification) and deleted there.
                                    val listActions = LocalListActions.current
                                    if (!screen.undoBar && listActions != null) {
                                        val notices by listActions.notices.collectAsState()
                                        UndoTray(emptyList(), onUndo = {}, Modifier.align(Alignment.BottomCenter), notices) { listActions.undo(it) }
                                    }
                                }
                            }
                            val slot = ShellNav.slot(places)
                            val here = screen.within?.let { Screen.Destination(it) } ?: places.last()
                            if (bar) BottomBar(
                                slot = when {
                                    hasToday && hasTasks -> slot.target
                                    hasToday -> Slot.TODAY
                                    hasTasks -> Slot.TASKS
                                    else -> null
                                },
                                // With both task screens the slot points at the other one and is never "here"; with one it is a plain entry.
                                slotSelected = !(hasToday && hasTasks) && ShellNav.isTaskScreen(places.last()),
                                counts = counts,
                                entries = pages,
                                current = here.id,
                                moreSelected = ShellNav.moreSelected(here, pages.map { it.id }),
                                moreMark = menuMark,
                                onSlot = {
                                    val back = slot.back
                                    when {
                                        hasToday && hasTasks && back != null -> backStack.popTo(back)
                                        hasToday && (!hasTasks || slot.target == Slot.TODAY) -> go(Screen.Destination(Dest.TODAY))
                                        else -> go(tasks())
                                    }
                                },
                                onOpen = { page(it.id) },
                                onAdd = onAdd,
                                onMore = { scope.launch { drawer.open() } },
                            )
                        }
                        if (floating) Box(Modifier.matchParentSize().windowInsetsPadding(edges.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
                            RoundButtons(pages, onOpen = { page(it.id) }, onAdd = onAdd)
                        }
                    }
                    }
                    if (third) ColumnPlace {
                        if (task == null) CompositionLocalProvider(LocalNavigator provides ColumnNavigator(backStack, { byId[it]?.within != null }) { id, arg -> page(id, arg) }) { EmptyColumn(parts, whole.id) }
                    }
                }
                // What the screen opens over itself and its bars (the week grid of a round); a task or a sheet lies over that.
                overScreen.content?.let { over -> Box(Modifier.fillMaxSize().zIndex(OVER_SCREEN)) { over() } }
                layers(listOfNotNull(inList, task, overlay.takeIf { !overDrawer }).sortedBy(stack::lastIndexOf))
                Box(Modifier.fillMaxSize().zIndex(APP_LAYER)) { for (feature in enabled) feature.appLayer?.let { layer -> key(feature.id) { layer(tap::recent) } } }
            }
        }
        // Last, so it goes before what the screens and sheets do with back: a drawer that was pulled open over a sheet or
        // a block of Settings closes first, not what lies under it.
        if (drawer.isOpen) BackHandler { scope.launch { drawer.close() } }
        // And before the drawer the menu of one of its lists.
        if (overDrawer) layers(listOfNotNull(overlay))
    }
}

/** What lies over what, over the screen and the open task beside it: what the screen opens over itself, a picker of the task or of the card for a new one, a sheet, what features draw over everything. */
private const val OVER_SCREEN = 1f
private const val OPENED = 2f
private const val SHEET = 3f
private const val APP_LAYER = 4f

/** [content] has its size but no place while the [drawer] is shut; it is there from the first move of a finger. */
@Composable
private fun OnlyInSight(drawer: DrawerState, content: @Composable () -> Unit) = Layout(content) { measurables, constraints ->
    val parts = measurables.map { it.measure(constraints) }
    val width = parts.maxOfOrNull { it.width } ?: 0
    layout(width, parts.maxOfOrNull { it.height } ?: 0) {
        val at = drawer.currentOffset
        if (!at.isNaN() && at > 0.5f - width) for (part in parts) part.place(0, 0)
    }
}

/** The menu beside the screen on a wide window (`#side` from 1024 px), with a line between the two. */
@Composable
private fun SideMenu(modifier: Modifier, content: @Composable () -> Unit) {
    val colors = TickTheme.colors
    val says = stringResource(R.string.ui_menu)
    Row(Modifier.fillMaxHeight().background(sideOnPhoto(colors.side))) {
        Box(modifier.width(SIDE_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)).fillMaxHeight().semantics { contentDescription = says }) { content() }
        VerticalDivider(thickness = 1.dp, color = colors.line)
    }
}

/** Shut for the moment the typing is taken away: the field in the top bar does not get it back then. */
private class FieldGate {
    var closed = false
}

/**
 * What opens over a field that is being typed in ends the typing there: the keyboard goes, and no letter lands in a
 * field nobody sees (the search under a task opened from it). What the field holds stays. It works while the change is
 * put on the screen, so before a field of the new [top] asks for the keyboard.
 */
@Composable
private fun HiddenFieldEffect(top: Screen.Destination, drawer: DrawerState, gate: FieldGate) {
    val keyboard by rememberUpdatedState(LocalSoftwareKeyboardController.current)
    val focus = LocalFocusManager.current
    fun leave() {
        keyboard?.hide()
        // Android gives what is let go straight to the first thing on the screen, which is that field in the top bar.
        gate.closed = true
        focus.clearFocus()
        gate.closed = false
    }
    val last = remember { arrayOf(top) }
    DisposableEffect(top) {
        if (last[0] != top) leave()
        last[0] = top
        onDispose { }
    }
    LaunchedEffect(drawer) { snapshotFlow { drawer.targetValue }.collect { if (it == DrawerValue.Open) leave() } }
}

/**
 * Where the app was touched last, in px of the box the screens are drawn in. It only looks: every touch goes on to
 * what is under the finger.
 */
private class TapPlace {
    private var at: Offset? = null
    private var time = 0L

    suspend fun follow(scope: PointerInputScope) = scope.awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        at = down.position
        time = SystemClock.uptimeMillis()
    }

    /** The place of a touch of a moment ago, or null: what happens now was not done by a finger on the screen. */
    fun recent(): Offset? = at?.takeIf { SystemClock.uptimeMillis() - time < 2_000 }
}

/** Which feature screen draws this place in the app. A new kind of [Screen] gets its line here. */
private fun Screen.destination(): Screen.Destination = when (this) {
    is Screen.Destination -> this
}

/** Tells [content] which screen it is, so it can close itself and nothing else (`rememberClose`). */
@Composable
private fun InPlace(screen: Screen.Destination, under: Under? = null, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPlace provides remember(screen, under) { Place(screen.id, screen.arg, under) }, content = content)

/** The name a screen's own state is kept under. The card for a new task is one and the same on every list. */
private fun Screen.Destination.key(): String = id + "\u0000" + arg.orEmpty().takeUnless { id == Dest.ADD }.orEmpty()

/**
 * The name of the screen that is shown, for the holder of its state. The holder goes on from one screen to the next in
 * the same place, and Compose (runtime 1.11) then leaves the hash of the old name behind in the name it keeps the state
 * after that place under: what was typed in the open task beside the screen was lost when a tablet was turned. With
 * the same hash for every name there is nothing to leave behind. `ThirdColumnTest` holds it. A name of our own in the
 * state Android keeps, so R8 leaves this class as it is: the next version of the app reads it too.
 */
@Keep
private class ShownKey(private val name: String) : Serializable {
    override fun equals(other: Any?): Boolean = other is ShownKey && other.name == name
    override fun hashCode(): Int = 1

    private companion object {
        private const val serialVersionUID = 1L
    }
}

/**
 * A button of the top bar.
 *
 * @property label what a screen reader says for it.
 * @property selected its page is the one on the screen (the gear while Settings is open); null: it names no page.
 * @property dot something waits behind it.
 */
private class BarButton(
    val icon: ImageVector,
    val label: String,
    val selected: Boolean? = null,
    val dot: BarDot? = null,
    val onClick: () -> Unit,
)

/**
 * The top bar: the way back on a screen inside another (or with [onMenu] the drawer, on a screen without the bottom bar), the title, the mark of the sync and the [buttons], each 48 dp.
 * When it is narrow or the text is large the title gives way (…); the buttons always stay. With [onTitle] the title is
 * a button, with ▾ behind it (`.titlebtn` in public/style.css): the menu of the list. Where it stands goes to
 * [menuPlace], for the menu that opens under it. [field] takes the place of the title (the search). Under all that is
 * the place of [net], always as high, so nothing under the bar moves when it comes or goes ([NetPlace]).
 */
@Composable
private fun TopBar(title: String, onBack: (() -> Unit)?, onMenu: (() -> Unit)?, field: (@Composable () -> Unit)?, onTitle: (() -> Unit)?, menuPlace: MenuPlace, mark: @Composable () -> Unit, menuMark: BarMark?, net: NetLine?, buttons: List<BarButton>, color: Color, modifier: Modifier = Modifier, bare: Boolean = false) {
    val sp = TickTheme.spacing
    val photo = LocalBackdrop.current != null
    Column(
        modifier
            .fillMaxWidth()
            .then(if (photo && bare) Modifier else Modifier.background(barOnPhoto(color)))
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = BAR_BUTTON), verticalAlignment = Alignment.CenterVertically) {
            val start = onBack ?: onMenu
            if (start != null) {
                val name = stringResource(if (onBack != null) R.string.nat_back else R.string.ui_menu)
                val news = menuMark.takeIf { onBack == null }
                val says = news?.description?.let { "$name: $it" } ?: name
                Box(
                    Modifier.size(BAR_BUTTON).clip(CircleShape).clickable(role = Role.Button, onClick = start).semantics { contentDescription = says },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(BAR_SQUARE).buttonOnPhoto())
                    Icon(if (onBack != null) TickIcons.Back else TickIcons.Menu, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.size(22.dp))
                    if (news != null) Box(Modifier.align(Alignment.TopEnd).padding(9.dp).size(8.dp).clip(CircleShape).background(TickTheme.colors.accent))
                }
            } else {
                // The title itself starts at the edge of the page; the empty edge of its button lies before that.
                Spacer(Modifier.width(if (field != null || photo) sp.pad else sp.page - TITLE_EDGE))
            }
            if (field != null) Box(Modifier.weight(1f)) { field() } else Box(Modifier.weight(1f).onGloballyPositioned { menuPlace.title = Rect(it.positionInRoot(), it.size.toSize()) }) {
                Row(
                    Modifier
                        .then(
                            if (onTitle == null) Modifier else Modifier.heightIn(min = BAR_BUTTON).clip(TickTheme.shapes.control)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lists_menu), onClick = onTitle),
                        )
                        .semantics(mergeDescendants = true) { }
                        .padding(horizontal = if (photo) 0.dp else TITLE_EDGE)
                        .titleOnPhoto(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = TickTheme.type.title,
                        color = TickTheme.colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    )
                    if (onTitle != null) TitleArrow()
                }
            }
            mark()
            for (button in buttons) BarAction(button.icon, button.label, button.selected, button.dot, color, button.onClick)
            // With the empty edge of the last button: its square stands 8 dp from the side, as in the web app.
            Spacer(Modifier.width(sp.hair))
        }
        NetPlace(net)
    }
}

/** The empty edge left and right in the button of the title (`.titlebtn`). */
private val TITLE_EDGE = 6.dp

/**
 * The ▾ behind the name of a list: drawn, since not every phone has the sign in its letters. As small as in the web app,
 * and as there a little under the middle of the line.
 */
@Composable
private fun TitleArrow() {
    val colors = TickTheme.colors
    val scale = with(LocalDensity.current) { (TickTheme.type.title.fontSize.toDp() / 20.dp) }
    Canvas(Modifier.padding(start = 5.dp, top = 5.dp * scale).size(5.dp * scale, 4.dp * scale)) {
        drawPath(
            Path().apply {
                lineTo(size.width, 0f)
                lineTo(size.width / 2, size.height)
                close()
            },
            colors.muted,
        )
    }
}

/** How much larger the letters are on a screen that stands alone: 21 px where the web app has 16 (`html[data-drive]`). */
internal const val ALONE_TEXT = 1.3125f

/** A button of the top bar, to touch. */
private val BAR_BUTTON = 48.dp

/** The moon makes the screen dark, the sun makes it light: the icons of `#btn-lightdark` in public/index.html. */
internal val ThemeSwitch.icon: ImageVector
    get() = when (this) {
        ThemeSwitch.ToDark -> TickIcons.Moon
        ThemeSwitch.ToLight -> TickIcons.Sun
    }

/** What a tap does, in the web app's own words ("Dark screen", "Light screen"): the name a screen reader says. */
internal val ThemeSwitch.label: Int
    @StringRes get() = when (this) {
        ThemeSwitch.ToDark -> R.string.ui_theme_dark
        ThemeSwitch.ToLight -> R.string.ui_theme_light
    }

/** The square of a button of the top bar, as it is drawn, and its icon (`.iconbtn` in public/style.css). */
private val BAR_SQUARE = 36.dp
private val BAR_ICON = 18.dp

/** The square of a button on a bar of [color]: light grey, or the colour of a card where the bar itself is that grey (Settings). */
private fun TickColors.onBar(color: Color?): Color = if (color == fill) card else fill

/** The dot at the corner of a button of the top bar. */
internal enum class BarDot {
    /** Something new waits there: small and blue (`.newdot`). */
    News,

    /** Something is wrong that only the person can put right: larger, in the colour of a warning and loose from the button. */
    Missing,
}

/**
 * A button of the top bar: a grey icon on a light grey square with round corners, with 48 dp to touch around it, and
 * what it does for a screen reader. With [selected] true it is blue (`#btn-gear[aria-pressed="true"]`), and with a
 * [dot] something waits there. [bar] is the colour it stands on.
 */
@Composable
internal fun BarAction(icon: ImageVector, label: String, selected: Boolean? = null, dot: BarDot? = null, bar: Color = TickTheme.colors.bg, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(Modifier.size(BAR_BUTTON)) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics {
                contentDescription = label
                if (selected != null) this.selected = selected
            },
            contentAlignment = Alignment.Center,
        ) {
            val on = selected == true
            Box(Modifier.size(BAR_SQUARE).clip(TickTheme.shapes.control).background(if (on) mix(colors.fill, colors.accent, 0.14f) else if (LocalBackdrop.current != null) colors.bg else colors.onBar(bar)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = if (on) colors.accent else colors.muted, modifier = Modifier.size(BAR_ICON))
            }
        }
        val edge = (BAR_BUTTON - BAR_SQUARE) / 2
        when (dot) {
            BarDot.News -> Box(Modifier.align(Alignment.TopEnd).padding(edge + 3.dp).size(8.dp).clip(CircleShape).background(colors.accent))
            // On the corner of the square, with a ring around it in the colour of the bar.
            BarDot.Missing -> Box(
                Modifier.align(Alignment.TopEnd).padding(top = edge - 2.5.dp, end = edge - 4.dp).size(14.dp).clip(CircleShape).background(bar).padding(2.dp).clip(CircleShape).background(colors.bell),
            )
            null -> Unit
        }
    }
}

/**
 * The mark at the end of the top bar: nothing while all is well (see [ShellNav.syncMark]). A refused change asks for
 * attention: red, and a tap opens Settings, where it can be tried again or dropped. Fetching that takes long has a small
 * turning ring. What there is to say about the connection stands at the foot of the bar ([NetPlace]).
 */
@Composable
private fun SyncMarkView(sync: SyncState, onRefused: () -> Unit) {
    var slowSync by remember { mutableStateOf(false) }
    LaunchedEffect(sync.syncing) {
        if (sync.syncing) delay(800)
        slowSync = sync.syncing
    }
    when (ShellNav.syncMark(sync, slowSync)) {
        SyncMark.None -> Unit
        SyncMark.Refused -> {
            val label = stringResource(R.string.nat_refused)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRefused).semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Icon(TickIcons.Info, contentDescription = null, tint = TickTheme.colors.danger, modifier = Modifier.size(22.dp))
            }
        }
        SyncMark.Syncing -> MarkBusy(stringResource(R.string.nat_syncing))
    }
}

/**
 * What the line at the foot of the top bar says now (`renderNet` in public/render.js): there is no connection, and
 * whether something made here still waits for it; or a change that takes long to be sent. Null while all is well.
 */
@Composable
private fun rememberNetLine(sync: SyncState): NetLine? {
    var slowSave by remember { mutableStateOf(false) }
    LaunchedEffect(sync.waiting > 0, sync.offline) {
        slowSave = false
        if (sync.waiting > 0 && !sync.offline) {
            delay(2_000)
            slowSave = true
        }
    }
    return ShellNav.netLine(sync, slowSave)
}

/**
 * Where that line stands on every screen (`#net` in public/style.css): the lowest 1rem of the top bar, which is there
 * with or without a [line], and grows with the letters. One line, cut off with …; nothing to tap, and under the 48 dp of
 * the buttons. The place itself is always there, so a screen reader hears each change once, and nothing when only the
 * screen changes. On a photo the words have a surface of their own.
 */
@Composable
private fun NetPlace(line: NetLine?) {
    val type = TickTheme.type
    val colors = TickTheme.colors
    val text = line?.let { stringResource(it.text) }
    Box(
        Modifier.fillMaxWidth().height(with(LocalDensity.current) { type.rem.toDp() }).padding(horizontal = TickTheme.spacing.pad).semantics {
            liveRegion = LiveRegionMode.Polite
            if (text != null) contentDescription = text
        },
        contentAlignment = Alignment.Center,
    ) {
        if (text != null) Text(
            text = text,
            style = type.rowMeta.copy(lineHeight = type.rem),
            color = if (line == NetLine.Saving) colors.muted else colors.bell,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.lineOnPhoto().clearAndSetSemantics { },
        )
    }
}

/** The words of the line. */
private val NetLine.text: Int
    @StringRes get() = when (this) {
        NetLine.Offline -> R.string.render_offline
        NetLine.OfflineWaiting -> R.string.render_pending_offline
        NetLine.Saving -> R.string.render_pending
    }

/** The small turning ring: something is on its way. */
@Composable
private fun MarkBusy(label: String) {
    CircularProgressIndicator(
        modifier = Modifier.padding(horizontal = TickTheme.spacing.block).size(16.dp).semantics { contentDescription = label },
        color = TickTheme.colors.muted,
        strokeWidth = 2.dp,
    )
}

/**
 * The bar at the bottom, as public/bottombar.js: one slot that swaps between Today (with the number of tasks for today,
 * red when one is overdue) and Tasks (without a number), the round "+" in the middle and More, which opens
 * the drawer. Other screens that features put in the bar stand left of the "+" (order below 50) or right of it.
 */
@Composable
private fun BottomBar(
    slot: Slot?,
    slotSelected: Boolean,
    counts: Counts,
    entries: List<Destination>,
    current: String,
    moreSelected: Boolean,
    moreMark: BarMark?,
    onSlot: () -> Unit,
    onOpen: (Destination) -> Unit,
    onAdd: (() -> Unit)?,
    onMore: () -> Unit,
) {
    val colors = TickTheme.colors
    val label = stringResource(R.string.bb_nav)
    // Its own surface, apart from the tasks: white in the light, deeper than the page in the dark.
    val surface = if (colors.isDark) colors.side else colors.bg
    Column(Modifier.fillMaxWidth().background(surface)) {
        HorizontalDivider(thickness = 1.dp, color = colors.text.copy(alpha = if (colors.isDark) 0.17f else 0.13f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = TickTheme.spacing.tight)
                .semantics { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (slot) {
                Slot.TODAY -> {
                    // The number can be switched off (Settings, "Counter on the icon"), as in public/bottombar.js.
                    val look by LocalLookStore.current.look.collectAsState()
                    val due = if (look.counter) counts.due else 0
                    val description = if (due == 0) stringResource(R.string.bb_today) else if (counts.late > 0) stringResource(R.string.today_open_count_late, counts.due, counts.late) else stringResource(R.string.today_open_count, counts.due)
                    BarItem(
                        label = stringResource(R.string.bb_today), icon = TickIcons.Sun, selected = slotSelected, onClick = onSlot, modifier = Modifier.weight(1f),
                        badge = ShellNav.badge(due), badgeColor = if (counts.late > 0) colors.danger else colors.accent, badgeInk = if (counts.late > 0) colors.bg else colors.accentText, description = description,
                    )
                }
                Slot.TASKS -> BarItem(label = stringResource(R.string.bb_tasks), icon = TickIcons.Checkbox, selected = slotSelected, onClick = onSlot, modifier = Modifier.weight(1f))
                null -> Unit
            }
            for (entry in entries) if (entry.order < 50) EntryItem(entry, current, surface, onOpen)
            if (onAdd != null) {
                val add = stringResource(R.string.ui_new_task)
                Box(Modifier.width(72.dp).heightIn(min = 58.dp), contentAlignment = Alignment.Center) {
                    // The round button stands a little above the bar, with a rim in the bar's colour.
                    Box(
                        modifier = Modifier
                            .offset(y = (-20).dp)
                            .size(60.dp)
                            .shadow(4.dp, CircleShape)
                            .clip(CircleShape)
                            .background(surface)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .clickable(role = Role.Button, onClick = onAdd)
                            .semantics { contentDescription = add },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TickIcons.Plus, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(26.dp))
                    }
                }
            }
            for (entry in entries) if (entry.order >= 50) EntryItem(entry, current, surface, onOpen)
            val more = stringResource(R.string.bb_more)
            BarItem(
                more, TickIcons.Menu, selected = moreSelected, onClick = onMore, modifier = Modifier.weight(1f),
                dot = moreMark != null, description = moreMark?.description?.let { "$more: $it" },
            )
        }
    }
}

/**
 * The entry of a screen a feature put in the bar, with its own mark when it has one ([Destination.mark]): a quiet grey
 * number, what a screen reader says, another colour for the icon (as "Tidy up" in public/bottombar.css).
 */
@Composable
private fun RowScope.EntryItem(entry: Destination, current: String, surface: Color, onOpen: (Destination) -> Unit) {
    val colors = TickTheme.colors
    val mark = entry.mark?.invoke()
    BarItem(
        entry.label(), entry.icon, selected = entry.id == current, onClick = { onOpen(entry) }, modifier = Modifier.weight(1f),
        badge = ShellNav.badge(mark?.count ?: 0), badgeColor = colors.text.copy(alpha = 0.09f).compositeOver(surface),
        description = mark?.description, badgeInk = colors.text.copy(alpha = 0.7f), iconTint = mark?.tint,
    )
}

/** One entry of the bottom bar, with an optional number on its icon. */
@Composable
private fun BarItem(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = Color.Unspecified,
    description: String? = null,
    badgeInk: Color = Color.Unspecified,
    iconTint: Color? = null,
    dot: Boolean = false,
) {
    val colors = TickTheme.colors
    val tint = if (selected) colors.link else colors.muted
    // With large text the number is larger too: it moves outward, so it does not cover the icon.
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Column(
        modifier = modifier
            .heightIn(min = 58.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                if (description != null) contentDescription = description
            }
            .padding(horizontal = TickTheme.spacing.hair, vertical = TickTheme.spacing.gap),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair, Alignment.CenterVertically),
    ) {
        Box {
            if (icon != null) Icon(icon, contentDescription = null, tint = if (selected) tint else iconTint ?: tint, modifier = Modifier.size(24.dp))
            if (badge != null) {
                Text(
                    text = badge,
                    style = TickTheme.type.tiny,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeInk.takeOrElse { Color.White },
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 12.dp * scale, y = (-5).dp * scale)
                        .clip(CircleShape)
                        .background(badgeColor)
                        .widthIn(min = 18.dp)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    textAlign = TextAlign.Center,
                )
            } else if (dot) {
                Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp).size(8.dp).clip(CircleShape).background(colors.accent))
            }
        }
        // One line, never cut off: with large text a long word ("Opruimen") is drawn a little smaller until it fits.
        val style = TickTheme.type.small
        Text(
            text = label,
            style = style,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.5f, maxFontSize = style.fontSize, stepSize = 0.5.sp),
            // Room next to it: two long labels side by side ("Vandaag", "Agenda") must not read as one.
            modifier = Modifier.padding(horizontal = TickTheme.spacing.hair),
        )
    }
}
