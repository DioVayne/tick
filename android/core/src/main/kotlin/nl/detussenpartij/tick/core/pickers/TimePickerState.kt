package nl.detussenpartij.tick.core.pickers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.logic.TaskCalendar
import java.time.LocalTime

/** What a [TimePicker] shows: the hours, the minutes of the picked hour, or a field to type the time in. */
enum class TimeTab { HOUR, MINUTE, TYPE }

/**
 * What is picked in a [TimePicker], as `timeGrid` in public/timepicker.js keeps it: a time to the minute, the part
 * that is on the screen and, while typing, the text in the field. A typed text is read generously
 * (`TaskCalendar.parseTime`: "7", "715", "7.15" and "19:15" are all times) and only counts after [commit].
 */
@Stable
class TimePickerState(time: LocalTime, tab: TimeTab = TimeTab.HOUR, typed: String = "", invalid: Boolean = false) {
    /** The picked time, to the minute. */
    var time: LocalTime by mutableStateOf(LocalTime.of(time.hour, time.minute))
        private set

    var tab: TimeTab by mutableStateOf(tab)
        private set

    /** The text in the field of [TimeTab.TYPE]. */
    var typed: String by mutableStateOf(typed)
        private set

    /** True after a [commit] of a text that is not a time, until the text changes. */
    var invalid: Boolean by mutableStateOf(invalid)
        private set

    /** The hours to choose from. */
    val hours: List<Int> get() = HOURS

    /**
     * The minutes to choose from: every five, and the picked minute itself when it is not one of them (07:12 stays a
     * button of its own, otherwise it would be gone).
     */
    val minutes: List<Int> get() = (FIVES + time.minute).distinct().sorted()

    /** Shows the hours, the minutes or the field; the field starts with the picked time in it. */
    fun show(tab: TimeTab) {
        this.tab = tab
        invalid = false
        if (tab == TimeTab.TYPE) typed = RepeatText.clock(time.hour, time.minute)
    }

    /** The button "Type the time" / "Pick from the grid". */
    fun toggleType() = show(if (tab == TimeTab.TYPE) TimeTab.HOUR else TimeTab.TYPE)

    /** An hour was tapped: on to its minutes. */
    fun pickHour(hour: Int) {
        time = time.withHour(hour.coerceIn(0, 23))
        tab = TimeTab.MINUTE
    }

    /** A minute was tapped: the time is complete. */
    fun pickMinute(minute: Int) {
        time = time.withMinute(minute.coerceIn(0, 59))
    }

    /** The text in the field changed. */
    fun type(text: String) {
        typed = text
        invalid = false
    }

    /**
     * Takes over a typed time and goes back to the hours. False (and [invalid]) when the text is not a time; true
     * without doing anything when nothing was being typed.
     */
    fun commit(): Boolean {
        if (tab != TimeTab.TYPE) return true
        val read = TaskCalendar.parseTime(typed)
        if (read == null) {
            invalid = true
            return false
        }
        time = read
        tab = TimeTab.HOUR
        return true
    }

    /** A time from outside (a quick time): back to the hours. */
    fun set(time: LocalTime) {
        this.time = LocalTime.of(time.hour, time.minute)
        show(TimeTab.HOUR)
    }

    companion object {
        private val HOURS = (0..23).toList()
        private val FIVES = (0 until 60 step 5).toList()

        /** Keeps the time, the part on the screen and a half-typed text across a rotation. */
        val Saver: Saver<TimePickerState, Any> = Saver(
            save = { arrayListOf(it.time.hour * 60 + it.time.minute, it.tab.ordinal, it.typed, it.invalid) },
            restore = { saved ->
                val (minutes, tab, typed, invalid) = saved as List<*>
                TimePickerState(LocalTime.of(minutes as Int / 60, minutes % 60), TimeTab.entries[tab as Int], typed as String, invalid as Boolean)
            },
        )
    }
}

/** A [TimePickerState] that survives a rotation and the system stopping the app; it starts at [time]. */
@Composable
fun rememberTimePickerState(time: LocalTime): TimePickerState = rememberSaveable(saver = TimePickerState.Saver) { TimePickerState(time) }
