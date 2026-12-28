package nl.detussenpartij.tick.feature.attachments

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * How a picture lies in its file (the EXIF orientation, 1 to 8): a phone writes a photo as the sensor saw it and
 * notes how to turn it. The web app lets the browser turn it (`imageOrientation: 'from-image'`); here the pixels are
 * turned when the photo is saved again, and the note is gone with the rest of the EXIF data.
 */
internal class Turn(val orientation: Int) {
    /** Width and height change places. */
    val swaps: Boolean get() = orientation in 5..8

    /** Adds to [m] what puts a picture of [w] × [h] pixels upright. */
    fun apply(m: Matrix, w: Float, h: Float) {
        when (orientation) {
            2 -> { m.postScale(-1f, 1f); m.postTranslate(w, 0f) }
            3 -> { m.postRotate(180f); m.postTranslate(w, h) }
            4 -> { m.postScale(1f, -1f); m.postTranslate(0f, h) }
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            6 -> { m.postRotate(90f); m.postTranslate(h, 0f) }
            7 -> { m.postRotate(270f); m.postScale(-1f, 1f); m.postTranslate(h, w) }
            8 -> { m.postRotate(270f); m.postTranslate(0f, w) }
        }
    }

    companion object {
        val NONE = Turn(1)

        /** The orientation noted in [stream], or [NONE] when there is none or it cannot be read. */
        fun of(stream: InputStream): Turn = try {
            // Buffered: the platform then reads it as a plain stream, whatever kind of file is behind it.
            Turn(ExifInterface(stream.buffered()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL).takeIf { it in 1..8 } ?: 1)
        } catch (_: Exception) {
            NONE
        }

        /** [bitmap] upright; the same bitmap when it already is. */
        fun upright(bitmap: Bitmap, turn: Turn): Bitmap {
            if (turn.orientation == 1) return bitmap
            val m = Matrix().also { turn.apply(it, bitmap.width.toFloat(), bitmap.height.toFloat()) }
            return try {
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true).also { if (it !== bitmap) bitmap.recycle() }
            } catch (_: OutOfMemoryError) {
                bitmap
            }
        }
    }
}

/**
 * Reads what was picked through the system (`content://` addresses of the photo picker, the file picker and the
 * app's own camera folder) and makes it ready to send, as `prepare` in public/attachments.js: see [Prepare]. Needs no
 * permission: the system gave the app each address. All work is done on [AttachWork.io], never on the main thread.
 */
internal class UriReader(context: Context) : PickReader {
    private val app = context.applicationContext
    private val root: File get() = AttachPaths.root(app.cacheDir)

    class Meta(val name: String, val size: Long?, val mime: String)

    private fun open(uri: Uri): InputStream = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("no stream")

