package nl.detussenpartij.tick.feature.aimanager

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.CloseOtherTask
import nl.detussenpartij.tick.DeleteSharedQuestion
import nl.detussenpartij.tick.PlanPicker
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.RoundButton
import nl.detussenpartij.tick.RoundCard
import nl.detussenpartij.tick.StepRows
import nl.detussenpartij.tick.TaskInfo
import nl.detussenpartij.tick.TaskOnCard
import nl.detussenpartij.tick.ageWords
import nl.detussenpartij.tick.aiTrouble
import nl.detussenpartij.tick.core.ai.AiHelp
import nl.detussenpartij.tick.core.ai.Split
import nl.detussenpartij.tick.core.ai.TitleIdeas
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.aboveKeyboard
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.OverTheScreen
import nl.detussenpartij.tick.core.nav.WithBottomBar
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.review.TaskInReview
import nl.detussenpartij.tick.core.taskedit.ComposerRules
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.taskedit.rememberTaskEdits
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.TrayItem
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.deleteInRound
import nl.detussenpartij.tick.feature.aimanager.KindOfRound.View
import nl.detussenpartij.tick.logic.AiSort
import nl.detussenpartij.tick.logic.Review
import nl.detussenpartij.tick.logic.ReviewRound
import nl.detussenpartij.tick.logic.TextCut
import nl.detussenpartij.tick.rememberSplit
import nl.detussenpartij.tick.text
import nl.detussenpartij.tick.write

/** The choices every round has (`choices`); each marks the task as looked at and brings the next card. */
private enum class Choice { PLAN, TOP, KEEP, DROP }

/**
 * A round over the old tasks of one kind (`showCard`, `doNow`, `showPause` in public/aimanager.js), under the title bar of the page.
 * Going back, or "Other choice", brings the question again; what was chosen stays chosen.
 *
 * What the AI thought of belongs to the task and stays for as long as this login is there ([AiHelp]): a rotation, a
 * slow answer or leaving the card loses nothing, and an answer that comes late waits with its own task.
 */
