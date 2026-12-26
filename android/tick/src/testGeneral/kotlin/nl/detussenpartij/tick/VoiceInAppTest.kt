package nl.detussenpartij.tick

import android.Manifest
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException
import java.net.URI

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

    /** The sample Tick, whose owner turned speaking tasks on. */
    private inner class Voiced(private val inner: SampleServer) : HttpTransport {
        var on = true
        var status = 200
        var body = """{"transcript":"bread and call Sam","tasks":[{"title":"Buy bread","list":"Home","subtasks":["Brown"]},{"title":"Call Sam"}],"left":900,"budget":10000}"""
        val sounds = ArrayList<String>()
        var offline = false

        override fun send(request: HttpRequest): HttpResponse {
            val path = URI(request.url).rawPath
            if (path == "/api/config") return HttpResponse(200, """{"testFeatures":["voicetasks"],"voiceTasks":$on}""")
            if (path != "/api/voice/tasks") return inner.send(request)
            if (offline) throw IOException("no network")
            sounds += "${request.headers["Content-Type"]} ${request.bytes?.decodeToString()}"
            return HttpResponse(status, body)
        }
    }

    private lateinit var server: Voiced
    private lateinit var tick: SampleTick

    @Before fun setUp() {
        ShadowToast.reset()
        ShadowDialog.reset()
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", "tick_sample").commit()
        QuickAddActivity.voice = VoiceAdd.Hook()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        connected(true)
        tick = SampleTick("en", wrap = { inner -> Voiced(inner).also { server = it } })
        LegacyTasks.override = tick.legacy
        hear()
    }

    @After fun tearDown() {
        LegacyTasks.override = null
        QuickAddActivity.voice = null
    }

    /** As the app does when the server's settings arrive. */
    private fun hear() = runBlocking {
        tick.repo.refresh()
        tick.features.setServerConfig(tick.repo.serverConfig.first())
    }

    private fun connected(yes: Boolean) {
        val connection = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (yes) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connection).setNetworkCapabilities(connection.activeNetwork, caps)
    }

    private fun app(view: TaskView = TaskView.All, vararg over: Screen, act: AppStage.() -> Unit) = appStage(
        tick,
        content = { Shell(tick.features, BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, view.arg)) + over)) },
        act = act,
    )

    private val mic get() = app.getString(R.string.voice_button)
    private fun toast(): String? = ShadowToast.getTextOfLatestToast()
    private fun dialog(): AlertDialog? = (ShadowDialog.getLatestDialog() as? AlertDialog)?.takeIf { it.isShowing }
    private fun title(): String? = dialog()?.let { shadowOf(it).title?.toString() }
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
    private fun recordings(): List<File> = Prefs.voiceDir(app).listFiles().orEmpty().filter { it.name.endsWith(".m4a") }
    private fun titles(): List<String> = runBlocking { tick.repo.openTasks.first().map { it.title } }
    private fun listFor(title: String): String = runBlocking { tick.repo.openTasks.first().first { it.title == title }.list }

    /** Taps the microphone and speaks. */
    private fun AppStage.speak(sound: String = "sound") {
        click(mic)
        assertEquals("Listening…", title())
        recordings().single().writeText(sound)
    }

    private fun AppStage.stop() {
        tap(DialogInterface.BUTTON_POSITIVE)
        until("the answer") { title() != "Making tasks…" }
    }

    // ---------- from the bar and from the card ----------

    @Test fun `tasks spoken from the bar of a list are checked first and then added`() = app(TaskView.OneList("Work")) {
        val before = titles().size
        assertTrue("room for a finger", touchSize(mic) >= 48f)
        speak()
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
        assertTrue("${toast()} ${dialog()?.let { says() }}", toast() == said || says().any { said in it })
    }

    @Test fun `without a connection it says so before you speak`() = app {
        connected(false)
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
        hear()
        app(TaskView.All, Screen.Destination(Dest.ADD)) { assertFalse(all().toString(), has(mic)) }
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
