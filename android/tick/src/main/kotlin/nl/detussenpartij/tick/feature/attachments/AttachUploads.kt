package nl.detussenpartij.tick.feature.attachments

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.attachments.AttachResult
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.net.ServerError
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
 * What the task had of files with the same name and size when one was sent. It says afterwards which of them can be that
 * one, when its answer never came: their [ids], or only how many ([count]) when an older version of the app sent it.
 */
internal data class Before(val count: Int, val ids: Set<String>?) {
    constructor(like: List<Attachment>) : this(like.size, like.mapTo(LinkedHashSet()) { it.id })

    /** Those of [like] that came after it. Of an older version all of them: which is new was not written down. */
    fun since(like: List<Attachment>): List<Attachment> = if (ids != null) like.filterNot { it.id in ids } else like.takeIf { it.size > count }.orEmpty()

    fun into(o: JsonObjectBuilder) {
        o.put("had", count)
        ids?.let { o.put("ids", JsonArray(it.map(::JsonPrimitive))) }
    }

    companion object {
        fun of(o: JsonObject): Before? = o.number("had")?.toInt()?.let { had -> Before(had, (o["ids"] as? JsonArray)?.mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.content }) }
    }
}

/**
 * Something that was picked to attach: a photo or a file of another app (a `content://` address the system gave),
 * or a new photo of the camera.
 *
 * @property name what it is called, once known.
 * @property camera a photo the camera made for this app: kept until the server has it ([KeptPhotos]).
 * @property mime only of a copy the app made of a file of another app, that waits for the server: what kind of file it is.
 *   Kept as a photo of the camera is.
 * @property had set when it was sent and nobody knows how that ended, for what is not kept by the app itself.
 * @property went with [had]: the name and the size (bytes) it was sent with.
 * @property from the address it had when it was picked, once the app has the file itself.
 * @property added only of what was added to a task that was there already: a name of its own, because the same address can
 *   be picked again for it, also while the first still waits.
 */
