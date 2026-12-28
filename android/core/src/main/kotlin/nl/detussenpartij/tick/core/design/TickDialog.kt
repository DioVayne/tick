package nl.detussenpartij.tick.core.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** How much a button of a dialog asks for attention: the one to expect, one that destroys something, or a quiet one (Cancel). */
enum class ButtonKind { Primary, Danger, Ghost }

/**
 * A question in a window of its own, over everything (as `ask` in public/dialog.js): a title, a text, then [content]:
 * a field perhaps, and the buttons ([DialogButton]). Buttons that follow each other stand side by side at the right
 * (`.dialog-buttons`); what does not fit there, with a long word or large text, goes to the next line. Going back or a
 * tap next to it is [onDismiss].
 */
@Composable
fun TickDialog(onDismiss: () -> Unit, title: String, text: String? = null, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        DialogCard(title, text, content = content)
        TellOver()
    }
}

/**
 * The same question drawn in the screen itself, for a screen that is an overlay on the back stack or a question over
 * one: in the middle, above the keyboard, with the veil of a sheet behind it. Going back is [onDismiss] too, so it
 * closes the question and not the screen under it.
 */
@Composable
fun TickDialogInScreen(onDismiss: () -> Unit, title: String, text: String? = null, content: @Composable () -> Unit) {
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
                // As wide as the web app's (`min(420px, 92vw)`).
                .padding(horizontal = LocalWindowInfo.current.containerDpSize.width * 0.04f, vertical = 16.dp)
                // A tap on the card itself is not a tap on the veil.
                .pointerInput(Unit) { detectTapGestures { } },
            content = content,
        )
    }
}

@Composable
private fun DialogCard(title: String, text: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.card)
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .semantics { paneTitle = title }
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text(title, style = type.heading.copy(fontSize = type.heading.fontSize * (17f / 18f)), fontWeight = FontWeight.Bold, color = colors.text, modifier = Modifier.semantics { heading() })
        if (text != null) Text(text, style = type.body, color = colors.muted, modifier = Modifier.padding(top = 8.dp))
        CompositionLocalProvider(LocalInDialog provides true) { DialogContent(Modifier.padding(top = 8.dp), content) }
    }
}

/** What is in a dialog, under each other; [DialogButton]s that follow each other side by side at the right. */
@Composable
private fun DialogContent(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val room = constraints.copy(minWidth = 0, minHeight = 0)
        val gap = 10.dp.roundToPx()
        val beside = 8.dp.roundToPx()
        class Line(val buttons: Boolean, val parts: MutableList<Placeable> = mutableListOf()) {
            val wide: Int get() = parts.sumOf { it.width } + beside * (parts.size - 1)
            val high: Int get() = parts.maxOf { it.height }
        }
        val lines = mutableListOf<Line>()
        for (measurable in measurables) {
            val button = measurable.parentData == DialogButtonMark
            val part = measurable.measure(room)
            val last = lines.lastOrNull()
            if (button && last != null && last.buttons && last.wide + beside + part.width <= width) last.parts += part
            else lines += Line(button, mutableListOf(part))
        }
        // A button is a finger high and looks lower, so two lines of them need nothing between them.
        fun above(i: Int) = if (i == 0 || (lines[i].buttons && lines[i - 1].buttons)) 0 else gap
        layout(width, lines.indices.sumOf { above(it) + lines[it].high }) {
            var y = 0
            for ((i, line) in lines.withIndex()) {
                y += above(i)
                var x = if (line.buttons) width - line.wide else 0
                for (part in line.parts) {
                    part.placeRelative(x, y + (line.high - part.height) / 2)
                    x += part.width + beside
                }
                y += line.high
            }
        }
    }
}

/** Tells [DialogContent] that a part is a button. */
private object DialogButtonMark : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = DialogButtonMark
}

/** Is this drawn in a dialog? Then a [DialogButton] is as small as its word, and the letters of a [BoxButton] are larger. */
internal val LocalInDialog = staticCompositionLocalOf { false }

/**
 * The button of a question. In a [TickDialog] it is a box around its word, as the web app has it: filled for the one
 * to expect, a plain surface with red letters for what destroys something. On a screen of its own (the first start) it
 * is as wide as the screen. A finger has at least 48 dp either way.
 */
@Composable
fun DialogButton(label: String, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = TickTheme.colors
    if (LocalInDialog.current) {
        val look = when (kind) {
            ButtonKind.Primary -> BoxKind.Primary
            ButtonKind.Danger -> BoxKind.Danger
            ButtonKind.Ghost -> BoxKind.Ghost
        }
        BoxButton(label, onClick, modifier.then(DialogButtonMark), kind = look, enabled = enabled)
        return
    }
    val fill = when (kind) {
        ButtonKind.Primary -> colors.accent
        else -> colors.fill
    }
    val ink = when (kind) {
        ButtonKind.Primary -> colors.accentText
        ButtonKind.Danger -> colors.danger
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
