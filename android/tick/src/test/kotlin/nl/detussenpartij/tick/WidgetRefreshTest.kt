package nl.detussenpartij.tick

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpResponse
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** The refresh of the widget ([WidgetRefresh]): the button with its toasts, a server that is slow, and the alarm. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetRefreshTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rig = LegacyRig()
    private val slow = CountDownLatch(1)

    @Before fun setUp() {
        LegacyTasks.override = rig.tasks
        WidgetDraw.holdMs = 0
        ShadowToast.reset()
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
    }

    @After fun tearDown() {
        slow.countDown()
        until("the refresh of this test is over") { !WidgetRefresh.busy }
        WidgetRefresh.reset()
        WidgetDraw.reset()
        LegacyWidget.unwatch()
        LegacyTasks.override = null
    }

    /** Lets the main thread do its work until [done] (at most five seconds). */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            assertTrue(what, System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** The button in the widget, and how long the main thread was busy with it. */
    private fun tap(): Long {
        val start = System.currentTimeMillis()
        TaskWidgetProvider().onReceive(app, TaskWidgetProvider.manualRefresh(app))
        shadowOf(Looper.getMainLooper()).idle()
        return System.currentTimeMillis() - start
    }

    private fun toasts(text: Int) = ShadowToast.shownToastCount().let { all -> if (ShadowToast.showedToast(app.getString(text))) all else 0 }

    private fun jobs(): List<JobInfo> = app.getSystemService(JobScheduler::class.java).allPendingJobs.filter { it.service.className == WidgetRefreshJob::class.java.name }

    @Test fun `a slow server does not hold the main thread`() {
        rig.server.hold = slow
        val took = tap()
        assertTrue("the main thread was held for $took ms", took < 2_000)
        assertEquals(app.getString(R.string.nat_widget_refreshing), ShadowToast.getTextOfLatestToast())
        until("the server is asked meanwhile") { rig.server.requests.isNotEmpty() }
        slow.countDown()
        until("then it says how it went") { toasts(R.string.nat_widget_refreshed) > 0 }
    }

    @Test fun `an answer in time is told at once and leaves no job`() {
        tap()
        until("the outcome") { toasts(R.string.nat_widget_refreshed) > 0 }
        until("over") { !WidgetRefresh.busy }
        assertEquals(emptyList<JobInfo>(), jobs())
        assertEquals("busy, and the outcome", 2, ShadowToast.shownToastCount())
    }

    /** Android's own home screen may keep back what comes in the second after a tap, until the next drawing. */
    @Test fun `after a quick answer the widget is drawn once more when the home screen lets go, before the broadcast ends`() {
        WidgetDraw.reset()
        val own = WidgetDraw.thread
        val drawings = CopyOnWriteArrayList<Long>()
        WidgetDraw.thread = Executor { work ->
            own.execute {
                drawings += System.currentTimeMillis()
                work.run()
            }
        }
        try {
            val ended = AtomicInteger()
            val tapped = System.currentTimeMillis()
            WidgetRefresh.byUser(app) { ended.incrementAndGet() }
            until("the broadcast ends") { ended.get() == 1 }
            val after = drawings.map { it - tapped }
            assertTrue("drawn at once, for who has another home screen: $after", after.first() < 1_000)
            assertTrue("and again after that second: $after", after.last() >= 1_000)
        } finally {
            WidgetDraw.thread = own
        }
    }

    @Test fun `without a connection it says so`() {
        rig.server.offline = true
        tap()
        until("the outcome") { ShadowToast.shownToastCount() == 2 }
        assertEquals(TaskListService.Factory.syncError(app, rig.tasks.widget(rig.now)), ShadowToast.getTextOfLatestToast())
        assertFalse(ShadowToast.showedToast(app.getString(R.string.nat_widget_refreshed)))
    }

    @Test fun `when it takes too long a job keeps the app going, and the outcome comes once`() {
        WidgetRefresh.waitMs = 50
        rig.server.hold = slow
        val ended = AtomicInteger()
        WidgetRefresh.byUser(app) { ended.incrementAndGet() }
        until("handed over, and the broadcast ends") { jobs().isNotEmpty() && ended.get() == 1 }
        val job = jobs().single()
        assertEquals(WidgetRefreshJob.ID, job.id)
        assertTrue("at once, and Android does not freeze the app meanwhile", job.isExpedited)

        val service = Robolectric.setupService(WidgetRefreshJob::class.java)
        assertTrue("still working", service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
        Thread.sleep(100)
        assertFalse(shadowOf(service).isJobFinished)
        slow.countDown()
        until("the job ends with the refresh") { shadowOf(service).isJobFinished }
        assertFalse(shadowOf(service).isRescheduleNeeded)
        assertEquals("busy, and the outcome", 2, ShadowToast.shownToastCount())
        assertEquals("one refresh, not one by the button and one by the job", 1, rig.server.lines().count { it == "GET /api/lists" })
    }

    @Test fun `a job in a process that knows of no refresh does it itself`() {
        val service = Robolectric.setupService(WidgetRefreshJob::class.java)
        assertTrue(service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
        until("done") { shadowOf(service).isJobFinished }
        assertEquals(app.getString(R.string.nat_widget_refreshed), ShadowToast.getTextOfLatestToast())
        assertEquals(1, rig.server.lines().count { it == "GET /api/lists" })
    }

    @Test fun `tapping again while it refreshes does not start another`() {
        rig.server.hold = slow
        tap()
        until("the first is on its way") { rig.server.requests.isNotEmpty() }
        tap()
        tap()
        slow.countDown()
        until("over") { !WidgetRefresh.busy }
        assertEquals(1, rig.server.lines().count { it == "GET /api/lists" })
        assertEquals("three times busy, one outcome", 4, ShadowToast.shownToastCount())
    }

    @Test fun `a refresh of the login before says nothing, and the next person's button starts one of its own`() {
        rig.server.hold = slow
        tap()
        until("the first is on its way") { rig.server.requests.isNotEmpty() }
        WidgetRefresh.byUser(app) {}
        val first = checkNotNull(WidgetRefresh.going)
        rig.server.hold = null
        rig.server.key = "tick_alex"
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"userId\":\"u2\",\"userName\":\"Alex\"};\n")
        assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex") } is LoginResult.Ok)
        ShadowToast.reset()
        rig.server.requests.clear()
        tap()
        until("Alex hears how it went") { ShadowToast.showedToast(app.getString(R.string.nat_widget_refreshed)) }
        slow.countDown()
        until("the first is over too") { first.over.count == 0L }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("busy, and one outcome: that of Alex", 2, ShadowToast.shownToastCount())
        assertTrue(rig.server.requests.all { it.headers["Authorization"] == "Bearer tick_alex" })
    }

    @Test fun `the alarm refreshes without a word, and lets go of the system in time`() {
        val before = rig.server.requests.size
        TaskWidgetProvider().onReceive(app, Intent(app, TaskWidgetProvider::class.java).setAction(TaskWidgetProvider.ACTION_REFRESH))
        shadowOf(Looper.getMainLooper()).idle()
        until("the server is asked") { rig.server.requests.size > before }
        assertEquals(0, ShadowToast.shownToastCount())

        WidgetRefresh.waitMs = 50
        rig.server.hold = slow
        val ended = AtomicInteger()
        WidgetRefresh.quietly(app, true) { ended.incrementAndGet() }
        until("the broadcast ends, though the server has not answered") { ended.get() == 1 }
        assertEquals("nobody waits for the outcome of an alarm", emptyList<JobInfo>(), jobs())
    }

    @Test fun `a failure of the server is told too`() {
        rig.server.answers["GET /api/tasks"] = HttpResponse(500, "")
        tap()
        until("the outcome") { ShadowToast.shownToastCount() == 2 }
        assertFalse(ShadowToast.showedToast(app.getString(R.string.nat_widget_refreshed)))
    }
}
