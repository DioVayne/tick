package nl.detussenpartij.tick.core.tasklist

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * A screen full of tasks: the rows in their blocks, the tray of what was ticked a moment ago on top of the bottom
 * edge, and pulling down to refresh. Today and the lists are both this, with other rows.
 *
 * Only what changed is drawn again: rows are keyed by task id, so a row that moved slides to its place and a row
 * whose task is the same is left alone.
 *
 * @param top a line above the first block (the date on Today).
 * @param empty what to say when there is no row at all.
 * @param hint a quiet line under the last block.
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
    hint: String? = null,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val none = sections.all { it.rows.isEmpty() }
    val motion = LocalMotion.current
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
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = sp.tight, bottom = 80.dp)) {
            if (top != null) {
                item(key = "top", contentType = "text") {
                    Text(top, style = type.label, color = colors.muted, modifier = Modifier.padding(horizontal = sp.page, vertical = sp.tight))
                }
            }
            if (none && empty != null) {
                item(key = "empty", contentType = "empty") {
                    Box(Modifier.fillParentMaxHeight(0.7f).fillMaxWidth().padding(horizontal = sp.page), contentAlignment = Alignment.Center) {
                        Text(empty, style = type.body, color = colors.muted, textAlign = TextAlign.Center)
                    }
                }
            }
            for (section in sections) {
                if (section.rows.isEmpty()) continue
                if (section.title != null) {
                    item(key = "head:" + section.key, contentType = "head") {
                        Row(
                            modifier = (if (motion) Modifier.animateItem() else Modifier).fillMaxWidth().padding(start = sp.page, end = sp.page, top = sp.block, bottom = sp.hair).semantics(mergeDescendants = true) { heading() },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(sp.gap),
                        ) {
                            Text(section.title, style = type.label, fontWeight = FontWeight.Bold, color = if (section.danger) colors.danger else colors.text)
                            Text(section.count.toString(), style = type.small, color = colors.muted)
                        }
                    }
                }
                items(section.rows, key = { it.id }, contentType = { if (it.sub) "sub" else "row" }) { row ->
                    TaskRow(
                        row = row,
                        actions = actions,
                        slots = slots,
                        modifier = (if (motion) Modifier.animateItem() else Modifier)
                            .padding(horizontal = sp.pad)
                            .padding(top = if (row.edge == Edge.First || row.edge == Edge.Only) sp.gap else 0.dp),
                    )
                }
            }
            if (hint != null && !none) {
                item(key = "hint", contentType = "text") {
                    Text(
                        text = hint,
                        style = type.meta,
                        color = colors.muted,
                        textAlign = TextAlign.Center,
                        modifier = (if (motion) Modifier.animateItem() else Modifier).fillMaxWidth().padding(horizontal = sp.page, vertical = sp.block),
                    )
                }
            }
        }
        UndoTray(tray, onUndo, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * The tray (`trayList` in public/render.js): what was ticked a moment ago, in reversed colours, each with Undo and a
 * line that runs out in [Ticks.UNDO_MS]. At most [Ticks.TRAY_MAX] in full; older ones are one line "+2 done" that
 * opens the tray. The newest is at the bottom, nearest the thumb.
 */
@Composable
fun UndoTray(items: List<TrayItem>, onUndo: (String) -> Unit, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalTaskTexts.current
    var expanded by remember { mutableStateOf(false) }
    val hidden = if (expanded) 0 else (items.size - Ticks.TRAY_MAX).coerceAtLeast(0)
    Column(
        modifier
            .fillMaxWidth()
            // Clear of the round button of the bottom bar, which stands a little above the bar.
            .padding(start = sp.pad, end = sp.pad, top = sp.pad, bottom = 18.dp)
            .shadow(6.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(colors.text),
    ) {
        if (hidden > 0) {
            Text(
                text = stringResource(texts.moreDone, hidden),
                style = type.meta,
                color = lerp(colors.text, colors.bg, 0.72f),
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = true }.heightIn(min = 40.dp).padding(horizontal = sp.block, vertical = sp.block),
            )
        }
        for (item in items.drop(hidden)) key(item.id) { TrayRow(item, onUndo) }
    }
}

@Composable
private fun TrayRow(item: TrayItem, onUndo: (String) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalTaskTexts.current
    val clock = LocalClock.current
    val motion = LocalMotion.current
    val left = remember(item.id, item.at) { (item.at + Ticks.UNDO_MS - clock()).coerceIn(0, Ticks.UNDO_MS) }
    val bar = remember(item.id, item.at) { Animatable(left / Ticks.UNDO_MS.toFloat()) }
    if (motion) LaunchedEffect(item.id, item.at) { bar.animateTo(0f, tween(left.toInt(), easing = LinearEasing)) }
    val drain = colors.bg.copy(alpha = 0.45f)
    val undo = stringResource(texts.undoNamed, item.title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            // The line that runs out: read while drawing only, so the row is not composed again every frame.
            .drawBehind {
                val h = 2.dp.toPx()
                drawRect(drain, topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h), size = Size(size.width * bar.value, h))
            }
            .padding(start = sp.block),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TickIcons.Done, contentDescription = null, tint = colors.bg, modifier = Modifier.size(18.dp))
        Text(
            text = item.title,
            style = type.row,
            color = lerp(colors.text, colors.bg, 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = sp.pad),
        )
        Box(
            modifier = Modifier
                .clickable(role = Role.Button) { onUndo(item.id) }
                .semantics { contentDescription = undo }
                .heightIn(min = 48.dp)
                .padding(horizontal = sp.block),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(texts.undo), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.bg)
        }
    }
}
