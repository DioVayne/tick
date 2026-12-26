package nl.detussenpartij.tick.core.tasklist

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Dates and times as the web app writes them (`fmt`, `fmtTime` and `fmtDay` in public/render.js): Dutch as in the
 * Netherlands, anything else as British English, always the 24-hour clock, in Tick's own time zone.
 *
 * @param language the language of the app's texts (`nl` or anything else).
 */
class TaskTimes(val zone: ZoneId, language: String) {
    val locale: Locale = if (language == "nl") Locale.forLanguageTag("nl-NL") else Locale.UK
    private val full = DateTimeFormatter.ofPattern(shortDay(locale) + ", HH:mm", locale).withZone(zone)
    private val time = DateTimeFormatter.ofPattern("HH:mm", locale).withZone(zone)
    private val day = DateTimeFormatter.ofPattern("EEEE d MMMM", locale).withZone(zone)

    /** "Wed, 9 Dec, 14:00" / "wo 9 dec, 14:00". */
    fun full(at: Instant): String = full.format(at).replace(".", "")

    /** "14:00". */
    fun time(at: Instant): String = time.format(at)

    /** "Wednesday 9 December" / "Woensdag 9 december": the line on top of Today. */
    fun day(at: Instant): String = day.format(at).replaceFirstChar { it.titlecase(locale) }

    override fun equals(other: Any?): Boolean = other is TaskTimes && other.zone == zone && other.locale == locale
    override fun hashCode(): Int = zone.hashCode() * 31 + locale.hashCode()

    companion object {
        /** The pattern of a day with its short name: English has a comma after the name ("Wed, 9 Dec"), Dutch has none ("wo 9 dec"). */
        fun shortDay(locale: Locale): String = if (locale.language == "nl") "EEE d MMM" else "EEE, d MMM"
    }
}
