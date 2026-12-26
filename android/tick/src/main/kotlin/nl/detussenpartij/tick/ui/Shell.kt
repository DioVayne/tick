package nl.detussenpartij.tick.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.CrashBar
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.crash.CrashLog
import nl.detussenpartij.tick.core.crash.LocalCrashLog
import nl.detussenpartij.tick.core.agenda.LocalAgendaTexts
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalBackdrop
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.LookStore
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.aboveKeyboard
import nl.detussenpartij.tick.core.design.backdrop
import nl.detussenpartij.tick.core.design.barOnPhoto
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.design.mix
import nl.detussenpartij.tick.core.design.photoCard
import nl.detussenpartij.tick.core.design.titleOnPhoto
import nl.detussenpartij.tick.core.feature.BarMark
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.WatchesShell
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalPlace
import nl.detussenpartij.tick.core.nav.LocalTitleBar
import nl.detussenpartij.tick.core.nav.Place
import nl.detussenpartij.tick.core.nav.TitleBar
import nl.detussenpartij.tick.core.nav.Under
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.ForLogin
import nl.detussenpartij.tick.core.taskedit.LocalTaskEditTexts
import nl.detussenpartij.tick.core.tasklist.Counts
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.ListColors
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalListTexts
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskTexts
import nl.detussenpartij.tick.core.tasklist.LocalTopCard
import nl.detussenpartij.tick.core.tasklist.TaskActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.TopCard
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.core.tasklist.rememberTaskData
import nl.detussenpartij.tick.core.tasknotes.LocalNotesTexts
import nl.detussenpartij.tick.logic.Slot

/**
 * The whole app, from the first frame: the look the user chose, then by who is logged in nothing yet (the login is
 * still being read: an empty page, no spinner that flashes), the login screens, or the [Shell] with the tasks.
 *
 * @param fixedBase the address this build is fixed on (`BuildConfig.TICK_BASE`), or empty: the login asks for one.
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
            CompositionLocalProvider(LocalCrashLog provides crashes) {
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
                                // Stopped twice in a row with the same screen open: this time the task list, and not what
                                // was open. Its screens are kept at this place in the code, so never mixed up with those of
                                // the start that stopped (what is kept goes by the place of the call).
                                ForLogin {
                                    if (crash.safeStart) {
                                        Shell(features, backStack = rememberSaveable(saver = BackStack.Saver) { BackStack(ShellNav.screen(TaskView.All)) })
                                    } else {
                                        Shell(features)
                                    }
                                }
                            }
                        }
                        Leaving(repo)
                        ListTakenNote(repo)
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
 * button light/dark on top, the current screen, the bottom bar, and the drawer with the lists behind "More". It knows no feature: the screens come
 * from the enabled features in [features] by the ids in [Dest], and an entry whose screen does not exist is not shown.
 *
 * The back stack, the open drawer, each screen's own state (where its list was scrolled to) and a sheet on top (the
 * text typed in it) survive a rotation and the system stopping the app. Draws edge to edge.
 */
