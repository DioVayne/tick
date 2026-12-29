package nl.detussenpartij.tick.feature.attachments

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Why a file is not on its task and does not go there by itself any more: [error], in the form the server says such a
 * thing ([AttachText.words]).
 *
 * @property again it can be sent again: that is of use, and the app has the file itself.
 */
internal data class NotAdded(val error: ServerError, val again: Boolean)

/**
 * A photo the camera made for this app that is not on the server yet: nobody else has it, not even the gallery. Or a copy
 * of a photo or file of another app that waits for the server. Or only a line that says that such a file was refused
 * ([refused]): the file itself is there no more when sending it again is of no use.
 *
 * @property task the task it was taken for; null while that is still being made in the composer.
 * @property tried it was on its way once: the server may have it although the phone never heard so. What the task had of
 *   files like it before that; null: it was not sent yet.
 * @property mime what kind of file a copy is; null for a photo of the camera.
 * @property no set when it was refused.
 */
internal data class KeptPhoto(
    val key: String,
    val task: String?,
    val name: String,
    val at: Long,
    val tried: Before?,
    val file: File,
    val mime: String? = null,
    val no: NotAdded? = null,
) {
    val pick: Pick get() = Pick(Uri.fromFile(file).toString(), name, camera = mime == null, mime = mime)
    val picture: Boolean get() = mime == null || mime.startsWith("image/")

    /** Something that was picked and then refused. It is still where it was picked, so nothing is lost with this line; a photo of the camera is nowhere else. */
    val refused: Boolean get() = no != null && mime != null
}

