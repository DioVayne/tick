package nl.detussenpartij.tick.logic

import java.time.DayOfWeek

/**
 * The setting "week starts on": a port of `setWeekStart`, `weekdayOrder` and `chipDays` (public/repeat.js). The
 * JavaScript keeps the setting in a global; here the caller holds the [WeekStart] and asks it for the order.
 */
enum class WeekStart(
    /** The value of the setting, as the server and the PWA store it. */
    val key: String,
) {
    MON("mon"),
    SUN("sun");

    /**
     * The weekdays in the order of a week that starts here (`weekdayOrder`): the columns of the calendar and the day
     * buttons of the repeat picker (`chipDays`).
     */
    val days: List<DayOfWeek>
        get() = if (this == SUN) listOf(DayOfWeek.SUNDAY) + MONDAY_FIRST.dropLast(1) else MONDAY_FIRST

    companion object {
        private val MONDAY_FIRST = DayOfWeek.entries.toList()

        /** The setting as text (`setWeekStart`): "sun" is Sunday, everything else Monday. */
        fun of(setting: String?): WeekStart = if (setting == SUN.key) SUN else MON
    }
}
