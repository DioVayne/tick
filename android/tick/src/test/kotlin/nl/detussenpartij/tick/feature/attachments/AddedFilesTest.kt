package nl.detussenpartij.tick.feature.attachments

import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.taskedit.LaterChoice
import nl.detussenpartij.tick.feature.later.Life
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.FakePickers
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SampleData
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.nothingSaid
import nl.detussenpartij.tick.ui.saidLast
import org.junit.After
import org.junit.Assert.assertEquals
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
    private val store = MemoryStore()
    private val sample = SampleServer(SampleData.tasks("en"))
    private val server = AttachServer(sample)

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
        nothingSaid()
        File(app.filesDir, KeptPhotos.FOLDER).deleteRecursively()
        TickCore.setup = TickCore.Setup(afterCreates = { FeatureList.afterCreates })
    }

    @After fun tearDown() {
        TickCore.setup = before
        AttachWork.io = Dispatchers.IO
    }

    private var runs = 0
    private var clock = NOW

    /** One run of the app on this phone. */
    private inner class Run(dead: Boolean = false) {
        val life = Life(server).apply { over = dead }
        val tick = SampleTick("en", wrap = { life }, store = life.store(store), firstId = 1000 * runs++, at = clock)
        val repo get() = tick.repo
        val pickers = FakePickers(app)

        /** The panel of [TASK], with [act] in it. */
        fun panel(act: AppStage.() -> Unit) {
            runBlocking { tick.features.setServerConfig(repo.serverConfig.first()) }
            val stack = BackStack(listOf(FeatureList.START, Screen.Destination(Dest.TASK, TASK)))
            appStage(tick, content = { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(tick.features, stack) } }, act = act)
        }

        /** Every wait for a next try is over. */
        fun later() = also {
            clock += LaterChoice.MOST_MS
            tick.now = clock
            runBlocking { repo.refresh() }
        }

        fun left() = runBlocking { repo.later.all() }
    }

    private fun AppStage.pick(run: Run, vararg names: String) {
        run.pickers.next = names.map { Picked.file(app, it, it.toByteArray()) }
        click(s(R.string.att_add))
        click(s(R.string.nat_att_files))
    }

    private fun offline(yes: Boolean) { sample.offline = yes }
    private val uploads: (HttpRequest) -> Boolean = { it.method == "POST" && "/attachments" in it.url }
    private val onServer get() = server.of(TASK).map { it.text("name")!! }
    private val copies get() = File(app.filesDir, KeptPhotos.FOLDER).walkTopDown().filter { it.isFile }.map { it.name }.toList()

    /** The next runs of the app bring the server to [expected], and not further; the phone keeps nothing. */
    private fun arrives(vararg expected: String) {
        repeat(3) { Run().later() }
        assertEquals(expected.toList(), onServer)
        assertEquals(emptyList<LaterChoice>(), Run().left())
        assertEquals("nothing left behind", emptyList<String>(), copies)
        assertEquals("nothing still lent", 0, app.contentResolver.persistedUriPermissions.size)
    }

    // ---------- the app is ended ----------

    @Test fun `ended while the first of two files goes - both arrive`() {
        Run().apply { life.endsBefore = uploads }.run { panel { pick(this@run, "one.txt", "two.txt") } }
        arrives("one.txt", "two.txt")
    }

    // ---------- the answer is lost ----------

    @Test fun `the server has the file and its answer is lost - nothing untrue is said, and it is there once`() {
        val run = Run()
        server.onUpload = { request ->
            server.onUpload = {}
            server.put(TASK, "one.txt", "text/plain", request.file!!.readBytes())
            throw IOException("the answer is lost")
        }
        run.panel {
            pick(run, "one.txt")
            assertNull(saidLast())
            assertTrue("${all()}", has(s(R.string.nat_att_open_named, "one.txt") + ", 7 B"))
        }
        arrives("one.txt")
    }

    private companion object {
        const val TASK = "passport"
    }
}
