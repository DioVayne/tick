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
import nl.detussenpartij.tick.core.attachments.AttachResult
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.taskedit.AfterCreate.Sent
import nl.detussenpartij.tick.core.taskedit.AfterCreate.There
import nl.detussenpartij.tick.core.taskedit.Later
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
 * @property mime only of a copy the app made of a file of another app, for a new task that waits for the server: what
 *   kind of file it is. Kept as a photo of the camera is.
 * @property had set when it was sent and nobody knows how that ended, for what is not kept by the app itself: how many
 *   files like it the task had before.
 * @property went with [had]: the name and the size (bytes) it was sent with.
 * @property from the address it had when it was picked, once the app has the file itself.
 */
internal data class Pick(
    val uri: String,
    val name: String? = null,
    val camera: Boolean = false,
    val mime: String? = null,
    val had: Int? = null,
    val went: Pair<String, Long>? = null,
    val from: String? = null,
) {
    /** The same pick for as long as it waits, wherever its file is; each is picked once per task ([PickRules.add]). */
    val id: String get() = from ?: uri

    /** The app has the file itself ([KeptPhotos]); anything else is only lent to it. */
    val own: Boolean get() = camera || mime != null

    fun toJson(): JsonObject = buildJsonObject {
        put("uri", uri)
        name?.let { put("name", it) }
        if (camera) put("camera", true)
        mime?.let { put("mime", it) }
        had?.let { put("had", it) }
        went?.let { (name, size) ->
            put("went", name)
            put("size", size)
        }
        from?.let { put("from", it) }
    }

    companion object {
        /** The draft field of the composer the picks of a new task wait in (`v.files` in public/composer.js). */
        const val FIELD = "@attachments"

        fun list(value: JsonElement?): List<Pick> = (value as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let(::of)
        }.orEmpty()

        fun of(o: JsonObject): Pick? {
            val went = o.text("went")?.let { name -> o.number("size")?.toLong()?.let { name to it } }
            return Pick(o.text("uri") ?: return null, o.text("name"), o.flag("camera") == true, o.text("mime"), o.number("had")?.toInt(), went, o.text("from"))
        }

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

/** An upload that is waiting or running: [progress] from 0 to 1; [photo] is which photo of [KeptPhotos] it is, if any; [pick] which [Pick.id] of a new task. */
internal data class Upload(val key: String, val name: String, val progress: Float = 0f, val photo: String? = null, val pick: String? = null)

/**
 * The uploads that run, per task (`uploads` and `addFiles` in public/attachments.js). Plain Kotlin: no screen. One
 * for the whole app, so an upload goes on when its screen closes, and the panel of the task shows it again when it
 * is opened.
 *
 * Files go one after the other. What is added to a task that is there already is not queued for later: without a
 * connection [add] says so and stops. A photo that was taken for the task is not lost with that: it stays with the task
 * until it is sent ([KeptPhotos]). What was picked for a new task does wait, and goes with [send].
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
            picks.filterNot { it.own }.forEach { reader.done(it, null) }
            if (picks.any { !it.own || it.mime != null }) say(Say(R.string.att_offline))
            if (picks.any { it.camera }) say(Say(R.string.nat_att_photo_kept))
            return
        }
        val maxMb = data.maxUploadMb()
        val items = picks.map { it to Upload(newKey(), reader.name(it), photo = kept.key(it)) }
        change(mine, taskId) { it + items.map { (_, upload) -> upload } }
        try {
            for ((pick, item) in items) {
                try {
                    val end = oneAtATime.withLock(mine) { one(mine, taskId, pick, item, maxMb) }
                    if (end != null) say(AttachText.failed(item.name, end.reason))
                } finally {
                    change(mine, taskId) { list -> list.filter { it.key != item.key } }
                }
            }
        } finally {
            kept.look(mine)
            data.refresh()
        }
    }

    /**
     * Sends what was picked for a new task, now that the server has it. As [add], but what does not get there stays
     * where it waits, and is looked up on the server before it is sent once more. What is taken back meanwhile stays on
     * the phone as long as it did not go yet.
     */
    suspend fun send(later: Later): Sent = data.batch { mine ->
        val taskId = later.taskId
        val maxMb = data.maxUploadMb()
        val items = Pick.list(later.value).map { it to Upload(newKey(), reader.name(it), photo = kept.key(it), pick = it.id) }
        change(mine, taskId) { it + items.map { (_, upload) -> upload } }
        var ended = Sent.DONE
        try {
            for ((pick, item) in items) {
                val part = pick.toJson()
                val go = later.begin(part)
                val end = if (!go) null else oneAtATime.withLock(mine) {
                    one(mine, taskId, pick, item, maxMb, tried = { had, name, size -> later.replace(part, pick.copy(had = had, went = name to size).toJson()) })
                }
                change(mine, taskId) { list -> list.filter { it.key != item.key } }
                if (!go) continue
                if (end?.how == Sent.OFFLINE) return@batch Sent.OFFLINE
                val how = when {
                    end == null -> Sent.DONE
                    end.how == Sent.TROUBLE && !later.last -> Sent.TROUBLE
                    else -> later.refused { say(AttachText.failed(item.name, end.reason)) }
                }
                if (how == Sent.DONE) {
                    // A photo of the camera that was refused stays with the task: nobody else has it.
                    if (end != null && !pick.camera) kept.forget(pick)
                    if (!pick.own) reader.done(pick, null)
                    later.done(part, arrived = end == null)
                } else if (ended != Sent.TROUBLE) ended = how
            }
        } finally {
            change(mine, taskId) { list -> list.filter { up -> items.none { it.second.key == up.key } } }
            kept.look(mine)
            data.refresh()
        }
        ended
    }

    /** [pick] was taken back after it went, without an answer: is it on the task? Null: that could not be asked. */
    suspend fun there(taskId: String, pick: Pick): There? = data.batch { mine ->
        // The app's own file goes the moment the server has it.
        if (pick.own && !kept.has(mine, pick)) return@batch There.YES
        val before = (if (pick.own) kept.tried(mine, pick) else pick.had) ?: return@batch There.NO
        if (!data.refresh()) return@batch null
        val (name, size) = pick.went ?: run {
            val read = reader.read(pick, newKey(), data.maxUploadMb() * 1024L * 1024L)
            val out = (read as? Read.Ready)?.out ?: return@batch There.MAYBE
            (out.name to out.file.length()).also { if (out.temp) out.file.delete() }
        }
        if (data.count(taskId, name, size) > before) There.YES else There.NO
    }

    /** Why a file is not on the task, and whether it may still get there ([Sent]). */
    private class End(val reason: Any, val how: Sent = Sent.REFUSED)

    // One file: made ready, checked against the largest size, sent. Null when it is on the task, or when the app's own
    // file is gone (sent from the task itself meanwhile, or thrown away there). [tried] is told before one goes that the
    // app only has on loan, with how many like it the task has.
    private suspend fun one(mine: SessionMark, taskId: String, pick: Pick, item: Upload, maxMb: Int, tried: (suspend (had: Int, name: String, size: Long) -> Unit)? = null): End? {
        if (pick.own && !kept.has(mine, pick)) return null
        var out: Outgoing? = null
        // Sent before without hearing how that ended: what the task has now says whether it arrived.
        val before = if (pick.own) kept.tried(mine, pick) else pick.had
        if (before != null && !data.refresh() && tried != null) return End(Say(R.string.att_offline), Sent.OFFLINE)
        try {
            return when (val read = reader.read(pick, item.key, maxMb * 1024L * 1024L)) {
                Read.TooBig -> End(AttachText.tooBig(maxMb))
                Read.Unreadable -> End(Say(R.string.nat_att_unreadable))
                Read.NotCleaned -> End(Say(R.string.nat_att_not_cleaned))
                is Read.Ready -> {
                    out = read.out
                    // After making it ready, as the web app: a large photo that was made smaller may fit.
                    if (read.out.file.length() > maxMb * 1024L * 1024L) return End(AttachText.tooBig(maxMb))
                    val there = data.count(taskId, read.out.name, read.out.file.length())
                    if (before != null && there > before) {
                        kept.forget(pick)
                        return null
                    }
                    if (before == null) if (pick.own) kept.trying(mine, pick, there) else tried?.invoke(there, read.out.name, read.out.file.length())
                    val result = data.upload(taskId, read.out.file, read.out.name, read.out.mime, read.out.width, read.out.height) { p ->
                        change(mine, taskId) { list -> list.map { if (it.key == item.key) it.copy(progress = p) else it } }
                    }
                    val reason = AttachText.reason(result)
                    if (reason == null) kept.forget(pick)
                    reason?.let {
                        End(it, when {
                            result == AttachResult.Offline -> Sent.OFFLINE
                            result is AttachResult.Refused && result.passing -> Sent.TROUBLE
                            else -> Sent.REFUSED
                        })
                    }
                }
            }
        } finally {
            // What is lent to the app for a new task stays so until that is over.
            if (tried == null || pick.own) reader.done(pick, out) else out?.takeIf { it.temp }?.file?.delete()
        }
    }

    private fun change(mine: SessionMark, taskId: String, how: (List<Upload>) -> List<Upload>) {
        running.update(mine) { all ->
            val next = how(all[taskId].orEmpty())
            if (next.isEmpty()) all - taskId else all + (taskId to next)
        }
    }
}