@Composable
internal fun KindRound(kind: AiSort.Kind) {
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val close = rememberClose()
    val clock = LocalClock.current
    val listActions = LocalListActions.current
    val actions = LocalTaskActions.current
    val scope = rememberCoroutineScope()
    val colors = TickTheme.colors
    val sp = TickTheme.spacing

    val data = rememberOldTasks()
    val old by data.old.collectAsStateWithLifecycle(null)
    val open: List<Task>? by repo.openTasks.collectAsStateWithLifecycle(null)
    val state: MutableState<KindOfRound> = rememberSaveable(kind, stateSaver = KindOfRound.Keeper) { mutableStateOf(KindOfRound()) }
    val r = state.value
    val task = r.current?.let { id -> open?.firstOrNull { it.id == id } }
    val ticks by actions.ticks.collectAsState()
    // Ticked in the whole task a moment ago: a repeating one is open again at once, but it had its turn.
    val ticked = r.current != null && TaskOnCard.justTicked(r.current, ticks)

    // The system stopped the app in the middle of a round: what is unclear is asked again (without the AI) before going on.
    var known by remember { mutableStateOf(repo.ai.sorting.value != null) }
    LaunchedEffect(Unit) {
        if (!known) repo.ai.look()
        known = true
    }

    val o = old
    LaunchedEffect(r.view, o, open, known, ticked) {
        if (o == null || open == null || !known && kind == AiSort.Kind.UNCLEAR) return@LaunchedEffect
        // The first card, and the next one when the task of this one went away somewhere else.
        if (r.view == View.START || r.view == View.CARD && (task == null || ticked)) state.value = r.next(o, kind)
        if (state.value.view == View.NONE) close()
    }

    val stop: () -> Unit = {
        close()
        nav.back()
    }
    val handled = { if (o != null) state.value = r.handled(o, kind) }
    var planning by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.mgr_round)

    fun choose(task: Task, choice: Choice) {
        when (choice) {
            Choice.PLAN -> planning = true
            Choice.TOP -> {
                val now = Instant.ofEpochMilli(clock())
                val top = Review.topOf(TaskInReview(task, now), open.orEmpty().map { TaskInReview(it, now) })
                scope.write {
                    if (top != task.position) repo.setPosition(task.id, top)
                    repo.review.markReviewed(task.id)
                }
                handled()
            }
            Choice.KEEP -> {
                scope.write { repo.review.markReviewed(task.id) }
                handled()
            }
            Choice.DROP -> if (ListActions.sharedWithOthers(task)) {
                confirmDelete = true
            } else {
                deleteInRound(task, listActions, scope) { repo.deleteTask(task.id) }
                handled()
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .semantics { paneTitle = title },
    ) {
        CloseOtherTask(task?.id, open.orEmpty())
        Column(
            Modifier
                .fillMaxSize()
                .covered(planning || confirmDelete)
                .aboveKeyboard()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = sp.page)
                .padding(top = sp.pad, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Only a card has the screen to itself (`.mgr-round`).
            if (r.view == View.NOW || r.view == View.PAUSE || r.view == View.OUT) WithBottomBar()
            when (r.view) {
                View.START, View.NONE -> Unit
                View.CARD -> if (task != null) {
                    Bar(onOther = { close() }, onStop = stop)
                    key(task.id) { Card(kind, task, open.orEmpty(), state, rest = o?.rest == true, onChoose = { choose(task, it) }, onHandled = handled) }
                }
                View.NOW -> r.now?.let { what ->
                    val doing = open?.firstOrNull { it.id == what.id }
                    // Ticked in the whole task meanwhile: Done does not tick it again (one that repeats would lose a turn).
                    var before by rememberSaveable(what.id) { mutableStateOf(false) }
                    val now = TaskOnCard.justTicked(what.id, ticks)
                    val back = ticks[what.id]?.restoring == true
                    LaunchedEffect(now, back) { if (now) before = true else if (back) before = false }
                    // The description is of the whole task; at a step the card says which that is.
                    Now(doing?.title ?: what.title, task, open.orEmpty(), step = what.id != r.current) { done ->
                        if (done && doing != null && !before) actions.tick(doing, open.orEmpty().filter { it.parentId == doing.id })
                        // A task that is ticked itself does not come back; one that repeats, or whose first step was done, does.
                        if (task != null && !(done && what.id == task.id && doing?.repeat == null)) scope.write { repo.review.markReviewed(task.id) }
                        handled()
                    }
                }
                View.PAUSE, View.OUT -> Pause(
                    kind,
                    out = r.view == View.OUT,
                    onMore = { if (o != null) state.value = r.next(o, kind) },
                    onOther = { close() },
                    onEnough = stop,
                )
            }
        }

        // Undo for what the round ticked and deleted, where the tray of a list is.
        val notices = listActions?.notices?.collectAsState()?.value.orEmpty()
        UndoTray(
            items = ticks.values.filterNot { it.restoring }.map { TrayItem(it.task.id, it.task.title, it.at, it.stays) },
            onUndo = { actions.undo(it) },
            notices = notices,
            onNoticeUndo = { listActions?.undo(it) },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        if (task != null && r.view == View.CARD && planning) {
            OverTheScreen {
                PlanPicker(
                    task,
                    onPick = { at ->
                        planning = false
                        if (at == null) {
                            // Clear: the reminder goes, the card stays.
                            scope.write { repo.editTask(task.id) { put("remind_at", JsonNull) } }
                        } else {
                            scope.write {
                                repo.editTask(task.id) { put("remind_at", IsoTime.format(at)) }
                                repo.review.markReviewed(task.id)
                            }
                            handled()
                        }
                    },
                    onDismiss = { planning = false },
                )
            }
        }
        if (task != null && r.view == View.CARD && confirmDelete) {
            OverTheScreen {
                DeleteSharedQuestion(
                    task,
                    onDelete = {
                        confirmDelete = false
                        deleteInRound(task, listActions, scope) { repo.deleteTask(task.id) }
                        handled()
                    },
                    onDismiss = { confirmDelete = false },
                )
            }
        }
    }
}

/** "Other choice" on the left, "Stop" on the right. */
@Composable
private fun Bar(onOther: () -> Unit, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        RoundButton(stringResource(R.string.aim_other), back = true, onClick = onOther)
        RoundButton(stringResource(R.string.mgr_stop), onClick = onStop)
    }
}

/** The card of [task] with the help and the choices of its [kind]. */
@Composable
private fun Card(kind: AiSort.Kind, task: Task, open: List<Task>, state: MutableState<KindOfRound>, rest: Boolean, onChoose: (Choice) -> Unit, onHandled: () -> Unit) {
    val context = LocalContext.current
    val clock = LocalClock.current
    val repo = LocalRepository.current
    val help = repo.ai
    val r = state.value
    val split = if (kind == AiSort.Kind.BIG) rememberSplit(help, task.id) else null
    val splitting = rememberErrand("aim-split:${task.id}") { state }
    val say: (Online) -> Unit = { res ->
        // The budget is used up: the page says so itself, without a message (`askAi`).
        if (res !is Online.Ok && (res as? Online.Refused)?.key !in AiHelp.USED_UP) {
            Tell.show(context.applicationContext, context.aiTrouble(res, R.string.aim_offline))
        }
    }
    val think = {
        splitting.run({ help.split(task.id) }) { res, here, shown ->
            // Another card meanwhile: the steps wait with their own task.
            if (res is Online.Ok && here.value.current == task.id) here.value = here.value.copy(steps = true)
            if (shown) say(res)
        }
    }

    if (r.steps && split != null && split.steps.isNotEmpty()) {
        StepsToAdd(task, open, split, state, busy = splitting.busy, onAgain = {
            state.value = r.copy(steps = false)
            think()
        }, onHandled = onHandled)
        return
    }

    val now = remember(task.id) { Instant.ofEpochMilli(clock()) }
    val age = remember(task, now) { ReviewRound.age(Review.staleDays(TaskInReview(task, now), now)) }
    RoundCard(task.title, task.list, context.text(ageWords(age)), label = { Label(kind) }) { TaskInfo(task, open) }

    when (kind) {
        AiSort.Kind.SMALL -> {
            MainButton(stringResource(R.string.aim_now)) { state.value = r.copy(view = View.NOW, now = KindOfRound.Doing(task.id, task.title)) }
            Choices(listOf(Choice.PLAN, Choice.KEEP), onChoose)
            Choices(listOf(Choice.DROP), onChoose)
        }
        AiSort.Kind.BIG -> {
            if (rest) {
                Note(stringResource(R.string.aim_big_rest))
            } else if (r.steps && split != null) {
                // The AI had no steps for it.
                Note(stringResource(R.string.aim_split_none))
                RoundButton(stringResource(R.string.aim_again), enabled = !splitting.busy) {
                    state.value = r.copy(steps = false)
                    think()
                }
            } else {
                MainButton(stringResource(if (splitting.busy) R.string.aim_thinking else R.string.aim_split), icon = TickIcons.Sparkle, enabled = !splitting.busy) {
                    // Steps that were thought of before for this title are shown again; the AI is not asked twice.
                    if (split != null && split.title == task.title && split.steps.isNotEmpty()) state.value = r.copy(steps = true) else think()
                }
                Note(stringResource(R.string.aim_split_hint))
            }
            Choices(Choice.entries, onChoose)
        }
        AiSort.Kind.UNCLEAR -> if (r.clear) {
            Choices(Choice.entries, onChoose)
        } else {
            Titles(task, state, rest, say)
            Choices(listOf(Choice.DROP), onChoose)
            Note(stringResource(R.string.aim_after))
        }
    }
    if (rest && kind != AiSort.Kind.SMALL) RestBox()
}

/** `.aim-label`: which kind this is. */
@Composable
private fun Label(kind: AiSort.Kind) {
    val text = when (kind) {
        AiSort.Kind.SMALL -> R.string.aim_label_small
        AiSort.Kind.BIG -> R.string.aim_label_big
        AiSort.Kind.UNCLEAR -> R.string.aim_label_unclear
    }
    Text(
        stringResource(text), style = TickTheme.type.meta, fontWeight = FontWeight.SemiBold, color = aimInk,
        modifier = Modifier.background(aimSoft, TickTheme.shapes.pill).padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

@Composable
private fun Note(text: String) = Text(text, style = TickTheme.type.label, color = TickTheme.colors.muted)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(which: List<Choice>, onChoose: (Choice) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in which) {
            val label = when (choice) {
                Choice.PLAN -> R.string.mgr_plan
                Choice.TOP -> R.string.mgr_top
                Choice.KEEP -> R.string.mgr_keep
                Choice.DROP -> R.string.aim_drop
            }
            // `.aim-row`: together they fill the row.
            RoundButton(stringResource(label), if (which.size > 1) Modifier.weight(1f) else Modifier, danger = choice == Choice.DROP) { onChoose(choice) }
        }
    }
}

// ---------- big: the steps ----------

/** `splitBlock`: the steps in place of the card, to change or leave out; then add them, and do the first at once. */
@Composable
private fun StepsToAdd(task: Task, open: List<Task>, split: Split, state: MutableState<KindOfRound>, busy: Boolean, onAgain: () -> Unit, onHandled: () -> Unit) {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val edits = rememberTaskEdits()
    val scope = rememberCoroutineScope()
    val colors = TickTheme.colors
    val adding = rememberErrand("aim-add:${task.id}") { state }
    val added = { n: Int -> if (n > 0) Toast.makeText(context.applicationContext, context.getString(R.string.smaller_added, n), Toast.LENGTH_SHORT).show() }
    val ready = split.chosen.isNotEmpty() && !adding.busy
    Text(task.title, style = TickTheme.type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
    TaskInfo(task, open)
    Lead(stringResource(R.string.aim_split_ask))
    StepRows(split, first = stringResource(R.string.aim_first_step), tick = TickTheme.colors.ok) { repo.ai.keepSplit(task.id, it) }
    MainButton(stringResource(R.string.aim_add_do), enabled = ready) {
        val names = split.chosen
        adding.run({
            var ids = emptyList<String>()
            edits.addSubtasks(task, names) { ids = it }.join()
            ids
        }) { ids, here, _ ->
            repo.ai.keepSplit(task.id, null)
            added(ids.size)
            val first = ids.firstOrNull()
            if (first != null && here.value.current == task.id) {
                here.value = here.value.copy(view = View.NOW, steps = false, now = KindOfRound.Doing(first, names.first()))
            }
        }
    }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RoundButton(stringResource(R.string.aim_add_only), Modifier.weight(1f), enabled = ready) {
            // Two quick taps are one.
            if (state.value.view != View.CARD || state.value.current != task.id) return@RoundButton
            edits.addSubtasks(task, split.chosen) { added(it.size) }
            repo.ai.keepSplit(task.id, null)
            scope.write { repo.review.markReviewed(task.id) }
            onHandled()
        }
        RoundButton(stringResource(R.string.aim_again), Modifier.weight(1f), enabled = !busy && !adding.busy, onClick = onAgain)
    }
    Note(stringResource(R.string.aim_split_edit))
}

/** `.aim-lead`: what comes under it, in the colour of Tidy up. */
@Composable
private fun Lead(text: String, sparkle: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (sparkle) Icon(TickIcons.Sparkle, contentDescription = null, tint = aimInk, modifier = Modifier.size(16.dp))
        Text(text, style = TickTheme.type.body, fontWeight = FontWeight.SemiBold, color = aimInk)
    }
}

