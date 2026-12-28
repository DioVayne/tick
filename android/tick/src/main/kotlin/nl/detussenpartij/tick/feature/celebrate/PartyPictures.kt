package nl.detussenpartij.tick.feature.celebrate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.settings.Celebration
import java.io.File

/**
 * The pictures of the party as the phone keeps them. They are not in the app: one is fetched from the Tick's own
 * server when it is needed (with the app's key, as every request of the app) and kept in the app's cache folder, a
 * few dozen per set at most. The folder goes when the account goes ([Party.wipe]); Android may empty it as well.
 *
 * @param folder the folder of the cache. Asking Android for it looks at the disk, so that is done with the first
 *   picture, on [io].
 */
internal class PartyPictures(private val io: CoroutineDispatcher = Dispatchers.IO, folder: () -> File) {
    constructor(dir: File, io: CoroutineDispatcher) : this(io, { dir })

    private val dir by lazy(folder)
    private val fetching = Mutex()

    /** Where the picture [name] of [set] is kept. */
    fun file(set: PartySet, name: String): File = File(File(dir, set.name.lowercase()), name + set.ext)

    private fun kept(set: PartySet, name: String): File? = file(set, name).takeIf { it.isFile && it.length() in 1..MAX_BYTES }

    /**
     * The file of a picture: the kept one, or fetched now with [fetch] (the address on the server, the file to
     * write, the time it may take). Null when it is no picture of the set, could not be fetched or is too big.
     */
    suspend fun file(set: PartySet, name: String, fetch: suspend (String, File, Int) -> Boolean): File? = withContext(io) {
        if (name !in set.names) return@withContext null
        kept(set, name) ?: fetching.withLock {
            kept(set, name) ?: run {
                val into = file(set, name)
                if (!fetch(set.path(name), into, FETCH_MS)) return@run null
                if (into.length() !in 1..MAX_BYTES) {
                    into.delete()
                    return@run null
                }
                trim(set, into)
                into
            }
        }
    }

    /** The picture ready to draw, or null: not there, or not a picture this app can read (the file is thrown away). */
    suspend fun load(set: PartySet, name: String, fetch: suspend (String, File, Int) -> Boolean): PartyArt? {
        val file = file(set, name, fetch) ?: return null
        return withContext(io) {
            val art = try {
                when (set) {
                    PartySet.ANIMALS -> CoinSvg.read(file.readText())?.let { PartyArt.Coin(CoinPicture(it)) }
                    PartySet.PIXEL -> film(file)
                }
            } catch (_: Exception) {
                null
            }
            // What the server gave is no picture (a login page, another file): not kept.
            if (art == null) file.delete()
            art
        }
    }

    private fun film(file: File): PartyArt.Film? {
        val head = file.inputStream().use { input -> ByteArray(GIF.size).also { input.read(it) } }
        if (!head.contentEquals(GIF)) return null
        var width = 0
        var height = 0
        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { _, info, _ ->
            width = info.size.width
            height = info.size.height
            // A pixel animation is 80 × 72; anything far bigger is not one.
            if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE) throw IllegalArgumentException("not a pixel animation")
        }
        return PartyArt.Film(drawable, width, height)
    }

    /** At most [MAX_FILES] per set: the ones fetched longest ago go. */
    private fun trim(set: PartySet, keep: File) {
        val all = keep.parentFile?.listFiles { f -> f.isFile && f.name.endsWith(set.ext) } ?: return
        all.filter { it != keep }.sortedByDescending { it.lastModified() }.drop(MAX_FILES - 1).forEach { it.delete() }
    }

    companion object {
        /** How many pictures per set stay on the phone (about 0.2 MB for the coins, 1 MB for the animations). */
        const val MAX_FILES = 60

        /** A coin is a few kB, an animation under 20 kB. */
        const val MAX_BYTES = 200_000L
        const val MAX_SIDE = 320

        /** A picture that takes longer than this is given up; the tick has long had its confetti then. */
        const val FETCH_MS = 8000
        private val GIF = byteArrayOf('G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte())
    }
}

/** A picture that is ready to draw. */
internal sealed interface PartyArt {
    class Coin(val picture: CoinPicture) : PartyArt

    /**
     * A pixel animation. The phone plays it ([AnimatedImageDrawable]); every frame is drawn at its own small size
     * first, so it can be shown bigger with hard pixels (`image-rendering: pixelated`).
     */
    class Film(private val drawable: Drawable, val width: Int, val height: Int) : PartyArt {
        private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        private val canvas = android.graphics.Canvas(bitmap)
        private val image = bitmap.asImageBitmap()

        init {
            drawable.setBounds(0, 0, width, height)
        }

        fun start() {
            (drawable as? AnimatedImageDrawable)?.start()
        }

        fun stop() {
            (drawable as? AnimatedImageDrawable)?.stop()
        }

        /** The animation as it is at this moment. */
        fun frame(): ImageBitmap {
            bitmap.eraseColor(0)
            drawable.draw(canvas)
            return image
        }
    }
}

/** What the parts of the party share: "Try it" in Settings, and the folder of the pictures. */
internal object Party {
    private const val DIR = "feest"

    /**
     * "Try it": show the party of this choice now, from where the screen was touched last. A screen that does not
     * listen for a while (it is on its way out) misses some; it must never keep the others from hearing of it.
     */
    val tries = MutableSharedFlow<Celebration>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun dir(context: Context): File = File(context.cacheDir, DIR)

    /** The account is gone from the phone: so are the pictures it fetched. */
    fun wipe(context: Context) {
        dir(context).deleteRecursively()
    }
}
