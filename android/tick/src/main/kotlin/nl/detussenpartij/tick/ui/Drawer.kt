package nl.detussenpartij.tick.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickShapes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.aboveKeyboard
import nl.detussenpartij.tick.core.design.mix
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.nav.LocalMenuPlace
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.Counts
import nl.detussenpartij.tick.core.tasklist.ListColors
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * What the drawer is made of: the sidebar of the web app (`#side` in public/index.html, public/sidebar.js). "Tick" and
 * whose Tick it is, three grey blocks (Today, All, Inbox and Tickmanager; your own lists with "+ New list"; the
 * Calendar, Completed and the trash), and at the bottom Help and Settings. The row of the screen that is open is tinted
 * with a blue edge. Holding a list opens its menu at the row; a screen reader offers that as an action of the row.
 *
 * @param switch the switch Today | Tasks, which takes the place of the row Today (a wide screen without the bottom bar).
 * @param naming the name of a new list that is being typed.
 * @param current the view on the screen, to mark its row; null when another screen (or a sheet) is in front.
 * @param open the id of the screen that is drawn, to mark the row of a page (Settings, the trash).
 * @param pages the screens features put in the bottom bar, which the drawer offers too: those right of the "+" stand
 *   under Inbox, those left of it with Completed.
 * @param more the other screens features put in the menu (Help), above Settings.
 * @param closed the drawer is shut: a name that was half typed in it is let go, as the web app does.
 * @param onAccount opens the account of whoever is logged in.
 * @param onNewList opens the list of this name, which was just made (or was there); null: no lists to make.
 */
@Composable
internal fun DrawerContent(
    counts: Counts,
    lists: List<TaskList>,
    current: TaskView?,
    hasToday: Boolean,
    hasTasks: Boolean,
    settings: Destination?,
    trash: Destination?,
    more: List<Destination>,
    open: String?,
    closed: Boolean,
    onView: (TaskView) -> Unit,
    onOpen: (Destination) -> Unit,
    pages: List<Destination>,
    onPage: (Destination) -> Unit,
    onAccount: (() -> Unit)?,
    onNewList: ((String) -> Unit)?,
    onListMenu: ((String) -> Unit)?,
    sharedMark: Boolean,
    naming: NewListName,
    switch: (@Composable () -> Unit)? = null,
) {
    val sp = TickTheme.spacing
    val listColors = remember(lists) { ListColors.map(lists.map { it.name }) }
    val inbox = remember(lists) { lists.firstOrNull { it.isInbox } }
    val own = remember(lists) { lists.filter { !it.isInbox } }
    // How high the part of the menu is that is seen: less while the keyboard is there.
    var room by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // One page that scrolls as a whole; with room to spare Help and Settings stand at the bottom. The keyboard takes
        // from what is seen of it, not from the page itself: nothing jumps but what has to be scrolled into view.
        Column(
            Modifier.fillMaxWidth().aboveKeyboard().onSizeChanged { room = it.height }.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = sp.pad, vertical = sp.block),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(BRAND, style = TickTheme.type.title, color = TickTheme.colors.text, modifier = Modifier.padding(start = sp.pad, end = sp.pad, top = sp.tight, bottom = sp.pad).semantics { heading() })
                if (onAccount != null) AccountRow(onAccount)
                switch?.invoke()
                Block {
                    if (hasToday && switch == null) DrawerRow(stringResource(R.string.bb_today), current == TaskView.Today, { onView(TaskView.Today) }, icon = TickIcons.Sun, count = counts.due.takeIf { it > 0 }, danger = counts.late > 0)
                    if (hasTasks) {
                        DrawerRow(stringResource(R.string.ui_all), current == TaskView.All, { onView(TaskView.All) }, icon = TickIcons.All, count = counts.open)
                        DrawerRow(Task.INBOX, current == TaskView.Inbox, { onView(TaskView.Inbox) }, icon = TickIcons.Inbox, count = inbox?.open ?: 0)
                    }
                    for (page in pages) if (page.order >= 50) key(page.id) { PageRow(page, open, onPage) }
                }
                if (hasTasks && (own.isNotEmpty() || onNewList != null)) {
                    Text(
                        text = stringResource(R.string.ui_lists),
                        style = TickTheme.type.small,
                        color = TickTheme.colors.muted,
                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = sp.tight).semantics { heading() },
                    )
                    Block {
                        for (list in own) key(list.id ?: list.name) {
                            val view = TaskView.OneList(list.name)
                            DrawerRow(
                                list.name, current == view, { onView(view) }, dot = listColors[list.name]?.let { Color(it) } ?: TickTheme.colors.muted, count = list.open,
                                onHold = onListMenu?.let { menu -> { menu(list.name) } }, holdLabel = stringResource(R.string.lists_menu),
                                shared = stringResource(R.string.slist_shared_list).takeIf { sharedMark && list.shared },
                            )
                        }
                        if (onNewList != null) NewListRow(naming, closed, room, onNewList)
                    }
                }
                Box(Modifier.size(10.dp))
                Block {
                    for (page in pages) if (page.order < 50) key(page.id) { PageRow(page, open, onPage) }
                    if (hasTasks) DrawerRow(stringResource(R.string.ui_completed), current == TaskView.Done, { onView(TaskView.Done) }, icon = TickIcons.Done)
                    if (trash != null) DrawerRow(trash.label(), open == trash.id, { onOpen(trash) }, icon = trash.icon ?: TickIcons.Trash)
                }
            }
            Column(Modifier.padding(top = sp.block), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                for (entry in more) key(entry.id) { DrawerRow(entry.label(), open == entry.id, { onOpen(entry) }, icon = entry.icon ?: TickIcons.Info) }
                if (settings != null) {
                    val mark = settings.mark?.invoke()
                    DrawerRow(settings.label(), open == settings.id, { onOpen(settings) }, icon = settings.icon ?: TickIcons.Settings, news = mark?.takeIf { it.dot }?.description)
                }
            }
        }
    }
}

