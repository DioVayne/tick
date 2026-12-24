package nl.detussenpartij.tick.logic

import java.time.LocalTime

/**
 * The time a date without a time gets, the setting `reminderTime`: a port of `setDefaultTime` and `getDefaultTime`
 * (public/repeat.js). The JavaScript keeps it in a global; here [parse] gives the time and the caller passes it on.
 */
object DefaultTime {
    /** 09:00, when nothing (valid) is set. */
    val FALLBACK: LocalTime = LocalTime.of(9, 0)

    /** The setting "HH:MM" as a time (`setDefaultTime`); empty or not a time of the day becomes 09:00. */
    fun parse(hhmm: String?): LocalTime = clockTime(hhmm) ?: FALLBACK
}

/** "HH:MM" from 00:00 to 23:59, two digits each, or null: the check both `setDefaultTime` and `validReset` do. */
internal fun clockTime(s: String?): LocalTime? {
    val (h, mi) = HH_MM.matchEntire(s.orEmpty())?.destructured ?: return null
    return LocalTime.of(h.toInt(), mi.toInt())
}

private val HH_MM = Regex("""([01][0-9]|2[0-3]):([0-5][0-9])""")
