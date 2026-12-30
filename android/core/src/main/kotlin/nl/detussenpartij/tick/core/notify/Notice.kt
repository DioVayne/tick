package nl.detussenpartij.tick.core.notify

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import java.time.Instant

/** A button in a notification: [kind] is one of [Notice.KINDS], [title] its text (already in the user's language). */
@Serializable
data class NoticeAction(val kind: String, val title: String)

/** For "To free moment": the text with `{when}`, and the language and time zone to write the new time in. */
@Serializable
data class Moved(val text: String, val locale: String, val timeZone: String)

/**
 * One notification, as the app shows it: made on the phone for a reminder that is due, or read from a push of the
 * server ([fromPayload]). The fields are those of the server's web push (`Payload` in `src/push.ts`), so both ways
 * give the same notification and the same buttons.
 *
 * @property tag what the notification is about: the server's own tag, or else the task, the invitation, or `tick` (the
 *   rule of `public/sw.js`). Not which notification it is on the phone: a task has one of them ([TaskNotes]).
 * @property remindAt for a reminder: the time it is for (ISO, as the server writes it).
 * @property occurrence for a repeating task: the time of the repeat this notification is about. "Done" only ticks
 *   that one, so a button on an old notification cannot tick the next time as well.
 * @property check a reminder of a task: it is taken away when the task is ticked, deleted or moved elsewhere.
 * @property url where a tap goes when it is not a task (`/?task=<id>&when=1`, `/?share=<id>`, …), as the web app reads it.
 * @property to the account the server meant it for; a push that does not say it, or is for another account than the one
 *   logged in, is not shown.
 * @property failed the texts for when a button did not work, by `offline`, `auth` and `server` (with `{status}`).
 * @property silent show it without sound or vibration (the answer to a button).
 * @property at when it rang (ms), set as it is shown; the answer to a button keeps it. Of two of one task the one with
 *   the higher number is the newer. 0: not shown yet, or shown by a version up to 2.0.0-m6k.
 */
