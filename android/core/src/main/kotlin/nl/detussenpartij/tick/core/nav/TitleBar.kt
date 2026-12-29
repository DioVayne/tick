package nl.detussenpartij.tick.core.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/**
 * What the shell draws for a screen outside that screen's own place. The screen gives it ([Hold]) for as long as it shows.
 */
open class ShellSlot {
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    @Composable
    internal fun Hold(content: @Composable () -> Unit) {
        val current by rememberUpdatedState(content)
        DisposableEffect(this) {
            val mine: @Composable () -> Unit = { current() }
            this@ShellSlot.content = mine
            // Only its own: the next screen may have put something there already.
            onDispose { if (this@ShellSlot.content === mine) this@ShellSlot.content = null }
        }
    }
}

/**
 * The place of the title in the top bar, for a screen that puts something of its own there: the field of the search,
 * which in the web app too takes the place of the title. The shell draws [content] there, and the title while it is null.
 */
class TitleBar : ShellSlot()

/** The [TitleBar] of the shell; null outside one. */
val LocalTitleBar = staticCompositionLocalOf<TitleBar?> { null }

/**
 * Is the top bar all for this screen now: the way back and what it puts in the [TitleBar], without the buttons of the
 * app? So Settings on a phone. False where the bar keeps its buttons (a tablet): then the screen draws its field itself.
 */
val LocalOwnBar = staticCompositionLocalOf { false }

/** How high the field of such a screen is at least. The bar keeps that room in the first picture, when the field is not there yet: the page does not jump. */
val OWN_BAR_FIELD = 52.dp

/**
 * Does something lie over the screen (a sheet, a task, the menu)? A field that is the first of its screen may not be
 * typed in then: Android gives a keyboard that is let go straight to the first thing it finds.
 */
val LocalUnderneath = staticCompositionLocalOf<() -> Boolean> { { false } }

/** Draws [content] where the title of the screen stands; outside a shell in its own place. */
@Composable
fun InTitleBar(content: @Composable () -> Unit) {
    val bar = LocalTitleBar.current
    if (bar == null) content() else bar.Hold(content)
}

/** The place over the whole window, bars and menu included, for a sheet or a question of a screen that has them around it. */
class OverScreen : ShellSlot()

/** The [OverScreen] of the shell; null outside one. */
val LocalOverScreen = staticCompositionLocalOf<OverScreen?> { null }

/**
 * Draws [content] (a picker, a question) over the whole window and not just over the screen it belongs to, as a dialog
 * of the web app lies over its bars. Outside a shell in its own place.
 */
@Composable
fun OverTheScreen(content: @Composable () -> Unit) {
    val over = LocalOverScreen.current
    if (over == null) content() else over.Hold(content)
}

/** Does the screen ask for the bottom bar, that is away under it otherwise (`Destination.noBar`)? */
class BarWish {
    var bar by mutableStateOf(false)
        internal set
}

/** The [BarWish] of the shell; null outside one. */
val LocalBarWish = staticCompositionLocalOf<BarWish?> { null }

/** The bottom bar is there for as long as this is drawn: the summary at the end of a round. */
@Composable
fun WithBottomBar() {
    val wish = LocalBarWish.current ?: return
    DisposableEffect(wish) {
        wish.bar = true
        onDispose { wish.bar = false }
    }
}
