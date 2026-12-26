package nl.detussenpartij.tick.core.tasklist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

    /** A search from [view] for what is typed ([query]), with the done tasks the server found ([hits]). */
    fun search(view: TaskView, query: Flow<String>, hits: Flow<DoneHits>): Flow<SearchModel> {
        val asked = combine(query, hits) { q, h -> TaskSearch.needle(q) to h }
        return combine(open, repo.recentlyDone, ticks, context, asked) { open, done, ticks, c, (needle, h) -> TaskRows.search(view, open, done, ticks, h, needle, c) }
            .distinctUntilChanged().flowOn(work)
    }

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
 * A swipe, a drag and the row's menu go to the app's [ListActions] (not on Completed); dragging to another place only
 * when [sortable]: on all tasks and in a list, as in the web app.
 */
@Composable
fun rememberRowActions(data: TaskData, view: TaskView, sortable: Boolean = view == TaskView.All || view is TaskView.OneList): RowActions {
    val actions = LocalTaskActions.current
    val nav = LocalNavigator.current
    val features = LocalFeatures.current
    val enabled = features?.enabledFlow?.collectAsState()?.value
    val opensTask = remember(enabled) { features?.destination(Dest.TASK) != null }
    val picksList = remember(enabled) { features?.destination(Dest.PICK_LIST) != null }
    val more = LocalListActions.current
    return remember(data, view, actions, nav, opensTask, picksList, more, sortable) {
        RowActions(
            onTick = { row ->
                when {
                    row.pending -> actions.undo(row.id)
                    row.task.done -> actions.reopen(row.task)
                    else -> actions.tick(row.task, data.openKids(row.id))
                }
            },
            onOpen = if (opensTask) ({ row ->
                actions.opened()
                nav.open(Dest.TASK, row.id)
            }) else null,
            onList = if (view is TaskView.OneList) null else ({ name -> nav.open(Dest.TASKS, TaskView.OneList(name).arg) }),
            more = if (more == null || view == TaskView.Done) null else MoreActions(
                onDelete = { row -> more.delete(row.task) },
                onMove = if (picksList) ({ row -> nav.open(Dest.PICK_LIST, row.id) }) else null,
                onPin = { row, pinned -> more.pin(row.id, pinned) },
                // The order of a list is its own; Today sorts by time and a search shows a part.
                onPlace = if (sortable) ({ id, prev, next -> more.place(id, prev, next) }) else null,
            ),
        )
    }
}

/** The marks the enabled features draw on a task row, in the order of the line under the title. */
@Composable
fun rememberRowSlots(): RowSlots {
    val features = LocalFeatures.current ?: return RowSlots.None
    val enabled by features.enabledFlow.collectAsState()
    return remember(enabled) { enabled.mapNotNull { it.taskRowSlot }.sortedBy { it.order }.let { if (it.isEmpty()) RowSlots.None else RowSlots(it) } }
}

/** The buttons of the enabled features where a new task starts (`Feature.addButton`). */
@Composable
fun rememberAddButtons(): List<@Composable (list: String) -> Unit> {
    val features = LocalFeatures.current ?: return emptyList()
    val enabled by features.enabledFlow.collectAsState()
    return remember(enabled) { enabled.mapNotNull { it.addButton } }
}

/**
 * What the enabled features draw above and under the rows of the task screen [view]. Ask for it before the tasks are
 * there: what the parts have to look up ([ListPart.known]) is then read beside them, and the screen draws its list when
 * [ListParts.known] says so. A part that takes longer than [PARTS_MS] is not waited for.
 */
@Composable
fun rememberListParts(view: TaskView): ListParts {
    val features = LocalFeatures.current ?: return ListParts.None
    val enabled by features.enabledFlow.collectAsState()
    // By the text: a view that says the same can be another object, and new parts would have to look everything up again.
    val arg = view.arg
    val parts = remember(enabled, arg) {
        val parts = enabled.flatMap { it.listParts() }.sortedBy { it.order }
        if (parts.isEmpty()) ListParts.None else ListParts(arg, parts.filter { it.above }, parts.filter { !it.above })
    }
    var known = true
    for (part in parts.above) key(part) { if (part.known?.invoke() == false) known = false }
    // Once it is on the screen a list stays there, also when a feature is switched on and its part still has to look.
    var ready by remember { mutableStateOf(false) }
    if (known && !ready) ready = true
    LaunchedEffect(Unit) {
        delay(PARTS_MS)
        ready = true
    }
    return remember(parts, ready) { ListParts(parts.view, parts.above, parts.below, ready) }
}

/** The longest a list waits for the bars above it, in ms from the moment it is opened. */
private const val PARTS_MS = 250L
