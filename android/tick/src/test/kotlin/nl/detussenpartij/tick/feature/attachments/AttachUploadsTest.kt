package nl.detussenpartij.tick.feature.attachments

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** What [AttachmentsFeature] does with files that are added to a task, with [uploads] of the test's own. */
internal class Adding(private val repo: TickRepository, private val uploads: AttachUploads, private val kept: KeptPhotos, private val waits: () -> Unit = {}) : AfterCreate {
    override val draftField = Pick.FIELD
    override val oneByOne = true
    private fun pick(part: JsonElement) = Pick.of(part as JsonObject)!!
    override fun key(part: JsonElement) = pick(part).id
    override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement) =
        repo.attachments.batch { mine -> Pick.json(kept.keep(mine, Pick.list(value), taskId)) }
    override suspend fun send(context: Context, repo: TickRepository, later: Later) = uploads.send(later)

    fun add(task: String, picks: List<Pick>) = runBlocking {
        AfterCreates.add(RuntimeEnvironment.getApplication(), repo, task, this@Adding, picks.map { it.copy(added = "added ${++n}").toJson() }) { waits() }
    }

    private companion object {
        var n = 0
    }
}

/**
 * The uploads of a task without a screen (`addFiles` and `uploads` in public/attachments.js): one after the other,
 * each with its progress, a message per file that cannot be sent; what still can waits. The data layer is the app's real
 * one on a made-up server that keeps files; only reading what was picked is a stand-in.
 */
@RunWith(RobolectricTestRunner::class)
// Not the app itself: that would send what waits with uploads of its own.
@Config(sdk = [36], application = Application::class)
class AttachUploadsTest {
    private val dir: File = Files.createTempDirectory("tick-att-up").toFile()

    @After fun clean() {
        dir.deleteRecursively()
    }

    /** Reads a pick as the test says; by default a small text file with the name of the pick. */
    private inner class Reader : PickReader {
        val reads = HashMap<String, (Long) -> Read>()
        val done = ArrayList<String>()
        val made = ArrayList<File>()

        fun ready(name: String, size: Int = 10, mime: String = "text/plain", width: Int? = null, height: Int? = null): Read {
            val file = File(dir, "out-${made.size}").also { it.writeBytes(ByteArray(size) { 'x'.code.toByte() }) }
            made += file
            return Read.Ready(Outgoing(file, name, mime, width, height, temp = true))
        }

        override suspend fun name(pick: Pick): String = pick.name ?: "file"
        override suspend fun readable(pick: Pick): Boolean = true
        override suspend fun read(pick: Pick, key: String, maxBytes: Long): Read = reads[pick.uri]?.invoke(maxBytes) ?: ready(pick.name ?: "file")
        override fun done(pick: Pick, out: Outgoing?) {
            done += pick.uri + if (out != null) " sent" else ""
            out?.file?.delete()
        }
    }

    private inner class Rig(online: Boolean = true) {
        lateinit var server: AttachServer
        val tick = SampleTick("en", wrap = { inner -> AttachServer(inner).also { server = it } })
        val said = ArrayList<Say>()
        var waits = 0

        fun uploads(reader: PickReader) = AttachUploads(tick.repo.attachments, reader, kept(tick), say = { said += it }, newKey = keys())
        fun AttachUploads.add(task: String, picks: List<Pick>) = Adding(tick.repo, this, kept(tick)) { waits++ }.add(task, picks)
        fun waiting(task: String = "parcel") = runBlocking { tick.repo.later.all() }.filter { it.task == task }.flatMap { Pick.list(it.value) }.map { it.name }

        private fun keys(): () -> String {
            var n = 0
            return { "k${++n}" }
        }

        fun attached(taskId: String): List<Attachment> = runBlocking { Attachment.of(tick.repo.task(taskId)!!) }

        init {
            if (!online) {
                tick.server.offline = true
                runBlocking { tick.repo.refresh() }
            }
        }
    }

    private fun kept(tick: SampleTick) = KeptPhotos(tick.repo.attachments, File(dir, "files"), File(dir, "cache"), knows = { true })
    private fun pick(name: String) = Pick("content://picked/$name", name)
    private fun failed(name: String, reason: Any) = Say(R.string.att_failed, listOf(name, reason))