// ---------- unclear: a clearer title ----------

private val IdeasSaver: Saver<TitleIdeas?, Any> = Saver(
    save = { it?.let { i -> ArrayList<String>().apply { add(i.title); add(i.own); addAll(i.ideas) } } },
    restore = { saved -> (saved as List<*>).map { it as String }.let { TitleIdeas(it[0], it.drop(2), it[1]) } },
)

/** The titles of this task the AI thought of and what was typed: kept with the login, and here when the system stops the app. */
@Composable
private fun rememberIdeas(help: AiHelp, taskId: String): TitleIdeas? {
    var saved by rememberSaveable(taskId, stateSaver = IdeasSaver) { mutableStateOf<TitleIdeas?>(null) }
    remember(help, taskId) { saved?.takeIf { taskId !in help.ideas.value }?.let { help.keepIdeas(taskId, it) } }
    val all by help.ideas.collectAsState()
    val now = all[taskId]
    SideEffect { if (saved != now) saved = now }
    return now
}

/** `titlesBlock`: what the AI thinks has to be done, or a line of your own; then the ordinary choices come. */
@Composable
private fun Titles(task: Task, state: MutableState<KindOfRound>, rest: Boolean, say: (Online) -> Unit) {
    val repo = LocalRepository.current
    val help = repo.ai
    val scope = rememberCoroutineScope()
    val colors = TickTheme.colors
    val type = TickTheme.type
    val asking = rememberErrand("aim-titles:${task.id}") { state }
    val ideas = rememberIdeas(help, task.id)
    // Asked once, when the card opens (`showCard`); not again for a title it already thought about.
    LaunchedEffect(task.id) {
        val now = state.value
        if (now.asked || rest) return@LaunchedEffect
        state.value = now.copy(asked = true)
        if (ideas == null || ideas.ideas.isEmpty() || ideas.title != task.title) asking.run({ help.titles(task.id) }) { res, _, shown -> if (shown) say(res) }
    }

    // What the keyboard writes in is of this card alone; every letter is passed on.
    var own by remember { mutableStateOf(ideas?.own.orEmpty()) }
    val keep = { text: String ->
        own = text
        help.keepIdeas(task.id, (help.ideas.value[task.id] ?: TitleIdeas(task.title, emptyList())).copy(own = text))
    }
    val resolve = { title: String? ->
        scope.write {
            if (title != null && title != task.title) repo.editTask(task.id) { put("title", title) }
            help.clear(task.id)
        }
        help.keepIdeas(task.id, null)
        state.value = state.value.copy(clear = true)
    }
    val focus = remember { FocusRequester() }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.fill).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!rest) {
            Lead(stringResource(R.string.aim_ideas), sparkle = true)
            when {
                asking.busy || !state.value.asked -> Text(
                    stringResource(R.string.aim_thinking), style = type.label, color = colors.muted,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                ideas == null || ideas.ideas.isEmpty() -> Note(stringResource(R.string.aim_ideas_none))
                else -> for (idea in ideas.ideas) Idea(idea, picked = idea == own) { keep(idea) }
            }
        }
        val label = stringResource(R.string.aim_own)
        Text(label, style = type.label, color = colors.muted)
        val shape = TickTheme.shapes.control
        BasicTextField(
            value = own,
            onValueChange = { keep(TextCut.to(it.replace('\n', ' '), ComposerRules.MAX_TITLE)) },
            modifier = Modifier.fillMaxWidth().clip(shape).background(colors.bg).border(1.dp, colors.line, shape).focusRequester(focus).semantics { contentDescription = label },
            textStyle = type.body.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (own.isEmpty()) Text(stringResource(R.string.aim_own_ph), style = type.body, color = colors.muted)
                    field()
                }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MainButton(stringResource(R.string.aim_take), Modifier.weight(1f)) { own.trim().let { if (it.isEmpty()) focus.requestFocus() else resolve(it) } }
            RoundButton(stringResource(R.string.aim_keep_title), Modifier.weight(1f).heightIn(min = 52.dp)) { resolve(null) }
        }
    }
}

