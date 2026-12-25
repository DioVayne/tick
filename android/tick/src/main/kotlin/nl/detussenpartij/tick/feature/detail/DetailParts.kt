package nl.detussenpartij.tick.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.taskedit.ComposerRules
import nl.detussenpartij.tick.core.taskedit.TaskEdits
import nl.detussenpartij.tick.core.tasknotes.rememberLinkOpener
import nl.detussenpartij.tick.logic.TextCut

/** Where "How it works" under the notes goes, as in the web app. */
private const val MARKDOWN_HELP = "https://www.markdownguide.org/cheat-sheet/"

/** The bar on top: back, and for a subtask the task it belongs to. */
@Composable
internal fun DetailTop(parent: String?, onBack: () -> Unit, onParent: () -> Unit) {
    val colors = TickTheme.colors
    val back = stringResource(R.string.nat_back)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack).semantics { contentDescription = back },
            contentAlignment = Alignment.Center,
        ) {
            Icon(TickIcons.Back, contentDescription = null, tint = colors.text, modifier = Modifier.size(22.dp))
        }
        if (parent != null) {
            Text(
                parent,
                style = TickTheme.type.label,
                color = colors.link,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(TickTheme.shapes.control)
                    .clickable(role = Role.Button, onClick = onParent)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 14.dp),
            )
        }
    }
}

/**
 * The head: the tick box, the title (changed in place; saved when typing rests, on Done and when the field is left)
 * and the pin.
 *
 * While the field has the focus it is the field that counts: a title that comes in from elsewhere waits until the
 * field is left. An empty title is not saved: the old one comes back.
 */
@Composable
internal fun DetailHead(
    task: Task,
    checked: Boolean,
    readOnly: Boolean,
    onTick: () -> Unit,
    onTitle: (String) -> Unit,
    onTyping: (Boolean) -> Unit,
    onPin: () -> Unit,
    lockedBy: String? = null,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val focusManager = LocalFocusManager.current
    var typed by rememberSaveable(task.id) { mutableStateOf(task.title) }
    var dirty by rememberSaveable(task.id) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val save by rememberUpdatedState(onTitle)
    val current by rememberUpdatedState(task.title)
    fun commit(leaving: Boolean) {
        if (!dirty) return
        val clean = TaskEdits.cleanTitle(typed)
        if (clean.isNotEmpty()) save(clean) else if (!leaving) return
        dirty = false
        onTyping(false)
        if (leaving) typed = if (clean.isEmpty()) current else clean
    }
    LaunchedEffect(task.title, focused, dirty) { if (!focused && !dirty) typed = task.title }
    LaunchedEffect(typed, dirty) {
        if (!dirty) return@LaunchedEffect
        delay(800)
        commit(leaving = false)
    }
    // The panel closes while the title was still being typed: save it.
    DisposableEffect(task.id) { onDispose { commit(leaving = true) } }

    // On someone else's name in a shared list: only that person ticks it, and the box says whose it is.
    val label = if (lockedBy != null) stringResource(R.string.slist_claimed_by, lockedBy) else stringResource(
        when {
            task.done -> R.string.render_reopen_named
            checked -> R.string.render_undo_named
            else -> R.string.render_check_named
        },
        task.title,
    )
    Column(Modifier.fillMaxWidth().background(colors.bg)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
            DetailCheck(checked, label, onTick, enabled = lockedBy == null)
            val fieldName = stringResource(R.string.detail_title)
            BasicTextField(
                value = typed,
                onValueChange = {
                    typed = TextCut.to(it.replace('\n', ' '), ComposerRules.MAX_TITLE)
                    dirty = true
                    onTyping(true)
                },
                readOnly = readOnly,
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 12.dp, start = 2.dp)
                    .onFocusChanged {
                        if (focused && !it.isFocused) commit(leaving = true)
                        focused = it.isFocused
                    }
                    .semantics { contentDescription = fieldName },
                textStyle = type.heading.copy(
                    color = if (checked) colors.muted else colors.text,
                    // A little larger than a heading (1.1875rem), and with the text size setting like every text.
                    fontSize = type.heading.fontSize * (19f / 18f),
                    textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                ),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )
            // Only an open task of its own can be pinned.
            if (!readOnly && task.parentId == null) {
                val pin = stringResource(if (task.pinned) R.string.detail_unpin else R.string.detail_pin)
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onPin).semantics { contentDescription = pin },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TickIcons.Pin, contentDescription = null, tint = if (task.pinned) colors.accent else colors.muted, modifier = Modifier.size(20.dp))
                }
            }
        }
        Hairline()
    }
}

/** A tick box with room for a finger around it. */
@Composable
internal fun DetailCheck(checked: Boolean, label: String, onClick: () -> Unit, box: Dp = 22.dp, enabled: Boolean = true) {
    val colors = TickTheme.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // The shape of the colour theme: round in Retro.
        val shape = TickTheme.shapes.checkLarge
        val line = maxOf(1.8.dp, TickTheme.shapes.checkBorder)
        val edge = if (enabled) colors.muted else colors.muted.copy(alpha = 0.4f)
        Box(
            Modifier.size(box).clip(shape).background(if (checked) colors.accent else Color.Transparent).border(line, if (checked) colors.accent else edge, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(TickIcons.Check, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(box - 7.dp))
        }
    }
}

