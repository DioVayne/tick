package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import java.time.Instant
import java.time.format.DateTimeFormatter

/** [Today] against public/today.js (golden/today.json). */
class TodayGoldenTest {
    private val golden = Golden.load("today")

    /** A task as the API gives it. */
    private class ApiTask(json: JsonObject) : TodayTask {
        override val id = (json.getValue("id") as JsonPrimitive).content
        override val remindAt = json["remind_at"].takeUnless { it == null || it is JsonNull }?.let { Instant.parse((it as JsonPrimitive).content) }
        override val done = Golden.truthy(json["done"])
        override val isSubtask = Golden.truthy(json["parent_id"])
        override val deleted = Golden.truthy(json["deleted_at"])
        override val condWait = Golden.truthy(json["cond_wait"])
    }

    @Test fun sections() = golden.each("sections") { c ->
        val got = Today.sections(c.objects("tasks").map(::ApiTask), c.strings("justDone").toSet(), c.instant("now"), c.zone())
        c.expect(mapOf(
            "late" to got.late.map { it.id },
            "today" to got.today.map { it.id },
            "dayStart" to JS_ISO.format(got.dayStart),
        ))
    }

    @Test fun defaultTime() = golden.each("defaults") { c ->
        c.expect(Today.defaultTime(c.instant("now"), c.zone()).toString())
    }

    @Test fun slotTarget() = golden.each("slots") { c ->
        c.expect(Today.slotTarget(page = c.bool("page"), today = c.bool("today")).name.lowercase())
    }

    private companion object {
        /** `Date.prototype.toISOString`: always milliseconds and a Z. */
        val JS_ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC)
    }
}
