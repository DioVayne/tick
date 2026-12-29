package nl.detussenpartij.tick.feature.attachments

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.LaterChoice
import nl.detussenpartij.tick.feature.later.Life
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.FakePickers
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SampleData
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.lastToast
import nl.detussenpartij.tick.ui.nothingSaid
import nl.detussenpartij.tick.ui.saidLast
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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.net.URI
import kotlin.concurrent.thread

/**
 * Files that are added to a task that is there already: from the pick on they are on the phone until the server has them,
 * once each, however the app ends and whatever happens to the answers. Picked in the panel of the task, as somebody does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class AddedFilesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    private val before = TickCore.setup
    private var store = MemoryStore()
    private var sample = SampleServer(SampleData.tasks("en"))
    private var server = AttachServer(sample)

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        fresh()
        TickCore.setup = TickCore.Setup(afterCreates = { FeatureList.afterCreates })
    }

    @After fun tearDown() {
        TickCore.setup = before
        AttachWork.io = Dispatchers.IO
    }

    /** Another phone, with another server. */
    private fun fresh() {
        Picked.reset()
        nothingSaid()
        File(app.filesDir, KeptPhotos.FOLDER).deleteRecursively()
        app.contentResolver.persistedUriPermissions.forEach { app.contentResolver.releasePersistableUriPermission(it.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        store = MemoryStore()
        sample = SampleServer(SampleData.tasks("en"))
        server = AttachServer(sample)
    }

    private var runs = 0
    private var clock = NOW

    /** One run of the app on this phone. */
    private inner class Run(dead: Boolean = false) {
        val life = Life(server).apply { over = dead }
        val tick = SampleTick("en", wrap = { life }, store = life.store(store), firstId = 1000 * runs++, at = clock)
        val repo get() = tick.repo
        val pickers = FakePickers(app)

        /** The panel of [TASK], with [act] in it. [heard]: with what shows the app's messages, so somebody hears them. */
        fun panel(heard: Boolean = false, act: AppStage.() -> Unit) {
            runBlocking { tick.features.setServerConfig(repo.serverConfig.first()) }
            val stack = BackStack(listOf(FeatureList.START, Screen.Destination(Dest.TASK, TASK)))
            appStage(tick, content = {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(tick.features, stack) }
                if (heard) TellNote(R.string.nat_ok, null)
            }, act = act)
        }

        /** Every wait for a next try is over. */
        fun later() = also {
            clock += LaterChoice.MOST_MS
            tick.now = clock
            runBlocking { repo.refresh() }
        }

        /** The same address (or addresses) picked once more, without a screen. */
        fun add(vararg uris: Uri) = runBlocking { AttachmentsFeature.add(app, repo, TASK, uris.map { Pick(it.toString()) }) }

        fun left() = runBlocking { repo.later.all() }
        fun waits() = left().filter { it.task == TASK }.flatMap { Pick.list(it.value) }.map { it.name }
        fun unsent() = runBlocking { repo.unsentBesides() }.associate { app.resources.getResourceEntryName(it.what) to it.count }
    }

    private fun AppStage.pick(run: Run, vararg names: String) {
        run.pickers.next = names.map { Picked.file(app, it, it.toByteArray()) }
        click(s(R.string.att_add))
        click(s(R.string.nat_att_files))
    }

    private fun AppStage.shoot(run: Run) {
        run.pickers.photo = SamplePictures.jpeg(64, 48)
        click(s(R.string.att_add))
        click(s(R.string.nat_att_camera))
    }

    private fun offline(yes: Boolean) { sample.offline = yes }
    private val uploads: (HttpRequest) -> Boolean = { it.method == "POST" && "/attachments" in it.url }
    private fun nth(n: Int, what: (HttpRequest) -> Boolean): (HttpRequest) -> Boolean {
        var seen = 0
        return { what(it) && ++seen == n }
    }

    private val onServer get() = server.of(TASK).map { it.text("name")!! }
    private val texts get() = server.files.values.filter { it.taskId == TASK }.map { it.bytes.decodeToString() }
    private val copies get() = File(app.filesDir, KeptPhotos.FOLDER).walkTopDown().filter { it.isFile }.map { it.name }.toList()
    private fun refusal(status: Int, key: String) = HttpResponse(status, """{"error":"No","key":"$key","vars":{"max":20}}""")
    private fun notAdded(name: String, why: Int, vararg args: Any) = lastToast(s(R.string.att_failed, name, s(why, *args)))

    /** The server has the next file and its answer gets lost on the way. */
    private fun loseAnswer(mime: String = "text/plain") {
        server.onUpload = { request ->
            server.onUpload = {}
            server.put(TASK, URI(request.url).query.substringAfter("name=").substringBefore('&'), mime, request.file!!.readBytes())
            throw IOException("the answer is lost")
        }
    }

    /** The next runs of the app bring the server to [expected], and not further; the phone keeps nothing. */
    private fun arrives(vararg expected: String, how: String = "") {
        repeat(3) { Run().later() }
        assertEquals(how, expected.toList(), onServer)
        nothingWaits(how)
    }

    private fun nothingWaits(how: String = "") {
        assertEquals(how, emptyList<LaterChoice>(), Run().left())
        assertEquals("$how: nothing left behind", emptyList<String>(), copies)
        assertEquals("$how: nothing still lent", 0, app.contentResolver.persistedUriPermissions.size)
    }

    /** [name] waits in the block Attachments, just above "Add photo or file", and nowhere else. */
    private fun AppStage.waitsInBlock(name: String) {
        val all = all()
        assertFalse("not in the card above the description: $all", has(card))
        assertEquals("once: $all", 1, all.count { it == name })
        assertTrue("$all", all.indexOf(s(R.string.att_title).uppercase()) < all.indexOf(name) && all.indexOf(name) < all.indexOf(s(R.string.att_add)))
        assertTrue("$all", canClick(s(R.string.nat_later_withdraw, name)))
    }

    /** The heading of the card with what was chosen for a new task. */
    private val card get() = s(R.string.nat_att_not_sent).uppercase()

    // ---------- the app is ended ----------

    private fun ended(vararg names: String = arrayOf("one.txt", "two.txt"), end: Life.() -> Unit) {
        Run().apply { life.end() }.run { panel { pick(this@run, *names) } }
        assertTrue("the next run finds something to do", Run(dead = true).left().isNotEmpty())
        arrives(*names)
    }

    @Test fun `ended while the first of two files goes - both arrive`() = ended { endsBefore = uploads }
    @Test fun `ended when the server has the first and the phone does not know`() = ended { endsAfter = uploads }
    @Test fun `ended between two files`() = ended { endsBefore = nth(2, uploads) }
    @Test fun `ended when the server has the second and the phone does not know`() = ended { endsAfter = nth(2, uploads) }
    @Test fun `ended right after the pick`() = ended { writesLeft = 1 }

    @Test fun `ended at any moment after the pick - each file arrives once`() {
        var ended = 0
        for (knows in listOf(false, true)) for (writes in 1..40) {
            fresh()
            server.knowsKeys = knows
            val run = Run()
            run.life.writesLeft = writes
            run.panel { pick(run, "one.txt", "two.txt") }
            if (run.life.over) ended++
            // Ended or not, the phone knows both or none of them: as an attachment, or as something that waits.
            val on = runBlocking { run.repo.task(TASK) }!!.let(Attachment::of).map { it.name }
            val waits = run.waits()
            assertTrue("write $writes: $on, $waits", waits.size + on.count { it !in waits } != 1)
            arrives("one.txt", "two.txt", how = "ended at write $writes")
        }
        assertTrue("$ended", ended in 12..78)
    }

    // ---------- the answer is lost ----------

    @Test fun `the server has the file and its answer is lost - nothing untrue is said, and it is there once`() {
        val run = Run()
        loseAnswer()
        run.panel {
            pick(run, "one.txt")
            assertNull(saidLast())
            assertTrue("${all()}", has(s(R.string.nat_att_open_named, "one.txt") + ", 7 B"))
        }
        arrives("one.txt")
    }

    @Test fun `the answer is lost and the connection too - it waits, and is there once`() {
        val run = Run()
        loseAnswer()
        val lost = server.onUpload
        server.onUpload = { offline(true); lost(it) }
        run.panel {
            pick(run, "one.txt", "two.txt")
            assertEquals(lastToast(s(R.string.nat_att_follows)), saidLast())
            assertEquals(listOf("one.txt", "two.txt"), run.waits())
        }
        offline(false)
        arrives("one.txt", "two.txt")
    }

    /** Two scans with the same name, and by chance as large: one must not be taken for the other. */
    @Test fun `a file that only looks like it does not count as this one`() {
        val run = Run()
        // While ours is on its way the same person adds another one in the browser; ours does not arrive.
        server.onUpload = {
            server.onUpload = {}
            server.put(TASK, "scan.pdf", "application/pdf", "other".toByteArray())
            throw IOException("gone")
        }
        run.add(Picked.file(app, "scan.pdf", "mine!".toByteArray()))
        arrives("scan.pdf", "scan.pdf")
        assertEquals(listOf("other", "mine!"), texts)
    }

    @Test fun `two that are the same in every way are two, also when both answers are lost`() {
        val run = Run()
        var n = 0
        server.onUpload = { request ->
            n++
            server.put(TASK, "a.txt", "text/plain", request.file!!.readBytes())
            throw IOException("the answer is lost")
        }
        run.add(Picked.file(app, "a.txt", ByteArray(5)), Picked.file(app, "a.txt", ByteArray(5)))
        server.onUpload = {}
        arrives("a.txt", "a.txt")
        assertEquals("no more was sent than that", 2, n)
    }

    // ---------- a key that stays with the file ----------

    private val keys get() = server.keys.toList()

    /** Every upload of one pick has the same key, of another pick another one. */
    private fun assertKeys(picks: Int, uploads: Int? = null) {
        assertEquals("$keys", picks, keys.toSet().size)
        assertFalse(null in keys)
        if (uploads != null) assertEquals("$keys", uploads, keys.size)
    }

    @Test fun `the answer is lost - once on the server, whether it knows keys or not`() {
        for (knows in listOf(false, true)) for (camera in listOf(false, true)) {
            fresh()
            clock = NOW
            server.knowsKeys = knows
            server.losesAnswer = nth(1) { true }
            val run = Run()
            run.panel {
                if (camera) shoot(run) else pick(run, "one.txt")
                assertNull("knows $knows", saidLast())
            }
            arrives(if (camera) photoName(NOW) else "one.txt", how = "knows $knows, camera $camera")
            assertKeys(1)
        }
    }

    /** The look finds nothing, because the server lists the file only when it is there. */
    @Test fun `the server is still storing it - nothing untrue is said however long that takes, and it is there once`() {
        server.knowsKeys = true
        server.staysStoring = nth(1) { true }
        val run = Run()
        run.panel {
            pick(run, "one.txt")
            assertEquals(lastToast(s(R.string.nat_att_follows)), saidLast())
            nothingSaid()
            waitsInBlock("one.txt")
            // Longer than a server may fail; one of the tries by hand, and now and then in another run of the app.
            click(s(R.string.nat_att_retry))
            repeat(AfterCreates.MOST_FAILS + 5) { run.later() }
            repeat(3) { Run().later() }
            settle()
            waitsInBlock("one.txt")
        }
        // Then it fails for a moment: that is not the end of it either.
        server.refuse = refusal(503, "err.server")
        Run().later()
        server.refuse = null
        assertNull(saidLast())
        assertEquals(emptyList<String>(), onServer)
        assertEquals(listOf("one.txt"), Run().waits())
        assertTrue("it was asked each time: ${keys.size}", keys.size > AfterCreates.MOST_FAILS)
        server.stored()
        arrives("one.txt")
        assertNull(saidLast())
        assertKeys(1)
    }

    /** It was not listed when the app looked, and is there a moment later: the next try gets 200. */
    @Test fun `it was stored between the look and the next try - that try stores nothing`() {
        server.knowsKeys = true
        server.staysStoring = nth(1) { true }
        Run().add(Picked.file(app, "one.txt", "1".toByteArray()))
        server.onUpload = { server.stored() }
        arrives("one.txt")
        assertKeys(1, uploads = 2)
    }

    /** What keys are for: an older server stores what it was still busy with, and what came after it. Twice, not lost. */
    @Test fun `an older server that is still storing it has it twice, never not`() {
        val run = Run()
        server.staysStoring = nth(1) { true }
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        run.later()
        server.stored()
        arrives("one.txt", "one.txt")
    }

    @Test fun `while one is still being stored the others go`() {
        server.knowsKeys = true
        server.staysStoring = nth(1) { true }
        val run = Run()
        run.add(Picked.file(app, "one.txt", "1".toByteArray()), Picked.file(app, "two.txt", "2".toByteArray()))
        Run().later()
        assertEquals(listOf("two.txt"), onServer)
        assertEquals(listOf("one.txt"), Run().waits())
        server.stored()
        arrives("two.txt", "one.txt")
        assertKeys(2)
    }

    @Test fun `the same file picked again, or taken back and picked again, is another file`() {
        val file = Picked.file(app, "one.txt", "1".toByteArray())
        val run = Run()
        server.knowsKeys = true
        run.add(file)
        run.add(file)
        assertEquals(listOf("one.txt", "one.txt"), onServer)
        // Taken back before the server had it, and picked once more.
        server.refuse = refusal(503, "err.server")
        run.panel {
            pick(run, "two.txt")
            click(s(R.string.nat_later_withdraw, "two.txt"))
            settle()
            assertFalse("${all()}", has("two.txt"))
            server.refuse = null
            pick(run, "two.txt")
        }
        arrives("one.txt", "one.txt", "two.txt")
        assertKeys(4)
    }

    @Test fun `every try has the same key - a server that fails, another run, a photo that was refused and is sent again`() {
        server.knowsKeys = true
        server.refuse = refusal(503, "err.server")
        val run = Run()
        run.panel { shoot(run) }
        repeat(3) { Run().later() }
        server.refuse = refusal(413, "err.storage_full")
        // Where it was taken somebody hears why; the photo stays with the task.
        run.panel {
            click(s(R.string.nat_att_retry))
            assertEquals(notAdded(photoName(NOW), R.string.err_storage_full, 20), saidLast())
            server.refuse = null
            click(s(R.string.nat_att_retry_named, photoName(NOW)))
        }
        arrives(photoName(NOW))
        assertKeys(1, uploads = 6)
    }

    /** The server has it, its answer was lost, and the phone could not compare it yet: it is on the task, and it waits. */
    private fun halfKnown(run: Run, knows: Boolean, bytes: String = "one.txt") {
        server.knowsKeys = knows
        server.noDownloads = true
        server.losesAnswer = nth(1) { true }
        run.add(Picked.file(app, "one.txt", bytes.toByteArray()))
        assertEquals(listOf("one.txt"), onServer)
        assertEquals(listOf("one.txt"), run.waits())
        server.noDownloads = false
    }

    private fun AppStage.delete(name: String) {
        click(s(R.string.att_delete_named, name))
        click(s(R.string.detail_delete), last = true)
    }

    @Test fun `deleted in the task before the app knew that it arrived - it does not come back`() {
        for (knows in listOf(false, true)) {
            fresh()
            val run = Run()
            halfKnown(run, knows)
            run.panel {
                delete("one.txt")
                assertFalse("nothing waits any more: ${all()}", has("one.txt"))
            }
            arrives(how = "knows $knows")
        }
    }

    @Test fun `another file with the same name and size is deleted - what waits still goes`() {
        val run = Run()
        // Somebody else's comes in while ours is refused for now.
        server.refuse = refusal(503, "err.server")
        run.add(Picked.file(app, "one.txt", "mine!".toByteArray()))
        server.refuse = null
        server.noDownloads = true
        server.put(TASK, "one.txt", "text/plain", "other".toByteArray())
        run.later()
        server.noDownloads = false
        run.panel { delete("one.txt") }
        arrives("one.txt")
        assertEquals(listOf("mine!"), texts)
    }

    /** Deleted while the app is looking whether it arrived: it asks once more before it sends. */
    @Test fun `deleted while the app looks - it is not sent once more`() {
        val run = Run()
        halfKnown(run, knows = true)
        val a = Attachment.of(runBlocking { run.repo.task(TASK) }!!).single()
        val hub = AttachHub.of(app, run.repo)
        run.life.endsBefore = {
            if (it.method == "GET" && a.id in it.url) {
                run.life.endsBefore = { false }
                runBlocking {
                    hub.notAgain(TASK, a)
                    run.repo.attachments.delete(TASK, a.id)
                }
            }
            false
        }
        run.later()
        assertEquals(1, keys.size)
        arrives()
    }

    // ---------- without a connection, or with a server that fails ----------

    @Test fun `without a connection it waits in the task, and goes by itself`() {
        val run = Run()
        offline(true)
        runBlocking { run.repo.refresh() }
        run.panel {
            pick(run, "one.txt", "two.txt")
            assertEquals(lastToast(s(R.string.nat_att_follows)), saidLast())
            for (name in listOf("one.txt", "two.txt")) waitsInBlock(name)
            assertTrue("${all()}", has(s(R.string.nat_later_wait_connection)) && !has(s(R.string.nat_att_retry)))
            assertEquals(mapOf("nat_unsent_files" to 2), run.unsent())
            assertEquals("the app has its own copy", 0, app.contentResolver.persistedUriPermissions.size)
            // One is taken back.
            click(s(R.string.nat_later_withdraw, "one.txt"))
            assertFalse("${all()}", has("one.txt"))
            offline(false)
            runBlocking { run.repo.refresh() }
            settle()
            assertEquals(listOf("two.txt"), onServer)
            assertFalse("the line went, the attachment is there: ${all()}", has("two.txt"))
            assertTrue("${all()}", has(s(R.string.nat_att_open_named, "two.txt") + ", 7 B"))
        }
        arrives("two.txt")
    }

    @Test fun `what is added while others wait goes with them, and the same file can be added again`() {
        val file = Picked.file(app, "one.txt", "1".toByteArray())
        val run = Run()
        offline(true)
        run.add(file)
        run.add(file)
        assertEquals(2, run.waits().size)
        offline(false)
        run.add(Picked.file(app, "two.txt", "2".toByteArray()))
        assertEquals(listOf("one.txt", "one.txt", "two.txt"), onServer)
        nothingWaits()
    }

    @Test fun `what is added while another is on its way goes after it`() {
        val run = Run()
        var other: Thread? = null
        server.onUpload = {
            server.onUpload = {}
            other = thread { run.add(Picked.file(app, "two.txt", "2".toByteArray())) }
            val until = System.nanoTime() + 20_000_000_000
            while (run.waits().size < 2 && System.nanoTime() < until) Thread.sleep(5)
            assertEquals(2, run.waits().size)
        }
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        other!!.join(20_000)
        assertEquals(listOf("one.txt", "two.txt"), onServer)
        nothingWaits()
    }

    @Test fun `a server that fails is asked again later, without a word about it`() {
        val run = Run()
        server.refuse = refusal(503, "err.server")
        run.panel {
            pick(run, "one.txt")
            assertEquals(lastToast(s(R.string.nat_att_follows)), saidLast())
            assertTrue("${all()}", has(s(R.string.nat_later_trouble)))
            waitsInBlock("one.txt")
            server.refuse = null
            click(s(R.string.nat_att_retry))
            assertEquals(listOf("one.txt"), onServer)
            assertFalse("${all()}", has("one.txt") || has(s(R.string.nat_att_retry)))
        }
        arrives("one.txt")
    }

    /** At every frame from the pick on there is a line that waits, or the attachment. */
    @Test fun `while it goes there is a bar where it was added, and no moment without the file`() {
        val run = Run()
        val gate = run.tick.slow(uploads)
        run.panel {
            run.pickers.next = listOf(Picked.file(app, "one.txt", "one.txt".toByteArray()))
            val adding = thread { run.add(run.pickers.next.single()) }
            gate.arrived()
            until("on its way") { has("one.txt") }
            waitsInBlock("one.txt")
            assertTrue("${all()}", has(s(R.string.nat_later_sending)) && !has(s(R.string.nat_att_retry)))
            val there = s(R.string.nat_att_open_named, "one.txt") + ", 7 B"
            gate.release()
            val until = System.nanoTime() + 20_000_000_000
            while (adding.isAlive && System.nanoTime() < until) for (seen in frames(4) { all() }) {
                assertTrue("$seen", there in seen || "one.txt" in seen)
                assertFalse("said while it goes well: $seen", s(R.string.nat_later_trouble) in seen)
            }
            adding.join(20_000)
            until("arrived") { has(there) && !has("one.txt") }
        }
        nothingWaits()
    }

    @Test fun `a completed task still shows what waits for it, until it went`() {
        val run = Run()
        offline(true)
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        runBlocking { run.repo.setDone(TASK) }
        run.panel {
            assertTrue("${all()}", has(s(R.string.att_title).uppercase()) && has("one.txt") && !has(card) && !has(s(R.string.att_add)))
            offline(false)
            run.later()
            settle()
            assertTrue("${all()}", has(s(R.string.nat_att_open_named, "one.txt") + ", 1 B") && !has("one.txt"))
        }
    }

    @Test fun `with attachments switched off, or a server without files, what was added waits in the card`() {
        for (server in listOf(false, true)) {
            fresh()
            val run = Run()
            if (server) this.server.on = false
            runBlocking { run.repo.refresh() }
            offline(true)
            run.add(Picked.file(app, "one.txt", "1".toByteArray()))
            if (!server) run.tick.features.context.user.set(AttachmentsFeature.id, false)
            run.panel {
                assertFalse("${all()}", run.tick.features.isEnabled(AttachmentsFeature.id) || has(s(R.string.att_title).uppercase()))
                assertTrue("${all()}", has(card) && all().count { it == "one.txt" } == 1)
                click(s(R.string.nat_later_withdraw, "one.txt"))
                assertFalse("${all()}", has(card) || has("one.txt"))
            }
        }
    }

    // ---------- it cannot be done ----------

    private fun sentence(name: String, why: Int, vararg args: Any) = s(R.string.att_failed, name, s(why, *args))

    /** [name] stands in the block Attachments as not added, with the reason, and as nothing else. */
    private fun AppStage.notAddedInBlock(sentence: String, name: String, again: Boolean) {
        val all = all()
        assertEquals("once: $all", 1, all.count { it == sentence })
        assertTrue("$all", all.indexOf(s(R.string.att_title).uppercase()) < all.indexOf(sentence) && all.indexOf(sentence) < all.indexOf(s(R.string.att_add)))
        assertTrue("a cross: $all", canClick(s(R.string.map_remove_place_label, name)))
        assertEquals("$all", again, canClick(s(R.string.nat_att_retry_named, name)))
        assertFalse("it does not wait: $all", has(s(R.string.nat_later_withdraw, name)) || has(s(R.string.nat_later_wait_connection)) || has(card) || has(s(R.string.nat_att_not_sent)))
    }

    /** The upload can be long after the pick, with the person on another screen: a message alone is easily missed. */
    @Test fun `what is refused is told once, and stays with the task as not added until the person takes it away`() {
        val large = ByteArray(1024 * 1024 + 1)
        val ways = listOf(
            Triple("too large for the server", sentence("one.txt", R.string.err_file_too_big, 1), false) to { server.maxUploadMb = 1 },
            Triple("no room", sentence("one.txt", R.string.err_storage_full, 20), true) to { server.refuse = refusal(413, "err.storage_full") },
            Triple("too many", sentence("one.txt", R.string.err_too_many_files, 20), true) to { server.refuse = refusal(400, "err.too_many_files") },
            Triple("something else", sentence("one.txt", R.string.err_forbidden), false) to { server.refuse = refusal(403, "err.forbidden") },
        )
        for ((way, trouble) in ways) {
            val (how, sentence, again) = way
            fresh()
            clock = NOW
            trouble()
            val run = Run()
            runBlocking { run.repo.refresh() }
            run.panel {
                run.pickers.next = listOf(Picked.file(app, "one.txt", if (server.maxUploadMb == 1) large else ByteArray(5)))
                click(s(R.string.att_add))
                click(s(R.string.nat_att_files))
                assertEquals(how, lastToast(sentence), saidLast())
                notAddedInBlock(sentence, "one.txt", again)
            }
            nothingSaid()
            // Whatever happens now, it is not sent again by itself: not after a round, not in another run of the app.
            server.refuse = null
            val asked = keys.size
            repeat(3) { Run().later() }
            assertEquals(how, asked, keys.size)
            assertEquals("$how: nothing waits", emptyList<LaterChoice>(), Run().left())
            assertNull(how, saidLast())
            assertEquals("$how: a copy only of what can be sent again", again, copies.any { it.endsWith(".jpg") })
            assertEquals("$how: nothing still lent", 0, app.contentResolver.persistedUriPermissions.size)
            assertEquals("$how: nothing is lost with a logout", emptyMap<String, Int>(), Run().unsent())
            Run().panel {
                notAddedInBlock(sentence, "one.txt", again)
                click(s(R.string.map_remove_place_label, "one.txt"))
                assertFalse("$how: gone at once: ${all()}", has(sentence))
            }
            nothingWaits(how)
        }
    }

    @Test fun `what was refused for want of room is sent again by hand, once, with the same key`() {
        server.knowsKeys = true
        server.refuse = refusal(413, "err.storage_full")
        val sentence = sentence("one.txt", R.string.err_storage_full, 20)
        Run().add(Picked.file(app, "one.txt", "1".toByteArray()))
        // Its original is not needed any more.
        Picked.reset()
        nothingSaid()
        val run = Run()
        run.panel {
            click(s(R.string.nat_att_retry_named, "one.txt"))
            assertEquals("still no room", lastToast(sentence), saidLast())
            notAddedInBlock(sentence, "one.txt", again = true)
            offline(true)
            click(s(R.string.nat_att_retry_named, "one.txt"))
            waitsInBlock("one.txt")
            assertFalse("it waits now: ${all()}", has(sentence))
            assertEquals(mapOf("nat_unsent_files" to 1), run.unsent())
        }
        offline(false)
        server.refuse = null
        arrives("one.txt")
        assertKeys(1, uploads = 3)
    }

    @Test fun `a file of a new task that is refused stays with that task`() {
        val run = Run()
        runBlocking { run.tick.features.setServerConfig(run.repo.serverConfig.first()) }
        server.refuse = refusal(413, "err.storage_full")
        offline(true)
        val picks = Pick.json(listOf(Pick(Picked.file(app, "one.txt", "1".toByteArray()).toString()), Pick("content://gone/1", "gone.txt")))!!
        val id = runBlocking { run.repo.addTask("Keep the receipt", later = mapOf(Pick.FIELD to picks))!! }
        offline(false)
        // As the composer and Quick add do after they made it.
        runBlocking { AfterCreates.run(app, run.repo, id, listOf(AttachmentsFeature)) {} }
        nothingSaid()
        val stack = BackStack(listOf(FeatureList.START, Screen.Destination(Dest.TASK, id)))
        appStage(run.tick, content = { CompositionLocalProvider(LocalActivityResultRegistryOwner provides run.pickers) { Shell(run.tick.features, stack) } }) {
            notAddedInBlock(sentence("one.txt", R.string.err_storage_full, 20), "one.txt", again = true)
            notAddedInBlock(sentence("gone.txt", R.string.nat_att_unreadable), "gone.txt", again = false)
        }
        run.panel { assertFalse("only there: ${all()}", has(sentence("one.txt", R.string.err_storage_full, 20))) }
    }

    @Test fun `ended at any moment while it is refused - there is one line, and nothing waits`() {
        val sentence = sentence("one.txt", R.string.err_storage_full, 20)
        var ended = 0
        for (writes in 1..25) {
            fresh()
            clock = NOW
            server.refuse = refusal(413, "err.storage_full")
            val run = Run()
            run.life.writesLeft = writes
            run.panel { pick(run, "one.txt") }
            if (run.life.over) ended++
            if (run.life.over && copies.isEmpty() && Run(dead = true).left().isEmpty()) continue
            // Somebody has the app open, so it is told.
            Run().run { panel(heard = true) { repeat(2) { later() } } }
            Run().run {
                assertEquals("write $writes", emptyList<LaterChoice>(), left())
                panel { notAddedInBlock(sentence, "one.txt", again = true) }
            }
        }
        assertTrue("$ended", ended in 4..24)
    }

    @Test fun `with attachments switched off the line is gone with its block, and it is there again after that`() {
        server.refuse = refusal(413, "err.storage_full")
        val sentence = sentence("one.txt", R.string.err_storage_full, 20)
        val run = Run()
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        run.panel {
            run.tick.features.context.user.set(AttachmentsFeature.id, false)
            settle()
            assertFalse("${all()}", has(sentence) || has(card))
            run.tick.features.context.user.set(AttachmentsFeature.id, true)
            settle()
            notAddedInBlock(sentence, "one.txt", again = true)
        }
    }

    /** What m6h and m6i left waiting in the phone's store, refused by this version: the same line. */
    @Test fun `what an older version left waiting stays with the task when it is refused`() {
        val uri = Picked.file(app, "old.txt", "old".toByteArray())
        val row = """[{"task":"$TASK","field":"@attachments","value":[{"uri":"$uri","name":"old.txt","added":"abc"}],"ready":true,"tried":1,"tries":1}]"""
        runBlocking { store.write(Run().repo.sessions.peek()!!) { it.setMeta(Meta.LATER, row) } }
        server.refuse = refusal(413, "err.storage_full")
        val run = Run()
        run.panel(heard = true) {
            run.later()
            settle()
            assertEquals(lastToast(sentence("old.txt", R.string.err_storage_full, 20)), saidLast())
            nothingSaid()
            settle()
            // The app never had this one itself, and gives back what it was lent: there is nothing to send again.
            notAddedInBlock(sentence("old.txt", R.string.err_storage_full, 20), "old.txt", again = false)
        }
    }

    @Test fun `what was refused goes with a logout, and waits for the same person when the server ended the login`() {
        server.refuse = refusal(413, "err.storage_full")
        val run = Run()
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        SyncHooks.runAccountWiped(app, mayReturn = true)
        assertEquals(2, copies.size)
        SyncHooks.runAccountWiped(app)
        assertEquals(emptyList<String>(), copies)
    }

    @Test fun `the task was deleted for good meanwhile - whoever added the file hears so, once`() {
        val run = Run()
        offline(true)
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        nothingSaid()
        offline(false)
        sample.forget(runBlocking { run.repo.task(TASK) }!!.title)
        runBlocking { run.repo.refresh() }
        run.later()
        assertEquals(notAdded("one.txt", R.string.err_not_found), saidLast())
        nothingSaid()
        arrives()
        assertNull(saidLast())
    }

    @Test fun `the task is in the trash - the file waits until it comes back`() {
        val run = Run()
        offline(true)
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        offline(false)
        runBlocking { run.repo.deleteTask(TASK) }
        run.later()
        assertEquals(emptyList<String>(), onServer)
        runBlocking { run.repo.restoreTask(TASK) }
        run.later()
        arrives("one.txt")
    }

    @Test fun `logging out - nothing goes any more, and nothing of it is left for the next person`() {
        val run = Run()
        offline(true)
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        assertEquals("the warning counts it", mapOf("nat_unsent_files" to 1), run.unsent())
        runBlocking { run.repo.logout(agreed = 100) }
        assertEquals(emptyList<LaterChoice>(), run.left())
        SyncHooks.runAccountWiped(app)
        assertEquals(emptyList<String>(), copies)
        offline(false)
        Run().later()
        assertEquals(emptyList<String>(), onServer)
    }

    @Test fun `logging out while the first of two goes - the second stays here`() {
        val run = Run()
        server.onUpload = { runBlocking { run.repo.logout(agreed = 100) } }
        run.add(Picked.file(app, "one.txt", "1".toByteArray()), Picked.file(app, "two.txt", "2".toByteArray()))
        assertEquals(1, server.asked.count { "POST" in it })
        assertNull(saidLast())
        assertEquals(emptyList<LaterChoice>(), run.left())
    }

    @Test fun `with attachments switched off what waits still goes`() {
        val run = Run()
        offline(true)
        run.add(Picked.file(app, "one.txt", "1".toByteArray()))
        offline(false)
        run.tick.features.context.user.set(AttachmentsFeature.id, false)
        assertFalse(run.tick.features.isEnabled(AttachmentsFeature.id))
        run.later()
        arrives("one.txt")
    }

    // ---------- the camera ----------

    @Test fun `a photo of the camera without a connection goes by itself, once`() {
        val run = Run()
        offline(true)
        runBlocking { run.repo.refresh() }
        run.panel {
            shoot(run)
            assertEquals(lastToast(s(R.string.nat_att_follows)), saidLast())
            waitsInBlock(photoName(NOW))
            assertFalse("once, not as one that was refused as well: ${all()}", has(s(R.string.nat_att_not_sent)))
            assertEquals(mapOf("nat_unsent_photos" to 1), run.unsent())
            // It is nowhere else: the cross asks first.
            click(s(R.string.nat_later_withdraw, photoName(NOW)))
            click(s(R.string.dialog_cancel))
            waitsInBlock(photoName(NOW))
        }
        offline(false)
        arrives(photoName(NOW))
    }

    @Test fun `ended while the photo goes, on either side`() {
        for (after in listOf(false, true)) {
            fresh()
            clock = NOW
            val run = Run()
            if (after) run.life.endsAfter = uploads else run.life.endsBefore = uploads
            run.panel { shoot(run) }
            arrives(photoName(NOW), how = "after $after")
        }
    }

    @Test fun `a photo the server does not want stays with the task, and can be sent again`() {
        val run = Run()
        server.refuse = refusal(413, "err.storage_full")
        run.panel {
            shoot(run)
            assertEquals(notAdded(photoName(NOW), R.string.err_storage_full, 20), saidLast())
            assertFalse("it does not wait for its turn: ${all()}", has(s(R.string.nat_later_withdraw, photoName(NOW))) || has(card))
            assertTrue("with why: ${all()}", has(s(R.string.nat_att_not_sent)) && has(s(R.string.err_storage_full, 20)))
            assertEquals("nobody else has it, so a logout asks about it", mapOf("nat_unsent_photos" to 1), run.unsent())
            server.refuse = null
            click(s(R.string.nat_att_retry_named, photoName(NOW)))
            assertFalse("${all()}", has(s(R.string.nat_att_not_sent)))
        }
        arrives(photoName(NOW))
    }

    // ---------- from the version before this ----------

    /** Photos for a task that was there only waited in the app's folder, with what the task had as a number. */
    @Test fun `a photo that waits from an older version is shown, and goes once`() {
        for (arrived in listOf(false, true)) {
            fresh()
            clock = NOW
            server.knowsKeys = true
            val run = Run()
            val photo = SamplePictures.jpeg(64, 48)
            val dir = File(app.filesDir, KeptPhotos.FOLDER + "/" + runBlocking { run.repo.attachments.owner() }).apply { mkdirs() }
            File(dir, "shot.jpg").writeBytes(photo)
            File(dir, "shot.json").writeText("""{"task":"$TASK","name":"photo.jpg","at":$NOW,"tried":true}""")
            // What that version sent of it: the photo saved again.
            val sent = runBlocking { UriReader(app).read(Pick(Uri.fromFile(File(dir, "shot.jpg")).toString(), "photo.jpg", camera = true), "sent", 1 shl 20) } as Read.Ready
            if (arrived) server.put(TASK, "photo.jpg", "image/jpeg", sent.out.file.readBytes(), 64, 48)
            runBlocking { run.repo.refresh() }
            run.panel {
                assertTrue("${all()}", has(s(R.string.nat_att_not_sent)))
                click(s(R.string.nat_att_retry_named, "photo.jpg"))
                assertFalse("${all()}", has(s(R.string.nat_att_not_sent)))
            }
            arrives("photo.jpg", how = "arrived $arrived")
            // That version gave it no key; its file was called "shot".
            assertKeys(if (arrived) 0 else 1)
        }
    }

    /** What m6g wrote for a new task: no "fresh", no "added", and "had" as a number. */
    @Test fun `what waits for a new task from an older version still goes, once`() {
        for (arrived in listOf(false, true)) {
            fresh()
            clock = NOW
            val uri = Picked.file(app, "old.txt", "old".toByteArray())
            val row = """[{"task":"$TASK","field":"@attachments","value":[{"uri":"$uri","name":"old.txt","had":0,"went":["old.txt",3]}],"ready":true,"tried":1,"tries":1,"begun":["$uri"]}]"""
            runBlocking { store.write(Run().repo.sessions.peek()!!) { it.setMeta(Meta.LATER, row) } }
            if (arrived) server.put(TASK, "old.txt", "text/plain", "old".toByteArray())
            else {
                server.knowsKeys = true
                server.refuse = refusal(503, "err.server")
                repeat(3) { Run().later() }
                assertKeys(1)
                server.refuse = null
            }
            Run().add(Picked.file(app, "new.txt", "new".toByteArray()))
            arrives("old.txt", "new.txt", how = "arrived $arrived")
            assertKeys(if (arrived) 1 else 2)
        }
    }

    private companion object {
        const val TASK = "passport"
    }
}
