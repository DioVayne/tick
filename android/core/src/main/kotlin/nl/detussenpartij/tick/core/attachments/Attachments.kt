package nl.detussenpartij.tick.core.attachments

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import java.io.File
import java.net.URLEncoder
import java.time.Instant

/**
 * A photo or file on a task, as the server lists it in `attachments` of a task (`Attachment` in src/attachments.ts).
 *
 * @property mime what the uploader said it is; the server shows only [VIEWABLE] types as a picture.
 * @property width with [height]: the size of a picture in pixels as the uploader measured it, or null.
 * @property userId who uploaded it.
 */
data class Attachment(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val width: Int? = null,
    val height: Int? = null,
    val createdAt: Instant? = null,
    val userId: String? = null,
) {
    /** Shown as a picture (`isImage` in public/attachments.js); anything else is a file to open or download. */
    val isImage: Boolean get() = mime in VIEWABLE

    companion object {
        /** The types the server sends as a picture (`VIEWABLE`; `INLINE` in src/attachments.ts); the rest is a download. */
        val VIEWABLE: Set<String> = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif")

        fun fromJson(o: JsonObject): Attachment? {
            val id = o.text("id") ?: return null
            return Attachment(
                id = id,
                name = o.text("name") ?: "file",
                mime = o.text("mime") ?: "application/octet-stream",
                size = o.number("size")?.toLong() ?: 0L,
                width = o.number("width")?.toInt()?.takeIf { it > 0 },
                height = o.number("height")?.toInt()?.takeIf { it > 0 },
                createdAt = IsoTime.parse(o.text("created_at")),
                userId = o.text("user_id"),
            )
        }

        /** The attachments of [task] in the server's order (the order they were added in); empty when it has none. */
        fun of(task: Task): List<Attachment> {
            if (!has(task)) return emptyList()
            return (task.json["attachments"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::fromJson) }.orEmpty()
        }

        /**
         * How many attachments [task] has, for the mark on its row. A task without any (nearly all of them) costs one
         * look at its text and no parsing.
         */
        fun count(task: Task): Int = if (has(task)) (task.json["attachments"] as? JsonArray)?.count { it is JsonObject } ?: 0 else 0

        // The server writes `"attachments":[]` for a task without any; with one the array starts with an object.
        private fun has(task: Task): Boolean = "\"attachments\":[{" in task.raw
    }
}

/** How something with an attachment ended. Nothing here is queued: what waits for a connection is kept by who asks (`AfterCreates`). */
sealed interface AttachResult {
    /** Done; [attachment] is what the server made of an upload. */
    data class Ok(val attachment: Attachment? = null) : AttachResult

    /** No connection, or the task is not on the server yet: nothing happened. */
    data object Offline : AttachResult

    /** The file came, but this phone could not keep it (no room). Only after a download. */
    data object NotSaved : AttachResult

    /** The server said no, or failed: [error] has its i18n key (`err.file_too_big`, …), its numbers and its own text. */
    data class Refused(val status: Int, val error: ServerError) : AttachResult {
        /** It says nothing about the file: the same may work later. A 413 of a server before Tick does: too big is too big. */
        val passing: Boolean get() = storing || ApiResult.passing(status) || (error.key == null && status != 413)

        /** Only after an upload with a key: this very file came before, and the server is still busy with it. */
        val storing: Boolean get() = status == 409
    }
}

/**
 * The attachments of the feature `attachments`, the part that talks to the server (public/attachments.js: `send`,
 * `removeAttachment`, and the picture and download links). Get it with `TickRepository.attachments`.
 *
 * Every call needs a connection and nothing is queued here; a file that is added waits elsewhere until it is its turn
 * (`AfterCreates`). What the server answers is put on the phone's copy of the task at once, **without a change in the outbox**: `attachments` is a field the server
 * keeps, a `PATCH` of it would mean nothing. The web app fetches everything again instead (`load()`); here [refresh]
 * does that afterwards, so the phone ends with what the server has.
 */
