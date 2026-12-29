package nl.detussenpartij.tick.feature.attachments

import androidx.annotation.StringRes
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.ServerText
import nl.detussenpartij.tick.core.attachments.AttachResult
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.logic.TextCut
import java.io.File
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** A text of the app with what goes into it; an argument that is a [Say] itself is put into words first. */
internal data class Say(@param:StringRes val id: Int, val args: List<Any> = emptyList())

/** The size of a file as text (`fmtSize` in public/attachments.js): B, kB or MB, the number as the language writes it. */
internal object Sizes {
    fun of(bytes: Long, locale: Locale): Say {
        // `toLocaleString(lang, { maximumFractionDigits })`: grouped, and a half rounds away from zero.
        fun nf(value: Double, digits: Int): String = NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = digits
            minimumFractionDigits = 0
            roundingMode = RoundingMode.HALF_UP
        }.format(value)
        return when {
            bytes < 1024 -> Say(R.string.att_bytes, listOf(nf(bytes.toDouble(), 0)))
            bytes < 1024 * 1024 -> Say(R.string.att_kb, listOf(nf(bytes / 1024.0, 0)))
            else -> Say(R.string.att_mb, listOf(nf(bytes / 1024.0 / 1024.0, 1)))
        }
    }
}

/**
 * What happens to a file before it is sent (`prepare` in public/attachments.js). A picture is decoded and saved again
 * as a JPEG, which drops its EXIF data, the place it was taken included: a JPEG, a HEIC and every other kind a camera
 * makes always, a PNG or WebP only when it is large, and a WebP when it carries notes; from a PNG they are left out. A GIF, an icon and an SVG go as they are, and so
 * does what is no picture, except that the notes of a video are blanked ([Notes]). A picture this phone cannot read
 * does not go at all. (The web app still sends a HEIC as it is.)
 */
internal object Prepare {
    /** The longest side of a photo that is saved again, and the JPEG quality (0.85 in the web app). */
    const val MAX_SIDE = 2560
    const val QUALITY = 85

    /** Smaller PNGs and WebPs stay as they are. */
    const val KEEP_BELOW = 300L * 1024

    /** These may go as they are, however large: no camera makes them, and a GIF would stop moving. */
    private val STAY: Set<String> = setOf("image/gif", "image/x-ico", "image/vnd.wap.wbmp")

    /** These may go as they are when they are small and carry no notes. */
    private val STAY_SMALL: Set<String> = setOf("image/png", "image/webp")

    /** Does a picture of this kind go as it is, whatever its size? */
    fun fixed(mime: String): Boolean = mime in STAY

    /** An SVG is a text file: it goes as it is. */
    fun drawing(mime: String): Boolean = mime == "image/svg+xml"

    /**
     * @property recode decode and save again as JPEG, [width] × [height] pixels.
     * @property scale how much smaller the saved photo is (1 = as large as it was).
     */
    data class Plan(val recode: Boolean, val width: Int, val height: Int, val scale: Double)

    /**
     * What to do with a picture that is [size] bytes and [width] × [height] pixels (as it is shown: turned upright).
     * [mime] is what the phone found in the file, not what the file is called; [notes]: it carries notes that cannot be left out.
     */
    fun plan(mime: String, size: Long, width: Int, height: Int, notes: Boolean = false): Plan {
        val scale = min(1.0, MAX_SIDE.toDouble() / max(width, height))
        val stays = mime in STAY || (mime in STAY_SMALL && size <= KEEP_BELOW && scale == 1.0)
        if (stays && !notes) return Plan(false, width, height, 1.0)
        return Plan(true, max(1, Math.round(width * scale).toInt()), max(1, Math.round(height * scale).toInt()), scale)
    }

    /**
     * After saving again: is the original the better one to send? A PNG or WebP that grew as a JPEG, without [notes] that cannot be left out.
     * Any other kind is never sent as it was.
     */
    fun keepOriginal(mime: String, scale: Double, savedSize: Long, originalSize: Long, notes: Boolean = false): Boolean =
        mime in STAY_SMALL && !notes && scale == 1.0 && savedSize >= originalSize

    /** The name of a photo that was saved again: its extension becomes `.jpg` (`name.replace(/\.[^.]*$/, '') + '.jpg'`). */
    fun jpgName(name: String): String = name.replace(Regex("\\.[^.]*$"), "") + ".jpg"

