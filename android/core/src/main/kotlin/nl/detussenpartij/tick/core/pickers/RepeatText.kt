package nl.detussenpartij.tick.core.pickers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import nl.detussenpartij.tick.logic.InvalidRepeatRule
import nl.detussenpartij.tick.logic.QuickRule
import nl.detussenpartij.tick.logic.Repeat
import nl.detussenpartij.tick.logic.RepeatUnit
import nl.detussenpartij.tick.logic.Rhythm
import nl.detussenpartij.tick.logic.RuleText
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * A repeat rule in words: the one place where what `logic.Repeat` gives ([Rhythm], [RuleText], [QuickRule]) becomes a
 * sentence, as `describeRule` and `quickRules` of public/repeat.js make it from the texts `rep.*`. Use it wherever a
 * rule is shown: the Repeat line of a task, the repeat picker, a task row.
 *
 * @param language the language of the app's texts (`nl` or anything else): it decides the ordinals ("3e", "3rd"), as
 *   `ordinal` in public/i18n.js does.
 * @param string the text of a resource with its variables filled in, in the order `tools/i18n-android.mjs` numbers
 *   them (the order of the English text).
 */
class RepeatText(private val texts: RepeatTexts, language: String, private val string: (id: Int, args: Array<out Any>) -> String) {
    private val dutch = language == "nl"

    private fun t(id: Int, vararg args: Any): String = string(id, args)

    /** "1st", "2nd", "3rd", "4th" or "1e", "2e"; -1 is "last" (`ordinal`). */
    fun ordinal(n: Int): String {
        if (n == -1) return t(texts.last)
        if (dutch) return "${n}e"
        val suffix = if (n % 100 in 11..13) "th" else when (n % 10) {
            1 -> "st"
            2 -> "nd"
            3 -> "rd"
            else -> "th"
        }
        return "$n$suffix"
    }

    /** "Mon" (`wd.short.*`). */
    fun shortDay(day: DayOfWeek): String = t(texts.weekdaysShort[day.value - 1])

    /** "Monday" (`wd.long.*`). */
    fun longDay(day: DayOfWeek): String = t(texts.weekdaysLong[day.value - 1])

    /** "Jan" (`month.short.*`); [month] is 1 to 12. */
    fun shortMonth(month: Int): String = t(texts.monthsShort[month - 1])

    /** "week" or "weeks", by [n]: the units of the Custom panel (`rep.unit.*`). */
    fun unit(unit: RepeatUnit, n: Int): String = texts.units.getValue(unit).let { t(if (n == 1) it.one else it.many) }

    /** "on the 15th": the first choice per month in the Custom panel (`rep.opt_day`). */
    fun onDay(day: Int): String = t(texts.optDay, ordinal(day))

    /** "on the 3rd Tue": the second choice per month in the Custom panel (`rep.opt_nth`). */
    fun onWeekday(nth: Int, weekday: DayOfWeek): String = t(texts.optNth, ordinal(nth), shortDay(weekday))

    /**
     * "Every 2 weeks on Mon, Wed". The weekdays are short, as in the line of a task; [longDays] writes them in full,
     * as the quick choices of the picker do.
     */
    fun rhythm(rhythm: Rhythm, longDays: Boolean = false): String {
        fun day(d: DayOfWeek) = if (longDays) longDay(d) else shortDay(d)
        return when (rhythm) {
            is Rhythm.Minutes -> every(texts.minutely, rhythm.interval)
            is Rhythm.Hours -> every(texts.hourly, rhythm.interval)
            is Rhythm.Days -> every(texts.daily, rhythm.interval)
            is Rhythm.Weeks -> every(texts.weekly, rhythm.interval, rhythm.days.joinToString(", ") { day(it) })
            is Rhythm.MonthsOnDay -> every(texts.monthly, rhythm.interval, t(texts.theDay, ordinal(rhythm.day)))
            is Rhythm.MonthsOnWeekday -> every(texts.monthly, rhythm.interval, t(texts.theNthWeekday, ordinal(rhythm.nth), day(rhythm.weekday)))
            is Rhythm.Years -> every(texts.yearly, rhythm.interval, t(texts.date, rhythm.day.toString(), shortMonth(rhythm.month)))
        }
    }

    /** The label of a quick choice of the picker: its weekday in full. */
    fun quick(choice: QuickRule): String = rhythm(choice.label, longDays = true)

    /** The short text of a rule, with its end: "Every day, until 31 Dec 2030" (`describeRule`). */
    fun describe(text: RuleText): String {
        val rule = rhythm(text.rhythm)
        val until = text.until ?: return rule
        val day = until.day
        val time = until.time
        return if (time == null) t(texts.until, rule, day.dayOfMonth.toString(), shortMonth(day.monthValue), day.year.toString())
        else t(texts.untilTime, rule, day.dayOfMonth.toString(), shortMonth(day.monthValue), day.year.toString(), clock(time.hour, time.minute))
    }

    /**
     * The short text of the rule of a task that started at [start] (`repeat.start`, or the reminder of a task that is
     * still being made); null when [rule] is not a rule Tick knows, so that the caller can show nothing instead of an
     * error.
     */
    fun describe(rule: String, start: Instant, zone: ZoneId): String? =
        try { describe(Repeat.describe(rule, start, zone)) } catch (_: InvalidRepeatRule) { null }

    private fun every(text: OneOrMany, n: Int, vararg rest: Any): String = if (n == 1) t(text.one, *rest) else t(text.many, n.toString(), *rest)

    internal companion object {
        fun clock(hour: Int, minute: Int): String = hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0')
    }
}

/** The [RepeatText] of the app's texts in the language of the screen. */
@Composable
fun rememberRepeatText(): RepeatText {
    val texts = LocalRepeatTexts.current
    val resources = LocalResources.current
    val language = pickerLanguage()
    return remember(texts, resources, language) {
        RepeatText(texts, language) { id, args -> if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args) }
    }
}

/** The language of the app's texts, as the task screens read it: `nl` for Dutch, anything else is English. */
@Composable
internal fun pickerLanguage(): String = LocalConfiguration.current.locales[0].language