@Composable
fun Shell(
    features: FeatureRegistry,
    backStack: BackStack = rememberBackStack(Screen.Destination(FeatureList.START)),
    drawer: DrawerState = rememberDrawerState(DrawerValue.Closed),
) {
    val enabled by features.enabledFlow.collectAsState()
    val byId = remember(enabled) { FeatureRegistry.destinations(enabled).associateBy { it.id } }
    val repo = LocalRepository.current
    val data = rememberTaskData()
    val counts by remember(data) { data.counts() }.collectAsStateWithLifecycle(Counts())
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val scope = rememberCoroutineScope()
    val holder = rememberSaveableStateHolder()
    val titleBar = remember { TitleBar() }

    // The screens that exist now, the start screen first. When the start screen's feature is off: the tasks.
    val stack = backStack.screens.map { it.destination() }.filter { it.id in byId }
        .ifEmpty { listOfNotNull(Screen.Destination(Dest.TASKS).takeIf { it.id in byId } ?: byId.keys.firstOrNull()?.let { Screen.Destination(it) }) }
    if (stack.isEmpty()) return
    // The screen that is drawn is the topmost that is not an overlay; an overlay (a sheet) is drawn over it.
    val at = stack.indexOfLast { byId[it.id]?.overlay != true }.coerceAtLeast(0)
    val below = stack.subList(0, at + 1)
    val shown = below.last()
    val over = stack.drop(at + 1)
    // The card for a new task stands in the list itself (TopCard); a task that is opened from that list lies over both.
    val inList = over.firstOrNull()?.takeIf { byId.getValue(it.id).inList && ShellNav.isTaskScreen(shown) }
    val overlay = over.lastOrNull()?.takeIf { it != inList }
    val card = remember { TopCard() }
    val screen = byId.getValue(shown.id)

    // The list "Tasks" goes back to from Today: the one that was open last.
    var lastList by rememberSaveable { mutableStateOf(TaskView.All.arg) }
    val view = ShellNav.view(shown)
    SideEffect { if (shown.id == Dest.TASKS && view != null && view != TaskView.Done) lastList = view.arg }
    // A list that is renamed or deleted elsewhere while it is on the screen: the screen goes along, or to all tasks.
    var knownLists by rememberSaveable { mutableStateOf(emptyMap<String, String>()) }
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
        for (old in lastFresh - fresh.toSet()) holder.removeState(old)
        lastFresh = fresh
    }

    val hasToday = Dest.TODAY in byId
    val hasTasks = Dest.TASKS in byId
    // The list that was open last may be gone or have another name by now: then all tasks.
    fun tasks() = Screen.Destination(Dest.TASKS, ShellNav.listOrAll(lastList, lists.map { it.name }))
    fun go(to: Screen.Destination) {
        backStack.switchTo(to)
        scope.launch { drawer.close() }
    }
    // From the drawer: on top of the screen that is there, and the drawer closes.
    fun over(id: String, arg: String? = null) {
        backStack.open(id, arg)
        scope.launch { drawer.close() }
    }
    // The screens features put in the bar (the Calendar, Tidy up), from the bar or the drawer: a page in front of the
    // task screen underneath, as in the web app, so back goes to the tasks again.
    // An entry its feature does not offer right now is left out (Destination.offered: Tidy up, switched off for the account).
    val pages = remember(byId) { byId.values.filter { it.place == NavPlace.BottomBar && it.id != Dest.TODAY && it.id != Dest.TASKS }.sortedBy { it.order } }
        .filter { it.offered?.invoke() ?: true }
    // The other screens features put in the menu (Help), under Settings.
    val sidebar = remember(byId) { byId.values.filter { it.place == NavPlace.Sidebar && it.id != Dest.SETTINGS && it.id != Dest.TRASH }.sortedBy { it.order } }
    // Something new waits in the menu (the dot of "What's new" at Settings): "More" shows it too.
    val menuMark = (listOfNotNull(byId[Dest.SETTINGS]) + sidebar).firstNotNullOfOrNull { entry -> entry.mark?.invoke()?.takeIf { it.dot } }
    fun page(id: String) {
        val under = below.lastOrNull(ShellNav::isTaskScreen)
        if (under != null) {
            backStack.popTo(under)
            backStack.open(id)
        } else {
            backStack.switchTo(Screen.Destination(id))
        }
        scope.launch { drawer.close() }
    }

    fun add() {
        if (inList == null) {
            // A page in front of the tasks goes first: the card is in the list.
            val leaves = ShellNav.addLeaves(shown)
            val home = if (leaves) below.lastOrNull { ShellNav.isTaskScreen(it) || !ShellNav.addLeaves(it) } ?: tasks() else shown
            if (leaves && !backStack.popTo(home)) backStack.switchTo(home)
            backStack.open(Dest.ADD, (ShellNav.view(home) ?: ShellNav.addView(below)).arg)
        }
        card.ask()
    }

    // For the report of a stop (CrashRecorder): which screen is open, by its id; never what is on it.
    val crashes = LocalCrashLog.current
    SideEffect { crashes?.screen(listOfNotNull(shown, overlay ?: inList).joinToString("+") { it.id }) }

    HiddenFieldEffect(stack.last(), drawer)
    BackHandler(enabled = backStack.canGoBack) { backStack.pop() }
    // The widget and the app shortcuts name a screen to show, a notification its task (OpenRequests).
    OpenRequestEffect(backStack) { it in byId }

    // The photo behind the app (core/design/Backdrop.kt): it lies still, whatever happens on it.
    val backdrop = enabled.firstNotNullOfOrNull { feature -> feature.backdrop?.let { photo -> key(feature.id) { photo() } } }
    CompositionLocalProvider(LocalNavigator provides backStack, LocalBackdrop provides backdrop) {
        // Features that watch while the app is shown and open a screen of their own (driving mode).
        for (watcher in remember(enabled) { enabled.filterIsInstance<WatchesShell>() }) watcher.Watch()
        ModalNavigationDrawer(
            drawerState = drawer,
            // Over a task or another sheet a sideways swipe is not for the menu, which lies under it.
            gesturesEnabled = overlay == null || drawer.isOpen,
            drawerContent = {
                Drawer(
                    drawer = drawer,
                    counts = counts,
                    lists = lists,
                    current = view.takeIf { overlay == null },
                    hasToday = hasToday,
                    hasTasks = hasTasks,
                    settings = byId[Dest.SETTINGS],
                    trash = byId[Dest.TRASH],
                    more = sidebar,
                    open = shown.id.takeIf { overlay == null },
                    onView = { go(ShellNav.screen(it)) },
                    onOpen = { over(it.id) },
                    pages = pages,
                    onPage = { page(it.id) },
                    onNewList = if (Dest.NEW_LIST in byId) ({ over(Dest.NEW_LIST) }) else null,
                    onListMenu = if (Dest.LIST_MENU in byId) ({ name -> over(Dest.LIST_MENU, name) }) else null,
                    sharedMark = Dest.LIST_SHARE in byId,
                )
            },
        ) {
            // Where the screen was touched last, for what a feature draws over the app (the confetti of a tick).
            val tap = remember { TapPlace() }
            val focus = LocalFocusManager.current
            Box(
                Modifier.fillMaxSize().backdrop().pointerInput(tap) { tap.follow(this) }
                    // A tap in the list under the card for a new task ends the typing, as in a web page.
                    .then(if (inList != null && overlay == null) Modifier.pointerInput(card) { card.besides(this) { focus.clearFocus() } } else Modifier),
            ) {
                // Under a sheet or a panel the screen is not there for a screen reader, as it is not for a finger.
                // The screen a search lies over: what it shows before anything is typed.
                val searched = below.dropLast(1).lastOrNull { byId[it.id]?.overlay != true }?.takeIf { shown.id == Dest.SEARCH }?.let { Under(it.id, it.arg, byId.getValue(it.id).label()) }
                Column(Modifier.fillMaxSize().covered(overlay != null || (inList != null && card.covered))) {
                    // The search lies in the list it looks in: its field is in the place of the title, and the bars stay as they were.
                    val places = below.filter { it.id != Dest.SEARCH }.ifEmpty { below }
                    // A screen without the bottom bar (driving mode) stands in the task screen under it: its name, its search,
                    // and the menu instead of the way back.
                    val named = below.lastOrNull(ShellNav::isTaskScreen)?.takeIf { screen.alone } ?: shown
                    val own = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides if (screen.alone) Density(own.density, own.fontScale * ALONE_TEXT) else own) {
                        TopBar(
                            title = byId.getValue(named.id).let { it.title?.invoke(named.arg) ?: it.label() },
                            onBack = if (at > 0 && !screen.alone && shown.id != Dest.SEARCH) ({ backStack.popTo(below[at - 1]) }) else null,
                            onMenu = if (screen.alone) ({ scope.launch { drawer.open() }; Unit }) else null,
                            // While a sheet or the menu lies over it the field cannot be typed in: being the first of the screen it
                            // would else get the typing back as soon as it lost it.
                            field = titleBar.content.takeIf { shown.id == Dest.SEARCH }?.let { inBar ->
                                { Box(Modifier.focusProperties { canFocus = overlay == null && drawer.targetValue == DrawerValue.Closed }) { inBar() } }
                            },
                            mark = { roomFor -> SyncMarkView(sync, roomFor, onRefused = { if (Dest.SETTINGS in byId) backStack.open(Dest.SETTINGS) }) },
                            buttons = buildList {
                                // Searching starts from a screen with tasks; a list of your own has its menu behind the dots.
                                val searchFrom = ShellNav.view(named)?.let(ShellNav::searchFrom)?.takeIf { Dest.SEARCH in byId }
                                if (searchFrom != null) add(BarButton(TickIcons.Search, stringResource(R.string.ui_search)) { backStack.open(Dest.SEARCH, searchFrom.arg) })
                                else if (shown.id == Dest.SEARCH) add(BarButton(TickIcons.Search, stringResource(R.string.nat_search_close)) { backStack.pop() })
                                val menuOf = view?.let(ShellNav::menuList)?.takeIf { Dest.LIST_MENU in byId }
                                if (menuOf != null) add(BarButton(TickIcons.More, stringResource(R.string.lists_menu_named, menuOf), listMenu = true) { backStack.open(Dest.LIST_MENU, menuOf) })
                                // Settings in one tap, as `#btn-gear` of the web app: directly left of light/dark, blue while
                                // Settings is open, with the dot of "What's new".
                                val settings = byId[Dest.SETTINGS]
                                if (settings != null && ShellNav.hasGear(shown)) {
                                    val news = settings.mark?.invoke()?.takeIf { it.dot }
                                    add(BarButton(TickIcons.Settings, news?.description ?: settings.label(), selected = shown.id == Dest.SETTINGS, dot = news != null) { ShellNav.openSettings(backStack) })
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
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(if (screen.alone) WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal))
                            .photoCard()
                            // The whole card can be scrolled into view while the keyboard is there.
                            .then(if (inList != null) Modifier.aboveKeyboard() else Modifier),
                    ) {
                        holder.SaveableStateProvider(shown.key()) { CompositionLocalProvider(LocalTitleBar provides titleBar, LocalTopCard provides card) { InPlace(shown, searched) { screen.content(shown.arg) } } }
                        // A task that was opened over a screen without task rows (from a notification) and deleted there.
                        val listActions = LocalListActions.current
                        if (!screen.undoBar && listActions != null) {
                            val notices by listActions.notices.collectAsState()
                            UndoTray(emptyList(), onUndo = {}, Modifier.align(Alignment.BottomCenter), notices) { listActions.undo(it) }
                        }
                    }
                    val slot = ShellNav.slot(places)
                    if (!screen.alone) BottomBar(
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
                        current = places.last().id,
                        moreSelected = ShellNav.moreSelected(places.last(), pages.map { it.id }),
                        moreMark = menuMark,
                        onSlot = {
                            val back = slot.back
                            when {
                                hasToday && hasTasks && back != null -> backStack.popTo(back)
                                hasToday && (!hasTasks || slot.target == Slot.TODAY) -> backStack.switchTo(Screen.Destination(Dest.TODAY))
                                else -> backStack.switchTo(tasks())
                            }
                        },
                        onOpen = { page(it.id) },
                        onAdd = if (Dest.ADD !in byId) null else ({ add() }),
                        onMore = { scope.launch { drawer.open() } },
                    )
                }
                // The card in the list hands what it draws there to [card]; what it opens (a picker) lies over the screen.
                // By its key, so a card that was a sheet over driving mode goes on in the list when the drive is over.
                // Where back leads from it, by name: a task says so on its back button (from over the card: to the list it is in).
                val under = stack.getOrNull(stack.lastIndex - 1)?.takeIf { overlay != null }?.let { if (it == inList) shown else it }?.let { s -> byId.getValue(s.id).let { Under(s.id, s.arg, it.title?.invoke(s.arg) ?: it.label()) } }
                for (layer in listOfNotNull(inList, overlay)) key(layer.key()) {
                    // After the screen under it: what that does with back (Settings ends its search) waits until the sheet is gone.
                    BackHandler { backStack.pop() }
                    CompositionLocalProvider(LocalTopCard provides card.takeIf { layer == inList }) {
                        holder.SaveableStateProvider(layer.key()) { InPlace(layer, under.takeIf { layer == overlay }) { byId.getValue(layer.id).content(layer.arg) } }
                    }
                }
                for (feature in enabled) feature.appLayer?.let { layer -> key(feature.id) { layer(tap::recent) } }
            }
        }
        // Last, so it goes before what the screens and sheets do with back: a drawer that was pulled open over a sheet or
        // a block of Settings closes first, not what lies under it.
        if (drawer.isOpen) BackHandler { scope.launch { drawer.close() } }
    }
}

