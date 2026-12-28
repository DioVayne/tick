package nl.detussenpartij.tick

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.compositionContext
import java.io.File
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.Pick
import nl.detussenpartij.tick.feature.attachments.QuickAttach
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.lastToast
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * Photos and files in the window of Quick add: the same list as in the app's own card for a new task. The window is
 * the real one, and so are the system's screens as far as the window sees them: it asks Android, and Android answers it
 * (also when the window was made again meanwhile).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class QuickAttachTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val draw = LegacyWidget.redraw
    private lateinit var rig: LegacyRig

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
        composing.launch { recomposer.runRecomposeAndApplyChanges() }
        app.registerActivityLifecycleCallbacks(windows)
        ShadowToast.reset()
        rig = LegacyRig()
        LegacyTasks.override = rig.tasks
        LegacyWidget.redraw = {}
        QuickAddActivity.files = QuickAttach
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", LegacyRig.ACCOUNT.token).commit()
        config("\"attachments\":true,\"maxUploadMb\":10")
        // Which id the task gets does not matter here: every one takes a file.
        for (n in 1..40) rig.server.answers["POST /api/tasks/00000000-0000-4000-8000-%012d/attachments".format(n)] =
            HttpResponse(201, """{"id":"att-$n","name":"x","mime":"text/plain","size":1,"width":null,"height":null,"created_at":"2030-01-07T09:00:00Z","user_id":"u1"}""")
    }

    /**
     * The window's Compose list gets its frames from the test, as in [AppStage]: the phone's own source of frames is
     * kept over the tests of one run, and stands still after the first.
     */
    private val frames = BroadcastFrameClock()
    private val composing = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + frames)
    private val recomposer = Recomposer(composing.coroutineContext)
    private val windows = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            activity.window.decorView.compositionContext = recomposer
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    @After fun tearDown() {
        app.unregisterActivityLifecycleCallbacks(windows)
        recomposer.cancel()
        composing.cancel()
        rig.end()
        AttachWork.io = Dispatchers.IO
        LegacyTasks.override = null
        LegacyWidget.redraw = draw
        QuickAddActivity.files = null
    }

    private fun config(more: String) {
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u1\",\"userName\":\"Sam\",$more};\n")
        runBlocking { rig.repo.refresh() }
        rig.server.requests.clear()
    }

    private inner class Window(val controller: ActivityController<QuickAddActivity>) {
        val activity: QuickAddActivity get() = controller.get()
        val stage = AppStage(controller, frames, dialogs = true)
        fun <T : View> view(id: Int): T = activity.findViewById(id)
        val step: View get() = view(R.id.step_files)

        fun until(what: String, ok: () -> Boolean) = stage.until(what, ok)

        fun more() {
            view<View>(R.id.more_toggle).performClick()
            until("the step for files") { step.visibility == View.VISIBLE }
        }

        /** The line of the step: "Photo or file", or "Attachments" with how many. */
        fun line(): String = step.findViewById<android.widget.TextView>(R.id.step_text).text.toString()

        fun choose(from: Int) {
            step.findViewById<View>(R.id.step_text).performClick()
            stage.settle()
            stage.click(activity.getString(from))
        }

        /** Android's own screen gives [uris] back. */
        fun gives(vararg uris: Uri) {
            val shadow = shadowOf(activity)
            val asked = shadow.nextStartedActivityForResult
            val data = Intent().setData(uris.firstOrNull())
            if (uris.isNotEmpty()) data.clipData = ClipData.newRawUri("", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
            shadow.receiveResult(asked.intent, Activity.RESULT_OK, data)
            stage.settle()
        }

        fun close() {
            controller.pause().stop().destroy()
        }
    }

    private fun open(intent: Intent = Intent()): Window =
        Window(Robolectric.buildActivity(QuickAddActivity::class.java, intent).setup()).also { it.stage.settle() }

    private fun text(name: String, size: Int = 5): Uri = Picked.file(app, name, ByteArray(size) { 'a'.code.toByte() })
    private fun photo(name: String, seed: Int = 0): Uri = Picked.file(app, name, SamplePictures.jpeg(400, 300, seed))
    private fun kept(): Int = app.contentResolver.persistedUriPermissions.size

    /** The names of what went to the server, with their task. */
    private fun sent(): List<String> = rig.server.requests.filter { "/attachments?" in it.url }.map { r ->
        URLDecoder.decode(URI(r.url).rawQuery.split('&').first { it.startsWith("name=") }.removePrefix("name="), "UTF-8")
    }

    @Test fun `photos and files are added one after the other, taken away one by one, and go with the task`() {
        val w = open()
        w.view<EditText>(R.id.title).setText("Fix the bike")
        w.more()
        assertEquals("Photo or file", w.line())
        w.choose(R.string.nat_att_photos)
        assertEquals(MediaStore.ACTION_PICK_IMAGES, shadowOf(w.activity).peekNextStartedActivityForResult().intent.action)
        w.gives(photo("front.jpg"), photo("back.jpg", 1))
        assertEquals("Attachments · 2", w.line())
        assertTrue(w.stage.all().toString(), w.stage.has("front.jpg") && w.stage.has("back.jpg"))

        // More, from the row under them.
        w.stage.click("Add photo or file")
        w.stage.click("Choose files")
        w.gives(text("manual.pdf", 700))
        assertEquals("Attachments · 3", w.line())
        assertTrue(w.stage.all().toString(), w.stage.has("manual.pdf, 700 B"))
        assertEquals("Android lets the app read them until they are sent", 3, kept())

        assertTrue(w.stage.touchSize("Delete front.jpg") >= 48f)
        w.stage.click("Delete front.jpg")
        assertEquals("Attachments · 2", w.line())
        assertFalse(w.stage.has("front.jpg"))
        assertEquals(2, kept())

        w.view<View>(R.id.send).performClick()
        w.until("the window to close") { w.activity.isFinishing }
        w.close()
        w.until("the files") { sent().size == 2 }
        assertEquals(listOf("back.jpg", "manual.pdf"), sent().sorted())
        w.until("giving them back") { kept() == 0 }
        assertEquals("", Prefs.quickDraft(app))
    }

    /**
     * On a phone only the first thumbnail was drawn when the window asked its list, on every pass, how large it would be
     * without a width: every photo was then as wide as nothing for a moment. The drawing itself is not to be seen here.
     */
    @Test fun `the place of the photos is always measured with the width it has`() {
        val w = open()
        val without = mutableListOf<String>()
        val body = w.step.findViewById<ViewGroup>(R.id.step_body)
        w.more()
        body.addView(object : View(w.activity) {
            override fun onMeasure(width: Int, height: Int) {
                if (MeasureSpec.getMode(width) == MeasureSpec.UNSPECIFIED) without += MeasureSpec.toString(width)
                setMeasuredDimension(MeasureSpec.getSize(width), 1)
            }
        })
        w.choose(R.string.nat_att_photos)
        w.gives(photo("front.jpg"), photo("back.jpg", 1))
        assertEquals("Attachments · 2", w.line())
        assertTrue("measured at all", body.getChildAt(body.childCount - 1).width > 0)
        assertEquals(emptyList<String>(), without)
    }

    @Test fun `what was picked is in the draft, and discarding it lets go of the files`() {
        val w = open()
        w.more()
        w.choose(R.string.nat_att_files)
        w.gives(text("receipt.txt"))
        w.close() // nothing typed: the file alone is worth keeping

        val again = open()
        again.until("the step with the draft") { again.step.visibility == View.VISIBLE }
        assertEquals("Attachments · 1", again.line())
        assertTrue(again.stage.all().toString(), again.stage.has("receipt.txt, 5 B"))
        again.view<View>(R.id.draft_discard).performClick()
        again.until("an empty step") { again.line() == "Photo or file" }
        again.until("letting go") { kept() == 0 }
        again.close()
        assertEquals("", Prefs.quickDraft(app))
    }

    @Test fun `a window that is made again while Android's own screen is open still gets what was picked`() {
        val w = open()
        w.view<EditText>(R.id.title).setText("Fix the bike")
        w.more()
        w.choose(R.string.nat_att_files)
        w.gives(text("one.txt"))
        w.choose(R.string.nat_att_files)
        val asked = shadowOf(w.activity).nextStartedActivityForResult
        w.controller.recreate()
        shadowOf(w.activity).let { shadow ->
            // The question was asked by the window of before; the answer comes to this one.
            @Suppress("DEPRECATION")
            w.activity.startActivityForResult(asked.intent, asked.requestCode)
            shadow.receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(text("two.txt")))
        }
        w.until("both files") { w.line() == "Attachments · 2" }
        assertTrue(w.stage.all().toString(), w.stage.has("one.txt, 5 B") && w.stage.has("two.txt, 5 B"))
        assertEquals("Fix the bike", w.view<EditText>(R.id.title).text.toString())
        w.close()
    }

    @Test fun `not more than twenty, and it says so`() {
        val w = open()
        w.more()
        w.choose(R.string.nat_att_files)
        w.gives(*Array(22) { text("f$it.txt") })
        assertEquals("Attachments · 20", w.line())
        assertEquals("A task can have at most 20 attachments.", ShadowToast.getTextOfLatestToast())
        assertEquals("what does not fit is let go", 20, kept())
        ShadowToast.reset()
        w.step.findViewById<View>(R.id.step_text).performClick()
        w.stage.settle()
        assertEquals("A task can have at most 20 attachments.", ShadowToast.getTextOfLatestToast())
        assertFalse(w.stage.has("Choose files"))
        w.close()
    }

    @Test fun `a file that is too big is not added, and it says so`() {
        config("\"attachments\":true,\"maxUploadMb\":1")
        val w = open()
        w.more()
        w.choose(R.string.nat_att_files)
        w.gives(text("film.bin", 1_100_000), text("small.txt"))
        w.until("the small one") { w.line() == "Attachments · 1" }
        assertEquals("film.bin was not added: This file is too big (at most 1 MB).", ShadowToast.getTextOfLatestToast())
        assertTrue(w.stage.has("small.txt, 5 B"))
        w.close()
    }

    @Test fun `without a connection the task is kept with its photo and its file, and they follow by themselves`() {
        val w = open()
        w.view<EditText>(R.id.title).setText("Fix the bike")
        w.more()
        w.choose(R.string.nat_att_camera)
        val shot = shadowOf(w.activity).nextStartedActivityForResult
        @Suppress("DEPRECATION")
        val to = shot.intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)!!
        Picked.fileOf(app, to).also { it.parentFile!!.mkdirs() }.writeBytes(SamplePictures.jpeg(400, 300))
        shadowOf(w.activity).receiveResult(shot.intent, Activity.RESULT_OK, null)
        w.stage.settle()
        w.choose(R.string.nat_att_files)
        w.gives(text("manual.txt"))
        assertEquals("Attachments · 2", w.line())
        rig.server.offline = true
        w.view<View>(R.id.send).performClick()
        w.until("the window to close") { w.activity.isFinishing }
        w.close()
        val follows = app.getString(R.string.nat_later_follows)
        w.until("the message") { ShadowToast.showedToast(lastToast(follows)) }
        assertTrue("the photo of the camera waits on the phone", File(app.filesDir, "photos").walkTopDown().any { it.isFile && it.length() > 1000 })
        assertEquals(emptyList<String>(), sent())
        assertEquals("the app has a copy: nothing is on loan any more", 0, kept())
        assertEquals("kept with the task, whatever happens to the app", listOf(Pick.FIELD), runBlocking { rig.repo.later.all() }.map { it.field })
        rig.server.offline = false
        runBlocking { rig.repo.refresh() }
        w.until("both files") { sent().size == 2 }
        assertTrue("manual.txt" in sent())
        w.until("nothing left") { runBlocking { rig.repo.later.all() }.isEmpty() && File(app.filesDir, "photos").walkTopDown().none { it.isFile } }
    }

    @Test fun `only on a Tick that keeps files, and only while the feature is on`() {
        config("\"attachments\":false")
        val without = open()
        without.view<View>(R.id.more_toggle).performClick()
        Thread.sleep(100)
        without.stage.settle()
        assertEquals(View.GONE, without.step.visibility)
        without.close()

        config("\"attachments\":true")
        app.getSharedPreferences(PrefsUserSwitches.FILE, Context.MODE_PRIVATE).edit().putBoolean("attachments", false).commit()
        val off = open()
        off.view<View>(R.id.more_toggle).performClick()
        Thread.sleep(100)
        off.stage.settle()
        assertEquals(View.GONE, off.step.visibility)
        off.close()
    }
}
