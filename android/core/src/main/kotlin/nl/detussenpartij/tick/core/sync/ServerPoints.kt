package nl.detussenpartij.tick.core.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx

/**
 * What this server takes besides the names, by its own word (`listIds` and `seenIds` in `GET /api/config`). An older
 * Tick says nothing about them, and then gets exactly the requests it always got.
 *
 * @property listIds a list may be named by its fixed id next to its name (src/listref.ts): `list_id` on a task, `id` on
 *   the calls for a list. A change keeps its list that way, whatever the list is called when the change arrives.
 * @property seenIds emptying the trash and clearing completed tasks take `ids`: only the tasks the person saw.
 */
class ServerPoints(val listIds: Boolean, val seenIds: Boolean) {
    /**
     * [op] as this server takes it. The outbox always holds the id of the list when the phone knew it: whether it goes
     * along is decided when the change is sent.
     */
    fun body(op: OutboxOp): JsonObject = if (listIds) op.bodyJson else op.bodyJson.let { body -> idField(op.type)?.takeIf { it in body }?.let { JsonObject(body - it) } ?: body }

    companion object {
        /** The id of a list on a call for that list. */
        const val ID = "id"

        /** The id of the list a task goes to, next to `list`. */
        const val LIST_ID = "list_id"

        /** So many `ids` fit in one request (`MAX_SEEN` in src/index.ts). */
        const val MAX_SEEN = 1000

        /** The server's reason when the list is gone and its name now belongs to a list shared with others. */
        const val LIST_CHANGED = "err.list_changed"

        val NONE = ServerPoints(listIds = false, seenIds = false)

        /** What the stored answer to `GET /api/config` says. */
        fun of(config: String?): ServerPoints {
            val o = try {
                config?.let { TickJson.parseToJsonElement(it) as? JsonObject }
            } catch (_: Exception) {
                null
            } ?: return NONE
            return ServerPoints(o.flag("listIds") == true, o.flag("seenIds") == true)
        }

        fun of(tx: StoreTx): ServerPoints = of(tx.meta(Meta.CONFIG))

        /** The field of a change of this kind that holds the id of a list, or null when it has none. */
        fun idField(type: OpType): String? = when (type) {
            OpType.CREATE, OpType.UPDATE -> LIST_ID
            OpType.LIST_CREATE, OpType.LIST_RENAME, OpType.LIST_DELETE -> ID
            else -> null
        }

        /** Does [op] name its list by an id? */
        fun named(op: OutboxOp): Boolean = idField(op.type)?.let { it in op.bodyJson } == true

        /** The name of the list [op] is about, as the phone knew it when the change was made; null when it is about none. */
        fun listOf(op: OutboxOp): String? = when (op.type) {
            OpType.CREATE, OpType.UPDATE -> op.bodyJson.text("list")
            OpType.LIST_RENAME -> op.bodyJson.text("from")
            OpType.LIST_DELETE -> op.bodyJson.text("name")
            else -> null
        }?.takeIf { it != Task.INBOX }

        /** An id for a list made on this phone, as the server makes them: 12 characters `0-9a-f`, out of [uuid]. */
        fun listId(uuid: String): String = uuid.filter { it != '-' }.lowercase().takeLast(12)

        /** Does [body] start a rhythm without saying from when (`withStart` in public/store.js)? */
        fun startless(body: JsonObject): Boolean = !body.text("repeat").isNullOrBlank() && "remind_at" !in body
    }
}

/**
 * A change that did not do what the person asked: the list [list] was gone, and its name now belongs to a list that is
 * shared with others, where a task never goes without a word.
 *
 * @property title the task.
 * @property made a new task: it is in Inbox. Otherwise a task that was moved: it stayed where it was.
 */
data class ListTaken(val title: String, val list: String, val made: Boolean) {
    companion object {
        fun parse(json: String?): List<ListTaken> = try {
            (json?.let(TickJson::parseToJsonElement) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .map { ListTaken(it.text("title").orEmpty(), it.text("list").orEmpty(), it.flag("made") == true) }
        } catch (_: Exception) {
            emptyList()
        }

        /** Null when there is nothing left to say. */
        fun format(all: List<ListTaken>): String? = if (all.isEmpty()) null else buildJsonArray {
            for (one in all) addJsonObject {
                put("title", one.title)
                put("list", one.list)
                put("made", one.made)
            }
        }.toString()
    }
}
