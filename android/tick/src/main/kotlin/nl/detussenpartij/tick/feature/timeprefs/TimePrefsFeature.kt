package nl.detussenpartij.tick.feature.timeprefs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsFind
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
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
 * Only on a Tick that lets the app change them (`appSettings` in `GET /api/config`). No switch: these are
 * settings, not something to turn off.
 */
object TimePrefsFeature : Feature {
    override val id = "timeprefs"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_time_block) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_timeprefs) }
    override val userSwitchable = false

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(AccountSettings.SERVER_FLAG)

    /** The time a reminder gets stands with the notifications, the rest under "Calendar and time". */
    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "remindertime",
            title = R.string.set_reminder_time,
            group = SettingsGroup.Notify,
            order = 20,
            words = R.string.nat_find_reminder_time,
            heading = SettingsHeading.Reminders,
            everyDevice = true,
            line = { withoutTimeLine() },
            info = { stringResource(R.string.nat_info_times) },
            content = { TimePrefsSettings(TimePrefsPart.REMINDER) },
        ),
        SettingsSection(
            id = "timeprefs",
            title = R.string.nat_group_time,
            group = SettingsGroup.Time,
            order = 10,
            words = R.string.nat_find_timezone,
            finds = listOf(
                SettingsFind(WEEK_START, R.string.set_week_start, R.string.nat_find_week),
                SettingsFind(DAY_RESET, R.string.set_day_reset, R.string.nat_find_day_reset),
                SettingsFind(TIMEZONE, R.string.set_timezone, R.string.nat_find_timezone),
            ),
            everyDevice = true,
            line = { weekLine() },
            info = { stringResource(R.string.nat_info_everywhere) },
            content = { TimePrefsSettings(TimePrefsPart.TIME) },
        ),
    )

    const val WEEK_START = "timeprefs.week"
    const val DAY_RESET = "timeprefs.reset"
    const val TIMEZONE = "timeprefs.zone"
}
