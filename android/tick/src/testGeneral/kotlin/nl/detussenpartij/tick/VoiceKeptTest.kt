package nl.detussenpartij.tick

import android.Manifest
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.ui.FeatureList
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch

/**
 * What somebody spoke in Quick add is never lost without a word: a recording and the list Tick made of it stay on the
 * phone until the tasks are in the data layer or the person throws them away, whatever happens to the window, the
 * connection or the process meanwhile.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class VoiceKeptTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val draw = LegacyWidget.redraw
    /** The hook of the app itself, put in place once by its list of features; other tests go on with it. */
    private val hook = FeatureList.all.let { QuickAddActivity.voice }
    private lateinit var rig: LegacyRig

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyTasks.override = rig.tasks
        LegacyWidget.redraw = {}
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", LegacyRig.ACCOUNT.token).commit()
        QuickAddActivity.voice = VoiceAdd.Hook()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val connection = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connection).setNetworkCapabilities(connection.activeNetwork, caps)
        runBlocking { rig.repo.refresh() }
        rig.server.requests.clear()
        answer("""{"transcript":"bread and call Sam","tasks":[{"title":"Buy bread","list":"Home","subtasks":["Brown","White"]},{"title":"Call Sam"}],"left":9}""")
    }

    @After fun tearDown() {
        rig.server.hold?.countDown()
        LegacyTasks.override = null
        LegacyWidget.redraw = draw
        QuickAddActivity.voice = hook
    }

    private fun answer(body: String, status: Int = 200) {
        rig.server.answers["POST /api/voice/tasks"] = HttpResponse(status, body)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun await(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < until) {
            idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("waited in vain for: $what")
    }

    private fun open(intent: Intent = Intent()): ActivityController<QuickAddActivity> =
        Robolectric.buildActivity(QuickAddActivity::class.java, intent).setup().also { idle() }

    /** Android ends the process: only what is on the disk is left. */
    private fun killed(window: ActivityController<QuickAddActivity>) {
        window.pause().stop().destroy()
        QuickAddActivity.voice = VoiceAdd.Hook()
        ShadowDialog.reset()
    }

    private fun dialog(): AlertDialog? = (ShadowDialog.getLatestDialog() as? AlertDialog)?.takeIf { it.isShowing }
    private fun title(): String? = dialog()?.let { shadowOf(it).title?.toString() }
    private fun shows(title: Int): Boolean = title() == app.getString(title)

    private fun tap(button: Int) {
        dialog()!!.getButton(button).performClick()
        idle()
    }

    private fun <T : View> all(type: Class<T>): List<T> {
        fun walk(v: View): List<T> =
            (if (type.isInstance(v)) listOf(type.cast(v)!!) else emptyList()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { walk(g.getChildAt(it)) } } ?: emptyList())
        return walk(dialog()!!.window!!.decorView)
    }

    private fun titles(): List<String> = all(EditText::class.java).map { it.text.toString() }

    private fun recordings(): List<File> =
        listOf(app.cacheDir, File(app.filesDir, "voice")).flatMap { it.listFiles().orEmpty().toList() }.filter { it.name.endsWith(".m4a") }

    /** Taps the microphone and speaks (the phone's recorder is a stand-in: the test writes the sound). */
    private fun speak(window: ActivityController<QuickAddActivity>, sound: String = "sound"): File {
        val before = recordings().toSet()
        window.get().findViewById<View>(R.id.voice).performClick()
        idle()
        assertTrue("listening", shows(R.string.voice_recording))
        val file = (recordings() - before).firstOrNull() ?: File(app.cacheDir, "voice.m4a")
        file.writeText(sound)
        return file
    }

    private fun uploads(): Int = rig.server.lines().count { it == "POST /api/voice/tasks" }
    private fun added(): List<String> = JSONArray(rig.tasks.cache()).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("title") } }

    private fun preview(window: ActivityController<QuickAddActivity>) {
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the preview") { shows(R.string.voice_preview) }
    }

    // ---------- cancelling ----------

    @Test fun `a request that was cancelled leaves the next recording alone`() {
        val window = open()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        speak(window, "first")
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the first upload") { uploads() == 1 }
        tap(DialogInterface.BUTTON_NEGATIVE)

        val second = speak(window, "second")
        hold.countDown()
        Thread.sleep(300)
        idle()
        assertTrue("still listening: the answer to the cancelled one is not shown", shows(R.string.voice_recording))
        assertTrue("the second recording is still there", second.exists())
        assertEquals("second", second.readText())
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the preview of the second") { shows(R.string.voice_preview) }
        assertEquals(2, uploads())
        assertEquals("nothing stays behind", emptyList<File>(), recordings())
    }

    /** It said "Tap Stop", and there is no such button. */
    @Test fun `what to tap when you are finished is what the button says`() {
        for (language in listOf("en", "nl")) {
            org.robolectric.RuntimeEnvironment.setQualifiers(language)
            val window = open()
            speak(window)
            val button = dialog()!!.getButton(DialogInterface.BUTTON_POSITIVE).text.toString()
            val said = all(android.widget.TextView::class.java).map { it.text.toString() }
            assertTrue("$button: $said", said.any { it.contains(if (language == "nl") "Tik op $button " else "Tap $button ") })
            tap(DialogInterface.BUTTON_NEGATIVE)
            killed(window)
        }
    }

    @Test fun `cancelling while listening throws the recording away`() {
        val window = open()
        speak(window)
        tap(DialogInterface.BUTTON_NEGATIVE)
        assertEquals(emptyList<File>(), recordings())
        killed(window)
        open()
        assertEquals(null, dialog())
    }

    // ---------- the list of spoken tasks ----------

    @Test fun `the preview comes back as it was, with what was changed in it`() {
        val window = open()
        preview(window)
        all(EditText::class.java)[0].setText("Buy rolls")
        all(CheckBox::class.java)[2].isChecked = false // the subtask White

        window.recreate()
        idle()
        assertTrue(shows(R.string.voice_preview))
        assertEquals(listOf("Buy rolls", "Brown", "White", "Call Sam"), titles())
        assertEquals(listOf(true, true, false, true), all(CheckBox::class.java).map { it.isChecked })

        tap(DialogInterface.BUTTON_POSITIVE)
        await("the tasks") { window.get().isFinishing }
        assertEquals(setOf("Buy rolls", "Brown", "Call Sam"), added().toSet())
        killed(window)
        open()
        assertEquals("added: not offered again", null, dialog())
    }

    @Test fun `the preview is still there after the process was killed, and goes to the list it was spoken for`() {
        val first = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, "Work"))
        preview(first)
        killed(first)
        val again = open()
        assertTrue(shows(R.string.voice_preview))
        assertEquals(listOf("Buy bread", "Brown", "White", "Call Sam"), titles())
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the tasks") { again.get().isFinishing }
        val sam = JSONArray(rig.tasks.cache()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.single { it.getString("title") == "Call Sam" }
        assertEquals("Work", sam.getString("list"))
    }

    @Suppress("DEPRECATION") // onBackPressed: how a dialog hears Back in a test
    @Test fun `a tap beside the preview or the back button does not throw it away, Cancel does`() {
        val window = open()
        preview(window)
        dialog()!!.onBackPressed()
        idle()
        assertTrue(shows(R.string.voice_preview))
        assertFalse(shadowOf(dialog()).isCancelableOnTouchOutside)
        tap(DialogInterface.BUTTON_NEGATIVE)
        assertEquals(null, dialog())
        killed(window)
        open()
        assertEquals(null, dialog())
        assertEquals(emptyList<String>(), added())
    }

    @Test fun `tasks that could not be kept stay in the preview`() {
        val window = open()
        preview(window)
        rig.store.beforeWrite = { throw IOException("the disk is full") }
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the list again") { shows(R.string.voice_preview) }
        assertFalse(window.get().isFinishing)
        rig.store.beforeWrite = {}
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the tasks") { window.get().isFinishing }
        assertEquals(setOf("Buy bread", "Brown", "White", "Call Sam"), added().toSet())
    }

    @Test fun `what was typed beside it stays a draft when the spoken tasks are added`() {
        val window = open()
        window.get().findViewById<EditText>(R.id.title).setText("Half a thought")
        preview(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the tasks") { window.get().isFinishing }
        window.pause().stop().destroy()
        assertTrue(Prefs.quickDraft(app).contains("Half a thought"))
    }

    // ---------- the recording ----------

    @Test fun `an answer that comes after the window was made again is shown in the new one`() {
        val window = open()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the upload") { uploads() == 1 }
        window.recreate()
        idle()
        assertTrue("still working on it", shows(R.string.voice_working))
        hold.countDown()
        await("the preview") { shows(R.string.voice_preview) }
        assertEquals("sent once", 1, uploads())
    }

    @Test fun `an answer that comes when the window is gone waits for the next one`() {
        val window = open()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the upload") { uploads() == 1 }
        window.pause().stop().destroy()
        hold.countDown()
        await("the recording to be done with") { recordings().isEmpty() }
        open()
        assertTrue(shows(R.string.voice_preview))
        assertEquals(1, uploads())
    }

    @Test fun `a recording that is broken off is kept, and can still become tasks`() {
        val window = open()
        val file = speak(window)
        window.pause() // a phone call, another app, the screen going off
        assertTrue(file.exists())
        assertEquals("not sent without asking", 0, uploads())
        window.resume()
        idle()
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the preview") { shows(R.string.voice_preview) }
        assertEquals(1, uploads())
    }

    @Test fun `a recording whose request went down with the process is offered again`() {
        val window = open()
        rig.server.hold = CountDownLatch(1)
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the upload") { uploads() == 1 }
        killed(window)
        rig.server.hold = null
        val again = open()
        tap(DialogInterface.BUTTON_NEUTRAL)
        assertEquals("later", null, dialog())
        assertEquals(1, recordings().size)
        again.get().findViewById<View>(R.id.voice).performClick()
        idle()
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the preview") { shows(R.string.voice_preview) }
    }

    @Test fun `without an answer the recording stays for another try`() {
        val window = open()
        rig.server.offline = true
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the refusal") { window.get().findViewById<TextView>(R.id.status).text.toString() == app.getString(R.string.voice_offline) }
        assertEquals(1, recordings().size)
        rig.server.offline = false
        answer("""{"error":"no","key":"err.voice_ai_failed","vars":{}}""", 502)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the second refusal") { window.get().findViewById<TextView>(R.id.status).text.toString() == app.getString(R.string.err_voice_ai_failed) }
        assertEquals(1, recordings().size)
        tap(DialogInterface.BUTTON_NEGATIVE)
        assertEquals("thrown away by the person", emptyList<File>(), recordings())
        assertEquals(null, dialog())
    }

    @Test fun `a recording in which nothing is heard is not kept, and says so`() {
        val window = open()
        answer("""{"error":"no","key":"err.voice_empty","vars":{}}""", 400)
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the word") { window.get().findViewById<TextView>(R.id.status).text.toString() == app.getString(R.string.err_voice_empty) }
        assertEquals(emptyList<File>(), recordings())
        assertEquals(null, dialog())
    }

    // ---------- whose it is ----------

    @Test fun `what was spoken goes with the account, but waits when the same person may come back`() {
        val window = open()
        speak(window)
        window.pause()
        Prefs.wipeAccountData(app, true)
        assertEquals(1, recordings().size)
        Prefs.wipeAccountData(app, false)
        assertEquals(emptyList<File>(), recordings())
        window.stop().destroy()
        open()
        assertEquals(null, dialog())
    }

    private fun logIn(key: String, userId: String) {
        rig.server.key = key
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"$userId\",\"userName\":\"Somebody\"};\n")
        // Somebody else is asked about what was spoken here (UnsentTest), and goes on.
        val login = runBlocking { rig.repo.loginWithKey("https://tick.test", key).let { if (it is LoginResult.WouldLose) rig.repo.loginAnyway(it.unsent, it.others) else it } }
        assertTrue("$login", login is LoginResult.Ok)
    }

    @Test fun `an answer that comes when somebody else logged in is for nobody`() {
        val window = open()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        speak(window)
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the upload") { uploads() == 1 }
        window.pause().stop()
        rig.server.hold = null
        logIn("tick_alex", "u2")
        Prefs.wipeAccountData(app, false)
        ShadowDialog.reset()
        val alex = open()
        assertEquals("Alex does not see that something of Sam is being sent", null, dialog())
        hold.countDown()
        Thread.sleep(300)
        idle()
        assertEquals(null, dialog())
        assertEquals("", Prefs.voiceKept(app))
        window.start()
        assertTrue("the window of Sam closes", window.get().isFinishing)
        preview(alex)
        assertEquals("Alex speaks for themselves", 2, uploads())
        assertEquals("Bearer tick_alex", rig.server.requests.last { it.url.endsWith("/api/voice/tasks") }.headers["Authorization"])
    }

    @Test fun `the same person logging in again goes on with the list in view`() {
        val window = open()
        preview(window)
        window.pause().stop()
        rig.server.key = "tick_new"
        runBlocking { rig.repo.refresh() } // the server ended the login
        logIn("tick_new", "u1")
        window.start().resume()
        idle()
        assertTrue(shows(R.string.voice_preview))
        tap(DialogInterface.BUTTON_POSITIVE)
        await("the tasks") { window.get().isFinishing }
        assertEquals(setOf("Buy bread", "Brown", "White", "Call Sam"), added().toSet())
    }
}
