package nl.detussenpartij.tick.core.design

import android.graphics.Rect
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/**
 * The small menu that belongs to what it is drawn in: a held task, a field with a choice. It has a colour of its own
 * ([TickColors.menu]), a line around it ([TickColors.menuLine]) and a shadow, so it stands loose from the rows and from
 * a photo behind them. A tap beside it and Back close it. It goes at once, without fading: nothing of it is in the way
 * of a drag that starts then.
 *
 * It is a window of its own. One that opens while a finger is down gets nothing of that finger: Android keeps sending
 * it to the window it came down in. So letting go chooses nothing.
 *
 * @param held it belongs to something under a finger: above it when there is room, where the hand does not cover it.
 */
@Composable
fun TickMenu(open: Boolean, onDismiss: () -> Unit, held: Boolean = false, content: @Composable () -> Unit) {
    if (!open) return
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val view = LocalView.current
    val density = LocalDensity.current
    var above by remember { mutableStateOf(held) }
    val place = remember(view, density, held) { BesideAnchor(view, density, held) { above = it } }
    val motion = LocalMotion.current
    // It grows a little, but does not fade in: a window of its own takes a moment as it is, and the finger is waiting.
    val shown = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(100)) }
    Popup(popupPositionProvider = place, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier
                .graphicsLayer {
                    scaleX = 0.92f + 0.08f * shown.value
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(0.1f, if (above) 1f else 0f)
                }
                .shadow(8.dp, shape)
                .background(colors.menu, shape)
                .border(MENU_LINE, colors.menuLine, shape)
                .then(with(density) { place.room().let { Modifier.sizeIn(maxWidth = it.width.toDp(), maxHeight = it.height.toDp()) } })
                .width(IntrinsicSize.Max)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
        ) { content() }
    }
}

/** One line of a [TickMenu]. [danger]: it takes something away. [chosen]: what the field has now. */
@Composable
fun TickMenuItem(text: String, icon: ImageVector? = null, danger: Boolean = false, chosen: Boolean = false, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val ink = if (danger) colors.menuDanger else colors.text
    // Large text gets a wider menu before it gets a second line.
    val widest = 280.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    Row(
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .fillMaxWidth()
            .widthIn(min = 112.dp, max = widest)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Text(text, style = TickTheme.type.row, color = ink, fontWeight = if (chosen) FontWeight.SemiBold else null)
    }
}

/** The line around a menu, and around the held task it belongs to. */
val MENU_LINE = 1.5.dp

/** Where a menu stands, in the pixels of the window: apart from any screen, so a test can ask it. */
internal object MenuPlace {
    /**
     * @param anchor what the menu belongs to.
     * @param free the part of the window no bar or keyboard covers.
     * @param above over the anchor first, else under it first; the other side when there is no room.
     * @param gap between the anchor and the menu.
     * @param edge to keep free along the sides of [free].
     * @param inset how far the menu stands in from the side of the anchor.
     * @return the place, and whether it is above the anchor. With room on neither side the menu goes to the far end of
     *   the anchor, on the side with the most room, so the beginning of its text stays in sight.
     */
    fun at(anchor: IntRect, free: IntRect, menu: IntSize, above: Boolean, gap: Int, edge: Int, inset: Int, rtl: Boolean = false): Pair<IntOffset, Boolean> {
        val over = anchor.top - gap - menu.height
        val under = anchor.bottom + gap
        val fitsOver = over >= free.top + edge
        val fitsUnder = under + menu.height <= free.bottom - edge
        val up = when {
            fitsOver && fitsUnder -> above
            fitsOver || fitsUnder -> fitsOver
            else -> anchor.top - free.top > free.bottom - anchor.bottom
        }
        val lowest = free.bottom - edge - menu.height
        val y = (if (up) over else under).coerceAtMost(lowest).coerceAtLeast(free.top + edge)
        val left = (fitsOver || fitsUnder) != rtl
        val x = (if (left) anchor.left + inset else anchor.right - inset - menu.width).coerceAtMost(free.right - edge - menu.width).coerceAtLeast(free.left + edge)
        return IntOffset(x, y) to up
    }
}

private class BesideAnchor(private val view: View, density: Density, private val held: Boolean, private val onSide: (above: Boolean) -> Unit) : PopupPositionProvider {
    private val gap = with(density) { (if (held) 6.dp else 4.dp).roundToPx() }
    private val edge = with(density) { 8.dp.roundToPx() }
    private val inset = with(density) { (if (held) 12.dp else 0.dp).roundToPx() }

    /** What is free of the window the anchor is in, counted from the corner of that window. */
    private fun free(): IntRect {
        val seen = Rect().also(view::getWindowVisibleDisplayFrame)
        val from = IntArray(2).also(view.rootView::getLocationOnScreen)
        return IntRect(seen.left - from[0], seen.top - from[1], seen.right - from[0], seen.bottom - from[1])
    }

    /** How big the menu can be at most; what does not fit scrolls. */
    fun room(): IntSize = free().let { IntSize((it.width - 2 * edge).coerceAtLeast(edge), (it.height - 2 * edge).coerceAtLeast(edge)) }

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val (at, above) = MenuPlace.at(anchorBounds, free(), popupContentSize, held, gap, edge, inset, rtl = layoutDirection == LayoutDirection.Rtl)
        onSide(above)
        return at
    }
}
