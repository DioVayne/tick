package nl.detussenpartij.tick.feature.lists

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.max
import kotlin.math.roundToInt
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.Reporting
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.offered
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalMenuPlace
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.Navigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.reportsOn

/** Where the menu of a list is: the menu itself, the lists its tasks can go to, or one of its questions. */
internal enum class MenuStep { MAIN, TARGETS, RENAME, MERGE, MOVE, CLEAR, DELETE }

/**
 * The menu of the list [name] (`openListMenu` in public/listmenu.js), over the screen below: rename (onto the name of
 * another list the two become one, after a question), move its tasks to another list, clear what is done, and delete
 * it, with its tasks to Inbox or to the trash. Going back closes it wherever it is.
 *
 * Renaming, moving and deleting show at once and work without a connection; clearing what is done needs the server.
 * A screen of the list in the stack follows: it gets the new name, or closes when the list is gone.
 *
 * @param start and [startTarget] for a screenshot: open on that question.
 */
@Composable
internal fun ListMenu(name: String, start: MenuStep = MenuStep.MAIN, startTarget: String = "") {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val context = LocalContext.current
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val list = lists.firstOrNull { it.name == name }
    var step by rememberSaveable { mutableStateOf(start) }
    // The list the tasks go to (MOVE), or the list that has the typed name already (MERGE).
    var target by rememberSaveable { mutableStateOf(startTarget) }
    // The field starts with the name, selected; a screenshot of the merge question starts with the name that was typed.
    val first = if (start == MenuStep.MERGE && startTarget.isNotEmpty()) startTarget else name
    var typed by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(first, TextRange(0, first.length))) }
    val closing = rememberClose()
    val close = { closing(); Unit }
    val listArg = TaskView.OneList(name).arg
    val errand = rememberErrand("list-menu:$name") { MenuHere(nav, close) }
    val busy = errand.busy

    // The tasks of this list go to [to]: a new name, or the list they join.
    fun rename(to: String) = errand.run({ repo.renameList(name, to)?.also { LegacyWidget.listRenamed(context, name, it) } }) { now, here, _ ->
        here.close()
        if (now != null) here.nav.replace(Dest.TASKS, listArg, TaskView.OneList(now).arg)
    }

    fun delete(withTasks: Boolean) = errand.run({ repo.deleteList(name, withTasks) }) { gone, here, _ ->
        here.close()
        if (gone) here.nav.replace(Dest.TASKS, listArg, null)
    }

    fun clear(seen: List<String>) = errand.run({ repo.clearDone(name, seen) }) { res, here, _ ->
        context.say(OnlineText.failure(res) ?: OnlineText.cleared((res as? Online.Ok)?.count ?: 0), ok = res is Online.Ok)
        here.close()
    }

    // The notifications of a shared list, for yourself (`toggleNotify`): a message for every task someone ticks off.
    fun notify(share: ListShare) {
        val on = !share.notifyDone
        errand.run({ repo.sharing.setNotify(share.id, on) }) { res, here, _ ->
            context.say(OnlineText.failure(res, Say(R.string.share_online_only)) ?: Say(if (on) R.string.slist_notify_on else R.string.slist_notify_off), ok = res is Online.Ok)
            here.close()
        }
    }

    val open = list?.open ?: 0
    val cancel = stringResource(R.string.dialog_cancel)
    when (step) {
        MenuStep.MAIN -> MenuCard(name, close) {
            // Sharing is another feature's: its rows lead to that feature's screen, and are only there when it is.
            val share = { leave: Boolean -> close(); nav.open(Dest.LIST_SHARE, if (leave) name + "\nleave" else name) }
            for (item in ListMenuRules.items(list, sharing = offered(Dest.LIST_SHARE), reports = reportsOn() && offered(Dest.REPORT))) when (item) {
                ListMenuRules.Item.SHARE -> MenuRow(stringResource(R.string.slist_share_menu)) { share(false) }
                ListMenuRules.Item.MEMBERS -> MenuRow(stringResource(R.string.slist_shared_list)) { share(false) }
                ListMenuRules.Item.LEAVE -> MenuRow(stringResource(R.string.slist_leave), danger = true) { share(true) }
                ListMenuRules.Item.NOTIFY -> ListShare.of(list)?.let { MenuRow(stringResource(R.string.slist_notify), checked = it.notifyDone) { if (!busy) notify(it) } }
                ListMenuRules.Item.RENAME -> MenuRow(stringResource(R.string.lists_rename)) { step = MenuStep.RENAME }
                ListMenuRules.Item.MOVE -> MenuRow(stringResource(R.string.lists_move_tasks)) { step = MenuStep.TARGETS }
                ListMenuRules.Item.CLEAR -> MenuRow(stringResource(R.string.nat_clear_done)) { step = MenuStep.CLEAR }
                ListMenuRules.Item.REPORT -> MenuRow(stringResource(R.string.report_list_menu)) {
                    val shared = ListShare.of(list)
                    close()
                    if (shared != null) nav.open(Dest.REPORT, Reporting.arg(ReportTarget.list(shared.id), name, shared.owner.name))
                }
                ListMenuRules.Item.DELETE -> MenuRow(stringResource(if (list?.shared == true) R.string.slist_delete else R.string.lists_delete), danger = true) { step = MenuStep.DELETE }
            }
        }
        MenuStep.TARGETS -> MenuCard(name, close) {
            MenuRow(stringResource(R.string.lists_back), muted = true) { step = MenuStep.MAIN }
            for (other in ListMenuRules.targets(lists, name)) {
                MenuRow(other) {
                    target = other
                    step = MenuStep.MOVE
                }
            }
        }
        MenuStep.RENAME -> RenameField(typed, { typed = it }, onDismiss = close) {
            if (!busy) when (val to = ListMenuRules.rename(lists, name, typed.text)) {
                ListMenuRules.Rename.Nothing -> close()
                is ListMenuRules.Rename.Plain -> rename(to.to)
                is ListMenuRules.Rename.Merge -> {
                    target = to.target
                    step = MenuStep.MERGE
                }
                ListMenuRules.Rename.Shared -> context.say(Say(R.string.err_list_shared_merge))
            }
        }
        MenuStep.MERGE -> TickDialogInScreen(
            onDismiss = close,
            title = stringResource(R.string.lists_merge_title),
            text = stringResource(R.string.lists_merge_exists, typed.text.trim(), name),
        ) {
            DialogButton(stringResource(R.string.lists_merge), enabled = !busy) { rename(target) }
            DialogButton(cancel, kind = ButtonKind.Ghost, onClick = close)
        }
        MenuStep.MOVE -> TickDialogInScreen(
            onDismiss = close,
            title = stringResource(R.string.lists_move_title),
            text = stringResource(R.string.lists_merge_confirm, open, name, target),
        ) {
            DialogButton(stringResource(R.string.lists_move), enabled = !busy) { rename(target) }
            DialogButton(cancel, kind = ButtonKind.Ghost, onClick = close)
        }
        MenuStep.CLEAR -> {
            // The done tasks of a list are not on the screen, and the phone has only the newest of them. So the question
            // says how many there are now, and the answer is about those and not about what is ticked off elsewhere meanwhile.
            val found by produceState<DoneSearch?>(null, repo, name) { value = repo.completedIn(name) }
            val seen = (found as? DoneSearch.Page)?.tasks.orEmpty().map { it.id }
            TickDialogInScreen(onDismiss = close, title = stringResource(R.string.nat_clear_done_title), text = context.text(OnlineText.clearing(name, found))) {
                DialogButton(cancel, kind = ButtonKind.Ghost, onClick = close)
                DialogButton(stringResource(R.string.slist_clear), kind = ButtonKind.Danger, enabled = !busy && seen.isNotEmpty()) { clear(seen) }
            }
        }
        MenuStep.DELETE -> TickDialogInScreen(
            onDismiss = close,
            title = stringResource(R.string.lists_delete_title, name, open),
            // A shared list with members: they lose the list and its tasks, so the question names them.
            text = ListMenuRules.losers(list).takeIf { it.isNotEmpty() }
                ?.let { stringResource(R.string.slist_delete_confirm, name, it.joinToString(", ")) + " " + stringResource(R.string.slist_delete_inbox_note) }
                ?: stringResource(R.string.lists_delete_text),
        ) {
            DialogButton(stringResource(R.string.lists_delete_to_inbox), enabled = !busy) { delete(withTasks = false) }
            DialogButton(stringResource(R.string.lists_delete_tasks_too), kind = ButtonKind.Danger, enabled = !busy) { delete(withTasks = true) }
            DialogButton(cancel, kind = ButtonKind.Ghost, onClick = close)
        }
    }
}

