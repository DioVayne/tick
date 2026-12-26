package nl.detussenpartij.tick.core.agenda

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import nl.detussenpartij.tick.core.calendar.CalendarLoad
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.MinuteClock
import nl.detussenpartij.tick.logic.WeekGrid
import java.time.Instant
import java.time.ZoneId

/** What the grid is made of: Tick's time zone, the appointments the phone has, and the tasks with a reminder. */
internal data class AgendaInput(val zone: ZoneId, val calendar: CalendarState, val tasks: List<WeekGrid.TaskAt>)

/** One day as it is drawn. */
@Immutable
internal class AgendaDay(val day: WeekGrid.Day, val slots: List<WeekGrid.Slot>, val events: List<WeekGrid.Event>, val above: List<Appointment>)

/** The days of the grid with everything on them. */
@Immutable
internal class AgendaModel(val input: AgendaInput, val days: List<AgendaDay>, val tips: Set<Long>) {
    /** The most lines there are above a day (two at most, as in the web app): every head is that high. */
    val above: Int = days.maxOfOrNull { minOf(it.above.size, MAX_ABOVE) } ?: 0

    companion object {
        const val MAX_ABOVE = 2

        fun of(input: AgendaInput, now: Long, count: Int): AgendaModel {
            val busy = input.calendar.events
            val tips = WeekGrid.tips(busy, now, input.zone)
            val days = WeekGrid.days(now, count, input.zone).map { day ->
                AgendaDay(day, WeekGrid.slots(day, busy, input.tasks, tips, input.zone), WeekGrid.events(day, busy, input.zone), WeekGrid.above(day, busy))
            }
            return AgendaModel(input, days, tips)
        }
    }
}

/** Where the grid gets its data: all of it from the phone, so it is there at once; the server is asked next to it. */
object AgendaData {
    /** The server's switch for linked calendars (`calendarFeeds` in `/config.js`). */
    internal const val CALENDAR_FLAG = "calendarFeeds"

    /**
     * The appointments the phone kept; none while this Tick does not have linked calendars (`calendarOn` in
     * public/agenda.js).
     */
    internal fun calendar(repo: TickRepository): Flow<CalendarState> =
        combine(repo.calendars.state, repo.serverConfig) { kept, config -> if (config.flag(CALENDAR_FLAG)) kept else CalendarState.NONE }.distinctUntilChanged()

    internal fun input(repo: TickRepository): Flow<AgendaInput> = combine(repo.timeZone, calendar(repo), repo.openTasks) { zone, calendar, open ->
        AgendaInput(zone, calendar, open.mapNotNull { t -> t.remindAt?.takeIf { !t.done && !t.deleted }?.let { WeekGrid.TaskAt(it.toEpochMilli(), t.title) } })
    }.distinctUntilChanged()

    /** Asks the server for the appointments when it has linked calendars and what the phone has is old. */
    suspend fun freshen(repo: TickRepository, now: Long) {
        if (!repo.serverConfig.first().flag(CALENDAR_FLAG)) return
        val at = repo.calendars.state.first().at
        if (at == null || now - at >= Calendars.STALE_MS) repo.calendars.refresh()
    }

    /** Did fetching fail, so that what is shown may be old? */
    internal fun old(load: CalendarLoad?): Boolean = load == CalendarLoad.OFFLINE || load == CalendarLoad.FAILED

    /** Now, and again on every whole minute. */
    internal fun minutes(clock: () -> Long): Flow<Long> = flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(MinuteClock.msToNextMinute(Instant.ofEpochMilli(now)) + 50)
        }
    }
}
