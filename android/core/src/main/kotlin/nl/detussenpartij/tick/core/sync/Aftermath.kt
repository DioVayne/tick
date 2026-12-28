package nl.detussenpartij.tick.core.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What goes on after a tap in the widget or on a notification, or after anything else that woke the app without a
 * screen, while the next tap must not wait for it.
 *
 * Android gives an app its broadcasts **one at a time**: until a receiver says it is done (`finish`), the next one
 * waits, whoever sent it. A receiver that kept its broadcast open to stay awake (six seconds for Undo in the widget, a
 * slow server) so held up every tap that came meanwhile. Here a job keeps the app awake instead:
 *
 * - [receive] for a receiver: the broadcast ends when the work is done, and otherwise as soon as the job has taken
 *   over (so there is never a moment in which nothing keeps the app awake). Quick work never asks for the job.
 * - [hold] for work that is known to take a while.
 *
 * It is one job ([AftermathJob], id [ID]) for everything that goes on, and it ends with the last of it. Expedited (it
 * starts at once) and without a condition on the network.
 *
 * **When the process is ended meanwhile**, a second job brings the app back: [AGAIN], planned for [AGAIN_MS] after the
 * last thing that began, and called off when all is over. [resume] then says what is left to do. A job of its own,
 * because Android 16 puts a job whose process was ended back as "ready" without looking at it again: it starts only
 * when something else happens to the jobs of the phone (measured: up to nine minutes). Only a job with a deadline is
 * started for certain when its time comes. [sending] asks for that job alone: for a change that is on its way to the
 * server, also one made in the open app. What may not be lost is in the store before any of this begins.
 */
object Aftermath {
    /** Next to 101 and 102 ([SyncJobs]) and 103 (the refresh button of the widget). */
    const val ID = 104

    /** The job that comes back when the process was ended. */
    const val AGAIN = 105

    /** So long a broadcast waits for its work before the job is asked for. */
    const val BRIEF_MS = 500L

    /** A broadcast never stays open longer than this, also when the job does not come: Android gives a receiver about ten seconds. */
    const val LIMIT_MS = 9_000L

    /** After the process was ended the app is back this long after the last tap: later than the time for Undo in the widget. */
    const val AGAIN_MS = 10_000L

    /** Work that takes longer than this is not waited for any more: then [AGAIN] is not planned once more. */
    const val AGAIN_FOR_MS = 120_000L

    /** Several things that begin together plan [AGAIN] once. */
    private const val TOGETHER_MS = 1_000L

    private const val TAG = "Tick"

    /** What features do when the job finds itself in a new process: finish what the last one left. Each runs on a background thread. */
    val resume = CopyOnWriteArrayList<(Context) -> Unit>()

    /** Work that goes on. Call [end] once, whatever happened; [carried] is called when the job keeps the app awake for it. */
    class Held internal constructor(internal val app: Context, internal val carried: () -> Unit) {
        fun end() = ended(this)
    }

    private val lock = Any()
    private val going = LinkedHashSet<Held>()
    /** When the job was asked for (since the phone started, ms); 0: it is not on its way. */
    private var asked = 0L
    /** When [AGAIN] was planned by this process (as [asked]); 0: it was not, or it is called off. */
    private var planned = 0L
    /** When the last thing began. */
    private var began = 0L
    /** Does this process know what the last one left ([resume])? */
    private var resumed = false
    private var job: Pair<AftermathJob, JobParameters>? = null

    @Volatile private var pool: ExecutorService = threads()