/** Where the menu is when what it does is done: see [ListMenu]. */
private class MenuHere(val nav: Navigator, val close: () -> Unit)

/**
 * The card of the menu (`.menu` in public/style.css), right under what was tapped or held for it ([LocalMenuPlace]),
 * or above it where there is no room under it. There is no veil: a tap next to it closes it and does nothing else.
 */
@Composable
private fun MenuCard(name: String, onDismiss: () -> Unit, rows: @Composable () -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val shape = TickTheme.shapes.control
    val says = stringResource(R.string.lists_menu_named, name)
    val title = LocalMenuPlace.current.list == null
    AtMenuPlace(onDismiss, place = { at, size, room, dp ->
        val left = (at.left.roundToInt() + dp(8)).coerceIn(dp(8), max(dp(8), room.width - size.width - dp(8)))
        val under = at.bottom.roundToInt() + dp(if (title) 2 - TITLE_ROOM else 2)
        IntOffset(left, if (under + size.height > room.height - dp(8)) max(dp(8), at.top.roundToInt() - size.height - dp(2)) else under)
    }) {
        Column(
            Modifier
                // As wide as its longest word, between the two widths of the web app; with large text it may take more.
                .widthIn(min = 170.dp, max = 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
                .width(IntrinsicSize.Max)
                .shadow(6.dp, shape)
                .clip(shape)
                .background(colors.card)
                .border(1.dp, colors.line, shape)
                // A tap on the card itself is not a tap next to it.
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = says }
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.6f).dp)
                .verticalScroll(rememberScrollState())
                .padding(sp.tight),
        ) { rows() }
    }
}

