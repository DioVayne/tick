package nl.detussenpartij.tick.feature.later

import android.app.Application
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.sharing.ShareMode
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.ComposerDraft
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.core.taskedit.LaterChoice
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.AttachmentsFeature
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

    private val before = TickCore.setup
    private val store = MemoryStore()
    private val server = LaterServer(SampleServer(SampleData.tasks("en")))

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
        nothingSaid()
        ComposerDrafts.clear()
        // TickApp does this in the app; here there is a plain Application.
        TickCore.setup = TickCore.Setup(afterCreates = { FeatureList.afterCreates })
    }

    @After fun tearDown() {
        TickCore.setup = before
        AttachWork.io = Dispatchers.IO
    }

    // Every run gives its new tasks other ids.
    private var runs = 0
    private var clock = NOW

    /** One run of the app on this phone. */
    private inner class Run(dead: Boolean = false, end: Life.() -> Unit = {}) {
        val life = Life(server).apply { over = dead }.apply(end)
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

    @Test fun `a file of a new task keeps its key, from the first try to the last and over every run`() {
        server.refuse = { if (posts("/attachments")(it)) HttpResponse(503, "busy") else null }
        val run = Run()
        run.compose(TITLE, file("one.txt", "two.txt"))
        repeat(2) { Run().later() }
        server.refuse = { null }
        Run().later()
        assertEquals("people [], triggers [], files [one.txt, two.txt]", has())
        assertEquals("${server.keys}", listOf(8, 2), listOf(server.keys.size, server.keys.toSet().size))
        for (key in server.keys) assertEquals(key, java.util.UUID.fromString(key).toString())
        // The same files for another task are other files.
        Run().compose("$TITLE too", file("one.txt", "two.txt"))
        assertEquals(4, server.keys.toSet().size)
    }

    /** The key of a file of a new task follows from the task and where the file is: what is picked later has another. */
    @Test fun `the same file picked again for the task that was made with it is another attachment`() {
        server.knowsKeys = true
        val run = Run()
        val file = file()
        run.compose(TITLE, file)
        assertEquals(attached, has())
        val again = Pick.list(file[Pick.FIELD]).single()
        runBlocking { AttachmentsFeature.add(app, run.repo, run.named(TITLE)!!.id, listOf(Pick(again.uri))) }
        assertEquals("people [], triggers [], files [manual.txt, manual.txt]", has())
    }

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

    // ---------- seen in the task, and taken back ----------

    /** The panel of the task [title] in [run]. */
    private fun panel(run: Run, title: String = TITLE, lang: String = "en", features: FeatureRegistry = run.tick.features, fontScale: Float = 1f, width: Int = 411, height: Int = 891, act: AppStage.() -> Unit) {
        runBlocking { features.setServerConfig(run.repo.serverConfig.first()) }
        val stack = BackStack(listOf(FeatureList.START, Screen.Destination(Dest.TASK, run.named(title)!!.id)))
        appStage(run.tick, lang, features = features, fontScale = fontScale, width = width, height = height, content = {
            Shell(features, stack)
            TellNote(R.string.nat_ok, null)
        }, act = act)
    }

    /** The heading of the block is drawn in capitals. */
    private val heading get() = s(R.string.nat_att_not_sent).uppercase()
    private fun cross(name: String) = s(R.string.nat_later_withdraw, name)
    private val withAlex get() = s(R.string.add_share_set) + " Alex"
    private val both = mapOf(HaTriggerFeature.DRAFT to JsonArray(listOf(JsonPrimitive("t1"), JsonPrimitive("t2"))))

    @Test fun `everything that waits is in the task with a cross, and one of several can be taken back`() {
        for (lang in listOf("en", "nl")) for ((width, height) in listOf(411 to 891, 1280 to 800)) {
            server.files.clear(); server.shares.clear(); server.links.clear()
            val title = "$TITLE $lang $width"
            val run = Run()
            runBlocking { run.repo.triggers.refresh() }
            server.inner.offline = true
            run.compose(title, alex + both + file("one.txt", "two.txt"))
            panel(run, title, lang, width = width, height = height) {
                assertTrue("${all()}", has(heading))
                for (name in listOf(withAlex, "Sam comes home", "The door opens", "one.txt", "two.txt")) {
                    assertTrue("$name: ${all()}", canClick(cross(name)) && isButton(cross(name)))
                    assertTrue("$name: room for a finger", touchSize(cross(name)) >= 47.9f)
                }
                assertTrue(has(s(R.string.nat_later_wait_connection)) && !has(s(R.string.nat_later_trouble)) && !has(s(R.string.nat_att_retry)))
                click(cross("Sam comes home"))
                click(cross("one.txt"))
                assertFalse("gone at once: ${all()}", has("Sam comes home") || has("one.txt"))
                assertTrue("the others stay: ${all()}", has("The door opens") && has("two.txt") && has(withAlex))
                assertEquals("only what waits has a file on the phone", 1, copies.count { !it.endsWith(".json") })
                server.inner.offline = false
                run.later()
                settle()
                assertEquals("people [u2], triggers [t2], files [two.txt]", this@LaterChoicesTest.has(title))
                assertFalse("the block goes by itself: ${all()}", has(heading))
            }
            assertEquals(emptyList<LaterChoice>(), run.left())
            assertEquals(emptyList<String>(), copies)
        }
    }

    @Test fun `what is added later stands in its own block, what the task was made with in the card`() {
        val (run, id) = waiting(alex + file("one.txt"))
        server.inner.offline = true
        runBlocking { AttachmentsFeature.add(app, run.repo, id, listOf(Pick(Picked.file(app, "two.txt", ByteArray(2)).toString()))) }
        panel(run) {
            val at = listOf(heading, "one.txt", s(R.string.detail_description).uppercase(), s(R.string.att_title).uppercase(), "two.txt", s(R.string.att_add)).map { all().indexOf(it) }
            assertEquals("${all()}", at.sorted().filter { it >= 0 }, at)
            assertEquals("each once: ${all()}", listOf(1, 1), listOf("one.txt", "two.txt").map { name -> all().count { it == name } })
            click(cross("two.txt"))
            assertTrue("${all()}", has("one.txt") && !has("two.txt"))
        }
        // Without the block nothing waits unseen.
        runBlocking { AttachmentsFeature.add(app, run.repo, id, listOf(Pick(Picked.file(app, "three.txt", ByteArray(3)).toString()))) }
        val off = MemoryUserSwitches().also { it.set(AttachmentsFeature.id, false) }
        panel(run, features = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), off)) {
            assertTrue("${all()}", has(heading) && has("one.txt") && has("three.txt") && !has(s(R.string.att_title).uppercase()))
        }
        server.inner.offline = false
        run.later()
        assertEquals("people [u2], triggers [], files [one.txt, three.txt]", has())
    }

    @Test fun `it is seen with the features switched off, and large text is not cut off`() {
        val (run, _) = waiting(alex + home + file())
        server.inner.offline = true
        runBlocking { run.repo.refresh() }
        val off = MemoryUserSwitches().also { for (id in listOf("share", "attachments")) it.set(id, false) }
        panel(run, features = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), off), fontScale = 2f) {
            for (name in listOf(withAlex, s(R.string.hatrigger_settings), "manual.txt")) assertTrue("$name: ${all()}", canClick(cross(name)))
            val here = listOf(withAlex, "manual.txt", s(R.string.nat_later_wait_connection))
            assertEquals(emptyList<String>(), cut().filter { it in here })
            click(cross(withAlex))
            click(cross("manual.txt"))
            click(cross(s(R.string.hatrigger_settings)))
        }
        server.inner.offline = false
        run.later()
        assertEquals("people [], triggers [], files []", has())
        assertEquals(emptyList<LaterChoice>(), run.left())
        server.inner.offline = false
    }

    @Test fun `a server that fails is not called a missing connection, and it can be tried again at once`() {
        val run = Run()
        server.refuse = { if (posts("/api/shares")(it)) HttpResponse(503, "busy") else null }
        run.compose(TITLE, alex)
        panel(run) {
            assertTrue("${all()}", has(s(R.string.nat_later_trouble)) && !has(s(R.string.nat_later_wait_connection)))
            server.refuse = { null }
            click(s(R.string.nat_att_retry))
            assertEquals(shared, has())
            assertFalse("${all()}", has(heading))
        }
    }

    /**
     * The answer to [what] was lost and the app ended. In the next run, without a connection, [name] is taken back, and
     * the app ends once more. With a connection it turns out whether the server [got] it.
     */
    private fun lost(chosen: Map<String, JsonElement>, what: String, name: String, expected: String, got: Boolean, message: String = s(R.string.nat_later_sent, name)) {
        Run().apply { if (got) life.endsAfter = posts(what) else life.endsBefore = posts(what) }.compose(TITLE, chosen)
        server.inner.offline = true
        val second = Run()
        panel(second) {
            click(cross(name))
            assertTrue("it may be there: ${all()}", has(name) && has(s(R.string.nat_later_withdrawing)))
            assertFalse("once is enough: ${all()}", canClick(cross(name)))
        }
        second.life.over = true
        server.inner.offline = false
        server.asked.clear()
        nothingSaid()
        val third = Run()
        assertTrue("nobody was there to hear it", !got || third.left().isNotEmpty())
        panel(third) {
            runBlocking { third.repo.refresh() }
            settle()
            assertEquals(if (got) lastToast(message) else null, saidLast())
            assertFalse("${all()}", has(heading))
        }
        repeat(2) { Run().later() }
        assertEquals(expected, has())
        assertEquals("nothing is sent, and nothing is undone", emptyList<String>(), server.asked)
        assertEquals(emptyList<LaterChoice>(), Run().left())
        assertEquals(emptyList<String>(), copies)
    }

    private val nothing = "people [], triggers [], files []"
    private val copyForAlex = mapOf(ShareFeature.DRAFT to ShareDraft.of(Person("u2", "Alex"), ShareMode.COPY))

    @Test fun `person, answer lost - the server has it`() = lost(alex, "/api/shares", withAlex, shared, got = true, s(R.string.nat_later_sent, "Alex"))
    @Test fun `person, answer lost - the server does not have it`() = lost(alex, "/api/shares", withAlex, nothing, got = false)
    @Test fun `copy, answer lost - the server has it, and it says that this cannot be undone`() =
        lost(copyForAlex, "/api/shares", s(R.string.nat_copy_for) + " Alex", shared, got = true, s(R.string.nat_later_sent_copy, "Alex"))
    @Test fun `trigger, answer lost - the server has it`() = lost(home, "/api/hatrigger", "Sam comes home", linked, got = true)
    @Test fun `trigger, answer lost - the server does not have it`() = lost(home, "/api/hatrigger", "Sam comes home", nothing, got = false)
    @Test fun `file, answer lost - the server has it`() = lost(file(), "/attachments", "manual.txt", attached, got = true)
    @Test fun `file, answer lost - the server does not have it`() = lost(file(), "/attachments", "manual.txt", nothing, got = false)

    @Test fun `file, answer lost - one with the same name and size that was there before is not taken for it`() {
        Run().apply { life.endsAfter = makesTask }.compose(TITLE, file())
        server.files += LaterServer.Stored("old", server.inner.id(TITLE)!!, "manual.txt", 5)
        Run { endsBefore = posts("/attachments") }
        val run = Run()
        nothingSaid()
        panel(run) { click(cross("manual.txt")) }
        assertNull("the server does not have it: nothing to say", saidLast())
        run.later()
        assertEquals("the old one is left alone", listOf("old"), server.files.map { it.id })
        assertEquals(emptyList<LaterChoice>(), run.left())
    }

    /** Somebody who was typed by address has a name of their own on the task. */
    @Test fun `person who was typed, answer lost - with somebody on the task it is not certain, and it says so`() {
        val typed = mapOf(ShareFeature.DRAFT to ShareDraft.of("alex@example.com"))
        Run().apply { life.endsAfter = makesTask }.compose(TITLE, typed)
        val id = server.inner.id(TITLE)!!
        Run { endsBefore = posts("/api/shares") }
        server.shares += LaterServer.Share(id, "u3", "shared")
        val next = Run()
        nothingSaid()
        panel(next) { click(cross(s(R.string.add_share_set) + " alex@example.com")) }
        assertEquals(lastToast(s(R.string.nat_later_sent_maybe, "alex@example.com")), saidLast())
        assertEquals(listOf("u3"), server.shares.map { it.person })
    }

    /** Ids of triggers are chosen by people ("home"): the name comes from the login that has them, never from what a screen showed before. */
    @Test fun `what is said about a trigger names it as this login knows it, also when no screen showed it`() {
        val run = Run()
        runBlocking { run.repo.triggers.refresh() }
        fun said(id: String) = runBlocking { HaTriggerFeature.tooLate(RuntimeEnvironment.getApplication(), run.repo, JsonPrimitive(id), AfterCreate.There.YES) }
        val known = runBlocking { run.repo.triggers.state.first().triggers }
        for (t in known) assertEquals(s(R.string.nat_later_sent, t.name), said(t.id))
        assertTrue(known.isNotEmpty())
        assertEquals("gone from Home Assistant", s(R.string.nat_later_sent, s(R.string.hatrigger_settings)), said("gone"))
    }

    /** The cross is tapped while the server has it and its answer is still on its way. */
    private fun during(chosen: Map<String, JsonElement>, what: String, name: String, expected: String, told: String = name) {
        val run = Run()
        server.inner.offline = true
        run.compose(TITLE, chosen)
        server.inner.offline = false
        nothingSaid()
        val gate = run.tick.slow(posts(what))
        panel(run) {
            val round = CoroutineScope(Dispatchers.IO).launch { run.repo.refresh() }
            gate.arrived()
            until("being sent") { has(s(R.string.nat_later_sending)) }
            click(cross(name))
            // Or the task shows it as its own already.
            until("the wish is seen") { has(s(R.string.nat_later_withdrawing)) || !has(heading) }
            assertNull("nothing is claimed yet", saidLast())
            repeat(3) { gate.release() }
            until("told") { saidLast() == lastToast(s(R.string.nat_later_sent, told)) }
            until("the block is gone") { !has(heading) }
            runBlocking { round.join() }
        }
        assertEquals(expected, has())
        assertEquals("sent once, nothing undone", 1, server.asked.count { what in it })
        assertEquals(emptyList<LaterChoice>(), run.left())
    }

    @Test fun `person, taken back while it is sent`() = during(alex, "/api/shares", withAlex, shared, told = "Alex")
    @Test fun `trigger, taken back while it is sent`() = during(home, "/api/hatrigger", "Sam comes home", linked)
    @Test fun `file, taken back while it is sent`() = during(file(), "/attachments", "manual.txt", attached)

    @Test fun `the second file, taken back while the first is sent, never goes`() {
        val (run, _) = waiting(file("one.txt", "two.txt"))
        nothingSaid()
        val gate = run.tick.slow(posts("/attachments"))
        panel(run) {
            val round = CoroutineScope(Dispatchers.IO).launch { run.repo.refresh() }
            gate.arrived()
            until("both are there") { canClick(cross("two.txt")) }
            click(cross("two.txt"))
            until("gone at once") { !has("two.txt") }
            repeat(3) { gate.release() }
            until("the block is gone") { !has(heading) }
            runBlocking { round.join() }
        }
        assertEquals("people [], triggers [], files [one.txt]", has())
        assertNull(saidLast())
        assertEquals(1, server.asked.size)
        assertEquals(emptyList<LaterChoice>(), run.left())
        assertEquals(emptyList<String>(), copies)
    }

    @Test fun `the app is ended at any moment of taking back`() {
        for (writes in 1..4) {
            val title = "$TITLE $writes"
            val run = Run()
            server.inner.offline = true
            run.compose(title, alex + both + file("one.txt", "two.txt"))
            panel(run, title) {
                run.life.writesLeft = writes
                click(cross("one.txt"))
                click(cross(withAlex))
            }
            run.life.over = true
            server.inner.offline = false
            repeat(3) { Run().later() }
            val sent = has(title)
            // The first tap was written down in the first write; the second is a later one.
            assertFalse("$writes: $sent", "one.txt" in sent)
            assertTrue("$writes: $sent", "two.txt" in sent && "[t1, t2]" in sent)
            if (writes >= 3) assertTrue("$writes: $sent", "people []" in sent)
            assertEquals("$writes", emptyList<LaterChoice>(), Run().left())
            assertEquals("$writes", emptyList<String>(), copies)
        }
    }

    @Test fun `a photo of the camera asks first, and is then gone`() {
        val run = Run()
        val hub = AttachHub.of(app, run.repo)
        val mark = run.repo.sessions.peek()!!
        hub.kept.expect(mark, "shot", null)
        AttachPaths.camera(AttachPaths.root(app.cacheDir), "shot").also { it.parentFile!!.mkdirs() }.writeBytes(SamplePictures.jpeg(64, 48))
        val pick = hub.kept.arrived(mark, "shot")!!.pick
        server.inner.offline = true
        run.compose(TITLE, mapOf(Pick.FIELD to Pick.json(listOf(pick))!!))
        panel(run) {
            assertEquals("once, not also as a photo that was not sent: ${all()}", 1, all().count { it == pick.name })
            click(cross(pick.name!!))
            assertTrue("${all()}", has(s(R.string.att_delete_title)))
            click(s(R.string.dialog_cancel))
            assertTrue(canClick(cross(pick.name!!)))
            click(cross(pick.name!!))
            click(s(R.string.detail_delete), last = true)
            assertFalse("${all()}", has(pick.name!!))
        }
        server.inner.offline = false
        run.later()
        assertEquals(nothing, has())
        assertEquals(emptyList<String>(), copies)
    }

    // ---------- refused ----------

    private fun notAdded(name: String, why: Int, vararg args: Any) = s(R.string.att_failed, name, s(why, *args))
    private val refusedOnly get() = s(R.string.nat_later_refused).uppercase()
    private fun away(name: String) = s(R.string.map_remove_place_label, name)
    private fun again(name: String) = s(R.string.nat_att_retry_named, name)
    private val nobody = mapOf(ShareFeature.DRAFT to ShareDraft.of("nobody@example.com"))
    private val three = mapOf(HaTriggerFeature.DRAFT to JsonArray(listOf("t1", "t2", "t3").map(::JsonPrimitive)))

    @Test fun `a person who cannot be invited is told, and stays with the task until it is taken away`() {
        for (lang in listOf("en", "nl")) {
            val title = "$TITLE $lang"
            Run().compose(title, nobody)
            server.asked.clear()
            // The app was ended and is there again.
            val run = Run()
            panel(run, title, lang) {
                val line = notAdded("nobody@example.com", R.string.err_share_user_unknown)
                assertTrue("${all()}", has(line) && has(refusedOnly) && !has(heading))
                assertFalse("the same person cannot be asked again: ${all()}", canClick(again("nobody@example.com")))
                assertTrue("room for a finger", touchSize(away("nobody@example.com")) >= 47.9f)
                run.later()
                settle()
                assertTrue("${all()}", has(line))
                assertEquals("never sent again", emptyList<String>(), server.asked)
                assertEquals("nothing is lost with a logout", emptyMap<String, Int>(), run.unsent())
                click(away("nobody@example.com"))
                assertFalse("${all()}", has(line) || has(refusedOnly))
            }
            panel(Run(), title, lang) { assertFalse("${all()}", has(refusedOnly)) }
        }
    }

    @Test fun `of three triggers only the one that is gone is a line, by its name`() {
        server.triggers += "t3" to "The mail is there"
        val run = Run()
        runBlocking { run.repo.triggers.refresh() }
        server.inner.offline = true
        run.compose(TITLE, three)
        server.inner.offline = false
        server.triggers = server.triggers.filter { it.first != "t2" }
        run.later()
        // Another screen asked for the triggers meanwhile.
        runBlocking { run.repo.triggers.refresh() }
        assertEquals("people [], triggers [t1, t3], files []", has())
        panel(Run()) {
            assertTrue("${all()}", has(notAdded("The door opens", R.string.err_hatrigger_unknown)) && has(refusedOnly))
            assertFalse("${all()}", canClick(away("Sam comes home")) || canClick(away("The mail is there")) || canClick(again("The door opens")))
        }
        assertEquals(emptyList<LaterChoice>(), Run().left())
    }

    @Test fun `the name of a trigger is known also when the app did not know it any more by the time it went`() {
        val run = Run()
        runBlocking { run.repo.triggers.refresh() }
        server.inner.offline = true
        run.compose(TITLE, home)
        server.triggers = emptyList()
        server.inner.offline = false
        val next = Run()
        runBlocking { next.repo.triggers.refresh() }
        panel(next) {
            next.later()
            settle()
            assertEquals(lastToast(s(R.string.err_hatrigger_unknown)), saidLast())
            assertTrue("${all()}", has(notAdded("Sam comes home", R.string.err_hatrigger_unknown)))
        }
    }

    @Test fun `a server that kept failing can be asked again by hand, with everything that was chosen`() {
        server.refuse = { if (posts("/hatrigger/")(it) || posts("/api/shares")(it)) HttpResponse(503, "busy") else null }
        val run = Run()
        run.compose(TITLE, alex + both)
        panel(run) {
            repeat(AfterCreates.MOST_FAILS) { run.later() }
            settle()
            assertEquals(emptyList<LaterChoice>(), run.left())
            assertTrue("${all()}", has(refusedOnly) && !has(heading))
            for (name in listOf("Alex", "Sam comes home", "The door opens")) assertTrue("$name: ${all()}", canClick(again(name)) && canClick(away(name)))
            server.asked.clear()
            repeat(3) { run.later() }
            assertEquals("not by itself", emptyList<String>(), server.asked)
            click(again("The door opens"))
            settle()
            assertTrue("it waits again: ${all()}", has(heading) && !canClick(again("Sam comes home")) && canClick(again("Alex")))
            server.refuse = { null }
            click(s(R.string.nat_att_retry), last = true)
            run.later()
            click(again("Alex"))
            run.later()
            settle()
            assertFalse("${all()}", has(heading) || has(refusedOnly))
        }
        assertEquals("people [u2], triggers [t1, t2], files []", has())
        assertEquals("each arrives once", 1, server.shares.size)
    }

    @Test fun `what is done in the task itself takes the line away`() {
        server.refuse = { if (posts("/hatrigger/")(it)) server.refusal(400, "err.hatrigger_invalid") else if (posts("/api/shares")(it)) server.refusal(400, "err.share_user_unknown") else null }
        val run = Run()
        run.compose(TITLE, alex + home)
        server.refuse = { null }
        panel(run) {
            assertTrue("${all()}", has(notAdded("Alex", R.string.err_share_user_unknown)) && has(notAdded("Sam comes home", R.string.err_hatrigger_invalid)))
            click(s(R.string.hatrigger_add))
            click("The door opens")
            click(s(R.string.hatrigger_done))
            assertFalse("${all()}", canClick(away("Sam comes home")))
            assertTrue("the person stays: ${all()}", canClick(away("Alex")))
            click(s(R.string.add_share))
            click("Alex")
            click(s(R.string.share_send))
            settle()
            assertFalse("${all()}", canClick(away("Alex")) || has(refusedOnly))
        }
        assertEquals("people [u2], triggers [t2], files []", has())
        // Also when they leave the task later.
        server.shares.clear()
        val next = Run()
        runBlocking { next.repo.refresh() }
        panel(next) { assertFalse("${all()}", has(refusedOnly)) }
    }

    @Test fun `what is refused stands with what still waits, and is out of sight with a task in the trash`() {
        server.refuse = { if (posts("/hatrigger/")(it)) HttpResponse(503, "busy") else null }
        val run = Run()
        run.compose(TITLE, nobody + home)
        val id = run.named(TITLE)!!.id
        val line = notAdded("nobody@example.com", R.string.err_share_user_unknown)
        panel(run) {
            assertTrue("${all()}", has(heading) && !has(refusedOnly) && has(line) && canClick(cross("Sam comes home")))
            runBlocking { run.repo.deleteTask(id) }
            settle()
            assertFalse("${all()}", has(line))
            runBlocking { run.repo.restoreTask(id) }
        }
        panel(run) { assertTrue("${all()}", has(line)) }
    }

    @Test fun `ended at any moment while it is refused - there is one line for each, and nothing waits`() {
        var ended = 0
        for (writes in 1..25) {
            server.triggers = listOf("t1" to "Sam comes home", "t2" to "The door opens")
            val title = "$TITLE $writes"
            val run = Run()
            runBlocking { run.repo.triggers.refresh() }
            server.inner.offline = true
            run.compose(title, nobody + both)
            server.inner.offline = false
            server.triggers = listOf("t1" to "Sam comes home")
            run.life.writesLeft = writes
            panel(run, title) { run.later() }
            if (run.life.over) ended++
            repeat(2) { Run().let { next -> panel(next, title) { next.later() } } }
            val last = Run()
            panel(last, title) {
                val lines = listOf(notAdded("nobody@example.com", R.string.err_share_user_unknown), notAdded("The door opens", R.string.err_hatrigger_unknown))
                assertEquals("$writes: ${all()}", listOf(1, 1), lines.map { line -> all().count { it == line } })
                assertFalse("$writes: ${all()}", has(heading))
            }
            assertEquals("$writes", emptyList<LaterChoice>(), last.left())
            assertEquals("$writes", "people [], triggers [t1], files []", has(title))
        }
        assertTrue("$ended", ended in 4..24)
    }

    /** 2.0.0-m6i after a return to it: it does not know the lines, and what it does read must hold nothing to send. */
    @Test fun `an older version of the app finds nothing of it to send`() {
        val run = Run()
        run.compose(TITLE, nobody)
        assertNull(runBlocking { store.read { it.meta(Meta.LATER) } })
        val id = run.named(TITLE)!!.id
        // And what m6i wrote is still read: without the names.
        runBlocking { store.write(run.repo.sessions.peek()!!) { it.setMeta(Meta.LATER, """[{"task":"$id","field":"@hatrigger","value":["t1"],"ready":true,"tried":1,"tries":1,"begun":["t1"]}]""") } }
        Run().later()
        assertEquals(linked, has())
    }

    @Test fun `it goes with a logout, and waits for the same person when the server ended the login`() {
        val run = Run()
        run.compose(TITLE, nobody)
        val line = notAdded("nobody@example.com", R.string.err_share_user_unknown)
        assertTrue("stays with what the person typed", Meta.LATER_REFUSED in Meta.STAYS)
        panel(run) { assertTrue("${all()}", has(line)) }
        runBlocking { assertTrue("nothing to ask about", run.repo.logout(agreed = 0)) }
        assertNull(runBlocking { store.read { it.meta(Meta.LATER_REFUSED) } })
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