    private fun meta(pick: Pick): Meta {
        val uri = Uri.parse(pick.uri)
        var name = pick.name
        var size: Long? = null
        try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (name == null && n >= 0 && !c.isNull(n)) name = c.getString(n)
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s).takeIf { it >= 0 }
                }
            }
        } catch (_: Exception) {
            // a provider without these columns: the address itself has to do
        }
        val shown = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file"
        val mime = pick.mime ?: (try { app.contentResolver.getType(uri) } catch (_: Exception) { null })
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(shown.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        return Meta(shown, size, mime.lowercase())
    }

    /** What the phone says of [pick]: its name, size and kind. */
    suspend fun look(pick: Pick): Meta = withContext(AttachWork.io) { meta(pick) }

    override suspend fun name(pick: Pick): String = pick.name ?: withContext(AttachWork.io) { meta(pick).name }

    override suspend fun readable(pick: Pick): Boolean = withContext(AttachWork.io) {
        try {
            open(Uri.parse(pick.uri)).use { true }
        } catch (_: Exception) {
            false
        }
    }

    /** What the phone says of [pick], for the list of a new task. Reads no more than the first bytes of it. */
    suspend fun about(pick: Pick): About = withContext(AttachWork.io) {
        val meta = meta(pick)
        val kind = if (Prepare.drawing(meta.mime)) null else kindOf(pick)
        About(meta.name, meta.size, picture = kind != null, shrinks = kind != null && !Prepare.fixed(kind))
    }

    // What kind of picture it is, by what is in the file; null when it is none this phone knows.
    private fun kindOf(pick: Pick): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(Uri.parse(pick.uri)).use { BitmapFactory.decodeStream(it, null, bounds) }
        bounds.outMimeType?.lowercase()?.takeIf { bounds.outWidth > 0 && bounds.outHeight > 0 }
    } catch (_: Exception) {
        null
    }

    /** The bytes behind [pick]; throws when it can no longer be read. */
    fun stream(pick: Pick): InputStream = open(Uri.parse(pick.uri))

    /**
     * The system lends the address of something that was picked to the screen that asked, and takes it back when that
     * screen is gone. Asking to keep it (no permission of the phone: only this one photo or file) lets a new task keep
     * its files while the app is stopped, and Quick add send them after its window closed. Not every app allows it.
     */
    fun keep(uri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // then for as long as it lasts
        }
    }

    /** [pick] is not needed any more: the app can no longer read it. What the app keeps itself is its own. */
    fun giveBack(pick: Pick) {
        if (!pick.own) giveBack(Uri.parse(pick.uri))
    }

    private fun giveBack(uri: Uri) {
        try {
            app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // it was not kept
        }
    }

    /** Gives back what was picked before [before] and never used: the task it was for was not made. Not what still waits ([but]). */
    fun giveBackOld(before: Long, but: Set<String> = emptySet()) =
        app.contentResolver.persistedUriPermissions.filter { it.persistedTime < before && it.uri.toString() !in but }.forEach { giveBack(it.uri) }

    override suspend fun read(pick: Pick, key: String, maxBytes: Long): Read = withContext(AttachWork.io) {
        try {
            readNow(pick, key, maxBytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Read.Unreadable
        } catch (_: OutOfMemoryError) {
            Read.Unreadable
        }
    }

    private fun readNow(pick: Pick, key: String, maxBytes: Long): Read {
        val uri = Uri.parse(pick.uri)
        val meta = meta(pick)
        if (Prepare.drawing(meta.mime)) return asItIs(uri, meta, key, maxBytes, null, null)
        // Only the header is read here: what kind of picture it is and how large. Also of a file that does not say it
        // is a picture: some apps hand over a photo as "a file".
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // A picture this phone cannot read cannot be saved again either, and would go with the place in it.
            if (meta.mime.startsWith("image/") || open(uri).use { Notes.photo(Notes.head(it)) }) return Read.NotCleaned
            return asItIs(uri, meta, key, maxBytes, null, null)
        }
        val kind = bounds.outMimeType?.lowercase() ?: meta.mime
        if (kind !in BY_FACTORY) return other(uri, meta, key, maxBytes)
        if (kind == "image/gif" && meta.size != null && meta.size > maxBytes) return Read.TooBig
        val turn = open(uri).use { Turn.of(it) }
        val width = if (turn.swaps) bounds.outHeight else bounds.outWidth
        val height = if (turn.swaps) bounds.outWidth else bounds.outHeight
        val size = meta.size ?: count(uri, Prepare.KEEP_BELOW + 1)
        val notes = open(uri).use { if (kind == "image/gif") Notes.inGif(it, maxBytes) ?: return Read.TooBig else Notes.inPicture(kind, it) }
        // From a PNG the notes can be left out without touching the picture: a screenshot stays as sharp as it was.
        val stuck = notes && kind != "image/png"
        // The picture itself without its notes, or null when it cannot go without them.
        fun original(): Read? = when {
            stuck || kind == "image/jpeg" -> null
            notes -> withoutNotes(uri, meta, key, maxBytes, width, height)
            else -> asItIs(uri, meta, key, maxBytes, width, height)
        }
        var plan = Prepare.plan(kind, size, width, height, stuck)
        if (!plan.recode) {
            original()?.let { return it }
            plan = Prepare.plan(kind, size, width, height, notes = true)
        }
        // What cannot be saved again would go with its notes (where it was taken): rather not at all.
        val saved = recode(uri, bounds, turn, plan, key) ?: return original() ?: Read.NotCleaned
        if (Prepare.keepOriginal(kind, plan.scale, saved.length(), size, stuck)) {
            original()?.let {
                saved.delete()
                return it
            }
        }
        return photo(saved, meta, plan, maxBytes)
    }

    private fun photo(saved: File, meta: Meta, plan: Prepare.Plan, maxBytes: Long): Read {
        if (saved.length() > maxBytes) {
            saved.delete()
            return Read.TooBig
        }
        return Read.Ready(Outgoing(saved, Prepare.jpgName(meta.name), "image/jpeg", plan.width, plan.height, temp = true))
    }

    /**
     * A picture of another kind (HEIC, AVIF, the raw file of a camera, BMP): always saved again. [ImageDecoder] turns
     * it upright itself; for these kinds the turn is not only in the EXIF data, which is all [Turn] reads.
     */
    private fun other(uri: Uri, meta: Meta, key: String, maxBytes: Long): Read {
        var plan: Prepare.Plan? = null
        val raw = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
                val to = Prepare.plan(info.mimeType, 0, info.size.width, info.size.height, notes = true).also { plan = it }
                decoder.setTargetSize(to.width, to.height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (_: java.io.IOException) {
            return Read.NotCleaned
        }
        val to = plan ?: return Read.NotCleaned
        val saved = try {
            save(raw, Matrix(), to.width, to.height, key)
        } finally {
            raw.recycle()
        }
        return if (saved == null) Read.NotCleaned else photo(saved, meta, to, maxBytes)
    }

    /** The picture read coarsely, drawn upright and at its new size on white, saved as a JPEG; null when that fails. */
    private fun recode(uri: Uri, bounds: BitmapFactory.Options, turn: Turn, plan: Prepare.Plan, key: String): File? {
        // The size the stored pixels must get: the plan is for the picture upright.
        val wantW = if (turn.swaps) plan.height else plan.width
        val wantH = if (turn.swaps) plan.width else plan.height
        val options = BitmapFactory.Options().apply { inSampleSize = Prepare.sample(bounds.outWidth, bounds.outHeight, wantW, wantH) }
        val raw = open(uri).use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        try {
            val m = Matrix()
            m.setScale(wantW / raw.width.toFloat(), wantH / raw.height.toFloat())
            turn.apply(m, wantW.toFloat(), wantH.toFloat())
            return save(raw, m, plan.width, plan.height, key)
        } finally {
            raw.recycle()
        }
    }

    /** [raw], placed by [m] in [width] × [height] pixels, as a JPEG in the app's own folder; null when that fails. */
    private fun save(raw: Bitmap, m: Matrix, width: Int, height: Int, key: String): File? {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(out)
            // A JPEG has no transparency: a see-through PNG gets a white ground, as in the web app.
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(raw, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            val file = AttachPaths.outgoing(root, key, ".jpg")
            file.parentFile?.mkdirs()
            val ok = file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, Prepare.QUALITY, it) }
            if (!ok) file.delete()
            return file.takeIf { ok && it.length() > 0 }
        } finally {
            out.recycle()
        }
    }

    /**
     * The file as it is, copied into the app's folder so its size is certain. Too big is found before anything is
     * read (the size the system gives), or else while copying: the copy stops one byte past the limit. A video goes
     * without its notes.
     */
    private fun asItIs(uri: Uri, meta: Meta, key: String, maxBytes: Long, width: Int?, height: Int?): Read {
        if (meta.size != null && meta.size > maxBytes) return Read.TooBig
        val file = AttachPaths.outgoing(root, key)
        file.parentFile?.mkdirs()
        var copied = 0L
        open(uri).use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (copied <= maxBytes) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    copied += n
                }
            }
        }
        if (copied > maxBytes) {
            file.delete()
            return Read.TooBig
        }
        Notes.blankVideo(file)
        return Read.Ready(Outgoing(file, meta.name, meta.mime, width, height, temp = true))
    }

    /** A PNG as it is but for its notes; null when it is not well-formed, so the notes cannot be told from the rest. */
    private fun withoutNotes(uri: Uri, meta: Meta, key: String, maxBytes: Long, width: Int, height: Int): Read? {
        val file = AttachPaths.outgoing(root, key)
        file.parentFile?.mkdirs()
        val copied = open(uri).use { input -> file.outputStream().use { Notes.copyPng(input, it, maxBytes) } }
        if (copied != null && copied <= maxBytes) return Read.Ready(Outgoing(file, meta.name, meta.mime, width, height, temp = true))
        file.delete()
        return if (copied == null) null else Read.TooBig
    }

    /** The number of bytes behind [uri], counted while reading; stops at [cap] (more than that is all one needs to know). */
    private fun count(uri: Uri, cap: Long): Long = open(uri).use { input ->
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (total < cap) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
        }
        total
    }

    override fun done(pick: Pick, out: Outgoing?) {
        if (out != null && out.temp) out.file.delete()
        giveBack(pick)
    }

    companion object {
        /** The kinds [BitmapFactory] reads and [Turn] puts upright; every other kind goes through [other]. */
        private val BY_FACTORY = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/x-ico", "image/vnd.wap.wbmp")

        /** Removes what an upload or the camera left behind long ago (the app was stopped half-way), where it [may]. */
        fun sweep(cacheDir: File, now: Long, olderThanMs: Long = 24 * 60 * 60_000L, may: (File) -> Boolean = { true }) {
            val root = AttachPaths.root(cacheDir)
            for (dir in listOf(File(root, "out"), File(root, "camera"))) {
                dir.listFiles()?.forEach { if (it.isFile && now - it.lastModified() > olderThanMs && may(it)) it.delete() }
            }
        }
    }
}
