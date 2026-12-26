package nl.detussenpartij.tick.core.tasklist

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.Positions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Something that was just done to a task and can be taken back for a moment ([stays], in ms): the line "Deleted." or
 * "Moved to Home." with Undo, as the toast of public/swipe.js.
 *
 * @property list for [Kind.MOVED] the list it went to; [from] the list it came from.
 */
@Immutable
data class Notice(val id: Long, val kind: Kind, val taskId: String, val title: String, val at: Long, val list: String? = null, val from: String? = null, val stays: Long = Ticks.UNDO_MS) {
    enum class Kind { DELETED, MOVED }
}

/**
 * What a swipe, a drag, the menu of a row or Delete in an open task does: delete (with Undo), move to a list (with Undo), pin, and put a task
 * somewhere else in its list. One for the whole app, next to [TaskActions], so Undo is still there after a rotation
 * or on the next screen; screens get it from [LocalListActions].
 *
 * Every change goes through the repository's queue: it shows at once and works without a connection. Deleting differs
 * from the web app in one point: the web app waits five seconds before it tells the server, here the delete is queued
 * at once and Undo queues a restore after it (the phone keeps a deleted task for that).
 *
 * @param autoExpire false in tests that move the clock themselves and call [expire].
 * @param undoMs how long Undo is offered, asked at every change: `undoTime`.
 */
class ListActions(
    private val repo: TickRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val autoExpire: Boolean = true,
    private val undoMs: () -> Long = { Ticks.UNDO_MS },
) {
    private val state = MutableStateFlow<List<Notice>>(emptyList())
    private var ids = 0L
    private var waker: Job? = null

    /** What can be taken back now, the oldest first. */
    val notices: StateFlow<List<Notice>> = state

    /**
     * To the trash, with its subtasks. What was still being typed in the task is saved before it goes ([after], the
     * saves that are on their way), so Undo brings that back too.
     */
    fun delete(task: Task, after: List<Job> = emptyList()): Job {
        note(Notice(next(), Notice.Kind.DELETED, task.id, task.title, clock(), stays = undoMs()))
        return scope.launch {
            after.joinAll()
            repo.deleteTask(task.id)
        }
    }

    /** To another list (its open subtasks go along). Nothing happens when it is in that list already. */
    fun move(task: Task, list: String): Job? {
        if (task.list == list) return null
        note(Notice(next(), Notice.Kind.MOVED, task.id, task.title, clock(), list = list, from = task.list, stays = undoMs()))
        return scope.launch { repo.moveToList(task.id, list) }
    }

    fun pin(id: String, pinned: Boolean): Job = scope.launch { repo.setPinned(id, pinned) }

    /** Puts the task between two neighbours of its own part of the list (see [Positions.between]). */
    fun place(id: String, prev: Double?, next: Double?): Job? {
        val position = Positions.between(prev, next) ?: return null
        return scope.launch { repo.setPosition(id, position) }
    }

    /** Takes back what the notice [id] says; nothing happens when its time is up. */
    fun undo(id: Long): Job? {
        val notice = state.value.firstOrNull { it.id == id } ?: return null
        state.update { all -> all.filter { it.id != id } }
        return scope.launch {
            when (notice.kind) {
                Notice.Kind.DELETED -> repo.restoreTask(notice.taskId)
                Notice.Kind.MOVED -> notice.from?.let { repo.moveToList(notice.taskId, it) }
            }
        }
    }

    /** Drops the notices whose time is up. Runs by itself unless `autoExpire` is false. */
    fun expire() {
        val now = clock()
        state.update { all -> all.filter { now < it.at + it.stays } }
    }

    @Synchronized private fun next(): Long = ++ids

    private fun note(notice: Notice) {
        // One line per task: a second change to the same task replaces the first.
        state.update { all -> (all.filter { it.taskId != notice.taskId } + notice).takeLast(Ticks.TRAY_MAX) }
        if (!autoExpire) return
        synchronized(this) {
            // Anew for every change: what comes last may be the first to go.
            waker?.cancel()
            waker = scope.launch {
                while (true) {
                    val first = state.value.minOfOrNull { it.at + it.stays } ?: break
                    delay((first - clock()).coerceAtLeast(0) + 20)
                    expire()
                }
            }
        }
    }

    companion object {
        /**
         * Does deleting [task] take it away from other people too (`confirmShared` in swipe.js)? Then the app asks
         * first. [parent] is the task it hangs under, when it is a subtask: the sharing is on the top-level task.
         */
        fun sharedWithOthers(task: Task, parent: Task? = null): Boolean {
            val top = if (task.parentId != null) parent ?: return false else task
            if (SHARE !in top.raw) return false
            val share = top.json.child("share") ?: return false
            val accepted = (share["members"] as? JsonArray).orEmpty().any { (it as? JsonObject)?.text("status") == "accepted" }
            return !(share.flag("mine") == true && !accepted)
        }

        private const val SHARE = "\"share\":{"
    }
}

/** The app's [ListActions]; the shell provides it. Null where rows only show (a preview): no swipe, drag or menu then. */
val LocalListActions = staticCompositionLocalOf<ListActions?> { null }
