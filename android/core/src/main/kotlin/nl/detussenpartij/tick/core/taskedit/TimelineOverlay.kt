package nl.detussenpartij.tick.core.taskedit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import nl.detussenpartij.tick.core.design.covered

/**
 * Where the line of a feature draws what must lie over the whole screen: its chooser (a place, a trigger), a
 * question. A line stands in the middle of a column, and a sheet drawn there would be squeezed into its row; so the
 * line hands the sheet to the screen with [TimelineOverlay], and the screen (the composer, the detail panel) draws
 * it with [Draw] as its last child, where its own pickers are.
 *
 * Whether the chooser is open stays with the line (`rememberSaveable`), so it survives a rotation and the system
 * stopping the app like the rest of the screen.
 */
class TimelineOverlayHost {
    private class Entry(val content: @Composable () -> Unit)

    private val entries = mutableStateListOf<Entry>()

    /** Anything open? The screen then leaves the keyboard alone. */
    val open: Boolean get() = entries.isNotEmpty()

    /** Draws what the lines handed over, the one opened last on top. */
    @Composable
    fun Draw() {
        val all = entries.toList()
        // The question before a photo is deleted lies over the photo: that is covered then, like the screen itself.
        all.forEachIndexed { i, entry -> Box(Modifier.fillMaxSize().covered(i < all.lastIndex)) { entry.content() } }
    }

    @Composable
    internal fun Hold(content: @Composable () -> Unit) {
        val current by rememberUpdatedState(content)
        DisposableEffect(this) {
            val entry = Entry { current() }
            entries += entry
            onDispose { entries -= entry }
        }
    }
}

/** The host of the screen a line stands in; null outside a timeline (the line then draws in its own place). */
val LocalTimelineOverlay = staticCompositionLocalOf<TimelineOverlayHost?> { null }

/** The host of a screen; it lives as long as the screen. */
@Composable
fun rememberTimelineOverlayHost(): TimelineOverlayHost = remember { TimelineOverlayHost() }

/**
 * Draws [content] over the screen the line stands in (a `PickerFrame`, a `TickDialogInScreen`). Call it from the
 * line only while the chooser is open: `if (open) TimelineOverlay { PlaceChooser(…) }`.
 *
 * The content is drawn at the place of the host, not of the line: read what the line needs
 * ([LocalTimelineScope], …) before, and use the values inside.
 */
@Composable
fun TimelineOverlay(content: @Composable () -> Unit) {
    val host = LocalTimelineOverlay.current
    if (host == null) content() else host.Hold(content)
}
