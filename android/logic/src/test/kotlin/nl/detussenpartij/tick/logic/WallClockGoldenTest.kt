package nl.detussenpartij.tick.logic

import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

/** [WallClock], [DefaultTime] and [WeekStart] against public/repeat.js (golden/repeat.json). */
class WallClockGoldenTest {
    private val golden = Golden.load("repeat")

    /** `setTimeZone`: what the wall clock says at noon UTC in winter and in summer once the zone is set. */
    @Test fun zoneOrUtc() = golden.each("zones") { c ->
        val zone = WallClock.zoneOrUtc(c.stringOrNull("name"))
        c.expect(mapOf(
            "winter" to WallClock.toWallInput(Instant.parse("2021-01-15T12:00:00Z"), zone),
            "summer" to WallClock.toWallInput(Instant.parse("2021-07-15T12:00:00Z"), zone),
        ))
    }

    /** `setDefaultTime` and `getDefaultTime`. */
    @Test fun defaultTime() = golden.each("defaultTimes") { c ->
        val time = DefaultTime.parse(c.stringOrNull("value"))
        c.expect(mapOf("h" to time.hour, "mi" to time.minute))
    }

    /** `weekdayOrder`, `chipDays` and `setWeekStart`: one order for all three. */
    @Test fun weekStart() = golden.each("weekStarts") { c ->
        val order = WeekStart.of(c.stringOrNull("value")).days.map { it.value - 1 }
        c.expect(mapOf("weekdayOrder" to order, "chipDays" to order, "setWeekStart" to order))
    }

    /** `zonedParts`. */
    @Test fun parts() = golden.each("parts") { c ->
        val p = WallClock.parts(c.instant("at"), c.zone())
        c.expect(mapOf("wall" to p.withSecond(0).withNano(0).toString(), "wd" to p.dayOfWeek.value - 1))
    }

    /** `zonedToUtc`. */
    @Test fun toInstant() = golden.each("toUtc") { c ->
        c.expect(Golden.iso(WallClock.toInstant(LocalDateTime.parse(c.string("wall")), c.zone())))
    }

    /** `wallToUtc`. */
    @Test fun pickedToInstant() = golden.each("picked") { c ->
        c.expect(Golden.iso(WallClock.pickedToInstant(LocalDateTime.parse(c.string("wall")), c.zone())))
    }

    /** `toWallInput`; the JavaScript reads the moment from a text, where empty is "no moment". */
    @Test fun toWallInput() = golden.each("wallInputs") { c ->
        val at = c.stringOrNull("at")?.ifEmpty { null }?.let(Instant::parse)
        c.expect(WallClock.toWallInput(at, c.zone()))
    }

    /** `fromWallInput`. */
    @Test fun fromWallInput() = golden.each("fromWallInputs") { c ->
        c.expect(WallClock.fromWallInput(c.stringOrNull("value"), c.zone())?.let(Golden::iso))
    }
}