internal data class Pick(
    val uri: String,
    val name: String? = null,
    val camera: Boolean = false,
    val mime: String? = null,
    val had: Before? = null,
    val went: Pair<String, Long>? = null,
    val from: String? = null,
    val added: String? = null,
) {
    /** The same pick for as long as it waits, wherever its file is; for a new task each is picked once ([PickRules.add]). */
    val id: String get() = added ?: from ?: uri

    /** The app has the file itself ([KeptPhotos]); anything else is only lent to it. */
    val own: Boolean get() = camera || mime != null

    fun toJson(): JsonObject = buildJsonObject {
        put("uri", uri)
        name?.let { put("name", it) }
        if (camera) put("camera", true)
        mime?.let { put("mime", it) }
        had?.into(this)
        went?.let { (name, size) ->
            put("went", name)
            put("size", size)
        }
        from?.let { put("from", it) }
        added?.let { put("added", it) }
    }

    companion object {
        /** The draft field of the composer the picks of a new task wait in (`v.files` in public/composer.js). */
        const val FIELD = "@attachments"

        fun list(value: JsonElement?): List<Pick> = (value as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let(::of)
        }.orEmpty()

        fun of(o: JsonObject): Pick? {
            val went = o.text("went")?.let { name -> o.number("size")?.toLong()?.let { name to it } }
            return Pick(o.text("uri") ?: return null, o.text("name"), o.flag("camera") == true, o.text("mime"), Before.of(o), went, o.text("from"), o.text("added"))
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
    /** What the pick is called, for the messages about it. */
    suspend fun name(pick: Pick): String

    /** Can it (still) be read? */
    suspend fun readable(pick: Pick): Boolean

    /** Makes the pick ready: a photo saved again where the rules say so ([Prepare]), anything else as it is. */
    suspend fun read(pick: Pick, key: String, maxBytes: Long): Read

    /** The upload of [pick] has ended, however: remove what was made for it (never what was picked). */
    fun done(pick: Pick, out: Outgoing?)
}

/** An upload that is waiting or running: [progress] from 0 to 1; [photo] is which photo of [KeptPhotos] it is, if any; [pick] which [Pick.id]. */
internal data class Upload(val key: String, val name: String, val progress: Float = 0f, val photo: String? = null, val pick: String? = null)

/**
 * The uploads that run, per task (`uploads` in public/attachments.js). Plain Kotlin: no screen. One for the whole app, so
 * an upload goes on when its screen closes, and the task shows it again when it is opened.
 *
 * Files go one after the other. All of them wait in the phone's store until the server has them, for a new task and for one
 * that was there already (`AfterCreates`): this is what sends them.
 *
 * **Did it arrive?** An answer can be lost, and the app can be ended while a file is on its way. Before a file goes, the
 * files on the task that look like it are written down ([Before]). Afterwards one that looks like it and is new is fetched
 * and compared: only the very same bytes count as this file. Name and size do not say enough (two scans can have both), and
 * a file that is taken for another is lost; one that is sent twice is not. Every try has the same key
 * ([KeptPhotos.uploadKey]), so a server that knows keys stores the file once, also when it was still storing it while the
 * app looked.
 *
 * @param say shows a message (a toast).
 */
internal class AttachUploads(
    private val data: Attachments,
    private val reader: PickReader,
    private val kept: KeptPhotos,
    private val say: (Say) -> Unit,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) {
    // Of one login: a shared task can be on the phone for the next person too, who does not see what this one sends.
    private val running = data.perLogin<Map<String, List<Upload>>>(emptyMap())

    /** Per task id: what is being uploaded to it now, in the order it was picked. */
    val state: StateFlow<Map<String, List<Upload>>> = running.flow

    /**
     * Sends what was picked for a task that the server has, one file after the other (`addFiles`). A no of the server is a
     * message with the name of the file and the reason, and stays with the task ([KeptPhotos.refused]); the next file goes on. What does not get there stays where it
     * waits, and is looked up on the server before it is sent once more. What is taken back meanwhile stays on the phone as
     * long as it did not go yet. Afterwards the tasks are fetched again.
     *
     * The whole batch is for the login it began under: when that ends the files that wait are not sent any more, and
     * nothing is said about them (the person who picked them is gone).
     */
    suspend fun send(later: Later): Sent = data.batch { mine ->
        val taskId = later.taskId
        val maxMb = data.maxUploadMb()
        val items = Pick.list(later.value).map { it to Upload(newKey(), reader.name(it), photo = kept.key(it), pick = it.id) }
        change(mine, taskId) { it + items.map { (_, upload) -> upload } }
        // What turned out to be on the task already, each for one file: two that are the same count as two.
        val found = HashSet<String>()
        var ended = Sent.DONE
        try {
            for ((pick, item) in items) {
                val part = pick.toJson()
                val go = later.begin(part)
                val end = if (!go) null else one(mine, taskId, pick, item, maxMb, found, still = { later.begin(part) }) { had, name, size -> later.replace(part, pick.copy(had = had, went = name to size).toJson()) }
                fun over() = change(mine, taskId) { list -> list.filter { it.key != item.key } }
                // One that arrived keeps its full bar until its line goes; the task has the attachment by then.
                if (!go || end != null) over()
                if (!go || end === STOPPED) continue
                if (end?.how == Sent.OFFLINE) return@batch Sent.OFFLINE
                val how = when {
                    end == null -> Sent.DONE
                    // Not the end of it, however often: the server has the file.
                    end.how == Sent.BUSY || end.how == Sent.TROUBLE && !later.last -> end.how
                    // Added to a task that was there: whoever did it hears so too when that task is gone by now.
                    else -> later.refused(always = pick.added != null) { if (mine.live) say(AttachText.failed(item.name, AttachText.words(end.why))) }
                }
                if (how == Sent.DONE) {
                    // Only of a task that is there; for one that is gone nothing is left to look at.
                    if (end != null && later.known) kept.refused(mine, taskId, pick, item.name, end.why, again = end.how == Sent.TROUBLE || AttachText.mayFitLater(end.why))
                    // A photo of the camera stays all the same: nobody else has it.
                    else if (end != null && !pick.camera) kept.forget(pick)
                    kept.look(mine)
                    if (!pick.own) reader.done(pick, null)
                    later.done(part, arrived = end == null)
                    over()
                } else if (ended != Sent.TROUBLE && (ended != Sent.BUSY || how == Sent.TROUBLE)) ended = how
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
        val out = (reader.read(pick, newKey(), data.maxUploadMb() * 1024L * 1024L) as? Read.Ready)?.out
        try {
            if (out != null) arrived(out, before.since(data.like(taskId, out.name, out.file.length())), HashSet())
            // It cannot be compared any more.
            else if (pick.went?.let { (name, size) -> before.since(data.like(taskId, name, size)).isEmpty() } == true) There.NO else There.MAYBE
        } finally {
            out?.takeIf { it.temp }?.file?.delete()
        }
    }

    /**
     * Which of [picks], that wait for the task, is its attachment [a]: it went, and nobody told the phone that it arrived.
     * Null: none of them, or that cannot be said now.
     */
    suspend fun waitsAs(taskId: String, a: Attachment, picks: List<Pick>): Pick? = data.batch { mine ->
        picks.firstOrNull { pick ->
            val before = if (pick.own) kept.tried(mine, pick) else pick.had
            if (before == null || before.since(data.like(taskId, a.name, a.size)).none { it.id == a.id }) return@firstOrNull false
            val out = (reader.read(pick, newKey(), data.maxUploadMb() * 1024L * 1024L) as? Read.Ready)?.out ?: return@firstOrNull false
            try {
                out.file.length() == a.size && arrived(out, listOf(a), HashSet()) == There.YES
            } finally {
                if (out.temp) out.file.delete()
            }
        }
    }

    /** Why a file is not on the task, and whether it may still get there ([Sent]). */
    private class End(val why: ServerError, val how: Sent = Sent.REFUSED)

    // Taken back, or found on the task and deleted there, while the app was still looking: it does not go once more.
    private val STOPPED = End(ServerError.NONE)

    // Nothing is said about it: it waits.
    private val OFFLINE = End(ServerError.NONE, Sent.OFFLINE)

    // One file: made ready, checked against the largest size, sent. Null when it is on the task, or when the app's own
    // file is gone (sent, or thrown away). [tried] is told before one goes that the app only has on loan, with what the task
    // has that looks like it. [still]: does it still wait?
    private suspend fun one(
        mine: SessionMark,
        taskId: String,
        pick: Pick,
        item: Upload,
        maxMb: Int,
        found: MutableSet<String>,
        still: suspend () -> Boolean,
        tried: suspend (had: Before, name: String, size: Long) -> Unit,
    ): End? {
        if (pick.own && !kept.has(mine, pick)) return null
        // Sent before without hearing how that ended: what the task has now says whether it arrived.
        var before = if (pick.own) kept.tried(mine, pick) else pick.had
        if (before != null && !data.refresh()) return OFFLINE
        val out = when (val read = reader.read(pick, item.key, maxMb * 1024L * 1024L)) {
            Read.TooBig -> return End(AttachText.tooLarge(maxMb))
            Read.NotCleaned -> return End(AttachText.NOT_CLEANED)
            // Not to be sent again. When the task has got one like it since, it is most likely there: not "was not added".
            Read.Unreadable -> return if (before != null && pick.went?.let { (name, size) -> before.since(data.like(taskId, name, size)).isNotEmpty() } == true) null else End(AttachText.UNREADABLE)
            is Read.Ready -> read.out
        }
        try {
            // After making it ready, as the web app: a large photo that was made smaller may fit.
            if (out.file.length() > maxMb * 1024L * 1024L) return End(AttachText.tooLarge(maxMb))
            // Is it on the task after all? Null: no, or there is no telling, and it is to be sent (once more).
            suspend fun look(had: Before): There? = arrived(out, had.since(data.like(taskId, out.name, out.file.length())), found).also { if (it == There.YES) kept.forget(taskId, pick) }
            if (before != null) when (look(before)) {
                There.YES -> return null
                There.NO -> if (!still()) return STOPPED
                There.MAYBE -> return End(AttachText.FAILED, Sent.TROUBLE)
                null -> return OFFLINE
            }
            if (before == null) {
                before = Before(data.like(taskId, out.name, out.file.length()))
                if (pick.own) kept.trying(mine, pick, before) else tried(before, out.name, out.file.length())
            }
            val result = data.upload(taskId, out.file, out.name, out.mime, out.width, out.height, kept.uploadKey(taskId, pick)) { p ->
                change(mine, taskId) { list -> list.map { if (it.key == item.key) it.copy(progress = p) else it } }
            }
            val end = when (result) {
                is AttachResult.Ok -> {
                    kept.forget(taskId, pick)
                    return null
                }
                is AttachResult.Refused -> End(AttachText.why(result), if (result.storing) Sent.BUSY else if (result.passing) Sent.TROUBLE else Sent.REFUSED)
                // [AttachResult.NotSaved] is only of a download.
                AttachResult.Offline, AttachResult.NotSaved -> OFFLINE
            }
            // No answer, or none of Tick itself: the server may have it all the same. Looked at once, when that can be.
            if (end.how != Sent.REFUSED && data.refresh() && look(before) == There.YES) return null
            return end
        } finally {
            if (out.temp) out.file.delete()
        }
    }

    // Is [out] one of [these]? Only the same bytes are the same file. [found]: these are another one already. Null: no
    // connection to look; MAYBE: the server cannot say it now.
    private suspend fun arrived(out: Outgoing, these: List<Attachment>, found: MutableSet<String>): There? {
        for (a in these) {
            if (a.id in found) continue
            val theirs = File(out.file.path + ".there")
            try {
                when (val got = data.download(a.id, theirs)) {
                    is AttachResult.Ok -> if (withContext(AttachWork.io) { same(theirs, out.file) }) {
                        found += a.id
                        return There.YES
                    }
                    AttachResult.Offline -> return null
                    // Gone again, or no room to look: rather once more than not at all.
                    AttachResult.NotSaved -> Unit
                    is AttachResult.Refused -> if (got.passing) return There.MAYBE
                }
            } finally {
                theirs.delete()
            }
        }
        return There.NO
    }

    private fun same(a: File, b: File): Boolean {
        if (a.length() != b.length()) return false
        a.inputStream().buffered().use { x ->
            b.inputStream().buffered().use { y ->
                while (true) {
                    val byte = x.read()
                    if (byte != y.read()) return false
                    if (byte < 0) return true
                }
            }
        }
    }

    private fun change(mine: SessionMark, taskId: String, how: (List<Upload>) -> List<Upload>) {
        running.update(mine) { all ->
            val next = how(all[taskId].orEmpty())
            if (next.isEmpty()) all - taskId else all + (taskId to next)
        }
    }
}
