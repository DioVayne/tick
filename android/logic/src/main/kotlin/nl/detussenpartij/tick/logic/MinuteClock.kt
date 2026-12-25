package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The minute clock: a port of `createClock` of public/clock.js. Tick can be open for hours; everything that shows
 * "now" or "today" (the now-line of the agenda, slots that have passed, the calendar, the list Today) has to move
 * along. This clock ticks on every whole minute and says whether it is a new day in Tick's time zone.
 *
 * Timers do not run while the device sleeps; so the app calls [check] too when it comes back (on resume), and the
 * clock then sees at once whether the minute or the day moved. That wiring (`startClock` in the PWA: the page becoming
 * visible or getting the focus) is the app's own, as is the one clock of the app (`clock`, `onMinute`).
 *
 * Time and timer are given, so it can be tested with a clock in one's own hand. Like the JavaScript it is made for
 * one thread: call everything, and let the timer run, on the same one.
 *
 * @param now the moment it is
 * @param zone Tick's time zone, asked at every tick: when the setting changes the clock follows, and says "new day"
 *   when the date is another one there
 * @param setTimer runs `run` once after `delayMs` and gives back how to cancel that; cancelling a timer that has run
 *   already is asked too and has to be harmless
 * @param onError what to do with a listener that fails (the PWA writes it to the console); the others are still called
 */
class MinuteClock(
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
    private val setTimer: (delayMs: Long, run: () -> Unit) -> () -> Unit,
    private val onError: (Exception) -> Unit = { it.printStackTrace() },
) {
    /** What a listener hears on a new minute: the moment, and whether the day is another one than at the tick before. */
    data class Tick(val now: Instant, val newDay: Boolean)

    private val listeners = LinkedHashSet<(Tick) -> Unit>()
    private var minute = minuteOf(now())
    private var today = dayOf(now())
    private var cancel: (() -> Unit)? = null

    /**
     * Looks whether the minute (or the day) moved and then calls everyone; plans the next tick. Also when the clock
     * was stopped or never started: a check starts it (as in the PWA).
     */
    fun check() {
        val t = now()
        val m = minuteOf(t)
        if (m != minute) {
            minute = m
            val d = dayOf(t)
            val newDay = d != today
            today = d
            // A copy: who unsubscribes during the tick is still called this time, who subscribes is not yet.
            for (listener in listeners.toList()) {
                try { listener(Tick(t, newDay)) } catch (e: Exception) { onError(e) }
            }
        }
        schedule()
    }

    /** Starts ticking; once more sets the timer anew. */
    fun start() = schedule()

    /** Stops ticking. The listeners stay. */
    fun stop() {
        cancel?.invoke()
        cancel = null
    }

    /**
     * Calls [listener] on every new minute; gives back how to unsubscribe. The same listener twice is called once
     * (and is gone after one unsubscribe).
     */
    fun onMinute(listener: (Tick) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    private fun schedule() {
        cancel?.invoke()
        cancel = setTimer(msToNextMinute(now()) + PAST_THE_MINUTE_MS, ::check)
    }

    private fun dayOf(at: Instant): LocalDate = WallClock.parts(at, zone()).toLocalDate()

    companion object {
        /** Just past the minute, so that the minute is sure to be the next one when the timer runs. */
        private const val PAST_THE_MINUTE_MS = 50L

        private fun minuteOf(at: Instant): Long = Math.floorDiv(at.toEpochMilli(), Js.MINUTE_MS)

        /**
         * The time to the next whole minute in milliseconds (`msToNextMinute`): 60 000 on a whole minute, never less
         * than 1. (Before 1970 it is the time to the minute after the next one, as in the JavaScript: the rest of a
         * division is negative there.)
         */
        fun msToNextMinute(now: Instant): Long = (Js.MINUTE_MS - now.toEpochMilli() % Js.MINUTE_MS).let { if (it == 0L) Js.MINUTE_MS else it }
    }
}
