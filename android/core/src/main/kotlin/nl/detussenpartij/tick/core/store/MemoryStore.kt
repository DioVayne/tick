package nl.detussenpartij.tick.core.store

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList

/**
 * [LocalStore] in memory: for tests on the JVM (and previews). It follows the same rules as the Room database: one
 * write at a time, a write that throws changes nothing, sequence numbers are never reused.
 */
class MemoryStore : LocalStore {
    private data class State(
        val tasks: Map<String, Task> = emptyMap(),
        val lists: List<TaskList> = emptyList(),
        val ops: List<OutboxOp> = emptyList(),
        val meta: Map<String, String> = emptyMap(),
    )

    private val state = MutableStateFlow(State())
    private val writeLock = Any()
    private var lastSeq = 0L

    /** How many writes changed something: tests use it to see that a round wrote nothing. */
    @Volatile var writes: Int = 0
        private set

    override fun openTasks(): Flow<List<Task>> =
        state.map { s -> s.tasks.values.filter { !it.done && !it.deleted }.sortedWith(OPEN_ORDER) }.distinctUntilChanged()

    override fun doneTasks(): Flow<List<Task>> =
        state.map { s -> s.tasks.values.filter { it.done && !it.deleted }.sortedWith(DONE_ORDER) }.distinctUntilChanged()

    override fun lists(): Flow<List<TaskList>> = state.map { it.lists }.distinctUntilChanged()

    override fun outbox(): Flow<List<OutboxOp>> = state.map { it.ops }.distinctUntilChanged()

    override fun meta(key: String): Flow<String?> = state.map { it.meta[key] }.distinctUntilChanged()

    override suspend fun <T> read(block: (StoreTx) -> T): T = block(Tx(state.value))

    /** Called at the start of every write, before the mark is looked at: a test makes a login end right there. */
    @Volatile var beforeWrite: () -> Unit = {}

    override suspend fun <T> write(mark: SessionMark, block: (StoreTx) -> T): T? = synchronized(writeLock) {
        beforeWrite()
        if (!mark.live) return@synchronized null
        val before = state.value
        val tx = Tx(before)
        val result = block(tx)
        val after = tx.result()
        if (after != before) {
            writes++
            state.value = after
        }
        result
    }

    override suspend fun ifUnsentAtMost(unsent: Int, then: () -> Unit): Boolean = synchronized(writeLock) {
        (state.value.ops.size <= unsent).also { if (it) then() }
    }

    override suspend fun wipe(atMost: Int, owner: String?): Boolean = synchronized(writeLock) {
        if (state.value.ops.size > atMost) return@synchronized false
        // Like a deleted database file: the numbering starts again (the device id is new too, see Meta.DEVICE).
        lastSeq = 0
        state.value = State(meta = if (owner == null) emptyMap() else mapOf(Meta.OWNER to owner))
        true
    }

    override suspend fun wipeButUnsent() = synchronized(writeLock) {
        state.value = state.value.let { State(ops = it.ops, meta = it.meta.filterKeys { key -> key == Meta.OWNER || key == Meta.DEVICE }) }
    }

    private inner class Tx(start: State) : StoreTx {
        private val tasks = LinkedHashMap(start.tasks)
        private var lists = start.lists
        private val ops = ArrayList(start.ops)
        private val meta = HashMap(start.meta)

        fun result() = State(tasks.toMap(), lists, ops.toList(), meta.toMap())

        override fun task(id: String): Task? = tasks[id]
        override fun kids(parentId: String): List<Task> = tasks.values.filter { it.parentId == parentId }
        override fun allTasks(): List<Task> = tasks.values.toList()
        override fun putTask(task: Task) {
            tasks[task.id] = task
        }

        override fun removeTask(id: String) {
            tasks.remove(id)
        }

        override fun lists(): List<TaskList> = lists
        override fun replaceLists(lists: List<TaskList>) {
            this.lists = lists.toList()
        }

        override fun ops(): List<OutboxOp> = ops.toList()
        override fun addOp(op: OutboxOp): OutboxOp {
            val saved = op.copy(seq = ++lastSeq)
            ops += saved
            return saved
        }

        override fun updateOp(op: OutboxOp): Boolean {
            val i = ops.indexOfFirst { it.seq == op.seq }
            if (i < 0) return false
            ops[i] = op
            return true
        }

        override fun removeOp(seq: Long) {
            ops.removeAll { it.seq == seq }
        }

        override fun meta(key: String): String? = meta[key]
        override fun setMeta(key: String, value: String?) {
            if (value == null) meta.remove(key) else meta[key] = value
        }
    }
}
