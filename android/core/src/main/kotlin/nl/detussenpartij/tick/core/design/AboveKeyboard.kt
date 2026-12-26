package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity

/**
 * Keeps what is in this box above the keyboard. The box does not reach the bottom of the window (the bottom bar is
 * under it), so only the part of the keyboard that covers the box is padded away.
 */
@Composable
fun Modifier.aboveKeyboard(): Modifier {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    var under by remember { mutableIntStateOf(0) }
    return onGloballyPositioned { box ->
        val window = box.findRootCoordinates().size.height
        under = (window - (box.positionInRoot().y + box.size.height)).toInt().coerceAtLeast(0)
    }.padding(bottom = with(density) { (keyboard - under).coerceAtLeast(0).toDp() })
}