    /** `for (const f of files) { … await send(…) }`: sequential, `uploads` holds what is busy, `load()` afterwards. */
    @Test fun `files go one after the other, each with its progress, and the task has them afterwards`() = runBlocking {
        val rig = Rig()
        val reader = Reader()
        val uploads = rig.uploads(reader)
        val seen = ArrayList<List<Upload>>()
        rig.server.onUpload = { seen += uploads.state.value["parcel"].orEmpty().onEach { assertTrue("shown with what waits", it.pick != null) }.map { it.copy(pick = null) } }
        // Something only the server knows: the round afterwards brings it.
        rig.server.put("bill", "from the web app.pdf", "application/pdf", ByteArray(3))
        reader.reads["content://picked/receipt.jpg"] = { reader.ready("receipt.jpg", 2000, "image/jpeg", 800, 600) }
        with(rig) { uploads.add("parcel", listOf(pick("receipt.jpg"), pick("address.txt"))) }

        assertEquals(
            listOf(
                "POST /api/tasks/parcel/attachments?name=receipt.jpg&w=800&h=600",
                "POST /api/tasks/parcel/attachments?name=address.txt",
            ),
            rig.server.asked,
        )
        // While the first goes both are listed, the first on its way; while the second goes only that one is left.
        assertEquals(listOf(Upload("k1", "receipt.jpg", 0.4f), Upload("k2", "address.txt", 0f)), seen[0])
        assertEquals(listOf(Upload("k2", "address.txt", 0.4f)), seen[1])
        assertEquals(emptyMap<String, List<Upload>>(), uploads.state.value)
        assertEquals(listOf("receipt.jpg", "address.txt"), rig.attached("parcel").map { it.name })
        assertEquals(listOf(800 to 600, null to null), rig.attached("parcel").map { it.width to it.height })
        assertEquals("the round afterwards", listOf("from the web app.pdf"), rig.attached("bill").map { it.name })
        assertEquals(emptyList<Say>(), rig.said)
        // What was made for the uploads is gone.
        assertEquals(listOf("content://picked/receipt.jpg", "content://picked/address.txt"), reader.done)
        assertTrue(reader.made.none { it.exists() })
    }

    /** Not as the web app, which says that it only works while online: what was picked waits, and nothing is wrong. */
    @Test fun `without a connection nothing is sent, and it waits without a message about a failure`() = runBlocking {
        val rig = Rig(online = false)
        val reader = Reader()
        val uploads = rig.uploads(reader)
        with(rig) { uploads.add("parcel", listOf(pick("a.txt"), pick("b.txt"))) }
        assertEquals(emptyList<Say>() to 1, rig.said to rig.waits)
        assertEquals(emptyList<String>(), rig.server.asked)
        assertEquals(emptyMap<String, List<Upload>>(), uploads.state.value)
        assertEquals("nothing was read, so nothing was made", emptyList<File>(), reader.made)
        assertEquals("the app may still read them", emptyList<String>(), reader.done)
        assertEquals(listOf("a.txt", "b.txt"), rig.waiting())
    }

    @Test fun `a connection that goes while the first file goes leaves both waiting`() = runBlocking {
        val rig = Rig()
        val uploads = rig.uploads(Reader())
        rig.server.onUpload = {
            rig.tick.server.offline = true
            throw IOException("gone")
        }
        with(rig) { uploads.add("parcel", listOf(pick("a.txt"), pick("b.txt"))) }
        assertEquals(emptyList<Say>() to 1, rig.said to rig.waits)
        assertEquals(listOf("a.txt", "b.txt"), rig.waiting())
        assertEquals(emptyMap<String, List<Upload>>(), uploads.state.value)
        // The next one that is added takes them along.
        rig.server.onUpload = {}
        rig.tick.server.offline = false
        with(rig) { uploads.add("parcel", listOf(pick("c.txt"))) }
        assertEquals(listOf("a.txt", "b.txt", "c.txt"), rig.attached("parcel").map { it.name })
        assertEquals(emptyList<String?>(), rig.waiting())
    }

