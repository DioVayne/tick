package nl.detussenpartij.tick.core.pickers

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import nl.detussenpartij.tick.logic.RepeatUnit

/**
 * The texts of the date and time pickers, as string resources of the app (`:core` has no texts of its own: they come
 * from public/i18n.js into the app module). The names say which key of i18n.js each one is. The shell provides them
 * through [LocalPickerTexts].
 */
@Immutable
class PickerTexts(
    /** "Pick a date" (dp.title). */
    @param:StringRes val title: Int,
    /** "Previous month" (dp.prev). */
    @param:StringRes val prev: Int,
    /** "Next month" (dp.next). */
    @param:StringRes val next: Int,
    /** "Time" (dp.time). */
    @param:StringRes val time: Int,
    /** "Clear" (dp.clear). */
    @param:StringRes val clear: Int,
    /** "Done" (dp.done). */
    @param:StringRes val done: Int,
    /** "Cancel" (dialog.cancel). */
    @param:StringRes val cancel: Int,
    /** "Today" (dp.today). */
    @param:StringRes val today: Int,
    /** "Tomorrow" (dp.tomorrow). */
    @param:StringRes val tomorrow: Int,
    /** "Next week" (dp.next_week). */
    @param:StringRes val nextWeek: Int,
    /** "Change" (dp.change). */
    @param:StringRes val change: Int,
    /** "Quick:" (dp.quick). */
    @param:StringRes val quick: Int,
    /** "Quick times" (dp.quick_times). */
    @param:StringRes val quickTimes: Int,
    /** "Back to the calendar" (dp.back_calendar). */
    @param:StringRes val backCalendar: Int,
    /** "Hour" (tp.hour). */
    @param:StringRes val hour: Int,
    /** "Minutes" (tp.minutes). */
    @param:StringRes val minutes: Int,
    /** "{h} o'clock" (tp.hour_aria). */
    @param:StringRes val hourNamed: Int,
    /** "Type the time" (tp.type). */
    @param:StringRes val typeTime: Int,
    /** "Pick from the grid" (tp.grid). */
    @param:StringRes val pickGrid: Int,
    /** "hh:mm" (tp.placeholder). */
    @param:StringRes val timePlaceholder: Int,
    /** "Not a valid time. Try 7:15 or 1915." (tp.invalid). */
    @param:StringRes val timeInvalid: Int,
    /** "Press Enter to use this time." (tp.enter_note). */
    @param:StringRes val enterNote: Int,
    /** "Only moves this time. Change the rhythm for all times under Repeat." (dp.only_this_time): the note of [WhenPicker] for a repeating task. */
    @param:StringRes val onlyThisTime: Int,
)

val LocalPickerTexts = staticCompositionLocalOf<PickerTexts> { error("no PickerTexts: the shell provides them") }

/** A text with a form for exactly one (`…_one`) and a form for more (`…_many`, with `{n}` first). */
@Immutable
class OneOrMany(@param:StringRes val one: Int, @param:StringRes val many: Int)

/**
 * The texts of a repeat rule and of the repeat picker (`rep.*`, `wd.*` and `month.short.*` in public/i18n.js), as
 * string resources of the app. [RepeatText] turns them into sentences; the shell provides them through
 * [LocalRepeatTexts].
 */
@Immutable
class RepeatTexts(
    /** rep.minutely. */
    val minutely: OneOrMany,
    /** rep.hourly. */
    val hourly: OneOrMany,
    /** rep.daily. */
    val daily: OneOrMany,
    /** rep.weekly: `{days}` (after `{n}`). */
    val weekly: OneOrMany,
    /** rep.monthly: `{on}` (after `{n}`). */
    val monthly: OneOrMany,
    /** rep.yearly: `{date}` (after `{n}`). */
    val yearly: OneOrMany,
    /** "the {ord}" (rep.the_day). */
    @param:StringRes val theDay: Int,
    /** "the {ord} {wd}" (rep.the_nth_weekday). */
    @param:StringRes val theNthWeekday: Int,
    /** "{d} {month}" (rep.date). */
    @param:StringRes val date: Int,
    /** "last" (rep.last). */
    @param:StringRes val last: Int,
    /** "{rule}, until {d} {month} {y}" (rep.until). */
    @param:StringRes val until: Int,
    /** "{rule}, until {d} {month} {y} {time}" (rep.until_time). */
    @param:StringRes val untilTime: Int,
    /** wd.short.0 to wd.short.6, Monday first. */
    val weekdaysShort: List<Int>,
    /** wd.long.0 to wd.long.6, Monday first. */
    val weekdaysLong: List<Int>,
    /** month.short.0 to month.short.11. */
    val monthsShort: List<Int>,
    /** rep.unit.<key> per unit. */
    val units: Map<RepeatUnit, OneOrMany>,
    /** "Does not repeat" (rep.none). */
    @param:StringRes val none: Int,
    /** "Custom…" (rep.custom). */
    @param:StringRes val custom: Int,
    /** "Number" (rep.count). */
    @param:StringRes val count: Int,
    /** "Unit" (rep.unit). */
    @param:StringRes val unit: Int,
    /** "Weekdays" (rep.weekdays). */
    @param:StringRes val weekdays: Int,
    /** "Monthly on" (rep.monthly_on). */
    @param:StringRes val monthlyOn: Int,
    /** "on the {ord}" (rep.opt_day). */
    @param:StringRes val optDay: Int,
    /** "on the {ord} {wd}" (rep.opt_nth). */
    @param:StringRes val optNth: Int,
    /** "Every" (rep.every). */
    @param:StringRes val every: Int,
    /** "Done" (rep.done). */
    @param:StringRes val done: Int,
    /** "Repeat" (rep.repeat). */
    @param:StringRes val repeat: Int,
    /** "Until" (rep.ends). */
    @param:StringRes val ends: Int,
    /** "Until time" (rep.ends_time). */
    @param:StringRes val endsTime: Int,
    /** "Empty: keeps repeating" (rep.ends_hint). */
    @param:StringRes val endsHint: Int,
) {
    init {
        require(weekdaysShort.size == 7 && weekdaysLong.size == 7 && monthsShort.size == 12) { "7 weekdays and 12 months" }
        require(RepeatUnit.entries.all { it in units }) { "a text for every unit" }
    }
}

val LocalRepeatTexts = staticCompositionLocalOf<RepeatTexts> { error("no RepeatTexts: the shell provides them") }
