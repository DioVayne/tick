package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The small button of a bar over the tasks (`button.small` in public/style.css): 30 dp high, in small letters, filled
 * for what is expected ([primary]) and with a thin line otherwise. A finger gets 48 dp: [SMALL_BUTTON_AIR] above and
 * under it is empty and belongs to the button, so what stands around it leaves that much less room.
 *
 * @param says what a screen reader says for it, when that is more than [label].
 */
@Composable
fun SmallButton(label: String, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, says: String = label, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val touches = remember { MutableInteractionSource() }
    val fill = if (primary) colors.accent else Color.Transparent
    val ink = if (primary) colors.accentText else colors.text
    Box(
        modifier = modifier
            .clickable(interactionSource = touches, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (says != label) Modifier.semantics { contentDescription = says } else Modifier)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(shape)
                .background(if (enabled) fill else fill.copy(alpha = fill.alpha * 0.4f))
                .then(if (primary) Modifier else Modifier.border(1.dp, colors.line, shape))
                .indication(touches, ripple())
                .heightIn(min = 30.dp)
                .padding(horizontal = 10.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = TickTheme.type.meta, color = if (enabled) ink else ink.copy(alpha = 0.5f), textAlign = TextAlign.Center)
        }
    }
}

/** The empty part above and under a [SmallButton] that still counts as the button. */
val SMALL_BUTTON_AIR: Dp = 9.dp
