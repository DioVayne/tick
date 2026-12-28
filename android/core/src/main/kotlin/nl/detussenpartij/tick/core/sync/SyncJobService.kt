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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.TickCore
import java.util.concurrent.ConcurrentHashMap

/**
 * Syncs when the app is not open, through the platform's `JobScheduler` (no WorkManager).
 *
 * - Job [SyncJobs.PERIODIC] (101), every 15 minutes with a network: sends what waits and fetches the open tasks. One
 *   request when nothing changed on the phone; it never writes to the server on its own.
 * - Job [SyncJobs.FLUSH] (102), once, as soon as there is a network: sends changes that could not be sent. Scheduled
 *   when a round ends with changes still waiting; tried again (30 s, doubling) while it does not work. Expedited, so it
 *   also gets a network with battery saver on.
 *
 * A process that is ended while it sends comes back with job 105 ([Aftermath.AGAIN]).
 *
 * The current app's jobs have the ids 1 to 4 (`SyncJob.java`); these numbers stay clear of them.
 */
class SyncJobService : JobService() {
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val core = TickCore.get(this)
        val flush = params.jobId == SyncJobs.FLUSH
        if (flush) SyncJobs.began()
        running[params.jobId] = core.scope.launch {
            // Ended while it sends, this job would only come back when Android looks at its jobs again (Aftermath).
            val sending = if (flush) Aftermath.sending(applicationContext) else null
            val result = try {
                if (flush) flush(core.engine) else core.engine.sync(Parts.TASKS)
            } finally {
                sending?.end()
            }
            // What features do every 15 minutes in the background (SyncHooks), while the job keeps the process awake.
            if (!flush) core.repository.sessions.work { SyncHooks.runAfterPeriodic(applicationContext) }
            running.remove(params.jobId)
            // The periodic job comes back by itself; the flush is asked again while changes could not be sent.
            jobFinished(params, flush && again(result))
            if (flush) flushing = false
        }
        return true // still working, on another thread
    }

    companion object {
        /** Is job 102 sending in this process? */
        @Volatile internal var flushing = false

        /**
         * What job 102 does. At once: with battery saver on, the round after the tap had no network and failed, and the
         * engine holds back after that; while this job runs the app does have it ([SyncJobs.scheduleFlush]). Not when
         * the server said how long to wait, and not while the open app is trying already ([SendWhileOpen]; it has its
         * network then): this comes back later.
         *
         * And until nothing waits: what was changed meanwhile may find the network closed again once the job is over.
         */
        internal suspend fun flush(engine: SyncEngine, pause: suspend () -> Unit = { delay(SyncEngine.NAME_MS) }): SyncResult {
            suspend fun send() = if (engine.triedWhileOpen) SyncResult.Skipped else engine.syncOpened(Parts.NONE, atOnce = true, pause = pause)
            var result = send()
            while (result == SyncResult.Ok && engine.waits()) result = send()
            return result
        }

        /**
         * Must the flush come back after this result? Also after a round that was held back
         * ([SyncResult.Skipped]): that counted as done once, and a change waited for the 15-minute job.
         */
        internal fun again(result: SyncResult): Boolean = result is SyncResult.Offline || result is SyncResult.Failed || result is SyncResult.Skipped
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        if (params.jobId == SyncJobs.FLUSH) flushing = false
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

    /**
     * One run as soon as there is a network. Expedited **and** with a condition on the network: with battery saver on,
     * Android closes the network for an app in the background, and only such a job opens it, for the whole app and for
     * as long as it runs (`BIND_BYPASS_POWER_NETWORK_RESTRICTIONS` in Android's `JobServiceContext`; since Android 15
     * not for an expedited job without that condition, such as 104 of [Aftermath]).
     *
     * Android refuses an expedited job of an app that used up its time for them. Then an ordinary one: with the saver on
     * that waits until it is off, and the next tap makes it expedited again (a tap on the widget gives time for a minute).
     * One of a version before this, which outlives the update, is replaced in the same way.
     *
     * One at a time: a tap and its failed round ask at the same moment. Planned twice, Android stops the first run,
     * our `onStopJob` then ends the second one, and that keeps its place for three minutes without doing anything.
     *
     * @param soon the person changed something just now, outside the app: a job that waits for its next try (after a long
     *   time without a server that can be hours) goes at once.
     */
    @Synchronized
    fun scheduleFlush(context: Context, soon: Boolean = false) {
        val scheduler = scheduler(context) ?: return
        val there = scheduler.getPendingJob(FLUSH)
        if (there != null && (SyncJobService.flushing || there.isExpedited && (planned || !soon))) return
        planned = true // before the system knows: it may start at once, on another thread
        if (schedule(scheduler, flush(context).setExpedited(true)) || there != null) return
        planned = schedule(scheduler, flush(context))
    }

    /** Did this process plan job 102, and has it not begun since? */
    @Volatile private var planned = false

    /** Job 102 begins. */
    internal fun began() {
        SyncJobService.flushing = true
        planned = false
    }

    private fun flush(context: Context) = builder(context, FLUSH).setBackoffCriteria(SyncEngine.BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)

    /** Nobody is logged in: nothing to do in the background. */
    fun cancel(context: Context) {
        val scheduler = scheduler(context) ?: return
        scheduler.cancel(PERIODIC)
        scheduler.cancel(FLUSH)
        planned = false
    }

    private fun builder(context: Context, id: Int): JobInfo.Builder =
        JobInfo.Builder(id, ComponentName(context, SyncJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true) // survives a restart of the phone (needs RECEIVE_BOOT_COMPLETED)

    private fun schedule(scheduler: JobScheduler, job: JobInfo.Builder): Boolean = try {
        scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS
    } catch (_: RuntimeException) {
        false // The system refused (too many jobs, a missing permission in an odd build): the app still syncs when it is open.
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
