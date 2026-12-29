package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The parts Settings, What's new and Help are made of, as the web app draws its settings (`.set-group-h`, `.set-list`,
 * `.set-block`, `.set-seg` in style.css): a quiet heading per group, a card with rows, and a choice between a few
 * words next to each other.
 */

/** The heading of a group of rows ("USE"): small, quiet, and a heading for a screen reader. */
@Composable
fun GroupHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = TickTheme.type.small.copy(letterSpacing = 0.6.sp),
        fontWeight = FontWeight.SemiBold,
        color = TickTheme.colors.muted,
        // A screen reader says the word itself, not its capitals letter by letter.
        modifier = modifier.headingOnPhoto().padding(horizontal = TickTheme.spacing.tight).semantics {
            heading()
            contentDescription = text
        },
    )
}

/**
 * "DESCRIPTION", "SUBTASKS": small capitals above a card of an open task (`#detail .dsect > h3`): 22 dp under the card
 * before it and 8 dp above its own.
 *
 * @param end what stands at the end of the line (the button "Split with AI" of the subtasks).
 */
@Composable
fun CardHeading(text: String, end: (@Composable () -> Unit)? = null) {
    // A card keeps 12 dp above itself; its heading stands nearer to it.
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text.uppercase(),
            style = TickTheme.type.small.copy(letterSpacing = 0.84.sp),
            color = TickTheme.colors.muted,
            fontWeight = FontWeight.SemiBold,
            modifier = modifier.semantics { heading() },
        )
    }
    if (end == null) {
        words(Modifier.offset(y = 4.dp).padding(start = 16.dp, end = 16.dp, top = 18.dp))
        return
    }
    // The button is 48 dp to tap and looks lower: the words stand on its middle.
    // With large letters it goes under the words rather than breaking them.
    FlowRow(
        Modifier.fillMaxWidth().offset(y = 12.dp).padding(start = 16.dp, end = 12.dp, top = 2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        words(Modifier.padding(end = 8.dp))
        end()
    }
}

/** The card the rows of a group stand in. Put a [RowDivider] between two rows. */
@Composable
fun RowCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.card
    Column(modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape), content = content)
}

/** The hairline between two rows of a [RowCard]. */
@Composable
fun RowDivider() = HorizontalDivider(thickness = 1.dp, color = TickTheme.colors.line)

/**
 * A row of a [RowCard]: an icon, a title, a second line, and with [onClick] an arrow: the row opens something.
 *
 * @param subtitle the quiet second line; it may run over more lines (the sentence of a help card).
 * @param selected the row whose block is open next to the list (a wide window).
 * @param mark what a dot at the end of the row means, for a screen reader ("New"); null: no dot.
 * @param strong the title in semibold, as a row that opens a block; false for a row that only tells something.
 */
@Composable
fun CardRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    selected: Boolean = false,
    mark: String? = null,
    strong: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) colors.sel else Color.Transparent)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick).semantics { this.selected = selected } else Modifier.semantics(mergeDescendants = true) { })
            .heightIn(min = if (subtitle != null) 56.dp else 48.dp)
            .padding(horizontal = 14.dp, vertical = sp.pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = colors.muted, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(title, style = TickTheme.type.body, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium, color = colors.text)
            if (subtitle != null) Text(subtitle, style = TickTheme.type.meta, color = colors.muted)
        }
        if (mark != null) Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent).semantics { contentDescription = mark })
        if (onClick != null) Icon(TickIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * A choice between a few words: next to each other, the chosen one filled, as `.set-seg` of the web app. When the
 * words do not fit next to each other (large text, a narrow window, long words) they stand under each other (four
 * words first two by two), so no word is ever cut off. Every word is 48 dp high to touch.
 *
 * @param options the values with their words.
 * @param describe what a screen reader says for a word: the setting with the choice ("Text size: Large").
 * @param enabled false: the choice is shown and cannot be changed now (a setting of the account without a connection).
 */
@Composable
fun <T> Segments(
    options: List<Pair<T, String>>,
    selected: T,
    describe: (String) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val colors = TickTheme.colors
    // Half of the 48 dp a word is high: fully round next to each other, and still a box when they stand under each other.
    val shape = RoundedCornerShape(24.dp)
    Layout(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp + SEGMENT_GAP)).background(TickTheme.rowInset).padding(SEGMENT_GAP).selectableGroup(),
        content = {
            for ((value, name) in options) {
                val on = value == selected
                val says = describe(name)
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (on) colors.accent.copy(alpha = if (enabled) 1f else 0.5f) else Color.Transparent)
                        .selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(value) })
                        .semantics { contentDescription = says }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = name,
                        style = TickTheme.type.label,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) colors.accentText else if (enabled) colors.text else colors.muted,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
    ) { cells, constraints ->
        val count = cells.size
        val gap = SEGMENT_GAP.roundToPx()
        val width = constraints.maxWidth
        val touch = 48.dp.roundToPx()
        val widest = cells.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        if (count > 0 && widest * count + gap * (count - 1) <= width) {
            val each = (width - gap * (count - 1)) / count
            val height = maxOf(touch, cells.maxOf { it.minIntrinsicHeight(each) })
            val placed = cells.map { it.measure(Constraints.fixed(each, height)) }
            layout(width, height) {
                var x = 0
                for (cell in placed) {
                    cell.placeRelative(x, 0)
                    x += each + gap
                }
            }
        } else if (count > 0 && cells.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gap * (count - 1) <= width) {
            // Not all as wide as the longest word, but side by side (`.set-seg`): each its own width and a share of what is left.
            val own = cells.map { it.maxIntrinsicWidth(Constraints.Infinity) }
            val more = (width - gap * (count - 1) - own.sum()) / count
            val height = maxOf(touch, cells.indices.maxOf { cells[it].minIntrinsicHeight(own[it] + more) })
            val placed = cells.mapIndexed { i, cell -> cell.measure(Constraints.fixed(own[i] + more, height)) }
            layout(width, height) {
                var x = 0
                for (cell in placed) {
                    cell.placeRelative(x, 0)
                    x += cell.width + gap
                }
            }
        } else if (count == 4 && widest * 2 + gap <= width) {
            // Four words that do not fit on one line: two by two, before they go under each other.
            val each = (width - gap) / 2
            val height = maxOf(touch, cells.maxOf { it.minIntrinsicHeight(each) })
            val placed = cells.map { it.measure(Constraints.fixed(each, height)) }
            layout(width, height * 2 + gap) {
                placed.forEachIndexed { i, cell -> cell.placeRelative((i % 2) * (each + gap), (i / 2) * (height + gap)) }
            }
        } else {
            val placed = cells.map { it.measure(Constraints(minWidth = width, maxWidth = width, minHeight = touch)) }
            layout(width, placed.sumOf { it.height } + gap * (count - 1).coerceAtLeast(0)) {
                var y = 0
                for (cell in placed) {
                    cell.placeRelative(0, y)
                    y += cell.height + gap
                }
            }
        }
    }
}

private val SEGMENT_GAP = 3.dp