    /**
     * How coarsely a picture of [width] × [height] can be read (1, 2, 4, …: every n-th pixel) and still be at least
     * [wantWidth] × [wantHeight]: a 48-megapixel photo is never whole in memory.
     */
    fun sample(width: Int, height: Int, wantWidth: Int, wantHeight: Int): Int {
        var n = 1
        while (width / (n * 2) >= wantWidth && height / (n * 2) >= wantHeight) n *= 2
        return n
    }

    /** The longest side and the most bytes a picture may have to be drawn on a screen. */
    const val DRAW_SIDE = 4096
    const val DRAW_BYTES = 32L * 1024 * 1024

    /**
     * [n], or coarser when a picture of [width] × [height] read at [n] would be more than a screen can draw: Android
     * stops the app at a bitmap over 100 MB, and the graphics chip shows nothing of one that is too long. So a very
     * long strip loses sharpness rather than its place.
     */
    fun drawable(width: Int, height: Int, n: Int): Int {
        var m = n
        while (max(width, height) / m > DRAW_SIDE || (width / m).toLong() * (height / m) * 4 > DRAW_BYTES) m *= 2
        return m
    }
}

/** The block as it is ordered (`fillAttachmentsBox`): the pictures as thumbnails first, then the other files as lines. */
internal data class AttachList(val images: List<Attachment>, val files: List<Attachment>) {
    val empty: Boolean get() = images.isEmpty() && files.isEmpty()

    companion object {
        fun of(all: List<Attachment>): AttachList = AttachList(all.filter { it.isImage }, all.filter { !it.isImage })
    }
}

/**
 * The large view (`openViewer`): which photo shows, and what previous, next and a delete do to that.
 *
 * @property index the place of the photo that shows; -1 when there is nothing to show (the view closes).
 */
internal object ViewerRules {
    /** Previous and next go round (`(n + images.length) % images.length`). */
    fun step(index: Int, by: Int, count: Int): Int = if (count <= 0) -1 else ((index + by) % count + count) % count

    /**
     * Where the view stands in [ids] when it showed [shown] at [index]: on that photo while it is there, else (it was
     * deleted) on the one that took its place, the last when it was the last; -1 when none is left.
     */
    fun place(ids: List<String>, shown: String?, index: Int): Int {
        if (ids.isEmpty()) return -1
        val at = ids.indexOf(shown)
        return if (at >= 0) at else min(max(index, 0), ids.size - 1)
    }
}

/** The words for what went wrong, as the web app says them. */
internal object AttachText {
    /** "This file is too big (at most 10 MB)." before anything is sent, in the web app's words. */
    fun tooBig(maxMb: Int): Say = Say(R.string.err_file_too_big, listOf(maxMb.toString()))

    // The app's own reasons in the form of those of the server, so that every reason is kept in the same way: by its key,
    // for the language of the moment it is read.
    val UNREADABLE = ServerError("nat.att_unreadable")
    val NOT_CLEANED = ServerError("nat.att_not_cleaned")
    val FAILED = ServerError("err.server")
    fun tooLarge(maxMb: Int): ServerError = ServerError("err.file_too_big", mapOf("max" to maxMb.toString()))

    /** Why the server refused, so that it can be kept; with nothing said the number of the answer is what is said. */
    fun why(refused: AttachResult.Refused): ServerError =
        refused.error.let { if (it.key == null && ServerText.said(it) == null) it.copy(message = refused.status.toString()) else it }

    /** The words for a reason that was kept. */
    fun words(why: ServerError): Any = when (why.key) {
        UNREADABLE.key -> Say(R.string.nat_att_unreadable)
        NOT_CLEANED.key -> Say(R.string.nat_att_not_cleaned)
        else -> refused(0, why)
    }

    /** Can the very same file still get there, once the person made room for it? Not one that is too large. */
    fun mayFitLater(why: ServerError): Boolean = why.key == "err.storage_full" || why.key == "err.too_many_files"

    /**
     * Why the server refused (`errorText` in public/i18n.js): its key in the app's own language with its numbers,
     * else the server's own sentence, else the number of the answer. Null as key and text: only the number is left.
     */
    fun refused(status: Int, error: ServerError): Any =
        ServerText.known<Any>(error, ::Say) ?: ServerText.said(error) ?: error.key ?: status.toString()

