package nl.detussenpartij.tick.feature.today

import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.NavPlace

/**
 * The Today screen: everything behind the number on the app icon, overdue first. For now it shows example tasks
 * ([PreviewData]); the rules for what belongs where are already the real ones (`Today` in `:logic`).
 */
object TodayFeature : Feature {
    override val id = "today"

    /** The id of the screen, for the back stack and `Navigator.open`. */
    const val SCREEN = "today"

    override fun destinations() = listOf(
        Destination(
            id = SCREEN,
            label = { stringResource(R.string.today_title) },
            icon = TickIcons.Sun,
            place = NavPlace.BottomBar,
            order = 10,
            content = { TodayScreen() },
        ),
    )
}
