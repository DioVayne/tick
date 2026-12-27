package nl.detussenpartij.tick.core.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.StoreTx

/**
 * One step of a repeating task that was ticked on this phone: from the time [at] to the time [next], with everything
 * an undo puts back (`undoRepeat` in store.js, `repeat_prev` on the server).
 *
 * It is kept in two places, and both outlive the app being stopped:
 * - with the tasks ([Steps], the last step of each task), for the undo that somebody may still make;
 * - in the undo itself once that is made (`OutboxOp.task`), because an undo that waits is applied again on top of every
 *   list the server gives meanwhile, and such a list may still be of after the tick.
 *
 * @property action the id of the tick, as it was sent; an undo names it.
 * @property ms when the tick was made.
 */
data class RepeatStep(
    val action: String?,
    val at: String,
    val next: String,
    val remindAt: JsonElement,
    val notified: JsonElement,
    val locationNotified: JsonElement,
    val kids: List<Kid>,
    val ms: Long,
) {
    /** A subtask that was done before the step, and since when and by whom. */
    data class Kid(val id: String, val doneAt: JsonElement, val doneBy: JsonElement?)

    fun toJson(): JsonObject = buildJsonObject {
        put("action", action)
        put("at", at)
        put("next", next)
        put("remind_at", remindAt)
        put("notified", notified)
        put("location_notified", locationNotified)
        put("kids", JsonArray(kids.map { k ->
            buildJsonObject {
                put("id", k.id)
                put("done_at", k.doneAt)
                if (k.doneBy != null) put("done_by", k.doneBy)
            }
        }))
        put("ms", ms)
    }

    companion object {
        /** Null when [json] is not a step (a store from before there were any). */
        fun of(json: JsonObject): RepeatStep? {
            return RepeatStep(
                action = json.text("action"),
                at = json.text("at") ?: return null,
                next = json.text("next") ?: return null,
                remindAt = json["remind_at"] ?: JsonNull,
                notified = json["notified"] ?: JsonPrimitive(false),
                locationNotified = json["location_notified"] ?: JsonPrimitive(false),
                kids = (json["kids"] as? JsonArray).orEmpty().mapNotNull { kid ->
                    (kid as? JsonObject)?.let { k -> k.text("id")?.let { Kid(it, k["done_at"] ?: JsonNull, k["done_by"]) } }
                },
                ms = (json["ms"] as? JsonPrimitive)?.longOrNull ?: return null,
            )
        }

        fun of(raw: String?): RepeatStep? = parse(raw)?.let(::of)
    }
}

/** The last step of every repeating task that was ticked here a moment ago: task id to step ([Meta.STEPS]). */
internal object Steps {
    fun read(tx: StoreTx): Map<String, RepeatStep> {
        val steps = LinkedHashMap<String, RepeatStep>()
        for ((id, step) in parse(tx.meta(Meta.STEPS)).orEmpty()) (step as? JsonObject)?.let(RepeatStep::of)?.let { steps[id] = it }
        return steps
    }

    /** Runs [work] with the steps as they are and keeps what it made of them, without those that can no longer go back. */
    fun <T> with(tx: StoreTx, now: Long, work: (MutableMap<String, RepeatStep>) -> T): T {
        val was = read(tx)
        val steps = LinkedHashMap(was)
        return work(steps).also {
            steps.values.removeAll { now - it.ms >= LocalRules.REPEAT_UNDO_MS }
            if (steps != was) tx.setMeta(Meta.STEPS, if (steps.isEmpty()) null else JsonObject(steps.mapValues { it.value.toJson() }).toString())
        }
    }
}

private fun parse(raw: String?): JsonObject? = try {
    raw?.let { TickJson.parseToJsonElement(it) as? JsonObject }
} catch (_: Exception) {
    null
}