    /** Why [result] is not a success: no connection or no room in the words of this feature, or the server's reason. */
    fun reason(result: AttachResult): Any? = when (result) {
        is AttachResult.Ok -> null
        AttachResult.Offline -> Say(R.string.att_offline)
        AttachResult.NotSaved -> Say(R.string.nat_att_not_saved)
        is AttachResult.Refused -> refused(result.status, result.error)
    }

    /** "… was not added: …" (`att.failed`). */
    fun failed(name: String, reason: Any): Say = Say(R.string.att_failed, listOf(name, reason))
}

/**
 * Where the app keeps files of attachments: one folder under its cache, and nothing outside it. The folder is the
 * only one the app's file provider can reach (res/xml/attachment_paths.xml), so a file that is handed to another app
 * (a document to open, the place for the camera to put a photo) is always one from here.
 *
 * - `<owner>/<attachment id>/<name>`: a file fetched from the server, under whose account it was fetched.
 * - `out/<key>…`: a photo that is being made ready to send; gone when the upload ends.
 * - `camera/<key>.jpg`: where the camera puts a new photo; gone after the upload.
 *
 * Everything goes when the account leaves the phone ([wipe]), and the system may empty a cache when it needs room.
 */
internal object AttachPaths {
    /** The name of the folder under the cache directory; also in res/xml/attachment_paths.xml. */
    const val FOLDER = "attachments"

    /** What follows the application id in the authority of the file provider; also in the manifest. */
    const val AUTHORITY_SUFFIX = ".files"

    private const val CAMERA = "camera"

    private const val MAX_NAME = 120

    /**
     * A disk counts the name of a file in bytes and takes at most 255; a letter outside the Latin alphabet is two to
     * four of them. Some room is left for what others put behind it.
     */
    const val MAX_NAME_BYTES = 200

    fun root(cacheDir: File): File = File(cacheDir, FOLDER)

    /** The fetched file of an attachment. */
    fun fetched(root: File, owner: String, attachmentId: String, name: String): File = inside(root, plain(owner), plain(attachmentId), fileName(name))

    /** A file the app writes before an upload. */
    fun outgoing(root: File, key: String, extension: String = ""): File = inside(root, "out", plain(key) + extension)

    /** Where the camera puts the photo with this key. */
    fun camera(root: File, key: String): File = inside(root, CAMERA, plain(key) + ".jpg")

    /**
     * A name that is safe as the name of one file: no folders, no control characters, no leading dots (so never `.`
     * or `..`), not endless. The extension stays, because other apps read the kind of file from it.
     */
    fun fileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val clean = base.filter { it.code >= 0x20 && it.code != 0x7f && it !in "/\\:*?\"<>|" }.trim().trimStart('.').trim()
        if (clean.isEmpty()) return "file"
        if (clean.length <= MAX_NAME && bytes(clean) <= MAX_NAME_BYTES) return clean
        val ext = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 && '.' in clean }?.let { ".$it" }.orEmpty()
        val stem = clean.removeSuffix(ext)
        var end = min(stem.length, MAX_NAME - ext.length)
        while (end > 0 && bytes(stem.substring(0, end)) > MAX_NAME_BYTES - bytes(ext)) end--
        // Whole characters only: TextCut goes back to where the last one ends.
        return TextCut.to(stem, end).trim().ifEmpty { "file" } + ext
    }

    private fun bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    /** Letters, digits, `-` and `_` only: an id or a key as a folder name. */
    fun plain(text: String): String = text.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }.take(80).ifEmpty { "x" }

    /** [parts] under [root]; refuses anything that would not end up inside it. */
    fun inside(root: File, vararg parts: String): File {
        val file = parts.fold(root) { dir, part -> File(dir, part) }
        require(owns(root, file)) { "outside the attachments folder" }
        return file
    }

    /** Is [file] inside [root] (and not [root] itself), also after `..` and links are followed? */
    fun owns(root: File, file: File): Boolean {
        val base = root.canonicalFile
        var dir = file.canonicalFile.parentFile
        while (dir != null) {
            if (dir == base) return true
            dir = dir.parentFile
        }
        return false
    }

    /** Removes everything the app kept of attachments. With [butCamera] not the photos of the camera that nobody took from there yet. */
    fun wipe(cacheDir: File, butCamera: Boolean = false) {
        if (butCamera) root(cacheDir).listFiles().orEmpty().filter { it.name != CAMERA }.forEach { it.deleteRecursively() }
        else root(cacheDir).deleteRecursively()
    }
}
