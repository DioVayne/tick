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
 * starts at once) and without a condition on the network. When the process is ended meanwhile, Android starts the job
 * again some ten seconds later: [resume] then says what is left to do. The work itself must not count on that: what may
 * not be lost is in the store before the tap is over.
 */
object Aftermath {
    /** Next to 101 and 102 ([SyncJobs]) and 103 (the refresh button of the widget). */
    const val ID = 104

    /** So long a broadcast waits for its work before the job is asked for. */
    const val BRIEF_MS = 500L

    /** A broadcast never stays open longer than this, also when the job does not come: Android gives a receiver about ten seconds. */
    const val LIMIT_MS = 9_000L

    /** After the process was ended, Android waits this long before the job comes back (its shortest). */
    const val AGAIN_MS = 10_000L

    private const val TAG = "Tick"

    /** What features do when the job finds itself in a new process: finish what the last one left. Each runs on a background thread. */
    val resume = CopyOnWriteArrayList<(Context) -> Unit>()

    /** Work that goes on. Call [end] once, whatever happened; [carried] is called when the job keeps the app awake for it. */
    class Held internal constructor(internal val carried: () -> Unit) {
        fun end() = ended(this)
    }

    private val lock = Any()
    private val going = LinkedHashSet<Held>()
    /** When the job was asked for (since the phone started, ms); 0: it is not on its way. */
    private var asked = 0L
    private var resumed = false
    private var job: Pair<AftermathJob, JobParameters>? = null

    private val pool: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "tick-aftermath").apply { isDaemon = true } }

    /** Keeps the app awake from now on until [Held.end]. Talks to the system: not on the main thread. */
    @JvmStatic
    @JvmOverloads
    fun hold(context: Context, carried: () -> Unit = {}): Held {
        val held = Held(carried)
        val here = synchronized(lock) {
            going += held
            val now = SystemClock.elapsedRealtime()
            // Asked for and not there after so long: the system lost it, or is short of time for this app. Once more.
            if (job == null && (asked == 0L || now - asked > AGAIN_MS)) asked = if (schedule(context.applicationContext ?: context)) now else 0
            job != null
        }
        if (here) carried()
        return held
    }

    private fun ended(held: Held) = synchronized(lock) {
        if (going.remove(held) && going.isEmpty()) {
            job?.let { (service, params) -> service.jobFinished(params, false) }
            job = null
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

    /** The job is there. False: nothing goes on (any more), so it can go at once. */
    internal fun started(service: AftermathJob, params: JobParameters): Boolean {
        val app = service.applicationContext
        val carried: List<Held>
        synchronized(lock) {
            asked = 0
            if (!resumed) {
                resumed = true
                // The first in this process: maybe the last process was ended in the middle of something.
                for (left in resume) {
                    val held = Held {}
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
            if (going.isEmpty()) return false
            job = service to params
            carried = going.toList()
        }
        carried.forEach { it.carried() }
        return true
    }

    /** The system wants the job back. The work goes on for as long as the process lives; true: come back for what is left then. */
    internal fun stopped(params: JobParameters): Boolean = synchronized(lock) {
        if (job?.second !== params) return false
        job = null
        going.isNotEmpty()
    }

    private fun schedule(app: Context): Boolean {
        val job = JobInfo.Builder(ID, ComponentName(app, AftermathJob::class.java))
            .setExpedited(true)
            .setBackoffCriteria(AGAIN_MS, JobInfo.BACKOFF_POLICY_LINEAR)
            .build()
        return try {
            app.getSystemService(JobScheduler::class.java)?.schedule(job) == JobScheduler.RESULT_SUCCESS
        } catch (e: RuntimeException) {
            // Refused (too many jobs): the work goes on all the same, a receiver keeps its broadcast open until LIMIT_MS.
            Log.w(TAG, "Werk overgeven mislukt", e)
            false
        }
    }

    /** After a test, as in a new process. */
    fun reset() = synchronized(lock) {
        going.clear()
        asked = 0
        resumed = false
        job = null
    }
}

/** Keeps the app awake for [Aftermath]. Not exported. */
class AftermathJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean = Aftermath.started(this, params)

    override fun onStopJob(params: JobParameters): Boolean = Aftermath.stopped(params)
}
