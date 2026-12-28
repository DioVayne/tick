package nl.detussenpartij.tick.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.CardHeading
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.design.panelOnPhoto
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.ai.SubtasksButton
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalPlace
import nl.detussenpartij.tick.core.nav.LocalSideColumn
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.nav.TaskArg
import nl.detussenpartij.tick.core.pickers.overWindow
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.ChainWord
import nl.detussenpartij.tick.core.taskedit.ChainsTimeline
import nl.detussenpartij.tick.core.taskedit.ListChooser
import nl.detussenpartij.tick.core.taskedit.LocalChainWord
import nl.detussenpartij.tick.core.taskedit.id
import nl.detussenpartij.tick.core.taskedit.LocalTimelineOverlay
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.PanelCard
import nl.detussenpartij.tick.core.taskedit.RemindSheet
import nl.detussenpartij.tick.core.taskedit.RepeatSheet
import nl.detussenpartij.tick.core.taskedit.Step
import nl.detussenpartij.tick.core.taskedit.StepAction
import nl.detussenpartij.tick.core.taskedit.StepRow
import nl.detussenpartij.tick.core.taskedit.TimelineColumn
import nl.detussenpartij.tick.core.taskedit.TimelineEntry
import nl.detussenpartij.tick.core.taskedit.TimelineLook
import nl.detussenpartij.tick.core.taskedit.TimelinePlace
import nl.detussenpartij.tick.core.taskedit.LocalTimelinePlace
import nl.detussenpartij.tick.core.taskedit.TimelineScope
import nl.detussenpartij.tick.core.taskedit.Timelines
import nl.detussenpartij.tick.core.taskedit.rememberTaskEdits
import nl.detussenpartij.tick.core.taskedit.rememberTimelineFormats
import nl.detussenpartij.tick.core.taskedit.rememberTimelineOverlayHost
import nl.detussenpartij.tick.core.taskedit.rememberTimelineText
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasknotes.Notes
import nl.detussenpartij.tick.core.tasknotes.rememberNotesState
import nl.detussenpartij.tick.logic.TaskDuration
import java.time.Instant

/** How long typing rests before a title or notes are saved (`SAVE_MS` in detail.js). */
private const val SAVE_MS = 800L

/** Which picker of the panel is open, or the question before a task goes that others have too. */
private enum class Pick { REMIND, REPEAT, LIST, DELETE_SHARED }

/**
 * The detail panel of one task, as the task screen of the web app on a phone (public/detail.js): back, the tick box
 * with the title, a card with the timeline of sentences (remind, add to calendar, repeat, the lines of features,
 * the list), the notes, the subtasks, and under it all Duplicate and Delete.
 *
 * It covers the whole window (`body.task-open #detail`), also of a phone on its side and a small tablet; from 1024 dp
 * on it stands in the third column, beside the list ([LocalSideColumn]). Every change is
 * saved at once through the repository (also offline). A task that changes elsewhere changes here; one that is
 * deleted closes the panel.
 */
