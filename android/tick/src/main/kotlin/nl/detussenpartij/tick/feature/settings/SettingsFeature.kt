package nl.detussenpartij.tick.feature.settings

import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.Dest

/**
 * Settings, for now what the phone itself needs: the account and logging out, the theme, the switches of the
 * features, the block each feature adds, changes the server did not take, and about the app. No switch of its own.
 */
object SettingsFeature : Feature {
    override val id = "settings"
    override val userSwitchable = false

    override fun destinations() = listOf(
        Destination(
            id = Dest.SETTINGS,
            label = { stringResource(R.string.set_title) },
            icon = TickIcons.Settings,
            place = NavPlace.Sidebar,
            order = 90,
            content = { SettingsScreen() },
        ),
    )
}
