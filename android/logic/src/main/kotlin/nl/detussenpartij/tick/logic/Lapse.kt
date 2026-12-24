package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * A missed day lapses: a port of public/lapse.js (Q-50).
 *
 * A repeating task in the "all" mode (a time and a place or trigger) that still waits this time lapses at the "day
 * reset" of its owner (the setting "When does a task lapse?", 04:00 unless set, not midnight because of nights out
 * and night shifts). It then moves on to the next time without being ticked; the server does that (src/lapse.ts).
 *
 * The JavaScript reads the zone from the global of repeat.js; here it is passed in, with the moment.
 */
object Lapse {
    /** The default day reset, "HH:MM" in the zone of the owner (`DAY_RESET`). */
    const val DAY_RESET = "04:00"

    /**
     * An occurrence gets at least this long (`LAPSE_GAP_MS`, four hours): it lapses at the first day reset that is at
     * least this much later. With 04:00 everything up to and including midnight lapses the next morning at 04:00; an
     * occurrence after midnight (02:00, say) gets the day after, and does not lapse after two hours.
     */
    const val GAP_MS = 4 * Js.HOUR_MS

    /** [DAY_RESET] as a time. */
    val DEFAULT_RESET: LocalTime = LocalTime.parse(DAY_RESET)

    /** Is this a valid day reset, "HH:MM"? (`validReset`) */
    fun validReset(s: String?): Boolean = clockTime(s) != null

    /** The day reset of a setting; one that is missing or not valid counts as [DAY_RESET], as in the JavaScript. */
    fun resetTime(setting: String?): LocalTime = clockTime(setting) ?: DEFAULT_RESET

    /**
     * When the occurrence at [occurrence] lapses (`lapseAt`): the first day reset [reset] on the wall clock of [zone]
     * that falls at least [GAP_MS] after it. A reset in the gap or the double hour of a clock change is what
     * [WallClock.toInstant] makes of it. Only the hour and minute of [reset] count.
     */
    fun lapseAt(occurrence: Instant, zone: ZoneId, reset: LocalTime = DEFAULT_RESET): Instant {
        val from = occurrence.toEpochMilli() + GAP_MS
        val day = dayOf(from, zone)
        val same = resetOn(day, reset, zone)
        return Instant.ofEpochMilli(if (same >= from) same else resetOn(day.plusDays(1), reset, zone))
    }

    /**
     * From which moment an occurrence has not lapsed yet at [now] (`openAfter`): an occurrence lapses ([lapseAt] is
     * now or earlier) exactly when it falls [GAP_MS] or more before the last day reset up to now. The next open
     * occurrence is therefore the first one after this moment.
     */
    fun openAfter(now: Instant, zone: ZoneId, reset: LocalTime = DEFAULT_RESET): Instant {
        val nowMs = now.toEpochMilli()
        val day = dayOf(nowMs, zone)
        val today = resetOn(day, reset, zone)
        return Instant.ofEpochMilli((if (today <= nowMs) today else resetOn(day.minusDays(1), reset, zone)) - GAP_MS)
    }

    private fun dayOf(ms: Long, zone: ZoneId): LocalDate = WallClock.parts(Instant.ofEpochMilli(ms), zone).toLocalDate()

    private fun resetOn(day: LocalDate, reset: LocalTime, zone: ZoneId): Long =
        WallClock.toInstant(day.atTime(reset.hour, reset.minute), zone).toEpochMilli()
}