@Serializable
data class Notice(
    val tag: String,
    val title: String,
    val body: String = "",
    val taskId: String? = null,
    val remindAt: String? = null,
    val occurrence: String? = null,
    val check: Boolean = false,
    val url: String? = null,
    val shareId: String? = null,
    val listInviteId: String? = null,
    val actions: List<NoticeAction> = emptyList(),
    val to: String? = null,
    val failed: Map<String, String> = emptyMap(),
    val moved: Moved? = null,
    val silent: Boolean = false,
    val at: Long = 0,
) {
    /** [remindAt] as a moment, or null. */
    val remindInstant: Instant? get() = IsoTime.parse(remindAt)

    /** [occurrence] as a moment, or null. */
    val occurrenceInstant: Instant? get() = IsoTime.parse(occurrence)

    /** A reminder at a fixed time: the kind the phone also makes itself, so the kind that could come twice. */
    val isTimeReminder: Boolean get() = check && taskId != null && remindAt != null && tag == taskId

    /** The task a tap opens: the notification's own, or the one in [url] (`?task=`), as `swclick.js` reads it. */
    val openTask: String? get() = taskId ?: query("task")

    /** Open the task with its reminder picker (`&when=1`: a clash with the calendar). */
    val openWhen: Boolean get() = query("when") == "1"

    private fun query(name: String): String? {
        val q = url?.substringAfter('?', "")?.substringBefore('#').orEmpty()
        return q.split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.takeIf { it.isNotEmpty() }
    }

    fun toJson(): String = TickJson.encodeToString(serializer(), this)

    companion object {
        const val DONE = "done"
        const val SNOOZE = "snooze"
        const val TOMORROW = "tomorrow"
        const val ACCEPT = "accept"
        const val DECLINE = "decline"
        const val RESCHEDULE = "reschedule"
        const val FREE = "free"

        /** The buttons the server can put in a push (`Payload.actions`). */
        val KINDS = setOf(DONE, SNOOZE, TOMORROW, ACCEPT, DECLINE, RESCHEDULE, FREE)

        /** The tag of a notification that is about nothing in particular (a test, a message from the owner). */
        const val GENERAL = "tick"

        fun fromJson(json: String?): Notice? = try {
            json?.let { TickJson.decodeFromString(serializer(), it) }
        } catch (_: Exception) {
            null
        }

        /**
         * A push of the server, opened ([PushCrypto]): the JSON that a browser gets as web push (`Payload`). Null
         * when it is not that. Buttons this version does not know are left out; the rest of an unknown push still shows as title and text.
         */
        fun fromPayload(payload: String?): Notice? {
            val o = try {
                payload?.let { TickJson.parseToJsonElement(it) as? JsonObject }
            } catch (_: Exception) {
                null
            } ?: return null
            val title = o.text("title")?.takeIf { it.isNotBlank() } ?: return null
            val taskId = o.text("taskId")
            val shareId = o.text("shareId")
            val listInviteId = o.text("listInviteId")
            val actions = (o["actions"] as? JsonArray).orEmpty().mapNotNull { a ->
                val action = a as? JsonObject ?: return@mapNotNull null
                val kind = action.text("action")?.takeIf { it in KINDS } ?: return@mapNotNull null
                NoticeAction(kind, action.text("title") ?: return@mapNotNull null)
            }
            val failed = o.child("failed")?.let { f -> listOf("offline", "auth", "server").mapNotNull { k -> f.text(k)?.let { k to it } }.toMap() }.orEmpty()
            val moved = o.child("moved")?.let { m ->
                val text = m.text("text")
                val locale = m.text("locale")
                val zone = m.text("timeZone")
                if (text == null || locale == null || zone == null) null else Moved(text, locale, zone)
            }
            return Notice(
                tag = o.text("tag") ?: taskId ?: shareId?.let { "share-$it" } ?: listInviteId?.let { "slist-$it" } ?: GENERAL,
                title = title,
                body = o.text("body").orEmpty(),
                taskId = taskId,
                remindAt = o.text("remindAt"),
                occurrence = o.text("occurrence"),
                check = o.flag("check") == true,
                url = o.text("url"),
                shareId = shareId,
                listInviteId = listInviteId,
                actions = actions,
                to = o.text("to"),
                failed = failed,
                moved = moved,
            )
        }
    }
}

/**
 * The Firebase project the server pushes through: `fcm` in `GET /api/config` (`src/fcm.ts`). The server only gives it
 * when its owner set Firebase up; without it there is no server push and the app never starts Firebase. The same goes
 * for a server that does not say `enc: 1`: it would send pushes that Firebase can read, and this app takes none of those.
 *
 * @property apps Android package name → the app id Firebase gave that app. An app that is not in here cannot get a
 *   push from this server.
 */
data class PushConfig(val projectId: String, val senderId: String, val apiKey: String, val apps: Map<String, String>) {
    companion object {
        /** The one way of closing pushes there is ([PushCrypto]). Another number is another way, which this app cannot open. */
        private const val ENC = "1"

        /** Reads `fcm` from the stored answer of `/api/config`; null when it is absent or incomplete, or when the server does not encrypt ([ENC]). */
        fun parse(config: String?): PushConfig? {
            val fcm = try {
                (config?.let { TickJson.parseToJsonElement(it) } as? JsonObject)?.child("fcm")
            } catch (_: Exception) {
                null
            } ?: return null
            if ((fcm["enc"] as? JsonPrimitive)?.takeIf { !it.isString }?.content != ENC) return null
            val projectId = fcm.text("projectId")?.takeIf { it.isNotBlank() } ?: return null
            val senderId = fcm.text("senderId")?.takeIf { it.isNotBlank() } ?: return null
            val apiKey = fcm.text("apiKey")?.takeIf { it.isNotBlank() } ?: return null
            val apps = fcm.child("apps")?.mapNotNull { (pkg, id) -> (id as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.let { pkg to it.content } }?.toMap().orEmpty()
            if (apps.isEmpty()) return null
            return PushConfig(projectId, senderId, apiKey, apps)
        }
    }
}