/**
 * What opens over a field that is being typed in ends the typing there: the keyboard goes, and no letter lands in a
 * field nobody sees (the search under a task opened from it). What the field holds stays. It works while the change is
 * put on the screen, so before a field of the new [top] asks for the keyboard.
 */
@Composable
private fun HiddenFieldEffect(top: Screen.Destination, drawer: DrawerState) {
    val keyboard by rememberUpdatedState(LocalSoftwareKeyboardController.current)
    val focus = LocalFocusManager.current
    fun leave() {
        keyboard?.hide()
        focus.clearFocus()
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

/** The name a screen's own state is kept under. */
private fun Screen.Destination.key(): String = id + "\u0000" + arg.orEmpty()

/**
 * A button of the top bar.
 *
 * @property label what a screen reader says for it.
 * @property selected its page is the one on the screen (the gear while Settings is open); null: it names no page.
 * @property dot something new waits behind it.
 * @property listMenu the menu of the list that is shown: where the title gets too narrow it moves into the title.
 */
private class BarButton(
    val icon: ImageVector,
    val label: String,
    val selected: Boolean? = null,
    val dot: Boolean = false,
    val listMenu: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The top bar: the way back, the title, the mark of the sync and the [buttons], each 48 dp. What gives way when it is
 * narrow or the text is large, in this order: the title (…), the words of the mark ([ShellNav.titleFits]), and then
 * the dots of the list: its name opens the menu instead, as the title of a list does in the web app
 * ([ShellNav.menuInTitle]). The other buttons always stay. [field] takes the place of the title (the search), and
 * [onMenu] that of the way back.
 */
@Composable
private fun TopBar(title: String, onBack: (() -> Unit)?, onMenu: (() -> Unit)?, field: (@Composable () -> Unit)?, mark: @Composable (roomFor: (String) -> Boolean) -> Unit, buttons: List<BarButton>) {
    val sp = TickTheme.spacing
    val type = TickTheme.type
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .background(barOnPhoto(TickTheme.colors.bg))
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        val density = LocalDensity.current
        val em = with(density) { type.title.fontSize.toPx() }
        val titleWidth = measurer.measure(title, type.title, maxLines = 1).size.width
        val room = constraints.maxWidth - with(density) { ((if (onBack != null || onMenu != null) BAR_BUTTON else sp.page) + sp.hair + BAR_BUTTON * buttons.size).roundToPx() }
        val inTitle = buttons.firstOrNull { it.listMenu }?.takeIf { ShellNav.menuInTitle(titleWidth, room, em) }
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            val start = onBack ?: onMenu
            if (start != null) {
                val says = stringResource(if (onBack != null) R.string.nat_back else R.string.ui_menu)
                Box(
                    Modifier.size(BAR_BUTTON).clip(CircleShape).clickable(role = Role.Button, onClick = start).semantics { contentDescription = says },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (onBack != null) TickIcons.Back else TickIcons.Menu, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.size(22.dp))
                }
            } else {
                Spacer(Modifier.width(if (field != null) sp.pad else sp.page))
            }
            if (field != null) Box(Modifier.weight(1f)) { field() } else BoxWithConstraints(Modifier.weight(1f)) {
                // The words of the mark stand beside the title as long as they leave it enough room; else only its dot does.
                val roomFor: (String) -> Boolean = { words ->
                    val left = constraints.maxWidth - measurer.measure(words, type.small, maxLines = 1).size.width - with(density) { (sp.block * 2 + MARK_DOT + sp.gap).roundToPx() }
                    ShellNav.titleFits(titleWidth, left, em)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val name = @Composable { modifier: Modifier ->
                        Text(
                            text = title,
                            style = type.title,
                            color = TickTheme.colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = modifier.titleOnPhoto().semantics { heading() },
                        )
                    }
                    if (inTitle == null) {
                        name(Modifier.weight(1f))
                    } else {
                        Row(
                            Modifier.weight(1f).heightIn(min = BAR_BUTTON).clip(TickTheme.shapes.control)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lists_menu), onClick = inTitle.onClick)
                                .semantics(mergeDescendants = true) { },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            name(Modifier.weight(1f, fill = false))
                            // The ▾ behind the name, as in the web app.
                            Icon(TickIcons.Chevron, contentDescription = null, tint = TickTheme.colors.muted, modifier = Modifier.padding(start = sp.hair).size(14.dp).rotate(90f))
                        }
                    }
                    mark(roomFor)
                }
            }
            for (button in buttons) if (button !== inTitle) BarAction(button.icon, button.label, button.selected, button.dot, button.onClick)
            // With the empty edge of the last button: its square stands 8 dp from the side, as in the web app.
            Spacer(Modifier.width(sp.hair))
        }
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

