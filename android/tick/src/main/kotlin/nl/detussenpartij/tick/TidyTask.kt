package nl.detussenpartij.tick

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.Navigator
import nl.detussenpartij.tick.core.nav.TaskArg
import nl.detussenpartij.tick.core.tasklist.LocalSelectedTask
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.core.tasknotes.Bullet
import nl.detussenpartij.tick.core.tasknotes.NotesView

/*
 * What a card of Tidy up shows of the task itself (public/taskcard.js), in the ordinary round and in the rounds per
 * kind: the whole description (laid out, with links, as in the panel of the task; a long one folded), a line with the
 * open subtasks and the attachments, and the button that opens the whole task. The round stays where it is under that:
 * going back brings you to the same card.
 */

/** The rules of [TaskInfo], without a screen. Sizes in dp. */
internal object TaskOnCard {
    /** So many open subtasks stand on the card at once; with more the line unfolds them. */
    const val SUBS_SHOWN = 3

    /** The open subtasks of the task [id], in their order; one that was ticked a moment ago is not open any more. */
    fun openSubs(id: String, open: List<Task>, ticks: Map<String, Tick>): List<Task> =
        open.filter { it.parentId == id && !it.done && !justTicked(it.id, ticks) }.sortedBy { it.position }

    /** "3 subtasks · 2 attachments", in parts; empty when there are none (`extraText`). */
    fun counts(subs: Int, files: Int): List<Words> = listOfNotNull(
        plural(subs, R.string.mgr_subs_one, R.string.mgr_subs),
        plural(files, R.string.mgr_files_one, R.string.mgr_files),
    )

    private fun plural(n: Int, one: Int, more: Int): Words? = if (n == 0) null else if (n == 1) Words(one) else Words(more, listOf(n))

    /** The most an unfolded description takes in a window of this height; then it scrolls in its own box, so the buttons under it stay in view. */
    fun unfoldedHeight(window: Float): Float = minOf(window * 0.36f, 512f)

    /**
     * A folded description: about four lines of [text] high, six in a window from 600 dp wide (`.mgr-desc`). Never more
     * than it unfolds to: with large letters on a phone on its side it would shrink by unfolding.
     */
    fun foldedHeight(text: Float, width: Float, height: Float): Float = minOf(text * if (width < 600f) 6.4f else 9.6f, unfoldedHeight(height))

    /** Is there something to unfold? */
    fun isLong(full: Int, folded: Int): Boolean = full > folded + 2

    /** Was the task [id] ticked a moment ago, with Undo still there? */
    fun justTicked(id: String, ticks: Map<String, Tick>): Boolean = ticks[id]?.restoring == false

    /**
     * Does the task that is open beside the round go when the card of [card] comes (`closeOther`)? Not when it is that
     * task or a subtask of it, and not when it was just ticked there: Undo stays.
     */
    fun closes(selected: String?, card: String, open: List<Task>, ticks: Map<String, Tick>): Boolean =
        selected != null && selected != card && open.none { it.id == selected && it.parentId == card } && !justTicked(selected, ticks)
}

/**
 * All under the title and the list of a card (`taskInfo`): the description of [task], "Show more" and "Open the whole
 * task", and the line with its subtasks and attachments ([extra]; a step of a task leaves that out).
 *
 * @param open the open tasks, for the subtasks.
 * @param centred without a description the button stands in the middle ("Do it now").
 */
@Composable
internal fun TaskInfo(task: Task, open: List<Task>, modifier: Modifier = Modifier, extra: Boolean = true, centred: Boolean = false) {
    val ticks by LocalTaskActions.current.ticks.collectAsState()
    val subs = remember(task.id, open, ticks, extra) { if (extra) TaskOnCard.openSubs(task.id, open, ticks) else emptyList() }
    val files = remember(task, extra) { if (extra) Attachment.count(task) else 0 }
    val counts = TaskOnCard.counts(subs.size, files)
    val described = task.description.isNotBlank()
    // The row of buttons has air of its own: as the last of the card it takes less room there.
    val up = if (counts.isEmpty()) Modifier.takesLess(under = 10.dp) else Modifier
    Column(modifier.fillMaxWidth().then(up).padding(top = if (described) 4.dp else 0.dp)) {
        if (described) Description(task) { WholeTask(task, open) }
        else Box(Modifier.align(if (centred) Alignment.CenterHorizontally else Alignment.Start)) { WholeTask(task, open) }
        if (counts.isNotEmpty()) {
            val context = LocalContext.current
            Extra(task.id, counts.joinToString(" · ") { context.text(it) }, subs)
        }
    }
}

/** What can be tapped is higher than what is seen: it takes so much less room [above] and [under] it than it is high. */
private fun Modifier.takesLess(above: Dp = 0.dp, under: Dp = 0.dp): Modifier = layout { measurable, constraints ->
    val all = measurable.measure(constraints)
    layout(all.width, (all.height - above.roundToPx() - under.roundToPx()).coerceAtLeast(0)) { all.place(0, -above.roundToPx()) }
}

