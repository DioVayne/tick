package nl.detussenpartij.tick.core.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.logic.AiSort
import nl.detussenpartij.tick.logic.Markdown
import nl.detussenpartij.tick.logic.TaskDuration
import nl.detussenpartij.tick.logic.TodayTask
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The rhythm of a repeating task (`repeat` in the task JSON), as the server's own texts: [rule] is the RRULE subset,
 * [start] the first time and [at] the occurrence the task is on now (both ISO, UTC). Kept as text because [at] goes
 * back to the server as `occurrence` exactly as it came. [zone]: on somebody else's task the time zone its rhythm is
 * counted in (the owner's); null on your own, which counts in your zone. The times are always shown in your own.
 */
data class Repeat(val rule: String, val start: String, val at: String, val zone: String? = null) {
    /** [zone] to count with: UTC when this phone does not know it, as `withZone` in repeat.js. */
    val ownersZone: ZoneId? get() = zone?.let { WebConfig.zone(it) ?: ZoneOffset.UTC }
}

/** The (first) place of a task (`location`): where Android alerts on arrival or on leaving ([trigger]). */
data class Place(val name: String, val lat: Double, val lng: Double, val radius: Double, val trigger: String)

/**
 * A task as the server gives it (`present` in `src/index.ts`), with the fields the lists and the first screens need
 * read out, and **everything else kept**: [raw] is the task's complete JSON (the server's answer, plus changes made on
 * this phone that the server does not have yet). A feature that needs a field that is not modelled here reads it from
 * [json] (`claimed_by`, `shared_list`, `share`, `attachments`, …); nothing the server sends is lost.
 *
 * Two tasks are equal when every modelled field and [raw] are equal.
 */
data class Task(
    override val id: String,
    val title: String,
    val list: String,
    /** The parent of a subtask, or null for a top-level task. */
    val parentId: String?,
    val position: Double,
    val pinned: Boolean,
    override val done: Boolean,
    val doneAt: Instant?,
    /** The reminder (`remind_at`), or null. */
    override val remindAt: Instant?,
    /** The reminder was sent (`notified`). */
    val notified: Boolean,
    val repeat: Repeat?,
    val location: Place?,
    val locationNotified: Boolean,
    /** In the trash since this moment, or null. */
    val deletedAt: Instant?,
    /** A top-level task: how many of its subtasks are done (the open ones are tasks of their own). */
    val subDone: Int,
    override val condWait: Boolean,
    val raw: String,
    /** How long it takes in minutes (`duration_min`), or null: nothing is known. On a Tick with "aiduration". */
    override val durationMin: Int? = null,
    /** Who said so (`duration_source`): `ai`, `user`, or null; see [TaskDuration]. */
    override val durationSource: String? = null,
) : TodayTask, AiSort.Sortable {
    override val isSubtask: Boolean get() = parentId != null
    override val deleted: Boolean get() = deletedAt != null

    /** [raw] as JSON, read on first use. */
    val json: JsonObject by lazy(LazyThreadSafetyMode.PUBLICATION) { TickJson.parseToJsonElement(raw) as JsonObject }

    /** The notes (markdown); read from [json], so not for use in a long list. */
    val description: String get() = json.text("description").orEmpty()

    /**
     * The first line of the notes without the markdown marks, at most 60 characters: what a row shows under the title
     * (`snippet` in public/render.js). Null without notes. Worked out once, by whoever makes the rows (not while
     * drawing), and without keeping the JSON of a long list of tasks in memory.
     */
    val note: String? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (NO_NOTES in raw || NOTES !in raw) return@lazy null
        val notes = (TickJson.parseToJsonElement(raw) as? JsonObject)?.text("description")?.takeIf { it.isNotBlank() } ?: return@lazy null
        Markdown.plainText(notes).substringBefore('\n').take(NOTE_MAX).trimEnd().dropLastWhile { it.isHighSurrogate() }.ifBlank { null }
    }

    /** This task with [change] applied to its JSON; the modelled fields follow. */
    fun edit(change: MutableMap<String, JsonElement>.() -> Unit): Task {
        val map = LinkedHashMap(json)
        map.change()
        return fromJson(JsonObject(map)) ?: this
    }

    companion object {
        /** Reads a task from its JSON; null when it has no `id`. Unknown and missing keys are fine. */
        fun fromJson(o: JsonObject): Task? {
            val id = o.text("id") ?: return null
            val repeat = o.child("repeat")?.let { r ->
                val rule = r.text("rule")
                val start = r.text("start")
                val at = r.text("at")
                if (rule == null || start == null || at == null) null else Repeat(rule, start, at, r.text("zone"))
            }
            val place = o.child("location")?.let { l ->
                val lat = l.number("lat")
                val lng = l.number("lng")
                if (lat == null || lng == null) null
                else Place(l.text("name").orEmpty(), lat, lng, l.number("radius") ?: 0.0, l.text("trigger") ?: "enter")
            }
            return Task(
                id = id,
                title = o.text("title").orEmpty(),
                list = o.text("list")?.takeIf { it.isNotBlank() } ?: INBOX,
                parentId = o.text("parent_id"),
                position = o.number("position") ?: 0.0,
                pinned = o.flag("pinned") ?: false,
                done = o.flag("done") ?: false,
                doneAt = IsoTime.parse(o.text("done_at")),
                remindAt = IsoTime.parse(o.text("remind_at")),
                notified = o.flag("notified") ?: false,
                repeat = repeat,
                location = place,
                locationNotified = o.flag("location_notified") ?: false,
                deletedAt = IsoTime.parse(o.text("deleted_at")),
                subDone = o.number("sub_done")?.toInt() ?: 0,
                condWait = o.flag("cond_wait") ?: false,
                raw = o.toString(),
                durationMin = o.number(TaskDuration.MINUTES)?.toInt(),
                durationSource = o.text(TaskDuration.SOURCE),
            )
        }

        /** Reads a task from JSON text; null when it is not a task. */
        fun fromRaw(raw: String): Task? = try {
            (TickJson.parseToJsonElement(raw) as? JsonObject)?.let(::fromJson)
        } catch (_: Exception) {
            null
        }

        const val INBOX = "Inbox"

        /** How much of the notes a row shows. */
        const val NOTE_MAX = 60
        private const val NOTES = "\"description\":\""
        private const val NO_NOTES = "\"description\":\"\""
    }
}

