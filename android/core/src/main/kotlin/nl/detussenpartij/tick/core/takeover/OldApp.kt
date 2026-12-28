package nl.detussenpartij.tick.core.takeover

import android.content.SharedPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import java.security.MessageDigest

/**
 * What the app before this one (`android/app`, Java) kept of an account in its preferences file `tick` and what this
 * app keeps in its database: the open tasks and the changes that wait. Only read and written in a build that takes
 * over from it (docs/switch-over.md). Everything else in that file has the same name and form in both apps.
 *
 * Pure text in, objects out: whatever is broken or half written is left out by itself, and never stops the rest.
 */
internal object OldApp {
    /** The file, and the keys in it (`Prefs.java` of the app before this one). */
    const val FILE = "tick"
    const val CACHE = "cache"
    const val OUTBOX = "outbox"
    const val PENDING = "pending"
    const val LAST_SYNC = "lastSync"
    const val FAREWELL = "farewell"

    /** Of this app, in the same file: what it knows about the data above ([Left]), and since when it does the reminders (ms). */
    const val LEFT = "nextLeft"
    const val SINCE = "nextSince"

    /** The jobs of the app before this one (`SyncJob.java`); this app has 101 and up. */
    val JOBS = 1..7

    /** Its channel for "a change was not saved"; this app says that on its own screens. */
    const val CHANNEL_LOST = "nietopgeslagen"

    private const val DONE = "done"
    private const val REOPEN = "reopen"
    private const val CREATE = "create"

    /** What the server's `POST /api/tasks/:id/done` and `/reopen` take besides `done` itself: a change with more in it cannot be sent by the app before this one. */
    private val TICK_FIELDS = setOf("done", "at", "action", "undo", "occurrence")

    /** One waiting change: [key] is its own name in the queue. */
    class Item(val key: String, val op: OutboxOp)

    fun objects(text: String?): List<JsonObject> = (json(text) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    fun json(text: String?) = try {
        text?.takeIf { it.isNotBlank() }?.let(TickJson::parseToJsonElement)
    } catch (_: Exception) {
        null
    }

    /** The open tasks of [cache], in the server's own JSON. */
    fun tasks(cache: String?): List<Task> = objects(cache).mapNotNull {
        try {
            Task.fromJson(it)?.takeIf { t -> t.id.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /** The waiting changes of [outbox] as changes of this app, in order. What has no kind, no task or nothing to send is left out. */
    fun items(outbox: String?, now: Long): List<Item> = objects(outbox).mapNotNull { item(it, now) }

    private fun item(o: JsonObject, now: Long): Item? {
        val id = o.text("id")?.takeIf { it.isNotBlank() } ?: return null
        val at = o.long("at") ?: o.long("q") ?: now
        val body = json(o.text("body")) as? JsonObject
        val op = when (val kind = o.text("op")) {
            CREATE -> OutboxOp(
                type = OpType.CREATE, taskId = id, at = at, title = o.text("title").orEmpty(),
                body = (body ?: return null).let { if (it.text("id") == id) it else JsonObject(it + ("id" to JsonPrimitive(id))) }.toString(),
                task = (o["task"] as? JsonObject)?.toString(),
            )
            // `POST …/done` and `…/reopen` are the same to the server as `PATCH {done}` with the rest of the body. The
            // number of the tick (`action`, `undo`) and its moment stay: by those it knows a change it already has.
            DONE, REOPEN -> OutboxOp(
                type = OpType.UPDATE, taskId = id, at = at, title = o.text("title").orEmpty(),
                body = JsonObject(mapOf("done" to JsonPrimitive(kind == DONE)) + (body?.minus("done") ?: tick(kind == DONE, at))).toString(),
            )
            else -> return null
        }
        return Item(o.text("k").orEmpty().ifEmpty { "$id:$at" }, op)
    }

    // As TickBody.java makes it, for an item whose own body cannot be read.
    private fun tick(done: Boolean, at: Long): Map<String, JsonPrimitive> =
        if (done) mapOf("at" to JsonPrimitive(IsoTime.format(at)), "action" to JsonPrimitive("android-$at")) else mapOf("at" to JsonPrimitive(IsoTime.format(at)))

    /** The ticks of [pending]: task and moment. */
    fun ticks(pending: String?): Map<String, Long> = longs(json(pending) as? JsonObject)

    private fun longs(o: JsonObject?): Map<String, Long> = o?.keys.orEmpty().mapNotNull { key -> o?.long(key)?.let { key to it } }.toMap()

    /** Can the app before this one send [op]? Ticks, reopened tasks and new tasks; not another change, a list or something set aside. */
    fun sends(op: OutboxOp): Boolean = op.waiting && when (op.type) {
        OpType.CREATE -> op.bodyJson.isNotEmpty()
        OpType.UPDATE -> op.bodyJson.flag("done") != null && op.bodyJson.keys.all { it in TICK_FIELDS }
        else -> false
    }

    /** The name of [op] in the queue this app leaves behind. */
    fun key(op: OutboxOp): String = "next:${op.seq}"

    /** The queue as the app before this one reads it, with those of [ops] it can send ([sends]). */
    fun outbox(ops: List<OutboxOp>): String = JsonArray(ops.filter(::sends).map { op ->
        buildJsonObject {
            put("k", key(op))
            put("op", if (op.type == OpType.CREATE) CREATE else if (op.bodyJson.flag("done") == true) DONE else REOPEN)
            put("id", op.taskId)
            // A plain tick has its moment only in `at` here, and this app adds it when it sends; that one sends the body as it is.
            put("body", if (op.type == OpType.CREATE) op.body else JsonObject(mapOf("at" to JsonPrimitive(IsoTime.format(op.at))) + (op.bodyJson - "done")).toString())
            put("at", op.at)
            put("q", op.at)
            put("title", op.title)
            // Tried once, maybe: then an undo does not take it out of the queue but is sent after it (`cancelDone`).
            put("tries", 1)
            put("next", 0)
            if (op.type == OpType.CREATE) op.task?.let { json(it) as? JsonObject }?.let { put("task", it) }
        }
    }).toString()

    fun cache(tasks: List<Task>): String = JsonArray(tasks.map { json(it.raw) ?: JsonNull }.filter { it != JsonNull }).toString()

    /**
     * How this app left the data of the app before it: a mark of whose data and which queue it was, and which of its
     * own changes ([ops], by their name in the queue) stand in that queue. While the mark still fits, nobody else used
     * the data, and there is nothing to take over. It no longer fits when the app before this one ran again meanwhile
     * (docs/switch-over.md, "The way back").
     */
    data class Left(val mark: String, val ops: Map<String, Long>) {
        fun text(): String = buildJsonObject {
            put("mark", mark)
            put("ops", JsonObject(ops.mapValues { JsonPrimitive(it.value) }))
        }.toString()

        companion object {
            fun of(text: String?): Left? {
                val o = json(text) as? JsonObject ?: return null
                return Left(o.text("mark") ?: return null, longs(o["ops"] as? JsonObject))
            }
        }
    }

    fun mark(account: Account, outbox: String?): String =
        MessageDigest.getInstance("SHA-256").digest("${Owner.of(account)}\n${outbox.orEmpty()}".toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    /** A text of [prefs], or null: also when something else than a text stands there. */
    fun text(prefs: SharedPreferences, key: String): String? = prefs.all[key] as? String

    private fun JsonObject.long(key: String): Long? = number(key)?.toLong()?.takeIf { it > 0 }
}
