package nl.detussenpartij.tick.logic

import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor

/**
 * The appointments of today as they stand beside a list (a port of `todayAgenda` in public/agendagrid.js): the
 * working day, longer when something is earlier or later. By the clock on the wall, as [WeekGrid].
 *
 * @property notes what stands above the hours: the titles of whole days and of what does not count as busy, each once.
 * @property from the first hour that is shown, and [to] the hour it ends at.
 * @property now where the line of now stands, in half hours from midnight; null outside the hours that are shown.
 */
class TodayAgenda private constructor(
    val day: WeekGrid.Day,
    val events: List<WeekGrid.Event>,
    val notes: List<String>,
    val from: Int,
    val to: Int,
    val now: Double?,
    private val at: Long,
) {
    /** Has [event] been? */
    fun past(event: WeekGrid.Event): Boolean = minOf(event.appointment.end.toEpochMilli(), day.end) <= at

    companion object {
        /** The hours that are always there (`DAY_FROM`, `DAY_TO`). */
        const val FROM = 8
        const val TO = 18

        fun of(busy: List<Appointment>?, now: Long, zone: ZoneId): TodayAgenda {
            val day = WeekGrid.days(now, 1, zone).first()
            val events = WeekGrid.events(day, busy, zone)
            val from = events.minOfOrNull { floor(it.top / 2).toInt() }.let { minOf(FROM, it ?: FROM) }
            val to = events.maxOfOrNull { ceil((it.top + it.len) / 2).toInt() }.let { maxOf(TO, it ?: TO) }
            val at = WeekGrid.rowOf(now, day, zone).takeIf { it >= from * 2 && it <= to * 2 }
            return TodayAgenda(day, events, WeekGrid.above(day, busy).map { it.title }.distinct(), from, minOf(to, 24), at, now)
        }
    }
}
