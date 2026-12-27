package nl.detussenpartij.tick.core.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.Context
import android.content.pm.PackageManager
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** What goes on after a tap ([Aftermath]): a broadcast that ends in time, and a job that keeps the app awake. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AftermathTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val ended = AtomicInteger()
    private val busy = CountDownLatch(1)

    @Before fun setUp() = Aftermath.reset()

    @After fun tearDown() {
        busy.countDown()
        Aftermath.resume.clear()
        Aftermath.reset()
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    private fun jobs(): List<JobInfo> = context.getSystemService(JobScheduler::class.java).allPendingJobs
    private fun params(): JobParameters = Shadow.newInstanceOf(JobParameters::class.java)

    @Test fun `quick work ends the broadcast itself and asks for no job`() {
        Aftermath.receive(context, { ended.incrementAndGet() }) {}
        until("the broadcast ends") { ended.get() == 1 }
        assertEquals(emptyList<JobInfo>(), jobs())
    }

    @Test fun `work that fails ends the broadcast too`() {
        Aftermath.receive(context, { ended.incrementAndGet() }) { throw IllegalStateException("no") }
        until("the broadcast ends") { ended.get() == 1 }
    }

    @Test fun `slow work keeps the broadcast until the job is there, and the job until it is over`() {
        Aftermath.receive(context, { ended.incrementAndGet() }) { busy.await() }
        until("the job is asked for") { jobs().isNotEmpty() }
        val job = jobs().single()
        assertEquals(104, job.id)
        assertTrue(job.isExpedited)
        assertEquals("nothing to wait for, also without a network", null, job.requiredNetwork)
        assertEquals("comes back soon after the process was ended", 10_000L, job.initialBackoffMillis)
        Thread.sleep(100)
        assertEquals("nothing else keeps the app awake yet", 0, ended.get())

        val service = Robolectric.setupService(AftermathJob::class.java)
        assertTrue(service.onStartJob(params()))
        until("now the next broadcast can come") { ended.get() == 1 }
        assertFalse(shadowOf(service).isJobFinished)
        busy.countDown()
        until("over") { shadowOf(service).isJobFinished }
        assertFalse(shadowOf(service).isRescheduleNeeded)
        assertEquals("once", 1, ended.get())
    }

    @Test fun `one job for all that goes on, until the last is over`() {
        val first = Aftermath.hold(context)
        val service = Robolectric.setupService(AftermathJob::class.java)
        assertTrue(service.onStartJob(params()))
        var carried = false
        val second = Aftermath.hold(context) { carried = true }
        assertTrue("the job is there already", carried)
        first.end()
        assertFalse(shadowOf(service).isJobFinished)
        second.end()
        assertTrue(shadowOf(service).isJobFinished)
        first.end()
        // The next one has a job of its own.
        context.getSystemService(JobScheduler::class.java).cancelAll()
        Aftermath.hold(context)
        assertEquals(1, jobs().size)
    }

    @Test fun `a job that comes when all is over goes at once`() {
        Aftermath.hold(context).end()
        assertFalse(Robolectric.setupService(AftermathJob::class.java).onStartJob(params()))
    }

    @Test fun `in a new process the job does what was left, once`() {
        val left = AtomicInteger()
        Aftermath.resume += { left.incrementAndGet() }
        val service = Robolectric.setupService(AftermathJob::class.java)
        assertTrue(service.onStartJob(params()))
        until("done") { shadowOf(service).isJobFinished }
        assertFalse(Robolectric.setupService(AftermathJob::class.java).onStartJob(params()))
        assertEquals(1, left.get())
    }

    @Test fun `when the system wants the job back it comes again for what is left`() {
        val held = Aftermath.hold(context)
        val service = Robolectric.setupService(AftermathJob::class.java)
        val params = params()
        service.onStartJob(params)
        assertFalse("another one", service.onStopJob(params()))
        assertTrue(service.onStopJob(params))
        held.end()
        assertFalse("it is not that job's any more", shadowOf(service).isJobFinished)
    }

    @Test fun `the manifest declares the service, for the system alone`() {
        val service = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SERVICES).services!!.single { it.name == AftermathJob::class.java.name }
        assertFalse(service.exported)
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
    }
}
