package nl.detussenpartij.tick.core.notify

import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.logic.ReminderTask

/** A notification shade in memory, with the rules of [TaskNotes]: what is on it, by task (or tag), and everything that was ever shown. */
class FakeBoard : NoticeBoard {
    var allow = true
    var now = 0L
    val on = LinkedHashMap<String, ActiveNotice>()
    val shown = ArrayList<Notice>()
    var cleared = 0
    private var rings = 0L

    override fun allowed() = allow

    override fun show(notice: Notice): Boolean {
        if (!allow) return false
        val slot = TaskNotes.slot(notice)
        val newest = on[slot]?.notice?.at ?: 0
        if (notice.silent && newest > notice.at) return false
        val rung = if (notice.silent) notice else notice.copy(at = ++rings)
        on[slot] = ActiveNotice(rung, now)
        shown += rung
        return true
    }

    override fun cancel(notice: Notice) {
        val slot = TaskNotes.slot(notice)
        if ((on[slot]?.notice?.at ?: return) <= notice.at) on.remove(slot)
    }

    override fun remove(active: ActiveNotice) {
        on.values.remove(active)
    }

    override fun cancelAll() {
        cleared++
        on.clear()
    }

    override fun active(tasks: Set<String>): List<ActiveNotice> = on.values.toList()

    /** The user swipes a notification away. */
    fun swipe(tag: String) = on.remove(tag)
}

class MemoryLedger : ReminderLedger {
    val entries = LinkedHashMap<String, Long>()
    var writes = 0
    override fun all(): Map<String, Long> = entries.toMap()
    override fun add(key: String, at: Long) {
        entries[key] = at
    }

    override fun replace(entries: Map<String, Long>) {
        if (entries == this.entries) return
        writes++
        this.entries.clear()
        this.entries.putAll(entries)
    }

    override var enabled = true
    override var quietAt = 0L
}

class FakeAlarm(var allowExact: Boolean = true) : ReminderAlarm {
    /** Every alarm that was asked for, in order; null is "no alarm". */
    val asked = ArrayList<Long?>()
    val at: Long? get() = asked.lastOrNull()
    override fun set(atMs: Long?) {
        asked += atMs
    }

    override fun exact() = allowExact

    /** How often the app was told its alarm may be gone. */
    var forgotten = 0
    override fun forget() {
        forgotten++
    }
}

/** The data layer as the buttons see it. */
class FakeBackend : NoticeBackend {
    val tasks = HashMap<String, ReminderTask>()

    /** What a fetch brings in; null: no connection. */
    var onServer: Map<String, ReminderTask>? = emptyMap()
    var answer: (String) -> ApiResult = { ApiResult.Ok(200, "{}") }
    val log = ArrayList<String>()

    override suspend fun task(taskId: String) = tasks[taskId]

    override suspend fun refresh(): Boolean {
        log += "refresh"
        val fresh = onServer ?: return false
        tasks.putAll(fresh)
        return true
    }

    override suspend fun done(taskId: String, occurrence: String?) {
        log += "done $taskId" + occurrence?.let { " $it" }.orEmpty()
    }

    override suspend fun snooze(taskId: String, minutes: Int, occurrence: String?) {
        log += "snooze $taskId $minutes" + occurrence?.let { " $it" }.orEmpty()
    }

    override suspend fun post(path: String): ApiResult {
        log += "POST $path"
        return answer(path)
    }

    companion object {
        val OFFLINE = ApiResult.Offline
        val UNAUTHORIZED = ApiResult.Unauthorized(ServerError.NONE)
        fun refused(status: Int) = ApiResult.Refused(status, ServerError.NONE)
        fun failed(status: Int) = ApiResult.Failed(status, ServerError.NONE)
    }
}
