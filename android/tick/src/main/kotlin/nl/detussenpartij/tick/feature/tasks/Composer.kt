package nl.detussenpartij.tick.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.design.fieldBox
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalPlace
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.nav.screenWidth
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.taskedit.id
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.taskedit.ComposerRules
import nl.detussenpartij.tick.core.taskedit.ComposerState
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.Editing
import nl.detussenpartij.tick.core.taskedit.ListChooser
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.LocalTimelineOverlay
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.RemindSheet
import nl.detussenpartij.tick.core.taskedit.RepeatSheet
import nl.detussenpartij.tick.core.taskedit.Step
import nl.detussenpartij.tick.core.taskedit.StepAction
import nl.detussenpartij.tick.core.taskedit.StepRow
import nl.detussenpartij.tick.core.taskedit.TimelineColumn
import nl.detussenpartij.tick.core.taskedit.TimelineEntry
import nl.detussenpartij.tick.core.taskedit.TimelineLook
import nl.detussenpartij.tick.core.taskedit.TimelineScope
import nl.detussenpartij.tick.core.taskedit.Timelines
import nl.detussenpartij.tick.core.taskedit.rememberComposerState
import nl.detussenpartij.tick.core.taskedit.rememberDayPrefs
import nl.detussenpartij.tick.core.taskedit.rememberTaskEdits
import nl.detussenpartij.tick.core.taskedit.rememberTickZone
import nl.detussenpartij.tick.core.taskedit.rememberTimelineFormats
import nl.detussenpartij.tick.core.taskedit.rememberTimelineOverlayHost
import nl.detussenpartij.tick.core.taskedit.rememberTimelineText
import nl.detussenpartij.tick.core.tasklist.ListFollow
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalTopCard
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.TopCard
import nl.detussenpartij.tick.core.tasklist.rememberAddButtons

/** Which picker of the composer is open. */
private enum class Pick { REMIND, REPEAT, LIST }

/**
 * The composer: the card for a new task (public/composer.js). A title, and under it the timeline of sentences:
 * "Remind me…", "Repeat", "In Inbox", the lines of features, and behind "Description or subtasks" the notes and the
 * subtasks. While nothing is typed the lines are a row of icons.
 *
 * Over a task list it stands in the list, in the place of the bar "New task…" ([AddBar], through the [TopCard] of the
 * shell), with the tasks under it in reach; over another screen (driving mode, a day of the Calendar) it is a sheet
 * above the keyboard. The pickers lie over the whole screen either way.
 *
 * A date and time in the title ("call the dentist tomorrow 15:00", Dutch and English) is shown as the reminder with
 * Ignore; on Today a task without a time gets the next whole hour. Save makes the task and closes the card. Enter,
 * and the key of the keyboard on the screen, makes it too but leaves the empty field with the keyboard, for the next
 * one; Shift+Enter on a keyboard also opens the task. An empty title saves nothing.
 *
 * Opened with a [day] (the Calendar's "new task on this day") the reminder starts on that day, at the usual time.
 *
 * What is typed and picked survives a rotation and the system stopping the app. In the list a card with something in
 * it stays open, whatever list is shown, until Save or the cross (the shell keeps it there, ShellNav.withCard); one in
 * which nothing was typed or picked folds up when the cursor leaves it, or with back. Closing the sheet (back, a tap
 * next to it, another screen) asks nothing: what was typed is in the card when a list is shown again.
 */
