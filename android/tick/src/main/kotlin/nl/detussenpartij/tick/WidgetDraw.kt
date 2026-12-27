package nl.detussenpartij.tick

import android.content.Context
import android.os.Looper
import android.util.Log
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.design.AppLocale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Drawing the widgets, on one thread of its own. The rows go along with the widget (`RemoteViews.RemoteCollectionItems`),
 * so a drawing reads the database and never happens on the main thread.
 *
 * One thread, one drawing at a time, and whoever asks gets a drawing that begins after they asked: the last thing the
 * home screen gets is what the phone has last. After logging out that is the line to log in, also when a drawing with
 * the tasks was still going on. The thread is of no login ([SessionMark.pinned] is null): it draws for who is there.
 */
internal object WidgetDraw {
    /** How long somebody on a background thread waits for the drawing (a receiver, a job: after that Android may freeze the app). */
    private const val WAIT_MS = 3_000L

    private const val HOLD_MS = 1_100L

    /** How long after a tap [afterHold] draws; a test that is not about it makes it nothing. */
    @Volatile var holdMs: Long = HOLD_MS

    /** Where the drawing is done; a test puts its own in. */
    @Volatile var thread: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "tick-widget-draw").apply { isDaemon = true } }

    private val lock = Any()
    private var asked: CountDownLatch? = null

    /**
     * Asks for a drawing of all widgets. Returns at once; the latch opens when they are drawn. Asking ten times in a row
     * draws once or twice. Work of a login that is over has nothing to draw: the end of that login draws by itself
     * (`SyncHooks.accountWiped`).
     */
    @JvmStatic
    fun ask(context: Context): CountDownLatch {
        SessionMark.pinned()?.let { if (!it.live && it !== SessionMark.NOBODY) return CountDownLatch(0) }
        val app = context.applicationContext ?: context
        val drawn = synchronized(lock) {
            asked?.let { return it }
            CountDownLatch(1).also { asked = it }
        }
        thread.execute {
            // From here on a new request is a new drawing: this one may already have read what changes now.
            synchronized(lock) { asked = null }
            try {
                // This may be the first thing the app does, or its last screen just closed: is its language there?
                AppLocale.applyWaiting(app)
                TaskWidgetProvider.drawAll(app)
            } catch (t: Throwable) {
                Log.w("Tick", "Widgets tekenen mislukt", t)
            } finally {
                drawn.countDown()
            }
        }
        return drawn
    }

    /** [ask], and on a background thread wait until it is done. The main thread never waits. */
    @JvmStatic
    fun now(context: Context) {
        val drawn = ask(context)
        if (Looper.myLooper() == Looper.getMainLooper()) return
        try {
            drawn.await(WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Once more after a tap on the widget at [tapped] (ms). Android's own home screen keeps new drawings back for a second
     * after a tap (it expects a screen to open) and sometimes shows the one it kept only with the next: a ticked row then
     * came without Undo. Blocks, so not on the main thread.
     */
    @JvmStatic
    fun afterHold(context: Context, tapped: Long) {
        try {
            val wait = tapped + holdMs - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(minOf(wait, holdMs))
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return
        }
        now(context)
    }

    /** After a test. */
    fun reset() {
        holdMs = HOLD_MS
    }
}
