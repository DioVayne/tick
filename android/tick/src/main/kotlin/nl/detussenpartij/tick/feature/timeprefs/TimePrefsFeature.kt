package nl.detussenpartij.tick.feature.timeprefs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.settings.AccountSettings

/**
 * The block "Time" of Settings, as the web app has it (`paintLangTime` in public/settingsview.js, without the
 * language): the time zone (with "from this device"), the time a reminder gets when only a day is picked, when a
 * repeating task that still waits lapses, and the day a week starts on.
 *
 * These live on the account, not on the phone: they are read and changed on the server (`TickRepository.settings`),
 * only with a connection, and what the app keeps of them follows at once, so the pickers, the Calendar and Tidy up
 * use the new value without waiting for a sync.
 *
 * Only on a Tick that lets the app change them (`appSettings` in `GET /api/config`). No switch: it is a block of
 * settings, not something to turn off.
 */
object TimePrefsFeature : Feature {
    override val id = "timeprefs"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_time_block) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_timeprefs) }
    override val userSwitchable = false

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(AccountSettings.SERVER_FLAG)

    override val settingsSection = SettingsSection(
        id = "timeprefs",
        title = { stringResource(R.string.set_time_block) },
        // As in the web app: under "For you", after the notifications and before the account.
        order = 20,
        group = SettingsGroup.You,
        icon = TickIcons.Globe,
        subtitle = { stringResource(R.string.nat_line_timeprefs) },
        content = { TimePrefsSettings() },
    )
}
