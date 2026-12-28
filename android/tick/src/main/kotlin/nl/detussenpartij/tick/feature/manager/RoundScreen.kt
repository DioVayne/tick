package nl.detussenpartij.tick.feature.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.DeleteSharedQuestion
import nl.detussenpartij.tick.CloseOtherTask
import nl.detussenpartij.tick.PlanPicker
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.RoundButton
import nl.detussenpartij.tick.RoundCard
import nl.detussenpartij.tick.TaskInfo
import nl.detussenpartij.tick.TaskOnCard
import nl.detussenpartij.tick.ageWords
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.aboveKeyboard
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.OverTheScreen
import nl.detussenpartij.tick.core.nav.WithBottomBar
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.TrayItem
import nl.detussenpartij.tick.core.tasklist.UndoTray
import nl.detussenpartij.tick.deleteInRound
import nl.detussenpartij.tick.logic.ReviewChoice
import nl.detussenpartij.tick.logic.ReviewRound
import nl.detussenpartij.tick.logic.ReviewTally
import nl.detussenpartij.tick.text
import nl.detussenpartij.tick.write

/** Keeps the round across a rotation and the system stopping the app: where it is, what was chosen, and its tasks. */
private val RoundSaver: Saver<ReviewRound?, Any> = Saver(
    save = { round ->
        round?.let { r -> ArrayList<Any>().apply { add(r.index); add(r.tally.planned); add(r.tally.top); add(r.tally.deleted); add(r.tally.kept); addAll(r.ids) } }
    },
    restore = { saved ->
        val all = saved as List<*>
        ReviewRound(all.drop(5).map { it as String }, all[0] as Int, ReviewTally(all[1] as Int, all[2] as Int, all[3] as Int, all[4] as Int))
    },
)

/**
 * A round as it stands somewhere along the way, for a preview or a screenshot.
 *
 * @property passed how many cards are behind it; [finished]: all of them, the summary.
 * @property planning the picker of Schedule is open.
 */
internal class RoundPreview(val passed: Int = 0, val tally: ReviewTally = ReviewTally(), val finished: Boolean = false, val planning: Boolean = false, val deleting: Boolean = false)

