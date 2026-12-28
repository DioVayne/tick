package nl.detussenpartij.tick

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.design.AppLocale
import nl.detussenpartij.tick.core.sync.Aftermath
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The refreshing that the widget's receiver ([TaskWidgetProvider]) asks for. Nothing here waits on the main thread, and
 * no tap waits for it: the receiver gets its broadcast back when the round is over, or after half a second when a job
 * keeps the app awake for it ([Aftermath]).
 *
 * - **The button** ([byUser]) says "Refreshing…" at once and how it went when it is over, as toasts: Android 16 holds
 *   back a widget update of an app in the background, so a turning wheel in the widget could stay there. Takes the
 *   server longer than [waitMs], then the round goes on and [WidgetRefreshJob] keeps the process awake until its toast.
 *   A round that is over sooner is drawn once more when the home screen lets go after the tap ([WidgetDraw.afterHold]).
 * - **With battery saver on** Android closes the network for an app in the background, and since Android 15 only an
 *   expedited job that asks for the network opens it. So then the button asks for [WidgetRefreshJob] first, as such a
 *   job, and the round begins when that is there ([open]). It is not there after [openMs]: there is no network at all
 *   (or no time left for such jobs), and the round goes as it is and says so.
 * - **The alarm** ([quietly]) says nothing. A round that takes longer goes on for as long as the process lives; the
 *   periodic job of `:core` comes by anyway.
 *
 * The toast belongs to the round itself, so it comes once, whoever waited for it.
 */
internal object WidgetRefresh {
    const val WAIT_MS = 6_000L

    /** So long the button waits for the job that opens the network: normally that is there within half a second. */
    const val OPEN_MS = 2_000L
    private const val TAG = "Tick"

    /** How long [Aftermath] keeps the app awake for a refresh; a test makes it short. */
    @Volatile var waitMs: Long = WAIT_MS

    /** How long the button waits for that job; a test makes it short, or so long that a busy machine is in time. */
    @Volatile var openMs: Long = OPEN_MS

