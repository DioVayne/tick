package nl.detussenpartij.tick.core.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** How much a button of a dialog asks for attention: the one to expect, one that destroys something, or a quiet one (Cancel). */
enum class ButtonKind { Primary, Danger, Ghost }

/**
 * A question in a window of its own, over everything (as `ask` in public/dialog.js): a title, a text, then [content]:
 * a field perhaps, and the buttons ([DialogButton]) under each other, so a long word and large text fit. Going back
 * or a tap next to it is [onDismiss].
 */
@Composable
fun TickDialog(onDismiss: () -> Unit, title: String, text: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) { DialogCard(title, text, content = content) }
}

/**
 * The same question drawn in the screen itself, for a screen that is an overlay on the back stack or a question over
 * one: in the middle, above the keyboard, with the veil of a sheet behind it. Going back is [onDismiss] too, so it
 * closes the question and not the screen under it.
 */
@Composable
fun TickDialogInScreen(onDismiss: () -> Unit, title: String, text: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim)
                .clearAndSetSemantics { }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        DialogCard(
            title = title,
            text = text,
            modifier = Modifier
                .align(Alignment.Center)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 28.dp, vertical = 16.dp)
                // A tap on the card itself is not a tap on the veil.
                .pointerInput(Unit) { detectTapGestures { } },
            content = content,
        )
    }
}

@Composable
private fun DialogCard(title: String, text: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .semantics { paneTitle = title }
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
        if (text != null) Text(text, style = type.body, color = colors.muted)
        content()
    }
}

/** A button of a dialog, as wide as the dialog and at least 48 dp high. */
@Composable
fun DialogButton(label: String, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val fill = when (kind) {
        ButtonKind.Primary -> colors.accent
        ButtonKind.Danger -> colors.danger
        ButtonKind.Ghost -> colors.fill
    }
    val ink = when (kind) {
        ButtonKind.Primary -> colors.accentText
        ButtonKind.Danger -> Color.White
        ButtonKind.Ghost -> colors.text
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(TickTheme.shapes.control)
            .background(if (enabled) fill else fill.copy(alpha = 0.4f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
    }
}
