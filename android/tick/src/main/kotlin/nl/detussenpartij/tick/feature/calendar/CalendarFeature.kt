package nl.detussenpartij.tick.feature.calendar

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.ColumnPart
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.AddOnDay

/**
 * The Calendar (public/calendarview.js): a month with what is on each day, or the agenda, one list of the coming days,
 * with the tasks that have a reminder and the appointments of the linked calendars. In the bottom bar left of the
 * "+", and in the drawer. The user can switch it off.
 *
 * It needs nothing from the server to exist: without linked calendars (or on a Tick that has none at all) it shows
 * the tasks alone.
 */
object CalendarFeature : Feature {
    override val id = "calendar"
    override val name: (@Composable () -> String) = { stringResource(R.string.bb_calendar) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_calendar) }

    override fun destinations() = listOf(
        Destination(
            id = DEST,
            label = { stringResource(R.string.bb_calendar) },
            icon = TickIcons.Calendar,
            place = NavPlace.BottomBar,
            order = 30,
            title = { stringResource(R.string.cal_title) },
            // Opened with a day (as AddOnDay.arg writes it) the Calendar opens the agenda from that day; without, today.
            // With an appointment behind the day (CalendarFocus) that one is in view.
            content = { arg -> CalendarScreen(AddOnDay.day(CalendarFocus.day(arg)), focus = CalendarFocus.line(arg)) },
            undoBar = true,
        ),
    )

    /** The appointments of today beside a list, while a calendar is linked. */
    override fun columnParts() = listOf(ColumnPart(id = "calendar-today", order = 50, shows = { hasToday() }, content = { _, scroll -> TodayCard(scroll) }))

    const val DEST = "calendar"
}
