package nl.detussenpartij.tick.feature.attachments

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import java.io.File
import java.io.IOException

/**
 * A photo the camera made for this app that is not on the server yet: nobody else has it, not even the gallery.
 *
 * @property task the task it was taken for; null while that is still being made in the composer.
 * @property tried it was on its way once: the server may have it although the phone never heard so.
 */
internal data class KeptPhoto(val key: String, val task: String?, val name: String, val at: Long, val tried: Boolean, val file: File) {
    val pick: Pick get() = Pick(Uri.fromFile(file).toString(), name, camera = true)
}

/**
 * Keeps every photo that was taken for a task until the server has it or the person throws it away: through a lost
 * connection, a server that says no, a screen that closed and an app that was stopped. In the app's own files, not in
 * its cache (which the system may empty), a folder per login ([Attachments.ownerKey]): `photos/<owner>/<key>.jpg` with
 * what is known of it in `<key>.json`. The camera itself writes in the cache, the only folder other apps can reach
 * ([AttachPaths]); the photo is moved from there the moment the camera returns.
 *
 * What goes by itself: what waits for a task that never came after [LOOSE_MS], and for a task the phone does not know
 * any more after [LOST_MS]. And all of it when somebody logs out or another person logs in, not when the server ended
 * the login: the same person finds it again.
 *
 * @param files the app's own folder for files, and [cache] the one for its cache.
 */
