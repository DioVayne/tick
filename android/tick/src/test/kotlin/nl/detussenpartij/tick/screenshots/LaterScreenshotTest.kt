package nl.detussenpartij.tick.screenshots

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.taskedit.ComposerDraft
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.LaterChoice
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.AttachmentsFeature
import nl.detussenpartij.tick.feature.attachments.Pick
import nl.detussenpartij.tick.feature.hatrigger.HaTriggerFeature
import nl.detussenpartij.tick.feature.later.LaterServer
import nl.detussenpartij.tick.feature.share.ShareDraft
import nl.detussenpartij.tick.feature.share.ShareFeature
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.nothingSaid
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What was chosen for a new task and waits for the server, in the task: without a connection, with a server that fails,
 * and while something is being taken back; and what the app says right after Save.
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LaterScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    private enum class Moment { SAID, WAITS, FAILS, BACK }

    private fun shot(moment: Moment, lang: String, night: Boolean, fontScale: Float = 1f, width: Int = 411, height: Int = 891) {
        dir.mkdirs()
        val app = RuntimeEnvironment.getApplication()
        lateinit var server: LaterServer
        val tick = SampleTick(lang, wrap = { inner -> LaterServer(inner).also { server = it } })
        runBlocking {
            tick.repo.sharing.refresh()
            tick.repo.triggers.refresh()
            tick.features.setServerConfig(tick.repo.serverConfig.first())
        }
        val photo = Pick(Picked.file(app, "garden.jpg", SamplePictures.jpeg(1200, 900, 1)).toString(), "garden.jpg")
        val file = Pick(Picked.file(app, "manual.txt", ByteArray(9)).toString(), "manual.txt")
        ComposerDrafts.keep(tick.repo.sessions.peek(), ComposerDraft(title = if (lang == "nl") "De schutting verven" else "Paint the fence", fields = mapOf(
            ShareFeature.DRAFT to ShareDraft.of(Person("u2", "Alex")),
            HaTriggerFeature.DRAFT to JsonArray(listOf(JsonPrimitive("t1"))),
            Pick.FIELD to Pick.json(listOf(photo, file))!!,
        )))
        if (moment == Moment.FAILS || moment == Moment.BACK) server.refuse = { if (it.method != "GET" && "/api/tasks" != java.net.URI(it.url).path) HttpResponse(503, "busy") else null }
        else tick.server.offline = true
        val stack = BackStack(listOf(FeatureList.START))
        appStage(tick, lang, night, fontScale, width = width, height = height, drafts = true, content = {
            Shell(tick.features, stack)
            TellNote(R.string.nat_ok, null)
        }) {
            click(s(R.string.ui_add))
            if (moment != Moment.SAID) {
                if (moment == Moment.BACK) {
                    tick.server.offline = true
                    runBlocking { tick.repo.refresh() }
                }
                val id = runBlocking { tick.repo.openTasks.first() }.first { it.id.startsWith("0000") }.id
                stack.show(listOf(FeatureList.START, Screen.Destination(Dest.TASK, id)))
                settle()
                if (has(s(R.string.nat_ok))) click(s(R.string.nat_ok))
                if (moment == Moment.BACK) click(s(R.string.nat_later_withdraw, s(R.string.add_share_set) + " Alex"))
            }
            val more = (if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}") + (if (width == 411) "" else "-wide")
            capture(File(dir, "later-${moment.name.lowercase()}-$lang-${if (night) "dark" else "light"}$more.png"))
        }
    }

    private fun looks(moment: Moment) {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) shot(moment, lang, night)
        shot(moment, "nl", night = false, fontScale = 2f)
        shot(moment, "nl", night = false, width = 1280, height = 800)
    }

    /**
     * What could not be done: a person who has no account, and a trigger that a failing server did not take in 20 tries,
     * which can be sent again. [waits]: with a file that still has to go.
     */
    private fun refused(lang: String, night: Boolean, fontScale: Float = 1f, waits: Boolean = false) {
        dir.mkdirs()
        lateinit var server: LaterServer
        val tick = SampleTick(lang, wrap = { inner -> LaterServer(inner).also { server = it } })
        val file = Pick(Picked.file(RuntimeEnvironment.getApplication(), "manual.txt", ByteArray(9)).toString(), "manual.txt")
        val id = runBlocking {
            tick.repo.sharing.refresh()
            tick.repo.triggers.refresh()
            tick.features.setServerConfig(tick.repo.serverConfig.first())
            server.refuse = { if (it.method != "GET" && ("/hatrigger/" in it.url || "/attachments" in it.url)) HttpResponse(503, "busy") else null }
            tick.repo.addTask(if (lang == "nl") "De schutting verven" else "Paint the fence", later = mapOf(
                ShareFeature.DRAFT to ShareDraft.of("sanne@example.com"),
                HaTriggerFeature.DRAFT to JsonArray(listOf(JsonPrimitive("t1"))),
            ))!!
        }
        val stack = BackStack(listOf(FeatureList.START, Screen.Destination(Dest.TASK, id)))
        appStage(tick, lang, night, fontScale, width = 360, height = if (fontScale > 1f) 1200 else 891, content = {
            Shell(tick.features, stack)
            TellNote(R.string.nat_ok, null)
        }) {
            repeat(AfterCreates.MOST_FAILS) {
                tick.now += LaterChoice.MOST_MS
                runBlocking { tick.repo.refresh() }
            }
            if (waits) runBlocking { AfterCreates.add(RuntimeEnvironment.getApplication(), tick.repo, id, AttachmentsFeature, listOf(file.toJson())) {} }
            nothingSaid()
            settle()
            val more = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            capture(File(dir, "later-refused${if (waits) "-waits" else ""}-$lang-${if (night) "dark" else "light"}$more.png"))
        }
    }

    @Test fun `what could not be done stays with the task`() {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) for (scale in listOf(1f, 1.5f)) refused(lang, night, scale)
        refused("nl", night = false, waits = true)
        refused("en", night = true, waits = true)
    }

    @Test fun `what the app says after Save without a connection`() = looks(Moment.SAID)
    @Test fun `everything waits for a connection`() = looks(Moment.WAITS)
    @Test fun `the server fails`() = looks(Moment.FAILS)
    @Test fun `somebody is taken back, and may have been asked already`() = looks(Moment.BACK)
}