    private fun threads(): ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "tick-aftermath").apply { isDaemon = true } }

    /** Keeps the app awake from now on until [Held.end]. Talks to the system: not on the main thread. */
    @JvmStatic
    @JvmOverloads
    fun hold(context: Context, carried: () -> Unit = {}): Held {
        val held = Held(context.applicationContext ?: context, carried)
        val here = synchronized(lock) {
            begin(held)
            val now = SystemClock.elapsedRealtime()
            // Asked for and not there after so long: the system lost it, or is short of time for this app. Once more.
            if (job == null && (asked == 0L || now - asked > AGAIN_MS)) asked = if (schedule(held.app, awake(held.app))) now else 0
            job != null
        }
        if (here) carried()
        return held
    }

    /**
     * A change is stored and on its way to the server, until [Held.end]: when the process is ended before that, [AGAIN]
     * brings it back. Does not keep the app awake. Talks to the system: not on the main thread.
     */
    fun sending(context: Context): Held = Held(context.applicationContext ?: context) {}.also { synchronized(lock) { begin(it) } }

    // With the lock, as the ones below it.
    private fun begin(held: Held) {
        if (!resumed) {
            // The first in this process. A job that is there already is of a process that was ended: that is done now.
            if (pending(held.app, ID) || pending(held.app, AGAIN)) resume(held.app) else resumed = true
        }
        going += held
        began = SystemClock.elapsedRealtime()
        // Moved on with every tap. Not while it runs itself: planning a job stops the one that runs.
        if (job?.second?.jobId != AGAIN && (planned == 0L || began - planned >= TOGETHER_MS)) plan(held.app)
    }

    private fun plan(app: Context) {
        planned = if (schedule(app, again(app))) SystemClock.elapsedRealtime() else 0
    }

    /** Does what an ended process left, once in this process. */
    private fun resume(app: Context) {
        resumed = true
        for (left in resume) {
            val held = Held(app) {}
            going += held
            pool.execute {
                try {
                    left(app)
                } catch (t: Throwable) {
                    Log.w(TAG, "Afmaken na een nieuwe start mislukt", t)
                } finally {
                    held.end()
                }
            }
        }
    }

    private fun ended(held: Held) = synchronized(lock) {
        if (going.remove(held) && going.isEmpty()) {
            job?.let { (service, params) -> service.jobFinished(params, false) }
            job = null
            if (planned != 0L) scheduler(held.app)?.cancel(AGAIN)
            planned = 0
        }
    }

    /**
     * Runs [work] (blocking, already pinned to its login) for a receiver on a thread of its own, and calls [end] (once)
     * when the broadcast may end. Returns at once. A fault in the work never stops the app.
     */
    @JvmStatic
    fun receive(context: Context, end: Runnable, work: Runnable) {
        val over = CountDownLatch(1)
        val free = CountDownLatch(1)
        pool.execute {
            try {
                work.run()
            } catch (t: Throwable) {
                Log.w(TAG, "Werk na een melding of tik mislukt", t)
            } finally {
                over.countDown()
                free.countDown()
            }
        }
        pool.execute {
            var held: Held? = null
            try {
                if (!over.await(BRIEF_MS, TimeUnit.MILLISECONDS)) {
                    held = hold(context, free::countDown)
                    free.await(LIMIT_MS - BRIEF_MS, TimeUnit.MILLISECONDS)
                }
            } finally {
                end.run()
            }
            over.await()
            held?.end()
        }
    }

    /** One of the two jobs is there. False: it has nothing to wait for, so it can go at once. */
    internal fun started(service: AftermathJob, params: JobParameters): Boolean {
        val app = service.applicationContext
        val again = params.jobId == AGAIN
        val carried: List<Held>
        synchronized(lock) {
            if (again) planned = 0 else asked = 0
            if (!resumed) {
                // The first in this process: maybe the last process was ended in the middle of something.
                resume(app)
                if (!again) planned = SystemClock.elapsedRealtime() // what it left planned is called off when all is done
            } else if (again) {
                // This process lives and is still busy (a slow server): the job is needed once more, but not for ever.
                // On another thread: this one is of the job that has to end first.
                if (going.isNotEmpty() && SystemClock.elapsedRealtime() - began < AGAIN_FOR_MS) pool.execute {
                    synchronized(lock) { if (going.isNotEmpty() && planned == 0L) plan(app) }
                }
                return false
            }
            if (going.isEmpty() || job != null) return false
            job = service to params
            carried = going.toList()
        }
        carried.forEach { it.carried() }
        return true
    }

    /** The system wants the job back. The work goes on for as long as the process lives; true: come back for what is left then. */
    internal fun stopped(params: JobParameters): Boolean = synchronized(lock) {
        // Android gives another object for the same job here.
        if (job?.second?.jobId != params.jobId) return false
        job = null
        going.isNotEmpty()
    }

    private fun awake(app: Context) = builder(app, ID).setExpedited(true).setBackoffCriteria(AGAIN_MS, JobInfo.BACKOFF_POLICY_LINEAR)

    /** Without a condition, also not on the network: a row in the widget has to leave without it, and job 102 waits for it. */
    private fun again(app: Context) = builder(app, AGAIN).setMinimumLatency(AGAIN_MS).setOverrideDeadline(AGAIN_MS)

    private fun builder(app: Context, id: Int) = JobInfo.Builder(id, ComponentName(app, AftermathJob::class.java))

    private fun scheduler(app: Context): JobScheduler? = app.getSystemService(JobScheduler::class.java)

    private fun pending(app: Context, id: Int): Boolean = scheduler(app)?.getPendingJob(id) != null

    private fun schedule(app: Context, job: JobInfo.Builder): Boolean = try {
        scheduler(app)?.schedule(job.build()) == JobScheduler.RESULT_SUCCESS
    } catch (e: RuntimeException) {
        // Refused (too many jobs): the work goes on all the same, a receiver keeps its broadcast open until LIMIT_MS.
        Log.w(TAG, "Werk overgeven mislukt", e)
        false
    }

    /**
     * After a test: gives the threads of what still goes on, which take nothing new, so the test can wait until that is
     * over. In the next test it would keep the jobs of another app: each test has one of its own, a phone has one per process.
     */
    fun letGo(): ExecutorService = pool.also {
        pool = threads()
        it.shutdown()
    }

    /** After a test, as in a new process. */
    fun reset() = synchronized(lock) {
        going.clear()
        asked = 0
        planned = 0
        began = 0
        resumed = false
        job = null
    }
}

/** Keeps the app awake for [Aftermath]. Not exported. */
class AftermathJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean = Aftermath.started(this, params)

    override fun onStopJob(params: JobParameters): Boolean = Aftermath.stopped(params)
}
