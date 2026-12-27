package nl.detussenpartij.tick.core.tasknotes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.logic.Markdown
import nl.detussenpartij.tick.logic.Markdown.Block
import nl.detussenpartij.tick.logic.Markdown.Inline

/** A checklist line is a full touch target, 48 dp like the cells of the pickers (a little more than `TickSpacing.touch`); less in [NotesView] with `tight`. */
private val CHECK_ROW = 48.dp

/** The box itself. */
private val BOX = 18.dp

/** A box that can only be read: its size, and the grey of a control that is off in a browser. */
private val READ_BOX = 13.dp
private val OFF = Color(0x4D767676)

/**
 * The notes of a task, drawn from the tree `logic.Markdown` reads, as `.md` in public/style.css looks: headings,
 * paragraphs that keep their line breaks, bold, italic, struck and code, lists (one level of items under an item),
 * links, quotes, code blocks, a line, and checklist lines with a box that can be ticked. Tables, images and HTML are
 * plain text, as in the web app.
 *
 * The text can be selected (long press). A tap on a link opens it ([onLink]); a tap on a box calls [onToggle] with the
 * whole text in which that one box is ticked or unticked (`Markdown.toggleTask`): save it, and pass it back in.
 *
 * @param onToggle null draws the boxes but they cannot be ticked (a completed task).
 * @param tight the lines of a checklist are as high as other lines: for a text that is only read (a card of Tidy up).
 * @param onLink what opens an address; by default the browser (or the mail app). The address passed `safeHref`:
 *   only http, https and mailto get here.
 */
@Composable
fun NotesView(
    text: String,
    modifier: Modifier = Modifier,
    onToggle: ((text: String) -> Unit)? = null,
    tight: Boolean = false,
    onLink: (href: String) -> Unit = rememberLinkOpener(),
) {
    NotesLines(text, modifier, onToggle?.let { toggle -> { line -> toggle(Markdown.toggleTask(text, line)) } }, onLink, tight)
}

/** [NotesView] for a caller that keeps the text itself: [onToggle] gets the line of the box that was tapped. */
@Composable
internal fun NotesLines(text: String, modifier: Modifier, onToggle: ((line: Int) -> Unit)?, onLink: (href: String) -> Unit, tight: Boolean = false) {
    val blocks = remember(text) { Markdown.parse(text) }
    val colors = TickTheme.colors
    val base = notesStyle()
    val look = Look(
        base = base,
        link = colors.link,
        muted = colors.muted,
        line = colors.line,
        codeBackground = colors.text.copy(alpha = 0.08f),
        accent = colors.accent,
        accentText = colors.accentText,
        onLink = onLink,
        onToggle = onToggle,
        tight = tight,
    )
    SelectionContainer(modifier) {
        Blocks(blocks, look, base.color)
    }
}

/**
 * The text of the notes (`.md`: 15/16 of the body size, lines 1.5 high). Every line is that high, the first and the
 * last too, as on a web page: so one line in a list is as high as a line in a paragraph.
 */
@Composable
internal fun notesStyle(): TextStyle = TickTheme.type.row.copy(
    lineHeight = 1.5.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    color = TickTheme.colors.text,
)

/** Opens an address in the browser or the mail app; an address nothing on the phone can open does nothing. */
@Composable
fun rememberLinkOpener(): (String) -> Unit {
    val handler = LocalUriHandler.current
    return remember(handler) {
        { href -> try { handler.openUri(href) } catch (_: IllegalArgumentException) { /* nothing can open it */ } }
    }
}

/** The colours and the base text style of the notes, and what a link and a box do. */
@Immutable
private class Look(
    val base: TextStyle,
    val link: Color,
    val muted: Color,
    val line: Color,
    val codeBackground: Color,
    val accent: Color,
    val accentText: Color,
    val onLink: (String) -> Unit,
    val onToggle: ((line: Int) -> Unit)?,
    val tight: Boolean,
)

/** The margins of a block, in em of the base text (`.md h1 { margin: .8em 0 .3em }` and so on). */
private fun margins(block: Block): Pair<Float, Float> = when (block) {
    is Block.Heading -> 0.8f * headingSize(block.level) to 0.3f * headingSize(block.level)
    is Block.Paragraph -> 0.5f to 0.5f
    is Block.Items -> 0.4f to 0.4f
    is Block.Quote -> 0.5f to 0.5f
    is Block.CodeBlock -> 0.9f to 0.9f
    Block.Rule -> 0.8f to 0.8f
}

