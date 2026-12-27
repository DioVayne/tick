package nl.detussenpartij.tick.core.tasklist

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task

/**
 * Ticking and Undo for every screen with tasks. One for the whole app (the app keeps it, so a tick made on Today can
 * be taken back on the list, and a rotation loses nothing); screens get it from [LocalTaskActions].
 *
 * A tick shows at once: it is in [ticks] before the database is asked, and the screens draw the open tasks with the
 * ticks on top ([Ticks.apply]). After [undoMs] the tick leaves [ticks] by itself.
 *
 * @param autoExpire false in tests that move the clock themselves and call [expire].
 * @param undoMs how long Undo is offered, asked at every tick: `undoTime`.
 */
class TaskActions(
    private val repo: TickRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val autoExpire: Boolean = true,
    private val undoMs: () -> Long = { Ticks.UNDO_MS },
) {
    private val state = MutableStateFlow<Map<String, Tick>>(emptyMap())
    private var waker: Job? = null

    /** What was ticked a moment ago, by task id, in the order of ticking. */
    val ticks: StateFlow<Map<String, Tick>> = state

    private val justTicked = MutableSharedFlow<Task>(extraBufferCapacity = 8)

    /** Every tick of an open task, the moment it is made (not an Undo, not a reopen): what the celebration follows. */
    val ticked: SharedFlow<Task> = justTicked

    /**
     * Ticks [task] as it stands on the screen now; [kids] are its open subtasks (they go along with a plain task).
     * Returns the job that tells the database (tests wait for it).
     */
    fun tick(task: Task, kids: List<Task> = emptyList()): Job? {
        if (task.done || task.deleted) return null
        val tick = Tick(task, kids, clock(), Ticks.kindOf(task), stays = undoMs())
        state.update { (it - task.id) + (task.id to tick) }
        justTicked.tryEmit(task)
        wake()
        return scope.launch {
            // The time on the screen goes along: a repeating task that a sync just moved on is not ticked again.
            val ticked = repo.setDone(task.id, task.repeat?.at)
            // Nothing happened (on someone else's name, logged out meanwhile): the task is not ticked after all.
            val after = repo.task(task.id)
            if (!ticked || after == null || after.deleted || (!after.done && after.raw == task.raw)) {
                state.update { if (it[task.id] === tick) it - task.id else it }
                return@launch
            }
            // Where it moved on to, for the moment between a tap on Undo and the database (the tick may be on its way back already).
            val next = after.repeat?.at?.takeIf { tick.kind == TickKind.Repeat && it != task.repeat?.at } ?: return@launch
            state.update { all -> all[task.id]?.takeIf { it.task === task && it.at == tick.at }?.let { all + (task.id to it.copy(movedTo = next)) } ?: all }
        }
    }

    /** Takes back the tick of the task [id]; nothing happens when its time is up. The task is back on the screen at once. */
    fun undo(id: String): Job? {
        val now = clock()
        var found = false
        state.update { all ->
            val t = all[id]?.takeIf { !it.restoring }
            found = t != null
            if (t == null) all else all + (id to t.copy(restoringSince = now))
        }
        if (!found) return null
        wake()
        return scope.launch { repo.undoDone(id) }
    }

    /**
     * A new task (see `TickRepository.addTask`). Here and not in the screen, so the task is also saved when the sheet
     * it was typed in closes at the same moment.
     */
    fun add(title: String, list: String, remindAt: java.time.Instant? = null): Job = scope.launch { repo.addTask(title, list, remindAt) }

    /** The user opens a task to look at it. */
    fun opened(): Job = scope.launch { repo.taskOpened() }

    /** Opens a task that is done again (the Completed screen). */
    fun reopen(id: String): Job = scope.launch { repo.undoDone(id) }

    /** Opens a done task again that a search found on the server: the phone may not have it yet. */
    fun reopen(found: Task): Job = scope.launch { repo.undoDone(found) }

    /** Drops the ticks whose time is up. Runs by itself unless `autoExpire` is false. */
    fun expire() = state.update { Ticks.expire(it, clock()) }

    private fun wake() {
        if (!autoExpire) return
        synchronized(this) {
            // Anew for every change: what comes last may be the first to go.
            waker?.cancel()
            waker = scope.launch {
                while (true) {
                    val next = Ticks.nextExpiry(state.value) ?: break
                    delay((next - clock()).coerceAtLeast(0) + 20)
                    expire()
                }
            }
        }
    }
}

/** The app's [TaskActions]; the shell provides it. */
val LocalTaskActions = staticCompositionLocalOf<TaskActions> { error("no TaskActions: the shell provides it") }

/** The clock the screens read (ms); a screenshot test sets a fixed one. */
val LocalClock = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/**
 * The texts of a task row and the tray, as string resources of the app (`:core` has no texts of its own: they come
 * from public/i18n.js into the app module). The shell provides them through [LocalTaskTexts].
 */
@Immutable
class TaskTexts(
    /** "Complete: {title}" (render.check_named). */
    @param:StringRes val check: Int,
    /** "Undo: {title}" (render.undo_named). */
    @param:StringRes val undoNamed: Int,
    /** "Reopen: {title}" (render.reopen_named). */
    @param:StringRes val reopenNamed: Int,
    /** The word on the Undo button (render.cancel). */
    @param:StringRes val undo: Int,
    /** "+{n} done" (render.more_done). */
    @param:StringRes val moreDone: Int,
    /** "overdue" after a time (today.late_short). */
    @param:StringRes val late: Int,
    /** "Subtasks done: {done} of {total}" (render.subs_progress). */
    @param:StringRes val subsProgress: Int,
    @param:StringRes val pinned: Int,
    /** "For today": the star (today.star). */
    @param:StringRes val star: Int,
    /** "Open list {list}" (render.open_list). */
    @param:StringRes val openList: Int,
    @param:StringRes val repeats: Int,
    /** "from {when}": the time of a task that still waits for its other conditions (condall.wait_from); 0 for none. */
    @param:StringRes val waitFrom: Int = 0,
    /** "waiting for {place}" (condall.wait_place); 0 for none. */
    @param:StringRes val waitPlace: Int = 0,
    /** "waiting for trigger": a waiting task without a place (condall.wait_trigger); 0 for none. */
    @param:StringRes val waitTrigger: Int = 0,
    /** "{name} +{n}": a task with more places (places.and_more); 0 for none. */
    @param:StringRes val placeMore: Int = 0,
)

val LocalTaskTexts = staticCompositionLocalOf<TaskTexts> { error("no TaskTexts: the shell provides them") }
