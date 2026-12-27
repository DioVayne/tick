package nl.detussenpartij.tick

import android.app.Activity
import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.CheckBox
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.ui.FeatureList
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch

/**
 * Quick add on the data layer of `:core`: the window of the old app, opened as the widget, the app shortcut and
 * "Share" open it, puts its task in the data layer (which sends it, now or later) and asks the server for the
 * appointments only where they can be.
 */
@OptIn(InternalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyQuickAddTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val draw = LegacyWidget.redraw
    /** The hook of the app itself, put in place once by its list of features; other tests go on with it. */
    private val hook = FeatureList.all.let { QuickAddActivity.voice }
    private lateinit var rig: LegacyRig

    /**
     * The week grid is drawn with frames this test sends ([grid]), as in `appStage`: Compose's own clock stays behind
     * in the main thread of the test before.
     */
    private val frames = BroadcastFrameClock()
    private val drawing = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + frames)
    private var frame = 0L

    @Before fun setUp() {
        WindowRecomposerPolicy.setFactory { Recomposer(drawing.coroutineContext).also { r -> drawing.launch { r.runRecomposeAndApplyChanges() } } }
        QuickAddActivity.voice = null
        rig = LegacyRig()
        LegacyTasks.override = rig.tasks
        LegacyWidget.redraw = {}
        // The window itself only asks whether there is a key (Prefs.token); the data layer has the account.
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", LegacyRig.ACCOUNT.token).commit()
        runBlocking { rig.repo.refresh() }
        rig.server.requests.clear()
    }

    @After fun tearDown() {
        afterAdding()
        drawing.cancel()
        WindowRecomposerPolicy.setFactory(WindowRecomposerFactory.LifecycleAware)
        LegacyTasks.override = null
        LegacyWidget.redraw = draw
        QuickAddActivity.voice = hook
    }

    /**
     * A test that is done when the server has the task leaves the window on its way to say so. That has to happen here:
     * in the next test the message belongs to an app that is gone, and stops that test.
     */
    private fun afterAdding() {
        val last = QuickAddActivity::class.java.getDeclaredField("lastAdding").apply { isAccessible = true }
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until) {
            val job = last.get(null) ?: return
            if (job.javaClass.getDeclaredField("kept").apply { isAccessible = true }.get(job) != null) break
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        last.set(null, null)
    }

    /** Lets the window's background work finish: until [done], at most ten seconds (the first grid of a run is slow on a busy computer). */
    private fun await(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("waited in vain for: $what")
    }

    private fun open(intent: Intent = Intent()): QuickAddActivity {
        val window = Robolectric.buildActivity(QuickAddActivity::class.java, intent).setup().get()
        // The lists and the open tasks come from the data layer on a background thread.
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
        return window
    }

    private fun QuickAddActivity.type(text: String) = findViewById<EditText>(R.id.title).setText(text)
    private fun QuickAddActivity.send() = findViewById<View>(R.id.send).performClick()
    private fun QuickAddActivity.statusText(): String? = findViewById<TextView>(R.id.status).takeIf { it.visibility == View.VISIBLE }?.text?.toString()

    private fun posted(): JsonObject = TickJson.parseToJsonElement(rig.server.requests.last { it.method == "POST" && it.url.endsWith("/api/tasks") }.body!!) as JsonObject
    private fun creations(): Int = rig.server.requests.count { it.method == "POST" && it.url.endsWith("/api/tasks") }
    private fun titles(): List<String> = JSONArray(rig.tasks.cache()).let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("title") } }

    // ---------- adding ----------

    @Test fun `a task typed in the window goes to the data layer and the window closes`() {
        val window = open()
        assertFalse("nothing to send yet", window.findViewById<View>(R.id.send).isEnabled)
        window.type("Buy bread")
        window.send()
        await("the task") { creations() == 1 }
        assertEquals("Buy bread", posted().text("title"))
        assertEquals("Inbox", posted().text("list"))
        assertNull("no reminder unless it was opened from Today", posted().text("remind_at"))
        await("the window to close") { window.isFinishing }
        assertEquals(app.getString(R.string.nat_quick_added), ShadowToast.getTextOfLatestToast())
        assertEquals(listOf("Buy bread"), titles())
    }

    @Test fun `from the widget of a list the task goes to that list`() {
        val window = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, "Home"))
        window.type("Sort the shed")
        window.send()
        await("the task") { creations() == 1 }
        assertEquals("Home", posted().text("list"))
    }

    @Test fun `from the widget of Today the task gets a reminder today, so it shows there`() {
        val window = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, WidgetFilter.TODAY))
        window.type("Call Sam")
        window.send()
        await("the task") { creations() == 1 }
        val at = Instant.parse(posted().text("remind_at")!!).atZone(ZoneId.systemDefault()).toLocalDate()
        assertEquals(java.time.LocalDate.now(), at)
        assertEquals("Inbox", posted().text("list"))
    }

    @Test fun `a page shared from another app becomes a task with its title, and the link in the description`() {
        val shared = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Apple pie, the easy way")
            .putExtra(Intent.EXTRA_TEXT, "https://example.com/apple-pie")
        val window = open(shared)
        assertEquals("Apple pie, the easy way", window.findViewById<EditText>(R.id.title).text.toString())
        window.send()
        await("the task") { creations() == 1 }
        assertEquals("Apple pie, the easy way", posted().text("title"))
        assertEquals("https://example.com/apple-pie", posted().text("description"))
    }

    @Test fun `a document pasted in the window is cut to what the server takes, and the window says so`() {
        rig.server.offline = true
        val window = open()
        val notes = window.findViewById<EditText>(R.id.notes)
        window.type("Read this")
        notes.setText("語".repeat(400_000))
        assertEquals(10_000, notes.text.length)
        assertEquals("At most 10000 characters fit here. The rest was left out.", window.statusText())
        // Typing on at the end changes nothing; what is there already can be changed.
        notes.text.append("more")
        assertEquals(10_000, notes.text.length)
        notes.text.replace(0, 1, "b")
        assertEquals("b", notes.text.substring(0, 1))
        window.type("t".repeat(600))
        assertEquals(500, window.findViewById<EditText>(R.id.title).text.length)
        window.send()
        await("the window to close") { window.isFinishing }
        rig.server.offline = false
        assertTrue(rig.tasks.sync())
        assertEquals(500, posted().text("title")!!.length)
        assertEquals(10_000, posted().text("description")!!.length)
    }

    @Test fun `a list name no server takes, from another app, counts as none`() {
        val popup = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, "a".repeat(101)))
        popup.type("Milk")
        popup.send()
        await("the task") { creations() == 1 }
        assertEquals("Inbox", posted().text("list"))
    }

    @Test fun `without a connection the task is kept, shown in the widget's list and sent later`() {
        rig.server.offline = true
        val window = open()
        window.type("Water the plants")
        window.send()
        await("the window to close") { window.isFinishing }
        assertEquals(listOf("Water the plants"), titles())
        assertEquals(1, rig.tasks.widget(rig.now).waiting)
        rig.server.offline = false
        assertTrue(rig.tasks.sync())
        assertEquals("Water the plants", posted().text("title"))
    }

    /** The list of the widget was deleted elsewhere: a task under its name would make it again. */
    @Test fun `a window for a list that is gone adds to Inbox, one for a list the phone cannot check does not`() {
        for ((lists, to) in listOf("""[{"id":"i","name":"Inbox"},{"id":"w","name":"Work"}]""" to "Inbox", """[{"id":"i","name":"Inbox"},{"id":"h","name":"Home"}]""" to "Home", """[{"name":"Inbox"}]""" to "Home")) {
            rig.server.answers["GET /api/lists"] = HttpResponse(200, lists)
            runBlocking { rig.repo.refresh() }
            rig.server.requests.clear()
            val window = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, "Home"))
            val until = System.currentTimeMillis() + 1_000
            while (System.currentTimeMillis() < until && window.findViewById<android.view.View>(R.id.step_list).says().contains("Home") == (to == "Inbox")) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            window.type("Buy bread")
            window.send()
            await("the task") { creations() == 1 }
            assertEquals(lists, to, posted().text("list") ?: "Inbox")
        }
    }

    private fun android.view.View.says(): String = when (this) {
        is android.widget.TextView -> text.toString()
        is android.view.ViewGroup -> (0 until childCount).joinToString(" ") { getChildAt(it).says() }
        else -> ""
    }

    /** The window that stood open is of the login it was opened under, whoever logs in meanwhile. */
    @Test fun `somebody else logs in while the window is open - the task is not theirs, nor the draft`() {
        val controller = Robolectric.buildActivity(QuickAddActivity::class.java, Intent()).setup()
        val window = controller.get()
        window.type("Secret of Sam")
        controller.pause().stop()
        rig.server.key = "tick_alex"
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
        // Asked about the draft first (UnsentTest); Alex goes on.
        val asked = runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } as LoginResult.WouldLose
        assertTrue(runBlocking { rig.repo.loginAnyway(asked.unsent, asked.others) } is LoginResult.Ok)
        Prefs.wipeAccountData(app, false)
        assertEquals("the draft went with the login", "", Prefs.quickDraft(app))

        // Even a tap that was still on its way adds nothing for the new person.
        window.send()
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, creations())
        assertEquals(emptyList<String>(), titles())
        controller.restart().start()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("back on the screen it closes", window.isFinishing)
        controller.stop().destroy()
        assertEquals("closing it does not bring the draft back", "", Prefs.quickDraft(app))
    }

    @Test fun `with Add another one the window stays open, empty, and says what was added`() {
        Prefs.setQuickKeepOpen(app, true)
        val window = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, "Home"))
        assertTrue(window.findViewById<CheckBox>(R.id.keep_open).isChecked)
        window.type("Buy bread")
        window.send()
        await("the task") { window.statusText() != null }
        assertEquals(app.getString(R.string.nat_quick_added_named, "Buy bread"), window.statusText())
        assertEquals("", window.findViewById<EditText>(R.id.title).text.toString())
        assertFalse(window.isFinishing)

        window.type("Buy milk")
        window.send()
        await("the second task") { creations() == 2 }
        assertEquals("the list that was chosen stays", "Home", posted().text("list"))
    }

    @Test fun `a second tap on Send while the task is being kept adds it once`() {
        val window = open()
        window.type("Buy bread")
        window.send()
        window.send()
        await("the window to close") { window.isFinishing }
        assertEquals(1, creations())
    }

    @Test fun `a second tap, or Enter, while the window is already closing adds nothing more`() {
        val window = open()
        window.type("Buy bread")
        window.send()
        await("the window to close") { window.isFinishing }
        window.send()
        window.findViewById<EditText>(R.id.title).onEditorAction(EditorInfo.IME_ACTION_SEND)
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("Buy bread"), titles())
        assertEquals(1, creations())
    }

    @Test fun `Enter twice adds the task once`() {
        val window = open()
        window.type("Buy bread")
        repeat(2) { window.findViewById<EditText>(R.id.title).onEditorAction(EditorInfo.IME_ACTION_SEND) }
        await("the window to close") { window.isFinishing }
        assertEquals(1, creations())
    }

    @Test fun `without a login it says so and keeps the text`() {
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().remove("token").commit()
        val window = open()
        window.type("Buy bread")
        window.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(app.getString(R.string.nat_quick_failed, app.getString(R.string.nat_error_no_key)), window.statusText())
        assertEquals("Buy bread", window.findViewById<EditText>(R.id.title).text.toString())
        assertFalse(window.isFinishing)
        assertEquals(0, creations())
    }

    @Test fun `closing the window with a text keeps it as a draft, and adding clears the draft`() {
        var window = Robolectric.buildActivity(QuickAddActivity::class.java, Intent())
        window.setup().get().type("Half a thou")
        window.pause()
        assertTrue(Prefs.quickDraft(app).contains("Half a thou"))

        val again = open()
        assertEquals("Half a thou", again.findViewById<EditText>(R.id.title).text.toString())
        again.type("Half a thought")
        again.send()
        await("the window to close") { again.isFinishing }
        assertEquals("", Prefs.quickDraft(app))
        window = Robolectric.buildActivity(QuickAddActivity::class.java, Intent())
        assertEquals("", window.setup().get().findViewById<EditText>(R.id.title).text.toString())
    }

    // ---------- the window is made again (rotation, dark theme, another language) or gone before an answer comes ----------

    private fun build(intent: Intent = Intent()): ActivityController<QuickAddActivity> {
        val controller = Robolectric.buildActivity(QuickAddActivity::class.java, intent).setup()
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
        return controller
    }

    private fun share(text: String = "https://example.com/apple-pie"): Intent =
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Apple pie").putExtra(Intent.EXTRA_TEXT, text)

    private fun QuickAddActivity.titleText() = findViewById<EditText>(R.id.title).text.toString()

    /** Taps the sentence of a step under "More options". */
    private fun QuickAddActivity.step(id: Int) {
        findViewById<View>(id).findViewById<View>(R.id.step_text).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun choose(item: Int) {
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(item)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The reminder through the plain pickers (with the week grid switched off): 7 January 2031, 14:30. */
    private fun QuickAddActivity.remind() {
        app.getSharedPreferences("tick_features_user", Context.MODE_PRIVATE).edit().putBoolean(Features.AGENDAPICK, false).commit()
        step(R.id.step_when)
        val day = ShadowDialog.getLatestDialog() as DatePickerDialog
        day.updateDate(2031, 0, 7)
        day.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val time = ShadowDialog.getLatestDialog() as TimePickerDialog
        time.updateTime(14, 30)
        time.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun draft(title: String): String = QuickAddPlan.Draft().also {
        it.title = title
        it.savedAt = System.currentTimeMillis()
    }.toJson().toString()

    @Test fun `an address that is found after the window was made again opens no question on the old one`() {
        rig.server.answers["GET /api/geocode"] = HttpResponse(200, """[{"name":"Station, Town","lat":52.0,"lng":4.9}]""")
        val controller = build()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        controller.get().step(R.id.step_place)
        choose(1) // no favourites and no recent places: my location, search
        val search = ShadowAlertDialog.getLatestAlertDialog()
        (shadowOf(search).view as ViewGroup).getChildAt(0).let { (it as EditText).setText("Station") }
        search.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        await("the search") { rig.server.lines().contains("GET /api/geocode") }
        val before = ShadowDialog.getLatestDialog()

        controller.recreate()
        hold.countDown()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertSame("no dialog on a window that is gone", before, ShadowDialog.getLatestDialog())
    }

    @Test fun `a turned phone does not make the window again`() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, QuickAddActivity::class.java), 0)
        for (change in listOf(ActivityInfo.CONFIG_ORIENTATION, ActivityInfo.CONFIG_SCREEN_SIZE, ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE, ActivityInfo.CONFIG_SCREEN_LAYOUT)) {
            assertEquals(change, info.configChanges and change)
        }
    }

    /** On its side a phone is low: a keyboard may then take the whole screen for itself, unless the field says no. */
    @Test fun `no field here lets the keyboard take the whole screen of a phone on its side`() {
        val window = open()
        window.step(R.id.step_place)
        val places = shadowOf(ShadowAlertDialog.getLatestAlertDialog())
        choose(places.items.indexOfFirst { it.endsWith(app.getString(R.string.nat_quick_place_search)) })
        fun View.fields(): List<EditText> = if (this is EditText) listOf(this) else (this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).fields() } }.orEmpty()
        val search = ShadowDialog.getLatestDialog().window!!.decorView.fields()
        assertEquals("the address to search for", 1, search.size)
        for (field in listOf(window.findViewById<EditText>(R.id.title), window.findViewById(R.id.notes)) + search) {
            val asked = EditorInfo()
            checkNotNull(field.onCreateInputConnection(asked))
            assertTrue("${field.hint}", asked.imeOptions and EditorInfo.IME_FLAG_NO_FULLSCREEN != 0)
        }
    }

    /** A phone of 914 by 411 dp on its side, the buttons of the phone at the right, a keyboard of 263 dp: 124 dp is left. */
    @Test @Config(qualifiers = "w914dp-h411dp-land-mdpi")
    fun `on its side the field and Add stand between the clock, the keyboard and the buttons of the phone`() {
        fun look(what: String, window: QuickAddActivity) {
            val scrim = window.findViewById<View>(R.id.scrim)
            val bars = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 48, 0))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 263)).setVisible(WindowInsets.Type.ime(), true).build()
            scrim.dispatchApplyWindowInsets(bars)
            repeat(2) {
                scrim.measure(View.MeasureSpec.makeMeasureSpec(914, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY))
                scrim.layout(0, 0, 914, 411)
                shadowOf(Looper.getMainLooper()).idle()
            }
            fun seen(id: Int) = Rect().also { assertTrue("$what: in view", window.findViewById<View>(id).getGlobalVisibleRect(it)) }
            val add = seen(R.id.send)
            assertEquals("$what: the whole button", 44, add.height())
            assertTrue("$what: Add at $add", add.bottom <= 411 - 263 && add.right <= 914 - 48 && add.top >= 24)
            val title = seen(R.id.title)
            assertTrue("$what: the field at $title", title.height() >= 40 && title.top >= 24 && title.bottom <= add.top && title.right <= 914 - 48)
        }
        look("as it opens", open())
        val full = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, WidgetFilter.TODAY))
        look("with a reminder", full)
        full.type("A title that goes on and on, ".repeat(14))
        full.findViewById<View>(R.id.draft_row).visibility = View.VISIBLE
        full.findViewById<TextView>(R.id.status).apply { text = "No connection"; visibility = View.VISIBLE }
        look("with a long title, a draft and a message", full)
        full.findViewById<View>(R.id.more_toggle).performClick()
        look("with More options open", full)
    }

    @Test fun `sharing a text leaves the draft of another task alone`() {
        val kept = draft("Half a thought")
        Prefs.setQuickDraft(app, kept)
        val window = open(share())
        assertEquals("Apple pie", window.titleText())
        window.send()
        await("the window to close") { window.isFinishing }
        assertEquals(kept, Prefs.quickDraft(app))
    }

    @Test fun `a shared title without a text is not replaced by a draft`() {
        val kept = draft("Half a thought")
        Prefs.setQuickDraft(app, kept)
        val controller = build(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Apple pie"))
        assertEquals("Apple pie", controller.get().titleText())
        controller.pause()
        assertEquals(kept, Prefs.quickDraft(app))
    }

    @Test fun `after sharing with Add another one, what is typed next is kept as a draft like any other text`() {
        Prefs.setQuickKeepOpen(app, true)
        val controller = build(share())
        controller.get().send()
        await("the task") { controller.get().titleText().isEmpty() }
        controller.get().type("Buy flour")
        controller.recreate()
        assertEquals("Buy flour", controller.get().titleText())
        controller.pause()
        assertTrue(Prefs.quickDraft(app).contains("Buy flour"))
    }

    @Test fun `the choices for a shared text survive when the window is made again`() {
        rig.server.lists = listOf("Home")
        runBlocking { rig.repo.refresh() }
        rig.server.requests.clear()
        val controller = build(share())
        controller.get().run {
            step(R.id.step_list)
            choose(1)
            step(R.id.step_repeat)
            choose(QuickAddPlan.Repeat.DAILY.ordinal)
            remind()
        }
        controller.recreate()
        assertEquals("Apple pie", controller.get().titleText())
        controller.get().send()
        await("the task") { creations() == 1 }
        assertEquals("Home", posted().text("list"))
        assertEquals("FREQ=DAILY", posted().text("repeat"))
        val at = LocalDateTime.of(2031, 1, 7, 14, 30).atZone(ZoneId.systemDefault()).toInstant()
        assertEquals(at, Instant.parse(posted().text("remind_at")!!))
        assertEquals("https://example.com/apple-pie", posted().text("description"))
    }

    @Test fun `choices made before there is a text survive too`() {
        rig.server.lists = listOf("Home")
        runBlocking { rig.repo.refresh() }
        rig.server.requests.clear()
        val controller = build()
        controller.get().step(R.id.step_list)
        choose(1)
        controller.recreate()
        controller.get().type("Buy bread")
        controller.get().send()
        await("the task") { creations() == 1 }
        assertEquals("Home", posted().text("list"))
    }

    @Test fun `a window that closes while its task is being kept leaves no draft of it`() {
        val controller = build()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        controller.get().type("Buy bread")
        controller.get().send()
        await("the task on its way") { creations() == 1 }
        controller.pause().stop().destroy()
        assertTrue("until it is certain, the text is kept", Prefs.quickDraft(app).contains("Buy bread"))
        hold.countDown()
        await("the draft to go") { Prefs.quickDraft(app).isEmpty() }
        assertEquals(listOf("Buy bread"), titles())
    }

    @Test fun `a window that is made again while its task is being kept does not offer the task once more`() {
        val controller = build()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        controller.get().type("Buy bread")
        controller.get().send()
        await("the task on its way") { creations() == 1 }
        controller.recreate()
        val again = controller.get()
        again.send()
        hold.countDown()
        await("the new window to close") { again.isFinishing }
        assertEquals("", Prefs.quickDraft(app))
        assertEquals(1, creations())
        assertEquals(listOf("Buy bread"), titles())
    }

    // ---------- the week grid ("Remind me…") ----------

    private fun agendaAsked() = rig.server.lines().count { it == "POST /api/calendar/refresh" }

    /** The appointment of these tests: tomorrow from 10:00 to 11:00, on the phone's clock. */
    private val meeting: LocalDateTime = LocalDate.now().plusDays(1).atTime(10, 0)

    private fun utc(at: LocalDateTime): String = at.atZone(ZoneId.systemDefault()).toInstant().toString()

    private fun withCalendars() {
        rig.server.calendars = true
        rig.server.answers["POST /api/calendar/refresh"] = HttpResponse(
            200,
            """{"feeds":[{"id":"work","name":"Work","color":null,"info":false}],"events":[{"feed":"work","title":"Project review","start":"${utc(meeting)}","end":"${utc(meeting.plusHours(1))}","allDay":false,"free":false}],"freeTitles":[]}""",
        )
        runBlocking { rig.repo.refresh() }
        rig.server.requests.clear()
    }

    private fun composed(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + ((view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { composed(g.getChildAt(it)) } } ?: emptyList())

    /** What the grid says, by what can be tapped; empty while it is closed. */
    private fun grid(): Map<String, SemanticsNode> {
        Snapshot.sendApplyNotifications()
        frame += 16_000_000
        frames.sendFrame(frame)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        return WindowInspector.getGlobalWindowViews().flatMap(::composed)
            .onEach { it.measureAndLayoutForTest() }
            .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
            .filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
            .associateBy { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() }
    }

    private val gridOpen: Boolean get() = "Other date…" in grid()

    private fun tapInGrid(name: String) {
        await("\"$name\" in the grid") { name in grid() }
        checkNotNull(grid().getValue(name).config[SemanticsActions.OnClick].action).invoke()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `Remind me opens the week grid with the appointments, and a tap in it is the reminder of the task`() {
        withCalendars()
        val window = open()
        await("the appointments") { agendaAsked() == 1 }
        window.type("Buy bread")
        window.findViewById<View>(R.id.more_toggle).performClick()
        window.step(R.id.step_when)
        await("the appointment in the grid") { "tomorrow 10:30, during Project review" in grid() }
        tapInGrid("tomorrow 12:30")
        await("the grid to close") { !gridOpen }
        window.send()
        await("the task") { creations() == 1 }
        assertEquals(meeting.toLocalDate().atTime(12, 30).atZone(ZoneId.systemDefault()).toInstant(), Instant.parse(posted().text("remind_at")!!))
    }

    @Test fun `the grid opens at the reminder there is, and Clear takes it away`() {
        val window = open(Intent().putExtra(QuickAddActivity.EXTRA_VIEW, WidgetFilter.TODAY))
        window.type("Call Sam")
        window.findViewById<View>(R.id.remind_text).performClick()
        tapInGrid("Clear")
        await("the grid to close") { !gridOpen }
        window.send()
        await("the task") { creations() == 1 }
        assertNull(posted().text("remind_at"))
    }

    /** Drawing the grid for the first time keeps the app busy for a moment: a keyboard asked to go only then stays over it. */
    @Test fun `the keyboard goes before the grid comes, and is back after it`() {
        val window = open()
        val keyboard = app.getSystemService(InputMethodManager::class.java)
        fun shown() = shadowOf(keyboard).isSoftInputVisible
        fun tellWindow() {
            val ime = WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), shown()).build()
            window.findViewById<View>(R.id.scrim).dispatchApplyWindowInsets(ime)
        }
        keyboard.showSoftInput(window.findViewById(R.id.title), 0)
        tellWindow()
        window.findViewById<View>(R.id.step_when).findViewById<View>(R.id.step_text).performClick()
        assertFalse("at the tap", shown())
        await("the grid") { gridOpen }
        tellWindow()
        tapInGrid("Close")
        await("the grid to close") { !gridOpen }
        window.onWindowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("to go on typing", shown())

        // Put away before: then it stays away.
        keyboard.hideSoftInputFromWindow(window.findViewById<View>(R.id.title).windowToken, 0)
        tellWindow()
        window.step(R.id.step_when)
        await("the grid") { gridOpen }
        tapInGrid("Close")
        await("the grid to close") { !gridOpen }
        window.onWindowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("it was not there", shown())
    }

    @Test fun `the grid stays open when Android makes the window again`() {
        withCalendars()
        val controller = build()
        controller.get().type("Buy bread")
        controller.get().step(R.id.step_when)
        await("the grid") { gridOpen }
        controller.recreate()
        await("the grid again") { gridOpen }
        tapInGrid("tomorrow 12:30")
        controller.get().send()
        await("the task") { creations() == 1 }
        assertEquals(meeting.toLocalDate().atTime(12, 30).atZone(ZoneId.systemDefault()).toInstant(), Instant.parse(posted().text("remind_at")!!))
    }

    @Test fun `the grid closes with its window, and when somebody else logs in`() {
        withCalendars()
        val first = build()
        first.get().step(R.id.step_when)
        await("the grid") { gridOpen }
        first.pause().stop().destroy()
        await("the grid to go with its window") { !gridOpen }

        val window = open()
        window.step(R.id.step_when)
        await("the grid") { gridOpen }
        rig.server.key = "tick_alex"
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\",\"calendarFeeds\":true};\n")
        assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } is LoginResult.Ok)
        await("the grid of the one before to close") { !gridOpen }
    }

    /** Android paints its own black strips behind the bars unless the window says it draws there itself. */
    @Test fun `the grid itself lies under the clock and the buttons of the phone, no black strips`() {
        val window = open()
        // From the theme: a window on Android 15 and later is always clear there.
        @Suppress("DEPRECATION")
        val bar = window.obtainStyledAttributes(intArrayOf(android.R.attr.navigationBarColor))
        assertEquals("nor under Quick add itself, while the keyboard goes", window.getColor(R.color.widget_bg), bar.getColor(0, Color.BLACK))
        bar.recycle()
        window.step(R.id.step_when)
        await("the grid") { gridOpen }
        val over = ShadowDialog.getLatestDialog().window!!
        assertTrue("draws behind the bars", over.attributes.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS != 0)
        @Suppress("DEPRECATION")
        assertEquals("the status bar and the navigation bar", listOf(Color.TRANSPARENT, Color.TRANSPARENT), listOf(over.statusBarColor, over.navigationBarColor))
        assertFalse("no veil of Android's own", over.isNavigationBarContrastEnforced)
        assertEquals("what is behind it does not go dark", 0, over.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        assertEquals("over the whole window", ViewGroup.LayoutParams.MATCH_PARENT to ViewGroup.LayoutParams.MATCH_PARENT, over.attributes.width to over.attributes.height)
    }

    @Test fun `on a Tick without calendars the server is not asked, and the grid is there`() {
        val window = open()
        window.step(R.id.step_when)
        await("the grid") { gridOpen }
        Thread.sleep(150)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, agendaAsked())
    }

    @Test fun `with the week grid switched off the server is not asked and the phone's own pickers open`() {
        withCalendars()
        app.getSharedPreferences("tick_features_user", Context.MODE_PRIVATE).edit().putBoolean(Features.AGENDAPICK, false).commit()
        val window = open()
        window.step(R.id.step_when)
        Thread.sleep(150)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, agendaAsked())
        assertFalse(gridOpen)
        assertTrue(ShadowDialog.getLatestDialog() is DatePickerDialog)
    }

    @Test fun `appointments that come after somebody else logged in are not kept`() {
        withCalendars()
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        open()
        await("the question") { agendaAsked() == 1 }
        rig.server.hold = null
        rig.server.key = "tick_alex"
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\",\"calendarFeeds\":true};\n")
        assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } is LoginResult.Ok)
        hold.countDown()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(runBlocking { rig.repo.calendars.state.first() }.events.isNullOrEmpty())
    }

    @Test fun `without a connection the appointments the phone has are in the grid`() {
        withCalendars()
        runBlocking { rig.repo.calendars.refresh() }
        rig.server.offline = true
        val window = open()
        window.step(R.id.step_when)
        await("the appointment in the grid") { "tomorrow 10:30, during Project review" in grid() }
    }

    // ---------- the hook for speaking tasks ----------

    @Test fun `the microphone stays hidden without the hook for speaking tasks`() {
        val window = open()
        assertEquals(View.GONE, window.findViewById<View>(R.id.voice).visibility)
    }

    @Test fun `the hook gets the button and the window, and hears when it pauses and closes`() {
        val heard = ArrayList<String>()
        var host: QuickAddActivity.VoiceHost? = null
        QuickAddActivity.voice = object : QuickAddActivity.Voice {
            override fun attach(window: Activity, button: View?, h: QuickAddActivity.VoiceHost) {
                heard += "attach"
                assertSame(window.findViewById<View>(R.id.voice), button)
                button!!.visibility = View.VISIBLE
                host = h
            }

            override fun start(window: Activity) = Unit
            override fun onMicrophone(window: Activity, granted: Boolean) = Unit

            override fun pause(window: Activity) {
                heard += "pause"
            }

            override fun onPermission(window: Activity, code: Int, results: IntArray): Boolean {
                heard += "permission $code"
                return code == 9
            }

            override fun release(window: Activity) {
                heard += "release"
            }
        }
        val controller = Robolectric.buildActivity(QuickAddActivity::class.java, Intent().putExtra(QuickAddActivity.EXTRA_VIEW, "Home"))
        val window = controller.setup().get()
        assertEquals(View.VISIBLE, window.findViewById<View>(R.id.voice).visibility)
        assertNotNull(host)
        assertEquals("spoken tasks without a list of their own go to the list of the window", "Home", host!!.fallbackList())

        host!!.status("Listening…", false)
        assertEquals("Listening…", window.statusText())
        window.onRequestPermissionsResult(9, arrayOf("android.permission.RECORD_AUDIO"), intArrayOf(0))
        host!!.added("2 added")
        assertTrue("the window closes after speaking, unless Add another one is on", window.isFinishing)
        controller.pause().stop().destroy()
        assertEquals(listOf("attach", "permission 9", "pause", "release"), heard)
    }
}
