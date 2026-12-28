package nl.detussenpartij.tick.core.tasklist

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.LocalTellRoom
import nl.detussenpartij.tick.core.design.MENU_LINE
import nl.detussenpartij.tick.core.design.TellBlock
import nl.detussenpartij.tick.core.design.TellRoom
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.design.mix
import nl.detussenpartij.tick.core.feature.ListPart

/** The key of the row of task [id] in a list: the lines between the rows ("empty", "head:…") have a key of their own, and no id may meet those. */
fun rowKey(id: String): String = "task:$id"

/**
 * A screen full of tasks: the rows in their blocks, the tray of what was ticked a moment ago on top of the bottom
 * edge, and pulling down to refresh. Today and the lists are both this, with other rows.
 *
 * Only what changed is drawn again: rows are keyed by task id, so a row that moved slides to its place and a row
 * whose task is the same is left alone.
 *
 * @param top a line above the first block (the date on Today).
 * @param empty what to say when there is no row at all.
 * @param emptyTip [empty] is not a remark but what to do now: in the colour of the text.
 * @param tip a tip in a box under the last block, for somebody who just started.
 * @param hint a quiet line under the last block.
 * @param bottom more items under the rows (the notes of a search).
 * @param parts what features draw above and under the rows (invitations, the completed tasks of a shared list).
 * @param onRefresh fetches fresh data; the mark on top stays until it returns.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskList(
    sections: List<RowSection>,
    tray: List<TrayItem>,
    actions: RowActions,
    onUndo: (String) -> Unit,
    onRefresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    slots: RowSlots = RowSlots.None,
    top: String? = null,
    empty: String? = null,
    emptyTip: Boolean = false,
    tip: String? = null,
    hint: String? = null,
    bottom: (LazyListScope.() -> Unit)? = null,
    parts: ListParts = ListParts.None,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val none = sections.all { it.rows.isEmpty() }
    // Nothing slides before the first list is on the screen: what comes a moment later at the start is no change.
    var drawn by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        drawn = true
    }
    val motion = LocalMotion.current && drawn
    // What a row does besides ticking: swipe, hold (drag or menu). Dragging only in a list that is one block of rows.
    val more = actions.more
    val texts = if (more != null) LocalListTexts.current else null
    val haptic = LocalHapticFeedback.current
    val slop = LocalViewConfiguration.current.touchSlop
    val gestures = remember(state) { RowGestures(state, scope, haptic, slop) }
    val peek = LocalRowPeek.current
    val sortRows = sections.singleOrNull()?.rows?.takeIf { more?.onPlace != null }
    SideEffect { gestures.rows(sortRows.orEmpty(), more?.onPlace.takeIf { sortRows != null }) }
    var confirm by remember { mutableStateOf<RowModel?>(null) }
    // The same for as long as the list is there, as are the words under it: a row whose task did not change is then not
    // drawn again when another one is ticked.
    val shown by rememberUpdatedState(sections)
    val delete: (RowModel) -> Unit = remember(more) {
        { row ->
            val parent = row.task.parentId?.let { id -> shown.firstNotNullOfOrNull { s -> s.rows.firstOrNull { it.id == id } } }?.task
            if (ListActions.sharedWithOthers(row.task, parent)) confirm = row else more?.onDelete?.invoke(row)
        }
    }
    val labels = if (texts == null) null else rowLabels(texts)
    val listActions = LocalListActions.current
    val notices = listActions?.notices?.collectAsState()?.value.orEmpty()
    if (gestures.dragging) {
        val density = LocalDensity.current
        LaunchedEffect(gestures) {
            val margin = with(density) { 24.dp.toPx() }
            val bottom = with(density) { 80.dp.toPx() }
            val fastest = with(density) { 16.dp.toPx() }
            // Near the top or the bottom the list scrolls under the held row, faster the further it sticks out.
            while (true) {
                withFrameNanos { }
                val over = gestures.overEdge(margin, bottom)
                if (over != 0f) {
                    val moved = state.scrollBy((over / 3f).coerceIn(-fastest, fastest))
                    if (moved != 0f) gestures.scrolled(down = over > 0)
                }
            }
        }
    }
    // The card for a new task opens at the top: "+" shows it, wherever the list was.
    val card = LocalTopCard.current
    if (card != null && parts.above.isNotEmpty()) {
        LaunchedEffect(card, card.wanted) {
            if (card.wanted) {
                state.scrollToItem(0)
                card.wanted = false
            }
        }
    }
    var trayHigh by remember { mutableIntStateOf(0) }
    var noticesHigh by remember { mutableIntStateOf(0) }
    if (notices.isEmpty()) SideEffect { noticesHigh = 0 }
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            scope.launch {
                refreshing = true
                try {
                    onRefresh()
                } finally {
                    refreshing = false
                }
            }
        },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().then(if (more != null) Modifier.followHeldRow(gestures) else Modifier),
            contentPadding = PaddingValues(top = sp.hair, bottom = 80.dp),
        ) {
            for (part in parts.above) item(key = "part:" + part.id, contentType = "part") { part.content(parts.view) }
            if (top != null) {
                item(key = "top", contentType = "text") {
                    Text(top, style = type.meta, color = colors.muted, modifier = Modifier.padding(start = sp.block, end = sp.block, top = sp.hair, bottom = sp.tight))
                }
            }
            if (none && empty != null) {
                item(key = "empty", contentType = "empty") {
                    // At the top, where the first task will come.
                    Text(empty, style = type.body, color = if (emptyTip) colors.text else colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = sp.pad, vertical = 32.dp))
                }
            }
            for (section in sections) {
                if (section.rows.isEmpty()) continue
                if (section.title != null) {
                    item(key = "head:" + section.key, contentType = "head") {
                        Row(
                            modifier = (if (motion) Modifier.animateItem() else Modifier).fillMaxWidth().padding(start = sp.block, end = sp.block, top = if (section.quiet) sp.page else sp.block).semantics(mergeDescendants = true) { heading() },
                            horizontalArrangement = Arrangement.spacedBy(sp.pad),
                        ) {
                            if (section.quiet) {
                                Text(section.title, style = type.meta, fontWeight = FontWeight.SemiBold, color = colors.muted)
                            } else {
                                Text(section.title, style = type.label, fontWeight = FontWeight.Bold, color = if (section.danger) colors.danger else colors.text, modifier = Modifier.alignByBaseline())
                                if (section.count > 0) Text(section.count.toString(), style = type.meta, color = colors.muted, modifier = Modifier.alignByBaseline())
                            }
                        }
                    }
                }
                val rows = if (sortRows != null) gestures.shown(section.rows) else section.rows
                items(rows, key = { rowKey(it.id) }, contentType = { if (it.sub) "sub" else "row" }) { row ->
                    val active = more != null && labels != null && !row.checked
                    val lit = active && (gestures.lit(row, rows) || peek?.menu?.let { gestures.inBlock(rows, it, row) } == true)
                    val raised = active && (gestures.raised(row, rows) || lit)
                    val peeked = peek?.lifted == row.id
                    Box(
                        modifier = (if (motion && !raised) Modifier.animateItem() else Modifier)
                            .then(if (raised || peeked) Modifier.zIndex(1f) else Modifier)
                            .padding(horizontal = sp.pad)
                            .padding(top = if (row.edge == Edge.First || row.edge == Edge.Only) sp.gap else 0.dp)
                            .then(
                                // A held row floats: a shadow, and a wash of the accent colour (a shadow does not show on a
                                // dark screen). A wash and no outline: a task and its subtasks are several rows of one card.
                                if (!raised && !peeked) Modifier else Modifier.graphicsLayer {
                                    translationY = if (peeked) peek.liftedBy.toPx() else gestures.offset(row, rows)
                                    shadowElevation = 10.dp.toPx()
                                    shape = cardShape(row.edge)
                                    clip = true
                                }.drawWithContent {
                                    drawContent()
                                    drawRect(colors.accent, alpha = 0.12f)
                                }.then(
                                    // While its menu is open, the same line around it as around the menu: they belong together.
                                    when {
                                        !lit -> Modifier
                                        row.sub && gestures.menu == row.id -> Modifier.border(MENU_LINE, colors.menuLine, cardShape(row.edge))
                                        else -> Modifier.edged(row.edge, colors.menuLine, MENU_LINE)
                                    },
                                ),
                            ),
                    ) {
                        if (!active) {
                            TaskRow(row = row, actions = actions, slots = slots, grips = sortRows != null)
                        } else {
                            val hold = remember(row, gestures) { { gestures.lift(row, tick = actions.onOpen == null) } }
                            val a11y = remember(row, more, labels, sortRows != null) { labels.actions(row, more, delete, gestures.takeIf { sortRows != null }) }
                            val grip = if (sortRows == null || Reorder.part(row) == null) null else remember(row.id, gestures) { Modifier.gripOf(row.id, gestures) }
                            SwipeRow(
                                shape = cardShape(row.edge),
                                onLeft = { delete(row) },
                                // Only a top-level task changes lists; a subtask can only be swiped away (as in the web app).
                                onRight = more.onMove?.takeIf { row.task.parentId == null }?.let { move -> { move(row) } },
                                peek = peek?.swipe?.get(row.id),
                            ) {
                                TaskRow(row = row, actions = actions, slots = slots, onHold = hold, holdLabel = labels.drag, more = a11y, grips = sortRows != null, grip = grip)
                            }
                            RowMenu(row, open = gestures.menu == row.id || peek?.menu == row.id, more = more, onDelete = delete, onDismiss = { gestures.close(row.id) })
                        }
                    }
                }
            }
            if (tip != null && !none) {
                item(key = "tip", contentType = "text") {
                    Text(
                        text = tip,
                        style = type.label,
                        fontWeight = FontWeight.Normal,
                        color = colors.text,
                        modifier = Modifier.fillMaxWidth().padding(start = sp.block, end = sp.block, top = 14.dp)
                            .background(colors.fill, TickTheme.shapes.control).padding(horizontal = 12.dp, vertical = 10.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            if (hint != null && !none) {
                item(key = "hint", contentType = "text") {
                    Text(
                        text = hint,
                        style = type.meta,
                        color = colors.muted,
                        modifier = (if (motion) Modifier.animateItem() else Modifier).fillMaxWidth().padding(start = sp.block, end = sp.block, top = 14.dp, bottom = sp.block),
                    )
                }
            }
            bottom?.invoke(this)
            // The place of the tray in the list: under the last row of a short one (TrayInList draws it over a long one).
            if (tray.isNotEmpty()) item(key = TRAY, contentType = "tray") { Spacer(Modifier.height(with(LocalDensity.current) { trayHigh.toDp() } + sp.gap)) }
            for (part in parts.below) item(key = "part:" + part.id, contentType = "part") { part.content(parts.view) }
        }
        TrayInList(tray, onUndo, state, below = parts.below, onHeight = { trayHigh = it }, noticesHigh = { noticesHigh })
        NoticeBlocks(notices, Modifier.align(Alignment.BottomCenter).onSizeChanged { noticesHigh = it.height }.padding(bottom = trayBottom())) { listActions?.undo(it) }
    }
    val asked = confirm
    if (asked != null && texts != null) {
        TickDialog(onDismiss = { confirm = null }, title = stringResource(texts.deleteTitle), text = stringResource(texts.deleteShared, asked.title)) {
            DialogButton(stringResource(texts.delete), kind = ButtonKind.Danger) {
                confirm = null
                more?.onDelete?.invoke(asked)
            }
            DialogButton(stringResource(texts.cancel), kind = ButtonKind.Ghost) { confirm = null }
        }
    }
}

/**
 * What the enabled features draw above and under the rows of the task screen [view] (`TaskView.arg`); see `rememberListParts`.
 *
 * @property known every part above the rows knows whether it shows something: now the list can be drawn, in one go.
 */