private fun headingSize(level: Int): Float = when (level) {
    1 -> 1.15f
    2 -> 1.05f
    else -> 1f
}

@Composable
private fun em(style: TextStyle, em: Float): Dp = with(LocalDensity.current) { style.fontSize.toDp() * em }

/** Blocks under each other. Margins between two blocks fall together (the larger one counts), as on a web page; none above the first and under the last. */
@Composable
private fun Blocks(blocks: List<Block>, look: Look, color: Color) {
    Column(Modifier.fillMaxWidth()) {
        blocks.forEachIndexed { i, block ->
            if (i > 0) Spacer(Modifier.height(em(look.base, maxOf(margins(blocks[i - 1]).second, margins(block).first))))
            when (block) {
                is Block.Heading -> Text(
                    text = inline(block.inline, look, null),
                    style = look.base.copy(fontSize = look.base.fontSize * headingSize(block.level), fontWeight = FontWeight.Bold, color = color),
                    modifier = Modifier.semantics { heading() },
                )
                is Block.Paragraph -> Text(
                    text = buildAnnotatedString {
                        block.lines.forEachIndexed { n, line ->
                            if (n > 0) append('\n')
                            append(inline(line, look, null))
                        }
                    },
                    style = look.base.copy(color = color),
                )
                is Block.Items -> Items(block.ordered, block.items, look, color, struck = false)
                is Block.Quote -> Box(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind { drawRect(look.line, size = Size(3.dp.toPx(), size.height)) }
                        .padding(start = 13.dp),
                ) {
                    Blocks(block.blocks, look, look.muted)
                }
                is Block.CodeBlock -> Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(TickTheme.shapes.control)
                        .background(look.codeBackground)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(block.text, style = look.base.copy(fontFamily = FontFamily.Monospace, fontSize = look.base.fontSize * 0.9f, color = color), softWrap = false)
                }
                Block.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
            }
        }
    }
}

/**
 * A list: a bullet or a number before every item, or its box when it is a checklist item. A ticked item is grey and
 * struck through, with the items under it (as `.md li.done` does).
 */
@Composable
private fun Items(ordered: Boolean, items: List<Markdown.Item>, look: Look, color: Color, struck: Boolean) {
    // The room before the text: 1.4em for a bullet or a number; in a list with boxes the width of a box, so that the
    // texts of all its items start under each other.
    // A list of ten or more gets the room its longest number needs.
    val digits = if (ordered) items.size.toString().length else 1
    val gutter = if (!look.tight && items.any { it.task != null }) CHECK_ROW else em(look.base, 1.4f + 0.6f * (digits - 1))
    val lineHeight = em(look.base, 1.5f)
    val row = if (look.tight) lineHeight else CHECK_ROW
    // One line of text stands in the middle of the row of its box.
    val inset = ((row - lineHeight) / 2).coerceAtLeast(0.dp)
    Column(Modifier.fillMaxWidth()) {
        items.forEachIndexed { i, item ->
            val task = item.task
            val done = struck || task?.checked == true
            val shade = if (done) look.muted else color
            val deco = if (done) TextDecoration.LineThrough else null
            Row(Modifier.fillMaxWidth()) {
                if (task != null) {
                    val label = remember(item) { Markdown.plainText(listOf(Block.Paragraph(listOf(item.inline)))) }
                    CheckBox(task.checked, label, look, if (look.tight) DpSize(em(look.base, 0.7f) + READ_BOX, row) else DpSize(row, row)) { look.onToggle?.invoke(task.line) }
                } else if (!ordered) {
                    Bullet(look.base, shade, gutter)
                } else {
                    Text(
                        text = "${i + 1}.",
                        style = look.base.copy(color = shade),
                        textAlign = TextAlign.End,
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.widthIn(min = gutter).padding(end = em(look.base, 0.4f)),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = inline(item.inline, look, deco),
                        style = look.base.copy(color = shade),
                        modifier = if (task != null) Modifier.padding(vertical = inset) else Modifier,
                    )
                    if (item.children.isNotEmpty()) Items(ordered = false, item.children, look, color, struck = done)
                }
            }
        }
    }
}

