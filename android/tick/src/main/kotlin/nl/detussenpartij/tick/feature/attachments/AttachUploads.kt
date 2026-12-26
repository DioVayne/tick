package nl.detussenpartij.tick.feature.attachments

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionLock
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import java.io.File
import java.util.UUID

/** Where the feature does its slow work (reading files, pictures); a test puts its own here. */
internal object AttachWork {
    @Volatile var io: CoroutineDispatcher = Dispatchers.IO
}

/**
 * Something that was picked to attach: a photo or a file of another app (a `content://` address the system gave),
 * or a new photo of the camera.
 *
 * @property name what it is called, once known.
 * @property camera a photo the camera made for this app: kept until the server has it ([KeptPhotos]).
 */
internal data class Pick(val uri: String, val name: String? = null, val camera: Boolean = false) {
    fun toJson(): JsonObject = buildJsonObject {
        put("uri", uri)
        name?.let { put("name", it) }
        if (camera) put("camera", true)
    }

    companion object {
        /** The draft field of the composer the picks of a new task wait in (`v.files` in public/composer.js). */
        const val FIELD = "@attachments"

        fun list(value: JsonElement?): List<Pick> = (value as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let { o -> o.text("uri")?.let { Pick(it, o.text("name"), o.flag("camera") == true) } }
        }.orEmpty()

        /** The picks as a draft field; null (nothing to keep) when there are none. */
        fun json(picks: List<Pick>): JsonElement? = if (picks.isEmpty()) null else JsonArray(picks.map { it.toJson() })
    }
}

/**
 * A file that is ready to go to the server.
 *
 * @property width with [height]: the size of a picture in pixels, as it will be shown.
 * @property temp the app made this file for the upload and removes it afterwards.
 */
internal class Outgoing(val file: File, val name: String, val mime: String, val width: Int? = null, val height: Int? = null, val temp: Boolean = false)

/** What reading a [Pick] gave. */
internal sealed interface Read {
    class Ready(val out: Outgoing) : Read

    /** Larger than the server takes; found out without reading it into memory. */
    data object TooBig : Read

    /** Gone, or not to be read (the app was stopped since it was picked). */
    data object Unreadable : Read

    /** A picture that cannot be saved again here, so the place it was taken could still be in it: not sent. */
    data object NotCleaned : Read
}

/** Turns what was picked into a file to send; the Android part is [UriReader]. */
internal interface PickReader {
    /** What the pick is called, for "Uploading …". */
    suspend fun name(pick: Pick): String

    /** Can it (still) be read? */
    suspend fun readable(pick: Pick): Boolean

    /** Makes the pick ready: a photo saved again where the rules say so ([Prepare]), anything else as it is. */
    suspend fun read(pick: Pick, key: String, maxBytes: Long): Read

    /** The upload of [pick] has ended, however: remove what was made for it (never what was picked). */
    fun done(pick: Pick, out: Outgoing?)
}

/** An upload that is waiting or running: [progress] from 0 to 1; [photo] is which photo of [KeptPhotos] it is, if any. */
internal data class Upload(val key: String, val name: String, val progress: Float = 0f, val photo: String? = null)

/**
 * The uploads that run, per task (`uploads` and `addFiles` in public/attachments.js). Plain Kotlin: no screen. One
 * for the whole app, so an upload goes on when its screen closes, and the panel of the task shows it again when it
 * is opened.
 *
 * Files go one after the other. Nothing is queued for later: without a connection [add] says so and stops. A photo that
 * was taken for the task is not lost with that: it stays with the task until it is sent ([KeptPhotos]).
 *
 * @param offline is the phone without a connection, as far as the sync knows?
 * @param say shows a message (a toast).
 */
