package nl.detussenpartij.tick.core.store.room

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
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

/**
 * [LocalStore] in the Room database. [database] is asked for on first use, on a background thread, so making a
 * RoomStore costs nothing at app start.
 *
 * Room tells a flow to look again after every write to its table; the flows here pass a value on only when it differs
 * from the last one, so a sync that changed nothing does not redraw a screen.
 *
 * Every text here may be larger than Android hands over in one piece: a read goes through [BigRows].
 */
class RoomStore(private val io: CoroutineDispatcher = Dispatchers.IO, database: () -> TickDatabase) : LocalStore {
    private val db: TickDatabase by lazy(database)
    private val big by lazy { BigRows(db) }
    private val tx: StoreTx by lazy { Tx(db, big) }

    override fun openTasks(): Flow<List<Task>> = lazyFlow { big.run { db.tasks().open().orInPieces("tasks", db.tasks()::openNow) { tasks(OPEN) } }.map { rows -> rows.mapNotNull(Task::fromRaw).sortedWith(OPEN_ORDER) } }

    override fun doneTasks(): Flow<List<Task>> = lazyFlow { big.run { db.tasks().done().orInPieces("tasks", db.tasks()::doneNow) { tasks(DONE) } }.map { rows -> rows.mapNotNull(Task::fromRaw).sortedWith(DONE_ORDER) } }

    override fun lists(): Flow<List<TaskList>> = lazyFlow { db.lists().flow().map { rows -> rows.mapNotNull(::list) } }

    override fun outbox(): Flow<List<OutboxOp>> = lazyFlow { big.run { db.outbox().flow().orInPieces("outbox", db.outbox()::all) { outbox() } }.map { rows -> rows.map(::op) } }

    override fun meta(key: String): Flow<String?> = lazyFlow { big.run { db.meta().flow(key).orInPieces("meta", { db.meta().get(key) }) { meta(key) } } }

    override suspend fun <T> read(block: (StoreTx) -> T): T = withContext(io) { db.runInTransaction(Callable { block(tx) }) }

    override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? =
        withContext(io) { db.runInTransaction(Callable { if (mark.live) block(tx) else null }) }

    // A transaction of the kind that writes, although nothing changes: it waits its turn behind the writes under way.
    override suspend fun ifUnsentAtMost(unsent: Int, then: () -> Unit): Boolean =
        withContext(io) { db.runInTransaction(Callable { (db.outbox().count() <= unsent).also { if (it) then() } }) }

    override suspend fun wipe(atMost: Int, owner: String?): Boolean = withContext(io) {
        db.runInTransaction(Callable {
            if (db.outbox().count() > atMost) return@Callable false
            db.tasks().clear()
            db.lists().clear()
            db.outbox().clear()
            db.meta().clear()
            if (owner != null) db.meta().put(MetaRow(Meta.OWNER, owner))
            true
        })
    }

    override suspend fun wipeButUnsent() = withContext(io) {
        db.runInTransaction(Runnable {
            db.tasks().clear()
            db.lists().clear()
            db.meta().clearBut(listOf(Meta.OWNER, Meta.DEVICE))
        })
    }

    /** Closes the database file (tests). */
    fun close() = db.close()

    // The database is opened, and the rows are read and compared, on a background thread.
    private fun <T> lazyFlow(source: () -> Flow<T>): Flow<T> =
        flow { emitAll(source()) }.distinctUntilChanged().flowOn(io)

    private class Tx(private val db: TickDatabase, private val big: BigRows) : StoreTx {
        override fun task(id: String): Task? = big.orInPieces({ db.tasks().raw(id) }) { big.tasks("id = ?", id).firstOrNull() }?.let(Task::fromRaw)
        override fun kids(parentId: String): List<Task> = big.orInPieces({ db.tasks().kids(parentId) }) { big.tasks("parentId = ?", parentId) }.mapNotNull(Task::fromRaw)
        override fun allTasks(): List<Task> = big.orInPieces({ db.tasks().all() }) { big.tasks() }.mapNotNull(Task::fromRaw)
        override fun putTask(task: Task) = db.tasks().put(row(task))
        override fun removeTask(id: String) = db.tasks().remove(id)

        override fun lists(): List<TaskList> = db.lists().all().mapNotNull(::list)
        override fun replaceLists(lists: List<TaskList>) {
            db.lists().clear()
            db.lists().put(lists.mapIndexed { i, l -> ListRow(l.name, i, l.raw.ifEmpty { TaskList.toJson(l).toString() }) })
        }

        override fun ops(): List<OutboxOp> = big.orInPieces({ db.outbox().all() }) { big.outbox() }.map(::op)
        override fun addOp(op: OutboxOp): OutboxOp = op.copy(seq = db.outbox().add(row(op.copy(seq = 0))))
        override fun updateOp(op: OutboxOp): Boolean = db.outbox().update(row(op)) > 0
        override fun removeOp(seq: Long) = db.outbox().remove(seq)

        override fun meta(key: String): String? = big.orInPieces({ db.meta().get(key) }) { big.meta(key) }
        override fun setMeta(key: String, value: String?) {
            if (value == null) db.meta().remove(key) else db.meta().put(MetaRow(key, value))
        }
    }

    companion object {
        // Which tasks the two flows give: the same as in TaskDao.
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
            asideMessage = op.aside?.message,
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
            aside = row.asideStatus?.let { Aside(it, row.asideKey, row.asideMessage, row.asideAt ?: 0) },
        )

        private fun list(raw: String): TaskList? = try {
            (TickJson.parseToJsonElement(raw) as? JsonObject)?.let(TaskList::fromJson)
        } catch (_: Exception) {
            null
        }
    }
}
