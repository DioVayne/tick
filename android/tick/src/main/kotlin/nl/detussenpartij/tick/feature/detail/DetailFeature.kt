package nl.detussenpartij.tick.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.TaskArg

/**
 * The detail panel: a task opened, with everything about it to change (the title, the timeline of sentences, the
 * notes, the subtasks, duplicate and delete). Part of every Tick: no switch. A row of a task screen opens it
 * ([Dest.TASK] with the id of the task), and so does a tap on a notification.
 */
object DetailFeature : Feature {
    override val id = "detail"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_name_detail) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_detail) }
    override val userSwitchable = false

    override fun destinations() = listOf(
        Destination(
            id = Dest.TASK,
            label = { stringResource(R.string.ui_task) },
            // Over the whole screen, bars included, as the task screen of the web app on a phone.
            overlay = true,
            // In a wide window beside the list (`#detail` from 1024 px).
            column = true,
            content = { arg -> DetailScreen(TaskArg.parse(arg)) },
        ),
    )
}
