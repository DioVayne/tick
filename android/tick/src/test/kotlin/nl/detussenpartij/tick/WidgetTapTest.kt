package nl.detussenpartij.tick

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.core.sync.AftermathJob
import nl.detussenpartij.tick.core.sync.SyncEngine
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
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Taps in the widget that come quickly after each other. Android gives an app its broadcasts one at a time: as long as
 * the one of a tick stayed open for the time Undo shows, the tap on Undo and the next tick waited for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetTapTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rig = LegacyRig()

    /** What `TickCore` hangs on [Aftermath.resume]: send what waits. */
    private val sends: (Context) -> Unit = { runBlocking { rig.engine.sendWaiting() } }

    @Before fun setUp() {
        LegacyTasks.override = rig.tasks
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        rig.server.put(serverTask("a"), serverTask("b"))
        runBlocking { rig.repo.refresh() }
    }

    @After fun tearDown() {
        // First of all: what still goes on would find another server, or ask for a job after this.
        rig.end()
        Aftermath.resume -= sends
        Aftermath.reset()
        LegacyWidget.unwatch()
        LegacyTasks.override = null
    }

    private fun until(what: String, ms: Long = 5_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!done()) {
            if (System.currentTimeMillis() >= end) throw AssertionError("not in time: $what" + atWork())
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun open(): Set<String> = JSONArray(rig.tasks.cache()).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") }.toSet() }

    /** Sends [intent] as a broadcast and gives how long Android had to wait before the next one could come. */
    private fun held(intent: Intent): Long {
        val receiver = ActionReceiver()
        app.registerReceiver(receiver, IntentFilter(intent.action), Context.RECEIVER_NOT_EXPORTED)
        try {
            val start = System.currentTimeMillis()
            app.sendBroadcast(intent)
            shadowOf(Looper.getMainLooper()).idle()
            val broadcast = shadowOf(shadowOf(receiver).originalPendingResult).future
            until("the broadcast ends", 10_000) { broadcast.isDone }
            return System.currentTimeMillis() - start
        } finally {
            app.unregisterReceiver(receiver)
        }
    }

    /** A tap in the list of the widget. */
    private fun tap(id: String?, action: String? = null, tickedAt: Long = 0) {
        val intent = Intent(app, WidgetClickActivity::class.java).putExtra(ActionReceiver.EXTRA_ID, id)
        if (action != null) intent.putExtra(WidgetClickActivity.EXTRA_ACTION, action).putExtra(ActionReceiver.EXTRA_TICKED_AT, tickedAt)
        Robolectric.buildActivity(WidgetClickActivity::class.java, intent).create()
    }

    @Test fun `the broadcast of a tick ends long before the time for Undo is over`() {
        val ms = held(Intent(ActionReceiver.ACTION_DONE).putExtra(ActionReceiver.EXTRA_ID, "a"))
        assertTrue("the next tap waited $ms ms", ms < 1_000)
        assertEquals(setOf("b"), open())
        assertTrue("and its row still shows Undo", Prefs.pending(app).has("a"))
    }

    @Test fun `the broadcast of an undo does not wait for the second drawing`() {
        ActionReceiver.tick(app, "a", System.currentTimeMillis(), null)
        val ms = held(Intent(ActionReceiver.ACTION_UNDO).putExtra(ActionReceiver.EXTRA_ID, "a"))
        assertTrue("the next tap waited $ms ms", ms < 1_000)
        assertEquals(setOf("a", "b"), open())
    }

    @Test fun `a tap in the widget does not stand in line behind the broadcasts of the app`() {
        tap("a")
        until("ticked") { "a" !in open() }
        tap("a", WidgetClickActivity.ACTION_UNDO, Prefs.pending(app).getLong("a"))
        until("open again") { "a" in open() }
        tap("b")
        until("the other one ticked") { "b" !in open() }
        val refreshes = rig.server.lines().count { it == "GET /api/lists" }
        tap(null, WidgetClickActivity.ACTION_RETRY)
        until("refreshed") { rig.server.lines().count { it == "GET /api/lists" } > refreshes }
        assertEquals("nothing went as a broadcast", emptyList<String>(), shadowOf(app).broadcastIntents.map { it.action })
        assertEquals(false, rig.server.task("a")!!.flag("done"))
        assertEquals(true, rig.server.task("b")!!.flag("done"))
    }

    @Test fun `what follows a tick does nothing any more when somebody else has logged in meanwhile`() {
        val drawn = AtomicInteger()
        val own = WidgetDraw.thread
        tap("a")
        until("ticked, and the server knows") { rig.server.task("a")!!.flag("done") == true }
        rig.server.key = "tick_alex"
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
        assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } is LoginResult.Ok)
        // What the phone keeps for Alex, with a tick that is too old to be held: what follows Sam's tick would clear it.
        Prefs.wipeAccountData(app, false)
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("pending", "{\"z\":1}").commit()
        Thread.sleep(300)
        rig.server.requests.clear()
        WidgetDraw.thread = Executor { drawn.incrementAndGet(); own.execute(it) }
        try {
            Thread.sleep(UndoPlan.UNDO_WINDOW_MS + 500)
        } finally {
            WidgetDraw.thread = own
        }
        assertEquals("nothing is asked or sent with the key of Sam", emptyList<String>(), rig.server.requests.filter { it.headers["Authorization"] != "Bearer tick_alex" }.map { it.url })
        assertEquals("nothing is drawn", 0, drawn.get())
        assertEquals("nothing of Alex is touched", "{\"z\":1}", Prefs.pending(app).toString())
    }

    private fun jobs(): List<JobInfo> = app.getSystemService(JobScheduler::class.java).allPendingJobs.filter { it.id == Aftermath.ID }

    @Test fun `a job keeps the app awake until the row has left, also when more tasks are ticked meanwhile`() {
        tap("a")
        until("asked for the job") { jobs().isNotEmpty() }
        assertTrue("at once, and Android does not freeze the app meanwhile", jobs().single().isExpedited)
        val service = Robolectric.setupService(AftermathJob::class.java)
        assertTrue("something goes on", service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
        Thread.sleep(1_000)
        tap("b")
        until("the first row has left", 10_000) { !Prefs.pending(app).has("a") && Prefs.pending(app).has("b") }
        assertFalse("the second still shows Undo", shadowOf(service).isJobFinished)
        until("the second has left too, and the job is over", 10_000) { shadowOf(service).isJobFinished }
        assertEquals(0, Prefs.pending(app).length())
        assertFalse(shadowOf(service).isRescheduleNeeded)
    }

    /** The process is ended in the time for Undo: nothing of what ran in it is there any more, only what was kept. */
    private fun ended() {
        WidgetAfter.reset()
        Aftermath.reset()
        rig.now += SyncEngine.BACKOFF_MS // a new process does not hold back after a failure of the last one
    }

    @Test fun `a tick is not lost when Android ends the app in the time for Undo, and the row does not stay`() {
        LegacyWidget.install()
        rig.server.offline = true
        tap("a")
        until("kept, and the job that sends it is asked for") { "a" !in open() && rig.flushes > 0 }
        ended()
        assertTrue("the row still shows Undo in the next process", Prefs.pending(app).has("a"))

        // Android starts the job again, in a new process.
        val service = Robolectric.setupService(AftermathJob::class.java)
        assertTrue(service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
        until("the row has left", 10_000) { shadowOf(service).isJobFinished }
        assertEquals(0, Prefs.pending(app).length())
        assertEquals("still ticked", setOf("b"), open())
        rig.server.offline = false
        rig.server.requests.clear()
        assertTrue(rig.tasks.refresh())
        assertTrue(rig.tasks.refresh())
        assertEquals("on the server once", 1, rig.server.writes().size)
        assertEquals(true, rig.server.task("a")!!.flag("done"))
    }

    /** The job with a time ([Aftermath]): the one Android starts by itself, also when nothing else happens on the phone. */
    private fun again(): JobInfo? = app.getSystemService(JobScheduler::class.java).getPendingJob(105)

    /** Android starts job [id], in a new process. */
    private fun start(id: Int): Pair<AftermathJob, Boolean> {
        val service = Robolectric.setupService(AftermathJob::class.java)
        val params = Shadow.newInstanceOf(JobParameters::class.java)
        ReflectionHelpers.setField(params, "jobId", id)
        return service to service.onStartJob(params)
    }

    @Test fun `a job with a time comes back for a tick when Android ends the app, sends it and takes the row away`() {
        LegacyWidget.install()
        Aftermath.resume += sends
        rig.server.offline = true
        tap("a")
        until("the job is planned") { again() != null }
        val job = again()!!
        assertEquals("not while the row still shows Undo, but soon", 10_000L, job.minLatencyMillis)
        assertEquals("and then for certain", 10_000L, job.maxExecutionDelayMillis)
        until("kept") { "a" !in open() }
        ended()
        rig.server.offline = false
        rig.server.requests.clear()

        val (service, busy) = start(105)
        assertTrue(busy)
        until("on the server, without anything else") { rig.server.task("a")!!.flag("done") == true }
        until("the row has left, and the job is over", 10_000) { shadowOf(service).isJobFinished }
        assertFalse(shadowOf(service).isRescheduleNeeded)
        assertEquals(0, Prefs.pending(app).length())
        assertEquals("once", 1, rig.server.writes().size)
    }

    @Test fun `the job with a time is gone when the row has left and the change is sent`() {
        tap("a")
        until("planned") { again() != null }
        Thread.sleep(1_000)
        assertTrue("as long as the row shows Undo", again() != null)
        until("gone", 10_000) { again() == null }
        assertEquals(0, Prefs.pending(app).length())
        assertEquals(true, rig.server.task("a")!!.flag("done"))
    }

    @Test fun `also without a widget the job with a time is there while a change of a notification is sent`() {
        val slow = CountDownLatch(1)
        rig.server.hold = slow
        val button = thread { rig.tasks.done("a") }
        try {
            until("the server has the request, and is slow") { rig.server.writes().size == 1 }
            assertTrue("Android may end the app now", again() != null)
        } finally {
            slow.countDown()
            button.join()
        }
        until("sent") { again() == null }
        assertEquals(true, rig.server.task("a")!!.flag("done"))
    }

    @Test fun `somebody else logged in before the job came back, nothing of the tick is sent or shown`() {
        LegacyWidget.install()
        Aftermath.resume += sends
        rig.server.offline = true
        tap("a")
        until("planned, and kept") { again() != null && "a" !in open() }
        ended()
        rig.server.offline = false
        rig.server.key = "tick_alex"
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
        assertFalse("the change of Sam is asked about first", runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } is LoginResult.Ok)
        assertTrue(runBlocking { rig.repo.loginAnyway(1) } is LoginResult.Ok)
        Prefs.wipeAccountData(app, false)
        rig.server.requests.clear()
        val (service, busy) = start(105)
        if (busy) until("over") { shadowOf(service).isJobFinished }
        assertEquals("nothing of Sam goes to the server", emptyList<String>(), rig.server.writes())
        assertEquals(false, rig.server.task("a")!!.flag("done"))
        assertEquals(0, Prefs.pending(app).length())
    }

    @Test fun `an undo is not lost when Android ends the app right after it`() {
        LegacyWidget.install()
        rig.server.offline = true
        tap("a")
        until("ticked") { "a" !in open() }
        tap("a", WidgetClickActivity.ACTION_UNDO, Prefs.pending(app).getLong("a"))
        until("open again") { "a" in open() && !Prefs.pending(app).has("a") }
        ended()
        val service = Robolectric.setupService(AftermathJob::class.java)
        service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java))
        until("over, with the line on top", 10_000) { shadowOf(service).isJobFinished }
        rig.server.offline = false
        assertTrue(rig.tasks.refresh())
        assertEquals(setOf("a", "b"), open())
        assertEquals(false, rig.server.task("a")!!.flag("done"))
    }

    @Test fun `tick, undo and tick again of one task ends ticked, and an old row undoes nothing more`() {
        tap("a")
        until("ticked") { "a" !in open() }
        val first = Prefs.pending(app).getLong("a")
        tap("a", WidgetClickActivity.ACTION_UNDO, first)
        until("open again") { "a" in open() }
        Thread.sleep(5)
        tap("a")
        until("ticked again") { "a" !in open() }
        // The home screen is slow and still shows the row of the first tick.
        tap("a", WidgetClickActivity.ACTION_UNDO, first)
        until("the second has left", 10_000) { !Prefs.pending(app).has("a") }
        tap("a", WidgetClickActivity.ACTION_UNDO, first)
        Thread.sleep(300)
        assertEquals(setOf("b"), open())
        assertEquals(true, rig.server.task("a")!!.flag("done"))
    }

    /** What the home screen shows as its rows: of a task the title, of the line on top its text. */
    private fun drawn(): List<String> {
        val widget = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(7) ?: return emptyList()
        if (widget.parent == null) AppWidgetHostView(app).addView(widget)
        val adapter = widget.findViewById<ListView>(R.id.list).adapter ?: return emptyList()
        return (0 until adapter.count).map { i ->
            val row = adapter.getView(i, null, FrameLayout(app))
            (row.findViewById<TextView>(R.id.title) ?: row.findViewById(R.id.status_text)).text.toString()
        }
    }

    @Test fun `without a connection the rows do not sink under a tap on Undo, and the line comes when the time is over`() {
        LegacyWidget.install()
        TaskWidgetProvider.updateAll(app)
        until("drawn") { drawn() == listOf("Task a", "Task b") }
        rig.server.offline = true
        tap("a")
        until("ticked") { "a" !in open() }
        val tapped = Prefs.pending(app).getLong("a")
        while (System.currentTimeMillis() < tapped + 3_000) {
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("Task a", "Task b"), drawn())
            Thread.sleep(50)
        }
        tap("a", WidgetClickActivity.ACTION_UNDO, tapped)
        until("open again") { "a" in open() }
        while (System.currentTimeMillis() < tapped + UndoPlan.UNDO_WINDOW_MS - 200) {
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("Task a", "Task b"), drawn())
            Thread.sleep(50)
        }
        until("the line, without anything else that happens") { drawn() == listOf(app.getString(R.string.nat_outbox_waiting_many, "2"), "Task a", "Task b") }
    }

    @Test fun `the line also comes when Android ends the app after an undo`() {
        LegacyWidget.install()
        TaskWidgetProvider.updateAll(app)
        until("drawn") { drawn() == listOf("Task a", "Task b") }
        rig.server.offline = true
        tap("a")
        until("ticked") { "a" !in open() }
        tap("a", WidgetClickActivity.ACTION_UNDO, Prefs.pending(app).getLong("a"))
        until("open again") { "a" in open() && !Prefs.pending(app).has("a") }
        ended()
        WidgetAfter.afterwards(app)
        until("the line") { drawn() == listOf(app.getString(R.string.nat_outbox_waiting_many, "2"), "Task a", "Task b") }
    }
}
