package nl.detussenpartij.tick.feature.help

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * Help: what the buttons of Tick do, in short, as the web app's help page (public/help.js): the same groups and
 * cards, each with an icon, a title and one sentence, and a link to the full user guide. Without the keyboard
 * shortcuts, and without the cards about buttons the app does not have. A card whose feature is off is not shown.
 * Reached from the menu, under Settings, and from "Help and news" in Settings. No switch of its own.
 */
object HelpFeature : Feature {
    override val id = "help"
    override val userSwitchable = false
    override val name: (@Composable () -> String) = { stringResource(R.string.help_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.help_intro) }

    /** The destination. */
    const val HELP = "help"

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "help",
            title = R.string.help_title,
            group = SettingsGroup.Help,
            order = 10,
            words = R.string.nat_find_help,
            place = SettingsPlace.Screen(HELP),
            icon = TickIcons.Book,
            subtitle = { stringResource(R.string.help_intro) },
            line = { stringResource(R.string.nat_now_help) },
        ),
    )

    override fun destinations() = listOf(
        Destination(
            id = HELP,
            label = { stringResource(R.string.help_title) },
            icon = TickIcons.Info,
            place = NavPlace.Sidebar,
            // Under Settings (90).
            order = 95,
            content = { HelpScreen() },
        ),
    )
}
