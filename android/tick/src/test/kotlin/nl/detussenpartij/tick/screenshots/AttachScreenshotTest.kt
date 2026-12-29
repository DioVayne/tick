package nl.detussenpartij.tick.screenshots

import android.content.Context
import android.view.View
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.AttachmentsFeature
import nl.detussenpartij.tick.feature.attachments.KeptPhotos
import nl.detussenpartij.tick.feature.attachments.Pick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.nothingSaid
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
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Attachments in the app, in their states: the block of the detail panel (none, photos and a file, uploads on their
 * way, without a connection, a completed task), the large view, the sheet that asks where from, the question before
 * deleting, the line in the composer and the mark on a task row; light and dark, English and Dutch, and with large
 * text. Reached as a user would: by tapping what the screen says. The photos are drawn here ([SamplePictures]).
 *
 *     ./gradlew :tick:testDebugUnitTest -Pscreenshots --tests '*AttachScreenshot*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AttachScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = context.getString(id, *args)

    /** A Tick that keeps files; "Pick up the parcel" has three photos and two files, the completed dentist task one file. */
    private class Rig(lang: String, offline: Boolean = false) {
        private val nl = lang == "nl"
        private fun t(en: String, dutch: String) = if (nl) dutch else en
        lateinit var server: AttachServer
        val tick = SampleTick(lang, wrap = { inner ->
            AttachServer(inner).also {
                it.put("parcel", t("parcel.jpg", "pakket.jpg"), "image/jpeg", SamplePictures.jpeg(1600, 1200, 0), 1600, 1200)
                it.put("parcel", t("front door.jpg", "voordeur.jpg"), "image/jpeg", SamplePictures.jpeg(1200, 1600, 1), 1200, 1600)
                it.put("parcel", t("garden.jpg", "tuin.jpg"), "image/jpeg", SamplePictures.jpeg(1600, 900, 2), 1600, 900)
                it.put("parcel", t("delivery note.pdf", "afleverbon.pdf"), "application/pdf", ByteArray(184_320))
                it.put("parcel", t("Opening hours of the post office and how to get there by bike.txt", "Openingstijden van het postkantoor en de route op de fiets.txt"), "text/plain", ByteArray(2_300))
                it.put("dentist", t("referral.pdf", "verwijsbrief.pdf"), "application/pdf", ByteArray(1_572_864))
                server = it
            }
        })

        init {
            runBlocking {
                if (offline) {
                    tick.server.offline = true
                    tick.repo.refresh()
                }
                tick.features.setServerConfig(tick.repo.serverConfig.first())
            }
        }
    }

    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    /** The view the screen of this picture is drawn in. */
    private var screen: View? = null

    /**
     * Scrolls what can scroll to its end, as a finger would: the attachments are the last block of a task, under the
     * fold of this screen. The scroll moves over a few frames; [AppStage.settle] sends them.
     */
    private fun AppStage.toEnd() {
        val root = screen as? RootForTest ?: error("the screen is not drawn yet")
        root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
            .mapNotNull { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }
            .forEach { it(0f, 20_000f) }
        repeat(6) { settle() }
    }

    /** The app with the screens of [screens] on top of each other; [act] gets the file its picture goes to. */
    private fun stage(
        name: String,
        lang: String,
        night: Boolean,
        screens: List<Screen>,
        fontScale: Float = 1f,
        offline: Boolean = false,
        width: Int = 411,
        act: AppStage.(Rig, FakePickers, File) -> Unit,
    ) {
        dir.mkdirs()
        // What waited in the picture before this one.
        File(context.filesDir, KeptPhotos.FOLDER).deleteRecursively()
        val rig = Rig(lang, offline)
        val pickers = FakePickers(context)
        val stack = BackStack(screens)
        val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
        val file = File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png")
        try {
            appStage(rig.tick, lang, night, fontScale, width, content = {
                screen = LocalView.current
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(rig.tick.features, stack) }
            }) { act(rig, pickers, file) }
        } finally {
            screen = null
        }
    }

    /**
     * One picture: the screens of [screens], then what [act] does, then the picture.
     *
     * @param end scroll the top screen to its end first, so the attachments are in the picture.
     */
    private fun shot(
        name: String,
        lang: String,
        night: Boolean,
        vararg screens: Screen,
        fontScale: Float = 1f,
        offline: Boolean = false,
        end: Boolean = false,
        act: AppStage.(Rig, FakePickers) -> Unit = { _, _ -> },
    ) = stage(name, lang, night, screens.toList(), fontScale, offline) { rig, pickers, file ->
        if (end) toEnd()
        act(rig, pickers)
        capture(file)
    }

    // ---------- the block in the detail panel ----------

    @Test fun `a task without attachments`() {
        shot("attach-empty", "nl", night = false, tasks(), task("passport"), end = true)
        shot("attach-empty", "en", night = true, tasks(), task("passport"), end = true)
    }

    @Test fun `a task with photos and files`() {
        for ((lang, night) in listOf("en" to false, "nl" to true, "nl" to false, "en" to true)) shot("attach-files", lang, night, tasks(), task("parcel"), end = true)
        shot("attach-files", "nl", night = false, tasks(), task("parcel"), fontScale = 1.5f, end = true)
        // And as the task opens: the block starts under the subtasks.
        shot("attach-files-top", "en", night = false, tasks(), task("parcel"))
    }

    @Test fun `uploads on their way`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            val nl = lang == "nl"
            stage("attach-uploading", lang, night, listOf(tasks(), task("passport"))) { rig, _, file ->
                val picks = listOf(
                    Picked.file(context, if (nl) "pasfoto.jpg" else "passport photo.jpg", SamplePictures.jpeg(600, 800, 1)),
                    Picked.file(context, if (nl) "aanvraagformulier.pdf" else "application form.pdf", ByteArray(40_000)),
                    Picked.file(context, if (nl) "oud paspoort.jpg" else "old passport.jpg", SamplePictures.jpeg(800, 600, 2)),
                ).map { Pick(it.toString()) }
                // The real uploads, sent from their own thread; the server holds its answer to the second file until
                // the picture is taken. So the first is on the task, the second has part of its bar, the third waits.
                val arrived = CountDownLatch(1)
                val answer = CountDownLatch(1)
                var n = 0
                rig.server.onUpload = {
                    if (++n == 2) {
                        arrived.countDown()
                        answer.await(60, TimeUnit.SECONDS)
                    }
                }
                val uploads = AttachHub.of(context, rig.tick.repo).uploads
                val sending = thread(name = "attach-screenshot-uploads") { runBlocking { AttachmentsFeature.add(context, rig.tick.repo, "passport", picks) } }
                try {
                    assertTrue("the second upload reached the server", arrived.await(30, TimeUnit.SECONDS))
                    settle()
                    toEnd()
                    capture(file)
                    // Still on its way when the picture was taken: one file on the server, two in the line.
                    assertEquals(1, rig.server.of("passport").size)
                    assertEquals(2, uploads.state.value["passport"].orEmpty().size)
                } finally {
                    answer.countDown()
                    sending.join(30_000)
                }
                assertEquals("and all three arrive after it", 3, rig.server.of("passport").size)
            }
        }
    }

    /** Photos that were taken while the connection went: they wait with the task (KeptPhotos). */
    @Test fun `photos that were not sent`() {
        for ((lang, night, scale) in listOf(Triple("en", false, 1f), Triple("nl", true, 1f), Triple("nl", false, 1.5f))) {
            stage("attach-kept", lang, night, listOf(tasks(), task("passport")), fontScale = scale) { rig, _, file ->
                val kept = AttachHub.of(context, rig.tick.repo).kept
                val mark = rig.tick.repo.sessions.peek()!!
                for (i in 1..2) {
                    kept.expect(mark, "shot-$i", "passport")
                    AttachPaths.camera(AttachPaths.root(context.cacheDir), "shot-$i").also { it.parentFile!!.mkdirs() }.writeBytes(SamplePictures.jpeg(1600, 1200, i))
                    kept.arrived(mark, "shot-$i", NOW + i * 60_000L)
                }
                runBlocking { kept.look(mark) }
                settle()
                toEnd()
                capture(file)
            }
        }
    }

    /** What was refused stands there as a warning, clearly something else than what still waits (the last one). On a narrow phone. */
    @Test fun `files that were refused`() {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) for (scale in listOf(1f, 1.5f)) {
            val nl = lang == "nl"
            stage("attach-refused", lang, night, listOf(tasks(), task("passport")), fontScale = scale, width = 360) { rig, _, file ->
                fun add(name: String, bytes: ByteArray) = runBlocking { AttachmentsFeature.add(context, rig.tick.repo, "passport", listOf(Pick(Picked.file(context, name, bytes).toString()))) }
                rig.server.refuse = HttpResponse(413, """{"error":"Full","key":"err.storage_full","vars":{"max":100}}""")
                add(if (nl) "pasfoto.jpg" else "passport photo.jpg", SamplePictures.jpeg(600, 800, 1))
                rig.server.refuse = null
                add(if (nl) "filmpje van de balie.mp4" else "video of the counter.mp4", ByteArray(10 * 1024 * 1024 + 1))
                rig.tick.server.offline = true
                add(if (nl) "aanvraagformulier.pdf" else "application form.pdf", ByteArray(40_000))
                nothingSaid()
                settle()
                toEnd()
                capture(file)
            }
        }
    }

    @Test fun `without a connection`() {
        // What the phone never fetched cannot be drawn: a grey square. A file can still be added.
        shot("attach-offline", "en", night = false, tasks(), task("parcel"), offline = true, end = true)
        shot("attach-offline", "nl", night = true, tasks(), task("parcel"), offline = true, end = true)
        // One that is added now waits above "Add photo or file".
        for ((lang, night, scale) in listOf(Triple("en", true, 1f), Triple("nl", false, 1f), Triple("nl", false, 2f))) {
            shot("attach-waits", lang, night, tasks(), task("passport"), fontScale = scale, offline = true) { rig, _ ->
                val nl = lang == "nl"
                val picks = listOf(
                    Picked.file(context, if (nl) "pasfoto.jpg" else "passport photo.jpg", SamplePictures.jpeg(600, 800, 1)),
                    Picked.file(context, if (nl) "aanvraagformulier.pdf" else "application form.pdf", ByteArray(40_000)),
                )
                runBlocking { AttachmentsFeature.add(context, rig.tick.repo, "passport", picks.map { Pick(it.toString()) }) }
                nothingSaid()
                toEnd()
            }
        }
        shot("attach-viewer-error", "nl", night = false, tasks(), task("parcel"), offline = true) { _, _ -> click(s(R.string.nat_att_open_named, "pakket.jpg")) }
        shot("attach-viewer-error", "en", night = true, tasks(), task("parcel"), offline = true) { _, _ -> click(s(R.string.nat_att_open_named, "parcel.jpg")) }
    }

    @Test fun `a completed task`() {
        shot("attach-done", "en", night = false, tasks(TaskView.Done), task("dentist"))
        shot("attach-done", "nl", night = true, tasks(TaskView.Done), task("dentist"))
    }

    // ---------- over the panel ----------

    @Test fun `a photo large`() {
        shot("attach-viewer", "en", night = false, tasks(), task("parcel")) { _, _ -> click(s(R.string.nat_att_open_named, "front door.jpg")) }
        shot("attach-viewer", "nl", night = true, tasks(), task("parcel")) { _, _ -> click(s(R.string.nat_att_open_named, "pakket.jpg")) }
        shot("attach-viewer", "en", night = false, tasks(), task("parcel"), fontScale = 1.5f) { _, _ -> click(s(R.string.nat_att_open_named, "garden.jpg")) }
    }

    @Test fun `where from, and the question before deleting`() {
        shot("attach-chooser", "nl", night = false, tasks(), task("parcel")) { _, _ -> click(s(R.string.att_add)) }
        shot("attach-chooser", "en", night = true, tasks(), task("parcel")) { _, _ -> click(s(R.string.att_add)) }
        shot("attach-delete", "en", night = false, tasks(), task("parcel")) { _, _ -> click(s(R.string.att_delete_named, "delivery note.pdf")) }
        shot("attach-delete", "nl", night = true, tasks(), task("parcel")) { _, _ -> click(s(R.string.att_delete_named, "voordeur.jpg")) }
    }

    // ---------- the list and the composer ----------

    @Test fun `a task row with the number of attachments`() {
        shot("attach-row", "en", night = false, tasks())
        shot("attach-row", "nl", night = true, tasks())
        shot("attach-row", "nl", night = false, tasks(), fontScale = 1.5f)
    }

    @Test fun `a new task with files picked`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            val nl = lang == "nl"
            shot("attach-composer", lang, night, tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg)) { _, pickers ->
                type(s(R.string.ui_new_task), if (nl) "Bon van de wasmachine bewaren" else "Keep the receipt of the washing machine")
                click(s(R.string.add_more))
                pickers.next = listOf(
                    Picked.file(context, if (nl) "bon.jpg" else "receipt.jpg", SamplePictures.jpeg(600, 800, 2)),
                    Picked.file(context, if (nl) "garantie.pdf" else "warranty.pdf", ByteArray(9_000)),
                )
                click(s(R.string.add_attach))
                click(s(R.string.nat_att_photos))
            }
        }
    }
}