/** How high a row of the menu is drawn (`.menu-item`). The rows lie against each other, so a finger has no more than this; with large text they grow. */
private val ITEM_HEIGHT = 34.dp

/** The title of the top bar has 48 dp for a finger where the web app has 36 (`.titlebtn`): the menu opens under what is drawn. */
private const val TITLE_ROOM = 6

/** A row of the menu. With [checked] it is a choice that is on or off, with a ✓ behind it while it is on. */
@Composable
private fun MenuRow(label: String, danger: Boolean = false, muted: Boolean = false, checked: Boolean? = null, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.small)
            .then(if (checked != null) Modifier.toggleable(value = checked, role = Role.Checkbox) { onClick() } else Modifier.clickable(role = Role.Button, onClick = onClick))
            .heightIn(min = ITEM_HEIGHT).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad),
    ) {
        Text(label, style = TickTheme.type.label, color = if (danger) colors.danger else if (muted) colors.muted else colors.text, modifier = Modifier.weight(1f))
        if (checked == true) Icon(TickIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
    }
}

/**
 * The name of the list as a field in its own place (`startRename` in public/listmenu.js), in the title or in the row of
 * the drawer. The keyboard's own button saves it; going back or a tap next to it leaves the name as it was.
 */
@Composable
private fun RenameField(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, onDismiss: () -> Unit, onDone: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val label = stringResource(R.string.lists_new_name)
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    val place = LocalMenuPlace.current
    val width = with(LocalDensity.current) { place.now.width.toDp() } - if (place.list == null) 8.dp else 0.dp
    // In the top bar it is as wide as the title may be: beside it stand the buttons, and the switch Today | Tasks.
    val least = if (place.list == null) 96.dp else 200.dp
    AtMenuPlace(onDismiss, place = { spot, size, room, dp ->
        val top = (spot.center.y - size.height / 2f).roundToInt()
        IntOffset(spot.left.roundToInt().coerceAtLeast(0), top.coerceIn(0, max(0, room.height - size.height - dp(8))))
    }) {
        Box(
            Modifier
                // A name in a narrow place still gets room to type.
                .width(width.coerceAtLeast(least))
                .clip(shape)
                .background(colors.card)
                .border(1.dp, colors.accent, shape)
                .semantics { paneTitle = label }
                .heightIn(min = 38.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = { next -> if (next.text.length <= ListRules.MAX_NAME) onValueChange(next.copy(text = next.text.replace("\n", " "))) },
                modifier = Modifier.fillMaxWidth().focusRequester(requester).semantics { contentDescription = label },
                textStyle = TickTheme.type.heading.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                singleLine = true,
            )
        }
    }
}

/**
 * Draws [content] over the screen at the place of the menu, above the keyboard. [place] gives its top left corner from
 * the place that was tapped, its own size and the room there is, all in px of this layer. Going back and a tap next to
 * it are [onDismiss].
 */
@Composable
private fun AtMenuPlace(onDismiss: () -> Unit, place: (at: Rect, size: IntSize, room: IntSize, dp: (Int) -> Int) -> IntOffset, content: @Composable () -> Unit) {
    val spot = LocalMenuPlace.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(onDismiss) { detectTapGestures { onDismiss() } }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
    ) {
        Layout(content) { measurables, constraints ->
            val room = IntSize(constraints.maxWidth, constraints.maxHeight)
            val it = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(room.width, room.height) {
                it.place(place(spot.now.translate(-origin), IntSize(it.width, it.height), room) { dp -> dp.dp.roundToPx() })
            }
        }
    }
}