/**
 * Keeps every photo that was taken for a task until the server has it or the person throws it away: through a lost
 * connection, a server that says no, a screen that closed and an app that was stopped. In the app's own files, not in
 * its cache (which the system may empty), a folder per login ([Attachments.ownerKey]): `photos/<owner>/<key>.jpg` with
 * what is known of it in `<key>.json`. The camera itself writes in the cache, the only folder other apps can reach
 * ([AttachPaths]); the photo is moved from there the moment the camera returns.
 *
 * What was picked from another app is copied here ([copy]), for a new task once that is made: the app may not be allowed
 * to read it any more by the time the server can be reached. The copy goes when it was sent or cannot be.
 *
 * What was refused stays with its task as a line that says why ([refused]) until the person takes it away: a message is
 * easily missed, and may come long after the file was picked. Its copy stays only as long as it can be sent again, and
 * no longer than [LOST_MS].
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
        write(dir, KeptPhoto(key, task, "", clock(), tried = null, photo(dir, key)))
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
    suspend fun keep(mark: SessionMark, picks: List<Pick>, task: String): List<Pick> = if (picks.none { it.own }) picks else withContext(AttachWork.io) {
        synchronized(lock) {
            val dir = folder(mark)
            adopt(mark, dir)
            picks.mapNotNull { pick ->
                val key = key(pick) ?: return@mapNotNull pick
                // A photo of before there was a note with it: in a draft of an older version of the app.
                if (!note(dir, key).isFile && shot(key).isFile) {
                    dir.mkdirs()
                    write(dir, KeptPhoto(key, task, "", clock(), tried = null, photo(dir, key)))
                }
                // Not one of this login: it is not to be read either.
                val kept = take(dir, key, clock()) ?: return@mapNotNull pick.takeIf { Uri.parse(it.uri).scheme != "file" }
                val name = pick.name ?: kept.name
                // It goes (again), so whatever was said of it before is over.
                write(dir, kept.copy(task = task, name = name, no = null))
                kept.copy(name = name).pick.let { it.copy(from = (pick.from ?: pick.uri).takeIf { from -> from != it.uri }, added = pick.added) }
            }
        }
    }

    /**
     * A copy of [pick] of another app, called [name] and of the kind [mime], for the task [task]. A second time gives the
     * same copy (the app was ended half-way). Null when it is larger
     * than [most] bytes or the phone has no room for it, or when it cannot be read: then it stays where it is.
     */
    suspend fun copy(mark: SessionMark, task: String, pick: Pick, name: String, mime: String, most: Long, open: () -> InputStream): Pick? = withContext(AttachWork.io) {
        val key = copyKey(task, pick)
        val dir = folder(mark)
        synchronized(lock) { read(dir, key)?.takeIf { it.file.isFile } }?.let { return@withContext it.pick.copy(from = pick.uri, added = pick.added) }
        val half = AttachPaths.inside(dir, "$key.part")
        try {
            dir.mkdirs()
            val room = (dir.usableSpace - SPARE).coerceAtMost(most)
            val whole = open().use { input -> half.outputStream().use { copyAtMost(input, it, room) } }
            if (!whole) return@withContext null
            val kept = KeptPhoto(key, task, name, clock(), tried = null, photo(dir, key), mime)
            mark.ifLive { synchronized(lock) { if (half.renameTo(kept.file)) write(dir, kept) } }
            synchronized(lock) { read(dir, key)?.takeIf { it.file.isFile }?.pick?.copy(from = pick.uri, added = pick.added) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            half.delete()
        }
    }

    // Each pick of a task has an id of its own.
    private fun copyKey(task: String, pick: Pick) = UUID.nameUUIDFromBytes("$task ${pick.id}".toByteArray()).toString()

    /**
     * The id the server knows [pick] for [task] by, the same for as long as it waits: before and after the app made its
     * copy, in every run of the app, for each try, and when a photo that was refused is sent again. It is the name of the
     * app's own file, or the one that would get: that comes from what is stored of the pick, also by an older version of
     * the app, so it is known before the first try. Picking the same file again for a task is another pick, with another id.
     */
    fun uploadKey(task: String, pick: Pick): String {
        val name = keyFor(task, pick)
        return if (UUID_TEXT.matches(name)) name else UUID.nameUUIDFromBytes(name.toByteArray()).toString()
    }

    /** The name of what the app keeps, or would keep, of [pick] for [task]. */
    fun keyFor(task: String, pick: Pick): String = key(pick) ?: copyKey(task, pick)

    /**
     * [pick], called [name], is not added to [task] and does not go there by itself any more: that is kept, with [why].
     * Only when it can go later all the same ([again]) its copy stays too; a photo of the camera always does.
     */
    suspend fun refused(mark: SessionMark, task: String, pick: Pick, name: String, why: ServerError, again: Boolean) = withContext(AttachWork.io) {
        val key = keyFor(task, pick)
        mark.ifLive {
            synchronized(lock) {
                val dir = folder(mark)
                dir.mkdirs()
                val file = photo(dir, key)
                val old = read(dir, key)
                if (pick.camera) old?.let { write(dir, it.copy(no = NotAdded(why, again = true))) }
                else {
                    val stays = again && file.isFile
                    val mime = old?.mime ?: pick.mime ?: "application/octet-stream"
                    // First the line, then the file goes: the app can be ended in between.
                    write(dir, KeptPhoto(key, task, name, clock(), old?.tried, file, mime, NotAdded(why, stays)))
                    if (!stays) file.delete()
                }
            }
        }
    }

    /** [pick] is on [task], or not to be sent to it any more: the app's own file goes, also a copy that was made just before the app ended, and what was said of it. */
    suspend fun forget(task: String, pick: Pick) {
        forget(pick)
        withContext(AttachWork.io) { synchronized(lock) { root().listFiles().orEmpty().forEach { drop(it, copyKey(task, pick)) } } }
    }

    private fun copyAtMost(from: InputStream, to: OutputStream, most: Long): Boolean {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = from.read(buf)
            if (n < 0) return true
            total += n
            if (total > most) return false
            to.write(buf, 0, n)
        }
    }

    /** Is the app's own file [pick] still there? */
    suspend fun has(mark: SessionMark, pick: Pick): Boolean = withContext(AttachWork.io) { synchronized(lock) { key(pick)?.let { read(folder(mark), it) }?.file?.isFile == true } }

    /** Was [pick] sent before, and does nobody know how that ended? Then what the task had like it ([trying]); else null. */
    suspend fun tried(mark: SessionMark, pick: Pick): Before? = withContext(AttachWork.io) { synchronized(lock) { key(pick)?.let { read(folder(mark), it) }?.tried } }

    /** [pick] goes to the server now, to a task that has [had] of files with its name and size. */
    suspend fun trying(mark: SessionMark, pick: Pick, had: Before) = withContext(AttachWork.io) {
        synchronized(lock) {
            val dir = folder(mark)
            key(pick)?.let { read(dir, it) }?.takeIf { it.file.isFile }?.let { write(dir, it.copy(tried = had)) }
        }
    }

    /** The server has the photo [pick], or the person does not want it: it is gone from the phone. Anything the app does not keep itself is not its to remove. */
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
     * asked for it was gone by then) is found here, and what waited too long goes. Of what was refused the copy goes
     * after [LOST_MS], the line stays.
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
                for (old in all(dir)) if (old.refused && old.no?.again == true && clock() - old.at > LOST_MS) {
                    write(dir, old.copy(no = old.no.copy(again = false)))
                    old.file.delete()
                }
                all(dir)
            }
        }
        val old = found.filter { clock() - it.at > if (it.task == null) LOOSE_MS else LOST_MS }.filter { it.task == null || !knows(it.task) }
        old.forEach { forget(it.pick) }
        photos.update(mark) { found - old.toSet() }
    }

    /**
     * How many photos on this phone the server does not have, whoever they are of: also with nobody logged in. Not what
     * was refused and is still where it was picked: that does not wait, and nothing of it is lost with the login. As
     * [look] finds them: with the one whose camera never reported back, without what waited too long for a task that
     * was never made. Reads the disk: not on the main thread.
     */
    fun waiting(): Int = whatWaits().size

    /** The same, themselves. */
    fun whatWaits(): List<KeptPhoto> = synchronized(lock) {
        root().listFiles().orEmpty().flatMap { dir ->
            keys(dir).mapNotNull { key ->
                val kept = read(dir, key) ?: return@mapNotNull null
                val there = kept.file.isFile && kept.name.isNotEmpty() || shot(key).let { it.isFile && it.length() > 0 }
                kept.takeIf { there && !kept.refused && (kept.task != null || clock() - kept.at <= LOOSE_MS) }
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

    private fun all(dir: File): List<KeptPhoto> = keys(dir).mapNotNull { read(dir, it) }.filter { (it.file.isFile || it.refused) && it.name.isNotEmpty() }.sortedWith(compareBy({ it.at }, { it.key }))

    /** Removes what an earlier run of the camera left behind: a note without a photo, a photo nobody waits for. */
    fun sweep(now: Long = clock()) = synchronized(lock) {
        val waiting = HashSet<String>()
        for (dir in root().listFiles().orEmpty()) for (key in keys(dir)) {
            val shot = shot(key)
            when {
                shot.isFile && shot.length() > 0 -> waiting += key
                !photo(dir, key).isFile && read(dir, key)?.refused != true && now - note(dir, key).lastModified() > ABANDONED_DAY_MS -> drop(dir, key)
            }
        }
        UriReader.sweep(cache, now) { it.name.removeSuffix(PHOTO) !in waiting }
    }

    /** Which of the files the app keeps itself [pick] is; null for anything else. */
    fun key(pick: Pick): String? = if (!pick.own) null else Uri.parse(pick.uri).lastPathSegment?.substringAfterLast('/')?.removeSuffix(PHOTO)?.takeIf { it.isNotEmpty() }

    private fun read(dir: File, key: String): KeptPhoto? {
        val note = note(dir, key)
        if (!note.isFile) return null
        // A note that cannot be read costs what it said, never the photo.
        val o = try { Json.parseToJsonElement(note.readText()) as? JsonObject } catch (_: Exception) { null }
        val at = o?.number("at")?.toLong() ?: note.lastModified()
        return KeptPhoto(key, o?.text("task"), o?.text("name") ?: if (o == null) photoName(at) else "", at, if (o?.flag("tried") != true) null else Before.of(o) ?: Before(0, null), photo(dir, key), o?.text("mime"), o?.text("no")?.let { NotAdded(ServerError.parse(it), o.flag("again") == true) })
    }

    private fun write(dir: File, photo: KeptPhoto) {
        val note = buildJsonObject {
            put("task", photo.task)
            if (photo.name.isNotEmpty()) put("name", photo.name)
            put("at", photo.at)
            photo.mime?.let { put("mime", it) }
            photo.no?.let {
                put("no", it.error.body())
                if (it.again) put("again", true)
            }
            if (photo.tried != null) {
                put("tried", true)
                photo.tried.into(this)
            }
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
        private val UUID_TEXT = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private const val NOTE = ".json"
        private const val PHOTO = ".jpg"

        /** So much room (bytes) a copy leaves on the phone. */
        private const val SPARE = 50L * 1024 * 1024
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
