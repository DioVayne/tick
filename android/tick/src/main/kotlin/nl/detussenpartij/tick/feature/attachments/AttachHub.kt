package nl.detussenpartij.tick.feature.attachments

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.attachments.AttachResult
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import java.io.File
import java.io.InputStream
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import nl.detussenpartij.tick.core.design.Tell

/** [say] in the language of the app. */
internal fun Context.text(say: Say): String = getString(say.id, *say.args.map { if (it is Say) text(it) else it }.toTypedArray())

/** A short message over the screen, as `toast` in the web app: red unless it says that something went well ([ok]). */
internal fun Context.say(say: Say, ok: Boolean = false) = Tell.show(applicationContext, text(say), ok)

/** A picture of an attachment on its way to the screen. */
internal sealed interface Picture {
    data object Loading : Picture

    /** Not there: [reason] as [AttachText.reason] gives it. */
    class Failed(val reason: Any) : Picture

    class Ready(val bitmap: Bitmap) : Picture
}

/**
 * The files of attachments on the phone: fetched from the server once, kept in the app's cache under the account
 * they belong to ([AttachPaths]), and read as pictures no larger than the screen needs.
 */
internal class AttachImages(private val data: Attachments, private val root: File) {
    // A sixteenth of what the app may use, and never more than 24 MB: thumbnails are small.
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).coerceAtMost(24L * 1024 * 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val fetching = ConcurrentHashMap<String, Mutex>()

    /** The picture when it was read before, at once. */
    fun ready(a: Attachment, side: Int): Bitmap? = memory.get(key(a, side))

    /** The file of [a], fetched now when the phone does not have it; null with the reason when that fails. */
    suspend fun file(a: Attachment): Pair<File?, AttachResult> = withContext(AttachWork.io) {
        val owner = data.owner() ?: return@withContext null to AttachResult.Offline
        val file = AttachPaths.fetched(root, owner, a.id, a.name)
        fetching.getOrPut(a.id) { Mutex() }.withLock {
            if (file.isFile) return@withLock file to AttachResult.Ok()
            val res = data.download(a.id, file)
            (file.takeIf { res is AttachResult.Ok && it.isFile }) to res
        }
    }

    /**
     * [a] as a picture whose sides are at least [side] pixels where the file has them (a thumbnail that fills its
     * square), read coarsely: a large photo is never whole in memory. With [fit] the longest side is about [side]
     * instead (the large view). Never larger than a screen can draw ([Prepare.drawable]).
     */
    suspend fun picture(a: Attachment, side: Int, fit: Boolean = false): Picture {
        ready(a, side)?.let { return Picture.Ready(it) }
        val (file, res) = file(a)
        if (file == null) return Picture.Failed(AttachText.reason(res) ?: Say(R.string.nat_att_unreadable))
        val bitmap = withContext(AttachWork.io) { decode(side, fit) { file.inputStream() } } ?: return Picture.Failed(Say(R.string.nat_att_unreadable))
        memory.put(key(a, side), bitmap)
        return Picture.Ready(bitmap)
    }

    /** A photo of the phone itself, small enough for a square of [side] pixels; null when it cannot be read. */
    suspend fun small(file: File, side: Int): Bitmap? = small(side) { file.inputStream() }

    /** The same of something that was picked: [open] gives its bytes from the start, each time. */
    suspend fun small(side: Int, open: () -> InputStream): Bitmap? = withContext(AttachWork.io) { decode(side, fit = false, open) }

    private fun decode(side: Int, fit: Boolean, open: () -> InputStream): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
        else {
            val long = max(bounds.outWidth, bounds.outHeight)
            val n = if (fit) Prepare.sample(long, long, side, side) else Prepare.sample(bounds.outWidth, bounds.outHeight, side, side)
            val options = BitmapFactory.Options().apply { inSampleSize = Prepare.drawable(bounds.outWidth, bounds.outHeight, n) }
            open().use { BitmapFactory.decodeStream(it, null, options) }?.let(::drawable)?.let { raw -> Turn.upright(raw, open().use { Turn.of(it) }) }
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** [raw], made smaller when the decoder read it larger than it was asked to (not every format can be read coarsely). */
    private fun drawable(raw: Bitmap): Bitmap {
        if (max(raw.width, raw.height) <= Prepare.DRAW_SIDE && raw.byteCount <= Prepare.DRAW_BYTES) return raw
        val by = min(Prepare.DRAW_SIDE.toDouble() / max(raw.width, raw.height), sqrt(Prepare.DRAW_BYTES.toDouble() / raw.byteCount))
        val small = Bitmap.createScaledBitmap(raw, max(1, (raw.width * by).toInt()), max(1, (raw.height * by).toInt()), true)
        if (small !== raw) raw.recycle()
        return small
    }

    /** The attachment is gone: its file and pictures too. */
    suspend fun forget(a: Attachment) = withContext(AttachWork.io) {
        // Only this one: the other pictures are still on the screen or about to be.
        memory.snapshot().keys.filter { it.startsWith(a.id + "@") }.forEach { memory.remove(it) }
        val owner = data.owner() ?: return@withContext
        try {
            AttachPaths.fetched(root, owner, a.id, a.name).parentFile?.deleteRecursively()
        } catch (_: Exception) {
            // nothing kept, nothing to remove
        }
    }

    fun clear() = memory.evictAll()

    private fun key(a: Attachment, side: Int) = a.id + "@" + side
}

/**
 * What the feature keeps for one data layer (one in the app): the uploads that run and the pictures that were read.
 * It outlives every screen, so an upload goes on after its panel was closed.
 */
internal class AttachHub private constructor(context: Context, val repo: TickRepository) {
    private val app = context.applicationContext
    val root: File = AttachPaths.root(app.cacheDir)
    val uris = UriReader(app)
    val reader: PickReader = uris
    val images = AttachImages(repo.attachments, root)
    val kept = KeptPhotos(repo.attachments, app.filesDir, app.cacheDir, knows = { repo.task(it) != null })
    val uploads = AttachUploads(repo.attachments, reader, kept, say = { app.say(it) })

    /** What was picked for the task [task], as it is to be sent: a copy of what the app only has on loan ([KeptPhotos.copy]). */
    suspend fun own(mark: SessionMark, task: String, picks: List<Pick>): List<Pick> {
        val maxBytes = repo.attachments.maxUploadMb() * 1024L * 1024L
        return kept.keep(mark, picks, task).map { pick ->
            if (pick.own) return@map pick
            val about = uris.look(pick)
            // A photo is made smaller before it goes; anything else larger than the server takes is refused anyway.
            val most = if (about.mime.startsWith("image/")) maxOf(PICTURE_BYTES, maxBytes) else maxBytes
            if (about.size != null && about.size > most) return@map pick
            kept.copy(mark, task, pick, about.name, about.mime, most) { uris.stream(pick) }?.also { giveBack(pick) } ?: pick
        }
    }

    /** [pick] is not needed any more. Its address stays readable when it was picked once more and that one still waits. */
    suspend fun giveBack(pick: Pick) {
        if (!pick.own && lent().none { it.uri == pick.uri && it.id != pick.id }) uris.giveBack(pick)
    }

    /**
     * [a] is about to be deleted from the task. When it is a file that still waits here, because the answer to it was
     * lost, that wait is over first: it would be sent again, and be back.
     */
    suspend fun notAgain(taskId: String, a: Attachment) {
        val waiting = repo.later.all().filter { it.task == taskId && it.field == Pick.FIELD }.flatMap { Pick.list(it.value) }
        uploads.waitsAs(taskId, a, waiting)?.let { AfterCreates.settled(app, repo, taskId, AttachmentsFeature, it.toJson()) }
    }

    /** What waits for a task and is still only lent to the app. */
    suspend fun lent(): List<Pick> = repo.later.all().filter { it.field == Pick.FIELD }.flatMap { Pick.list(it.value) }.filterNot { it.own }

    /** A picture of something that was picked, for a square of [side] pixels; null when it cannot be shown. */
    suspend fun small(pick: Pick, side: Int): Bitmap? = images.small(side) { uris.stream(pick) }

    companion object {
        /** A photo of a camera is not larger than this. */
        private const val PICTURE_BYTES = 64L * 1024 * 1024

        private val hubs = WeakHashMap<TickRepository, AttachHub>()

        @Synchronized
        fun of(context: Context, repo: TickRepository): AttachHub = hubs.getOrPut(repo) {
            AttachHub(context, repo).also { hub ->
                // What a stopped app left half-way goes, off the main thread.
                thread(name = "tick-attachments-sweep", isDaemon = true) {
                    hub.kept.sweep()
                    try {
                        val waits = runBlocking { hub.lent() }.mapTo(HashSet()) { it.uri }
                        hub.uris.giveBackOld(before = System.currentTimeMillis() - KeptPhotos.LOOSE_MS, but = waits)
                    } catch (_: Exception) {
                        // the store does not open: another time
                    }
                }
            }
        }

        /**
         * The account left the phone (logout, a key the server no longer takes, another login): every file the app
         * kept of attachments goes, and the pictures in memory with them. Photos that were not sent yet stay when the
         * same person [mayReturn], as every other change that was not sent.
         */
        @Synchronized
        fun wipe(context: Context, mayReturn: Boolean = false) {
            hubs.values.forEach { it.images.clear() }
            AttachPaths.wipe(context.applicationContext.cacheDir, butCamera = mayReturn)
            if (mayReturn) return
            File(context.applicationContext.filesDir, KeptPhotos.FOLDER).deleteRecursively()
            UriReader(context).giveBackOld(before = Long.MAX_VALUE)
        }
    }
}

/**
 * Handing a file of an attachment to another app. Always as a `content://` address of the app's own file provider,
 * which only reaches the attachments folder ([AttachPaths]), and with read access for that one address through the
 * intent: never a `file://` address, never a path outside the folder (the provider refuses one).
 */
internal object AttachOpen {
    fun authority(context: Context): String = context.packageName + AttachPaths.AUTHORITY_SUFFIX

    /** The address other apps get for [file]; throws when the file is not in the attachments folder. */
    fun uri(context: Context, file: File): Uri {
        require(AttachPaths.owns(AttachPaths.root(context.cacheDir), file)) { "not a file of an attachment" }
        return FileProvider.getUriForFile(context, authority(context), file)
    }

    /** What kind of file this is, for the app that opens it: the type it was uploaded with, else by its extension. */
    fun type(a: Attachment): String = a.mime.takeIf { it != "application/octet-stream" && '/' in it }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(a.name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

    /** The intent that opens [file] in an app that can show it. */
    fun view(context: Context, file: File, a: Attachment): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri(context, file), type(a)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** The intent that offers [file] to other apps (the share sheet), for when none can open it. */
    fun send(context: Context, file: File, a: Attachment): Intent {
        val uri = uri(context, file)
        val send = Intent(Intent.ACTION_SEND).setType(type(a)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(a.name, uri)
        return Intent.createChooser(send, a.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Opens [file] with another app, or offers it to one; false when the phone has no app for either. */
    fun open(context: Context, file: File, a: Attachment): Boolean {
        for (intent in listOf(view(context, file, a), send(context, file, a))) {
            try {
                // From anything but a screen (an upload that ended after its screen closed) the system wants this said.
                if (!context.isScreen()) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // no app that opens this kind of file: the share sheet is next
            } catch (_: SecurityException) {
                // an app that may not be started from here
            }
        }
        return false
    }
}

private tailrec fun Context.isScreen(): Boolean = when (this) {
    is Activity -> true
    is ContextWrapper -> baseContext.isScreen()
    else -> false
}
