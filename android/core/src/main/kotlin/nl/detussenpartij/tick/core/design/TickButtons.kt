package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The looks of a [BoxButton], by the names style.css has for them. */
enum class BoxKind {
    /** Filled with the accent: what the screen is for. */
    Primary,

    /** A box with a hairline (`button.ghost`). */
    Ghost,

    /** The same with red words (`button.danger`): it takes something away. */
    Danger,

    /** Lightly tinted, with the words in the colour of a link (`.set-btn.tint`). */
    Tint,
}

/**
 * A button as the web app draws one: a small box around its word, no wider than that needs (give it a `weight` or
 * `fillMaxWidth` to be wider). It looks 40 dp high, or 32 dp when [small]; a finger always has 48 dp, so leave no
 * extra room between two of them above each other.
 *
 * @param says what a screen reader calls it when the word alone does not say what it is about ("Edit Home").
 */
@Composable
fun BoxButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: BoxKind = BoxKind.Ghost,
    small: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    says: String? = null,
) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val ink = when (kind) {
        BoxKind.Primary -> colors.accentText
        BoxKind.Ghost -> colors.text
        BoxKind.Danger -> colors.danger
        BoxKind.Tint -> colors.link
    }.let { if (enabled) it else it.copy(alpha = 0.5f) }
    val fill = when (kind) {
        BoxKind.Primary -> colors.accent.copy(alpha = if (enabled) 1f else 0.4f)
        BoxKind.Tint -> colors.accent.copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .background(fill)
            .then(if (kind == BoxKind.Ghost || kind == BoxKind.Danger) Modifier.border(BorderStroke(1.dp, colors.line), shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (says != null) Modifier.semantics { contentDescription = says } else Modifier)
            .heightIn(min = if (small) 32.dp else 40.dp)
            .padding(horizontal = if (small) 10.dp else 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Text(
            label,
            // The buttons of a dialog have the letters of the page (`.dialog-buttons`).
            style = if (small) TickTheme.type.meta else if (LocalInDialog.current) TickTheme.type.body else TickTheme.type.label,
            fontWeight = if (!small && LocalInDialog.current) FontWeight.Normal else if (kind == BoxKind.Primary) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            textAlign = TextAlign.Center,
        )
    }
}
