package nl.detussenpartij.tick.feature.agendapick

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.agenda.PicksInAgenda
import nl.detussenpartij.tick.core.feature.Feature

/**
 * The week grid: "Remind me…" opens the days next to each other with your appointments, everywhere in the app (a new
 * task, the detail panel, "Another time" on a notification, Schedule in Tidy up) and in Quick add. The grid itself is
 * `AgendaPicker` in `:core`; this object only gives it its switch.
 *
 * It is always there, as in the web app: on a Tick without linked calendars the grid shows the days and your tasks.
 * Switched off (Settings → Features), "Remind me…" opens the plain picker of a day and a time.
 */
object AgendaPickFeature : Feature, PicksInAgenda {
    override val id = "agendapick"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_name_agendapick) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_agendapick) }
}