/**
 * A button of the top bar: a grey icon on a light grey square with round corners, with 48 dp to touch around it, and
 * what it does for a screen reader. With [selected] true it is blue (`#btn-gear[aria-pressed="true"]`), and with
 * [dot] something new waits there.
 */
@Composable
internal fun BarAction(icon: ImageVector, label: String, selected: Boolean? = null, dot: Boolean = false, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        Modifier.size(BAR_BUTTON).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics {
            contentDescription = label
            if (selected != null) this.selected = selected
        },
        contentAlignment = Alignment.Center,
    ) {
        val on = selected == true
        Box(Modifier.size(BAR_SQUARE).clip(TickTheme.shapes.control).background(if (on) mix(colors.fill, colors.accent, 0.14f) else if (LocalBackdrop.current != null) colors.bg else colors.fill), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (on) colors.accent else colors.muted, modifier = Modifier.size(BAR_ICON))
        }
        if (dot) Box(Modifier.align(Alignment.TopEnd).padding((BAR_BUTTON - BAR_SQUARE) / 2 + 3.dp).size(8.dp).clip(CircleShape).background(colors.accent))
    }
}

/**
 * The mark at the end of the top bar: nothing while all is well, and otherwise in a few quiet words or a small sign
 * what is going on (see [ShellNav.syncMark]). Only a refused change asks for attention: red, and a tap opens Settings,
 * where it can be tried again or dropped.
 */
