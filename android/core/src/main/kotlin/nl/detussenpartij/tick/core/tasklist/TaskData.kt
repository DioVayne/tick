package nl.detussenpartij.tick.core.tasklist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator

/**
 * The task screens' view of the data: the repository's tasks, what was ticked a moment ago and the clock, turned into
 * rows ([TaskRows]) on a background thread. Each flow gives what the phone has at once and a new value only when the
 * screen would look different.
 *
 * @param ticks `TaskActions.ticks`.
 * @param clock the current time (ms); the rows are worked out again every minute (a time passes, the day turns).
 * @param language the language of the app's texts, for the dates.
 */
class TaskData(
    private val repo: TickRepository,
    private val ticks: Flow<Map<String, Tick>>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val language: String = "en",
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    @Volatile private var lastOpen: List<Task> = emptyList()
    private val open: Flow<List<Task>> = repo.openTasks.onEach { lastOpen = it }

    private val minutes: Flow<Long> = flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(60_000 - now % 60_000 + 50)
        }
    }

    // What all rows of a screen share: the names of the lists (their colours), the time zone, who is logged in, the minute.
    private val context: Flow<RowContext> = combine(repo.lists, repo.timeZone, repo.account, minutes) { lists, zone, account, now ->
        RowContext(TaskTimes(zone, language), now, lists.map { it.name }, (account as? AccountState.LoggedIn)?.userId)
    }

    /** The open subtasks of the task [id] as the screen last had them: what goes along when it is ticked. */
    fun openKids(id: String): List<Task> = lastOpen.filter { it.parentId == id && !it.done && !it.deleted }

    /** The rows of [TaskView.All] or of one list. */
    fun list(view: TaskView): Flow<ListModel> =
        combine(open, repo.recentlyDone, ticks, context) { open, done, ticks, c -> TaskRows.list(view, open, done, ticks, c) }.distinctUntilChanged().flowOn(work)

    fun today(): Flow<TodayModel> =
        combine(open, repo.recentlyDone, ticks, context) { open, done, ticks, c -> TaskRows.today(open, done, ticks, c) }.distinctUntilChanged().flowOn(work)

    /** What was done recently. */
    fun done(): Flow<List<RowModel>> = combine(repo.recentlyDone, context) { done, c -> TaskRows.done(done, c) }.distinctUntilChanged().flowOn(work)

    /** The numbers on the bottom bar and in the drawer. */
    fun counts(): Flow<Counts> = combine(repo.openTasks, context) { open, c -> TaskRows.counts(open, c) }.distinctUntilChanged().flowOn(work)
}

/** The thread the rows are worked out on. A screenshot test sets the calling thread, so a screen is complete at once. */
val LocalWorkDispatcher = staticCompositionLocalOf<CoroutineDispatcher> { Dispatchers.Default }

/** The [TaskData] of this screen: the app's repository and ticks, in the language the texts are shown in. */
@Composable
fun rememberTaskData(): TaskData {
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    val language = LocalConfiguration.current.locales[0].language
    return remember(repo, actions, clock, work, language) { TaskData(repo, actions.ticks, clock, language, work) }
}

/**
 * What the rows of a task screen do, wired to the app: the tick box ticks (or takes the tick back, or reopens a done
 * task), the pill opens its list with a way back, and the row opens the task when some feature draws [Dest.TASK].
 */
@Composable
fun rememberRowActions(data: TaskData, view: TaskView): RowActions {
    val actions = LocalTaskActions.current
    val nav = LocalNavigator.current
    val features = LocalFeatures.current
    val enabled = features?.enabledFlow?.collectAsState()?.value
    val opensTask = remember(enabled) { features?.destination(Dest.TASK) != null }
    return remember(data, view, actions, nav, opensTask) {
        RowActions(
            onTick = { row ->
                when {
                    row.pending -> actions.undo(row.id)
                    row.task.done -> actions.reopen(row.id)
                    else -> actions.tick(row.task, data.openKids(row.id))
                }
            },
            onOpen = if (opensTask) ({ row -> nav.open(Dest.TASK, row.id) }) else null,
            onList = if (view is TaskView.OneList) null else ({ name -> nav.open(Dest.TASKS, TaskView.OneList(name).arg) }),
        )
    }
}

/** The marks the enabled features draw on a task row. */
@Composable
fun rememberRowSlots(): RowSlots {
    val features = LocalFeatures.current ?: return RowSlots.None
    val enabled by features.enabledFlow.collectAsState()
    return remember(enabled) { enabled.mapNotNull { it.taskRowSlot }.let { if (it.isEmpty()) RowSlots.None else RowSlots(it) } }
}
