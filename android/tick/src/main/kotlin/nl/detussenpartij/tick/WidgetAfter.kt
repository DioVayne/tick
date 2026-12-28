package nl.detussenpartij.tick

import android.content.Context
import android.util.Log
import nl.detussenpartij.tick.core.sync.Aftermath
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * What follows a tick or an undo in the widget, after the tap itself has been handled: the second drawing when the home
 * screen lets go of the tap ([WidgetDraw.afterHold]), the ticked row that leaves when the time for Undo is over, and a
 * round of the sync when the change was not sent by then. On a thread of its own for each tap, so the next tap never
 * waits for it; [Aftermath] keeps the app awake meanwhile.
 *
 * Nothing here is what the tap is about: the tick or the undo is in the store before this begins. When the process is
 * ended in between, a job of [Aftermath] brings the app back: [afterwards] then draws the widget as it should be (and
 * `:core` sends what waits); the row's own time is kept with it (`Prefs.pending`), so also any other drawing leaves it out then.
 */
internal object WidgetAfter {
    /** A little after the time for Undo, or the row would be drawn once more. */
    private const val MARGIN_MS = 100L

    /** Where [ActionReceiver] handles the taps themselves: one thread, so tick, undo and tick again go in that order. What runs here is quick, and pinned. */
    @JvmField
    val TAPS: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "tick-widget-tap").apply { isDaemon = true } }

    @Volatile private var pool: ExecutorService = threads()

    private fun threads(): ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "tick-widget-after").apply { isDaemon = true } }

    /** After a tick at [tapped] (ms). Not on the main thread; returns at once. */
    @JvmStatic
    fun tick(app: Context, tapped: Long) = follow(app) {
        WidgetDraw.afterHold(app, tapped)
        clear(app, tapped)
        // What the data layer could not send yet goes along now, and the widget then shows what the server has (a
        // repeating task on its next time). Nothing when it was sent already.
        LegacyTasks.of(app).syncAfter(tapped)
    }

    /** After an undo at [tapped] (ms). Not on the main thread; returns at once. */
    @JvmStatic
    fun undo(app: Context, tapped: Long) = follow(app) {
        WidgetDraw.afterHold(app, tapped)
        LegacyTasks.of(app).syncAfter(tapped)
    }

    /** In a new process, when the last one was ended after a tap: the rows that were held leave when their time is over. */
    fun afterwards(app: Context) = LegacyTasks.pin(app) {
        if (!LegacyWidget.on(app)) return@pin
        val pending = Prefs.pending(app)
        val last = pending.keys().asSequence().map { pending.optLong(it) }.maxOrNull()
        val now = System.currentTimeMillis()
        // Nothing is held (any more: it was undone), but the line on top still waits for the end of that time.
        val tapped = Prefs.pendingLine(app).optLong("at")
        if (last == null) WidgetDraw.now(app)
        // A clock that was set back must not keep this waiting.
        if (last != null || now - tapped in 0..UndoPlan.UNDO_WINDOW_MS) clear(app, minOf(maxOf(last ?: 0, tapped), now))
    }.run()

    /** Waits until the time for Undo of a tick at [ticked] is over, and draws the widget without what is held no longer. */
    private fun clear(app: Context, ticked: Long) {
        val wait = ticked + UndoPlan.UNDO_WINDOW_MS + MARGIN_MS - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(minOf(wait, UndoPlan.UNDO_WINDOW_MS + MARGIN_MS))
        Prefs.dropPending(app, null, System.currentTimeMillis())
        WidgetDraw.now(app)
    }

    /** [work] for the login of the tap: once that is over it draws and sends nothing any more. */
    private fun follow(app: Context, work: () -> Unit) {
        val held = Aftermath.hold(app)
        val pinned = LegacyTasks.pin(app) {
            try {
                work()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (t: Throwable) {
                Log.w("Tick", "Widget bijwerken na een tik mislukt", t)
            }
        }
        pool.execute {
            try {
                pinned.run()
            } finally {
                held.end()
            }
        }
    }

    /** After a test: nothing of it goes on in the next. Gives what was going on, so the test can wait until that has stopped. */
    fun reset(): ExecutorService = pool.also {
        it.shutdownNow()
        pool = threads()
    }
}