@Composable
internal fun DetailScreen(arg: TaskArg?) {
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current
    val colors = TickTheme.colors
    // Only this panel, and only once: after Delete the task also disappears from the data, which closes it again.
    val closing = rememberClose()
    val close = { closing(); Unit }
    if (arg == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val loaded by remember(repo, arg.id, work) { DetailData.of(repo, arg.id).flowOn(work) }.collectAsStateWithLifecycle(Loaded.Loading)
    val column = LocalSideColumn.current
    val title = stringResource(R.string.ui_task)
    Box(
        Modifier
            .fillMaxSize()
            // The column has its own background, up to the edges of the window.
            .then(if (column == null) Modifier.background(panelOnPhoto(colors.side)) else Modifier)
            // A tap on the panel is not a tap on what lies under it.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title },
    ) {
        when (val l = loaded) {
            Loaded.Loading -> Unit
            Loaded.Gone -> LaunchedEffect(Unit) { close() }
            is Loaded.Here -> DetailContent(l.model, arg.pickWhen, close)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(model: DetailModel, pickWhen: Boolean, close: () -> Unit) {
    val actions = LocalTaskActions.current
    val ticks by actions.ticks.collectAsState()
    val task = ticks[model.task.id].let { tick -> remember(model.task, tick) { DetailData.shown(model.task, tick) } }
    val colors = TickTheme.colors
    val nav = LocalNavigator.current
    val place = LocalPlace.current
    val repo = LocalRepository.current
    val features = LocalFeatures.current
    val context = LocalContext.current
    val clock = LocalClock.current
    val edits = rememberTaskEdits()
    val words = rememberTimelineText()
    val formats = rememberTimelineFormats()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())

    // Just ticked (a repeating task is open again at once, with Undo): shown as completed, as in the lists.
    val justTicked = ticks[task.id]?.restoring == false
    val readOnly = task.done || justTicked
    // On someone else's name in a shared list (the task or the task it belongs to): only that person ticks it.
    val account by repo.account.collectAsStateWithLifecycle()
    val lockedBy = remember(task.raw, model.parent?.raw, account) { ShareRules.lockedBy(task, model.parent, (account as? AccountState.LoggedIn)?.userId) }
    var pick by rememberSaveable { mutableStateOf(if (pickWhen && !task.done) Pick.REMIND else null) }
    var changed by rememberSaveable { mutableStateOf(false) }
    var titleTyping by remember { mutableStateOf(false) }
    var notesTyping by remember { mutableStateOf(false) }
    var tickedHere by rememberSaveable { mutableStateOf(listOf<String>()) }
    // The saves of this panel that are on their way: Delete waits for them.
    val saves = remember { ArrayList<Job>() }
    fun saved(job: Job?) {
        if (job == null) return
        changed = true
        saves.removeAll { it.isCompleted }
        saves += job
    }
    val unsaved = remember(task.id) { Unsaved() }

    // To the trash, exactly as a swipe does it: the task goes at once and the bar with Undo stands on the screen under it.
    val listActions = LocalListActions.current
    fun delete() {
        unsaved.save()
        if (listActions != null) listActions.delete(task, after = saves.toList()) else edits.delete(task)
        close()
    }

    val enabled = features?.enabledFlow?.collectAsState()?.value.orEmpty()
    // The button "Split with AI" in the heading of the subtasks.
    val splitter = remember(enabled) { enabled.firstNotNullOfOrNull { it as? SubtasksButton } }
    // A line that does not belong to this task is not there, with its card (sharing on a subtask, …).
    val lines: List<TimelineLine> = remember(enabled) { enabled.flatMap { it.timelineLines() }.sortedBy { it.order } }
        .filter { it.shows?.invoke(task, task.list) ?: true }
    val now = Instant.ofEpochMilli(clock())
    val scope = remember(task, readOnly) { TimelineScope(task = task, readOnly = readOnly, put = { field, value -> saved(edits.field(task, field, value)) }, putAll = { saved(edits.fields(task, it)) }) }
    // Where the lines of features draw their choosers: over the panel, like the pickers below.
    val overlays = rememberTimelineOverlayHost()
    val column = LocalSideColumn.current
    column?.Covers(pick != null || overlays.open)

    CompositionLocalProvider(LocalTimelineOverlay provides overlays) {
    // "Combining conditions": the feature that knows the choice ties the conditions of the task together.
    val chain = remember(enabled) { enabled.firstNotNullOfOrNull { it as? ChainsTimeline } }?.chain(task, readOnly)
    val steps = Timelines.detail(task, now, words, formats, closed = readOnly).let { chain?.steps(it) ?: it }
    Box(Modifier.fillMaxSize()) {
        // Beside a camera or a system bar: what there is to read and tap, not the surfaces it stands on. The third column only has its own side.
        val sides = WindowInsets.safeDrawing.only(if (column == null) WindowInsetsSides.Horizontal else WindowInsetsSides.End)
        Column(Modifier.fillMaxSize().covered(pick != null || overlays.open).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
            // Back leads to the screen under the panel; for a subtask opened in its task that is the task itself.
            val under = place?.under
            val toParent = under?.id == Dest.TASK && task.parentId != null && TaskArg.parse(under.arg)?.id == task.parentId
            val parent = task.parentId?.let { model.parent?.title ?: stringResource(R.string.detail_parent_task) }
            Box(Modifier.windowInsetsPadding(sides)) { DetailTop(
                back = if (toParent) parent else under?.title,
                sentence = !toParent && under?.sentence == true,
                parent = parent.takeIf { !toParent || column != null },
                onBack = close,
                onParent = {
                    close()
                    if (!toParent) task.parentId?.let { nav.open(Dest.TASK, it) }
                },
                beside = column != null,
            ) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                DetailHead(
                    task = task,
                    checked = readOnly,
                    readOnly = readOnly,
                    onTick = {
                        when {
                            justTicked -> actions.undo(task.id)
                            task.done -> actions.reopen(task.id)
                            else -> actions.tick(task, model.kids.filter { !it.done })
                        }
                    },
                    onTitle = { saved(edits.title(task, it)) },
                    onTyping = { titleTyping = it },
                    onPin = { saved(edits.pin(task)) },
                    lockedBy = lockedBy,
                    unsaved = unsaved,
                    sides = sides,
                )
                Column(Modifier.windowInsetsPadding(sides)) { CompositionLocalProvider(LocalTimelineScope provides scope) {
                    val merged = Timelines.merge(steps, lines.filter { !it.ownCard && it.order < TimelineOrder.NOTES })
                    val chained = chain?.arrange(merged)
                    val entries = chained?.first ?: merged
                    val word = if (chain != null && chained != null) ChainWord(chain.word, chain.says, chain.all, chained.second, chain.onClick) else null
                    CompositionLocalProvider(LocalChainWord provides word) {
                    PanelCard {
                        TimelineColumn(TimelineLook.Card, entries.size, id = { entries[it].id }) { i ->
                            when (val entry = entries[i]) {
                                is TimelineEntry.Added -> entry.line.content(task.id)
                                is TimelineEntry.Built -> StepRow(
                                    entry.step,
                                    onClick = {
                                        when (entry.step.kind) {
                                            Step.WHEN -> pick = Pick.REMIND
                                            Step.CALENDAR -> DetailCalendar.add(context, task, lasts = enabled.any { it.id == TaskDuration.FEATURE })
                                            Step.REPEAT -> pick = Pick.REPEAT
                                            Step.LIST -> pick = Pick.LIST
                                        }
                                    },
                                    onAction = { action ->
                                        when {
                                            action == StepAction.SNOOZE -> saved(edits.snoozeHour(task))
                                            entry.step.kind == Step.WHEN -> saved(edits.remind(task, null))
                                            entry.step.kind == Step.REPEAT -> saved(edits.repeat(task, null))
                                        }
                                    },
                                )
                            }
                        }
                    }
                    }
                    // Lines with a card of their own ("Together with", "How long"), then the notes and the subtasks, then what
                    // belongs behind them (attachments).
                    for (line in lines.filter { it.ownCard && it.order < TimelineOrder.NOTES }) if (line.section) line.content(task.id) else OwnCard(line, task.id)

                    // A completed task without notes has nothing to show here.
                    if (!readOnly || task.description.isNotBlank()) {
                        CardHeading(stringResource(R.string.detail_description))
                        PanelCard {
                            val notes = rememberNotesState(task.description, key = task.id)
                            val current by rememberUpdatedState(task)
                            // Only what was typed, never the text the field was opened with: that may be behind by now.
                            fun flush() {
                                notes.submit()?.let { saved(edits.description(current, it, always = true)) }
                                notesTyping = false
                            }
                            // Typing rests: save what there is, so little is lost when the app is stopped.
                            LaunchedEffect(notes.draft, notes.typed) {
                                if (!notes.typed) {
                                    notesTyping = false
                                    return@LaunchedEffect
                                }
                                delay(SAVE_MS)
                                flush()
                            }
                            // The panel closes while the notes were still being typed: save them.
                            DisposableEffect(task.id) { onDispose { flush() } }
                            SideEffect { unsaved.notes = { flush() } }
                            Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Notes(
                                    state = notes,
                                    onChange = { notesTyping = true },
                                    onCommit = {
                                        notesTyping = false
                                        saved(edits.description(task, it, always = true))
                                    },
                                    readOnly = readOnly,
                                )
                            }
                            if (!readOnly) MarkdownHint()
                        }
                    }

                    // A subtask has no subtasks of its own.
                    val kids = DetailData.shownKids(model, tickedHere.toSet())
                    if (task.parentId == null && (!readOnly || kids.isNotEmpty())) {
                        CardHeading(stringResource(R.string.detail_subtasks), end = (if (readOnly) null else splitter)?.let { { it.SubtasksButton(task) } })
                        PanelCard {
                            Subtasks(
                                kids = kids,
                                ticked = { kid -> kid.done || ticks[kid.id]?.restoring == false },
                                canAdd = !readOnly,
                                onTick = { kid ->
                                    when {
                                        ticks[kid.id]?.restoring == false -> actions.undo(kid.id)
                                        kid.done -> actions.reopen(kid.id)
                                        else -> {
                                            tickedHere = tickedHere + kid.id
                                            actions.tick(kid)
                                        }
                                    }
                                },
                                onOpen = { kid -> nav.open(Dest.TASK, kid.id) },
                                onAdd = { saved(edits.addSubtask(task, it)) },
                                lockedBy = lockedBy,
                            )
                        }
                    }
                    // A line that is a section draws its own heading and cards (attachments).
                    for (line in lines.filter { it.order >= TimelineOrder.NOTES }) if (line.section) line.content(task.id) else OwnCard(line, task.id)
                } }
                Spacer(Modifier.height(16.dp))
            }
                // A subtask that was deleted leaves you here, in its task: this panel lies over the bar of the list.
                val notices = listActions?.notices?.collectAsState()?.value.orEmpty()
                // Beside the list that bar is there to be seen.
                if (column == null) UndoTray(
                    items = emptyList(), onUndo = {}, notices = notices, onNoticeUndo = { listActions?.undo(it) },
                    modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(sides),
                )
            }
            // With the keyboard up the room is for what is being typed.
            if (!WindowInsets.isImeVisible) {
                DetailFoot(
                    status = DetailData.status(titleTyping || notesTyping, changed, sync)?.let { stringResource(it) },
                    reopen = if (task.done) ({ actions.reopen(task.id); Unit }) else null,
                    duplicate = if (task.parentId == null) ({
                        val text = context.getString(R.string.detail_duplicated)
                        edits.duplicate(task, model.kids) { id ->
                            // Red, as the web app has it.
                            Tell.show(context.applicationContext, text)
                            // The copy opens in the place of the task it was made of; not when that was closed meanwhile.
                            if (place != null) nav.replace(place.id, place.arg, id)
                        }
                        Unit
                    }) else null,
                    // As a swipe: only a task that would go away for others too asks first.
                    delete = { if (ListActions.sharedWithOthers(task, model.parent)) pick = Pick.DELETE_SHARED else delete() },
                    sides = sides,
                )
            }
        }
        // Over the whole window, not only over the panel, as in the web app: a week or a map has no room in it.
        Box(Modifier.fillMaxSize().overWindow()) {
            when (pick) {
                Pick.REMIND -> RemindSheet(
                    task.remindAt,
                    onPick = {
                        saved(edits.remind(task, it))
                        pick = null
                    },
                    onDismiss = { pick = null },
                    repeats = task.repeat != null,
                )
                Pick.REPEAT -> RepeatSheet(
                    task.repeat?.rule,
                    start = task.remindAt ?: IsoTime.parse(task.repeat?.start),
                    onPick = {
                        saved(edits.repeat(task, it))
                        pick = null
                    },
                    onDismiss = { pick = null },
                )
                Pick.LIST -> ListChooser(
                    task.list,
                    onPick = {
                        saved(edits.list(task, it))
                        pick = null
                    },
                    onDismiss = { pick = null },
                )
                Pick.DELETE_SHARED -> TickDialogInScreen(
                    onDismiss = { pick = null },
                    title = stringResource(R.string.detail_delete_title),
                    text = stringResource(R.string.detail_confirm_delete_shared, task.title),
                ) {
                    DialogButton(stringResource(R.string.detail_delete), kind = ButtonKind.Danger) {
                        pick = null
                        delete()
                    }
                    DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost) { pick = null }
                }
                null -> Unit
            }
            overlays.Draw()
        }
    }
    }
}

/** A line of a feature in a card of its own. */
@Composable
private fun OwnCard(line: TimelineLine, taskId: String) {
    PanelCard {
        CompositionLocalProvider(LocalTimelinePlace provides TimelinePlace(TimelineLook.Card)) { line.content(taskId) }
    }
}
