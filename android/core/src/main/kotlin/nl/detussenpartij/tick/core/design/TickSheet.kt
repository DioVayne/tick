package nl.detussenpartij.tick.core.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A sheet that comes up from the bottom over the screen, above the keyboard: the veil behind it closes it
 * ([onDismiss]), and so does going back, whether it is a screen of its own on the back stack or drawn inside one (then
 * the screen under it stays). Drawn in the screen itself (no window of its own), so it follows the keyboard without a
 * jump.
 *
 * @param title what a screen reader says when the sheet appears.
 */
@Composable
fun TickSheet(onDismiss: () -> Unit, modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val motion = LocalMotion.current
    val shown = remember { MutableTransitionState(!motion).apply { targetState = true } }
    // Before the content: what is inside (a page of the picker) goes back first.
    BackHandler(onBack = onDismiss)
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(visibleState = shown, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clearAndSetSemantics { }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            )
        }
        AnimatedVisibility(
            visibleState = shown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().sheetSurface().semantics { if (title != null) paneTitle = title },
                content = content,
            )
        }
    }
}

/** The surface of a sheet at the bottom of the screen: the card with its round top, clear of the keyboard and the bars. */
@Composable
internal fun Modifier.sheetSurface(): Modifier = this
    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
    .background(TickTheme.colors.card)
    // A tap on the sheet itself is not a tap on the veil.
    .pointerInput(Unit) { detectTapGestures { } }
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
