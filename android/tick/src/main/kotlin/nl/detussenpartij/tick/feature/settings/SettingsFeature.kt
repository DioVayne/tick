package nl.detussenpartij.tick.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.feature.BarMark
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.Dest

/**
 * Settings: a start screen with a search field and a row per subject (`SettingsGroup`), each with a line that says
 * how it stands, and a page per subject. What is in them comes from the features (`Feature.settings`) and from [OwnSettings] (the look, the
 * account, the switches of the features, about the app); see [SettingsBlocks]. `Navigator.open(Dest.SETTINGS, id)`
 * opens the screen of a section or a setting, at that setting. No switch of its own.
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
            // The argument is a group, a section or a setting; without it the start screen.
            title = { arg -> settingsTitle(arg) },
            content = { arg -> SettingsScreen(arg) },
            page = { TickTheme.settingsPage },
            // Closed and opened again: the start screen from its top, without the words of the last search.
            fresh = true,
            // The dot of "What's new" (or of any section that has something new) is at Settings in the menu too.
            mark = {
                val settings = stringResource(R.string.set_title)
                val new = stringResource(R.string.nat_news_new)
                if (SettingsBlocks.all().any { it.dot?.invoke() == true }) BarMark(dot = true, description = "$settings, $new") else null
            },
        ),
    )
}
