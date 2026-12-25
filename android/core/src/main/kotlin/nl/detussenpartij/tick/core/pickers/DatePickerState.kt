package nl.detussenpartij.tick.core.pickers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.logic.GridDay
import nl.detussenpartij.tick.logic.QuickDays
import nl.detussenpartij.tick.logic.TaskCalendar
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekStart
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * What a [DatePicker] shows and what is picked in it: the month on the screen and the chosen day. Nothing here reads
 * a clock or a setting: the caller says which day is today (in Tick's time zone, see [today]) and on which day the
 * week starts.
 *
 * @param today the day it is now; it is marked in the month and the quick days count from it.
 * @param selected the day that is picked when the picker opens, or null for none.
 * @param month the month the picker opens on: that of [selected], otherwise that of [today].
 * @param min the first day that can be picked (the end of a repeat cannot lie before its first time); null for any.
 */
@Stable
class DatePickerState(
    val today: LocalDate,
    val weekStart: WeekStart,
    selected: LocalDate? = null,
    month: YearMonth = YearMonth.from(selected ?: today),
    val min: LocalDate? = null,
) {
    /** The picked day, or null. */
    var selected: LocalDate? by mutableStateOf(selected)
        private set

    /** The month on the screen. */
    var month: YearMonth by mutableStateOf(month)
        private set

    /** Today, tomorrow and the first day of next week: the quick buttons (`quickDays` in public/calendar.js). */
    val quick: QuickDays = TaskCalendar.quickDays(today, weekStart)

    /** The weekdays above the columns, in the order of the week. */
    val weekdays: List<DayOfWeek> get() = weekStart.days

    /** The weeks of [month], whole weeks from the start of the week (`monthGrid`). */
    fun grid(month: YearMonth = this.month): List<List<GridDay>> = TaskCalendar.monthGrid(month, weekStart)

    /** Can [day] be picked? Only a day before [min] cannot. */
    fun canPick(day: LocalDate): Boolean = min == null || !day.isBefore(min)

    /**
     * Picks [day]; a day outside the month on the screen takes the picker along to its own month. False (and nothing
     * changes) for a day that cannot be picked.
     */
    fun pick(day: LocalDate): Boolean {
        if (!canPick(day)) return false
        selected = day
        month = YearMonth.from(day)
        return true
    }

    /** No day picked; the month stays where it is. */
    fun clear() {
        selected = null
    }

    /** One month (or [months]) forward, or back with a negative number. */
    fun shiftMonth(months: Int) {
        month = month.plusMonths(months.toLong())
    }

    /** Shows [month], without picking anything. */
    fun showMonth(month: YearMonth) {
        this.month = month
    }

    companion object {
        /** The day it is at [now] in [zone] (Tick's time zone, not the phone's). */
        fun today(now: Instant, zone: ZoneId): LocalDate = WallClock.parts(now, zone).toLocalDate()

        /** Keeps the picked day and the month on the screen across a rotation; the rest comes from the caller again. */
        fun saver(today: LocalDate, weekStart: WeekStart, min: LocalDate? = null): Saver<DatePickerState, Any> = Saver(
            save = { arrayListOf(it.selected?.toEpochDay(), monthIndex(it.month)) },
            restore = { saved ->
                val (day, month) = saved as List<*>
                DatePickerState(today, weekStart, (day as Long?)?.let(LocalDate::ofEpochDay), monthOf(month as Long), min)
            },
        )

        internal fun monthIndex(month: YearMonth): Long = month.year * 12L + (month.monthValue - 1)
        internal fun monthOf(index: Long): YearMonth = YearMonth.of(Math.floorDiv(index, 12L).toInt(), Math.floorMod(index, 12L).toInt() + 1)
    }
}

/**
 * A [DatePickerState] that survives a rotation and the system stopping the app.
 *
 * @param selected the day that is picked when the picker opens.
 */
@Composable
fun rememberDatePickerState(today: LocalDate, weekStart: WeekStart, selected: LocalDate? = null, min: LocalDate? = null): DatePickerState =
    rememberSaveable(weekStart, min, saver = DatePickerState.saver(today, weekStart, min)) { DatePickerState(today, weekStart, selected, min = min) }
