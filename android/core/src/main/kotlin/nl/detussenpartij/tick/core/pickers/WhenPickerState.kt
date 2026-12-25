package nl.detussenpartij.tick.core.pickers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.logic.TaskCalendar
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekStart
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * What is picked in a [WhenPicker]: a day and a time on the wall clock of Tick's time zone, as `openDatePicker` in
 * public/datepicker.js keeps them. There is always a day and a time: a picker that opens without a moment starts at
 * today at the next whole hour, and from 23:00 at tomorrow at the default time (`pickerDefault`).
 *
 * Make one with [of]; nothing here reads a clock or a setting.
 */
@Stable
class WhenPickerState internal constructor(
    /** Tick's time zone: the wall clock the picker shows and [done] reads. */
    val zone: ZoneId,
    /** The wall clock at the moment the picker opened. */
    private val now: LocalDateTime,
    /** Where a picker without a moment starts (`pickerDefault`). */
    private val start: LocalDateTime,
    /** Did the picker open with a moment? Then it offers Clear. */
    val hadValue: Boolean,
    /** The month and the picked day. */
    val date: DatePickerState,
    /** The picked time. */
    val time: TimePickerState,
    timeOpen: Boolean = false,
) {
    /** Is the time grid on the screen, in the place of the month? */
    var timeOpen: Boolean by mutableStateOf(timeOpen)
        private set

    /** The three fixed times under the time field. */
    val quickTimes: List<LocalTime> get() = QUICK_TIMES

    /** The picked day. */
    val day: LocalDate get() = date.selected ?: start.toLocalDate()

    /** The picked day and time on the wall clock. */
    val wall: LocalDateTime get() = day.atTime(time.time)

    /**
     * A quick day was picked in [date]. For Today with a time that has passed already, the time becomes the next
     * whole hour, when that is still today (`pickQuick`).
     */
    fun pickedQuickDay(day: LocalDate) {
        val today = now.toLocalDate()
        if (day == today && !time.time.isAfter(LocalTime.of(now.hour, now.minute)) && start.toLocalDate() == today) time.set(start.toLocalTime())
    }

    /** One of [quickTimes] was tapped. */
    fun pickQuickTime(time: LocalTime) = this.time.set(time)

    /**
     * Shows the time grid ([open]) or the month again. A time that was being typed is taken over on the way back;
     * when it is not a time the grid stays, with its message, and this returns false.
     */
    fun openTime(open: Boolean): Boolean {
        if (open) {
            if (!timeOpen) time.show(TimeTab.HOUR)
        } else if (!time.commit()) {
            return false
        }
        timeOpen = open
        return true
    }

    /** The time field was tapped: the grid, or back to the month. */
    fun toggleTime(): Boolean = openTime(!timeOpen)

    /**
     * Done: the picked moment, read like a browser reads local time (`wallToUtc`: a time the clock skips moves up, a
     * time that comes twice is the first). Null when a time that was being typed is not a time: the picker then
     * shows the time grid with its message and stays open.
     */
    fun done(): Instant? {
        if (!time.commit()) {
            timeOpen = true
            return null
        }
        return WallClock.pickedToInstant(wall, zone)
    }

    companion object {
        private val QUICK_TIMES = listOf(LocalTime.of(9, 0), LocalTime.of(13, 0), LocalTime.of(19, 0))

        /**
         * The state of a picker that opens on [current] (null: nothing set yet).
         *
         * @param now the moment the picker opens.
         * @param zone Tick's time zone (not the phone's).
         * @param defaultTime the setting "reminder without a time" (`DefaultTime.parse`).
         */
        fun of(current: Instant?, now: Instant, zone: ZoneId, weekStart: WeekStart, defaultTime: LocalTime): WhenPickerState {
            val wallNow = WallClock.parts(now, zone)
            val start = TaskCalendar.pickerDefault(wallNow, defaultTime)
            val at = current?.let { WallClock.parts(it, zone) } ?: start
            return WhenPickerState(
                zone, wallNow, start, hadValue = current != null,
                date = DatePickerState(wallNow.toLocalDate(), weekStart, at.toLocalDate()),
                time = TimePickerState(at.toLocalTime()),
            )
        }

        /** Keeps what was picked across a rotation; the moment, the zone and the settings come from the caller again. */
        fun saver(current: Instant?, now: Instant, zone: ZoneId, weekStart: WeekStart, defaultTime: LocalTime): Saver<WhenPickerState, Any> {
            val wallNow = WallClock.parts(now, zone)
            val dates = DatePickerState.saver(wallNow.toLocalDate(), weekStart)
            return Saver(
                save = { arrayListOf(with(dates) { save(it.date) }, with(TimePickerState.Saver) { save(it.time) }, it.timeOpen) },
                restore = { saved ->
                    val (date, time, timeOpen) = saved as List<*>
                    WhenPickerState(
                        zone, wallNow, TaskCalendar.pickerDefault(wallNow, defaultTime), hadValue = current != null,
                        date = checkNotNull(dates.restore(checkNotNull(date))),
                        time = checkNotNull(TimePickerState.Saver.restore(checkNotNull(time))),
                        timeOpen = timeOpen as Boolean,
                    )
                },
            )
        }
    }
}

/**
 * A [WhenPickerState] that survives a rotation and the system stopping the app; see [WhenPickerState.of]. [now] is
 * read when the picker is made (a later value does not start it over); another [current], zone or week start does.
 */
@Composable
fun rememberWhenPickerState(current: Instant?, now: Instant, zone: ZoneId, weekStart: WeekStart, defaultTime: LocalTime): WhenPickerState =
    rememberSaveable(current, zone, weekStart, saver = WhenPickerState.saver(current, now, zone, weekStart, defaultTime)) {
        WhenPickerState.of(current, now, zone, weekStart, defaultTime)
    }