internal class KeptPhotos(
    private val data: Attachments,
    private val files: File,
    private val cache: File,
    private val knows: suspend (String) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val photos = data.perLogin<List<KeptPhoto>>(emptyList())

    /** The photos of this login that were not sent, the oldest first; filled by [look]. */
    val state: StateFlow<List<KeptPhoto>> = photos.flow

    private val lock = Any()

    // The camera is open for these now, as far as this run of the app knows.
    private val open = HashSet<String>()

    private fun root() = File(files, FOLDER)
    private fun folder(mark: SessionMark) = AttachPaths.inside(root(), Attachments.ownerKey(mark))
    private fun note(dir: File, key: String) = AttachPaths.inside(dir, AttachPaths.plain(key) + NOTE)
    private fun photo(dir: File, key: String) = AttachPaths.inside(dir, AttachPaths.plain(key) + PHOTO)
    private fun shot(key: String) = AttachPaths.camera(AttachPaths.root(cache), key)

    /** The camera is about to open for the photo [key] of [task] (null: a task that is still being made). */
    fun expect(mark: SessionMark, key: String, task: String?) = synchronized(lock) {
        val dir = folder(mark)
        dir.mkdirs()
        open += key
        write(dir, KeptPhoto(key, task, "", clock(), tried = false, photo(dir, key)))
    }

    /**
     * The camera is back with the photo [key], at [now]: it is kept from here on. Null: there is none, or it is not of
     * the login [mark]. One that was taken under another login stays where it is, for when that person returns; when
     * they do not, it went with everything else of theirs.
     */
    fun arrived(mark: SessionMark?, key: String, now: Long = clock()): KeptPhoto? = synchronized(lock) {
        open -= key
        val dir = root().listFiles().orEmpty().firstOrNull { note(it, key).isFile }
        val kept = dir?.let { take(it, key, now) }
        if (kept == null) drop(dir, key)
        kept?.takeIf { mark != null && dir == folder(mark) }
    }

    /** The camera closed without a photo. */
    fun cancelled(key: String) = synchronized(lock) {
        open -= key
        drop(root().listFiles().orEmpty().firstOrNull { note(it, key).isFile }, key)
    }

    // The photo [key] from the camera's folder to [dir], named by when it was taken; what is there already stays as it is.
    private fun take(dir: File, key: String, at: Long): KeptPhoto? {
        val known = read(dir, key) ?: return null
        val from = shot(key)
        if (known.file.isFile) return known.takeIf { it.name.isNotEmpty() } ?: named(dir, known, at)
        if (!from.isFile || from.length() == 0L || !move(from, known.file)) return null
        return named(dir, known, at)
    }

    private fun named(dir: File, photo: KeptPhoto, at: Long) = photo.copy(name = photoName(at), at = at).also { write(dir, it) }

    /** [picks] are for the task [task] from now on: a photo among them stays with it until it is sent. Gives the picks as they are to be read now. */
    suspend fun keep(mark: SessionMark, picks: List<Pick>, task: String): List<Pick> = if (picks.none { it.camera }) picks else withContext(AttachWork.io) {
        synchronized(lock) {
            val dir = folder(mark)
            adopt(mark, dir)
            picks.mapNotNull { pick ->
                val key = key(pick) ?: return@mapNotNull pick
                // A photo of before there was a note with it: in a draft of an older version of the app.
                if (!note(dir, key).isFile && shot(key).isFile) {
                    dir.mkdirs()
                    write(dir, KeptPhoto(key, task, "", clock(), tried = false, photo(dir, key)))
                }
                // Not one of this login: it is not to be read either.
                val kept = take(dir, key, clock()) ?: return@mapNotNull pick.takeIf { Uri.parse(it.uri).scheme != "file" }
                val name = pick.name ?: kept.name
                write(dir, kept.copy(task = task, name = name))
                kept.copy(name = name).pick
            }
        }
    }

    /** [pick] goes to the server now. True when it did before, and nobody knows how that ended. */
    suspend fun trying(mark: SessionMark, pick: Pick): Boolean = withContext(AttachWork.io) {
        synchronized(lock) {
            val dir = folder(mark)
            val kept = key(pick)?.let { read(dir, it) } ?: return@synchronized false
            if (!kept.tried && kept.file.isFile) write(dir, kept.copy(tried = true))
            kept.tried
        }
    }

    /** The server has the photo [pick], or the person does not want it: it is gone from the phone. Anything but a photo of the camera is not the app's to remove. */
    suspend fun forget(pick: Pick) {
        val key = key(pick) ?: return
        withContext(AttachWork.io) { synchronized(lock) { (root().listFiles().orEmpty().toList() + null).forEach { drop(it, key) } } }
    }

    private fun drop(dir: File?, key: String) {
        shot(key).delete()
        if (dir == null) return
        photo(dir, key).delete()
        note(dir, key).delete()
    }

    /**
     * Reads again what is kept for this login ([state]). A photo whose camera never reported back (the screen that
     * asked for it was gone by then) is found here, and what waited too long goes.
     */
    suspend fun look(mark: SessionMark) {
        val found = withContext(AttachWork.io) {
            synchronized(lock) {
                val dir = folder(mark)
                adopt(mark, dir)
                for (key in keys(dir)) {
                    val shot = shot(key).takeIf { it.isFile && it.length() > 0 } ?: continue
                    if (key !in open || clock() - shot.lastModified() > ABANDONED_MS) take(dir, key, shot.lastModified())
                }
                all(dir)
            }
        }
        val old = found.filter { clock() - it.at > if (it.task == null) LOOSE_MS else LOST_MS }.filter { it.task == null || !knows(it.task) }
        old.forEach { forget(it.pick) }
        photos.update(mark) { found - old.toSet() }
    }

    /**
     * How many photos on this phone the server does not have, whoever they are of: also with nobody logged in. As
     * [look] finds them: with the one whose camera never reported back, without what waited too long for a task that
     * was never made. Reads the disk: not on the main thread.
     */
    fun waiting(): Int = synchronized(lock) {
        root().listFiles().orEmpty().sumOf { dir ->
            keys(dir).count { key ->
                val kept = read(dir, key) ?: return@count false
                val there = kept.file.isFile && kept.name.isNotEmpty() || shot(key).let { it.isFile && it.length() > 0 }
                there && (kept.task != null || clock() - kept.at <= LOOSE_MS)
            }
        }
    }

    // A login of before the app knew whose key it is (a key taken over from the older app) has another folder.
    private fun adopt(mark: SessionMark, dir: File) {
        val account = mark.account?.takeIf { it.userId.isNotEmpty() } ?: return
        val before = AttachPaths.inside(root(), Attachments.ownerKey(account.copy(userId = "")))
        if (!before.isDirectory) return
        dir.mkdirs()
        before.listFiles().orEmpty().forEach { it.renameTo(File(dir, it.name)) }
        before.delete()
    }

    private fun keys(dir: File) = dir.listFiles().orEmpty().map { it.name }.filter { it.endsWith(NOTE) }.map { it.removeSuffix(NOTE) }

    private fun all(dir: File): List<KeptPhoto> = keys(dir).mapNotNull { read(dir, it) }.filter { it.file.isFile && it.name.isNotEmpty() }.sortedWith(compareBy({ it.at }, { it.key }))

    /** Removes what an earlier run of the camera left behind: a note without a photo, a photo nobody waits for. */
    fun sweep(now: Long = clock()) = synchronized(lock) {
        val waiting = HashSet<String>()
        for (dir in root().listFiles().orEmpty()) for (key in keys(dir)) {
            val shot = shot(key)
            when {
                shot.isFile && shot.length() > 0 -> waiting += key
                !photo(dir, key).isFile && now - note(dir, key).lastModified() > ABANDONED_DAY_MS -> drop(dir, key)
            }
        }
        UriReader.sweep(cache, now) { it.name.removeSuffix(PHOTO) !in waiting }
    }

    /** Which photo of the camera [pick] is; null for anything else. */
    fun key(pick: Pick): String? = if (!pick.camera) null else Uri.parse(pick.uri).lastPathSegment?.substringAfterLast('/')?.removeSuffix(PHOTO)?.takeIf { it.isNotEmpty() }

    private fun read(dir: File, key: String): KeptPhoto? {
        val note = note(dir, key)
        if (!note.isFile) return null
        // A note that cannot be read costs what it said, never the photo.
        val o = try { Json.parseToJsonElement(note.readText()) as? JsonObject } catch (_: Exception) { null }
        val at = o?.number("at")?.toLong() ?: note.lastModified()
        return KeptPhoto(key, o?.text("task"), o?.text("name") ?: if (o == null) photoName(at) else "", at, o?.flag("tried") == true, photo(dir, key))
    }

    private fun write(dir: File, photo: KeptPhoto) {
        val note = buildJsonObject {
            put("task", photo.task)
            if (photo.name.isNotEmpty()) put("name", photo.name)
            put("at", photo.at)
            if (photo.tried) put("tried", true)
        }
        try {
            // Whole or not at all: the app can be stopped at any moment.
            val half = AttachPaths.inside(dir, AttachPaths.plain(photo.key) + ".tmp")
            half.writeText(note.toString())
            half.renameTo(note(dir, photo.key))
        } catch (_: IOException) {
            // no room: the photo itself is what matters
        }
    }

    private fun move(from: File, to: File): Boolean {
        if (from.renameTo(to)) return true
        return try {
            from.copyTo(to, overwrite = true)
            from.delete()
            true
        } catch (_: IOException) {
            to.delete()
            false
        }
    }

    companion object {
        const val FOLDER = "photos"
        private const val NOTE = ".json"
        private const val PHOTO = ".jpg"
        private const val DAY_MS = 24 * 60 * 60_000L

        /** A photo without a task: the composer it was for was closed. */
        const val LOOSE_MS = 7 * DAY_MS

        /** A photo of a task the phone does not know any more. */
        const val LOST_MS = 30 * DAY_MS

        /** The camera of this run of the app that did not report back in so long, is not going to. */
        const val ABANDONED_MS = 10 * 60_000L
        private const val ABANDONED_DAY_MS = DAY_MS
    }
}
