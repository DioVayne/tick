package nl.detussenpartij.tick.core.tasklist

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope

/**
 * The place at the top of a task list where a card opens: the card for a new task, where the bar "New task…" is
 * (`#add` of the web app, which is both). The list goes on under it and can be used. The shell has one of these.
 *
 * What the card is, is composed by the shell, over the screen (a destination that is `inList`); it hands what it
 * draws to [Hold], and the list shows [content] in the place of its bar. So the card does not lose anything when the
 * list is scrolled or drawn anew, and what it opens over the screen (a picker) covers the whole window.
 */
@Stable
class TopCard {
    /** What the list draws in the place of its bar; null while no card is open. */
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    /** Something of the card lies over the whole screen (a picker): the list is out of reach then. */
    var covered: Boolean by mutableStateOf(false)
        private set

    /** How often "+" was tapped: the card then wants the keyboard, also when it was open already. */
    var asked: Int by mutableIntStateOf(0)
        private set

    /** The list still has to go to its top, to show the card. */
    internal var wanted: Boolean by mutableStateOf(false)

    /** The cursor is in the card: the round buttons over the tasks make room (`#add:focus-within`). */
    var typing: Boolean by mutableStateOf(false)

    /** A card was here before in this window: one that comes back after a page in front of the list gets the typing back. */
    var held: Boolean = false
        private set

    /**
     * The card was not opened here but came along, with what is in it, to the list that is shown now: it is there without
     * the cursor and without the keyboard.
     */
    var quiet: Boolean = false

    /** Where the card is, in the window. */
    var bounds: Rect = Rect.Zero

    /** "+" was tapped: show the card, from wherever the list was scrolled to, ready to type in. */
    fun ask() {
        asked++
        wanted = true
    }

    /** Draws [content] in the list for as long as this is composed; [covered]: something of the card is open over the screen. */
    @Composable
    fun Hold(covered: Boolean, content: @Composable () -> Unit) {
        val current by rememberUpdatedState(content)
        DisposableEffect(this) {
            val mine: @Composable () -> Unit = { current() }
            this@TopCard.content = mine
            onDispose {
                held = true
                if (this@TopCard.content !== mine) return@onDispose
                this@TopCard.content = null
                typing = false
            }
        }
        DisposableEffect(this, covered) {
            this@TopCard.covered = covered
            onDispose { this@TopCard.covered = false }
        }
    }

    /** Calls [onTap] for a tap next to the card, before what is tapped gets it. Scrolling the list is no tap. */
    suspend fun besides(scope: PointerInputScope, onTap: () -> Unit) = scope.awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val outside = content != null && !covered && down.position !in bounds
        if (waitForUpOrCancellation(PointerEventPass.Initial) != null && outside) onTap()
    }
}

/** The [TopCard] of the shell: for the lists that have a bar, and for the card. Null outside a shell and in a sheet. */
val LocalTopCard = staticCompositionLocalOf<TopCard?> { null }
