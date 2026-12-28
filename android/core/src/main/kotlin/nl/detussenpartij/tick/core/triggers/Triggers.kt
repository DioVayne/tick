package nl.detussenpartij.tick.core.triggers

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.KeptAnswer
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.StoreTx
import java.net.URLEncoder
import java.time.Instant

/**
 * A trigger from Home Assistant ("Sam comes home"), yours or one someone shares with you.
 *
 * @property last when it last went off; null when never (and always for a shared one).
 * @property owner who shares it with you, by name; null for your own.
 */
data class Trigger(val id: String, val name: String, val last: Instant? = null, val owner: String? = null)

/**
 * The triggers chosen for one task.
 *
 * @property fired when the task was notified (the first trigger that went off), or null while it waits.
 * @property rep the occurrence of a repeating task that notification was for (`repeat.at` then).
 * @property by the id of the trigger that went off.
 */
data class TriggerLink(val ids: List<String>, val fired: Instant? = null, val rep: String? = null, val by: String? = null)

/**
 * What the phone knows of Home Assistant triggers (`data` in public/hatrigger.js).
 *
 * @property loaded the server has answered, now or in an earlier run of the app.
 */
data class TriggerState(val loaded: Boolean = false, val triggers: List<Trigger> = emptyList(), val links: Map<String, TriggerLink> = emptyMap()) {
    /** The triggers chosen for [taskId] that still exist, in the order they were chosen. */
    fun chosen(taskId: String): List<Trigger> = chosen(links[taskId]?.ids.orEmpty())

    /** Those of [ids] that still exist, in that order. */
    fun chosen(ids: List<String>): List<Trigger> = ids.mapNotNull { id -> triggers.firstOrNull { it.id == id } }

    /** The names of [ids] that exist, in that order (`haNames` leaves the joining to the screen). */
    fun names(ids: List<String>): List<String> = ids.mapNotNull { id -> triggers.firstOrNull { it.id == id }?.name }

    companion object {
        val NONE = TriggerState()
    }
}

/** The rules of public/hatrigger.js that need no screen. */
object TriggerRules {
    /**
     * Does the task still wait for its triggers (`armed`)? Not notified yet, or a repeating task that has moved on
     * since (as the server decides).
     */
    fun armed(link: TriggerLink, task: Task): Boolean = link.fired == null || (task.repeat?.at?.isNotEmpty() == true && task.repeat.at != link.rep)

    /** Can this task have triggers at all (`haStep`)? Only your own top-level task. */
    fun offered(task: Task): Boolean = task.parentId == null && mine(task)

    /** Is the task yours (`!t.share || t.share.mine`)? One that someone shares with you is not. */
    fun mine(task: Task): Boolean {
        val share = task.json.child("share") ?: return true
        return share.flag("mine") == true
    }
}

/**
 * Home Assistant triggers for the feature `hatrigger`: the calls of public/hatrigger.js. The server's last answer is
 * kept on the phone, so the line of a task shows at once (the web app keeps it in memory only). Choosing triggers
 * needs the server right now: it goes straight to the server, not through the outbox, exactly as in the web app.
 * Get it with `TickRepository.triggers`.
 */
class Triggers internal constructor(
    private val store: LocalStore,
    private val online: OnlineCall,
    /** Puts what the server just took in a task on the phone: `SyncEngine.told`. */
    private val told: (tx: StoreTx, taskId: String, fields: JsonObject) -> Unit,
) {
    private val kept = KeptAnswer(store, KEY)

    val state: Flow<TriggerState> = kept.flow.map(::parse).distinctUntilChanged()

    /** Fetches triggers and choices again (`refreshHa`: `GET /api/hatrigger`). Any failure leaves what the phone had. */
    suspend fun refresh(): Online = online("GET", "/api/hatrigger", null) { res ->
        res.obj?.let { kept.keep(this, it) }
        1
    }

    /**
     * Chooses the triggers of a task (`save`: `PUT /api/hatrigger/tasks/<id>` with `{ ids }`); an empty list takes
     * them away, and the same list again sets a task that was notified ready once more ("Notify again"). The row's
     * mark follows at once (`ha_wait`), as the web app does after its answer.
     */
    suspend fun link(taskId: String, ids: List<String>): Online = online("PUT", "/api/hatrigger/tasks/" + URLEncoder.encode(taskId, "UTF-8").replace("+", "%20"), buildJsonObject {
        put("ids", buildJsonArray { for (id in ids) add(JsonPrimitive(id)) })
    }) { res ->
        val link = res.obj?.child("link")
        var known = emptyList<String>()
        kept.change(this) { before ->
            val o = before as? JsonObject ?: JsonObject(emptyMap())
            known = (o["triggers"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("id") }
            val tasks = (o["tasks"] as? JsonObject).orEmpty().toMutableMap()
            if (link != null) tasks[taskId] = link else tasks.remove(taskId)
            JsonObject(o + ("tasks" to JsonObject(tasks)))
        }
        // The bolt on the row: a new choice has not notified yet (the server sets ha_wait the same way).
        val wait = (link?.get("ids") as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.content in known }
        store.write(this) { tx -> told(tx, taskId, JsonObject(mapOf("ha_wait" to JsonPrimitive(wait)))) }
        1
    }

    companion object {
        /** The named value of the store the answer is kept under. */
        const val KEY = "hatrigger"

        internal fun parse(answer: JsonElement?): TriggerState {
            val o = answer as? JsonObject ?: return TriggerState.NONE
            val triggers = (o["triggers"] as? JsonArray).orEmpty().mapNotNull { el ->
                val t = el as? JsonObject ?: return@mapNotNull null
                Trigger(
                    id = t.text("id") ?: return@mapNotNull null,
                    name = t.text("name").orEmpty(),
                    last = IsoTime.parse(t.text("last")),
                    owner = t.child("owner")?.let { it.text("name").orEmpty() },
                )
            }
            val links = (o["tasks"] as? JsonObject).orEmpty().mapNotNull { (id, el) ->
                val l = el as? JsonObject ?: return@mapNotNull null
                val ids = (l["ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                id to TriggerLink(ids, IsoTime.parse(l.text("fired")), l.text("rep"), l.text("by"))
            }.toMap()
            return TriggerState(true, triggers, links)
        }
    }
}