@Immutable
class ListParts(val view: String, val above: List<ListPart>, val below: List<ListPart>, val known: Boolean = true) {
    /** What stays above what the search finds: the bars that ask for something, as in the web app. */
    fun typing(): ListParts = ListParts(view, above.filter { it.typing }, below.filter { it.typing }, known)

    companion object {
        val None = ListParts("", emptyList(), emptyList())
    }
}

@Composable
private fun rowLabels(texts: ListTexts): RowLabels {
    val words = listOf(texts.delete, texts.moveTo, texts.pin, texts.unpin, texts.moveUp, texts.moveDown, texts.drag).map { stringResource(it) }
    return remember(words) { RowLabels(words[0], words[1], words[2], words[3], words[4], words[5], words[6]) }
}

/** The words of a row's actions, read once per list. */
private class RowLabels(val delete: String, val moveTo: String, val pin: String, val unpin: String, val up: String, val down: String, val drag: String) {
    /** What a screen reader offers on a row instead of the swipes and the drag. */
    fun actions(row: RowModel, more: MoreActions, delete: (RowModel) -> Unit, sort: RowGestures?): List<CustomAccessibilityAction> = buildList {
        val top = row.task.parentId == null
        if (top) add(CustomAccessibilityAction(if (row.task.pinned) unpin else pin) { more.onPin(row, !row.task.pinned); true })
        val move = more.onMove
        if (top && move != null) add(CustomAccessibilityAction(moveTo) { move(row); true })
        if (sort != null && Reorder.part(row) != null) {
            add(CustomAccessibilityAction(up) { sort.step(row.id, down = false); true })
            add(CustomAccessibilityAction(down) { sort.step(row.id, down = true); true })
        }
        add(CustomAccessibilityAction(this@RowLabels.delete) { delete(row); true })
    }
}

