package nl.detussenpartij.tick.feature.lists

import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.Reporting
import nl.detussenpartij.tick.core.data.offered
import nl.detussenpartij.tick.core.nav.Navigator
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sharing.ShareIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.ListColors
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
        context.say(OnlineText.failure(res) ?: OnlineText.cleared((res as? Online.Ok)?.count ?: 0))
        here.close()
    }

    // The notifications of a shared list, for yourself (`toggleNotify`): a message for every task someone ticks off.
    fun notify(share: ListShare) {
        val on = !share.notifyDone
        errand.run({ repo.sharing.setNotify(share.id, on) }) { res, here, _ ->
            context.say(OnlineText.failure(res, Say(R.string.share_online_only)) ?: Say(if (on) R.string.slist_notify_on else R.string.slist_notify_off))
            here.close()
        }
    }

    val open = list?.open ?: 0
    val cancel = stringResource(R.string.dialog_cancel)
    when (step) {
        MenuStep.MAIN -> MenuSheet(name, lists.map { it.name }, close) {
            // Sharing is another feature's: its rows lead to that feature's screen, and are only there when it is.
            val share = { leave: Boolean -> close(); nav.open(Dest.LIST_SHARE, if (leave) name + "\nleave" else name) }
            for (item in ListMenuRules.items(list, sharing = offered(Dest.LIST_SHARE), reports = reportsOn() && offered(Dest.REPORT))) when (item) {
                ListMenuRules.Item.SHARE -> MenuRow(stringResource(R.string.slist_share_menu), ShareIcons.Users) { share(false) }
                ListMenuRules.Item.MEMBERS -> MenuRow(stringResource(R.string.slist_shared_list), ShareIcons.Users) { share(false) }
                ListMenuRules.Item.LEAVE -> MenuRow(stringResource(R.string.slist_leave), TickIcons.Close, danger = true) { share(true) }
                ListMenuRules.Item.NOTIFY -> ListShare.of(list)?.let { MenuRow(stringResource(R.string.slist_notify), TickIcons.Bell, checked = it.notifyDone) { if (!busy) notify(it) } }
                ListMenuRules.Item.RENAME -> MenuRow(stringResource(R.string.lists_rename), TickIcons.Edit) { step = MenuStep.RENAME }
                ListMenuRules.Item.MOVE -> MenuRow(stringResource(R.string.lists_move_tasks) + "…", TickIcons.Folder) { step = MenuStep.TARGETS }
                ListMenuRules.Item.CLEAR -> MenuRow(stringResource(R.string.nat_clear_done), TickIcons.Done) { step = MenuStep.CLEAR }
                ListMenuRules.Item.REPORT -> MenuRow(stringResource(R.string.report_list_menu), TickIcons.Flag) {
                    val shared = ListShare.of(list)
                    close()
                    if (shared != null) nav.open(Dest.REPORT, Reporting.arg(ReportTarget.list(shared.id), name, shared.owner.name))
                }
                ListMenuRules.Item.DELETE -> MenuRow(stringResource(if (list?.shared == true) R.string.slist_delete else R.string.lists_delete), TickIcons.Trash, danger = true) { step = MenuStep.DELETE }
            }
        }
        MenuStep.TARGETS -> {
            val names = lists.map { it.name }
            val colors = remember(names) { ListColors.map(names) }
            MenuSheet(name, names, close, sub = stringResource(R.string.lists_move_tasks)) {
                MenuRow(stringResource(R.string.lists_back), icon = null, muted = true) { step = MenuStep.MAIN }
                for (other in ListMenuRules.targets(lists, name)) {
                    MenuRow(other, icon = null, dot = colors[other]?.let { Color(it) } ?: TickTheme.colors.muted) {
                        target = other
                        step = MenuStep.MOVE
                    }
                }
            }
        }
        MenuStep.RENAME -> TickDialogInScreen(onDismiss = close, title = stringResource(R.string.lists_rename)) {
            val save = {
                when (val to = ListMenuRules.rename(lists, name, typed.text)) {
                    ListMenuRules.Rename.Nothing -> close()
                    is ListMenuRules.Rename.Plain -> rename(to.to)
                    is ListMenuRules.Rename.Merge -> {
                        target = to.target
                        step = MenuStep.MERGE
                    }
                    ListMenuRules.Rename.Shared -> context.say(Say(R.string.err_list_shared_merge))
                }
            }
            TickField(typed, { typed = it }, label = stringResource(R.string.lists_new_name), maxLength = ListRules.MAX_NAME, focus = true, onDone = save)
            DialogButton(stringResource(R.string.ui_add), enabled = typed.text.isNotBlank() && !busy, onClick = save)
            DialogButton(cancel, kind = ButtonKind.Ghost, onClick = close)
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
                DialogButton(stringResource(R.string.slist_clear), kind = ButtonKind.Danger, enabled = !busy && seen.isNotEmpty()) { clear(seen) }
                DialogButton(cancel, kind = ButtonKind.Ghost, onClick = close)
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

/** The sheet of the menu: the list's name with its colour on top (and [sub], what is being chosen), then the rows. */
@Composable
private fun MenuSheet(name: String, names: List<String>, onDismiss: () -> Unit, sub: String? = null, rows: @Composable () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val dot = remember(names, name) { ListColors.map(names)[name] }
    val tall = LocalConfiguration.current.screenHeightDp
    TickSheet(onDismiss = onDismiss, title = name) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = sp.page + sp.tight, end = sp.page, top = sp.page, bottom = sp.pad).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sp.block),
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot?.let { Color(it) } ?: colors.muted))
            Column(Modifier.weight(1f)) {
                Text(name, style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, style = type.meta, color = colors.muted)
            }
        }
        Column(Modifier.fillMaxWidth().heightIn(max = (tall * 0.6f).dp).verticalScroll(rememberScrollState()).padding(start = sp.pad, end = sp.pad, bottom = sp.block)) {
            rows()
        }
    }
}

/** A row of the menu: at least 48 dp high, the whole width. With [checked] it is a choice that is on or off. */
@Composable
private fun MenuRow(label: String, icon: ImageVector?, danger: Boolean = false, muted: Boolean = false, dot: Color? = null, checked: Boolean? = null, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val ink = if (danger) colors.danger else if (muted) colors.muted else colors.text
    Row(
        modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.control)
            .then(if (checked != null) Modifier.toggleable(value = checked, role = Role.Checkbox) { onClick() } else Modifier.clickable(role = Role.Button, onClick = onClick))
            .heightIn(min = 48.dp).padding(horizontal = sp.block, vertical = sp.gap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        if (icon != null || dot != null) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (icon != null) Icon(icon, contentDescription = null, tint = if (danger) colors.danger else colors.muted, modifier = Modifier.size(20.dp))
                else if (dot != null) Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
            }
        }
        Text(label, style = TickTheme.type.row, color = ink, modifier = Modifier.weight(1f))
        if (checked == true) Icon(TickIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
    }
}