@Composable
internal fun Composer(view: TaskView, day: LocalDate? = null) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val nav = LocalNavigator.current
    val closing = rememberClose()
    val place = LocalPlace.current
    // In the list, or null: a sheet.
    val top = LocalTopCard.current
    val clock = LocalClock.current
    val features = LocalFeatures.current
    val edits = rememberTaskEdits()
    val repo = LocalRepository.current
    val editScope = LocalEditScope.current
    val context = LocalContext.current.applicationContext
    val laterFollows = stringResource(R.string.nat_later_follows)
    val zone = rememberTickZone()
    val prefs = rememberDayPrefs()
    val words = rememberTimelineText()
    val formats = rememberTimelineFormats(zone)
    // Whose draft this is: whoever is logged in when the composer opens, also when it leaves the screen after a logout.
    val mark = remember { repo.sessions.peek() }
    // The reminder the Calendar's day gave an empty composer, in ms: closed with only that in it, nothing is kept.
    var given by rememberSaveable { mutableStateOf<Long?>(null) }
    val state = rememberComposerState(view, mark, given?.let(Instant::ofEpochMilli))
    // Opened from a day of the Calendar: that day at the usual reminder time, once, and only when no time was kept.
    var dayTaken by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(day) {
        if (day != null && !dayTaken) {
            // As they are stored: [prefs] and [zone] start with a guess until the phone has read them.
            val at = day.atTime(repo.dayPrefs.first().defaultTime).atZone(repo.timeZone.first()).toInstant()
            if (state.draft.empty) given = at.toEpochMilli()
            if (state.draft.remind == null) state.remind(at)
            dayTaken = true
        }
    }
    // The lists it knows by name are followed by their id: one that was deleted elsewhere is Inbox from then on.
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val ids = state.listIds
    val names = setOfNotNull(state.rules.defaultList, state.draft.list)
    LaunchedEffect(lists, names) {
        state.listIds += (names - state.listIds.keys).mapNotNull { name -> lists.firstOrNull { it.name == name }?.id?.let { name to it } }
        // The list that was picked is gone: said, because the task goes somewhere else now, and this can be days later.
        val picked = state.draft.list ?: return@LaunchedEffect
        if (ListFollow.now(lists, picked, state.listIds[picked]) == null) {
            state.pickList(Task.INBOX)
            Tell.show(context, context.getString(R.string.nat_draft_list_gone, picked))
        }
    }
    val nowCalled = remember(lists, ids) { { name: String -> ListFollow.now(lists, name, ids[name]) ?: Task.INBOX } }
    SideEffect { state.nowCalled = nowCalled }
    val draft = state.draft
    // The title with its cursor. A title that was kept is there with the cursor behind it: with only the text the
    // field starts in front of it, and going on typing put the rest of the title before the beginning.
    var title by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(draft.title, TextRange(draft.title.length))) }
    if (title.text != draft.title) title = TextFieldValue(draft.title, TextRange(draft.title.length))
    var pick by rememberSaveable { mutableStateOf<Pick?>(null) }
    // The row of icons under the empty field; not after Enter, when it is only the field for the next one.
    var peek by rememberSaveable { mutableStateOf(true) }
    // A tap on the icon of a feature's line: the sentences are shown, also without a title.
    var unfolded by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Where the lines of features draw their choosers: over the composer, like the pickers below.
    val overlays = rememberTimelineOverlayHost()
    // Is the cursor in the card? It is when the card opens, and again after a picker closed, the phone was turned or a
    // screen in front of it went; not any more after a tap in the list next to it.
    var typing by rememberSaveable { mutableStateOf(true) }
    val first = remember { booleanArrayOf(true) }
    remember(view.arg) {
        if (top != null) {
            if (top.quiet || state.emptied) typing = false else if (first[0] && top.held) typing = true
            first[0] = false
        }
    }
    SideEffect { top?.quiet = false }
    val asked = top?.asked ?: 0
    var lastAsked by remember { mutableIntStateOf(asked) }

    fun now() = Instant.ofEpochMilli(clock())
    /** What is in it is kept as it is at this moment: the shell leaves a card with something in it where it is. */
    fun close(): Boolean {
        if (!state.untouched) ComposerDrafts.keep(mark, state)
        return closing()
    }
    /** [stay]: the field stays, empty, for the next task (Enter). */
    fun save(open: Boolean = false, stay: Boolean = false) {
        val saving = repo.drafts.saving()
        val hooks = features?.enabled().orEmpty().filterIsInstance<AfterCreate>()
        val task = state.save(now(), zone, prefs)?.let { t -> t.copy(later = t.later.filterKeys { field -> hooks.any { it.draftField == field } }) }
        if (task == null) {
            saving.over()
            focus.requestFocus()
            return
        }
        // From here it is a task and no draft any more, whatever happens to the app.
        ComposerDrafts.keep(mark, state)
        unfolded = false
        peek = false
        edits.add(task, saving) { id ->
            // What is not a field of the task (triggers, attachments): once the server has the task (AfterCreate).
            if (task.later.isNotEmpty()) editScope.launch { AfterCreates.run(context, repo, id, hooks) { Tell.show(context, laterFollows, ok = true) } }
            // Closed meanwhile: whoever left does not get the task after all.
            if (open && close()) nav.open(Dest.TASK, id)
        }
        if (!open && !stay) close()
    }

    val lines: List<TimelineLine> = if (features == null) emptyList() else {
        val enabled by features.enabledFlow.collectAsState()
        // A line that does not belong to a new task in this list is not there (sharing, in a list that is shared already).
        remember(enabled) { enabled.flatMap { it.timelineLines() } }.filter { it.shows?.invoke(null, state.list) ?: true }
    }
    val guess = state.rules.guess(draft, now(), zone, prefs)
    val placeholder = addPlaceholder(view, state.list)
    val fieldName = stringResource(R.string.ui_new_task)
    val addButtons = rememberAddButtons()
    // Without a feature that adds an attachment, the button does not promise one.
    val moreLabel = stringResource(if (lines.any { it.order >= TimelineOrder.NOTES }) R.string.add_more else R.string.nat_add_more)

    val card: @Composable () -> Unit = {
        // The keyboard is there when the card opens, again after a picker closed, and when "+" is tapped once more.
        LaunchedEffect(pick, overlays.open, asked) {
            if (asked != lastAsked) {
                lastAsked = asked
                typing = true
            }
            if (pick == null && !overlays.open && typing) {
                focus.requestFocus()
                keyboard?.show()
            }
        }
        val open = draft.open || unfolded
        val buttons: @Composable () -> Unit = {
            // Another way to say what there is to do: the microphone.
            for (button in addButtons) CloseBy { button(state.list) }
            // In the list there is nothing to save or throw away yet: a tap next to the card or back folds it up.
            if (top == null || open) {
                CloseBy {
                    IconButton(TickIcons.Close, stringResource(R.string.dialog_cancel)) {
                        state.reset()
                        close()
                    }
                }
                SaveButton(enabled = draft.title.isNotBlank()) { save() }
            }
        }
        // Very large text on a narrow screen: the buttons go under what is typed, or neither has room.
        val textSize = type.body.fontSize.value / 16f * LocalDensity.current.fontScale
        val tight = open && screenWidth().value / textSize < TIGHT_DP
        Row(verticalAlignment = Alignment.CenterVertically) {
            // As wide as the dots of the timeline under it; in the list as large as the plus of the bar.
            Box(Modifier.size(28.dp).padding(if (top == null) 0.dp else 2.dp).clip(CircleShape).background(colors.accent), contentAlignment = Alignment.Center) {
                Icon(TickIcons.Plus, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(if (top == null) 16.dp else 14.dp))
            }
            Box(Modifier.weight(1f).padding(start = 10.dp, end = 2.dp), contentAlignment = Alignment.CenterStart) {
                FieldHint(placeholder, typed = draft.title.isNotEmpty(), style = type.body)
                BasicTextField(
                    value = title,
                    onValueChange = { next ->
                        state.type(next.text)
                        val kept = state.draft.title // without a line break, and no longer than a title may be
                        title = if (kept == next.text) next else TextFieldValue(kept, TextRange(minOf(next.selection.end, kept.length)))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onPreviewKeyEvent { e ->
                            // A keyboard with real keys: Enter saves and stays for the next one, with Shift it opens the task.
                            if (e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                            if (e.type == KeyEventType.KeyUp) save(open = e.isShiftPressed, stay = true)
                            true
                        }
                        .semantics { contentDescription = fieldName },
                    textStyle = type.body.copy(color = colors.text),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save(stay = true) }),
                    maxLines = 4,
                    // The whole height of the row can be tapped, with the words in the middle of it.
                    decorationBox = { inner -> Box(Modifier.heightIn(min = 48.dp).padding(vertical = 6.dp), contentAlignment = Alignment.CenterStart) { inner() } },
                )
            }
            if (!tight) buttons()
        }
        if (tight) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { buttons() }

        if (!open) {
            // Nothing typed yet: the lines as a row of icons (`.add-peek`).
            // In the list the dots stand a little further in than the plus, as in the web app, here and in the timeline.
            if (peek) Row(Modifier.fillMaxWidth().then(if (top == null) Modifier.padding(top = 6.dp) else Modifier.offset(x = (-2).dp).padding(bottom = 4.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(TickIcons.Bell, words.remind, ring = true) { pick = Pick.REMIND }
                IconButton(TickIcons.Repeat, words.repeat, ring = true) { pick = Pick.REPEAT }
                for (line in lines.filter { it.icon != null && it.order < TimelineOrder.LIST }.sortedBy { it.order }) PeekOf(line) { unfolded = true }
                IconButton(EditIcons.Folder, words.list, ring = true) { pick = Pick.LIST }
                for (line in lines.filter { it.icon != null && it.order in TimelineOrder.LIST until TimelineOrder.NOTES }.sortedBy { it.order }) PeekOf(line) { unfolded = true }
                IconButton(TickIcons.Plus, moreLabel, ring = true) { state.showMore() }
            }
        } else {
            val steps = Timelines.composer(draft.copy(list = draft.list?.let(state.nowCalled)), guess, state.defaultList, now(), words, formats)
            val entries = Timelines.merge(steps, lines.filter { draft.more || it.order < TimelineOrder.NOTES })
            val scope = remember(draft.fields, state.list) { TimelineScope(task = null, fields = draft.fields, put = state::put, list = state.list) }
            CompositionLocalProvider(LocalTimelineScope provides scope) {
                val inset = if (top == null) 0.dp else 8.dp
                TimelineColumn(TimelineLook.Rail, entries.size, Modifier.padding(start = inset, top = 8.dp), id = { entries[it].id }) { i ->
                    when (val entry = entries[i]) {
                        is TimelineEntry.Added -> entry.line.content(null)
                        is TimelineEntry.Built -> ComposerStep(entry.step, state, guess = guess, onPick = { pick = it })
                    }
                }
                // Not a line yet: a plus that brings the lines for the notes and the subtasks (`.add-more`).
                if (!draft.more) MoreRow(moreLabel, Modifier.padding(start = inset)) { state.showMore() }
            }
        }
    }

    // It came back empty: saved or thrown away on another screen meanwhile.
    if (top != null) LaunchedEffect(Unit) { if (!typing && !state.draft.open && !unfolded) close() }

    CompositionLocalProvider(LocalTimelineOverlay provides overlays) {
        fun busy() = pick != null || overlays.open
        Box(Modifier.fillMaxSize()) {
            if (top == null) {
                PickerFrame(title = fieldName, onDismiss = { close() }, modifier = Modifier.covered(busy()), hideKeyboard = false) { card() }
            } else {
                top.Hold(covered = busy()) {
                    // Drawn by the list: what the lines of features read from the place they stand in is given along.
                    CompositionLocalProvider(LocalTimelineOverlay provides overlays, LocalPlace provides place) {
                        TopCardLook(top, open = draft.open || unfolded, onCursor = { inside ->
                            typing = inside || busy()
                            if (!typing && !state.draft.open && !unfolded) close()
                        }) { card() }
                    }
                }
            }
            when (pick) {
                Pick.REMIND -> RemindSheet(draft.remind, onPick = { state.remind(it); pick = null }, onDismiss = { pick = null })
                Pick.REPEAT -> RepeatSheet(draft.repeat, start = draft.remind, onPick = { state.repeat(it); pick = null }, onDismiss = { pick = null })
                Pick.LIST -> ListChooser(state.list, onPick = {
                    // This list, also when it has the name another one had.
                    state.listIds -= it
                    state.pickList(it)
                    pick = null
                }, onDismiss = { pick = null })
                null -> Unit
            }
            overlays.Draw()
        }
    }
}

/** A built-in line of the composer: what a tap on it and on its buttons does, and the box under it. */
@Composable
private fun ComposerStep(step: Step, state: ComposerState, guess: nl.detussenpartij.tick.core.taskedit.Guess?, onPick: (Pick) -> Unit) {
    val draft = state.draft
    StepRow(
        step,
        onClick = {
            when (step.kind) {
                Step.WHEN -> onPick(Pick.REMIND)
                Step.REPEAT -> onPick(Pick.REPEAT)
                Step.LIST -> onPick(Pick.LIST)
                Step.NOTES -> state.toggle(Editing.NOTES)
                Step.SUBTASKS -> state.toggle(Editing.SUBTASKS)
            }
        },
        onAction = { action ->
            when {
                action == StepAction.IGNORE -> guess?.let(state::ignore)
                step.kind == Step.WHEN -> state.remind(null)
                step.kind == Step.REPEAT -> state.repeat(null)
                step.kind == Step.LIST -> state.pickList(null)
                step.kind == Step.NOTES -> state.clearNotes()
                step.kind == Step.SUBTASKS -> state.clearSubtasks()
            }
        },
        body = when {
            step.kind == Step.NOTES && draft.editing == Editing.NOTES -> ({ Column { NotesBox(state) } })
            step.kind == Step.SUBTASKS && draft.editing == Editing.SUBTASKS -> ({ SubtasksBox(state) })
            else -> null
        },
    )
}

/**
 * A round button of 48 dp that takes only the room of what is seen of it: the microphone and the cross stand close
 * together, so what is typed has the width it has in the web app, and a finger still has its room.
 */
@Composable
private fun CloseBy(button: @Composable () -> Unit) {
    Box(Modifier.layout { measurable, constraints ->
        val it = measurable.measure(constraints)
        val over = 6.dp.roundToPx()
        layout(it.width - 2 * over, it.height) { it.place(-over, 0) }
    }) { button() }
}

/** Narrower than this, counted in the size of the text, the row of a new task has no room for its buttons. */
private const val TIGHT_DP = 200f

/** Save: a pill as the web app has it (`#add-send`), with room for a finger around it. */
@Composable
private fun SaveButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val pill = TickTheme.shapes.pill
    Box(
        Modifier.heightIn(min = 48.dp).clip(pill).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 36.dp).clip(pill).background(if (enabled) colors.accent else colors.fill).padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.ui_add), style = TickTheme.type.label, color = if (enabled) colors.accentText else colors.muted, maxLines = 1, softWrap = false)
        }
    }
}

