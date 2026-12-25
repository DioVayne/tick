package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.pickers.OneOrMany
import nl.detussenpartij.tick.core.pickers.PickerTexts
import nl.detussenpartij.tick.core.pickers.RepeatTexts
import nl.detussenpartij.tick.core.tasknotes.NotesTexts
import nl.detussenpartij.tick.logic.RepeatUnit

/**
 * The app's texts for what `:core` draws to edit a task (it has no texts of its own): the date, time and repeat
 * pickers and the notes. All of them are the web app's own keys.
 */
object EditTexts {
    val pickers = PickerTexts(
        title = R.string.dp_title,
        prev = R.string.dp_prev,
        next = R.string.dp_next,
        time = R.string.dp_time,
        clear = R.string.dp_clear,
        done = R.string.dp_done,
        cancel = R.string.dialog_cancel,
        today = R.string.dp_today,
        tomorrow = R.string.dp_tomorrow,
        nextWeek = R.string.dp_next_week,
        change = R.string.dp_change,
        quick = R.string.dp_quick,
        quickTimes = R.string.dp_quick_times,
        backCalendar = R.string.dp_back_calendar,
        hour = R.string.tp_hour,
        minutes = R.string.tp_minutes,
        hourNamed = R.string.tp_hour_aria,
        typeTime = R.string.tp_type,
        pickGrid = R.string.tp_grid,
        timePlaceholder = R.string.tp_placeholder,
        timeInvalid = R.string.tp_invalid,
        enterNote = R.string.tp_enter_note,
        onlyThisTime = R.string.dp_only_this_time,
    )

    val repeat = RepeatTexts(
        minutely = OneOrMany(R.string.rep_minutely_one, R.string.rep_minutely_many),
        hourly = OneOrMany(R.string.rep_hourly_one, R.string.rep_hourly_many),
        daily = OneOrMany(R.string.rep_daily_one, R.string.rep_daily_many),
        weekly = OneOrMany(R.string.rep_weekly_one, R.string.rep_weekly_many),
        monthly = OneOrMany(R.string.rep_monthly_one, R.string.rep_monthly_many),
        yearly = OneOrMany(R.string.rep_yearly_one, R.string.rep_yearly_many),
        theDay = R.string.rep_the_day,
        theNthWeekday = R.string.rep_the_nth_weekday,
        date = R.string.rep_date,
        last = R.string.rep_last,
        until = R.string.rep_until,
        untilTime = R.string.rep_until_time,
        weekdaysShort = listOf(
            R.string.wd_short_0, R.string.wd_short_1, R.string.wd_short_2, R.string.wd_short_3, R.string.wd_short_4, R.string.wd_short_5, R.string.wd_short_6,
        ),
        weekdaysLong = listOf(
            R.string.wd_long_0, R.string.wd_long_1, R.string.wd_long_2, R.string.wd_long_3, R.string.wd_long_4, R.string.wd_long_5, R.string.wd_long_6,
        ),
        monthsShort = listOf(
            R.string.month_short_0, R.string.month_short_1, R.string.month_short_2, R.string.month_short_3, R.string.month_short_4, R.string.month_short_5,
            R.string.month_short_6, R.string.month_short_7, R.string.month_short_8, R.string.month_short_9, R.string.month_short_10, R.string.month_short_11,
        ),
        units = mapOf(
            RepeatUnit.MINUTE to OneOrMany(R.string.rep_unit_minuut_one, R.string.rep_unit_minuut_many),
            RepeatUnit.HOUR to OneOrMany(R.string.rep_unit_uur_one, R.string.rep_unit_uur_many),
            RepeatUnit.DAY to OneOrMany(R.string.rep_unit_dag_one, R.string.rep_unit_dag_many),
            RepeatUnit.WEEK to OneOrMany(R.string.rep_unit_week_one, R.string.rep_unit_week_many),
            RepeatUnit.MONTH to OneOrMany(R.string.rep_unit_maand_one, R.string.rep_unit_maand_many),
            RepeatUnit.YEAR to OneOrMany(R.string.rep_unit_jaar_one, R.string.rep_unit_jaar_many),
        ),
        none = R.string.rep_none,
        custom = R.string.rep_custom,
        count = R.string.rep_count,
        unit = R.string.rep_unit,
        weekdays = R.string.rep_weekdays,
        monthlyOn = R.string.rep_monthly_on,
        optDay = R.string.rep_opt_day,
        optNth = R.string.rep_opt_nth,
        every = R.string.rep_every,
        done = R.string.rep_done,
        repeat = R.string.rep_repeat,
        ends = R.string.rep_ends,
        endsTime = R.string.rep_ends_time,
        endsHint = R.string.rep_ends_hint,
    )

    val notes = NotesTexts(
        label = R.string.detail_description,
        edit = R.string.dp_change,
        done = R.string.dp_done,
        placeholder = R.string.detail_add_description,
    )
}
