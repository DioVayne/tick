package nl.detussenpartij.tick.logic

import java.time.DayOfWeek

/**
 * What the words of a rule are made of, without the words: "every 2 weeks on Monday and Wednesday" is
 * `Weeks(2, [MONDAY, WEDNESDAY])`. The PWA builds the sentence in `describeRule` and `quickRules`
 * (public/repeat.js) from the texts `rep.*` in public/i18n.js; the app does the same from this.
 *
 * Every text has a form for an [interval] of 1 (`rep.<name>_one`, "Every week on …") and one for more
 * (`rep.<name>_many`, "Every {n} weeks on …").
 */
sealed interface Rhythm {
    val interval: Int

    /** `rep.minutely`. */
    data class Minutes(override val interval: Int) : Rhythm

    /** `rep.hourly`. */
    data class Hours(override val interval: Int) : Rhythm

    /** `rep.daily`. */
    data class Days(override val interval: Int) : Rhythm

    /** `rep.weekly` on [days] (`{days}`: their names with ", " between). */
    data class Weeks(override val interval: Int, val days: List<DayOfWeek>) : Rhythm

    /** `rep.monthly` on a day of the month (`{on}` is `rep.the_day` with the ordinal of [day]). */
    data class MonthsOnDay(override val interval: Int, val day: Int) : Rhythm

    /**
     * `rep.monthly` on a weekday of the month (`{on}` is `rep.the_nth_weekday` with the ordinal of [nth] and the
     * name of [weekday]). [nth] is 1 to 4, or -1 for the last (`rep.last`).
     */
    data class MonthsOnWeekday(override val interval: Int, val nth: Int, val weekday: DayOfWeek) : Rhythm

    /** `rep.yearly` on a date (`{date}` is `rep.date` with [day] and the short name of [month], 1 to 12). */
    data class Years(override val interval: Int, val day: Int, val month: Int) : Rhythm
}

/**
 * What the short text of a rule is made of ([Repeat.describe]): the [rhythm], and with an [until] the sentence
 * `rep.until` ("{rule}, until {d} {month} {y}") or, when the end has a time, `rep.until_time` (with `{time}` as HH:MM)
 * around it.
 */
data class RuleText(val rhythm: Rhythm, val until: Until?)

/**
 * One of the quick choices of the repeat picker ([Repeat.quickRules]): the rule, and what its label is made of. The
 * PWA writes the weekday of these labels in full (`wd.long.*`); in [RuleText] it is short (`wd.short.*`).
 */
data class QuickRule(val rule: String, val label: Rhythm)

/** The unit of the "Custom…" panel of the repeat picker. */
enum class RepeatUnit(
    /** The name of the unit in the PWA, also in the texts `rep.unit.<key>_one` and `rep.unit.<key>_many`. */
    val key: String,
    val freq: Freq,
) {
    MINUTE("minuut", Freq.MINUTELY),
    HOUR("uur", Freq.HOURLY),
    DAY("dag", Freq.DAILY),
    WEEK("week", Freq.WEEKLY),
    MONTH("maand", Freq.MONTHLY),
    YEAR("jaar", Freq.YEARLY);

    companion object {
        fun of(freq: Freq): RepeatUnit = entries.first { it.freq == freq }
    }
}

/** Per month in the "Custom…" panel: on the day of the month of the start, or on its weekday (the 3rd Tuesday). */
enum class MonthMode(
    /** The name of the choice in the PWA. */
    val key: String,
) {
    DAY("dag"),
    WEEKDAY("weekdag"),
}

/**
 * The choices of the "Custom…" panel of the repeat picker ([Repeat.buildRule], [Repeat.customState]): every
 * [interval] [unit]; per week on [days] (none: the weekday of the start); per month by [monthMode].
 */
data class CustomRepeat(
    val interval: Int = 1,
    val unit: RepeatUnit = RepeatUnit.WEEK,
    val days: List<DayOfWeek> = emptyList(),
    val monthMode: MonthMode = MonthMode.DAY,
)
