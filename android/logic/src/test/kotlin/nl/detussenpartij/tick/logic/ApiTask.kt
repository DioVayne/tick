package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.format.DateTimeParseException

/** A task as the API gives it and the fixtures hold it, as the task of the rules that are under test. */
class ApiTask(val json: JsonObject) : TodayTask, ReviewTask, CalendarTask {
    private fun text(key: String, from: JsonObject = json): String? = from[key].takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).content }

    /** A moment as the app's model reads it: what is not a moment is null (`Date.parse` gives NaN there). */
    private fun moment(key: String, from: JsonObject = json): Instant? = try { text(key, from)?.let(Instant::parse) } catch (_: DateTimeParseException) { null }

    override val id = text("id")!!
    override val title get() = text("title")!!
    override val list get() = text("list")!!
    override val remindAt = moment("remind_at")
    override val done = Golden.truthy(json["done"])
    override val isSubtask = Golden.truthy(json["parent_id"])
    override val deleted = Golden.truthy(json["deleted_at"])
    override val condWait = json["cond_wait"] == JsonPrimitive(true)
    override val pinned = Golden.truthy(json["pinned"])
    override val repeats = Golden.truthy(json["repeat"])
    override val repeat = (json["repeat"] as? JsonObject)?.let { TaskRepeat(text("rule", it).orEmpty(), moment("start", it), moment("at", it), text("zone", it)?.let(WallClock::zoneOrUtc)) }
    override val createdAt: Instant get() = moment("created_at")!!
    override val reviewedAt = moment("reviewed_at")
    override val position: Double get() = text("position")!!.toDouble()

    override fun toString() = id
}
