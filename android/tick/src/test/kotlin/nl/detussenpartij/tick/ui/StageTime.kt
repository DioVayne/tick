package nl.detussenpartij.tick.ui

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext

/**
 * The time of the screen of a test ([appStage]): what the app there waits for with `delay` (is this finger held, has
 * typing rested, may the message go) comes when the test lets the screen go on, on the thread of the test.
 *
 * It runs with the real time, and stands still between two frames: [frame] adds what really went by since the last one,
 * and no more than one frame of a phone. With the plain `Dispatchers.Unconfined` those waits ran in real time on a
 * thread of their own: on a busy machine a tap became a long press, because the test did not get its turn between
 * "finger down" and "finger up", and a message was gone before the test could look.
 *
 * Everything else is as with `Dispatchers.Unconfined`: it goes on at once, on the thread that asks.
 */
@OptIn(InternalCoroutinesApi::class, ExperimentalCoroutinesApi::class)
internal class StageTime : CoroutineDispatcher(), Delay {
    private class Timer(val at: Long, val order: Long, val run: () -> Unit)

    private val timers = PriorityQueue(compareBy(Timer::at, Timer::order))
    private var now = 0L
    private var count = 0L
    private var last = System.nanoTime()

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = false

    // Only `yield` comes here; Unconfined knows how.
    override fun dispatch(context: CoroutineContext, block: Runnable) = Dispatchers.Unconfined.dispatch(context, block)

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val timer = plan(timeMillis) { with(continuation) { resumeUndispatched(Unit) } }
        continuation.invokeOnCancellation { timer.dispose() }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle = plan(timeMillis, block::run)

    private fun plan(ms: Long, run: () -> Unit): DisposableHandle = synchronized(timers) {
        val at = if (ms >= Long.MAX_VALUE / NANOS - now / NANOS) Long.MAX_VALUE else now + ms * NANOS
        val timer = Timer(at, count++, run)
        timers += timer
        DisposableHandle { synchronized(timers) { timers -= timer } }
    }

    /** One frame further. */
    fun frame() {
        val real = System.nanoTime()
        val gone = (real - last).coerceAtMost(FRAME)
        last = real
        pass(gone)
    }

    /** The test waited [ms] on purpose: the screen did too. */
    fun waited(ms: Long) {
        last = System.nanoTime()
        pass(ms * NANOS)
    }

    private fun pass(ns: Long) {
        val until = synchronized(timers) { now + ns }
        while (true) {
            val next = synchronized(timers) {
                timers.peek()?.takeIf { it.at <= until }?.also { timers.poll(); now = maxOf(now, it.at) } ?: run { now = until; null }
            } ?: return
            next.run()
        }
    }

    private companion object {
        const val NANOS = 1_000_000L
        const val FRAME = 16 * NANOS
    }
}