@Composable
private fun Idea(text: String, picked: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape).background(colors.card).border(if (picked) 2.dp else 1.dp, if (picked) colors.manager else colors.line, shape)
            .selectable(selected = picked, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, style = TickTheme.type.body, color = colors.text) }
}

// ---------- doing it now, and the moment of rest ----------

/**
 * "You are working on": the task itself, or its first [step].
 *
 * @param task the task it belongs to; null when that went away meanwhile (ticked or deleted in the whole task).
 */
@Composable
private fun Now(title: String, task: Task?, open: List<Task>, step: Boolean, onDone: (Boolean) -> Unit) {
    Middle {
        SoftIcon(TickIcons.Bolt, 64, 30)
        Text(stringResource(R.string.aim_busy), style = TickTheme.type.body, color = TickTheme.colors.muted)
        Big(title)
        if (task != null) {
            if (step) Text(stringResource(R.string.aim_step_of, task.title), style = TickTheme.type.label, color = TickTheme.colors.muted, textAlign = TextAlign.Center)
            TaskInfo(task, open, Modifier.widthIn(max = 480.dp), extra = !step, centred = true)
        }
        Note(stringResource(R.string.aim_calm))
        OkButton(stringResource(R.string.aim_done)) { onDone(true) }
        RoundButton(stringResource(R.string.aim_later), Modifier.widthIn(max = 360.dp).fillMaxWidth()) { onDone(false) }
    }
}