internal class AttachUploads(
    private val data: Attachments,
    private val reader: PickReader,
    private val kept: KeptPhotos,
    private val offline: suspend () -> Boolean,
    private val say: (Say) -> Unit,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) {
    // Of one login: a shared task can be on the phone for the next person too, who does not see what this one sends.
    private val running = data.perLogin<Map<String, List<Upload>>>(emptyMap())
    private val oneAtATime = SessionLock()

    /** Per task id: what is being uploaded to it now, in the order it was picked. */
    val state: StateFlow<Map<String, List<Upload>>> = running.flow

    /**
     * Sends [picks] to the task, one after the other (`addFiles`). A failure is a message with the name of the file
     * and the reason, and the next file goes on. Afterwards the tasks are fetched again.
     *
     * The whole batch is for the login it began under: when that ends the files that wait are not sent any more, and
     * nothing is said about them (the person who picked them is gone).
     */
    suspend fun add(taskId: String, picks: List<Pick>) {
        if (picks.isNotEmpty()) data.batch { mine -> all(taskId, kept.keep(mine, picks, taskId), mine) }
    }

    private suspend fun all(taskId: String, picks: List<Pick>, mine: SessionMark) {
        if (picks.isEmpty()) return
        val say: (Say) -> Unit = { if (mine.live) this.say(it) }
        // Only online, like sharing: also for a task the server does not have yet.
        if (offline() || !data.ready(taskId)) {
            kept.look(mine)
            picks.filterNot { it.camera }.forEach { reader.done(it, null) }
            if (picks.any { !it.camera }) say(Say(R.string.att_offline))
            if (picks.any { it.camera }) say(Say(R.string.nat_att_photo_kept))
            return
        }
        val maxMb = data.maxUploadMb()
        val items = picks.map { it to Upload(newKey(), reader.name(it), photo = kept.key(it)) }
        change(mine, taskId) { it + items.map { (_, upload) -> upload } }
        try {
            for ((pick, item) in items) {
                try {
                    val reason = oneAtATime.withLock(mine) { one(mine, taskId, pick, item, maxMb) }
                    if (reason != null) say(AttachText.failed(item.name, reason))
                } finally {
                    change(mine, taskId) { list -> list.filter { it.key != item.key } }
                }
            }
        } finally {
            kept.look(mine)
            data.refresh()
        }
    }

    // One file: made ready, checked against the largest size, sent. Null when it is on the task; else the reason.
    private suspend fun one(mine: SessionMark, taskId: String, pick: Pick, item: Upload, maxMb: Int): Any? {
        var out: Outgoing? = null
        // Sent before without hearing how that ended: what the task has now says whether it arrived.
        val again = pick.camera && kept.trying(mine, pick)
        if (again) data.refresh()
        try {
            return when (val read = reader.read(pick, item.key, maxMb * 1024L * 1024L)) {
                Read.TooBig -> AttachText.tooBig(maxMb)
                Read.Unreadable -> Say(R.string.nat_att_unreadable)
                Read.NotCleaned -> Say(R.string.nat_att_not_cleaned)
                is Read.Ready -> {
                    out = read.out
                    // After making it ready, as the web app: a large photo that was made smaller may fit.
                    if (read.out.file.length() > maxMb * 1024L * 1024L) return AttachText.tooBig(maxMb)
                    if (again && data.has(taskId, read.out.name, read.out.file.length())) {
                        kept.forget(pick)
                        return null
                    }
                    val result = data.upload(taskId, read.out.file, read.out.name, read.out.mime, read.out.width, read.out.height) { p ->
                        change(mine, taskId) { list -> list.map { if (it.key == item.key) it.copy(progress = p) else it } }
                    }
                    AttachText.reason(result).also { if (it == null) kept.forget(pick) }
                }
            }
        } finally {
            reader.done(pick, out)
        }
    }

    private fun change(mine: SessionMark, taskId: String, how: (List<Upload>) -> List<Upload>) {
        running.update(mine) { all ->
            val next = how(all[taskId].orEmpty())
            if (next.isEmpty()) all - taskId else all + (taskId to next)
        }
    }
}
