package nl.detussenpartij.tick.core.taskedit

import kotlinx.coroutines.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import androidx.compose.runtime.Composable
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.LocalClock
import java.time.Instant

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
    private val context: Context? = null,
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

    /** The notes; nothing is sent when they did not change. */
    fun description(task: Task, text: String): Job? {
        if (text == task.description) return null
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

    /** A new subtask at the bottom of [parent]; null when there is nothing to add. */
    fun addSubtask(parent: Task, typed: String): Job? {
        val title = cleanTitle(typed)
        if (title.isEmpty()) return null
        return scope.launch { repo.addTask(title, parentId = parent.id) }
    }

    /** What Save of the composer made: the task, then its subtasks under it. [onAdded] gets the id of the task. */
    fun add(task: NewTask, onAdded: (id: String) -> Unit = {}): Job = scope.launch {
        // What a line of a feature put aside for after (`@…`, see [NewTaskHooks]) is not a field of the task. The
        // composer already took those out of `more` and kept them in [NewTask.later] (for [AfterCreates], the other
        // way a feature acts on a new task); a caller that left them in `more` is covered too.
        val inMore = task.more.filterKeys { it.startsWith(NewTaskHooks.ASIDE) }
        val aside = inMore + task.later
        val id = repo.addTask(task.title, task.list, task.remind, more = if (inMore.isEmpty()) task.more else JsonObject(task.more - inMore.keys)) ?: return@launch
        for (sub in task.subtasks) repo.addTask(sub, parentId = id)
        onAdded(id)
        if (aside.isNotEmpty()) NewTaskHooks.run(NewTaskEvent(context, repo, id, task.title, JsonObject(aside)))
    }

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
        val id = repo.addTask(task.title, task.list, remind, more = more) ?: return@launch
        for (kid in kids.sortedBy { it.position }) repo.addTask(kid.title, parentId = id)
        onAdded(id)
    }

    /** To the trash, with its subtasks. */
    fun delete(task: Task): Job = scope.launch { repo.deleteTask(task.id) }

    companion object {
        /** A title as the web app saves it (`commitTitle` in detail.js). */
        fun cleanTitle(typed: String): String = typed.replace(Regex("\\s*\\n\\s*"), " ").trim().take(ComposerRules.MAX_TITLE)
    }
}

/** Where the changes of a task run by default: for as long as the app does, so none is lost with its screen. */
private val AppEditScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** The scope of [TaskEdits]; a test puts its own here. */
val LocalEditScope = staticCompositionLocalOf<CoroutineScope> { AppEditScope }

/** The [TaskEdits] of the app's repository. */
@Composable
fun rememberTaskEdits(): TaskEdits {
    val repo = LocalRepository.current
    val scope = LocalEditScope.current
    val clock = LocalClock.current
    val context = LocalContext.current.applicationContext
    return remember(repo, scope, clock, context) { TaskEdits(repo, scope, context, clock) }
}

/**
 * A task the composer has just made, with what lines of features put aside for this moment.
 *
 * @property context the application, for a short message over the screen; null in a test without one.
 * @property aside the fields of the composer whose name starts with [NewTaskHooks.ASIDE], by that name.
 */
class NewTaskEvent(val context: Context?, val repo: TickRepository, val taskId: String, val title: String, val aside: JsonObject)

/**
 * Work that features hang on a new task of the composer, for what can only happen once the task exists (sharing it:
 * the server must know the task first). A line of a feature puts what it needs under a field name that starts with
 * [ASIDE] (`LocalTimelineScope.put("@share", …)`): such a field is never sent with the task, it is kept in the draft
 * like every other field, and every hook gets it once the task was made.
 *
 * The list is static, as `SyncHooks`: a feature adds its hook when the app's list of features is made. A hook that
 * throws does not stop the others.
 *
 * There is a second way to the same moment, [AfterCreate] (a feature's object implements it; it first waits for a
 * round with the server). Both use the same `@` and both run; a hook only reads its own field. To be made one.
 */
object NewTaskHooks {
    const val ASIDE = "@"

    val afterAdd = CopyOnWriteArrayList<suspend (NewTaskEvent) -> Unit>()

    internal suspend fun run(event: NewTaskEvent) {
        for (hook in afterAdd) {
            try {
                hook(event)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // one feature's trouble: the task is there, the others go on
            }
        }
    }
}
