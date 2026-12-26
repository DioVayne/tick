package nl.detussenpartij.tick.feature.lists

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * Everything around the lists that is not a task itself: the menu of a list (rename, move its tasks, clear what is
 * done, delete), the list picker a row opens to move a task, searching, and the trash. Part of every
 * Tick: no switch. The swipe, the drag and the menu of a row are drawn by `core/tasklist`; this feature gives them
 * the list picker.
 */
object ListsFeature : Feature {
    override val id = "lists"
    override val name: (@Composable () -> String) = { stringResource(R.string.ui_lists) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_lists) }
    override val userSwitchable = false

    override fun destinations() = listOf(
        Destination(
            id = Dest.SEARCH,
            label = { stringResource(R.string.ui_search) },
            // Named after the list it looks in: that is where you still are (a task opened from it goes back to "All").
            title = { arg ->
                when (val view = SearchText.from(arg).first) {
                    is TaskView.OneList -> view.name
                    TaskView.Today -> stringResource(R.string.today_title)
                    else -> stringResource(R.string.ui_all)
                }
            },
            icon = TickIcons.Search,
            content = { arg -> SearchText.from(arg).let { (view, typed) -> SearchScreen(view, typed) } },
            undoBar = true,
            fresh = true,
        ),
        Destination(
            id = Dest.TRASH,
            label = { stringResource(R.string.ui_trash) },
            icon = TickIcons.Trash,
            content = { TrashScreen() },
        ),
        Destination(
            id = Dest.TRASH_SEARCH,
            label = { stringResource(R.string.ui_search) },
            within = Dest.TRASH,
            content = { TrashScreen(search = true) },
            fresh = true,
        ),
        Destination(
            id = Dest.LIST_MENU,
            label = { stringResource(R.string.lists_menu) },
            overlay = true,
            content = { arg -> ListMenu(arg.orEmpty()) },
        ),
        Destination(
            id = Dest.PICK_LIST,
            label = { stringResource(R.string.lists_pick) },
            overlay = true,
            content = { arg -> PickList(arg.orEmpty()) },
        ),
    )
}
