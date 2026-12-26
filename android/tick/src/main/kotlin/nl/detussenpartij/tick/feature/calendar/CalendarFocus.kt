package nl.detussenpartij.tick.feature.calendar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.logic.Appointment
import java.time.LocalDate

/**
 * An appointment the Calendar was opened for (`showBusy` in public/calendarview.js): the argument of its screen is then
 * the day and which appointment it is, as the key of its line in the agenda has it.
 */
internal object CalendarFocus {
    /** How often one was asked for: the same one a second time comes into view again. */
    var asked by mutableIntStateOf(0)
        private set

    /** The argument that opens the Calendar with [ev] of [day] in view. */
    fun ask(day: LocalDate, ev: Appointment): String {
        asked++
        return of(day, ev)
    }

    fun of(day: LocalDate, ev: Appointment): String = listOf(day, ev.feed, ev.start.toEpochMilli(), ev.end.toEpochMilli(), ev.title).joinToString("|")

    /** The day [arg] opens on: the whole of it, or what comes before the appointment. */
    fun day(arg: String?): String? = arg?.substringBefore('|')

    /** The key of the line of the appointment in [arg], or null when it names none. */
    fun line(arg: String?): String? = arg?.takeIf { '|' in it }?.let(::key)

    /** The key of a line in the agenda, for what [of] gives. */
    fun key(of: String): String = "e:$of"
}
