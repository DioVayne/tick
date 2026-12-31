package nl.detussenpartij.tick.core.store

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text

/** The kinds of change the outbox can hold. [key] is how the kind is stored. */
enum class OpType(val key: String) {
    /** A new task: `POST /api/tasks` with the id made on this phone. */
    CREATE("create"),

    /** A change to a task, ticking and reopening included: `PATCH /api/tasks/:id`. */
    UPDATE("update"),

    /** To the trash: `DELETE /api/tasks/:id`. */
    DELETE("delete"),

    /** Back from the trash: `POST /api/tasks/:id/restore`. */
    RESTORE("restore"),

    /** Looked at in a round of Tidy up, which sets the task aside for a while: `POST /api/tasks/:id/reviewed`. */
    REVIEWED("reviewed"),

    /** A new, still empty list: `POST /api/lists` with `{name}`. The list ops have no task: `taskId` is empty. */
    LIST_CREATE("list-create"),

    /** A list under another name, or merged into the list that has that name: `POST /api/lists/rename` with `{from, to}`. */
    LIST_RENAME("list-rename"),

    /** A list removed: `POST /api/lists/delete` with `{name, tasks}`; its tasks go to Inbox (`inbox`) or to the trash (`delete`). */
    LIST_DELETE("list-delete");

    /** A change to a list, not to one task. */
    val isList: Boolean get() = this == LIST_CREATE || this == LIST_RENAME || this == LIST_DELETE

    /** A change that can put a task in a list. */
    val isTaskInList: Boolean get() = this == CREATE || this == UPDATE

    companion object {
        fun of(key: String): OpType = entries.firstOrNull { it.key == key } ?: UPDATE
    }
}

/**
 * Why a change was set aside: the server refused it ([status] 4xx, with its i18n [key] and [message]), or kept failing
 * on it while the rest worked ([status] 5xx). [at] is when.
 */
data class Aside(val status: Int, val key: String?, val message: String?, val at: Long, val vars: Map<String, String> = emptyMap())

/**
 * One change waiting to go to the server.
 *
 * @property seq its place in the queue, given by the store and never reused; also the number in `x-tick-op`.
 * @property body the JSON for the server: the whole `POST` body of a new task, the changed fields of an update.
 * @property at when the change was made on this phone (ms); the server lets the newest change win per field.
 * @property title the task's title, for a message about this change.
 * @property task for a new task: the task's JSON as the phone shows it until the server has it. For the undo of a tick
 *   of a repeating task: what the task goes back to ([nl.detussenpartij.tick.core.sync.RepeatStep]). Never sent.
 * @property attempts how often the server answered this change with an error (no connection does not count).
 * @property firstFailAt when the first of those errors came.
 * @property aside set when the change left the queue without being sent; see [Aside].
 */
