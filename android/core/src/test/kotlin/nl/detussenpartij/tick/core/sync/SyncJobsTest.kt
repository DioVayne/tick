package nl.detussenpartij.tick.core.sync

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
        assertNull(scheduler.getPendingJob(102))
    }

    @Test fun `job 102 runs once when there is a network, and logging out cancels both`() {
        SyncJobs.scheduleFlush(context)
        val job = scheduler.getPendingJob(102)!!
        assertTrue(!job.isPeriodic && job.isPersisted)
        assertNotNull("waits for a network", job.requiredNetwork)
        assertEquals(30_000L, job.initialBackoffMillis)
        assertEquals(JobInfo.BACKOFF_POLICY_EXPONENTIAL, job.backoffPolicy)
        SyncJobs.schedulePeriodic(context)
        SyncJobs.cancel(context)
        assertEquals(emptyList<JobInfo>(), scheduler.allPendingJobs)
    }

    @Test fun `job 102 comes back until the change is sent, also when the engine held the round back`() {
        for (result in listOf(SyncResult.Offline, SyncResult.Failed("err.x"), SyncResult.Skipped)) assertTrue("$result", SyncJobService.again(result))
        for (result in listOf(SyncResult.Ok, SyncResult.Unauthorized, SyncResult.NoAccount)) assertFalse("$result", SyncJobService.again(result))
    }

    @Test fun `the manifest declares the service and what the jobs need`() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        val service = info.services!!.single { it.name == SyncJobService::class.java.name }
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
        assertNotNull(info.requestedPermissions)
        assertTrue(info.requestedPermissions!!.toList().containsAll(listOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.RECEIVE_BOOT_COMPLETED")))
    }
}
