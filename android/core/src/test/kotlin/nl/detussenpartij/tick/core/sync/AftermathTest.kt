package nl.detussenpartij.tick.core.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.Context
import android.content.pm.PackageManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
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
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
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

    private val scheduler: JobScheduler get() = context.getSystemService(JobScheduler::class.java)
    private fun jobs(): List<JobInfo> = scheduler.allPendingJobs
    private fun again(): JobInfo? = scheduler.getPendingJob(105)
    private fun params(id: Int = 104): JobParameters = Shadow.newInstanceOf(JobParameters::class.java).also { ReflectionHelpers.setField(it, "jobId", id) }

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
        until("the job is asked for") { scheduler.getPendingJob(104) != null }
        val job = scheduler.getPendingJob(104)!!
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
        scheduler.cancelAll()
        Aftermath.hold(context)
        assertEquals(setOf(104, 105), jobs().map { it.id }.toSet())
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

    // ---------- the process is ended ----------

    @Test fun `a job with a time is there for as long as something goes on`() {
        val first = Aftermath.hold(context)
        val job = again()!!
        assertEquals(10_000L, job.minLatencyMillis)
        assertEquals("Android 16 starts only a job with a deadline by itself", 10_000L, job.maxExecutionDelayMillis)
        assertEquals("also without a connection", null, job.requiredNetwork)
        assertFalse(job.isPeriodic || job.isPersisted)
        val second = Aftermath.sending(context)
        first.end()
        assertNotNull(again())
        second.end()
        assertNull(again())
    }

    @Test fun `a change on its way asks for that job alone`() {
        val sending = Aftermath.sending(context)
        assertEquals(listOf(105), jobs().map { it.id })
        sending.end()
        assertEquals(emptyList<JobInfo>(), jobs())
    }

    @Test fun `it moves on with every next tap, but several things at once plan it once`() {
        Aftermath.hold(context)
        val job = again()
        Aftermath.sending(context)
        assertSame(job, again())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        Aftermath.sending(context)
        assertNotSame("again ten seconds from now", job, again())
    }

    /** The process is ended: nothing it knew is there, only the jobs. */
    private fun ended() = Aftermath.reset()

    @Test fun `after the process was ended the job does what was left, and is not planned while it runs`() {
        val left = CountDownLatch(1)
        Aftermath.resume += { left.await() }
        Aftermath.sending(context)
        ended()
        scheduler.cancel(105) // it starts
        val service = Robolectric.setupService(AftermathJob::class.java)
        assertTrue(service.onStartJob(params(105)))
        Aftermath.hold(context).end()
        Aftermath.sending(context).end()
        assertNull("planning it would stop it", again())
        assertFalse(shadowOf(service).isJobFinished)
        assertFalse("the other job has nothing to add", Robolectric.setupService(AftermathJob::class.java).onStartJob(params(104)))
        left.countDown()
        until("over") { shadowOf(service).isJobFinished }
        assertFalse(shadowOf(service).isRescheduleNeeded)
        assertNull("and does not come back", again())
    }

    @Test fun `a new process that gets something to do itself first does what was left, once`() {
        val left = AtomicInteger()
        val slow = CountDownLatch(1)
        Aftermath.resume += { left.incrementAndGet(); slow.await() }
        Aftermath.sending(context).end()
        assertEquals("nothing was left", 0, left.get())
        Aftermath.sending(context)
        ended()
        Aftermath.sending(context).end()
        until("done") { left.get() == 1 }
        assertNotNull("not called off before that is done", again())
        slow.countDown()
        until("called off") { again() == null }
        assertFalse(Robolectric.setupService(AftermathJob::class.java).onStartJob(params(105)))
        assertEquals(1, left.get())
    }

    @Test fun `the first job in a new process calls the other one off when all is done`() {
        Aftermath.resume += { }
        Aftermath.hold(context)
        ended()
        Robolectric.setupService(AftermathJob::class.java).onStartJob(params(104))
        until("called off") { again() == null }
    }

    @Test fun `in a process that lives and is still busy it is planned once more, but not for ever`() {
        val sending = Aftermath.sending(context)
        fun fire(): JobInfo? {
            scheduler.cancel(105)
            assertFalse(Robolectric.setupService(AftermathJob::class.java).onStartJob(params(105)))
            Thread.sleep(200)
            return again()
        }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        assertNotNull(fire())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(120))
        assertNull(fire())
        sending.end()
        Aftermath.sending(context)
        assertNotNull("the next change has it again", again())
    }

    /** Android hands over another object for the same job when it wants it back. */
    @Test fun `when the system wants the job back it comes again for what is left`() {
        val held = Aftermath.hold(context)
        val service = Robolectric.setupService(AftermathJob::class.java)
        service.onStartJob(params())
        assertFalse("another job", service.onStopJob(params(105)))
        assertTrue(service.onStopJob(params()))
        assertFalse("once", service.onStopJob(params()))

        scheduler.cancel(104)
        val next = Aftermath.hold(context)
        assertNotNull("the next tap asks for it at once: nothing keeps the app awake any more", scheduler.getPendingJob(104))
        next.end()
        held.end()
        assertFalse("it is not that job's any more", shadowOf(service).isJobFinished)
    }

    @Test fun `a job that has to go when all is over does not come back`() {
        val held = Aftermath.hold(context)
        val service = Robolectric.setupService(AftermathJob::class.java)
        service.onStartJob(params())
        held.end()
        assertFalse(service.onStopJob(params()))
    }

    @Test fun `the manifest declares the service, for the system alone`() {
        val service = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SERVICES).services!!.single { it.name == AftermathJob::class.java.name }
        assertFalse(service.exported)
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
    }
}
