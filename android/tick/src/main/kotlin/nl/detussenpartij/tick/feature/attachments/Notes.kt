package nl.detussenpartij.tick.feature.attachments

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * What a picture or a video says about itself besides the picture: the camera, the time, and often the place where it
 * was taken. Nothing here looks for the place itself: all notes count, so none is missed because it is written in
 * another way.
 */
internal object Notes {
    /** The first bytes of [input], for [photo]. */
    fun head(input: InputStream): ByteArray {
        val head = ByteArray(HEAD)
        var n = 0
        while (n < HEAD) n += input.read(head, n, HEAD - n).also { if (it < 0) return head.copyOf(n) }
        return head
    }

    /**
     * Do these first bytes belong to a photo, whatever the file is called? The kinds that not every phone can read:
     * HEIC, HEIF and AVIF, and TIFF, which the raw files of most cameras are too.
     */
    fun photo(head: ByteArray): Boolean {
        fun text(from: Int) = if (head.size < from + 4) "" else String(head, from, 4, Charsets.ISO_8859_1)
        return text(0) == "II*\u0000" || text(0) == "MM\u0000*" || (text(4) == "ftyp" && text(8) in PHOTO_BRANDS)
    }

    /**
     * Does this PNG or WebP carry notes? In a PNG that is EXIF data or a text, in a WebP EXIF data or XMP. What is cut
     * short has none.
     */
    fun inPicture(kind: String, input: InputStream): Boolean = when (kind) {
        "image/png" -> chunks(input, skip = 8, big = true, PNG_NOTES)
        "image/webp" -> chunks(input, skip = 12, big = false, WEBP_NOTES)
        else -> false
    }

    /**
     * Does this GIF carry an XMP block that names a position? Null when it is more than [maxBytes]: no more than one
     * byte past that is read, and only a small piece of it is in memory at a time.
     */
    fun inGif(input: InputStream, maxBytes: Long): Boolean? {
        val found = HashSet<String>()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        var before = "" // the end of the last piece: a word can lie across two
        while (true) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), maxBytes + 1 - total).toInt())
            if (n < 0) return found.size == GIF_NOTES.size
            total += n
            if (total > maxBytes) return null
            val text = before + String(buf, 0, n, Charsets.ISO_8859_1)
            GIF_NOTES.filterTo(found) { it in text }
            before = text.takeLast(GIF_NOTES.maxOf { it.length } - 1)
        }
    }

    /**
     * Copies a PNG without its notes: each block stands on its own (length, name, data, check), so the others go over
     * as they are and the picture stays the same to the pixel. What comes after the last block is left out too. Gives
     * the number of bytes written, which stops soon after [maxBytes], or null when this is no well-formed PNG.
     */
    fun copyPng(input: InputStream, output: OutputStream, maxBytes: Long): Long? {
        val data = DataInputStream(input.buffered())
        val out = DataOutputStream(output)
        val buf = ByteArray(64 * 1024)
        var total = 8L
        try {
            val signature = data.readLong()
            if (signature != PNG) return null
            out.writeLong(signature)
            while (total <= maxBytes) {
                val length = data.readInt()
                val name = data.readInt()
                if (length < 0) return null
                if (total == 8L && name(name) != "IHDR") return null
                if (name(name) in PNG_NOTES) {
                    skip(data, length + 4L)
                    continue
                }
                out.writeInt(length)
                out.writeInt(name)
                var left = length + 4L
                total += 8 + left
                if (total > maxBytes) break
                while (left > 0) {
                    val n = data.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n < 0) return null
                    out.write(buf, 0, n)
                    left -= n
                }
                if (name(name) == "IEND") break
            }
        } catch (_: EOFException) {
            return null
        }
        return total
    }

    /** Walks the blocks of a PNG (length, name, data, check) or a WebP (name, length, data) and looks for one of [names]. */
    private fun chunks(input: InputStream, skip: Long, big: Boolean, names: Set<String>): Boolean {
        val data = DataInputStream(input.buffered())
        try {
            skip(data, skip)
            while (true) {
                val a = data.readInt()
                val b = data.readInt()
                if (name(if (big) b else a) in names) return true
                val length = (if (big) a else Integer.reverseBytes(b)).toLong() and 0xFFFFFFFFL
                skip(data, if (big) length + 4 else length + (length and 1))
            }
        } catch (_: EOFException) {
            return false
        }
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        // `skip` may do less than it was asked, and nothing at the end; a byte that is read tells the two apart.
        while (left > 0) left -= input.skip(left).takeIf { it > 0 } ?: if (input.read() < 0) throw EOFException() else 1L
    }

    /**
     * Takes the notes out of a video (MP4, MOV, 3GP; an audio recording is the same kind of file), in place: the
     * blocks that hold them become free space of zeros, so nothing else moves and the video plays as before. Any
     * other file is left as it is.
     */
    fun blankVideo(file: File) {
        RandomAccessFile(file, "rw").use { f ->
            if (f.length() < 12) return
            f.seek(4)
            if (name(f.readInt()) != "ftyp") return
            blank(f, 0, f.length(), depth = 0)
        }
    }

    private fun blank(f: RandomAccessFile, from: Long, to: Long, depth: Int) {
        var at = from
        while (at + 8 <= to) {
            f.seek(at)
            val short = f.readInt().toLong() and 0xFFFFFFFFL
            val name = name(f.readInt())
            val head = if (short == 1L) 16L else 8L
            val size = when (short) {
                0L -> to - at // to the end of the file
                1L -> if (at + 16 <= to) f.readLong() else return
                else -> short
            }
            if (size < head || size > to - at) return // not what it says it is: leave the rest alone
            when {
                name in VIDEO_NOTES -> {
                    f.seek(at + 4)
                    f.write("free".toByteArray(Charsets.ISO_8859_1))
                    f.seek(at + head)
                    val zeros = ByteArray(64 * 1024)
                    var left = size - head
                    while (left > 0) left -= minOf(left, zeros.size.toLong()).also { f.write(zeros, 0, it.toInt()) }
                }
                // The film and its tracks are blocks with blocks in them.
                (name == "moov" || name == "trak") && depth < 2 -> blank(f, at + head, at + size, depth + 1)
            }
            at += size
        }
    }

    private fun name(n: Int): String = String(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()), Charsets.ISO_8859_1)

    private const val HEAD = 12
    private val PHOTO_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis")
    private val PNG_NOTES = setOf("eXIf", "iTXt", "tEXt", "zTXt")
    private val WEBP_NOTES = setOf("EXIF", "XMP ")
    private val GIF_NOTES = setOf("XMP DataXMP", "GPS")

    /** The first eight bytes of every PNG. */
    private const val PNG = -0x76AFB1B8F2F5E5F6L

    /** `udta` (user data: the place, the camera), `meta` (the same in Apple's way), `uuid` (XMP). */
    private val VIDEO_NOTES = setOf("udta", "meta", "uuid")
}