/**
 * A list. From the server (`GET /api/lists`) it is a name, its fixed [id] (for bookmarks), whether it is a shared
 * list, and [raw], the complete JSON (members and settings of a shared list are in there). [open] is the number of
 * open tasks, subtasks included; the repository counts it on the phone's own tasks, which are ahead of the server.
 */
data class TaskList(
    val name: String,
    val id: String? = null,
    val open: Int = 0,
    val shared: Boolean = false,
    val raw: String = "",
) {
    val isInbox: Boolean get() = name == Task.INBOX

    /**
     * What names this list to the server whatever it is called by then: its [id], or for a list made on this phone the
     * id the phone proposed for it, until the server says which it became. Null: only the name is known.
     */
    val ref: String? get() = id ?: proposed

    private val proposed: String? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (PROPOSED !in raw) null else (TickJson.parseToJsonElement(raw) as? JsonObject)?.text(PROPOSED)
    }

    companion object {
        /** In the JSON of a list made on this phone: the id it asks the server for. Never in what a server sends. */
        const val PROPOSED = "proposed_id"

        fun fromJson(o: JsonObject): TaskList? {
            val name = o.text("name") ?: return null
            return TaskList(name, o.text("id"), o.number("open")?.toInt() ?: 0, o.child("shared") != null, o.toString())
        }

        /** The JSON of a list made on this phone (one the server gave keeps its own, in [raw]). */
        fun toJson(list: TaskList): JsonObject = buildJsonObject {
            put("name", list.name)
            list.id?.let { put("id", it) }
            put("open", list.open)
        }
    }
}

/** Times as the server writes them: ISO 8601 in UTC with milliseconds, like JavaScript's `toISOString()`. */
object IsoTime {
    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    /** `2030-01-07T09:00:00.000Z`. */
    fun format(at: Instant): String = FORMAT.format(at)

    fun format(epochMs: Long): String = format(Instant.ofEpochMilli(epochMs))

    /**
     * The moment in [text], or null when there is none or it cannot be read. A moment outside what JavaScript's
     * `Date` can hold is not read either, as in the web app: no sum later on can then run out of numbers on a
     * moment a server made up (`toEpochMilli` fails beyond some 292 million years).
     */
    fun parse(text: String?): Instant? {
        if (text.isNullOrEmpty()) return null
        val at = try {
            Instant.parse(text)
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(text).toInstant()
            } catch (_: Exception) {
                null
            }
        }
        return at?.takeIf { it.epochSecond in -DATE_RANGE_S..DATE_RANGE_S }
    }

    /** JavaScript's `Date` holds 8 640 000 000 000 000 ms on either side of 1970; in seconds. */
    private const val DATE_RANGE_S = 8_640_000_000_000L

    /** [text] as milliseconds, or null: for comparing two times that may be written differently. */
    fun ms(text: String?): Long? = parse(text)?.toEpochMilli()
}
