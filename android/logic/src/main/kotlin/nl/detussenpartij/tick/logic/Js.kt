package nl.detussenpartij.tick.logic

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The few pieces of JavaScript's `Date`, `Number` and `String` that the rules in public/ lean on, with the same
 * corners, so that a port gives the answer of the JavaScript for every input and not only for the sensible ones.
 *
 * One rule for every port that has no place here: in a regular expression write `[0-9]`, never `\d`. In JavaScript and
 * on the JVM (where these tests run) `\d` is 0-9, but on Android it also takes the digits of other scripts, and
 * `toInt()` reads those as numbers: "٢" would be a valid interval on the phone and nowhere else.
 */
internal object Js {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L

    /**
     * `Date.UTC(y, m - 1, d, h, mi)`: the moment of a date and time in UTC, in milliseconds. A number that is too large
     * or too small runs over (day 0 is the last day of the month before, day 32 of January is 1 February, month 13 is
     * January of the next year), and the years 0-99 mean 1900-1999.
     */
    fun utc(y: Int, m: Int, d: Int, h: Int = 0, mi: Int = 0): Long =
        LocalDateTime.of(if (y in 0..99) 1900 + y else y, 1, 1, 0, 0)
            .plusMonths(m - 1L).plusDays(d - 1L).plusHours(h.toLong()).plusMinutes(mi.toLong())
            .toEpochSecond(ZoneOffset.UTC) * 1000L

    /** The number of a day, counted from 1 January 1970 (`dayNum`). */
    fun dayNum(y: Int, m: Int, d: Int): Long = Math.floorDiv(utc(y, m, d), DAY_MS)

    /** The day in UTC of a moment in milliseconds (`new Date(ms)` and its `getUTC…`). */
    fun date(ms: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(ms, DAY_MS))

    /** How many days month [m] of year [y] has (`daysIn`); through [utc], so a year 0-99 is 1900-1999 here too. */
    fun daysIn(y: Int, m: Int): Int = date(utc(y, m + 1, 0)).dayOfMonth

    /** The weekday of a day number, 0 = Monday (`wdOf`). */
    fun weekday(dayNum: Long): Int = Math.floorMod(dayNum + 3, 7L).toInt()

    /** `String(n).padStart(width, '0')`. */
    fun pad(n: Int, width: Int = 2): String = n.toString().padStart(width, '0')

    /**
     * `String.prototype.trim`. Not Kotlin's `trim()`: JavaScript also takes off a byte order mark (U+FEFF) and leaves
     * the control characters U+001C to U+001F.
     */
    fun trim(s: String): String = s.trim(::isSpace)

    private fun isSpace(c: Char): Boolean =
        c in '\u0009'..'\u000D' || c == ' ' || c == '\u00A0' || c == '\u1680' || c in '\u2000'..'\u200A' ||
            c == '\u2028' || c == '\u2029' || c == '\u202F' || c == '\u205F' || c == '\u3000' || c == '\uFEFF'
}