/** The key of the place of the tray among the rows. */
private const val TRAY = "tray"

/**
 * The tray of a list of tasks, as `ul.tray` of the web app (`position: sticky`): right under the last row, and at the
 * bottom of the screen while that is further down. It has its own place in the list ([TRAY]), which is what is followed.
 */
@Composable
private fun TrayInList(items: List<TrayItem>, onUndo: (String) -> Unit, state: LazyListState, below: List<ListPart>, onHeight: (Int) -> Unit, noticesHigh: () -> Int) {
    if (items.isEmpty()) return
    val sp = TickTheme.spacing
    val bottom = trayBottom()
    val under = remember(below) { below.map { "part:" + it.id }.toSet() }
    TrayRows(
        items, onUndo,
        Modifier.layout { measurable, constraints ->
            val tray = measurable.measure(constraints.copy(minHeight = 0))
            layout(tray.width, constraints.maxHeight) {
                val list = state.layoutInfo
                val place = list.visibleItemsInfo.lastOrNull { it.key == TRAY }
                // Above what was said about a task that was deleted, when both are at the bottom.
                val lowest = constraints.maxHeight - tray.height - (noticesHigh().takeIf { it > 0 }?.let { it + sp.gap.roundToPx() } ?: bottom.roundToPx())
                val y = when {
                    place != null -> minOf(place.offset - list.viewportStartOffset + sp.gap.roundToPx(), lowest)
                    // Scrolled past it, to what stands under the tasks: Undo stays in reach.
                    list.visibleItemsInfo.firstOrNull()?.key in under -> sp.gap.roundToPx()
                    else -> lowest
                }
                tray.place(0, y)
            }
        }.padding(horizontal = sp.pad).onSizeChanged { onHeight(it.height) },
    )
}

