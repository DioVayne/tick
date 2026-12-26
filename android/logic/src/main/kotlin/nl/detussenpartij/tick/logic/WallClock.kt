package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Wall-clock arithmetic in a time zone: a port of `setTimeZone`, `zonedParts`, `zonedToUtc`, `wallToUtc`,
 * `toWallInput` and `fromWallInput` (public/repeat.js) and `startOfDay` (public/calendar.js).
 *
 * The JavaScript keeps the zone in a global (`setTimeZone`) and reads "now" where it needs it. Here nothing is
 * global: every function takes the [ZoneId] (Tick's TIMEZONE setting, not the phone's zone) and the moment.
 * [zoneOrUtc] turns the setting into that [ZoneId].
 *
 * [toInstant] and [pickedToInstant] deliberately repeat the guesses of the JavaScript instead of using java.time's
 * own rules for a wall time that does not exist or exists twice (clock changes): the app, the PWA and the server
 * must agree on where a day starts and when a repeat falls. The golden fixtures (tools/golden.mjs) cover those
 * nights, east and west of UTC.
 *
 * A year is the year here. (In JavaScript the numbers go through `Date.UTC`, where the years 0-99 mean 1900-1999;
 * only the functions that read a text, [fromWallInput] and the end of a [RepeatRule], keep that.)
 */
object WallClock {
    /** UTC: what Tick calculates in without a zone, or with one it does not know. */
    val UTC: ZoneId = ZoneId.of("UTC")

    /**
     * The zone of a TIMEZONE setting (`setTimeZone`): empty or unknown becomes UTC, so that a typing error in the
     * setting does not stop the app.
     *
     * The JavaScript accepts what `Intl.DateTimeFormat` accepts, and so does this: an IANA name in any case
     * ("Europe/Amsterdam", "europe/amsterdam"), the old three-letter names ("PST"), and a fixed offset "+02:00",
     * "+0200" or "+02". Not "Z", "UTC+2" or "GMT+2", which java.time alone would take. One difference: java.time
     * stops at 18 hours from UTC, so "+19:00" to "+23:59" (valid in JavaScript, used nowhere) are UTC here.
     */
    fun zoneOrUtc(name: String?): ZoneId = zoneOrNull(name) ?: UTC

    /** [zoneOrUtc], but null for a name that says nothing here. */
    fun zoneOrNull(name: String?): ZoneId? {
        if (name.isNullOrEmpty()) return null
        val key = asciiLower(name)
        (ZONES[key] ?: OLD_NAMES[key])?.let { return ZoneId.of(it) }
        val (sign, hh, mm) = OFFSET.matchEntire(name)?.destructured ?: return null
        val h = hh.toInt()
        val mi = if (mm.isEmpty()) 0 else mm.toInt()
        val seconds = (h * 60 + mi) * 60
        if (h > 23 || mi > 59 || seconds > ZoneOffset.MAX.totalSeconds) return null
        return ZoneOffset.ofTotalSeconds(if (sign == "-") -seconds else seconds)
    }

    /** How far the wall clock in [zone] is ahead of UTC at [utcMs], in milliseconds (`offsetMs`). */
    fun offsetMs(utcMs: Long, zone: ZoneId): Long =
        zone.rules.getOffset(Instant.ofEpochMilli(utcMs)).totalSeconds * 1000L

