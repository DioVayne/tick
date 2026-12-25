package nl.detussenpartij.tick.screenshots

import android.content.Context
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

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

    private fun shot(
        name: String,
        lang: String,
        night: Boolean,
        vararg screens: Screen,
        fontScale: Float = 1f,
        offline: Boolean = false,
        act: AppStage.(Rig, FakePickers, save: () -> Unit) -> Unit = { _, _, _ -> },
    ) {
        dir.mkdirs()
        val rig = Rig(lang, offline)
        val pickers = FakePickers(context)
        val stack = BackStack(screens.toList())
        val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
        val file = File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png")
        appStage(rig.tick, lang, night, fontScale, content = {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(rig.tick.features, stack) }
        }) {
            var saved = false
            act(rig, pickers) {
                capture(file)
                saved = true
            }
            if (!saved) capture(file)
        }
    }

    // ---------- the block in the detail panel ----------

    @Test fun `a task without attachments`() {
        shot("attach-empty", "nl", night = false, tasks(), task("passport"))
        shot("attach-empty", "en", night = true, tasks(), task("passport"))
    }

    @Test fun `a task with photos and files`() {
        for ((lang, night) in listOf("en" to false, "nl" to true, "nl" to false, "en" to true)) shot("attach-files", lang, night, tasks(), task("parcel"))
        shot("attach-files", "nl", night = false, tasks(), task("parcel"), fontScale = 1.5f)
    }

    @Test fun `uploads on their way`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shot("attach-uploading", lang, night, tasks(), task("passport")) { rig, pickers, save ->
                pickers.next = listOf(
                    Picked.file(context, if (lang == "nl") "pasfoto.jpg" else "passport photo.jpg", SamplePictures.jpeg(600, 800, 1)),
                    Picked.file(context, if (lang == "nl") "aanvraagformulier.pdf" else "application form.pdf", ByteArray(40_000)),
                )
                // The picture is taken while the second file is on its way: the first is there, the second has its bar.
                var n = 0
                rig.server.onUpload = { if (++n == 2) save() }
                click(s(R.string.att_add))
                click(s(R.string.nat_att_files))
            }
        }
    }

    @Test fun `without a connection`() {
        // What the phone never fetched cannot be drawn: a grey square. The button is faint.
        shot("attach-offline", "en", night = false, tasks(), task("parcel"), offline = true)
        shot("attach-offline", "nl", night = true, tasks(), task("parcel"), offline = true)
        shot("attach-viewer-error", "nl", night = false, tasks(), task("parcel"), offline = true) { _, _, _ -> click(s(R.string.nat_att_open_named, "pakket.jpg")) }
        shot("attach-viewer-error", "en", night = true, tasks(), task("parcel"), offline = true) { _, _, _ -> click(s(R.string.nat_att_open_named, "parcel.jpg")) }
    }

    @Test fun `a completed task`() {
        shot("attach-done", "en", night = false, tasks(TaskView.Done), task("dentist"))
        shot("attach-done", "nl", night = true, tasks(TaskView.Done), task("dentist"))
    }

    // ---------- over the panel ----------

    @Test fun `a photo large`() {
        shot("attach-viewer", "en", night = false, tasks(), task("parcel")) { _, _, _ -> click(s(R.string.nat_att_open_named, "front door.jpg")) }
        shot("attach-viewer", "nl", night = true, tasks(), task("parcel")) { _, _, _ -> click(s(R.string.nat_att_open_named, "pakket.jpg")) }
        shot("attach-viewer", "en", night = false, tasks(), task("parcel"), fontScale = 1.5f) { _, _, _ -> click(s(R.string.nat_att_open_named, "garden.jpg")) }
    }

    @Test fun `where from, and the question before deleting`() {
        shot("attach-chooser", "nl", night = false, tasks(), task("parcel")) { _, _, _ -> click(s(R.string.att_add)) }
        shot("attach-chooser", "en", night = true, tasks(), task("parcel")) { _, _, _ -> click(s(R.string.att_add)) }
        shot("attach-delete", "en", night = false, tasks(), task("parcel")) { _, _, _ -> click(s(R.string.att_delete_named, "delivery note.pdf")) }
        shot("attach-delete", "nl", night = true, tasks(), task("parcel")) { _, _, _ -> click(s(R.string.att_delete_named, "voordeur.jpg")) }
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
            shot("attach-composer", lang, night, tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg)) { _, pickers, _ ->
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