@Composable
internal fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(TickTheme.colors.line))
}

/** A card of the panel (`.rgroup`, `.detail-card`). */
@Composable
internal fun DetailCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.sheet
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp).clip(shape).background(colors.card).border(1.dp, colors.line, shape),
        content = content,
    )
}

/** "DESCRIPTION", "SUBTASKS": small capitals above a card. */
@Composable
internal fun SectionHeading(text: String) {
    Text(
        text.uppercase(),
        style = TickTheme.type.small.copy(letterSpacing = 0.9.sp),
        color = TickTheme.colors.muted,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 18.dp).semantics { heading() },
    )
}

/** "You can use Markdown. How it works", under the notes. */
@Composable
internal fun MarkdownHint() {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val open = rememberLinkOpener()
    Hairline()
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.detail_markdown_hint), style = type.small, color = colors.muted)
        Text(
            stringResource(R.string.detail_markdown_link),
            style = type.small,
            color = colors.link,
            modifier = Modifier.clip(TickTheme.shapes.small).clickable(role = Role.Button) { open(MARKDOWN_HELP) }.heightIn(min = 48.dp).padding(vertical = 15.dp),
        )
    }
}

/**
 * The subtasks of a task: each with its tick box; a tap on the title opens the subtask (to rename it, give it notes
 * or delete it). At the bottom a field that adds one; it stays ready for the next.
 */
@Composable
internal fun Subtasks(
    kids: List<Task>,
    ticked: (Task) -> Boolean,
    canAdd: Boolean,
    onTick: (Task) -> Unit,
    onOpen: (Task) -> Unit,
    onAdd: (String) -> Unit,
    lockedBy: String? = null,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    kids.forEachIndexed { i, kid ->
        if (i > 0) Hairline(Modifier.padding(start = 50.dp))
        val done = ticked(kid)
        val label = if (lockedBy != null) stringResource(R.string.slist_claimed_by, lockedBy) + ": " + kid.title
        else stringResource(if (done) R.string.render_undo_named else R.string.render_check_named, kid.title)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            DetailCheck(done, label, { onTick(kid) }, box = 20.dp, enabled = lockedBy == null)
            Text(
                kid.title,
                style = type.row,
                color = if (done) colors.muted else colors.text,
                textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                modifier = Modifier.weight(1f).clickable(role = Role.Button) { onOpen(kid) }.heightIn(min = 48.dp).padding(end = 14.dp, top = 13.dp, bottom = 13.dp),
            )
        }
    }
    if (!canAdd) return
    if (kids.isNotEmpty()) Hairline(Modifier.padding(start = 50.dp))
    var typed by rememberSaveable { mutableStateOf("") }
    val label = stringResource(R.string.detail_add_subtask)
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 14.dp), contentAlignment = Alignment.CenterStart) {
        FieldHint(stringResource(R.string.detail_add_subtask_placeholder), typed = typed.isNotEmpty(), style = type.row, modifier = Modifier.padding(vertical = 10.dp))
        BasicTextField(
            value = typed,
            onValueChange = { typed = TextCut.to(it.replace('\n', ' '), ComposerRules.MAX_TITLE) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp).semantics { contentDescription = label },
            textStyle = type.row.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (typed.isNotBlank()) {
                    onAdd(typed)
                    typed = ""
                }
            }),
            singleLine = true,
        )
    }
}

/** The bar under the panel: what happened to the last change, and Reopen, Duplicate and Delete. */
@Composable
internal fun DetailFoot(status: String?, reopen: (() -> Unit)?, duplicate: (() -> Unit)?, delete: () -> Unit) {
    val colors = TickTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.bg)) {
        Hairline()
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (status != null) Text(status, style = TickTheme.type.meta, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (reopen != null) FootButton(stringResource(R.string.render_reopen), danger = false, onClick = reopen)
            if (duplicate != null) FootButton(stringResource(R.string.detail_duplicate), danger = false, onClick = duplicate)
            FootButton(stringResource(R.string.detail_delete), danger = true, onClick = delete)
        }
    }
}

@Composable
private fun FootButton(text: String, danger: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .then(if (danger) Modifier.background(colors.danger.copy(alpha = 0.13f).compositeOver(colors.bg)) else Modifier.border(1.dp, colors.line, shape))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.label, color = if (danger) colors.danger else colors.text, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** "Move … to the trash?", as the dialog of the web app: Cancel, or Delete. */
@Composable
internal fun ConfirmDelete(task: Task, onCancel: () -> Unit, onDelete: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val title = stringResource(R.string.detail_delete_title)
    PickerFrame(title = title, onDismiss = onCancel) {
        Text(title, style = type.heading, color = colors.text, modifier = Modifier.padding(horizontal = 6.dp).semantics { heading() })
        Text(
            stringResource(if (DetailData.shared(task)) R.string.detail_confirm_delete_shared else R.string.detail_confirm_delete, task.title),
            style = type.body,
            color = colors.text,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 16.dp),
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FootButton(stringResource(R.string.dialog_cancel), danger = false, onClick = onCancel)
            FootButton(stringResource(R.string.detail_delete), danger = true, onClick = onDelete)
        }
    }
}
