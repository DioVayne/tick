package nl.detussenpartij.tick.feature.calendar

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.crash.Shown
import nl.detussenpartij.tick.core.crash.shown
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.ListModel
import nl.detussenpartij.tick.core.tasklist.TaskData
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekStart
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** What the month is drawn with before anything else is known: the day it is, and how a week starts. */
internal data class CalendarFrame(val today: LocalDate, val weekStart: WeekStart, val zone: ZoneId)

/** The month on the screen and the chosen day. */
internal data class CalendarView(val month: YearMonth, val day: LocalDate)

/**
 * The Calendar's view of the data: the phone's own tasks (as the rows every list shows, so ticking and Undo behave
 * the same), what was ticked a moment ago, the appointments the phone kept, and the clock, turned into a
 * [CalendarModel] on a background thread. A new value only when the screen would look different.
 */
internal class CalendarData(
    private val repo: TickRepository,
    private val tasks: TaskData,
    private val ticks: Flow<Map<String, Tick>>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val language: String = "en",
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val minutes: Flow<Long> = flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(60_000 - now % 60_000 + 50)
        }
    }

    private class Base(val rows: ListModel, val open: List<Task>, val ticks: Map<String, Tick>, val calendar: CalendarState)
    private class Time(val zone: ZoneId, val weekStart: WeekStart, val now: Long)

    // The appointments the phone kept count only while this Tick has linked calendars (`calendarOn` in agenda.js).
    private val calendar: Flow<CalendarState> =
        combine(repo.calendars.state, repo.serverConfig) { kept, config -> if (config.flag(CALENDAR_FLAG)) kept else CalendarState.NONE }.distinctUntilChanged()
    private val base: Flow<Base> = combine(tasks.list(TaskView.All), repo.openTasks, ticks, calendar) { rows, open, ticks, calendar -> Base(rows, open, ticks, calendar) }
    private val time: Flow<Time> = combine(repo.timeZone, repo.review.settings, minutes) { zone, settings, now -> Time(zone, settings.weekStart, now) }

    /**
     * The day it is and the start of the week; changes at midnight and when the setting does. Like [model] it never
     * fails: when it cannot be worked out it says so ([Shown.Failed]) and ends; collecting it anew tries again.
     */
    val frame: Flow<Shown<CalendarFrame>> =
        time.map { t -> CalendarFrame(WallClock.parts(Instant.ofEpochMilli(t.now), t.zone).toLocalDate(), t.weekStart, t.zone) }.distinctUntilChanged().shown()

    /**
     * The screen for the month and the day in [view]. Whatever the tasks and the appointments hold, the app goes on:
     * when the sum fails (a repeat rule or an appointment nobody thought of) the screen gets a [Shown.Failed].
     */
    fun model(view: Flow<CalendarView>): Flow<Shown<CalendarModel>> = combine(base, time, view) { b, t, v ->
        CalendarRules.model(b.open, b.rows.rows, b.rows.tray, b.ticks, b.calendar, v.month, v.day, Instant.ofEpochMilli(t.now), t.zone, t.weekStart, TaskTimes(t.zone, language))
    }.distinctUntilChanged().shown().flowOn(work)

    companion object {
        /** The server's switch for linked calendars (`calendarFeeds` in `/config.js`). */
        const val CALENDAR_FLAG = "calendarFeeds"
    }
}