    /** `if (ready.file.size > max) throw new Error(t('err.file_too_big', { max: … }))`, before `send`. */
    @Test fun `a file that is too large is refused before it is read or sent, and the next one still goes`() = runBlocking {
        val rig = Rig()
        val reader = Reader()
        val uploads = rig.uploads(reader)
        var asked = 0L
        reader.reads["content://picked/film.mp4"] = { max -> asked = max; Read.TooBig }
        with(rig) { uploads.add("parcel", listOf(pick("film.mp4"), pick("note.txt"))) }
        assertEquals("the limit of the server, in bytes", 10L * 1024 * 1024, asked)
        assertEquals(listOf(failed("film.mp4", Say(R.string.err_file_too_big, listOf("10")))), rig.said)
        assertEquals(listOf("POST /api/tasks/parcel/attachments?name=note.txt"), rig.server.asked)
        assertEquals(listOf("note.txt"), rig.attached("parcel").map { it.name })
    }

    /** `(CONFIG.maxUploadMb || 10) * 1024 * 1024`, checked after `prepare`: a photo that was made smaller may fit. */
    @Test fun `the limit is the server's own, and a file that is still too large after it was made ready is not sent`() = runBlocking {
        // A phone on a server with a limit of 1 MB.
        val small = SampleTickWith(1)
        val reader = Reader()
        val uploads = AttachUploads(small.tick.repo.attachments, reader, kept(small.tick), say = { small.said += it })
        reader.reads["content://picked/scan.png"] = { reader.ready("scan.png", 1024 * 1024 + 1, "image/png") }
        reader.reads["content://picked/fits.png"] = { reader.ready("fits.png", 1024 * 1024, "image/png") }
        Adding(small.tick.repo, uploads, kept(small.tick)).add("parcel", listOf(pick("scan.png"), pick("fits.png")))
        assertEquals(listOf(failed("scan.png", Say(R.string.err_file_too_big, listOf("1")))), small.said)
        assertEquals(listOf("POST /api/tasks/parcel/attachments?name=fits.png"), small.server.asked)
        assertTrue("the files that were made are removed", reader.made.none { it.exists() })
    }

    private class SampleTickWith(maxMb: Int) {
        lateinit var server: AttachServer
        val tick = SampleTick("en", wrap = { inner -> AttachServer(inner).also { it.maxUploadMb = maxMb; server = it } })
        val said = ArrayList<Say>()
    }

    /** The server's own refusals come with their key: the account is full (413), 20 on a task (400), anything else. */
    @Test fun `what the server refuses is said in the app's words, per file`() = runBlocking {
        val rig = Rig()
        val uploads = rig.uploads(Reader())
        rig.server.refuse = HttpResponse(413, """{"error":"Your storage is full","key":"err.storage_full","vars":{"max":3}}""")
        with(rig) { uploads.add("parcel", listOf(pick("a.txt"), pick("b.txt"))) }
        assertEquals(listOf(failed("a.txt", Say(R.string.err_storage_full, listOf("3"))), failed("b.txt", Say(R.string.err_storage_full, listOf("3")))), rig.said)
        rig.said.clear()
        rig.server.refuse = HttpResponse(400, """{"error":"A task can have at most 20 attachments.","key":"err.too_many_files","vars":{"max":20}}""")
        with(rig) { uploads.add("parcel", listOf(pick("c.txt"))) }
        rig.server.refuse = HttpResponse(403, """{"error":"Not allowed","key":"err.forbidden","vars":{}}""")
        with(rig) { uploads.add("parcel", listOf(pick("d.txt"))) }
        rig.server.refuse = HttpResponse(429, """{"error":"Slow down.","key":"err.rate_limited","vars":{}}""")
        with(rig) { uploads.add("parcel", listOf(pick("e.txt"))) }
        rig.server.refuse = HttpResponse(502, "bad gateway")
        with(rig) { uploads.add("parcel", listOf(pick("f.txt"))) }
        assertEquals(
            listOf(
                failed("c.txt", Say(R.string.err_too_many_files, listOf("20"))),
                failed("d.txt", Say(R.string.err_forbidden)),
            ),
            rig.said,
        )
        // A bad moment of the server is not a no.
        assertEquals(listOf("e.txt", "f.txt"), rig.waiting())
        assertEquals(emptyList<Attachment>(), rig.attached("parcel"))
        assertEquals(emptyMap<String, List<Upload>>(), uploads.state.value)
    }