@Composable
private fun SyncMarkView(sync: SyncState, roomFor: (String) -> Boolean, onRefused: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    var slowSync by remember { mutableStateOf(false) }
    var slowSave by remember { mutableStateOf(false) }
    LaunchedEffect(sync.syncing) {
        if (sync.syncing) delay(800)
        slowSync = sync.syncing
    }
    LaunchedEffect(sync.waiting > 0) {
        if (sync.waiting > 0) delay(2_000)
        slowSave = sync.waiting > 0
    }
    when (ShellNav.syncMark(sync, slowSync, slowSave)) {
        SyncMark.None -> Unit
        SyncMark.Refused -> {
            val label = stringResource(R.string.nat_refused)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRefused).semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Icon(TickIcons.Info, contentDescription = null, tint = colors.danger, modifier = Modifier.size(22.dp))
            }
        }
        SyncMark.Offline -> {
            val words = stringResource(R.string.render_offline)
            if (roomFor(words)) Text(words, style = type.small, color = colors.muted, modifier = Modifier.padding(horizontal = sp.block)) else MarkDot(words, colors.muted)
        }
        SyncMark.OfflineWaiting -> {
            val label = stringResource(R.string.render_pending_offline)
            val words = stringResource(R.string.render_offline)
            if (!roomFor(words)) MarkDot(label, colors.bell) else Row(
                modifier = Modifier.padding(horizontal = sp.block).semantics(mergeDescendants = true) { contentDescription = label },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(sp.gap),
            ) {
                Box(Modifier.size(MARK_DOT).clip(CircleShape).background(colors.bell))
                Text(words, style = type.small, color = colors.muted)
            }
        }
        SyncMark.Saving -> {
            val words = stringResource(R.string.render_pending)
            if (roomFor(words)) Text(words, style = type.small, color = colors.muted, modifier = Modifier.padding(horizontal = sp.block)) else MarkBusy(words)
        }
        SyncMark.Syncing -> MarkBusy(stringResource(R.string.nat_syncing))
    }
}

