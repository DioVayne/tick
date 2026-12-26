package nl.detussenpartij.tick

import android.Manifest
import android.app.AlertDialog
import android.app.Application
import android.content.DialogInterface
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.voice.VoiceFeature
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.lastToast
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * Speaking tasks in the app itself: the microphone in the bar "New task…" and in the card for a new task, on the real
 * screens. The phone's recorder and the server's AI are stand-ins (the test writes the sound and the answer); the
 * dialogs, what is kept and what is sent are the app's own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class VoiceInAppTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private lateinit var voice: VoiceStage
    private lateinit var tick: SampleTick
    private val server get() = voice.server

    @Before fun setUp() {
        voice = VoiceStage()
        tick = voice.tick()
    }

    @After fun tearDown() = voice.end()

    private fun app(view: TaskView = TaskView.All, vararg over: Screen, act: AppStage.() -> Unit) = appStage(
        tick,
        content = { Shell(tick.features, BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, view.arg)) + over)) },
        act = act,
    )

    private val mic get() = app.getString(R.string.voice_button)
    private fun toast(): String? = ShadowToast.getTextOfLatestToast()
    private fun dialog(): AlertDialog? = voice.dialog()
    private fun title(): String? = voice.title()
    private fun AppStage.tap(button: Int) {
        dialog()!!.getButton(button).performClick()
        settle()
    }

    private fun <T : View> views(type: Class<T>): List<T> {
        fun walk(v: View): List<T> =
            (if (type.isInstance(v)) listOf(type.cast(v)!!) else emptyList()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { walk(g.getChildAt(it)) } } ?: emptyList())
        return walk(dialog()!!.window!!.decorView)
    }

    private fun says(): List<String> = views(TextView::class.java).map { it.text.toString() }
    private fun recordings(): List<File> = voice.recordings()
    private fun titles(): List<String> = runBlocking { tick.repo.openTasks.first().map { it.title } }
    private fun listFor(title: String): String = runBlocking { tick.repo.openTasks.first().first { it.title == title }.list }

    /** Taps the microphone and speaks. */
    private fun AppStage.speak(sound: String = "sound") {
        click(mic)
        assertEquals("Listening…", title())
        recordings().single().writeText(sound)
    }

    private fun AppStage.stop() = voice.stop(this, sound = null)

    // ---------- from the bar and from the card ----------

    @Test fun `tasks spoken from the bar of a list are checked first and then added`() = app(TaskView.OneList("Work")) {
        val before = titles().size
        assertTrue("room for a finger", touchSize(mic) >= 48f)
        speak()
        assertTrue("the screen behind the dialog goes dark", dialog()!!.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0)
        stop()
        assertEquals("Add these tasks?", title())
        assertEquals(listOf("audio/mp4 sound"), server.sounds)
        assertEquals(listOf("Buy bread", "Brown", "Call Sam"), views(EditText::class.java).map { it.text.toString() })
        assertTrue(says().toString(), "You have 9% of today's AI budget left." in says())
        assertEquals("nothing is added before Save", before, titles().size)
        assertEquals("Save", dialog()!!.getButton(DialogInterface.BUTTON_POSITIVE).text.toString())
        views(EditText::class.java)[2].setText("Call Sanne")
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the tasks") { "Call Sanne" in titles() }
        until("the message") { toast() == "2 added" }
        assertTrue("Buy bread" in titles() && "Brown" in titles())
        assertEquals("the list that was said", "Home", listFor("Buy bread"))
        assertEquals("no list said: the one that was open", "Work", listFor("Call Sanne"))
        assertNull(dialog())
        assertEquals("the recording is gone", emptyList<File>(), recordings())
    }

    @Test fun `in the card for a new task what was typed stays, and speaking adds next to it`() =
        app(TaskView.All, Screen.Destination(Dest.ADD, TaskView.OneList("Work").arg)) {
            type("New task", "Half a thought")
            speak()
            stop()
            tap(DialogInterface.BUTTON_POSITIVE)
            until("the tasks") { "Call Sam" in titles() }
            assertEquals("Work", listFor("Call Sam"))
            assertEquals("Half a thought", text("New task"))
        }

    @Test fun `driving mode has the microphone in its row too`() {
        server.drive = true
        voice.hear(tick)
        app(TaskView.All, Screen.Destination(DriveFeature.DEST)) {
            assertTrue("driving mode: ${all()}", has(app.getString(R.string.drive_not_now)))
            assertTrue("room for a finger", touchSize(mic) >= 48f)
            val row = place(app.getString(R.string.ui_new_task) + "\u2026")
            assertTrue("in the row: ${place(mic)} $row", place(mic).center.y in row.top..row.bottom)
            speak()
            stop()
            tap(DialogInterface.BUTTON_POSITIVE)
            until("the tasks") { "Call Sam" in titles() }
            assertEquals("Inbox", listFor("Call Sam"))
            assertTrue("still driving: ${all()}", has(app.getString(R.string.drive_not_now)))
        }
    }

    // ---------- cancelling, nothing said, failures ----------

    @Test fun `cancelling while listening or in the list adds nothing and keeps nothing`() = app {
        val before = titles()
        speak()
        tap(DialogInterface.BUTTON_NEGATIVE)
        assertNull(dialog())
        assertEquals(emptyList<String>(), server.sounds)
        speak()
        stop()
        tap(DialogInterface.BUTTON_NEGATIVE)
        assertNull(dialog())
        assertEquals(before, titles())
        assertEquals(emptyList<File>(), recordings())
    }

    @Test fun `a recording without a word in it says so`() = app {
        server.status = 400
        server.body = """{"error":"x","key":"err.voice_empty","vars":{}}"""
        speak("")
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the message") { toast() != null || title() == "Recording kept" }
        val said = app.getString(R.string.err_voice_empty)
        assertTrue("${toast()} ${dialog()?.let { says() }}", toast() == lastToast(said) || says().any { said in it })
    }

    @Test fun `without a connection it says so before you speak`() = app {
        voice.connected(false)
        click(mic)
        assertNull(dialog())
        assertEquals("Speaking tasks needs a connection.", toast())
        assertEquals(emptyList<File>(), recordings())
    }

    @Test fun `when the connection is lost on the way the recording is kept and can be sent again`() = app {
        speak("bread")
        server.offline = true
        stop()
        assertEquals("Recording kept", title())
        assertEquals(1, recordings().size)
        server.offline = false
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the list") { title() == "Add these tasks?" }
        assertEquals(listOf("audio/mp4 bread"), server.sounds)
    }

    // ---------- turning the phone ----------

    @Test fun `turning the phone while speaking keeps what was said`() = app(TaskView.OneList("Work")) {
        speak("bread")
        turn(891)
        assertEquals("Recording kept", title())
        assertEquals("asked about before somebody else logs in", 1, runBlocking { VoiceFeature.unsent(app, tick.repo) }?.count)
        assertEquals("bread", recordings().single().readText())
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the list") { title() == "Add these tasks?" }
        views(EditText::class.java)[2].setText("Call Sanne")
        turn(411)
        assertEquals("Add these tasks?", title())
        assertEquals(listOf("Buy bread", "Brown", "Call Sanne"), views(EditText::class.java).map { it.text.toString() })
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the tasks") { "Call Sanne" in titles() }
        assertEquals("still for the list it was spoken in", "Work", listFor("Call Sanne"))
    }

    @Test fun `a phone call, another app or the screen going off keeps what was said, and sends nothing by itself`() = app(TaskView.OneList("Work")) {
        speak("bread")
        covered {
            assertNull("nothing stays open behind the other app", dialog())
            assertEquals("bread", recordings().single().readText())
        }
        assertEquals("offered again", "Recording kept", title())
        assertEquals("not sent by itself", emptyList<String>(), server.sounds)
        // Not now: it waits, and the next tap on the microphone brings it back instead of recording over it.
        tap(DialogInterface.BUTTON_NEUTRAL)
        assertNull(dialog())
        assertEquals("bread", recordings().single().readText())
        click(mic)
        assertEquals("Recording kept", title())
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the list") { title() == "Add these tasks?" }
        assertEquals(listOf("audio/mp4 bread"), server.sounds)
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the tasks") { "Call Sam" in titles() }
        assertEquals("Work", listFor("Call Sam"))
    }

    @Test fun `the dialog has the look the app has now, also after a tap on the theme button`() = app {
        fun night() = dialog()!!.context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        speak()
        assertEquals(Configuration.UI_MODE_NIGHT_NO, night())
        tap(DialogInterface.BUTTON_NEGATIVE)
        click("Dark screen")
        speak()
        assertEquals(Configuration.UI_MODE_NIGHT_YES, night())
    }

    @Test fun `the phone going to its dark look keeps what was said, and what was being checked`() = app {
        speak("bread")
        look(night = true)
        assertEquals("Recording kept", title())
        assertEquals("bread", recordings().single().readText())
        assertEquals("not sent by itself", emptyList<String>(), server.sounds)
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the list") { title() == "Add these tasks?" }
        views(EditText::class.java)[2].setText("Call Sanne")
        look(night = false)
        assertEquals("Call Sanne", views(EditText::class.java)[2].text.toString())
    }

    @Test fun `with the card for a new task open the recording and what was typed are both still there`() =
        app(TaskView.All, Screen.Destination(Dest.ADD, TaskView.OneList("Work").arg)) {
            type("New task", "Half a thought")
            speak("bread")
            covered { assertEquals("bread", recordings().single().readText()) }
            assertEquals("Recording kept", title())
            assertEquals("Half a thought", text("New task"))
        }

    @Test fun `two quick taps on Save in the list add the tasks once`() = app {
        speak()
        stop()
        val save = dialog()!!.getButton(DialogInterface.BUTTON_POSITIVE)
        save.performClick()
        save.performClick()
        until("the tasks") { "Call Sam" in titles() }
        settle()
        assertEquals(1, titles().count { it == "Call Sam" })
        assertEquals(1, titles().count { it == "Buy bread" })
    }

    // ---------- the microphone of the phone ----------

    @Test fun `refused, it says why and opens the settings of the phone`() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        app {
            click(mic)
            assertNull("Android asks", dialog())
            answerMicrophone(PackageManager.PERMISSION_DENIED)
            assertEquals("Speak tasks", title())
            assertTrue(says().toString(), app.getString(R.string.nat_voice_no_mic) in says())
            assertEquals("Open Tick's app settings", dialog()!!.getButton(DialogInterface.BUTTON_POSITIVE).text.toString())
            tap(DialogInterface.BUTTON_POSITIVE)
            val opened = shadowOf(app).nextStartedActivity
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
            assertEquals("package:${app.packageName}", opened.dataString)
        }
    }

    @Test fun `allowed, it listens at once, also when the phone was turned while Android asked`() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        app(TaskView.OneList("Work")) {
            click(mic)
            val code = shadowOf(activity).lastRequestedPermission.requestCode
            turn(891)
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            answerMicrophone(PackageManager.PERMISSION_GRANTED, code)
            assertEquals("Listening…", title())
            recordings().single().writeText("sound")
            stop()
            tap(DialogInterface.BUTTON_POSITIVE)
            until("the tasks") { "Call Sam" in titles() }
            assertEquals("Work", listFor("Call Sam"))
        }
    }

    private fun AppStage.answerMicrophone(answer: Int, code: Int = shadowOf(activity).lastRequestedPermission.requestCode) {
        @Suppress("DEPRECATION")
        activity.onRequestPermissionsResult(code, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(answer))
        shadowOf(Looper.getMainLooper()).idle()
        settle()
    }

    // ---------- when it is there ----------

    @Test fun `there is no microphone where the server does not list it or the person switched it off`() {
        app {
            assertTrue(has(mic))
            tick.features.context.user.set("voice", false)
            settle()
            assertFalse("switched off", has(mic))
            tick.features.context.user.set("voice", true)
            settle()
            assertTrue(has(mic))
        }
        server.on = false
        voice.hear(tick)
        app(TaskView.All, Screen.Destination(Dest.ADD)) { assertFalse(all().toString(), has(mic)) }
    }

    @Test fun `the switch on the page with the AI features is that of the microphone, in the bar and in the card`() {
        val stack = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)))
        appStage(tick, content = { Shell(tick.features, stack) }) {
            fun turn(on: Boolean) {
                stack.push(Screen.Destination(Dest.SETTINGS, "ai"))
                settle()
                click(mic)
                assertEquals(on, switchedOn(mic))
                back()
            }
            assertTrue(canTap(mic))
            turn(on = false)
            assertFalse("in the bar: ${all()}", has(mic))
            click("New task")
            assertFalse("in the card: ${all()}", has(mic))
            back()
            turn(on = true)
            assertTrue(canTap(mic))
            click("New task")
            type("New task", "Half a thought")
            assertTrue("in the card: ${all()}", canTap(mic))
        }
    }

    @Test fun `when the server says it is off the settings are asked again and the microphone goes`() = app {
        server.on = false
        server.status = 404
        server.body = """{"error":"x","key":"err.not_found","vars":{}}"""
        speak()
        stop()
        until("the settings") { !runBlocking { tick.repo.serverConfig.first() }.flag("voiceTasks") }
    }
}