@Composable
private fun Pause(kind: AiSort.Kind, out: Boolean, onMore: () -> Unit, onOther: () -> Unit, onEnough: () -> Unit) {
    val colors = TickTheme.colors
    val wide = Modifier.widthIn(max = 360.dp)
    Middle {
        SoftIcon(TickIcons.Check, 64, 30, soft = lerp(colors.bg, colors.ok, 0.18f), ink = colors.ok)
        Big(stringResource(R.string.aim_pause_title))
        Text(
            stringResource(
                when (kind) {
                    AiSort.Kind.SMALL -> if (out) R.string.aim_out_small else R.string.aim_pause_small
                    AiSort.Kind.BIG -> if (out) R.string.aim_out_big else R.string.aim_pause_big
                    AiSort.Kind.UNCLEAR -> if (out) R.string.aim_out_unclear else R.string.aim_pause_unclear
                },
            ),
            style = TickTheme.type.label, color = colors.muted, textAlign = TextAlign.Center,
        )
        if (out) {
            MainButton(stringResource(R.string.aim_choose_other), wide.padding(top = 12.dp), onClick = onOther)
        } else {
            MainButton(stringResource(R.string.aim_more), wide.padding(top = 12.dp), onClick = onMore)
            RoundButton(stringResource(R.string.aim_choose_other), wide.fillMaxWidth(), onClick = onOther)
        }
        RoundButton(stringResource(R.string.aim_enough), wide.fillMaxWidth(), onClick = onEnough)
    }
}

@Composable
private fun Middle(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun Big(text: String) = Text(
    text, style = TickTheme.type.title, fontWeight = FontWeight.Bold, color = TickTheme.colors.text, textAlign = TextAlign.Center,
    modifier = Modifier.semantics {
        heading()
        liveRegion = LiveRegionMode.Polite
    },
)

/** `.aim-ok`: done. */
@Composable
private fun OkButton(label: String, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        Modifier.padding(top = 12.dp).widthIn(max = 360.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.ok)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TickIcons.Check, contentDescription = null, tint = colors.bg, modifier = Modifier.size(20.dp))
        Text(label, style = TickTheme.type.body, fontWeight = FontWeight.SemiBold, color = colors.bg)
    }
}
