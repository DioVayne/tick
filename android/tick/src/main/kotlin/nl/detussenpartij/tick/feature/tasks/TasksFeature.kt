package nl.detussenpartij.tick.feature.tasks

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * The lists of tasks (all, Inbox, one list, what was done recently) and the composer for a new task. Part of every Tick:
 * no switch.
 */
object TasksFeature : Feature, KeepsUnsent {
    override val id = "tasks"
    override val name: (@Composable () -> String) = { stringResource(R.string.bb_tasks) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_tasks) }
    override val userSwitchable = false

    /** The bar "New task…", on every screen with open tasks, Today included ([AddBar]). */
    override fun listParts() = listOf(ListPart(id = "tasks.add", above = true, typing = false) { view -> AddBar(TaskView.parse(view)) })

    /** The task that was being made when the composer closed, or went to the background with the app; with what was picked for it. */
    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? = if (ComposerDrafts.waits) Unsent(1, R.string.nat_unsent_typed) else null

    override fun destinations() = listOf(
        Destination(
            id = Dest.TASKS,
            label = { stringResource(R.string.bb_tasks) },
            icon = TickIcons.Checkbox,
            place = NavPlace.BottomBar,
            order = 20,
            title = { arg ->
                when (val view = TaskView.parse(arg)) {
                    is TaskView.OneList -> view.name
                    TaskView.Done -> stringResource(R.string.ui_completed)
                    else -> stringResource(R.string.ui_all)
                }
            },
            content = { arg -> TasksScreen(TaskView.parse(arg)) },
            undoBar = true,
        ),
        Destination(
            id = Dest.ADD,
            label = { stringResource(R.string.ui_new_task) },
            overlay = true,
            inList = true,
            content = { arg -> Composer(TaskView.parse(arg)) },
        ),
        // "A new task on this day" of the Calendar (AddOnDay): the composer with that day filled in.
        Destination(
            id = AddOnDay.DEST,
            label = { stringResource(R.string.ui_new_task) },
            overlay = true,
            content = { arg -> Composer(TaskView.All, day = AddOnDay.day(arg)) },
        ),
    )
}