/** The name on top (`.brand`), the same in every language. */
private const val BRAND = "Tick"

/** One of the grey blocks (`.side-grp`). */
@Composable
private fun Block(rows: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(sideBlock()).padding(TickTheme.spacing.tight),
    verticalArrangement = Arrangement.spacedBy(1.dp),
    content = rows,
)

/** `--side-blk`. */
@Composable
internal fun sideBlock(): Color = mix(TickTheme.colors.side, TickTheme.colors.text, 0.05f)

/**
 * How high a row is drawn (`#side .item` under a finger, in public/style.css), and the one with your name. The rows stand
 * 1 dp apart, so this is also what a finger has of each; with large text they grow.
 */
private val ROW_HEIGHT = 38.dp
private val ACCOUNT_HEIGHT = 40.dp

/** The corners of a row (`#side .item`): 7 dp, or those of the colour theme when it has its own (Retro). */
private val rowShape: CornerBasedShape
    @Composable get() = TickTheme.shapes.control.let { if (it == TickShapes().control) RoundedCornerShape(7.dp) else it }

/** Whose Tick this is: a round with the first letter, and the name. Nothing until the server said the name. */
@Composable
private fun AccountRow(onClick: () -> Unit) {
    val colors = TickTheme.colors
    val userName by LocalRepository.current.userName.collectAsStateWithLifecycle(null)
    val name = userName?.trim()?.takeIf { it.isNotEmpty() } ?: return
    val says = stringResource(R.string.side_account)
    Row(
        modifier = Modifier
            .padding(bottom = TickTheme.spacing.pad)
            .fillMaxWidth()
            .clip(rowShape)
            .clickable(role = Role.Button, onClick = onClick)
            // "Your account, Sam": the letter in the round says nothing more.
            .semantics(mergeDescendants = true) { contentDescription = "$says, $name" }
            .heightIn(min = ACCOUNT_HEIGHT)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val letter = name.substring(0, name.offsetByCodePoints(0, 1)).uppercase()
        // Grows with large text, so the letter keeps its room.
        val round = with(LocalDensity.current) { (TickTheme.type.meta.fontSize * 2).toDp() }.coerceAtLeast(26.dp)
        Box(Modifier.size(round).clip(CircleShape).background(mix(colors.side, colors.accent, 0.18f)).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            Text(letter, style = TickTheme.type.meta, fontWeight = FontWeight.SemiBold, color = colors.accent, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
        }
        Text(name, style = TickTheme.type.row, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** The row of a screen of the bottom bar (the Calendar, Tickmanager), by the name it has here and with its number. */
@Composable
private fun PageRow(page: Destination, open: String?, onPage: (Destination) -> Unit) {
    val mark = page.mark?.invoke()
    DrawerRow(
        page.menuLabel?.invoke() ?: page.title?.invoke(null) ?: page.label(), open == page.id, { onPage(page) }, icon = page.icon,
        count = mark?.count?.takeIf { it > 0 }, iconTint = mark?.menuTint,
    )
}

/**
 * The name of a new list while it is typed in the menu. The shell keeps it, since the menu stands somewhere else after
 * a tablet was turned.
 */
@Stable
internal class NewListName(on: Boolean = false, text: String = "") {
    var on by mutableStateOf(on)
    var name by mutableStateOf(TextFieldValue(text, TextRange(text.length)))

    fun stop() {
        on = false
        name = TextFieldValue("")
    }

    companion object {
        val Saver = listSaver<NewListName, Any>(save = { listOf(it.on, it.name.text) }, restore = { NewListName(it[0] as Boolean, it[1] as String) })
    }
}

/**
 * "+ New list", which turns into a field in its own place. The keyboard's own button makes the list and opens it (one
 * that is there already by that name, capitals aside, just opens); nothing typed, going back or closing the drawer
 * leaves it at that. What is typed is kept over a rotation and while the system stopped the app.
 *
 * With many lists the row is where the keyboard comes. So the field is scrolled into view when it appears and whenever
 * the [room] the menu has changes: the keyboard comes, gets another height, or the phone was turned. Between those the menu
 * scrolls as you like.
 */
@Composable
private fun NewListRow(naming: NewListName, closed: Boolean, room: Int, onMade: (String) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val repo = LocalRepository.current
    val stop = naming::stop
    // Two taps on the keyboard's button make one list: while the first is being made nothing else is.
    val errand = rememberErrand("new-list") {
        { made: String? ->
            stop()
            if (made != null) onMade(made)
        }
    }
    if (closed && naming.on && !errand.busy) LaunchedEffect(Unit) { stop() }
    if (!naming.on) {
        Box(
            Modifier.fillMaxWidth().clip(rowShape).clickable(role = Role.Button) { naming.on = true }.heightIn(min = ROW_HEIGHT).padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) { Text(stringResource(R.string.ui_new_list_button), style = type.row, color = colors.muted) }
        return
    }
    BackHandler(enabled = !closed, onBack = stop)
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    val inView = remember { BringIntoViewRequester() }
    var high by remember { mutableIntStateOf(0) }
    val edge = with(LocalDensity.current) { 8.dp.toPx() }
    LaunchedEffect(room, high) { if (high > 0) inView.bringIntoView(Rect(0f, -edge, 1f, high + edge)) }
    val label = stringResource(R.string.ui_new_list_name)
    val shape = TickTheme.shapes.control
    Box(
        Modifier.fillMaxWidth().bringIntoViewRequester(inView).onSizeChanged { high = it.height }.clip(shape).background(colors.card).border(1.dp, colors.accent, shape).heightIn(min = ROW_HEIGHT).padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        FieldHint(stringResource(R.string.ui_list_name), typed = naming.name.text.isNotEmpty(), style = type.body)
        BasicTextField(
            value = naming.name,
            onValueChange = { next -> if (!errand.busy && next.text.length <= ListRules.MAX_NAME) naming.name = next.copy(text = next.text.replace("\n", " ")) },
            modifier = Modifier.fillMaxWidth().focusRequester(requester).semantics { contentDescription = label },
            textStyle = type.body.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                val value = naming.name.text.trim()
                if (value.isEmpty()) stop() else errand.run({ repo.createList(value) }) { made, here, _ -> here(made) }
            }),
            singleLine = true,
        )
    }
}

/**
 * A row of the drawer: an icon or the colour dot of a list, the name, and a number ([count], null for none). With
 * [onHold] holding the row does that too ([holdLabel] says what, for a screen reader), and the menu that opens finds
 * the row by its place. With [news] a dot behind the name says something new waits there; [news] is what a screen reader says
 * for the row then.
 */
@Composable
private fun DrawerRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    dot: Color? = null,
    count: Int? = null,
    danger: Boolean = false,
    onHold: (() -> Unit)? = null,
    holdLabel: String? = null,
    shared: String? = null,
    news: String? = null,
    iconTint: Color? = null,
) {
    val colors = TickTheme.colors
    val menuPlace = LocalMenuPlace.current
    val at = remember { RowPlace() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onHold == null) Modifier else Modifier.onGloballyPositioned {
                    at.now = Rect(it.positionInRoot(), it.size.toSize())
                    if (menuPlace.list == label && menuPlace.row != at.now) menuPlace.row = at.now
                },
            )
            .clip(rowShape)
            .then(if (selected) Modifier.background(mix(sideBlock(), colors.accent, 0.12f)).border(1.dp, colors.accent.copy(alpha = 0.45f), rowShape) else Modifier)
            .combinedClickable(
                role = Role.Button, onClick = onClick, onLongClickLabel = holdLabel.takeIf { onHold != null },
                onLongClick = onHold?.let { hold ->
                    {
                        menuPlace.atRow(label, at.now)
                        hold()
                    }
                },
            )
            .semantics {
                this.selected = selected
                // "Settings, New": the dot, said in words.
                if (news != null) contentDescription = news
            }
            .heightIn(min = ROW_HEIGHT)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, contentDescription = null, tint = iconTint ?: if (selected) colors.accent else colors.muted, modifier = Modifier.size(18.dp))
            else if (dot != null) Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        }
        Text(
            text = label,
            style = TickTheme.type.row,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = news == null),
        )
        // Something new waits behind this row: a dot right behind its name.
        if (news != null) Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent))
        // A list that is shared with others: the two people of the web app's sidebar.
        if (shared != null) Icon(ShareIcons.Users, contentDescription = shared, tint = colors.muted, modifier = Modifier.size(14.dp))
        if (count != null) Text(count.toString(), style = TickTheme.type.meta, fontWeight = if (danger) FontWeight.SemiBold else FontWeight.Normal, color = if (danger) colors.danger else colors.muted)
    }
}

/** Where a row was drawn last; no state, so scrolling draws nothing anew. */
private class RowPlace {
    var now = Rect.Zero
}