/** How far above the bottom of the screen Undo stands: clear of the round button of the bottom bar, which stands a little above the bar. */
@Composable
private fun trayBottom() = 18.dp + LocalTrayRoom.current

/** The room to keep free under the tray, for the round buttons that float over a wide screen. */
val LocalTrayRoom = staticCompositionLocalOf { 0.dp }

/**
 * What was done a moment ago, with Undo, at the bottom of a screen that is not a list of tasks: what was ticked
 * ([TrayRows]), and under it what was deleted or moved ([NoticeBlocks]).
 */
@Composable
fun UndoTray(items: List<TrayItem>, onUndo: (String) -> Unit, modifier: Modifier = Modifier, notices: List<Notice> = emptyList(), onNoticeUndo: (Long) -> Unit = {}) {
    if (items.isEmpty() && notices.isEmpty()) return
    val sp = TickTheme.spacing
    Column(modifier.fillMaxWidth().padding(top = sp.pad, bottom = trayBottom()), verticalArrangement = Arrangement.spacedBy(sp.gap), horizontalAlignment = Alignment.CenterHorizontally) {
        TrayRows(items, onUndo, Modifier.padding(horizontal = sp.pad))
        NoticeBlocks(notices, onUndo = onNoticeUndo)
    }
}

/**
 * The tray (`trayList` in public/render.js): what was ticked a moment ago, in reversed colours, each with Undo and a
 * line that runs out with the time there is for it. A screen reader says what comes in. At most [Ticks.TRAY_MAX] in full; older ones are one line "+2 done" that
 * opens the tray. The newest is at the bottom, nearest the thumb.
 */