    @Test fun `a file that can no longer be read is a message, not a crash`() = runBlocking {
        val rig = Rig()
        val reader = Reader()
        reader.reads["content://picked/gone.jpg"] = { Read.Unreadable }
        with(rig) { uploads(reader).add("parcel", listOf(pick("gone.jpg"))) }
        assertEquals(listOf(failed("gone.jpg", Say(R.string.nat_att_unreadable))), rig.said)
        assertEquals(emptyList<String>(), rig.server.asked)
    }

    /** `afterCreate` in composer.js: a task the server does not have yet cannot take a file. */
    @Test fun `a task that still waits to be sent takes no attachment`() = runBlocking {
        val rig = Rig()
        rig.tick.server.offline = true
        val id = rig.tick.repo.addTask("Made without a connection")!!
        with(rig) { uploads(Reader()).add(id, listOf(pick("a.txt"))) }
        assertEquals(emptyList<Say>() to 1, rig.said to rig.waits)
        // With a connection the task is sent first, then the files.
        rig.tick.server.offline = false
        with(rig) { uploads(Reader()).add(id, listOf(pick("b.txt"))) }
        assertEquals(emptyList<Say>() to 1, rig.said to rig.waits)
        assertEquals(listOf("a.txt", "b.txt"), rig.attached(id).map { it.name })
    }

    @Test fun `whoever logs in meanwhile does not see what is being sent, and the rest is not sent`() = runBlocking {
        val rig = Rig()
        val reader = Reader()
        val uploads = rig.uploads(reader)
        var seen: Map<String, List<Upload>>? = null
        rig.server.onUpload = {
            assertEquals(2, uploads.state.value["parcel"]?.size)
            runBlocking { rig.tick.repo.logout(agreed = 100) }
            seen = uploads.state.value
        }
        with(rig) { uploads.add("parcel", listOf(pick("a.txt"), pick("b.txt"))) }
        assertEquals("gone in the step in which the login ended", emptyMap<String, List<Upload>>(), seen)
        assertEquals("nothing comes back after it", emptyMap<String, List<Upload>>(), uploads.state.value)
        assertEquals(listOf("POST /api/tasks/parcel/attachments?name=a.txt"), rig.server.asked)
        assertEquals(emptyList<Say>(), rig.said)
        assertTrue("what was made for it is cleaned up", reader.made.none { it.exists() })
    }

    @Test fun `nothing picked is nothing done`() = runBlocking {
        val rig = Rig(online = false)
        with(rig) { uploads(Reader()).add("parcel", emptyList()) }
        assertEquals(emptyList<Say>() to 0, rig.said to rig.waits)
    }

    /** `attachmentsOn()` in attachments.js: `CONFIG.attachments`, what the server says it can do. */
    @Test fun `the feature exists only on a Tick that keeps files, in every build, and can be switched off`() {
        for (playStore in listOf(false, true)) {
            val switches = MemoryUserSwitches()
            val registry = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore), switches)
            assertFalse("before the server said so", registry.isEnabled("attachments"))
            registry.setServerConfig(ServerConfig(flags = mapOf("attachments" to true)))
            assertTrue(registry.isEnabled("attachments"))
            assertTrue("in Settings, Features", registry.switchable().any { it.id == "attachments" })
            registry.setServerConfig(ServerConfig(flags = mapOf("attachments" to false)))
            assertFalse(registry.isEnabled("attachments"))
        }
        val line = AttachmentsFeature.timelineLines().single()
        assertEquals("behind Description, subtasks or attachment, after the subtasks", TimelineOrder.ATTACHMENT, line.order)
        assertTrue(line.section && line.order > TimelineOrder.SUBTASKS)
    }

    /** `v.files` of the composer: the picks of a new task as a field of its draft, and back. */
    @Test fun `picks are kept in a draft and read back`() {
        val picks = listOf(Pick("content://a/1", "receipt.jpg"), Pick("content://b/2"), Pick("content://c/3", "photo-20300109-111500.jpg", camera = true))
        assertEquals(picks, Pick.list(Pick.json(picks)))
        assertEquals(null, Pick.json(emptyList()))
        assertEquals(emptyList<Pick>(), Pick.list(null))
        assertEquals("@attachments", Pick.FIELD)
        assertEquals(Pick.FIELD, AttachmentsFeature.draftField)
    }
}
