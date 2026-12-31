package nl.detussenpartij.tick.core.store.room

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.store.Aside
import nl.detussenpartij.tick.core.store.DONE_ORDER
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OPEN_ORDER
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap

/**
 * [LocalStore] in the Room database. [database] is asked for on first use, on a background thread, so making a
 * RoomStore costs nothing at app start.
 *
 * Many screens, bars and features follow the same tasks. Each thing the store holds is therefore a [SharedRead]: read
 * once after a change, whoever looks, and given on only when it differs from the last one, so a sync that changed
 * nothing does not redraw a screen. Every change goes through [transaction], which says what it touched.
 *
 * Every text here may be larger than Android hands over in one piece: a read goes through [BigRows].
 */
class RoomStore(private val io: CoroutineDispatcher = Dispatchers.IO, database: () -> TickDatabase) : LocalStore {
    private val db: TickDatabase by lazy(database)
    private val big by lazy { BigRows(db) }

    private val open = SharedRead<List<Task>>(io) { before -> tasks(big.orInPieces({ db.tasks().open() }) { big.tasks(OPEN) }, OPEN_ORDER, before) }
    private val done = SharedRead<List<Task>>(io) { before -> tasks(big.orInPieces({ db.tasks().done() }) { big.tasks(DONE) }, DONE_ORDER, before) }
    private val lists = SharedRead<List<TaskList>>(io) { db.lists().all().mapNotNull(::list) }
    private val outbox = SharedRead<List<OutboxOp>>(io) { big.orInPieces({ db.outbox().all() }) { big.outbox() }.map(::op) }
    private val named = ConcurrentHashMap<String, SharedRead<String?>>()

    private fun named(key: String) = named.getOrPut(key) { SharedRead<String?>(io) { big.orInPieces({ db.meta().get(key) }) { big.meta(key) } } }

    private fun all(): List<SharedRead<*>> = listOf(open, done, lists, outbox) + named.values

    override fun openTasks(): Flow<List<Task>> = open.flow

    override fun doneTasks(): Flow<List<Task>> = done.flow

    override fun lists(): Flow<List<TaskList>> = lists.flow

    override fun outbox(): Flow<List<OutboxOp>> = outbox.flow

    override fun meta(key: String): Flow<String?> = named(key).flow

    override suspend fun <T> read(block: (StoreTx) -> T): T = withContext(io) { transaction(block) }

    /** [read], on the thread that asks: for the takeover, while the database is opened and nobody else has it yet. */
    internal fun <T> now(block: (StoreTx) -> T): T = transaction(block)

    override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? =
        withContext(io) { transaction { tx -> if (mark.live) block(tx) else null } }

    // A transaction of the kind that writes, although nothing changes: it waits its turn behind the writes under way.
    override suspend fun ifUnsentAtMost(unsent: Int, then: () -> Unit): Boolean =
        withContext(io) { transaction { (db.outbox().count() <= unsent).also { if (it) then() } } }

    override suspend fun wipe(atMost: Int, owner: String?): Boolean = empty { tx ->
        if (db.outbox().count() > atMost) return@empty false
        clear()
        if (owner != null) tx.setMeta(Meta.OWNER, owner)
        true
    }

    override suspend fun wipeButUnsent() {
        empty {
            clearButUnsent()
            true
        }
    }

    /** [wipe] and [wipeButUnsent] themselves, inside a transaction: also for the takeover ([now]). */
    internal fun clear() {
        db.tasks().clear()
        db.lists().clear()
        db.outbox().clear()
        db.meta().clear()
    }

    internal fun clearButUnsent() {
        db.tasks().clear()
        db.lists().clear()
        db.meta().clearBut(Meta.STAYS)
    }

    /** [work] empties the store (true): what was read before is no longer given to anybody, and leaves the memory. */
    private suspend fun empty(work: (StoreTx) -> Boolean): Boolean = withContext(io) {
        transaction(work).also { emptied ->
            // Asked for after the transaction: also what somebody began to follow while it ran.
            val all = if (emptied) all() else emptyList()
            all.forEach { it.changed() }
            all.forEach { it.forget() }
        }
    }

    /** Closes the database file (tests). */
    fun close() = db.close()

    /** [work] in one transaction. What it wrote is read again by who follows that, once it is really in the database. */
    private fun <T> transaction(work: (Tx) -> T): T {
        val tx = Tx()
        return db.runInTransaction(Callable { work(tx) }).also { tx.touched.forEach { it.changed() } }
    }