data class OutboxOp(
    val seq: Long = 0,
    val type: OpType,
    val taskId: String,
    val body: String = "{}",
    val at: Long,
    val title: String = "",
    val task: String? = null,
    val attempts: Int = 0,
    val firstFailAt: Long? = null,
    val aside: Aside? = null,
) {
    /** [body] as JSON (an empty object when it cannot be read). */
    val bodyJson: JsonObject by lazy(LazyThreadSafetyMode.PUBLICATION) {
        try {
            TickJson.parseToJsonElement(body) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: JsonObject(emptyMap())
    }

    /** For a new subtask: the task it hangs under. */
    val parentId: String? get() = if (type == OpType.CREATE) bodyJson.text("parent_id") else null

    /** Still waiting to be sent. */
    val waiting: Boolean get() = aside == null
}

/** Names of the rows in the key/value table. */
object Meta {
    /** `<address>|<user id>`: whose data this database holds. */
    const val OWNER = "owner"

    /** The id of this database for `x-tick-op`; a wiped database gets a new one (its sequence numbers start again). */
    const val DEVICE = "device"

    /** When the last successful fetch of the open tasks finished (ms). */
    const val LAST_SYNC = "lastSync"

    /** When the first of those since the login (since the database was emptied) finished (ms). */
    const val FIRST_SYNC = "firstSync"

    /** The server's answer to `GET /api/config`, and when it was fetched (ms). */
    const val CONFIG = "config"
    const val CONFIG_AT = "configAt"

    /** "1" when this Tick has the map without a login, "0" when it has not: [nl.detussenpartij.tick.core.places.OpenMap]. */
    const val OPEN_MAP = "openMap"

    /** The object inside `/config.js`. */
    const val WEB_CONFIG = "webConfig"

    /** The server's time zone setting, e.g. `Europe/Amsterdam`. */
    const val ZONE = "zone"

    /** Changes that did not do what the person asked and that nobody was told about yet ([nl.detussenpartij.tick.core.sync.ListTaken]), a JSON array. */
    const val LIST_TAKEN = "listTaken"

    /** Whether this account ever had a task: [nl.detussenpartij.tick.core.data.FirstUse]. */
    const val FIRST_USE = "firstUse"

    /** What the repeating tasks ticked here a moment ago go back to on an undo ([nl.detussenpartij.tick.core.sync.RepeatStep]), a JSON object by task id. */
    const val STEPS = "steps"

    /** "1" while the screen may show a change the server refused: the next round fetches everything. */
    const val RESYNC = "resync"

    /** The push address this account registered with the server, and when: address, kind, app, language, day and the public key for pushes, a line each. */
    const val PUSH = "push"

    /** What the server said no to for good (`err.invalid_fcm_token`), written as [PUSH]: not asked again until something in it changes. */
    const val PUSH_REFUSED = "pushRefused"

    /** The task that is being made and was not saved yet, with whose it is: [nl.detussenpartij.tick.core.taskedit.StoredDraft]. */
    const val DRAFT = "draft"

    /** What was chosen for new tasks and is a call of its own, until the server has it: [nl.detussenpartij.tick.core.taskedit.LaterChoices]. */
    const val LATER = "later"

    /**
     * Of those, what could not be done, until the person takes it away: [nl.detussenpartij.tick.core.taskedit.LaterRefused].
     * A name of its own, so an older version of the app that is put back does not take it for something to send.
     */
    const val LATER_REFUSED = "laterRefused"

    /** What was taken over from the app before this one: [nl.detussenpartij.tick.core.takeover.OldApp.Left]. */
    const val TAKEN = "taken"

    /** What stays when the server ended the login: whose it is, the id its numbers belong to, what the person was typing, and what goes with the tasks that were not sent. */
    val STAYS = listOf(OWNER, DEVICE, DRAFT, LATER, LATER_REFUSED)
}

/**
 * Everything the app keeps on the phone: tasks, lists, the outbox and a few named values. The Room database in the
 * app, [MemoryStore] in tests.
 *
 * The flows are for the screens: each gives its current value at once, and a new one only when that value really
 * changed. Everything else goes through [read] and [write], whose block runs on a background thread; all changes in
 * one [write] happen together or not at all.
 */
interface LocalStore {
    /** Open tasks that are not in the trash, subtasks included: pinned first, then by position (the server's order). */
    fun openTasks(): Flow<List<Task>>

    /** Done tasks that are not in the trash, newest first. */
    fun doneTasks(): Flow<List<Task>>

    /** The lists as the server gave them last. */
    fun lists(): Flow<List<TaskList>>

    /** Every change in the outbox, oldest first, those set aside included. */
    fun outbox(): Flow<List<OutboxOp>>

    /** The named value [key] (see [Meta]), or null. */
    fun meta(key: String): Flow<String?>

    suspend fun <T> read(block: (StoreTx) -> T): T

    /**
     * Changes something for the login of [mark], and only while that login is there: this is looked at inside the
     * transaction, and a login that ends empties the store only after every write that was under way. Null: it was
     * over, and nothing happened.
     */
    suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T?

    /**
     * Runs [then] when the phone holds at most [unsent] changes that were not sent (waiting or set aside); false and
     * nothing happens when it holds more. Counted after every write that was under way, and no write comes in between.
     */
    suspend fun ifUnsentAtMost(unsent: Int, then: () -> Unit): Boolean

    /**
     * Removes everything: another account logs in, or this one logged out. When the outbox holds more than [atMost]
     * changes (waiting or set aside) nothing happens and this is false: nobody agreed to losing that many. [owner] is
     * whose store it is from now on ([Meta.OWNER]), in the same step.
     */
    suspend fun wipe(atMost: Int = Int.MAX_VALUE, owner: String? = null): Boolean

    /**
     * The server ended the login (nobody chose to log out): the tasks, the lists and every stored answer go, but the
     * outbox stays, with whose it is ([Meta.OWNER]) and the id its numbers belong to ([Meta.DEVICE]), and so does the
     * task that was being made ([Meta.DRAFT]). The same person logging in again sends it after all, and goes on with it.
     */
    suspend fun wipeButUnsent()
}

/** The tasks, as the rules for local changes see them. */
interface TaskTable {
    /** The task with this id, also when it is done or in the trash. */
    fun task(id: String): Task?

    /** The subtasks of [parentId], in any state. */
    fun kids(parentId: String): List<Task>

    /** Every task the phone knows. */
    fun allTasks(): List<Task>

    /** Adds [task] or replaces the one with its id. */
    fun putTask(task: Task)

    fun removeTask(id: String)
}

/** The store inside one [LocalStore.read] or [LocalStore.write]. Not for use after the block returned. */
interface StoreTx : TaskTable {
    fun lists(): List<TaskList>

    fun replaceLists(lists: List<TaskList>)

    /** The outbox, oldest first. */
    fun ops(): List<OutboxOp>

    /** Puts [op] at the end of the outbox; the result has its [OutboxOp.seq]. */
    fun addOp(op: OutboxOp): OutboxOp

    /** Writes [op] back, only when it is still in the outbox; false when it was sent or dropped meanwhile. */
    fun updateOp(op: OutboxOp): Boolean

    fun removeOp(seq: Long)

    fun meta(key: String): String?

    /** Sets the named value, or removes it with null. */
    fun setMeta(key: String, value: String?)
}

/** [TaskTable] over a plain map: for working out a new state before writing it. */
class MapTable(val tasks: MutableMap<String, Task> = LinkedHashMap()) : TaskTable {
    override fun task(id: String): Task? = tasks[id]
    override fun kids(parentId: String): List<Task> = tasks.values.filter { it.parentId == parentId }
    override fun allTasks(): List<Task> = tasks.values.toList()
    override fun putTask(task: Task) {
        tasks[task.id] = task
    }

    override fun removeTask(id: String) {
        tasks.remove(id)
    }
}

/** The order of open tasks, as the server sorts them (`byPin`): pinned first, then position; the id settles ties. */
val OPEN_ORDER: Comparator<Task> = compareByDescending<Task> { it.pinned }.thenBy { it.position }.thenBy { it.id }

/** The order of done tasks: newest first; the id settles ties. */
val DONE_ORDER: Comparator<Task> = compareByDescending<Task> { it.doneAt?.toEpochMilli() ?: 0L }.thenBy { it.id }