/** The icon of a feature's line in the row of icons. */
@Composable
private fun PeekOf(line: TimelineLine, onClick: () -> Unit) {
    val icon = line.icon ?: return
    IconButton(icon, line.label?.invoke() ?: line.id, ring = true, onClick = onClick)
}

/**
 * A quiet icon with room for a finger. With [ring] it is a dot of the timeline that has no sentence yet
 * (`.add-peek-btn`).
 */
@Composable
private fun IconButton(icon: ImageVector, label: String, ring: Boolean = false, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (ring) {
            Box(Modifier.size(34.dp).border(1.5.dp, colors.muted.copy(alpha = 0.75f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = colors.muted, modifier = Modifier.size(17.dp))
            }
        } else {
            Icon(icon, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
        }
    }
}

/** "Description or subtasks": a plus under the timeline, not joined to it, and lower than a line of it (`.add-more-btn`). */
@Composable
private fun MoreRow(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            Icon(TickIcons.Plus, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
        }
        Text(label, style = TickTheme.type.label, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
    }
}

/** The field for the notes of a new task (`descriptionBox`): plain text; the task shows it as Markdown later. */
@Composable
private fun NotesBox(state: ComposerState) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val label = stringResource(R.string.add_description)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(Modifier.fillMaxWidth().fieldBox().padding(10.dp)) {
        if (state.draft.description.isEmpty()) Text(stringResource(R.string.add_description_placeholder), style = type.row, color = colors.muted)
        BasicTextField(
            value = state.draft.description,
            onValueChange = { state.describe(it) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 66.dp).focusRequester(focus).semantics { contentDescription = label },
            textStyle = type.row.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
    }
    if (state.notesCut) {
        Text(
            stringResource(R.string.nat_text_cut, ComposerRules.MAX_NOTES.toString()),
            style = type.meta,
            color = colors.danger,
            modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** The subtasks of a new task (`subtasksBox`): the ones there are, each with a cross, and a field that adds one. */
@Composable
private fun SubtasksBox(state: ComposerState) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val label = stringResource(R.string.add_subtasks)
    val typed = state.draft.subtask
    // With its cursor behind what was kept, as the title.
    var field by remember { mutableStateOf(TextFieldValue(typed, TextRange(typed.length))) }
    if (field.text != typed) field = TextFieldValue(typed, TextRange(typed.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (!state.quietBox) focus.requestFocus() }
    Column(Modifier.fillMaxWidth()) {
        state.draft.subtasks.forEachIndexed { i, title ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(16.dp).border(TickTheme.shapes.checkBorder, colors.muted, TickTheme.shapes.check))
                Text(title, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                val remove = stringResource(R.string.add_remove_subtask, title)
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { state.removeSubtask(i) }.semantics { contentDescription = remove },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
                }
            }
        }
        Box(Modifier.fillMaxWidth().fieldBox().padding(10.dp)) {
            FieldHint(stringResource(R.string.add_subtask_placeholder), typed = typed.isNotEmpty(), style = type.row)
            BasicTextField(
                value = field,
                onValueChange = { next ->
                    state.typeSubtask(next.text)
                    val kept = state.draft.subtask
                    field = if (kept == next.text) next else TextFieldValue(kept, TextRange(minOf(next.selection.end, kept.length)))
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                textStyle = type.row.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                // Enter adds the subtask and leaves the field ready for the next one; it does not save the task.
                keyboardActions = KeyboardActions(onNext = { state.addSubtask() }),
                singleLine = true,
            )
        }
    }
}
