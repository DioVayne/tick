package nl.detussenpartij.tick.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.columnOnPhoto
import nl.detussenpartij.tick.core.feature.ColumnPart
import nl.detussenpartij.tick.core.nav.ColumnScroll
import nl.detussenpartij.tick.core.nav.Navigator

/**
 * The third column of a wide window ([Frame.Beside]), as `#detail` in public/style.css from 1024 px on: the open task
 * beside the list, and without one what features have there ([ColumnPart]) or "Pick a task".
 */

/** How wide the column is (`--panel-w`), and the strip before it with a line in the middle (`#resizer`). */
internal val COLUMN_WIDTH = 380.dp
internal val COLUMN_GAP = 5.dp

/** The column up to the edge of the window: next to a camera or the system's buttons it is that much wider. */
@Composable
internal fun columnWidth(): Dp = COLUMN_WIDTH + WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues().calculateEndPadding(LocalLayoutDirection.current)

/** The place of the column beside the screen, with what stands in it while no task is open. The open task is drawn over it. */
@Composable
internal fun ColumnPlace(content: @Composable () -> Unit) = Row(Modifier.fillMaxHeight()) {
    Box(Modifier.width(COLUMN_GAP).fillMaxHeight(), contentAlignment = Alignment.Center) { VerticalDivider(thickness = 1.dp, color = TickTheme.colors.line) }
    Box(Modifier.width(columnWidth()).fillMaxHeight().background(columnOnPhoto(TickTheme.colors.side))) { content() }
}

/** What the column has while no task is open, beside the page [page] (`emptyPanel` in public/agendagrid.js). */
@Composable
internal fun EmptyColumn(parts: List<ColumnPart>, page: String) {
    val known = parts.map { part -> key(part.id) { part to part.shows(page) } }
    // Not known yet: nothing for the moment, so nothing jumps.
    if (known.any { it.second == null }) return
    val shown = known.filter { it.second == true }.map { it.first }
    val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.End + WindowInsetsSides.Vertical)
    if (shown.isEmpty()) {
        Text(
            stringResource(R.string.ui_pick_task), style = TickTheme.type.body, color = TickTheme.colors.muted, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().windowInsetsPadding(edges).padding(horizontal = 18.dp, vertical = 56.dp),
        )
        return
    }
    val alone = shown.size == 1
    val state = rememberScrollState()
    val scroll = remember(state) { ColumnScroll(state) }
    val (above, rest) = shown.partition { it.above && !alone }
    Column(Modifier.fillMaxSize().windowInsetsPadding(edges)) {
        for (part in above) key(part.id) { Box(Modifier.fillMaxWidth().padding(start = 18.dp, top = 16.dp, end = 18.dp)) { part.content(false, scroll) } }
        Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { scroll.window = it }) {
            Column(Modifier.fillMaxWidth().verticalScroll(state).padding(horizontal = 18.dp, vertical = if (above.isEmpty()) 16.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (part in rest) key(part.id) { part.content(alone, scroll) }
            }
        }
    }
}

/**
 * The navigator of what stands beside the third column, for the screen [own]: a task takes the place of the one that
 * is open there, another list or Today closes it (`showView` in public/app.js), and any other screen comes in front
 * of the list with the task still beside it. Back closes [own] itself, never the task beside it.
 *
 * @param inColumn does the screen with this id stand in the column?
 */
internal class BesideNavigator(private val stack: BackStack, private val own: Screen.Destination, private val inColumn: (String) -> Boolean) : Navigator {
    override fun open(id: String, arg: String?) {
        val to = Screen.Destination(id, arg)
        val screens = stack.screens
        val (tasks, rest) = screens.partition { it is Screen.Destination && inColumn(it.id) }
        when {
            inColumn(id) -> if (tasks.lastOrNull() != to) stack.show(rest + to)
            rest.lastOrNull() == to -> Unit
            ShellNav.view(to) != null -> stack.show(rest + to)
            else -> stack.push(to)
        }
    }

    override fun back(): Boolean = stack.close(own.id, own.arg)
    override fun close(id: String, arg: String?): Boolean = stack.close(id, arg)
    override fun replace(id: String, arg: String?, to: String?) = stack.replace(id, arg, to)
}

/** The navigator of what the empty column has: a page opens as from the menu ([page]), and what lies within a page on top of it. */
internal class ColumnNavigator(private val stack: BackStack, private val within: (String) -> Boolean, private val page: (String, String?) -> Unit) : Navigator {
    override fun open(id: String, arg: String?) = if (within(id)) stack.open(id, arg) else page(id, arg)
    override fun back(): Boolean = false
}