/** The mark without its words, where the title needs the room: a dot, that still says [label] to a screen reader. */
@Composable
private fun MarkDot(label: String, color: Color) {
    Box(Modifier.padding(horizontal = TickTheme.spacing.pad).size(MARK_DOT + 3.dp).clip(CircleShape).background(color).semantics { contentDescription = label })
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

/** The dot of a change that waits for a connection. */
private val MARK_DOT = 7.dp

/**
 * The bar at the bottom, as public/bottombar.js: one slot that swaps between Today (with the number of tasks for today,
 * red when one is overdue) and Tasks (with the number of open tasks), the round "+" in the middle and More, which opens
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
                        badge = ShellNav.badge(due), badgeColor = if (counts.late > 0) colors.danger else colors.accent, description = description,
                    )
                }
                Slot.TASKS -> BarItem(
                    label = stringResource(R.string.bb_tasks), icon = TickIcons.Checkbox, selected = slotSelected, onClick = onSlot, modifier = Modifier.weight(1f),
                    badge = ShellNav.badge(counts.open), badgeColor = colors.muted,
                )
                null -> Unit
            }
            for (entry in entries) if (entry.order < 50) EntryItem(entry, current, surface, onOpen)
            if (onAdd != null) {
                val add = stringResource(R.string.ui_new_task)
                Box(Modifier.weight(1f).heightIn(min = 58.dp), contentAlignment = Alignment.Center) {
                    // The round button stands a little above the bar, with a rim in the bar's colour.
                    Box(
                        modifier = Modifier
                            .offset(y = (-10).dp)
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
                    color = badgeInk.takeOrElse { if (colors.isDark && badgeColor == colors.muted) colors.bg else Color.White },
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 12.dp * scale, y = (-5).dp * scale)
                        .clip(CircleShape)
                        .background(badgeColor)
                        .widthIn(min = 17.dp)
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

/**
 * The drawer, as the sidebar of the web app: Today, all tasks, Inbox, every list with its colour and its number of
 * open tasks, "New list…", Completed, the trash and Settings; at the bottom who is logged in and where. Holding a list
 * opens its menu (a screen reader offers that as an action of the row).
 *
 * @param current the view on the screen, to mark its row; null when another screen (or a sheet) is in front.
 * @param open the id of the screen that is drawn, to mark the row of a page (Settings, the trash).
 * @param pages the screens features put in the bottom bar, which the drawer offers too.
 * @param more the other screens features put in the menu (Help), under Settings.
 */
@Composable
private fun Drawer(
    drawer: DrawerState,
    counts: Counts,
    lists: List<TaskList>,
    current: TaskView?,
    hasToday: Boolean,
    hasTasks: Boolean,
    settings: Destination?,
    trash: Destination?,
    more: List<Destination>,
    open: String?,
    onView: (TaskView) -> Unit,
    onOpen: (Destination) -> Unit,
    pages: List<Destination>,
    onPage: (Destination) -> Unit,
    onNewList: (() -> Unit)?,
    onListMenu: ((String) -> Unit)?,
    sharedMark: Boolean = false,
) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    val userName by repo.userName.collectAsStateWithLifecycle(null)
    val account by repo.account.collectAsStateWithLifecycle()
    val listColors = remember(lists) { ListColors.map(lists.map { it.name }) }
    val inbox = lists.firstOrNull { it.isInbox }
    val own = remember(lists) { lists.filter { !it.isInbox } }
    val menu = stringResource(R.string.ui_menu)
    ModalDrawerSheet(
        drawerState = drawer,
        modifier = Modifier.widthIn(max = 320.dp).semantics { contentDescription = menu },
        drawerContainerColor = colors.side,
        drawerContentColor = colors.text,
    ) {
        LazyColumn(Modifier.weight(1f).padding(horizontal = sp.pad), contentPadding = PaddingValues(vertical = sp.pad)) {
            if (hasToday) item(key = "today") {
                DrawerRow(stringResource(R.string.bb_today), current == TaskView.Today, { onView(TaskView.Today) }, icon = TickIcons.Sun, count = counts.due, danger = counts.late > 0)
            }
            if (hasTasks) {
                item(key = "all") {
                    DrawerRow(stringResource(R.string.ui_all), current == TaskView.All, { onView(TaskView.All) }, icon = TickIcons.All, count = counts.open)
                }
                item(key = "inbox") {
                    DrawerRow(Task.INBOX, current == TaskView.Inbox, { onView(TaskView.Inbox) }, icon = TickIcons.Inbox, count = inbox?.open ?: 0)
                }
                if (own.isNotEmpty() || onNewList != null) item(key = "lists") {
                    Text(
                        text = stringResource(R.string.ui_lists),
                        style = TickTheme.type.small,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.muted,
                        modifier = Modifier.padding(start = sp.block, top = sp.page, bottom = sp.tight).semantics { heading() },
                    )
                }
                items(own, key = { "list:" + it.name }) { list ->
                    val view = TaskView.OneList(list.name)
                    DrawerRow(
                        list.name, current == view, { onView(view) }, dot = listColors[list.name]?.let { Color(it) } ?: colors.muted, count = list.open,
                        onHold = onListMenu?.let { menu -> { menu(list.name) } }, holdLabel = stringResource(R.string.lists_menu),
                        shared = stringResource(R.string.slist_shared_list).takeIf { sharedMark && list.shared },
                    )
                }
                if (onNewList != null) item(key = "new-list") {
                    DrawerRow(stringResource(R.string.lists_new_list), false, onNewList, icon = TickIcons.Plus)
                }
                item(key = "rule") { HorizontalDivider(Modifier.padding(vertical = sp.pad), thickness = 1.dp, color = colors.line) }
                item(key = "done") {
                    DrawerRow(stringResource(R.string.ui_completed), current == TaskView.Done, { onView(TaskView.Done) }, icon = TickIcons.Done)
                }
            }
            // The screens of the bar are here too, by their own name and with their number (the Calendar, Tidy up).
            items(pages, key = { "page:" + it.id }) { page ->
                DrawerRow(page.title?.invoke(null) ?: page.label(), open == page.id, { onPage(page) }, icon = page.icon, count = page.mark?.invoke()?.count ?: 0)
            }
            if (trash != null) item(key = "trash") {
                DrawerRow(trash.label(), open == trash.id, { onOpen(trash) }, icon = trash.icon ?: TickIcons.Trash)
            }
            if (settings != null) item(key = "settings") {
                val mark = settings.mark?.invoke()
                DrawerRow(settings.label(), open == settings.id, { onOpen(settings) }, icon = settings.icon ?: TickIcons.Settings, news = mark?.takeIf { it.dot }?.description)
            }
            items(more, key = { "more:" + it.id }) { entry ->
                DrawerRow(entry.label(), open == entry.id, { onOpen(entry) }, icon = entry.icon ?: TickIcons.Info)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.line)
        val base = (account as? AccountState.LoggedIn)?.base.orEmpty()
        val host = base.substringAfter("://")
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = sp.page, vertical = sp.block),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sp.block),
        ) {
            Icon(TickIcons.User, contentDescription = null, tint = colors.muted, modifier = Modifier.size(22.dp))
            Column {
                userName?.let { Text(it, style = TickTheme.type.label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (host.isNotEmpty()) Text(host, style = TickTheme.type.small, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * A row of the drawer: an icon or the colour dot of a list, the name, and a number when there is something to count.
 * With [onHold] holding the row does that too ([holdLabel] says what, for a screen reader). With [news] a dot at the
 * end says something new waits there; [news] is what a screen reader says for the row then.
 */
@Composable
private fun DrawerRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    dot: Color? = null,
    count: Int = 0,
    danger: Boolean = false,
    onHold: (() -> Unit)? = null,
    holdLabel: String? = null,
    shared: String? = null,
    news: String? = null,
) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(TickTheme.shapes.control)
            .background(if (selected) colors.sel else Color.Transparent)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onHold, onLongClickLabel = holdLabel.takeIf { onHold != null })
            .semantics {
                this.selected = selected
                // "Settings, New": the dot, said in words.
                if (news != null) contentDescription = news
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = sp.block),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, contentDescription = null, tint = if (selected) colors.link else colors.muted, modifier = Modifier.size(20.dp))
            else if (dot != null) Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        }
        Text(
            text = label,
            style = TickTheme.type.row,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // A list that is shared with others: the two people of the web app's sidebar.
        if (shared != null) Icon(ShareIcons.Users, contentDescription = shared, tint = colors.muted, modifier = Modifier.size(16.dp))
        if (count > 0) Text(count.toString(), style = TickTheme.type.small, color = if (danger) colors.danger else colors.muted)
        // Something new waits behind this row.
        if (news != null) Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent))
    }
}
