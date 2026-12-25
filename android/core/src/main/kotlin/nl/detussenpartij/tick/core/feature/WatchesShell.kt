package nl.detussenpartij.tick.core.feature

import androidx.compose.runtime.Composable

/**
 * A feature whose object implements this next to [Feature] watches something for as long as the app's own screens
 * are shown (someone is logged in, the shell is on the screen), and may open a screen of its own when it happens:
 * driving mode comes up when the phone notices you drive. The shell calls [Watch] of every enabled feature that has
 * one; it draws nothing. `LocalNavigator` opens the screen.
 */
interface WatchesShell {
    @Composable
    fun Watch()
}
