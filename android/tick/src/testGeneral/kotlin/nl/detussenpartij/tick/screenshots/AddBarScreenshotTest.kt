package nl.detussenpartij.tick.screenshots

import android.app.Application
import android.content.DialogInterface
import androidx.compose.runtime.CompositionLocalProvider
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.VoiceStage
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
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
 * The bar "New task…" with its microphone, the card for a new task, and the dialogs of speaking tasks. Only in the
 * general build: the Google Play app has no microphone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class AddBarScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private lateinit var voice: VoiceStage

    @Before fun setUp() {
        voice = VoiceStage()
    }

    @After fun tearDown() = voice.end()

    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private fun s(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun shot(name: String, lang: String, night: Boolean, vararg stack: Screen, width: Int = 411, fontScale: Float = 1f, empty: Boolean = false, act: AppStage.() -> Unit = {}) {
        val tick = voice.tick(lang, empty)
        appStage(tick, lang, night, fontScale, width, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, BackStack(stack.toList())) } }) {
            act()
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}${if (fontScale > 1f) "-font150" else ""}.png"))
        }
    }

    @Test fun `the bar above the tasks`() {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) shot("bar-all", lang, night, tasks())
        shot("bar-all", "nl", false, tasks(), fontScale = 1.5f)
        shot("bar-today", "nl", false, Screen.Destination(Dest.TODAY))
        shot("bar-list", "nl", false, tasks(TaskView.OneList("Werk")))
        shot("bar-empty", "nl", false, tasks(), empty = true)
        shot("bar-tablet", "nl", false, tasks(), width = 1000)
    }

    @Test fun `in a search and in driving mode`() {
        shot("bar-search", "nl", false, tasks(), Screen.Destination(Dest.SEARCH, TaskView.All.arg))
        val tick = voice.tick("nl")
        voice.server.drive = true
        voice.hear(tick)
        appStage(tick, "nl", content = { Shell(tick.features, BackStack(listOf(tasks(), Screen.Destination(DriveFeature.DEST)))) }) {
            capture(File(dir, "bar-drive-nl-light.png"))
        }
    }

    @Test fun `the card for a new task`() {
        val card = Screen.Destination(Dest.ADD, TaskView.All.arg)
        for (night in listOf(false, true)) {
            shot("bar-card", "nl", night, tasks(), card) { type(s(R.string.ui_new_task), "Fiets nakijken") }
            shot("bar-card-empty", "nl", night, tasks(), card)
        }
        shot("bar-card", "nl", false, tasks(), card, fontScale = 1.5f) { type(s(R.string.ui_new_task), "Fiets nakijken") }
        shot("bar-card-tablet", "nl", false, tasks(), card, width = 1000) { type(s(R.string.ui_new_task), "Fiets nakijken") }
    }

    /** Over the background photo of the account: `bg-…`, with the others of [BackgroundScreenshotTest]. */
    @Test fun `the card for a new task over a photo`() {
        for (retro in listOf(false, true)) for (night in listOf(false, true)) {
            val tick = voice.tick("nl", photo = true)
            if (retro) tick.look.change { it.copy(palette = "retro") }
            val stack = BackStack(listOf(tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg)))
            appStage(tick, "nl", night, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }) {
                type(s(R.string.ui_new_task), "Fiets nakijken")
                capture(File(dir, "bg-card${if (retro) "-retro" else ""}-nl-${if (night) "dark" else "light"}.png"))
            }
        }
    }

    @Test fun `recording over a photo`() {
        val tick = voice.tick("nl", photo = true)
        appStage(tick, "nl", content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, BackStack(listOf(tasks()))) } }) {
            click(s(R.string.voice_button))
            voice.capture(this, File(dir, "bg-recording-nl-light.png"))
        }
    }

    // One look a test: a recording that waits belongs to the whole phone.
    @Test fun `speaking tasks, light`() = speaking(night = false)
    @Test fun `speaking tasks, dark`() = speaking(night = true)

    @Test fun `speaking tasks, in English`() = speaking(night = false, lang = "en")
    @Test fun `speaking tasks, large text`() = speaking(night = false, fontScale = 1.5f)

    private fun speaking(night: Boolean, lang: String = "nl", fontScale: Float = 1f) {
        val look = "$lang-${if (night) "dark" else "light"}${if (fontScale > 1f) "-font150" else ""}"
        val tick = voice.tick(lang, false)
        val stack = BackStack(listOf(tasks()))
        appStage(tick, lang, night, fontScale, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }) {
            click(s(R.string.voice_button))
            voice.capture(this, File(dir, "voice-recording-$look.png"))
            // The server cannot make anything of it: what was said is kept, and can be sent again.
            voice.server.status = 500
            voice.stop(this)
            voice.capture(this, File(dir, "voice-failed-$look.png"))
            voice.server.status = 200
            voice.dialog()!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            until("the tasks") { voice.title() == s(R.string.voice_preview) }
            voice.capture(this, File(dir, "voice-preview-$look.png"))
        }
    }
}
