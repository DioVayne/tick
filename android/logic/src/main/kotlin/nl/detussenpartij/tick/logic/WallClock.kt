package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Wall-clock arithmetic in a time zone: a port of `zonedParts`, `zonedToUtc` (public/repeat.js) and `startOfDay`
 * (public/calendar.js).
 *
 * The JavaScript keeps the zone in a global (`setTimeZone`) and reads "now" where it needs it. Here nothing is
 * global: every function takes the [ZoneId] (Tick's TIMEZONE setting, not the phone's zone) and the moment.
 *
 * [toInstant] deliberately repeats the two-step guess of the JavaScript instead of using java.time's own rules for
 * a wall time that does not exist or exists twice (clock changes): the app, the PWA and the server must agree on
 * where a day starts. The golden fixtures (tools/golden.mjs) cover those nights.
 */
object WallClock {
    /** How far the wall clock in [zone] is ahead of UTC at [utcMs], in milliseconds (`offsetMs`). */
    fun offsetMs(utcMs: Long, zone: ZoneId): Long =
        zone.rules.getOffset(Instant.ofEpochMilli(utcMs)).totalSeconds * 1000L

    /** The wall clock in [zone] at [at] (`zonedParts`). */
    fun parts(at: Instant, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(at, zone)

    /** The moment of a wall-clock time in [zone], to the minute (`zonedToUtc`). */
    fun toInstant(wall: LocalDateTime, zone: ZoneId): Instant {
        val guess = wall.withSecond(0).withNano(0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val utc = guess - offsetMs(guess, zone)
        return Instant.ofEpochMilli(guess - offsetMs(utc, zone))
    }

    /** The moment [day] starts in [zone] (`startOfDay`). */
    fun startOfDay(day: LocalDate, zone: ZoneId): Instant = toInstant(day.atStartOfDay(), zone)
}
