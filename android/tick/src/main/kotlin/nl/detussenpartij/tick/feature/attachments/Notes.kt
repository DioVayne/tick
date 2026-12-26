package nl.detussenpartij.tick.feature.attachments

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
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
     * Does this PNG, WebP or GIF carry notes? Only of these the original may be sent. In a PNG that is EXIF data or a
     * text, in a WebP EXIF data or XMP, in a GIF an XMP block that names a position. What is cut short has none.
     */
    fun inPicture(kind: String, input: InputStream): Boolean = when (kind) {
        "image/png" -> chunks(input, skip = 8, big = true, PNG_NOTES)
        "image/webp" -> chunks(input, skip = 12, big = false, WEBP_NOTES)
        "image/gif" -> String(input.readBytes(), Charsets.ISO_8859_1).let { "XMP DataXMP" in it && "GPS" in it }
        else -> false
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

    /** `udta` (user data: the place, the camera), `meta` (the same in Apple's way), `uuid` (XMP). */
    private val VIDEO_NOTES = setOf("udta", "meta", "uuid")
}
