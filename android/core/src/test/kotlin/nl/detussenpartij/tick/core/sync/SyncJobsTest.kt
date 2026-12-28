package nl.detussenpartij.tick.core.sync

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowJobScheduler
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncJobsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val scheduler get() = context.getSystemService(JobScheduler::class.java)

    @Test fun `job 101 runs every 15 minutes with a network and survives a restart`() {
        SyncJobs.schedulePeriodic(context)
        val job = scheduler.getPendingJob(101)!!
        assertEquals(SyncJobService::class.java.name, job.service.className)
        assertTrue(job.isPeriodic)
        assertEquals(15 * 60_000L, job.intervalMillis)
        assertNotNull("waits for a network", job.requiredNetwork)
        assertTrue(job.isPersisted)
        assertFalse("nobody waits for it", job.isExpedited)
        assertNull(scheduler.getPendingJob(102))
    }

    @Test fun `job 102 runs once when there is a network, and logging out cancels both`() {
        SyncJobs.scheduleFlush(context)
        val job = scheduler.getPendingJob(102)!!
        assertTrue(!job.isPeriodic && job.isPersisted)
        assertNotNull("waits for a network", job.requiredNetwork)
        assertEquals(30_000L, job.initialBackoffMillis)
        assertEquals(JobInfo.BACKOFF_POLICY_EXPONENTIAL, job.backoffPolicy)
        assertTrue("with battery saver only an expedited job that asks for the network gets it", job.isExpedited)
        SyncJobs.schedulePeriodic(context)
        SyncJobs.cancel(context)
        assertEquals(emptyList<JobInfo>(), scheduler.allPendingJobs)
    }

    /** Jobs outlive an update of the app: one of an older version does not get a network with battery saver on. */
    @Test fun `an ordinary job 102 of an older version is replaced, one of this version is left alone`() {
        val service = ComponentName(context, SyncJobService::class.java)
        scheduler.schedule(JobInfo.Builder(102, service).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
        SyncJobs.scheduleFlush(context)
        val ours = scheduler.getPendingJob(102)!!
        assertTrue(ours.isExpedited)
        SyncJobs.scheduleFlush(context)
        assertSame("may be running, and planning it again would stop it", ours, scheduler.getPendingJob(102))
    }

    /** Android refuses an expedited job of an app that used up its time for them; then an ordinary one, until there is time again. */
    @Test fun `without time for expedited jobs, job 102 is an ordinary one`() {
        val android = shadowOf(scheduler) as ShadowJobScheduler.ShadowJobSchedulerImpl
        android.failExpeditedJob(true)
        SyncJobs.scheduleFlush(context)
        val ordinary = scheduler.getPendingJob(102)!!
        assertFalse(ordinary.isExpedited)
        assertNotNull("waits for a network", ordinary.requiredNetwork)
        assertEquals(30_000L, ordinary.initialBackoffMillis)
        SyncJobs.scheduleFlush(context)
        assertSame("still no time: the one that waits stays", ordinary, scheduler.getPendingJob(102))

        android.failExpeditedJob(false)
        SyncJobService.flushing = true
        SyncJobs.scheduleFlush(context)
        assertSame("it is sending: planning it again would stop it", ordinary, scheduler.getPendingJob(102))
        SyncJobService.flushing = false
        SyncJobs.scheduleFlush(context)
        assertTrue("time again, after a tap for example", scheduler.getPendingJob(102)!!.isExpedited)
    }

    /** The tap and its failed round ask at the same moment. Planned twice, Android stops the first run, and with it ours of the second. */
    @Test fun `asked for by two threads at once, job 102 is planned once`() {
        val built = AtomicInteger()
        val app = object : ContextWrapper(context) {
            // Asked for when a job is made: after the look whether there is one, before it is planned.
            override fun getPackageName(): String = super.getPackageName().also { built.incrementAndGet(); Thread.sleep(50) }
        }
        List(4) { thread { SyncJobs.scheduleFlush(app) } }.forEach { it.join() }
        assertEquals(1, built.get())
        assertNotNull(scheduler.getPendingJob(102))
    }

    @Test fun `job 102 comes back until the change is sent, also when the engine held the round back`() {
        for (result in listOf(SyncResult.Offline, SyncResult.Failed("err.x"), SyncResult.Skipped)) assertTrue("$result", SyncJobService.again(result))
        for (result in listOf(SyncResult.Ok, SyncResult.Unauthorized, SyncResult.NoAccount)) assertFalse("$result", SyncJobService.again(result))
    }

    /** Battery saver: the round after the tap has no network and fails, and the engine then holds back; the job does have it. */
    @Test fun `job 102 sends at once, also just after a round that failed`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.setDone("a")
        assertEquals("held back", SyncResult.Skipped, rig.engine.sync(Parts.NONE))
        rig.server.offline = false
        rig.transport.clear()
        assertEquals(SyncResult.Ok, SyncJobService.flush(rig.engine))
        assertEquals(1, rig.transport.writes().size)
        assertEquals(0, rig.state().waiting)
    }

    /** The next tap: its own round may have no network any more once the job is over. */
    @Test fun `job 102 takes along what was changed while it ran`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"), task("b"))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.setDone("a")
        rig.server.offline = false
        rig.transport.clear()
        // The list is asked for once "a" is there: then "b" is ticked, and only stored.
        val late = AtomicBoolean()
        rig.server.intercept = { r ->
            if (r.line() == "GET /api/tasks" && late.compareAndSet(false, true)) runBlocking {
                rig.engine.change(rig.repo.sessions.mark()!!) { OutboxOp(type = OpType.UPDATE, taskId = "b", body = """{"title":"B"}""", at = rig.now) }
            }
            null
        }
        assertEquals(SyncResult.Ok, SyncJobService.flush(rig.engine))
        assertTrue(late.get())
        assertEquals(listOf("PATCH /api/tasks/a", "PATCH /api/tasks/b"), rig.transport.writes())
        assertEquals(0, rig.state().waiting)
    }

    /** Android gives "unknown host" again for two seconds after the round of the tap, also when there is a network by now. */
    @Test fun `job 102 tries once more after a pause when it found no connection`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.setDone("a")
        assertEquals(SyncResult.Ok, SyncJobService.flush(rig.engine) { rig.server.offline = false })
        assertEquals(0, rig.state().waiting)
    }

    @Test fun `job 102 tries twice when the server does not answer, and comes back`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.setDone("a")
        rig.transport.clear()
        val result = SyncJobService.flush(rig.engine) {}
        assertEquals(SyncResult.Offline, result)
        assertTrue(SyncJobService.again(result))
        assertEquals(2, rig.transport.lines().size)
        assertEquals(1, rig.state().waiting)
    }

    @Test fun `the manifest declares the service and what the jobs need`() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        val service = info.services!!.single { it.name == SyncJobService::class.java.name }
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
        assertNotNull(info.requestedPermissions)
        assertTrue(info.requestedPermissions!!.toList().containsAll(listOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.RECEIVE_BOOT_COMPLETED")))
    }
}
