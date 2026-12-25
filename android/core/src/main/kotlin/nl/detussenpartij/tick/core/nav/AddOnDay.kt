package nl.detussenpartij.tick.core.nav

import java.time.LocalDate

/**
 * The hook for "a new task on this day": the Calendar offers its button only while some feature draws the destination
 * [DEST], and opens it with the chosen day as its argument. The sheet for a new task takes a task view today, not a
 * day; the feature that owns that sheet adds this destination (an overlay, as [Dest.ADD]) and reads the day with [day].
 */
object AddOnDay {
    /** Argument: [arg], a day as `2030-01-12`. */
    const val DEST = "add-on-day"

    fun arg(day: LocalDate): String = day.toString()

    /** The day in [arg], or null when it is not a day. */
    fun day(arg: String?): LocalDate? = try {
        arg?.let(LocalDate::parse)
    } catch (_: Exception) {
        null
    }
}