    private val pool: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "tick-widget-refresh").apply { isDaemon = true } }

    /** One refresh asked by the user, for the login of [mark]. [over] opens when its outcome was shown. */
    class Round(val mark: SessionMark) {
        val over = CountDownLatch(1)
        val handedOver = AtomicBoolean()

        /** Opens when the job is there. */
        val opened = CountDownLatch(1)
        @Volatile var toast: Toast? = null
    }

    private val lock = Any()
    private var running: Round? = null
    private var forJob: Round? = null

    /** Is a refresh of the user going on? */
    val busy: Boolean get() = going != null

    /** That refresh. */
    val going: Round? get() = synchronized(lock) { running }

    /** The refresh button. On the main thread; returns at once. [end] is called once, when the broadcast may end. */
    @JvmStatic
    fun byUser(app: Context, end: Runnable) {
        val tapped = System.currentTimeMillis()
        AppLocale.applyWaiting(app) // the tap may have started the app: Android 12 has its language a moment later
        val toast = Toast.makeText(app, R.string.nat_widget_refreshing, Toast.LENGTH_SHORT)
        toast.show()
        val round = start(app)
        round.toast = toast
        Aftermath.receive(app, end) {
            if (!round.over.await(waitMs, TimeUnit.MILLISECONDS) && round.handedOver.compareAndSet(false, true)) {
                synchronized(lock) { forJob = round }
                // Refused by the system (too many of these jobs): the round still goes on and tells its outcome itself.
                WidgetRefreshJob.schedule(app)
            } else {
                WidgetDraw.afterHold(app, tapped)
            }
        }
    }

    /**
     * The widget's alarm, or a widget that was just placed or got another size: drawn with what the phone has, and with
     * [sync] a round without a word. [end] as in [byUser].
     */
    @JvmStatic
    fun quietly(app: Context, sync: Boolean, end: Runnable) {
        val drawn = WidgetDraw.ask(app)
        if (!sync) return Aftermath.receive(app, end) { drawn.await(waitMs, TimeUnit.MILLISECONDS) }
        val over = CountDownLatch(1)
        // After the round LegacyWidget draws the widgets again (SyncHooks.afterSync), also when it failed.
        val round = LegacyTasks.pin(app) { LegacyTasks.of(app).sync() }
        work(over::countDown) {
            round.run()
            drawn.await()
        }
        Aftermath.receive(app, end) { over.await(waitMs, TimeUnit.MILLISECONDS) }
    }

    /**
     * What [WidgetRefreshJob] has to wait for: the round that was handed over, or a new one when this process knows of
     * none (Android stopped the app in between). Null when the widget was switched off meanwhile.
     */
    fun forJob(app: Context): Round? {
        val waiting = synchronized(lock) { forJob.also { forJob = null } }
        return waiting?.also { it.opened.countDown() } ?: if (LegacyWidget.on(app)) start(app, there = true) else null
    }

    /**
     * The round that is going on, or a new one: a second tap does not start a second. A round of a login that is over is
     * not that of who is there now, and says nothing about how it went. [there]: the job is there already.
     */
    private fun start(app: Context, there: Boolean = false): Round {
        val mark = LegacyTasks.mark(app)
        val round = synchronized(lock) {
            running?.takeIf { it.mark === mark }?.let { return it }
            Round(mark).also {
                running = it
                it.handedOver.set(there)
            }
        }
        work({
            synchronized(lock) { if (running === round) running = null }
            round.over.countDown()
        }, LegacyTasks.pin(mark) {
            val data = LegacyTasks.of(app)
            data.refresh(opened = open(app, round))
            val text = TaskWidgetProvider.refreshOutcome(app, data)
            TaskWidgetProvider.updateAll(app)
            // Over because the server ended the login: "Refreshing…" is answered by the widget, which says to log in.
            tell(app, round, text.takeIf { mark.live || mark === SessionMark.NOBODY })
        }::run)
        return round
    }

    /** With battery saver on: waits until the job is there that opens the network. False: it is not needed, or it does not come. */
    private fun open(app: Context, round: Round): Boolean {
        val power = app.getSystemService(PowerManager::class.java) ?: return false
        if (!power.isPowerSaveMode || power.isIgnoringBatteryOptimizations(app.packageName)) return false
        // The job keeps the app awake too, so it is not asked for once more after [waitMs].
        if (!round.handedOver.compareAndSet(false, true)) return false
        synchronized(lock) { forJob = round }
        if (WidgetRefreshJob.schedule(app, network = true) && round.opened.await(openMs, TimeUnit.MILLISECONDS)) return true
        // Taken back: it would come when there is a network again, long after the tap. Unless it came just now.
        val late = synchronized(lock) { (forJob !== round).also { if (!it) forJob = null } }
        if (late) return true
        WidgetRefreshJob.cancel(app)
        round.handedOver.set(false)
        return false
    }

    /** Shows the outcome (null: nothing) in place of "Refreshing…", and waits until it is on its way: after that Android may freeze the app. */
    private fun tell(app: Context, round: Round, text: String?) {
        val shown = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                round.toast?.cancel()
                if (text != null) Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
            } finally {
                shown.countDown()
            }
        }
        shown.await(2, TimeUnit.SECONDS)
    }

    /** [block] on a thread of its own, and then always [end]. A fault here never stops the app. */
    private fun work(end: Runnable, block: () -> Unit) = pool.execute {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "Verversen mislukt", t)
        } finally {
            end.run()
        }
    }

    /** For a job: [end] once [round] is over. */
    fun whenOver(round: Round, end: Runnable) = work(end) { round.over.await() }

    /** After a test. */
    fun reset() {
        waitMs = WAIT_MS
        openMs = OPEN_MS
        synchronized(lock) {
            running = null
            forJob = null
        }
    }
}

/**
 * Keeps the app awake for a refresh that takes longer than [WidgetRefresh.waitMs] (as job 3 of the old app): asked for by
 * the user, so expedited, and without a condition on the network, so "no connection" is told at once too. With battery
 * saver on it comes before the refresh and does have that condition, because it has to open the network. Not exported.
 */
class WidgetRefreshJob : JobService() {
    @Volatile private var current: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val round = WidgetRefresh.forJob(applicationContext) ?: return false
        current = params
        WidgetRefresh.whenOver(round) { if (current === params) jobFinished(params, false) }
        return true // still working, on another thread
    }

    /** The system wants it back: the round goes on for as long as the process lives. Not again: the tap was long ago. */
    override fun onStopJob(params: JobParameters): Boolean {
        current = null
        return false
    }

    companion object {
        /** Next to 101 and 102 of `:core` (SyncJobs); the old app had 1 to 4. */
        const val ID = 103

        /** Not on the main thread. [network]: only when there is one, and then it is open for the app. False: Android refused. */
        fun schedule(context: Context, network: Boolean = false): Boolean {
            val job = JobInfo.Builder(ID, ComponentName(context, WidgetRefreshJob::class.java)).setExpedited(true)
            if (network) job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            return try {
                context.getSystemService(JobScheduler::class.java)?.schedule(job.build()) == JobScheduler.RESULT_SUCCESS
            } catch (e: RuntimeException) {
                Log.w("Tick", "Verversen overgeven mislukt", e)
                false
            }
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(ID)
        }
    }
}
