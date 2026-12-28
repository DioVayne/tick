package nl.detussenpartij.tick

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.PowerManager
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sync.Aftermath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowJobScheduler
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.atomic.AtomicInteger

/**
 * The widget with battery saver on: Android closes the network of an app in the background, except while a job runs that
 * asks for it. `offline` of the fake server is that closed network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetSaverTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rig = LegacyRig()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before fun setUp() {
        rig.now = System.currentTimeMillis()
        LegacyTasks.override = rig.tasks
        WidgetDraw.holdMs = 0
        // Long: a test plays Android's part and brings the job, or shows that it is not waited for.
        WidgetRefresh.openMs = 60_000
        ShadowToast.reset()
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        rig.server.put(serverTask("a"), serverTask("b"))
        runBlocking { rig.repo.refresh() }
    }

    @After fun tearDown() {
        until("the refresh of this test is over") { !WidgetRefresh.busy }
        // What still goes on after a tap or a refresh would find another server once the fakes are gone.
        rig.end()
        saver(false)
        WidgetRefresh.reset()
        WidgetDraw.reset()
        Aftermath.reset()
        LegacyWidget.unwatch()
        LegacyTasks.override = null
    }

    private fun until(what: String, ms: Long = 10_000, done: () -> Boolean) = waitFor(what, ms, done)

    private fun saver(on: Boolean) = shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(on)

    /** What follows a tick at [tapped], waited for. */
    private fun after(tapped: Long) {
        Aftermath.reset()
        WidgetAfter.tick(app, tapped)
        until("what follows the tick is over") { scheduler.getPendingJob(Aftermath.AGAIN) == null }
    }

    // ---------- the line on top ----------

    @Test fun `a tick that was sent needs no other round, and gets no line that there is no connection`() {
        val tapped = System.currentTimeMillis() - UndoPlan.UNDO_WINDOW_MS
        rig.now = System.currentTimeMillis()
        assertTrue(rig.tasks.done("a"))
        val lines = rig.server.lines()
        assertTrue("the list came along with the tick: $lines", lines.lastIndexOf("GET /api/tasks") > lines.indexOf("PATCH /api/tasks/a"))
        rig.server.offline = true // the job that sent it is over
        rig.server.requests.clear()
        after(tapped)
        assertEquals("nothing is left to ask", emptyList<String>(), rig.server.lines())
        assertFalse(rig.tasks.widget(rig.now).error)
    }

    @Test fun `a tick that still waits is tried again, and said`() {
        rig.server.offline = true
        rig.now = System.currentTimeMillis()
        assertTrue(rig.tasks.done("a"))
        rig.server.requests.clear()
        after(System.currentTimeMillis() - UndoPlan.UNDO_WINDOW_MS)
        assertTrue(rig.server.lines().isNotEmpty())
        val w = rig.tasks.widget(rig.now)
        assertEquals(1, w.waiting)
        assertTrue(w.offline)
    }

    @Test fun `a tick whose list did not come is followed by a round`() {
        rig.now = System.currentTimeMillis()
        rig.server.answers["GET /api/tasks"] = HttpResponse(500, "")
        assertTrue(rig.tasks.done("a"))
        rig.server.answers.clear()
        rig.server.requests.clear()
        after(System.currentTimeMillis() - UndoPlan.UNDO_WINDOW_MS)
        assertTrue("GET /api/tasks" in rig.server.lines())
        assertFalse(rig.tasks.widget(rig.now).error)
    }

    /** The alarm of the widget comes every five minutes, and with battery saver on it has no network. */
    @Test fun `a round nobody asked for does not call a fresh list offline, a list without news for long does`() {
        rig.server.offline = true
        assertFalse(rig.tasks.sync())
        assertFalse(rig.tasks.widget(rig.now).error)
        assertFalse(rig.tasks.widget(rig.now + WidgetStatus.STALE_MS).offline)
        val later = rig.tasks.widget(rig.now + WidgetStatus.STALE_MS + 1)
        assertTrue(later.error)
        assertTrue(later.offline)
    }

    @Test fun `a refresh that failed is said until a round goes well`() {
        rig.server.offline = true
        assertFalse(rig.tasks.refresh())
        assertTrue(rig.tasks.widget(rig.now).offline)
        assertFalse(rig.tasks.sync())
        assertTrue("a next round that fails does not take it away", rig.tasks.widget(rig.now).offline)
        rig.server.offline = false
        assertTrue(rig.tasks.sync())
        assertFalse(rig.tasks.widget(rig.now).error)
        rig.server.offline = true
        assertFalse(rig.tasks.sync())
        assertFalse("and then it is over", rig.tasks.widget(rig.now).error)
    }

    @Test fun `a server that fails is said, also with a fresh list`() {
        rig.server.answers["GET /api/tasks"] = HttpResponse(500, "")
        assertFalse(rig.tasks.sync())
        assertTrue(rig.tasks.widget(rig.now).error)
    }

    // ---------- a server that says how long to wait ----------

    @Test fun `the widget's own rounds leave a server alone that asks for it, the refresh button does not`() {
        rig.server.answers["GET /api/tasks"] = HttpResponse(503, "", mapOf("retry-after" to listOf("120")))
        assertFalse(rig.tasks.sync())
        rig.server.answers.clear()
        rig.server.requests.clear()
        rig.now += 119_000
        assertFalse(rig.tasks.sync())
        rig.tasks.fresh(1_000)
        assertEquals(emptyList<String>(), rig.server.lines())
        assertTrue(rig.tasks.refresh())
    }

    // ---------- the refresh button ----------

    private fun job(): JobInfo? = scheduler.getPendingJob(WidgetRefreshJob.ID)

    private fun tap(): AtomicInteger = AtomicInteger().also { ended -> WidgetRefresh.byUser(app) { ended.incrementAndGet() } }

    @Test fun `with battery saver on the refresh button gets its network from a job`() {
        saver(true)
        rig.server.offline = true
        rig.server.requests.clear()
        val ended = tap()
        until("the job is asked for") { job() != null }
        assertTrue("at once", job()!!.isExpedited)
        assertNotNull("only then Android opens the network, since Android 15", job()!!.requiredNetwork)
        assertEquals("not asked before that: Android remembers for two seconds that it did not find the server", emptyList<String>(), rig.server.lines())

        rig.server.offline = false
        val service = Robolectric.setupService(WidgetRefreshJob::class.java)
        assertTrue(service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
        until("the job ends with the refresh") { shadowOf(service).isJobFinished }
        until("and the broadcast") { ended.get() == 1 }
        assertEquals(app.getString(R.string.nat_widget_refreshed), ShadowToast.getTextOfLatestToast())
        assertEquals("busy, and the outcome", 2, ShadowToast.shownToastCount())
        assertEquals(1, rig.server.lines().count { it == "GET /api/lists" })
    }

    /** A job that waits for a network says nothing: without one it does not start. */
    @Test fun `with battery saver on and no network at all the button says so quickly, and leaves no job`() {
        assertTrue("quickly", WidgetRefresh.OPEN_MS <= 2_000)
        WidgetRefresh.openMs = 100
        saver(true)
        rig.server.offline = true
        tap()
        until("the outcome") { ShadowToast.shownToastCount() == 2 }
        assertEquals(TaskListService.Factory.syncError(app, rig.tasks.widget(System.currentTimeMillis())), ShadowToast.getTextOfLatestToast())
        until("over") { !WidgetRefresh.busy }
        assertEquals("else it would refresh much later, when nobody waits for it", null, job())
    }

    @Test fun `with battery saver on and no time left for expedited jobs it tries as it is`() {
        saver(true)
        (shadowOf(scheduler) as ShadowJobScheduler.ShadowJobSchedulerImpl).failExpeditedJob(true)
        tap()
        until("the outcome, without waiting for a job") { ShadowToast.shownToastCount() == 2 }
        assertEquals(app.getString(R.string.nat_widget_refreshed), ShadowToast.getTextOfLatestToast())
        assertEquals(null, job())
    }

    @Test fun `a phone where the app may always use the network needs no job`() {
        saver(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        tap()
        until("the outcome, without waiting for a job") { ShadowToast.shownToastCount() == 2 }
        assertEquals(app.getString(R.string.nat_widget_refreshed), ShadowToast.getTextOfLatestToast())
        assertEquals(null, job())
    }

    /**
     * A refresh that is over still draws once more, a second after the tap, and [Aftermath] keeps the app awake for that.
     * That went on in the next test, which has an app of its own: work of both was over last in the old app, so the job
     * that comes back was called off there and stayed in the new one ("a tick that still waits" then waited in vain).
     */
    @Test fun `what follows a refresh is over before the next test begins`() {
        WidgetDraw.holdMs = Aftermath.BRIEF_MS + 300 // long enough to ask for the jobs
        val ended = tap()
        until("the refresh is over") { !WidgetRefresh.busy }
        widgetAtRest { until("at rest", done = it) }
        assertEquals(1, ended.get())
        assertEquals("called off in the app it was asked for", null, scheduler.getPendingJob(Aftermath.AGAIN))
    }

    @Test fun `a server that takes long keeps that one job, also after the time for the broadcast`() {
        saver(true)
        WidgetRefresh.waitMs = 100
        val slow = java.util.concurrent.CountDownLatch(1)
        rig.server.hold = slow
        try {
            val ended = tap()
            until("the job is asked for") { job() != null }
            val asked = job()
            val service = Robolectric.setupService(WidgetRefreshJob::class.java)
            assertTrue(service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
            until("the broadcast ends") { ended.get() == 1 }
            assertTrue("planning it again would stop the one that runs", asked === job())
            slow.countDown()
            until("the job ends with the refresh") { shadowOf(service).isJobFinished }
            assertEquals(2, ShadowToast.shownToastCount())
        } finally {
            slow.countDown()
        }
    }
}