    /** The wall clock in [zone] at [at] (`zonedParts`). */
    fun parts(at: Instant, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(at, zone)

    /**
     * The moment of a wall-clock time in [zone], to the minute (`zonedToUtc`): what the repeat rules use. On the night of a clock change the answer depends on the side of UTC, because the first guess reads
     * the offset at the wrong side of the change: a time that exists twice is the second one east of UTC (Amsterdam)
     * and the first one west of it (New York); a time that is skipped moves an hour forward east of UTC (02:30 is
     * 03:30) and an hour back west of it (02:30 is 01:30). The JavaScript does the same.
     */
    fun toInstant(wall: LocalDateTime, zone: ZoneId): Instant = Instant.ofEpochMilli(fromGuess(guess(wall), zone))

    /**
     * The moment of a wall-clock time that someone picks, to the minute (`wallToUtc`), the way a browser reads local
     * time: a time in the gap of the clock going forward moves up by the length of the gap (02:30 becomes 03:30), and
     * a time that exists twice is the first one.
     */
    fun pickedToInstant(wall: LocalDateTime, zone: ZoneId): Instant = Instant.ofEpochMilli(pickedFromGuess(guess(wall), zone))

    /**
     * The moment [day] starts in [zone] (`startOfDay`): the first moment that is on that day. Where the clock goes
     * forward at midnight (the Azores, Chile, Cuba) that is 01:00; where midnight comes twice, the first one. Not
     * [toInstant]: west of UTC that gives 23:00 of the evening before, and going from day to day then never gets on.
     */
    fun startOfDay(day: LocalDate, zone: ZoneId): Instant = pickedToInstant(day.atStartOfDay(), zone)

    /**
     * A moment as the wall clock "YYYY-MM-DDTHH:MM" in [zone] (`toWallInput`), the form of a date and time field;
     * "" without a moment. The year is written as it is, without leading zeros.
     */
    fun toWallInput(at: Instant?, zone: ZoneId): String {
        val p = parts(at ?: return "", zone)
        return "${p.year}-${Js.pad(p.monthValue)}-${Js.pad(p.dayOfMonth)}T${Js.pad(p.hour)}:${Js.pad(p.minute)}"
    }

    /**
     * The moment of a picked wall clock "YYYY-MM-DDTHH:MM" in [zone] (`fromWallInput`, read like [pickedToInstant]);
     * null when [value] is empty or does not start like that. As in the JavaScript, only the start has to fit
     * (seconds or a zone after it are ignored), and the numbers go through `Date.UTC`: a day or hour that is too
     * large runs over into the next month or day, and the years 0000-0099 are 1900-1999.
     */
    fun fromWallInput(value: String?, zone: ZoneId): Instant? {
        val (y, m, d, h, mi) = WALL_INPUT.find(value.orEmpty())?.destructured ?: return null
        return Instant.ofEpochMilli(pickedFromGuess(Js.utc(y.toInt(), m.toInt(), d.toInt(), h.toInt(), mi.toInt()), zone))
    }

    /**
     * `zonedToUtc` for a wall clock given as [guess]: the UTC moment that shows the same numbers. Two steps, each
     * with the offset the zone has at the moment found so far; that is all the JavaScript does.
     */
    internal fun fromGuess(guess: Long, zone: ZoneId): Long {
        val utc = guess - offsetMs(guess, zone)
        return guess - offsetMs(utc, zone)
    }

    /**
     * `wallToUtc` for a wall clock given as [guess]: tries the offsets of a day earlier and a day later, keeps the
     * moments that really show this wall clock and takes the first; when none does (the gap), the offset of the day
     * before decides.
     */
    internal fun pickedFromGuess(guess: Long, zone: ZoneId): Long {
        val before = offsetMs(guess - Js.DAY_MS, zone)
        val after = offsetMs(guess + Js.DAY_MS, zone)
        val hits = listOf(before, after).map { guess - it }.filter { offsetMs(it, zone) == guess - it }
        return hits.minOrNull() ?: (guess - before)
    }

    /** The UTC moment that shows the numbers of [wall], to the minute. */
    private fun guess(wall: LocalDateTime): Long = wall.truncatedTo(ChronoUnit.MINUTES).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun asciiLower(s: String): String = String(CharArray(s.length) { i -> s[i].let { if (it in 'A'..'Z') it + 32 else it } })

    private val ZONES: Map<String, String> by lazy { ZoneId.getAvailableZoneIds().associateBy(::asciiLower) }
    private val OLD_NAMES: Map<String, String> by lazy { ZoneId.SHORT_IDS.mapKeys { asciiLower(it.key) } }
    private val OFFSET = Regex("""([+-])([0-9]{2})(?::?([0-9]{2}))?""")
    private val WALL_INPUT = Regex("""^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2})""")
}
