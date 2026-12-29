package nl.detussenpartij.tick.feature.attachments

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * A photo that was taken in the app is nowhere else: it stays until the server has it or the person throws it away,
 * whatever goes wrong in between, also when the app is stopped and started again. The real files, the real reader, and
 * the real data layer on a made-up server that keeps files.
 */
@RunWith(RobolectricTestRunner::class)
// Not the app itself: that would send what waits with uploads of its own.
@Config(sdk = [36], application = Application::class)
class KeptPhotosTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val photos: File get() = File(context.filesDir, KeptPhotos.FOLDER)
    private val jpeg = SamplePictures.jpeg(640, 480)

    @Before @After fun empty() {
        Picked.reset()
        photos.deleteRecursively()
        AttachPaths.root(context.cacheDir).deleteRecursively()
    }

    private inner class Rig {
        lateinit var server: AttachServer
        val tick = SampleTick("en", wrap = { inner -> AttachServer(inner).also { server = it } })
        val said = ArrayList<Say>()
        var waits = 0
        var now = NOW
        lateinit var kept: KeptPhotos
        lateinit var uploads: AttachUploads
        val mark get() = tick.repo.sessions.peek()!!

        init {
            restart()
        }

        /** The app was stopped and starts again: only what is on the disk is left. */
        fun restart() {
            kept = KeptPhotos(tick.repo.attachments, context.filesDir, context.cacheDir, knows = { tick.repo.task(it) != null }, clock = { now })
            uploads = AttachUploads(tick.repo.attachments, UriReader(context), kept, say = { said += it })
        }

        /** The camera app writes a photo to the address it was given. */
        fun shoot(key: String) = AttachPaths.camera(AttachPaths.root(context.cacheDir), key).run {
            parentFile!!.mkdirs()
            writeBytes(jpeg)
            setLastModified(now)
        }

        fun take(key: String, task: String?): KeptPhoto? {
            kept.expect(mark, key, task)
            shoot(key)
            return kept.arrived(mark, key)
        }

        fun offline(yes: Boolean) = runBlocking {
            tick.server.offline = yes
            tick.repo.refresh()
        }

        fun look(): List<KeptPhoto> = runBlocking { kept.look(mark) }.let { kept.state.value }
        fun send(photo: KeptPhoto) = add(photo.task!!, photo.pick)
        fun add(task: String, pick: Pick) = Adding(tick.repo, uploads, kept) { waits++ }.add(task, listOf(pick))
        fun onServer(task: String) = server.of(task).map { it.text("name") }
    }

    private fun left() = photos.walkTopDown().filter { it.isFile }.map { it.name }.toList()

    @Test fun `without a connection, refused by the server or too large, after a restart the photo is there and can be sent`() {
        val ways: List<Pair<String, Rig.(Boolean) -> Unit>> = listOf(
            "offline" to { bad -> offline(bad) },
            "503" to { bad -> server.refuse = if (bad) HttpResponse(503, """{"error":"Unavailable","key":"err.server","vars":{}}""") else null },
            "too large" to { bad ->
                server.refuse = if (bad) HttpResponse(413, """{"error":"Too big","key":"err.file_too_big","vars":{"max":1}}""") else null
            },
        )
        for ((how, trouble) in ways) {
            val no = how == "too large"
            empty()
            val rig = Rig()
            rig.trouble(true)
            rig.send(rig.take("shot", "passport")!!)
            assertEquals("$how: said once", if (no) 1 to 0 else 0 to 1, rig.said.size to rig.waits)
            assertEquals(how, emptyList<String>(), rig.onServer("passport"))
            rig.restart()
            val photo = rig.look().single()
            assertEquals(how, "passport", photo.task)
            assertTrue("$how: as the camera made it", jpeg.contentEquals(photo.file.readBytes()))
            rig.trouble(false)
            rig.said.clear()
            rig.send(photo)
            assertEquals(how, emptyList<Say>(), rig.said)
            assertEquals(how, listOf(photo.name), rig.onServer("passport"))
            assertEquals("$how: the server has it, so it goes", emptyList<String>(), left())
            assertEquals(how, emptyList<KeptPhoto>(), rig.kept.state.value)
        }
    }

    @Test fun `without a connection the message says that the photo is kept`() {
        val rig = Rig()
        rig.offline(true)
        rig.send(rig.take("shot", "passport")!!)
        assertEquals(emptyList<Say>() to 1, rig.said to rig.waits)
    }

    /** The answer of the upload got lost: the server has the photo, the phone does not know. */
    @Test fun `a photo the server got without the phone hearing so is not sent twice`() {
        val rig = Rig()
        val photo = rig.take("shot", "passport")!!
        rig.server.onUpload = { req ->
            rig.server.onUpload = {}
            rig.server.put("passport", photo.name, "image/jpeg", req.file!!.readBytes(), 640, 480)
            rig.tick.server.offline = true
            throw IOException("the connection went")
        }
        rig.send(photo)
        rig.offline(false)
        rig.restart()
        rig.send(rig.look().single())
        assertEquals(listOf(photo.name), rig.onServer("passport"))
        assertEquals(emptyList<String>(), left())
    }

    @Test fun `the camera returns to an app that was stopped meanwhile, or never reports back`() {
        val rig = Rig()
        rig.kept.expect(rig.mark, "shot", "passport")
        rig.shoot("shot")
        rig.restart()
        rig.kept.sweep()
        assertEquals("for the task it was opened for", "passport", rig.kept.arrived(rig.mark, "shot")?.task)
        // The screen that asked is gone for good: the photo turns up at its task.
        rig.kept.expect(rig.mark, "lost", "parcel")
        rig.shoot("lost")
        rig.restart()
        assertEquals(setOf("passport", "parcel"), rig.look().map { it.task }.toSet())
    }

    @Test fun `while the camera is open its photo is not taken away from it`() {
        val rig = Rig()
        rig.kept.expect(rig.mark, "shot", "passport")
        rig.shoot("shot") // half of it, as far as anybody knows
        assertEquals(emptyList<KeptPhoto>(), rig.look())
        // One that has been there for so long will not be reported any more.
        rig.now += KeptPhotos.ABANDONED_MS + 1
        val found = rig.look().single()
        assertEquals("and when it is after all, it is the same one", found, rig.kept.arrived(rig.mark, "shot"))
        assertEquals(1, rig.look().size)
        // And one that was called off leaves nothing.
        rig.kept.expect(rig.mark, "none", "passport")
        rig.kept.cancelled("none")
        assertEquals(1, rig.look().size)
        assertEquals(2, left().size)
    }

    @Test fun `a photo for a new task belongs to it as soon as the task is made`() = runBlocking {
        val rig = Rig()
        rig.offline(true)
        val photo = rig.take("shot", null)!!
        val id = rig.tick.repo.addTask("Keep the receipt")!!
        rig.kept.keep(rig.mark, listOf(photo.pick), id)
        rig.restart()
        val found = rig.look().single()
        assertEquals(id, found.task)
        rig.offline(false)
        rig.send(found)
        assertEquals(listOf(photo.name), rig.onServer(id))
    }

    @Test fun `it is of whoever took it - it waits for the same person and goes with a logout`() = runBlocking {
        val rig = Rig()
        val photo = rig.take("shot", "passport")!!
        assertEquals(1, rig.look().size)
        SyncHooks.runAccountWiped(context, mayReturn = true)
        assertTrue("the server ended the login", photo.file.isFile)
        // The camera was open while the login changed: nothing of it for who is there now.
        rig.kept.expect(rig.mark, "other", "passport")
        rig.shoot("other")
        val old = File(photos, rig.tick.repo.attachments.owner()!!)
        assertTrue(old.renameTo(File(photos, "somebody")))
        assertNull(rig.kept.arrived(rig.mark, "other"))
        assertEquals("not shown to who is there now", emptyList<KeptPhoto>(), rig.look())
        rig.add("passport", photo.copy(file = File(photos, "somebody/shot.jpg")).pick)
        assertEquals("nor sent", emptyList<String>(), rig.onServer("passport"))
        SyncHooks.runAccountWiped(context)
        assertFalse(photos.exists())
    }

    /** The server ended the login while the camera was open: its photo is still in the camera's folder. */
    @Test fun `what waits is counted with nobody logged in, with a photo the camera never told about`() = runBlocking {
        val rig = Rig()
        assertEquals(0, rig.kept.waiting())
        rig.take("shot", "passport")
        rig.kept.expect(rig.mark, "open", "passport")
        assertEquals("the camera has none yet", 1, rig.kept.waiting())
        rig.shoot("open")
        rig.take("loose", null)
        AttachHub.wipe(context, mayReturn = true)
        rig.restart()
        assertEquals(3, rig.kept.waiting())
        rig.now += KeptPhotos.LOOSE_MS + 1
        assertEquals("a task that was never made is not waited for any more", 2, rig.kept.waiting())
        AttachHub.wipe(context, mayReturn = false)
        assertEquals(0, rig.kept.waiting())
    }

    @Test fun `logging out empties what is shown of it at once`() = runBlocking {
        val rig = Rig()
        rig.take("shot", "passport")
        assertEquals(1, rig.look().size)
        rig.tick.repo.logout(agreed = 100)
        assertEquals(emptyList<KeptPhoto>(), rig.kept.state.value)
    }

    @Test fun `what waits for nothing goes after a while, what waits for a task stays`() = runBlocking {
        val rig = Rig()
        val day = 24 * 60 * 60_000L
        rig.take("draft", null)
        rig.take("lost", "a task that is gone")
        rig.take("mine", "passport")
        rig.now += 6 * day
        assertEquals(3, rig.look().size)
        rig.now += 2 * day
        assertEquals("the composer was closed long ago", setOf("a task that is gone", "passport"), rig.look().map { it.task }.toSet())
        rig.now += 300 * day
        assertEquals(listOf("passport"), rig.look().map { it.task })
        assertEquals(2, left().size)
    }

    /** A copy of what was picked is there to be sent again, not for ever; what it says of the file stays. */
    @Test fun `the copy of a file that was refused goes after a while, the line stays as long as its task is there`() = runBlocking {
        val rig = Rig()
        val day = 24 * 60 * 60_000L
        val full = ServerError("err.storage_full", mapOf("max" to "3"))
        for ((task, name) in listOf("passport" to "a.txt", "a task that is gone" to "b.txt")) {
            val copy = rig.kept.copy(rig.mark, task, Pick("content://picked/$name"), name, "text/plain", 1000) { "text".byteInputStream() }!!
            rig.kept.refused(rig.mark, task, copy, name, full, again = true)
        }
        // One that is not to be sent again has no copy, not even for a moment longer.
        rig.kept.refused(rig.mark, "passport", Pick("content://picked/film"), "film.mp4", AttachText.tooLarge(3), again = false)
        assertEquals("nothing of it is lost with the login", 0, rig.kept.waiting())
        rig.now += 29 * day
        rig.restart()
        rig.kept.sweep(System.currentTimeMillis() + 29 * day)
        assertEquals(listOf(true, true, false), rig.look().sortedBy { it.name }.map { it.no!!.again })
        assertEquals(5, left().size)
        rig.now += 2 * day
        assertEquals(listOf("a.txt" to full, "film.mp4" to AttachText.tooLarge(3)), rig.look().sortedBy { it.name }.map { it.name to it.no!!.error })
        assertTrue("only the lines", rig.look().none { it.no!!.again } && left().size == 2 && left().all { it.endsWith(".json") })
        rig.look().forEach { rig.kept.forget(it.pick) }
        assertEquals(emptyList<String>(), left())
    }

    @Test fun `only the person throws a photo away`() = runBlocking {
        val rig = Rig()
        val photo = rig.take("shot", "passport")!!
        rig.kept.forget(photo.pick)
        assertEquals(emptyList<String>(), left())
        // A pick of another app is not the app's to remove.
        rig.kept.forget(Pick("content://picked/a.txt", "a.txt"))
    }

    /** A photo in a draft of the version before this one: in the camera's folder, without a note. */
    @Test fun `a photo of an older version of the app is kept too`() = runBlocking {
        val rig = Rig()
        rig.offline(true)
        rig.shoot("old")
        val file = AttachPaths.camera(AttachPaths.root(context.cacheDir), "old")
        rig.add("passport", Pick(AttachOpen.uri(context, file).toString(), "photo-20300109-111500.jpg", camera = true))
        val photo = rig.look().single()
        assertEquals("photo-20300109-111500.jpg" to "passport", photo.name to photo.task)
        assertTrue(runBlocking { Attachment.of(rig.tick.repo.task("passport")!!) }.isEmpty())
    }
}
