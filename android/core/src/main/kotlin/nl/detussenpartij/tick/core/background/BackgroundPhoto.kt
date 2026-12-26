package nl.detussenpartij.tick.core.background

import android.graphics.ImageDecoder
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.account.SessionLock
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The photo of the account that lies behind the lists (`applyBackground` in public/theme.js). The app only shows it:
 * choosing and removing is done on the Tick's own page. Get it with `TickRepository.background`.
 *
 * Which photo there is, is its version in the settings of the account ([AccountSettings.background]); the photo itself
 * (`GET /api/background`) is fetched once per version and kept on the phone, in a folder of its own for each login.
 * One photo is in memory, no larger than the screen needs.
 *
 * Nothing about it is ever told as an error: a server that does not give it to the app (403), that has none (404), no
 * connection or a file that is not a picture all mean the app looks as it does without a photo.
 *
 * @param read a file as a picture that covers a window of these sides, or null when it is none.
 */
class BackgroundPhoto internal constructor(
    private val store: LocalStore,
    private val sessions: Sessions,
    private val api: Api,
    private val settings: AccountSettings,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    internal var read: (file: File, width: Int, height: Int) -> ImageBitmap? = ::decode,
) {
    /**
     * The photo of the login that is there now.
     *
     * @property image null: the phone has the photo and is still reading it. The screens keep room for it already, so
     *   nothing moves when it comes.
     */
    class Shown(val version: String, val image: ImageBitmap?)

    /** A version not to ask the server for again before [until]. */
    private class Refused(val version: String, val until: Long)

    private val photo = SessionValue<Shown?>(sessions, null)
    private val refused = SessionValue<Refused?>(sessions, null)
    private val askedAt = SessionValue<Long?>(sessions, null)
    private val lock = SessionLock()

    /** What lies behind the lists now; null for nothing. Empty again in the same step in which a login ends. */
    val shown: StateFlow<Shown?> = photo.flow

    /**
     * Keeps [shown] up to date for as long as it runs, for the login that is there: call it while the app's screens
     * are open. [width] and [height] are the size of the window in pixels; [folder] says where the files are kept and is
     * asked on a background thread.
     */
    suspend fun watch(width: Int, height: Int, folder: () -> File) = sessions.work { mark ->
        coroutineScope {
            val rounds = MutableStateFlow(0)
            launch {
                // After a round of the sync there is a connection: the moment to ask what could not be asked before.
                store.meta(Meta.LAST_SYNC).distinctUntilChanged().collect { at ->
                    if (at == null) return@collect
                    askVersion(mark)
                    rounds.update { it + 1 }
                }
            }
            val version: Flow<String?> = settings.background
            combine(version, rounds) { v, _ -> v }.conflate().collect { v -> lock.withLock(mark) { withContext(io) { show(mark, folder(), v, width, height) } } }
        }
    }

    /** Lets go of the photo in memory (its feature is switched off). The file stays: it is the same photo later. */
    fun forget() {
        sessions.peek()?.let { photo.set(it, null) }
    }

    /**
     * The version comes with the settings of the account, which a sync does not fetch: asked for after the app started
     * and then once an hour. The blocks of Settings ask for them too, and the page the photo is chosen on when it closes.
     */
    private suspend fun askVersion(mark: SessionMark) {
        val last = askedAt.value
        if (last != null && clock() - last in 0 until AGAIN_MS) return
        // A login or a server that does not give the settings to the app: there is no version to find out.
        if (settings.access.first() != SettingsAccess.OK) return
        if (settings.load() != Online.Offline) askedAt.set(mark, clock())
    }

    private fun show(mark: SessionMark, root: File, version: String?, width: Int, height: Int) {
        // A login that is over: what it left is taken away with the rest of the account (`SyncHooks.accountWiped`).
        if (!mark.live) return
        val home = File(root, Attachments.ownerKey(mark))
        if (version == null) {
            photo.set(mark, null)
            mark.ifLive { sweep(root, null) }
            return
        }
        if (photo.value?.let { it.version == version && it.image != null } == true) return
        var file = File(home, version)
        if (!file.isFile) {
            when (fetch(mark, version, file)) {
                Fetched.HERE -> Unit
                Fetched.NONE -> {
                    photo.set(mark, null)
                    return
                }
                // Not now: what lay there stays, and after a start of the app the last one the phone has.
                Fetched.LATER -> {
                    if (photo.value != null) return
                    file = home.listFiles()?.filter { AccountSettings.BACKGROUND.matches(it.name) }?.maxByOrNull { it.name.toLong() } ?: return
                }
            }
        }
        if (photo.value == null) photo.set(mark, Shown(file.name, null))
        val image = read(file, width, height)
        if (image == null) {
            // Not a picture, or a damaged one. Gone from the phone, so a next start of the app may fetch it whole.
            file.delete()
            refused.set(mark, Refused(file.name, Long.MAX_VALUE))
            photo.set(mark, null)
            return
        }
        photo.set(mark, Shown(file.name, image))
        mark.ifLive { sweep(root, file) }
    }

    private enum class Fetched { HERE, NONE, LATER }

    private fun fetch(mark: SessionMark, version: String, into: File): Fetched {
        val no = refused.value?.takeIf { it.version == version }
        if (no != null && clock() < no.until) return if (no.until == Long.MAX_VALUE) Fetched.NONE else Fetched.LATER
        val part = File(into.parentFile, "$version.new")
        val res = api.download(mark, "/api/background?v=$version", part)
        val status = when (res) {
            is ApiResult.Ok -> {
                // In one step with the login still being there: a logout that comes now finds the file and removes it.
                var kept = false
                mark.ifLive { kept = part.renameTo(into) }
                if (kept) return Fetched.HERE
                part.delete()
                into.parentFile?.delete()
                0
            }
            ApiResult.Offline -> return Fetched.LATER
            is ApiResult.Refused -> res.status
            is ApiResult.Failed -> res.status
            is ApiResult.Unauthorized -> 0
        }
        // No is no for this version, until the app starts again. A server in trouble is asked again after a while.
        val never = status in 400..499
        refused.set(mark, Refused(version, if (never) Long.MAX_VALUE else clock() + AGAIN_MS))
        return if (never) Fetched.NONE else Fetched.LATER
    }

    /** Only [keep] stays: not an older photo, and nothing of a login before. */
    private fun sweep(root: File, keep: File?) {
        root.listFiles()?.forEach { home ->
            if (home != keep?.parentFile) home.deleteRecursively() else home.listFiles()?.forEach { if (it != keep) it.delete() }
        }
    }

    companion object {
        /** The folder in the app's files. */
        const val FOLDER = "background"

        /** How long after an answer the version is asked for again, and a photo the server failed on. */
        const val AGAIN_MS = 60 * 60_000L

        /** A photo that is much longer than the screen is cut off at this many pixels: more cannot be drawn on every phone. */
        private const val MAX_SIDE = 4096

        /**
         * The size a photo of [width] by [height] is read in: just large enough to cover the window [w] by [h], and the
         * same window on its side (the phone turned), so it is read once. Never larger than it is.
         */
        internal fun cover(width: Int, height: Int, w: Int, h: Int): Pair<Int, Int> {
            val by = max(max(w.toFloat() / width, h.toFloat() / height), max(h.toFloat() / width, w.toFloat() / height)).coerceAtMost(1f)
            return max(1, (width * by).roundToInt()) to max(1, (height * by).roundToInt())
        }

        /** [file] as a picture, upright, on a background thread. Any trouble with it: null. */
        internal fun decode(file: File, w: Int, h: Int): ImageBitmap? = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val (width, height) = cover(info.size.width, info.size.height, w, h)
                decoder.setTargetSize(width, height)
                if (max(width, height) > MAX_SIDE) {
                    val (cw, ch) = min(width, MAX_SIDE) to min(height, MAX_SIDE)
                    decoder.crop = Rect((width - cw) / 2, (height - ch) / 2, (width - cw) / 2 + cw, (height - ch) / 2 + ch)
                }
            }.asImageBitmap()
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
