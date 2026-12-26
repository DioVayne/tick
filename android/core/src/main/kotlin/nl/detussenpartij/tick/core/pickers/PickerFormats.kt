package nl.detussenpartij.tick.core.pickers

import nl.detussenpartij.tick.core.tasklist.TaskTimes
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Dates and times as the pickers of the web app write them (the `Intl.DateTimeFormat`s of public/datepicker.js):
 * Dutch as in the Netherlands, anything else as British English, always the 24-hour clock. The days and times here
 * are wall-clock values: the caller has already put them in Tick's time zone.
 *
 * @param language the language of the app's texts (`nl` or anything else).
 */
class PickerFormats(language: String) {
    val locale: Locale = if (language == "nl") Locale.forLanguageTag("nl-NL") else Locale.UK
    private val month = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
    private val day = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", locale)
    private val summary = DateTimeFormatter.ofPattern(TaskTimes.shortDay(locale), locale)
    private val date = DateTimeFormatter.ofPattern("d MMM yyyy", locale)

    /** "January 2030" / "Januari 2030": the title above a month. */
    fun month(month: YearMonth): String = this.month.format(month).replaceFirstChar { it.titlecase(locale) }

    /** "Mon" / "ma": the name above a column of the month. */
    fun weekday(day: DayOfWeek): String = day.getDisplayName(TextStyle.SHORT, locale).replace(".", "")

    /** "Wednesday 9 January 2030" / "woensdag 9 januari 2030": what a screen reader says for a day. */
    fun day(day: LocalDate): String = this.day.format(day)

    /** "Wed, 9 Jan" / "wo 9 jan": the day in the line that sums up what is picked. */
    fun summary(day: LocalDate): String = summary.format(day).replace(".", "")

    /** "9 Jan 2030" / "9 jan 2030": a day with its year (the end of a repeat). */
    fun date(day: LocalDate): String = date.format(day).replace(".", "")

    /** "09:05". */
    fun time(time: LocalTime): String = RepeatText.clock(time.hour, time.minute)

    override fun equals(other: Any?): Boolean = other is PickerFormats && other.locale == locale
    override fun hashCode(): Int = locale.hashCode()
}
