package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/** A task as the API gives it and the fixtures hold it, as the task of the rules that are under test. */
class ApiTask(val json: JsonObject) : TodayTask, ReviewTask {
    private fun text(key: String): String? = json[key].takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).content }

    override val id = text("id")!!
    val title get() = text("title").orEmpty()
    override val list get() = text("list")!!
    override val remindAt = text("remind_at")?.let(Instant::parse)
    override val done = Golden.truthy(json["done"])
    override val isSubtask = Golden.truthy(json["parent_id"])
    override val deleted = Golden.truthy(json["deleted_at"])
    override val condWait = json["cond_wait"] == JsonPrimitive(true)
    override val pinned = Golden.truthy(json["pinned"])
    override val repeats = Golden.truthy(json["repeat"])
    override val createdAt: Instant get() = Instant.parse(text("created_at")!!)
    override val reviewedAt = text("reviewed_at")?.let(Instant::parse)
    override val position: Double get() = text("position")!!.toDouble()

    override fun toString() = id
}
