package nl.detussenpartij.tick.core.tasknotes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.logic.TextCut

/** The read view is never lower than this (`.desc .md { min-height: 96px }`), so there is something to tap. */
private val MIN_READ = 96.dp

/** The field is never lower than this (`textarea.editor { min-height: 120px }`). */
private val MIN_EDIT = 120.dp

/**
 * The notes of a task: the read view ([NotesView]), and on a tap the raw text in a field that grows with what is
 * typed, as `createEditor` in public/editor.js. A link and a checklist box work in the read view; a tap anywhere else
 * opens the field, with the cursor at the end.
 *
 * Writing ends with the Done button under the field, with back, and when the field loses the focus; [onCommit] then
 * gets the text. (The web app has no button: there a click elsewhere ends it. On a phone there is not always an
 * "elsewhere" in reach, so the button is there.)
 *
 * The component draws no frame or background of its own: the screen it stands in gives it its place.
 *
 * @param onChange on every change while writing (to save a draft soon).
 * @param onCommit the text to save: after writing when something was typed, and after a box was ticked.
 * @param readOnly only the read view, and boxes that cannot be ticked (a completed task, or one in the trash).
 * @param placeholder what stands there while there are no notes; by default "Add description…".
 */
@Composable
fun Notes(
    state: NotesState,
    onChange: (String) -> Unit,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    placeholder: String = stringResource(LocalNotesTexts.current.placeholder),
    onLink: (href: String) -> Unit = rememberLinkOpener(),
) {
    val texts = LocalNotesTexts.current
    val colors = TickTheme.colors
    val style = notesStyle()
    if (!state.editing || readOnly) {
        val edit = stringResource(texts.edit)
        Box(
            modifier
                .fillMaxWidth()
                .heightIn(min = if (readOnly) 0.dp else MIN_READ)
                .then(if (readOnly) Modifier else Modifier.clip(TickTheme.shapes.small).clickable(role = Role.Button, onClickLabel = edit) { state.edit() })
                .padding(vertical = 6.dp),
        ) {
            if (state.text.isBlank()) {
                if (!readOnly) Text(placeholder, style = style.copy(color = colors.muted))
            } else {
                NotesLines(state.text, Modifier, onToggle = if (readOnly) null else { line -> onCommit(state.toggle(line)) }, onLink = onLink)
            }
        }
        return
    }
    val finish = { state.finish()?.let(onCommit); Unit }
    BackHandler { finish() }
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(state.draft, TextRange(state.draft.length))) }
    if (field.text != state.draft) field = field.copy(text = state.draft)
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(texts.label)
    Column(modifier.fillMaxWidth()) {
        BasicTextField(
            value = field,
            onValueChange = { next ->
                val text = TextCut.to(next.text, NotesState.MAX)
                field = if (text.length == next.text.length) next else next.copy(text = text, selection = TextRange(minOf(next.selection.end, text.length)))
                state.change(text)?.let(onChange)
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MIN_EDIT)
                .focusRequester(focus)
                .onFocusChanged {
                    // Leaving the field ends writing, as a blur does in the web app.
                    if (it.isFocused) focused = true else if (focused) finish()
                }
                .semantics { contentDescription = label }
                .padding(vertical = 6.dp),
            textStyle = style,
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                Box {
                    if (field.text.isEmpty()) Text(placeholder, style = style.copy(color = colors.muted))
                    inner()
                }
            },
        )
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            DoneButton(stringResource(texts.done)) { finish() }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** The button that ends writing: the accent pill of the pickers. */
@Composable
private fun DoneButton(text: String, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .padding(vertical = 5.dp)
            .clip(TickTheme.shapes.pill)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.label, color = colors.link, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}
