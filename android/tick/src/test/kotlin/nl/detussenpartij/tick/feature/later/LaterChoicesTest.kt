package nl.detussenpartij.tick.feature.later

import android.app.Application
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.ComposerDraft
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.core.taskedit.LaterChoice
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.Pick
import nl.detussenpartij.tick.feature.hatrigger.HaTriggerFeature
import nl.detussenpartij.tick.feature.share.ShareDraft
import nl.detussenpartij.tick.feature.share.ShareFeature
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SampleData
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.lastToast
import nl.detussenpartij.tick.ui.nothingSaid
import nl.detussenpartij.tick.ui.saidLast
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Whom to share a new task with, its Home Assistant triggers and its files go to the server after the task, in calls of
 * their own. The app can be ended before, between and after those: what was chosen gets there all the same, once.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class LaterChoicesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    private val store = MemoryStore()
    private val server = LaterServer(SampleServer(SampleData.tasks("en")))

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
        nothingSaid()
        ComposerDrafts.clear()
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    // Every run gives its new tasks other ids.
    private var runs = 0
    private var clock = NOW

    /** One run of the app on this phone. */
    private inner class Run(dead: Boolean = false) {
        val life = Life(server).apply { over = dead }
        val tick = SampleTick("en", wrap = { life }, store = life.store(store), firstId = 1000 * runs++, at = clock)
        val repo get() = tick.repo

        init {
            // Who else is on this Tick: without them there is no sharing.
            if (!dead) runBlocking { repo.sharing.refresh() }
        }

        fun named(title: String): Task? = runBlocking { repo.openTasks.first() + repo.recentlyDone.first() }.firstOrNull { it.title == title }

        /** Makes a task with [chosen] in the composer, and taps Add. */
        fun compose(title: String, chosen: Map<String, JsonElement>) {
            runBlocking { tick.features.setServerConfig(repo.serverConfig.first()) }
            ComposerDrafts.keep(repo.sessions.peek(), ComposerDraft(title = title, fields = chosen))
            appStage(tick, content = { Shell(tick.features, BackStack(listOf(FeatureList.START))) }, drafts = true) { click(s(R.string.ui_add)) }
        }

        /** Every wait for a next try is over. */
        fun later() = also {
            waits()
            runBlocking { repo.refresh() }
        }

        fun waits() {
            clock += LaterChoice.MOST_MS
            tick.now = clock
        }

        fun left() = runBlocking { repo.later.all() }
        fun unsent() = runBlocking { repo.unsentBesides() }.associate { app.resources.getResourceEntryName(it.what) to it.count }
    }

    private val alex = mapOf(ShareFeature.DRAFT to ShareDraft.of(Person("u2", "Alex")))
    private val home = mapOf(HaTriggerFeature.DRAFT to JsonArray(listOf(JsonPrimitive("t1"))))
    private fun file(vararg names: String = arrayOf("manual.txt")): Map<String, JsonElement> =
        mapOf(Pick.FIELD to Pick.json(names.map { Pick(Picked.file(app, it, ByteArray(5) { 'a'.code.toByte() }).toString(), it) })!!)

    private fun posts(what: String): (HttpRequest) -> Boolean = { it.method != "GET" && what in it.url }
    private val makesTask: (HttpRequest) -> Boolean = { it.method == "POST" && it.url.endsWith("/api/tasks") }

    /** What the server has of the task [title]: people, triggers and files. */
    private fun has(title: String = TITLE): String {
        val id = (server.inner.id(title) ?: return "no task")
        return "people ${server.shares.filter { it.task == id }.map { it.person }}, triggers ${server.links[id].orEmpty()}, files ${server.files.filter { it.task == id }.map { it.name }}"
    }

    private val copies get() = File(app.filesDir, "photos").walkTopDown().filter { it.isFile }.map { it.name }.toList()

    // ---------- the app is ended ----------

    /** [chosen], with the app ended by [end]; the next run has to bring the server to [expected], and not further. */
    private fun ended(chosen: Map<String, JsonElement>, expected: String, end: Life.() -> Unit) {
        Run().apply { life.end() }.compose(TITLE, chosen)
        assertTrue("the next run finds something to do", Run(dead = true).left().isNotEmpty())
        repeat(3) { Run().later() }
        assertEquals(expected, has())
        assertEquals(emptyList<LaterChoice>(), Run().left())
        assertEquals("nothing left behind", emptyList<String>(), copies)
        assertEquals(0, app.contentResolver.persistedUriPermissions.size)
    }

    private val shared = "people [u2], triggers [], files []"
    private val linked = "people [], triggers [t1], files []"
    private val attached = "people [], triggers [], files [manual.txt]"

    @Test fun `ended before the person was asked`() = ended(alex, shared) { endsAfter = makesTask }
    @Test fun `ended before the trigger was set`() = ended(home, linked) { endsAfter = makesTask }
    @Test fun `ended before the file was sent`() = ended(file(), attached) { endsAfter = makesTask }

    @Test fun `ended before the task itself went`() = ended(alex + home + file(), "people [u2], triggers [t1], files [manual.txt]") { endsBefore = makesTask }

    @Test fun `ended while the person was asked - the server does not have it`() = ended(alex, shared) { endsBefore = posts("/api/shares") }
    @Test fun `ended while the person was asked - the server has it`() {
        ended(alex, shared) { endsAfter = posts("/api/shares") }
        assertEquals("nobody is asked twice", 1, server.shares.size)
    }

    @Test fun `ended while the trigger was set - the server does not have it`() = ended(home, linked) { endsBefore = posts("/api/hatrigger") }
    @Test fun `ended while the trigger was set - the server has it`() {
        ended(home, linked) { endsAfter = posts("/api/hatrigger") }
        assertEquals("a second time would make a trigger that went off ready again", 1, server.asked.count { "/hatrigger/" in it })
    }

    @Test fun `ended while the file went - the server does not have it`() = ended(file(), attached) { endsBefore = posts("/attachments") }
    @Test fun `ended while the file went - the server has it`() = ended(file(), attached) { endsAfter = posts("/attachments") }

    @Test fun `ended at the second of two files that look the same`() =
        ended(file("one/manual.txt", "two/manual.txt"), "people [], triggers [], files [manual.txt, manual.txt]") {
            var n = 0
            endsAfter = { posts("/attachments")(it) && ++n == 2 }
        }

    /** Nothing but the address was kept: the app was ended before it had copied the file, and may not read it any more. */
    @Test fun `a file that cannot be read any more is told, and does not wait for ever`() {
        Run().apply {
            life.endsAfter = makesTask
            runBlocking { repo.addTask(TITLE, later = mapOf(Pick.FIELD to Pick.json(listOf(Pick("content://gone/1", "manual.txt")))!!)) }
        }
        Run().later()
        assertEquals("people [], triggers [], files []", has())
        assertTrue("nobody was there to hear it", Run().left().single().refused)
        val run = Run()
        run.waits()
        runBlocking { run.tick.features.setServerConfig(run.repo.serverConfig.first()) }
        appStage(run.tick, content = {
            Shell(run.tick.features, BackStack(listOf(FeatureList.START)))
            TellNote(R.string.nat_ok, null)
        }) {
            runBlocking { run.repo.refresh() }
            settle()
            assertEquals(lastToast(s(R.string.att_failed, "manual.txt", s(R.string.nat_att_unreadable))), saidLast())
        }
        assertEquals(emptyList<LaterChoice>(), run.left())
    }

    @Test fun `the file is sent from the app's own copy when the other app has none any more`() {
        Run().apply { life.endsAfter = makesTask }.compose(TITLE, file())
        Picked.reset()
        Run().later()
        assertEquals(attached, has())
    }

    /** The photo is nowhere else: it goes by itself, and when the server does not want it, it stays with the task. */
    @Test fun `a photo of the camera goes in the next run, and stays when the server says no`() {
        fun shot(title: String) {
            val run = Run()
            val hub = AttachHub.of(app, run.repo)
            val mark = run.repo.sessions.peek()!!
            hub.kept.expect(mark, "shot", null)
            AttachPaths.camera(AttachPaths.root(app.cacheDir), "shot").also { it.parentFile!!.mkdirs() }.writeBytes(SamplePictures.jpeg(64, 48))
            val pick = hub.kept.arrived(mark, "shot")!!.pick
            run.life.endsAfter = makesTask
            run.compose(title, mapOf(Pick.FIELD to Pick.json(listOf(pick))!!))
        }
        shot(TITLE)
        repeat(2) { Run().later() }
        assertEquals(1, server.files.size)
        assertTrue(has(), "photo" in has())
        assertEquals(emptyList<String>(), copies)

        shot("Paint the fence")
        server.refuse = { if (posts("/attachments")(it)) server.refusal(400, "err.att_type") else null }
        Run().later()
        assertTrue(copies.any { it.endsWith(".jpg") })
        assertEquals("told as soon as somebody is there", 1, Run().left().size)
        server.refuse = { null }
    }

    // ---------- no connection, a server that fails ----------

    @Test fun `without a connection it follows by itself, and the app says so`() {
        val run = Run()
        server.inner.offline = true
        run.compose(TITLE, alex + home + file())
        assertEquals(lastToast(s(R.string.nat_later_follows)), saidLast())
        assertEquals(mapOf("nat_unsent_invites" to 1, "nat_unsent_triggers" to 1, "nat_unsent_files" to 1), run.unsent())
        assertEquals("what is lent is given back: the app has a copy", 0, app.contentResolver.persistedUriPermissions.size)
        server.inner.offline = false
        run.later()
        assertEquals("people [u2], triggers [t1], files [manual.txt]", has())
        assertEquals(emptyMap<String, Int>(), run.unsent())
        assertEquals(emptyList<String>(), copies)
    }

    @Test fun `a server that fails is asked again later, and what it did not take is told once`() {
        val run = Run()
        server.refuse = { if (posts("/api/shares")(it)) HttpResponse(503, "busy") else if (posts("/hatrigger/")(it)) server.refusal(400, "err.hatrigger_invalid") else null }
        run.compose(TITLE, alex + home)
        assertEquals(1, server.asked.count { "shares" in it })
        assertEquals("a no is a no", listOf(ShareFeature.DRAFT), run.left().map { it.field })
        runBlocking { run.repo.refresh() }
        assertEquals("not at every round", 1, server.asked.count { "shares" in it })
        server.refuse = { null }
        run.later()
        assertEquals(shared, has())
        assertEquals(1, server.asked.count { "hatrigger" in it })
    }

    // ---------- meanwhile ----------

    private fun waiting(chosen: Map<String, JsonElement>): Pair<Run, String> {
        val run = Run()
        server.inner.offline = true
        run.compose(TITLE, chosen)
        server.inner.offline = false
        return run to run.named(TITLE)!!.id
    }

    @Test fun `the task was deleted, and came back`() {
        val (run, id) = waiting(alex + file())
        runBlocking { run.repo.deleteTask(id) }
        run.later()
        assertTrue(server.shares.isEmpty() && server.files.isEmpty())
        runBlocking { run.repo.restoreTask(id) }
        run.later()
        assertEquals("people [u2], triggers [], files [manual.txt]", has())
    }

    @Test fun `the task was ticked - it still gets what was chosen`() {
        val (run, id) = waiting(alex + file())
        runBlocking { run.repo.setDone(id) }
        run.later()
        assertEquals("people [u2], triggers [], files [manual.txt]", has())
    }

    @Test fun `the task is gone from the server - nothing is done and nothing stays`() {
        Run().apply { life.endsBefore = posts("/api/shares") }.compose(TITLE, alex + home + file())
        // Deleted for good in the browser, while the app was not there.
        server.inner.forget(TITLE)
        repeat(2) { Run().later() }
        assertTrue(server.shares.isEmpty() && server.files.isEmpty() && server.links.isEmpty())
        assertEquals(emptyList<LaterChoice>(), Run().left())
        assertEquals(emptyList<String>(), copies)
    }

    @Test fun `the list became shared - who is in it has the task, somebody else cannot be asked and it says so`() {
        server.sharedLists["Home"] = listOf("u2")
        for ((person, told) in listOf(Person("u2", "Alex") to false, Person("u3", "Sanne") to true)) {
            nothingSaid()
            val run = Run()
            val id = runBlocking { run.repo.addTask("With ${person.name}", list = "Home")!! }
            val sent = runBlocking { ShareFeature.send(app, run.repo, Later(id, ShareDraft.of(person))) }
            assertEquals(AfterCreate.Sent.DONE, sent)
            assertEquals(if (told) lastToast(s(R.string.err_share_in_shared_list)) else null, saidLast())
        }
        assertTrue(server.shares.isEmpty())
    }

    @Test fun `what was chosen in the task itself meanwhile is what counts`() {
        val (run, id) = waiting(alex + home)
        // The task goes first; the choices wait for their turn.
        server.refuse = { if (it.method != "GET" && ("/api/shares" in it.url || "/hatrigger/" in it.url)) HttpResponse(503, "busy") else null }
        run.later()
        server.refuse = { null }
        server.shares += LaterServer.Share(id, "u2", "copy")
        server.links[id] = listOf("t2")
        run.later()
        assertEquals("people [u2], triggers [t2], files []", has())
        assertEquals("copy", server.shares.single().mode)
        assertEquals(emptyList<LaterChoice>(), run.left())
    }

    // ---------- whose it is ----------

    @Test fun `logging out takes it along, and tries it first`() {
        val (run, _) = waiting(alex + file())
        run.waits()
        runBlocking { assertTrue(run.repo.logout(agreed = 99)) }
        assertEquals("sent first", "people [u2], triggers [], files [manual.txt]", has())
        assertEquals(emptyList<LaterChoice>(), run.left())

        val (off, _) = waiting(alex)
        server.inner.offline = true
        runBlocking { assertTrue(off.repo.logout(agreed = 99)) }
        assertEquals("gone with the login", emptyList<LaterChoice>(), off.left())
    }


    private companion object {
        const val TITLE = "Fix the bike"
    }
}
