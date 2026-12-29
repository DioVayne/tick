package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.logic.TextCut
import java.time.Instant
import kotlin.coroutines.CoroutineContext

/**
 * The changes the composer and the detail panel make to tasks, each with exactly the fields the web app sends for it
 * (`save(update(id, {…}))` in public/detail.js, `duplicateTask` and `addSubtask` in public/store.js). Every change
 * goes through the repository: it shows at once, also offline, and is sent when there is a connection.
 *
 * The work runs in [scope], which outlives the screen: a change made just before a screen closes (Save, then back)
 * is not lost.
 */
class TaskEdits(
    private val repo: TickRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Sends one group of fields of [task]. */
    fun send(task: Task, fields: JsonObject): Job = scope.launch { repo.editTask(task.id, fields) }

    /**
     * The title as it was typed: line breaks become spaces, at most 500 characters. Nothing is sent for an empty
     * title (the old one stays) or one that did not change.
     */
    fun title(task: Task, typed: String): Job? {
        val title = cleanTitle(typed)
        if (title.isEmpty() || title == task.title) return null
        return send(task, buildJsonObject { put("title", title) })
    }

    /** The notes; nothing is sent when they did not change, unless [task] is known to be behind ([always]). */
    fun description(task: Task, text: String, always: Boolean = false): Job? {
        if (!always && text == task.description) return null
        return send(task, buildJsonObject { put("description", text) })
    }

    /** A new reminder, or with null none. For a repeating task this moves only this one time (the server's rule). */
    fun remind(task: Task, at: Instant?): Job = send(task, buildJsonObject { put("remind_at", at?.let { IsoTime.format(it) }) })

    /** "Remind me in 1 hour": an hour from now. */
    fun snoozeHour(task: Task): Job = scope.launch { repo.snooze(task.id, 60) }

    /** A new rhythm, or with null none. */
    fun repeat(task: Task, rule: String?): Job = send(task, buildJsonObject { put("repeat", rule) })

    /** Another list; open subtasks move along (the repository and the server do that). */
    fun list(task: Task, name: String): Job? {
        if (name == task.list) return null
        return send(task, buildJsonObject { put("list", name) })
    }

    /** Pinned to the top of its list, or loose again. */
    fun pin(task: Task): Job = send(task, buildJsonObject { put("pinned", !task.pinned) })

    /** A field a line of a feature sets (`location`, …). */
    fun field(task: Task, field: String, value: JsonElement?): Job = send(task, JsonObject(mapOf(field to (value ?: JsonNull))))

    /** Fields a line of a feature sets together, in one change. */
    fun fields(task: Task, all: Map<String, JsonElement?>): Job = send(task, JsonObject(all.mapValues { it.value ?: JsonNull }))

    /** A new subtask at the bottom of [parent]; null when there is nothing to add. */
    fun addSubtask(parent: Task, typed: String): Job? {
        val title = cleanTitle(typed)
        if (title.isEmpty()) return null
        return scope.launch { repo.addTask(title, parentId = parent.id) }
    }

    /**
     * New subtasks at the bottom of [parent], in this order. [onAdded] gets the ids of those that are there, also when
     * the screen closed meanwhile; none when the task itself is gone.
     */
    fun addSubtasks(parent: Task, titles: List<String>, onAdded: (List<String>) -> Unit): Job =
        scope.launch { onAdded(titles.mapNotNull { title -> cleanTitle(title).takeIf { it.isNotEmpty() }?.let { repo.addTask(it, parentId = parent.id) } }) }

    /**
     * What Save of the composer made: the task, then its subtasks under it. [onAdded] gets the id of the task; that is
     * where the composer runs what features do with a new task ([AfterCreates]; [NewTask.later] is stored with the task). [draft]: the
     * composer's draft it was made of, which goes in the same step ([DraftKeeper.saving]).
     */
    fun add(task: NewTask, draft: DraftKeeper.Saving? = null, onAdded: (id: String) -> Unit = {}): Job = scope.launch {
        // What a line of a feature kept for after (`@…`) is not a field of the task: the composer took those out of
        // `more` already; a caller that left one in does not send it either.
        val more = if (task.more.keys.none { it.startsWith(AfterCreates.PREFIX) }) task.more else JsonObject(task.more.filterKeys { !it.startsWith(AfterCreates.PREFIX) })
        val id = repo.addTask(task.title, task.list, task.remind, more = more, subtasks = task.subtasks, draft = draft != null, later = task.later) ?: return@launch
        onAdded(id)
    }.also { job -> if (draft != null) job.invokeOnCompletion { draft.over() } }

    /**
     * A copy of [task] on top of its list, with its notes, rhythm, place and all its subtasks ([kids], open and
     * completed, in their order), all open again. The reminder comes along when the task repeats or the time is
     * still to come: a time that has gone by would make the copy late at once. As `duplicateTask` in store.js.
     */
    fun duplicate(task: Task, kids: List<Task>, onAdded: (id: String) -> Unit = {}): Job = scope.launch {
        val remind = task.remindAt?.takeIf { task.repeat != null || it.toEpochMilli() > clock() }
        val more = buildJsonObject {
            put("description", task.description)
            task.repeat?.let { put("repeat", it.rule) }
            task.json["location"]?.takeIf { it !is JsonNull }?.let { put("location", it) }
        }
        // In one step, unlike the web app: an app that is ended just after the tap would leave a copy without some of them.
        val id = repo.addTask(task.title, task.list, remind, more = more, subtasks = kids.sortedBy { it.position }.map { it.title }) ?: return@launch
        onAdded(id)
    }

    /** To the trash, with its subtasks, without Undo: only where the app has no `ListActions` (a preview). */
    fun delete(task: Task): Job = scope.launch { repo.deleteTask(task.id) }

    companion object {
        /** A title as the web app saves it (`commitTitle` in detail.js). */
        fun cleanTitle(typed: String): String = TextCut.to(typed.replace(Regex("\\s*\\n\\s*"), " ").trim(), ComposerRules.MAX_TITLE)
    }
}

/** Where the changes of a task run by default: for as long as the app does, so none is lost with its screen. */
private val AppEditScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** The scope of [TaskEdits]; a test puts its own here. */
val LocalEditScope = staticCompositionLocalOf<CoroutineScope> { AppEditScope }

/**
 * The screens in [content] work for the login that is there now: what they start in [LocalEditScope] is pinned to it
 * ([SessionMark]), so it does nothing for whoever logs in later, however long it goes on after its screen closed. Where
 * the screens for somebody who is logged in begin.
 */
@Composable
fun ForLogin(content: @Composable () -> Unit) {
    val sessions = LocalRepository.current.sessions
    val mark = sessions.peek()
    val scope = LocalEditScope.current
    CompositionLocalProvider(LocalEditScope provides remember(scope, mark) { if (mark == null) scope else LoginScope(scope, sessions, mark) }, content = content)
}

/**
 * [app] for the login of [mark]. Looked at when something starts, not when the screen was drawn: the same person can
 * have logged in again under a screen that stayed (from a pairing link, with the app behind it), and it goes on for them.
 */
internal class LoginScope(val app: CoroutineScope, private val sessions: Sessions, private val mark: SessionMark) : CoroutineScope {
    override val coroutineContext: CoroutineContext get() = app.coroutineContext + if (mark.live) mark else sessions.again(mark)
}

/** The [TaskEdits] of the app's repository. */
@Composable
fun rememberTaskEdits(): TaskEdits {
    val repo = LocalRepository.current
    val scope = LocalEditScope.current
    val clock = LocalClock.current
    return remember(repo, scope, clock) { TaskEdits(repo, scope, clock) }
}
