package nl.detussenpartij.tick.core.sync

import android.app.Activity
import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.TickCore
import java.util.concurrent.ConcurrentHashMap

/**
 * Syncs when the app is not open, through the platform's `JobScheduler` (no WorkManager).
 *
 * - Job [SyncJobs.PERIODIC] (101), every 15 minutes with a network: sends what waits and fetches the open tasks. One
 *   request when nothing changed on the phone; it never writes to the server on its own.
 * - Job [SyncJobs.FLUSH] (102), once, as soon as there is a network: sends changes that could not be sent. Scheduled
 *   when a round ends with changes still waiting; tried again (30 s, doubling) while it does not work.
 *
 * A process that is ended while it sends comes back with job 105 ([Aftermath.AGAIN]).
 *
 * The current app's jobs have the ids 1 to 4 (`SyncJob.java`); these numbers stay clear of them.
 */
class SyncJobService : JobService() {
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val core = TickCore.get(this)
        running[params.jobId] = core.scope.launch {
            val flush = params.jobId == SyncJobs.FLUSH
            // Ended while it sends, this job would only come back when Android looks at its jobs again (Aftermath).
            val sending = if (flush) Aftermath.sending(applicationContext) else null
            val result = try {
                core.engine.sync(if (flush) Parts.NONE else Parts.TASKS)
            } finally {
                sending?.end()
            }
            // What features do every 15 minutes in the background (SyncHooks), while the job keeps the process awake.
            if (!flush) core.repository.sessions.work { SyncHooks.runAfterPeriodic(applicationContext) }
            running.remove(params.jobId)
            // The periodic job comes back by itself; the flush is asked again while changes could not be sent.
            jobFinished(params, flush && again(result))
        }
        return true // still working, on another thread
    }

    companion object {
        /**
         * Must the flush come back after this result? Also after a round that was held back
         * ([SyncResult.Skipped]): the job starts at once when the phone has a network, also when it is the server that
         * does not answer, and that is just when the engine waits. It counted as done then, and a change waited for the
         * 15-minute job.
         */
        internal fun again(result: SyncResult): Boolean = result is SyncResult.Offline || result is SyncResult.Failed || result is SyncResult.Skipped
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return params.jobId == SyncJobs.FLUSH
    }
}

/** Scheduling of the two jobs of [SyncJobService]. Each call talks to the system: not on the main thread. */
object SyncJobs {
    const val PERIODIC = 101
    const val FLUSH = 102
    const val PERIOD_MS = 15 * 60_000L

    /** The 15-minute job, unless it is already there (scheduling it again would start its period anew). */
    fun schedulePeriodic(context: Context) {
        val scheduler = scheduler(context) ?: return
        if (scheduler.getPendingJob(PERIODIC) != null) return
        schedule(scheduler, builder(context, PERIODIC).setPeriodic(PERIOD_MS))
    }

    /** One run as soon as there is a network. */
    fun scheduleFlush(context: Context) {
        val scheduler = scheduler(context) ?: return
        if (scheduler.getPendingJob(FLUSH) != null) return
        schedule(scheduler, builder(context, FLUSH).setBackoffCriteria(SyncEngine.BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL))
    }

    /** Nobody is logged in: nothing to do in the background. */
    fun cancel(context: Context) {
        val scheduler = scheduler(context) ?: return
        scheduler.cancel(PERIODIC)
        scheduler.cancel(FLUSH)
    }

    private fun builder(context: Context, id: Int): JobInfo.Builder =
        JobInfo.Builder(id, ComponentName(context, SyncJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true) // survives a restart of the phone (needs RECEIVE_BOOT_COMPLETED)

    private fun schedule(scheduler: JobScheduler, job: JobInfo.Builder) {
        try {
            scheduler.schedule(job.build())
        } catch (_: RuntimeException) {
            // The system refused (too many jobs, a missing permission in an odd build): the app still syncs when it is open.
        }
    }

    private fun scheduler(context: Context): JobScheduler? = context.getSystemService(JobScheduler::class.java)
}

/**
 * The moments the app syncs by itself while it is open: when its first screen starts, when it comes back to the front
 * and when the network comes back. Android also starts the app without a screen (the 15-minute job, a reminder, a
 * geofence, the widget): that asks nothing here, each of those fetches what it needs itself.
 *
 * Call [start] once, on the main thread and before the first screen (`Application.onCreate`): a screen that started
 * earlier is not seen.
 *
 * @param ready is waited for before the first round (the login is read).
 */
class SyncTriggers(
    private val app: Application,
    private val engine: SyncEngine,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ready: suspend () -> Unit = {},
) {
    // Only touched on the main thread (the callbacks).
    private var started = 0
    private var lastFront: Long? = null

    fun start() {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                // Back in front (not: turning the screen, or a second screen of the app on top).
                if (started++ == 0) {
                    front()
                    SyncHooks.runAppFront(app)
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (started > 0) started--
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // Talks to the system: not on the main thread.
        scope.launch { watchNetwork() }
    }

    private fun watchNetwork() {
        try {
            app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!engine.wantsNetwork) return
                    engine.networkBack()
                    scope.launch { engine.sync(Parts.ALL) }
                }
            })
        } catch (_: RuntimeException) {
            // No permission or too many callbacks: the job with its network condition still covers this.
        }
    }

    /** The app came to the front: a full round, but not twice within [FRONT_EVERY_MS] (flipping between apps). */
    private fun front() {
        val now = clock()
        // A clock that was set back does not count as "a moment ago".
        if (lastFront?.let { now - it in 0 until FRONT_EVERY_MS } == true) return
        lastFront = now
        scope.launch {
            ready()
            engine.sync(Parts.ALL)
        }
    }

    companion object {
        const val FRONT_EVERY_MS = 60_000L
    }
}