/**
 * The round of Tidy up (`showCard` and `showSummary` in public/manager.js), under the title bar of the page: no bottom
 * bar while there is a card. One old task at a time, the one seen longest ago first, with four choices:
 *
 * - **Schedule**: the week grid with your appointments (see `RemindSheet`); a tap sets the reminder and goes on, Clear
 *   takes a reminder away and the card stays.
 * - **Move to top**: above the other tasks of its list.
 * - **Leave it**: nothing changes.
 * - **Delete**: to the trash, with Undo (a shared task asks first).
 *
 * Each choice also marks the task as looked at, so it is not old again for a while. The tasks of the round are fixed
 * when it starts; one that is ticked or deleted somewhere else meanwhile is passed over. At the end a summary of what
 * was chosen. Stop, or going back, returns to the start page; what was chosen stays chosen.
 *
 * Every change goes through the phone's queue, so a round works without a connection. Where the round is survives a
 * rotation and the system stopping the app; the whole task that opens over a card ([TaskInfo]) leaves it alone too.
 *
 * @param preview where the round stands when it opens; null (the app itself): at the first card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoundScreen(preview: RoundPreview? = null) {
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val close = rememberClose()
    val clock = LocalClock.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listActions = LocalListActions.current
    val data = rememberManagerData()
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing

    val open: List<Task>? by repo.openTasks.collectAsStateWithLifecycle(null)
    var round by rememberSaveable(stateSaver = RoundSaver) { mutableStateOf<ReviewRound?>(null) }
    LaunchedEffect(Unit) {
        if (round != null) return@LaunchedEffect
        // The old tasks of this moment are the cards; nothing old (any more): back to the page.
        val start = ReviewRound.start(data.page.first().stale)
        round = if (start == null || preview == null) start else start.copy(index = if (preview.finished) start.ids.size else preview.passed, tally = preview.tally)
        if (start == null) close()
    }
    // A task that went away somewhere else (ticked, deleted), or was ticked in the whole task a moment ago (a repeating
    // one is open again at once), is passed over.
    val tasks = open
    val actions = LocalTaskActions.current
    val ticks by actions.ticks.collectAsState()
    val settled = round?.let { r -> if (tasks == null) r else r.settle(tasks.filterNot { TaskOnCard.justTicked(it.id, ticks) }.mapTo(HashSet()) { it.id }) }
    LaunchedEffect(settled) { if (settled != null && settled != round) round = settled }

    val title = stringResource(R.string.mgr_round)
    var planning by rememberSaveable { mutableStateOf(preview?.planning == true) }
    var confirmDelete by rememberSaveable { mutableStateOf(preview?.deleting == true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { paneTitle = title },
    ) {
        val r = settled
        val task = r?.current?.let { id -> tasks?.firstOrNull { it.id == id } }
        CloseOtherTask(task?.id, tasks.orEmpty())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .covered(planning || confirmDelete)
                .aboveKeyboard()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = sp.pad)
                .padding(top = sp.hair, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(sp.block),
        ) {
            when {
                r == null || tasks == null -> Unit
                r.finished -> {
                    WithBottomBar()
                    Summary(r.tally) {
                        // Back to the list: out of the round, and out of Tidy up.
                        close()
                        nav.back()
                    }
                }
                task != null -> {
                    val now = remember(task.id) { Instant.ofEpochMilli(clock()) }
                    val card = remember(task, now) { ManagerRules.card(task, now) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.mgr_progress, r.index + 1, r.ids.size),
                            style = type.label,
                            color = colors.muted,
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        RoundButton(stringResource(R.string.mgr_stop)) { close() }
                    }
                    RoundCard(card.title, card.list, context.text(ageWords(card.age))) { TaskInfo(task, tasks) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(sp.pad), verticalArrangement = Arrangement.spacedBy(sp.pad)) {
                        RoundButton(stringResource(R.string.mgr_plan)) { planning = true }
                        RoundButton(stringResource(R.string.mgr_top)) {
                            val top = ManagerRules.top(task, tasks, now)
                            scope.write {
                                if (top != null) repo.setPosition(task.id, top)
                                repo.review.markReviewed(task.id)
                            }
                            round = r.chose(ReviewChoice.TOP)
                        }
                        RoundButton(stringResource(R.string.mgr_keep)) {
                            scope.write { repo.review.markReviewed(task.id) }
                            round = r.chose(ReviewChoice.KEPT)
                        }
                        RoundButton(stringResource(R.string.mgr_delete), danger = true) {
                            if (ListActions.sharedWithOthers(task)) {
                                confirmDelete = true
                            } else {
                                deleteInRound(task, listActions, scope) { repo.deleteTask(task.id) }
                                round = r.chose(ReviewChoice.DELETED)
                            }
                        }
                    }
                }
            }
        }

        // Undo for what the round deleted, and what was ticked in the whole task, where the tray of a list is.
        val notices = listActions?.notices?.collectAsState()?.value.orEmpty()
        UndoTray(
            items = ticks.values.filterNot { it.restoring }.map { TrayItem(it.task.id, it.task.title, it.at, it.stays) }, onUndo = { actions.undo(it) }, notices = notices, onNoticeUndo = { listActions?.undo(it) },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        if (r != null && task != null && planning) {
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
                            round = r.chose(ReviewChoice.PLANNED)
                        }
                    },
                    onDismiss = { planning = false },
                )
            }
        }
        if (r != null && task != null && confirmDelete) {
            OverTheScreen {
                DeleteSharedQuestion(
                    task,
                    onDelete = {
                        confirmDelete = false
                        deleteInRound(task, listActions, scope) { repo.deleteTask(task.id) }
                        round = r.chose(ReviewChoice.DELETED)
                    },
                    onDismiss = { confirmDelete = false },
                )
            }
        }
    }
}

/** The end of a round (`showSummary`): what was chosen how often, and the way back to the list. */
@Composable
private fun Summary(tally: ReviewTally, onBack: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Text(
        text = stringResource(R.string.mgr_done),
        style = type.title,
        fontWeight = FontWeight.SemiBold,
        color = colors.text,
        modifier = Modifier.padding(top = TickTheme.spacing.page).semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
    )
    Text(stringResource(R.string.mgr_summary, tally.planned, tally.top, tally.deleted, tally.kept), style = type.body, color = colors.muted)
    DialogButton(stringResource(R.string.mgr_back), onClick = onBack)
}
