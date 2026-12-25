package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.background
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One line of text to type, in a filled box (a name, a search): [hint] stands in it while it is empty and [label] is
 * what a screen reader calls it. [onDone] is the keyboard's own button. With [focus] the keyboard comes up at once.
 * At most [maxLength] characters are taken.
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
    onDone: () -> Unit = {},
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    Box(
        modifier = modifier.fillMaxWidth().clip(TickTheme.shapes.control).background(colors.fill).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.text.isEmpty()) Text(hint, style = type.body, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(
            value = value,
            onValueChange = { next -> if (next.text.length <= maxLength) onValueChange(next.copy(text = next.text.replace("\n", " "))) },
            modifier = Modifier.fillMaxWidth().focusRequester(requester).semantics { contentDescription = label },
            textStyle = type.body.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = action),
            keyboardActions = KeyboardActions(onDone = { onDone() }, onSearch = { onDone() }),
            singleLine = true,
        )
    }
}
