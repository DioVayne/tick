package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The Kotlin side of [MinuteClock]: the timer as "how to cancel", the zone as a question. The ticking itself is in MinuteClockGoldenTest. */
class MinuteClockTest {
    private var t = Instant.parse("2026-12-15T22:58:30Z") // 23:58:30 in Amsterdam
    private var zone = ZoneId.of("Europe/Amsterdam")
    private var due: Pair<Instant, () -> Unit>? = null
    private var set = 0
    private var cancelled = 0
    private val failed = mutableListOf<Exception>()
    private val clock = MinuteClock(
        now = { t },
        zone = { zone },
        setTimer = { ms, run ->
            set++
            due = t.plusMillis(ms) to run
            val cancel = { cancelled++; due = null }
            cancel
        },
        onError = { failed += it },
    )

    /** Lets the timer run at its moment. */
    private fun ring() {
        val (at, run) = due!!
        due = null
        t = at
        run()
    }

    @Test fun `ticks just past every minute and says when the day is new`() {
        val ticks = mutableListOf<MinuteClock.Tick>()
        clock.onMinute { ticks += it }
        clock.start()
        assertEquals(Instant.parse("2026-12-15T22:59:00.050Z"), due!!.first)
        ring()
        ring()
        assertEquals(
            listOf(MinuteClock.Tick(Instant.parse("2026-12-15T22:59:00.050Z"), newDay = false), MinuteClock.Tick(Instant.parse("2026-12-15T23:00:00.050Z"), newDay = true)),
            ticks,
        )
    }

    @Test fun `every new timer cancels the one before, stop cancels the last`() {
        clock.start()
        clock.start()
        assertEquals(2, set)
        assertEquals(1, cancelled)
        clock.stop()
        assertEquals(2, cancelled)
        assertNull(due)
        clock.stop() // nothing left to cancel
        assertEquals(2, cancelled)
    }

    @Test fun `a listener that fails goes to onError and the others are called`() {
        var called = 0
        clock.onMinute { throw IllegalStateException("broken") }
        clock.onMinute { called++ }
        clock.start()
        ring()
        assertEquals(1, called)
        assertEquals(listOf("broken"), failed.map { it.message })
    }

    @Test fun `the zone is asked again at every tick`() {
        val days = mutableListOf<Boolean>()
        clock.onMinute { days += it.newDay }
        clock.start()
        zone = ZoneId.of("Pacific/Kiritimati") // the 16th there already
        ring()
        ring()
        assertEquals(listOf(true, false), days)
    }

    @Test fun `the time to the next whole minute`() {
        assertEquals(60_000, MinuteClock.msToNextMinute(Instant.parse("2026-12-15T13:50:00Z")))
        assertEquals(15_000, MinuteClock.msToNextMinute(Instant.parse("2026-12-15T13:50:45Z")))
        assertEquals(1, MinuteClock.msToNextMinute(Instant.parse("2026-12-15T13:50:59.999Z")))
    }
}
