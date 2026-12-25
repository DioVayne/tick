package nl.detussenpartij.tick.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.BarMark
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.Dest

/**
 * Settings: a list of rows in groups, as the web app has (public/settingsview.js). Every row is a block: its own
 * (Display, the account, the features, about the app; see [SettingsBlocks]) or one a feature adds
 * (`Feature.settingsSection`), and opens as a screen of its own: `Navigator.open(Dest.SETTINGS, <block id>)`. No
 * switch of its own.
 */
object SettingsFeature : Feature {
    override val id = "settings"
    override val userSwitchable = false
    override val name: (@Composable () -> String) = { stringResource(R.string.set_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_settings) }

    override fun destinations() = listOf(
        Destination(
            id = Dest.SETTINGS,
            label = { stringResource(R.string.set_title) },
            icon = TickIcons.Settings,
            place = NavPlace.Sidebar,
            order = 90,
            // The argument is the id of the block that is open; without it the list of blocks.
            title = { arg -> SettingsBlocks.all().firstOrNull { it.id == arg }?.title?.invoke() ?: stringResource(R.string.set_title) },
            content = { arg -> SettingsScreen(arg) },
            // The dot of "What's new" (or of any block that has something new) is at Settings in the menu too.
            mark = {
                val settings = stringResource(R.string.set_title)
                val new = stringResource(R.string.nat_news_new)
                if (SettingsBlocks.all().any { it.dot?.invoke() == true }) BarMark(dot = true, description = "$settings, $new") else null
            },
        ),
    )
}
