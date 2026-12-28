package nl.detussenpartij.tick.core.pickers

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.design.sheetSurface
import nl.detussenpartij.tick.core.design.TickTheme
import kotlin.math.roundToInt

/** From this width on a picker is a dialog in the middle of the window; below it a sheet from the bottom. */
val WIDE_WINDOW: Dp = 600.dp

/** The width of a picker as a dialog (`.dpick` in style.css is 340 px). */
private val DIALOG_WIDTH = 360.dp

/**
 * The width of a picker as a dialog for the text as it is now: it grows with the text size of the app and the font
 * scale of the phone (to 1.75 times at most), or "Next week" breaks in the middle of a word with large text. The
 * window still is the limit.
 */
@Composable
private fun dialogWidth(): Dp {
    val text = TickTheme.type.body.fontSize.value / 16f * LocalDensity.current.fontScale
    return DIALOG_WIDTH * text.coerceIn(1f, 1.75f)
}

/** Is the app's window wide (a tablet, an unfolded phone, a phone on its side)? [from]: what is wide here. */
@Composable
fun isWideWindow(from: Dp = WIDE_WINDOW): Boolean {
    val width = LocalWindowInfo.current.containerSize.width
    return with(LocalDensity.current) { width.toDp() } >= from
}

/**
 * What this is on is measured and drawn as large as the whole window, over whatever stands beside its own place: for
 * what opens from the third column (an open task has 380 dp of a tablet on its side) and is a window of its own in the web app. Only
 * where nothing on the way up cuts off what sticks out and nothing beside it is drawn later. Where the place is the
 * whole window already nothing changes.
 */
@Composable
fun Modifier.overWindow(): Modifier {
    val window = LocalWindowInfo.current.containerSize
    return layout { measurable, room ->
        if (window.width <= 0 || window.height <= 0 || !room.hasBoundedWidth || !room.hasBoundedHeight) {
            val same = measurable.measure(room)
            return@layout layout(same.width, same.height) { same.place(0, 0) }
        }
        val all = measurable.measure(Constraints.fixed(window.width, window.height))
        layout(room.maxWidth, room.maxHeight) {
            val at = coordinates?.positionInRoot() ?: Offset.Zero
            all.place(-at.x.roundToInt(), -at.y.roundToInt())
        }
    }
}

/**
 * What a picker stands in, as public/popover.js decides for the web app: on a phone a [TickSheet] from the bottom,
 * in a wide window a dialog in the middle. Both have the veil behind them, close on a tap next to them and on back
 * ([onDismiss]), stay clear of the keyboard and the system bars, and scroll when the picker is higher than the room
 * there is (large text, a phone on its side).
 *
 * It is drawn in the screen itself, like [TickSheet] (no window of its own): call it where it may cover the screen,
 * for example next to a `TickSheet` in an overlay, or as the last child of the screen's own `Box`.
 *
 * @param title what a screen reader says when the picker appears ("Pick a date", "Repeat").
 * @param wide a dialog instead of a sheet; by default from the width of the window.
 * @param edge the room around the content: a menu ([MENU_EDGE]) has less of it, as its lines have room of their own.
 * @param hideKeyboard put away a keyboard that is open for the field underneath when the picker opens.
 */
@Composable
fun PickerFrame(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = isWideWindow(),
    hideKeyboard: Boolean = true,
    edge: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (hideKeyboard) {
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) { keyboard?.hide() }
    }
    val insets = WindowInsets.safeDrawing
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.sheet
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
            modifier = if (wide) Modifier.align(Alignment.Center).windowInsetsPadding(insets).padding(16.dp) else Modifier.align(Alignment.BottomCenter),
            enter = if (wide) fadeIn() + scaleIn(initialScale = 0.96f) else slideInVertically { it },
            exit = if (wide) fadeOut() + scaleOut(targetScale = 0.96f) else slideOutVertically { it },
        ) {
            Column(
                modifier = (if (wide) dialogLook(shape) else sheetLook(insets))
                    .semantics { paneTitle = title }
                    .verticalScroll(rememberScrollState())
                    .padding(start = edge, end = edge, top = edge, bottom = if (wide) edge else maxOf(edge + 2.dp, 12.dp)),
                // The one place the content is drawn, sheet or dialog: what is kept with `rememberSaveable` goes by the
                // place of the call, and turning the phone goes from the one to the other.
                content = content,
            )
        }
    }
}

/** A card in the middle of the window. */
@Composable
private fun dialogLook(shape: Shape): Modifier {
    val colors = TickTheme.colors
    return Modifier
        .widthIn(max = dialogWidth())
        .fillMaxWidth()
        .shadow(12.dp, shape)
        .clip(shape)
        .background(colors.card)
        .border(1.dp, colors.line, shape)
        // A tap on the dialog itself is not a tap on the veil.
        .pointerInput(Unit) { detectTapGestures { } }
}

/** The look of a [TickSheet], and never up into the status bar: the veil stays visible above it. */
@Composable
private fun sheetLook(insets: WindowInsets): Modifier {
    val density = LocalDensity.current
    return Modifier
        .fillMaxWidth()
        .sheetSurface()
        .layout { measurable, constraints ->
            val top = insets.getTop(density) + 16.dp.roundToPx()
            val max = if (constraints.hasBoundedHeight) (constraints.maxHeight - top).coerceAtLeast(constraints.minHeight) else constraints.maxHeight
            val placeable = measurable.measure(constraints.copy(maxHeight = max))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
}
