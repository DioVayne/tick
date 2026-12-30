package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Is the text on the screen clearly larger than normal: the text size of the app times the font size of the phone?
 * Then what stands on one line at the normal size gets more room. [from]: how much larger, 1 is the normal size.
 */
@Composable
fun largeText(from: Float = LARGE_TEXT): Boolean = TickTheme.type.body.fontSize.value / 16f * LocalDensity.current.fontScale >= from

private const val LARGE_TEXT = 1.1f

/**
 * What stands in a field while nothing is [typed]; it goes under the field's own text, in the same box. One line, as
 * ever; with [largeText] as many as it needs, and then it keeps its room while something is typed, so the field does
 * not jump at the first letter.
 */
@Composable
fun FieldHint(hint: String, typed: Boolean, style: TextStyle, modifier: Modifier = Modifier) {
    val large = largeText()
    if (typed && !large) return
    Text(
        hint,
        style = style,
        color = if (typed) Color.Transparent else TickTheme.colors.muted,
        maxLines = if (large) Int.MAX_VALUE else 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (typed) modifier.clearAndSetSemantics { } else modifier,
    )
}

/**
 * How a field to type in looks everywhere (`input, textarea` in style.css): the surface of a card with a hairline, and
 * the accent colour around it while the cursor is in it. Goes on the box around the field, before its padding.
 */
@Composable
fun Modifier.fieldBox(): Modifier {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    var inside by remember { mutableStateOf(false) }
    return onFocusChanged { inside = it.hasFocus }
        .clip(shape)
        .background(colors.card)
        .border(if (inside) 2.dp else 1.dp, if (inside) colors.accent else colors.line, shape)
}

/**
 * One line of text to type, in a box ([fieldBox], a name, a search): [hint] stands in it while it is empty and [label] is
 * what a screen reader calls it. With large text a long hint makes the box higher ([FieldHint]). [onDone] is the
 * keyboard's own button. With [focus] the keyboard comes up at once, with [email] the one for an e-mail address. At most
 * [maxLength] characters are taken. [digits]: a whole number, with the keyboard for it.
 */
@Composable
fun TickField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String = label,
    maxLength: Int = Int.MAX_VALUE,
    focus: Boolean = false,
    action: ImeAction = ImeAction.Done,
    email: Boolean = false,
    digits: Boolean = false,
    onDone: () -> Unit = {},
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    Box(
        modifier = modifier.fillMaxWidth().fieldBox().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        FieldHint(hint, typed = value.text.isNotEmpty(), style = type.body)
        BasicTextField(
            value = value,
            onValueChange = { next -> if (next.text.length <= maxLength && !(digits && next.text.any { it !in '0'..'9' })) onValueChange(next.copy(text = next.text.replace("\n", " "))) },
            modifier = Modifier.fillMaxWidth().focusRequester(requester).semantics { contentDescription = label },
            textStyle = type.body.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = if (email) KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = action)
            else if (digits) KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = action)
            else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = action),
            keyboardActions = KeyboardActions(onDone = { onDone() }, onSearch = { onDone() }),
            singleLine = true,
        )
    }
}