    private inner class Tx : StoreTx {
        /** What this transaction wrote to. */
        val touched = HashSet<SharedRead<*>>()

        override fun task(id: String): Task? = big.orInPieces({ db.tasks().raw(id) }) { big.tasks("id = ?", id).firstOrNull() }?.let(Task::fromRaw)
        override fun kids(parentId: String): List<Task> = big.orInPieces({ db.tasks().kids(parentId) }) { big.tasks("parentId = ?", parentId) }.mapNotNull(Task::fromRaw)
        override fun allTasks(): List<Task> = big.orInPieces({ db.tasks().all() }) { big.tasks() }.mapNotNull(Task::fromRaw)
        override fun putTask(task: Task) = db.tasks().put(row(task)).also { touched += listOf(open, done) }
        override fun removeTask(id: String) = db.tasks().remove(id).also { touched += listOf(open, done) }

        override fun lists(): List<TaskList> = db.lists().all().mapNotNull(::list)
        override fun replaceLists(lists: List<TaskList>) {
            db.lists().clear()
            db.lists().put(lists.mapIndexed { i, l -> ListRow(l.name, i, l.raw.ifEmpty { TaskList.toJson(l).toString() }) })
            touched += this@RoomStore.lists
        }

        override fun ops(): List<OutboxOp> = big.orInPieces({ db.outbox().all() }) { big.outbox() }.map(::op)
        override fun addOp(op: OutboxOp): OutboxOp = op.copy(seq = db.outbox().add(row(op.copy(seq = 0)))).also { touched += outbox }
        override fun updateOp(op: OutboxOp): Boolean = (db.outbox().update(row(op)) > 0).also { touched += outbox }
        override fun removeOp(seq: Long) = db.outbox().remove(seq).also { touched += outbox }

        override fun meta(key: String): String? = big.orInPieces({ db.meta().get(key) }) { big.meta(key) }
        override fun setMeta(key: String, value: String?) {
            if (value == null) db.meta().remove(key) else db.meta().put(MetaRow(key, value))
            touched += named(key)
        }
    }

    companion object {
        // Which tasks are open and done: the same as in TaskDao.
        private const val OPEN = "done = 0 AND deleted = 0"
        private const val DONE = "done = 1 AND deleted = 0"

        /** The row for [task]: its JSON plus the columns derived from it. */
        fun row(task: Task) = TaskRow(
            id = task.id,
            parentId = task.parentId,
            list = task.list,
            done = task.done,
            deleted = task.deleted,
            pinned = task.pinned,
            position = task.position,
            doneAt = task.doneAt?.toEpochMilli(),
            remindAt = task.remindAt?.toEpochMilli(),
            raw = task.raw,
        )

        fun row(op: OutboxOp) = OpRow(
            seq = op.seq,
            type = op.type.key,
            taskId = op.taskId,
            body = op.body,
            at = op.at,
            title = op.title,
            task = op.task,
            attempts = op.attempts,
            firstFailAt = op.firstFailAt,
            asideStatus = op.aside?.status,
            asideKey = op.aside?.key,
            asideMessage = op.aside?.let(::said),
            asideAt = op.aside?.at,
        )

        fun op(row: OpRow) = OutboxOp(
            seq = row.seq,
            type = OpType.of(row.type),
            taskId = row.taskId,
            body = row.body,
            at = row.at,
            title = row.title,
            task = row.task,
            attempts = row.attempts,
            firstFailAt = row.firstFailAt,
            aside = row.asideStatus?.let { aside(it, row) },
        )

        /**
         * What the server said about a change that was set aside, in one column: its sentence, or with numbers in it
         * (`vars`) the whole answer, as the app needs those for its own sentence.
         */
        private fun said(aside: Aside): String? =
            if (aside.vars.isEmpty()) aside.message else ServerError(aside.key, aside.vars, aside.message).body()

        private fun aside(status: Int, row: OpRow): Aside {
            val whole = row.asideMessage?.takeIf { it.startsWith("{") }?.let(ServerError::parse)?.takeIf { it.vars.isNotEmpty() }
            return Aside(status, row.asideKey, if (whole != null) whole.message else row.asideMessage, row.asideAt ?: 0, whole?.vars.orEmpty())
        }

        /**
         * The tasks in [rows], in [order]. A row that is the same as [before] is the same task: with thousands of tasks
         * and one that changed, one is parsed.
         */
        private fun tasks(rows: List<String>, order: Comparator<Task>, before: List<Task>?): List<Task> {
            val known = before.orEmpty().associateBy { it.raw }
            return rows.mapNotNull { known[it] ?: Task.fromRaw(it) }.sortedWith(order)
        }

        private fun list(raw: String): TaskList? = try {
            (TickJson.parseToJsonElement(raw) as? JsonObject)?.let(TaskList::fromJson)
        } catch (_: Exception) {
            null
        }
    }
}
