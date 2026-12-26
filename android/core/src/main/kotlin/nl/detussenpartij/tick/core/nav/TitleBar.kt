package nl.detussenpartij.tick.core.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The place of the title in the top bar, for a screen that puts something of its own there: the field of the search,
 * which in the web app too takes the place of the title. The shell draws [content] there, and the title while it is null.
 */
class TitleBar {
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    @Composable
    internal fun Hold(content: @Composable () -> Unit) {
        val current by rememberUpdatedState(content)
        DisposableEffect(this) {
            val mine: @Composable () -> Unit = { current() }
            this@TitleBar.content = mine
            // Only its own: the next screen may have put something there already.
            onDispose { if (this@TitleBar.content === mine) this@TitleBar.content = null }
        }
    }
}

/** The [TitleBar] of the shell; null outside one. */
val LocalTitleBar = staticCompositionLocalOf<TitleBar?> { null }

/** Draws [content] where the title of the screen stands; outside a shell in its own place. */
@Composable
fun InTitleBar(content: @Composable () -> Unit) {
    val bar = LocalTitleBar.current
    if (bar == null) content() else bar.Hold(content)
}
