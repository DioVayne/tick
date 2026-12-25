package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/** A task as the API gives it and the fixtures hold it, as the task of the rules that are under test. */
class ApiTask(val json: JsonObject) : TodayTask {
    private fun text(key: String): String? = json[key].takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).content }

    override val id = text("id")!!
    val title = text("title").orEmpty()
    override val remindAt = text("remind_at")?.let(Instant::parse)
    override val done = Golden.truthy(json["done"])
    override val isSubtask = Golden.truthy(json["parent_id"])
    override val deleted = Golden.truthy(json["deleted_at"])
    override val condWait = json["cond_wait"] == JsonPrimitive(true)
    val createdAt = text("created_at")?.let(Instant::parse)
    val updatedAt = text("updated_at")?.let(Instant::parse)

    override fun toString() = id
}