@Composable
private fun TrayRows(items: List<TrayItem>, onUndo: (String) -> Unit, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalTaskTexts.current
    var expanded by remember { mutableStateOf(false) }
    val hidden = if (expanded) 0 else (items.size - Ticks.TRAY_MAX).coerceAtLeast(0)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        if (hidden > 0) {
            Text(
                text = stringResource(texts.moreDone, hidden),
                style = type.rowMeta,
                color = colors.bg,
                modifier = Modifier
                    .shadow(6.dp, RoundedCornerShape(10.dp))
                    .fillMaxWidth()
                    .background(mix(colors.bg, colors.text, 0.82f))
                    .clickable(role = Role.Button) { expanded = true }
                    .heightIn(min = 40.dp)
                    .wrapContentHeight()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        for (item in items.drop(hidden)) key(item.id) {
            TrayRow(item, stringResource(texts.undoNamed, item.title)) { onUndo(item.id) }
        }
    }
}

/**
 * What a swipe, the menu of a row or Delete did a moment ago ("Deleted.", "Moved to Home."), as the toast of the web
 * app: a small block in the middle with Undo, under each other when there are more.
 */
@Composable
private fun NoticeBlocks(notices: List<Notice>, modifier: Modifier = Modifier, onUndo: (Long) -> Unit) {
    if (notices.isEmpty()) return
    val task = LocalTaskTexts.current
    val texts = LocalListTexts.current
    // A message that comes meanwhile stands above it (Tell).
    val room = LocalTellRoom.current
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    DisposableEffect(room) { onDispose { room.blocks = 0.dp } }
    Column(
        modifier.padding(horizontal = TellRoom.EDGE).onGloballyPositioned { room.blocks = with(density) { (window.containerSize.height - it.positionInWindow().y).coerceAtLeast(0f).toDp() } },
        verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (notice in notices) key(notice.id) {
            TellBlock(
                text = if (notice.kind == Notice.Kind.DELETED) stringResource(texts.deleted) else stringResource(texts.moved, notice.list.orEmpty()),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                button = stringResource(texts.undo),
                buttonSays = stringResource(task.undoNamed, notice.title),
            ) { onUndo(notice.id) }
        }
    }
}

/** One line of the tray, a card of its own as `ul.tray > li.task`: a ticked task with its box, struck through, and its list. */
@Composable
private fun TrayRow(item: TrayItem, undoLabel: String, onUndo: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalTaskTexts.current
    val bar = undoLeft(item.at, item.stays)
    Row(
        modifier = Modifier
            .shadow(6.dp, cardShape(Edge.Only))
            .fillMaxWidth()
            .background(colors.text)
            .heightIn(min = 48.dp)
            // The line that runs out: read while drawing only, so the row is not composed again every frame.
            .drawBehind { turnedAround(sub = false, colors.text, colors.bg, bar.value) }
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TickSquare(1f, Modifier.size(18.dp))
        Text(
            text = item.title,
            // With large text a second line; a long word is then broken as it should be.
            style = type.rowTitle.copy(hyphens = Hyphens.Auto),
            color = mix(colors.text, colors.bg, 0.72f),
            textDecoration = TextDecoration.LineThrough,
            maxLines = if (largeText()) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = sp.pad, top = sp.gap, bottom = sp.gap).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (item.list != null && !largeText(from = 1.4f)) ListPill(item.list, item.listColor, turned = true, onList = null, Modifier.widthIn(max = 140.dp))
        Box(
            modifier = Modifier
                .clickable(role = Role.Button, onClick = onUndo)
                .semantics { contentDescription = undoLabel }
                .heightIn(min = 48.dp)
                .padding(horizontal = sp.block),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(texts.undo), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.bg)
        }
    }
}
