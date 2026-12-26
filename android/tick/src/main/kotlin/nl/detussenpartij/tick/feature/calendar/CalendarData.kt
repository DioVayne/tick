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
import kotlinx.coroutines.flow.onEach
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.crash.Shown
import nl.detussenpartij.tick.core.crash.shown
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.Tick
import nl.detussenpartij.tick.logic.WallClock
import java.time.Instant

/**
 * The Calendar's view of the data: the phone's own tasks, what was ticked a moment ago, the appointments the phone
 * kept and the day it is, turned into a [CalendarModel] on a background thread. A new value only when the screen would
 * look different.
 */
internal class CalendarData(
    private val repo: TickRepository,
    private val ticks: Flow<Map<String, Tick>>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val language: String = "en",
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    @Volatile private var lastOpen: List<Task> = emptyList()

    private val minutes: Flow<Long> = flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(60_000 - now % 60_000 + 50)
        }
    }

    // The appointments the phone kept count only while this Tick has linked calendars (`calendarOn` in agenda.js).
    private val calendar: Flow<CalendarState> =
        combine(repo.calendars.state, repo.serverConfig) { kept, config -> if (config.flag(CALENDAR_FLAG)) kept else CalendarState.NONE }.distinctUntilChanged()
    private val me: Flow<String?> = repo.account.map { (it as? AccountState.LoggedIn)?.userId }.distinctUntilChanged()

    // Made once for as long as the tasks and the appointments stay the same: another month or more days only add up anew.
    private val content: Flow<CalendarContent> = combine(repo.openTasks.onEach { lastOpen = it }, ticks, calendar, me, CalendarRules::content)

    // Nothing on this screen depends on the minute: it is added up again when the day, the zone or the week changes.
    private val day: Flow<CalendarFrame> = combine(repo.timeZone, repo.review.settings, minutes) { zone, settings, now ->
        CalendarFrame(WallClock.parts(Instant.ofEpochMilli(now), zone).toLocalDate(), settings.weekStart, zone)
    }.distinctUntilChanged()

    /**
     * The day it is and the start of the week; changes at midnight and when the setting does. Like [model] it never
     * fails: when it cannot be worked out it says so ([Shown.Failed]) and ends; collecting it anew tries again.
     */
    val frame: Flow<Shown<CalendarFrame>> = day.shown()

    /**
     * The screen for what [view] asks. Whatever the tasks and the appointments hold, the app goes on: when the sum
     * fails (a repeat rule or an appointment nobody thought of) the screen gets a [Shown.Failed].
     */
    fun model(view: Flow<CalendarView>): Flow<Shown<CalendarModel>> =
        combine(content, day, view) { c, f, v -> CalendarRules.model(c, f, v, TaskTimes(f.zone, language)) }.distinctUntilChanged().shown().flowOn(work)

    /** The open subtasks of the task [id] as the screen last had them: what goes along when it is ticked. */
    fun openKids(id: String): List<Task> = lastOpen.filter { it.parentId == id && !it.done && !it.deleted }

    companion object {
        /** The server's switch for linked calendars (`calendarFeeds` in `/config.js`). */
        const val CALENDAR_FLAG = "calendarFeeds"
    }
}