/** The description, folded to a few lines while there is more of it, and the row of buttons under it with [whole] as the last. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Description(task: Task, whole: @Composable () -> Unit) {
    val window = LocalWindowInfo.current.containerDpSize
    val density = LocalDensity.current
    val text = with(density) { TickTheme.type.row.fontSize.toDp().value }
    val most = with(density) { TaskOnCard.unfoldedHeight(window.height.value).dp.roundToPx() }
    val folded = with(density) { TaskOnCard.foldedHeight(text, window.width.value, window.height.value).dp.roundToPx() }
    var unfolded by rememberSaveable(task.id) { mutableStateOf(false) }
    var full by remember(task.id) { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    // From its beginning again; first back, then smaller, so what follows below does not take it for the keyboard.
    val fold: (Boolean) -> Unit = { open -> if (open) unfolded = true else scope.launch { scroll.scrollTo(0); unfolded = false } }
    // The keyboard goes to a link under the fold, and that scrolls there: then it unfolds.
    LaunchedEffect(scroll, unfolded) { if (!unfolded) snapshotFlow { scroll.value }.collect { if (it > 0) unfolded = true } }
    val name = stringResource(R.string.detail_description)

    // First the text, then the buttons that depend on how long it is, in one go: nothing jumps.
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val wide = constraints.copy(minHeight = 0)
        val notes = subcompose(Part.TEXT) {
            val more = TaskOnCard.isLong(full, folded)
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (unfolded && more) Modifier.semantics { contentDescription = name } else Modifier)
                    .then(if (unfolded) Modifier else Modifier.fades { TaskOnCard.isLong(full, folded) })
                    .heightIn(max = with(density) { (if (unfolded) most else folded).toDp() })
                    .verticalScroll(scroll, enabled = unfolded)
                    .layout { measurable, room ->
                        val all = measurable.measure(room)
                        full = all.height
                        layout(all.width, all.height) { all.place(0, 0) }
                    },
            ) { NotesView(task.description.trim(), tight = true) }
        }.map { it.measure(wide) }
        val more = TaskOnCard.isLong(full, folded)
        val row = subcompose(Part.BUTTONS) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (more) TextAction(stringResource(if (unfolded) R.string.mgr_less else R.string.mgr_more), unfolded) { fold(!unfolded) }
                whole()
            }
        }.map { it.measure(wide) }
        layout(constraints.maxWidth, notes.sumOf { it.height } + row.sumOf { it.height }) {
            var y = 0
            for (part in notes + row) {
                part.placeRelative(0, y)
                y += part.height
            }
        }
    }
}

private enum class Part { TEXT, BUTTONS }

/** The text goes out from 70% down while there is more of it. It takes the text itself away, so it is right on a photo too. */
private fun Modifier.fades(more: () -> Boolean): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    if (more()) drawRect(Brush.verticalGradient(0.7f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** "Open the whole task"; while a task stands beside the round it closes that one. */
@Composable
private fun WholeTask(task: Task, open: List<Task>) {
    val nav = LocalNavigator.current
    val beside = LocalSelectedTask.current
    TextAction(stringResource(if (beside == null) R.string.mgr_open_task else R.string.mgr_close_task)) {
        if (beside == null) nav.open(Dest.TASK, task.id) else closeBeside(nav, beside, open)
    }
}

/** Closes the task [id] beside the round, and the task it is a subtask of under it. */
private fun closeBeside(nav: Navigator, id: String, open: List<Task>) {
    for (one in listOfNotNull(id, open.firstOrNull { it.id == id }?.parentId)) {
        if (!nav.close(Dest.TASK, one)) nav.close(Dest.TASK, TaskArg(one, pickWhen = true).arg)
    }
}

/** On a tablet: the next card closes the task of the one before it, that stands beside the round ([TaskOnCard.closes]). */
@Composable
internal fun CloseOtherTask(card: String?, open: List<Task>) {
    val nav = LocalNavigator.current
    val beside = LocalSelectedTask.current
    val ticks by LocalTaskActions.current.ticks.collectAsState()
    // Once for each card, also over a rotation: a task that is opened after it came stays.
    var last by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(card) {
        if (card == null || card == last) return@LaunchedEffect
        last = card
        if (beside != null && TaskOnCard.closes(beside, card, open, ticks)) closeBeside(nav, beside, open)
    }
}

/** A quiet button in the colour of a link; with [unfolded] it folds something, and says whether that is open. */
@Composable
private fun TextAction(label: String, unfolded: Boolean? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(TickTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onClick)
            .folds(unfolded, onClick)
            .heightIn(min = 48.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, style = TickTheme.type.row, color = TickTheme.colors.link) }
}

private fun Modifier.folds(unfolded: Boolean?, onClick: () -> Unit): Modifier = if (unfolded == null) this else semantics {
    if (unfolded) collapse { onClick(); true } else expand { onClick(); true }
}

/** The line with subtasks and attachments. The subtasks stand under it; more than [TaskOnCard.SUBS_SHOWN] after a tap. */
@Composable
private fun Extra(id: String, line: String, subs: List<Task>) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    if (subs.isEmpty()) {
        Text(line, style = type.label, color = colors.muted)
        return
    }
    // What was tapped, or as many as fit.
    var tapped by rememberSaveable(id) { mutableStateOf<Boolean?>(null) }
    val unfolded = tapped ?: (subs.size <= TaskOnCard.SUBS_SHOWN)
    val fold = { tapped = !unfolded }
    Row(
        Modifier
            .takesLess(above = 8.dp, under = 10.dp)
            .clip(TickTheme.shapes.small)
            .clickable(role = Role.Button, onClick = fold)
            .folds(unfolded, fold)
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // As the triangle of the web app: to the right while folded, down when the subtasks stand under it.
        Icon(TickIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp).rotate(if (unfolded) 90f else 0f))
        Text(line, style = type.label, color = colors.muted, modifier = Modifier.weight(1f, fill = false))
    }
    // Lines as high as on the web (`.mgr-extra`), each with the dot of a list.
    val lines = type.label.copy(lineHeight = 1.45.em, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
    if (unfolded) Column {
        for (sub in subs) Row {
            Bullet(lines, colors.text)
            Text(sub.title, style = lines, color = colors.text)
        }
    }
}
