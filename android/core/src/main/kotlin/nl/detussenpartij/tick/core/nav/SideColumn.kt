package nl.detussenpartij.tick.core.nav

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp

/**
 * The third column of a wide window (`#detail` from 1024 px in public/style.css): the open task beside the list, not
 * over it. The shell has one, and gives it to what it draws there ([LocalSideColumn]).
 */
@Stable
class SideColumn {
    /** Something of the column lies over the whole window (a picker): what stands beside the column is out of reach then. */
    var covered: Boolean by mutableStateOf(false)
        private set

    /** Says whether something of the column is open over the whole window, for as long as this is composed. */
    @Composable
    fun Covers(covered: Boolean) = DisposableEffect(this, covered) {
        this@SideColumn.covered = covered
        onDispose { this@SideColumn.covered = false }
    }
}

/** The [SideColumn] this stands in; null where it has the whole window (a phone, a smaller tablet). */
val LocalSideColumn = staticCompositionLocalOf<SideColumn?> { null }

/** How wide the screen is, when the shell has something beside it; null: as wide as the window. */
val LocalScreenWidth = compositionLocalOf<Dp?> { null }

/** The width a screen has: that of the window, less the menu and the third column beside it. */
@Composable
fun screenWidth(): Dp = LocalScreenWidth.current ?: with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }

/** How the third column scrolls while no task is open, for a part of it that wants something of itself in view. */
@Stable
class ColumnScroll(val state: ScrollState) {
    /** The place the parts scroll in. */
    var window: LayoutCoordinates? = null

    /** Brings [y] of [part] into view with [above] over it (px); a place that is there already stays where it is. */
    suspend fun show(part: LayoutCoordinates, y: Float, above: Float) {
        val seen = window?.takeIf { it.isAttached && part.isAttached } ?: return
        val down = seen.localPositionOf(part, Offset(0f, y)).y - above
        if (down > 0) state.scrollBy(down)
    }
}