class Attachments internal constructor(
    private val store: LocalStore,
    private val sessions: Sessions,
    private val engine: SyncEngine,
    private val io: CoroutineDispatcher,
) {
    /** The largest file this Tick takes, in whole megabytes (`maxUploadMb` in `/config.js`, 10 when it does not say). */
    suspend fun maxUploadMb(): Int = maxMbOf(store.read { it.meta(Meta.WEB_CONFIG) })

    /**
     * Whose data the phone holds, as a short name for a folder (letters and digits): what the app keeps of
     * attachments is kept under it, so another account never sees it. Null when nobody is logged in.
     */
    suspend fun owner(): String? = withContext(io) { sessions.mark()?.let { ownerKey(it) } }

    /**
     * Several steps that belong together (a batch of files, a file and what follows): all of them for the login that
     * was there at the start. Once that is over the rest does nothing.
     */
    suspend fun <T> batch(work: suspend (SessionMark) -> T): T = sessions.work(work)

    /** Something the app keeps in memory about the uploads of one login: [empty] again when that login ends. */
    fun <T> perLogin(empty: T): SessionValue<T> = SessionValue(sessions, empty)

    /** The attachments with this name and size that the task on this phone has. The name as the server keeps it ([cleanName]). */
    suspend fun like(taskId: String, name: String, size: Long): List<Attachment> {
        val kept = cleanName(name)
        return store.read { tx -> tx.task(taskId)?.let(Attachment::of) }.orEmpty().filter { it.name == kept && it.size == size }
    }

    /**
     * Sends [file] as a new attachment of the task (`POST /api/tasks/:id/attachments`: the body is the file itself,
     * `?name=` its name, `Content-Type` its type, `?w=&h=` the size of a picture). [onProgress] hears 0 to 1 while it
     * goes. The task on the phone has the new attachment when this returns [AttachResult.Ok].
     *
     * @param key an id (a UUID) that stays with this file however often it is sent (`&key=`). A server that knows it stores
     *   the file once: a second time it gives the attachment that is there, or says that it is still storing it
     *   ([AttachResult.Refused.storing]). An older server does not look at it.
     */
    suspend fun upload(
        taskId: String,
        file: File,
        name: String,
        mime: String,
        width: Int? = null,
        height: Int? = null,
        key: String? = null,
        onProgress: (Float) -> Unit = {},
    ): AttachResult = withContext(io) {
        val mark = sessions.mark() ?: return@withContext AttachResult.Offline
        val query = buildString {
            append("?name=").append(enc(name))
            if (width != null && width > 0) append("&w=").append(width)
            if (height != null && height > 0) append("&h=").append(height)
            if (key != null) append("&key=").append(enc(key))
        }
        val res = engine.api.uploadFile(
            mark, "/api/tasks/" + enc(taskId) + "/attachments" + query, mime.ifBlank { "application/octet-stream" }, file,
        ) { sent, total -> onProgress(if (total > 0) (sent.toFloat() / total).coerceIn(0f, 1f) else 1f) }
        // The platform keeps the answer to a 401 for itself when a file was sent (HttpTransport), so here it comes without
        // a key. Say what it nearly always is; nothing is forgotten on it, that is for a sync to find out.
        if (res is ApiResult.Failed && res.status == 401 && res.error.key == null) return@withContext AttachResult.Refused(401, ServerError("err.unauthorized"))
        when (val result = result(res)) {
            is AttachResult.Ok -> {
                val made = (res as? ApiResult.Ok)?.obj
                val attachment = made?.let(Attachment::fromJson)
                if (made != null && attachment != null) edit(mark, taskId) { list -> list.filter { it.text("id") != attachment.id } + made }
                AttachResult.Ok(attachment)
            }
            else -> result
        }
    }

    /**
     * Deletes an attachment for good (`DELETE /api/attachments/:id`; there is no trash for attachments). One that is
     * already gone on the server (404) counts as deleted, as in the web app.
     */
    suspend fun delete(taskId: String, attachmentId: String): AttachResult = withContext(io) {
        val mark = sessions.mark() ?: return@withContext AttachResult.Offline
        val res = engine.api.call(mark, "DELETE", "/api/attachments/" + enc(attachmentId))
        val gone = res is ApiResult.Ok || (res is ApiResult.Refused && res.status == 404)
        if (!gone) return@withContext result(res)
        edit(mark, taskId) { list -> list.filter { it.text("id") != attachmentId } }
        AttachResult.Ok()
    }

    /**
     * Fetches the file of an attachment into [into] (`GET /api/attachments/:id`; the key of the app is its access).
     * [into] exists and is complete after [AttachResult.Ok], and does not exist after anything else.
     */
    suspend fun download(attachmentId: String, into: File): AttachResult = withContext(io) {
        val mark = sessions.mark() ?: return@withContext AttachResult.Offline
        result(engine.api.download(mark, "/api/attachments/" + enc(attachmentId), into))
    }

    /** Fetches the tasks again, as `load()` after an upload or a delete in the web app: the server has the last word. False: that did not work. */
    suspend fun refresh(): Boolean = engine.sync(Parts.TASKS + Parts(done = true), byUser = true) == SyncResult.Ok

    // The task's own `attachments` on the phone, changed in place. No outbox entry: see the class comment.
    private suspend fun edit(mark: SessionMark, taskId: String, change: (List<JsonObject>) -> List<JsonObject>) {
        store.write(mark) { tx ->
            val task = tx.task(taskId) ?: return@write
            val now = (task.json["attachments"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            engine.told(tx, taskId, JsonObject(mapOf("attachments" to JsonArray(change(now)))))
        }
    }

    private fun result(res: ApiResult): AttachResult = when (res) {
        is ApiResult.Ok -> AttachResult.Ok()
        ApiResult.Offline -> AttachResult.Offline
        is ApiResult.Refused -> AttachResult.Refused(res.status, res.error)
        is ApiResult.Failed -> if (res.error.key == Api.NOT_SAVED) AttachResult.NotSaved else AttachResult.Refused(res.status, res.error)
        is ApiResult.Unauthorized -> AttachResult.Refused(401, res.error.takeIf { it.key != null } ?: ServerError("err.unauthorized"))
    }

    companion object {
        /** What the server makes of the name of a file (`cleanName` in src/attachments.ts). */
        fun cleanName(name: String): String =
            name.split('/', '\\').last().replace(Regex("[\\u0000-\\u001f\\u007f]"), "").trim().take(MAX_NAME).trim().ifEmpty { "file" }

        private const val MAX_NAME = 200

        /** The server's own default when `MAX_UPLOAD_MB` is not set (`maxUpload` in src/attachments.ts). */
        const val DEFAULT_MAX_MB = 10

        /** `maxUploadMb` in the stored `/config.js`, as the web app reads it: `CONFIG.maxUploadMb || 10`. */
        fun maxMbOf(webConfig: String?): Int {
            val o = try {
                webConfig?.let { TickJson.parseToJsonElement(it) as? JsonObject }
            } catch (_: Exception) {
                null
            }
            return o?.number("maxUploadMb")?.toInt()?.takeIf { it > 0 } ?: DEFAULT_MAX_MB
        }

        /** A folder name for whose login [mark] is: the same for the same Tick and person, and nothing in it that a path minds. */
        fun ownerKey(mark: SessionMark): String = ownerKey(mark.owner)

        fun ownerKey(account: Account): String = ownerKey(SyncEngine.owner(account))

        private fun ownerKey(text: String): String {
            // FNV-1a over the text, 64 bits: a name, not a secret.
            var h = -0x340d631b7bdddcdbL
            for (b in text.toByteArray(Charsets.UTF_8)) {
                h = h xor (b.toLong() and 0xff)
                h *= 0x100000001b3L
            }
            return java.lang.Long.toHexString(h).padStart(16, '0')
        }

        private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    }
}
