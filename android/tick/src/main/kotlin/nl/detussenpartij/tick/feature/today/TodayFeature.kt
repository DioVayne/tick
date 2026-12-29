package nl.detussenpartij.tick.feature.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.Dest

/**
 * The Today screen: everything behind the number on the app icon, overdue first (`Today` in `:logic` decides what
 * belongs where). The user can switch it off; the app then opens on the tasks.
 */
object TodayFeature : Feature {
    override val id = "today"
    override val name: (@Composable () -> String) = { stringResource(R.string.bb_today) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_today) }

    override fun destinations() = listOf(
        Destination(
            id = Dest.TODAY,
            label = { stringResource(R.string.today_title) },
            icon = TickIcons.Sun,
            place = NavPlace.BottomBar,
            order = 10,
            content = { TodayScreen() },
            undoBar = true,
        ),
    )

    override fun listParts(): List<ListPart> {
        val look = RightsLineLook()
        return listOf(ListPart(id = "today.rights", above = true, order = UNDER_ADD, typing = false, known = { look.known() }) { RightsLine(look, it) })
    }

    /** Under the bar for a new task, and over the date. */
    private const val UNDER_ADD = 60
}