/** The dot before a line of a list, as large as a browser draws it; [room]: how far the text is from the edge. */
@Composable
fun Bullet(style: TextStyle, color: Color, room: Dp = em(style, 1.4f)) {
    val letter = em(style, 1f)
    val high = with(LocalDensity.current) { if (style.lineHeight.isEm) letter * style.lineHeight.value else style.lineHeight.toDp() }
    Canvas(Modifier.size(room, high)) { drawCircle(color, letter.toPx() / 6, Offset(size.width - letter.toPx() * 0.9f, size.height / 2 + letter.toPx() * 0.05f)) }
}

/** The box of a checklist line, as the tick box of a task: a rounded square that is filled with a check mark when ticked. */
@Composable
private fun CheckBox(checked: Boolean, label: String, look: Look, room: DpSize, onToggle: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val enabled = look.onToggle != null
    val border = look.muted.copy(alpha = if (enabled) 1f else 0.5f)
    Box(
        modifier = Modifier
            .size(room)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox) {
                haptics.performHapticFeedback(if (checked) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onToggle()
            }
            .semantics { contentDescription = label },
        contentAlignment = if (look.tight) Alignment.CenterStart else Alignment.Center,
    ) {
        // Only to read: small and grey, as a browser draws a box that is off.
        if (look.tight && !enabled) Canvas(Modifier.padding(start = em(look.base, 0.2f)).size(READ_BOX)) {
            val radius = CornerRadius(2.5.dp.toPx())
            val stroke = 1.dp.toPx()
            if (checked) {
                drawRoundRect(OFF, cornerRadius = radius)
                mark(Color.White)
            } else drawRoundRect(OFF, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), radius, Stroke(stroke))
        } else Canvas(Modifier.size(BOX)) {
            val radius = CornerRadius(4.dp.toPx())
            val stroke = 1.5.dp.toPx()
            if (!checked) {
                drawRoundRect(border, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), radius, Stroke(stroke))
            } else {
                drawRoundRect(look.accent.copy(alpha = if (enabled) 1f else 0.6f), cornerRadius = radius)
                mark(look.accentText)
            }
        }
    }
}

/** The check mark in a ticked box. */
private fun DrawScope.mark(color: Color) {
    val a = Offset(size.width * 0.24f, size.height * 0.53f)
    val b = Offset(size.width * 0.43f, size.height * 0.71f)
    val c = Offset(size.width * 0.77f, size.height * 0.31f)
    drawLine(color, a, b, size.width * 0.12f, StrokeCap.Round)
    drawLine(color, b, c, size.width * 0.12f, StrokeCap.Round)
}

/** A line of the notes as one text with its marks: bold, italic, struck, code and links. */
private fun inline(nodes: List<Inline>, look: Look, decoration: TextDecoration?): AnnotatedString = buildAnnotatedString {
    if (decoration != null) pushStyle(SpanStyle(textDecoration = decoration))
    append(nodes, look, decoration)
    if (decoration != null) pop()
}

private fun AnnotatedString.Builder.append(nodes: List<Inline>, look: Look, decoration: TextDecoration?) {
    for (node in nodes) {
        when (node) {
            is Inline.Text -> append(node.text)
            is Inline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9.em, background = look.codeBackground)) { append(node.text) }
            is Inline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(node.children, look, decoration) }
            is Inline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(node.children, look, decoration) }
            is Inline.Strike -> {
                val both = plus(decoration, TextDecoration.LineThrough)
                withStyle(SpanStyle(textDecoration = both)) { append(node.children, look, both) }
            }
            is Inline.Link -> {
                val both = plus(decoration, TextDecoration.Underline)
                val styles = TextLinkStyles(SpanStyle(color = look.link, textDecoration = both))
                withLink(LinkAnnotation.Clickable(node.href, styles) { look.onLink(node.href) }) { append(node.children, look, both) }
            }
        }
    }
}

/** Both decorations at once: a link in a struck line is underlined and struck. */
private fun plus(a: TextDecoration?, b: TextDecoration): TextDecoration = if (a == null || a == b) b else TextDecoration.combine(listOf(a, b))
