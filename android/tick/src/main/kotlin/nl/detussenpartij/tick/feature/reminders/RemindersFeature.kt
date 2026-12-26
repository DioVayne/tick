package nl.detussenpartij.tick.feature.reminders

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsFind
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.notify.AndroidNoticeBoard
import nl.detussenpartij.tick.core.notify.NoticeTexts
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.phoneNeeds

/**
 * Reminders as real Android notifications: when a task's reminder time comes the phone shows it by itself, also
 * without a connection, with the buttons Done and In 1 hour. The work is in `:core` (`core.notify`: one alarm for the
 * next reminder, the channel `herinneringen`, the buttons, no doubles with a push of the server); this feature gives
 * it the app's texts, switches it on and off, and adds what stands under Notifications in Settings.
 *
 * Switched off (Settings → Features) no alarm is set and nothing is shown, not from a push either.
 */
object RemindersFeature : Feature {
    override val id = "reminders"
    override val name: (@Composable () -> String) = { stringResource(R.string.reminders_channel) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_reminders) }
    override val needsLine: (@Composable () -> String?) = { phoneNeeds(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS) }

    init {
        // In every start of the process, also one for an alarm or a push without a screen: the app's feature list
        // names this object, so it exists before any receiver runs. Until then `:core` shows no notification.
        Notices.texts = NoticeTexts(
            channelName = R.string.reminders_channel,
            channelDescription = R.string.reminders_channel_hint,
            done = R.string.push_done,
            snooze = R.string.push_snooze,
            failedOffline = R.string.push_failed_offline,
            failedAuth = R.string.push_failed_auth,
            failedServer = R.string.push_failed_server,
        )
    }

    /** Whether reminders come, and (on the account) the daily reminder of overdue tasks, on a Tick that lets the app change that. */
    override fun settings(server: ServerConfig) = listOfNotNull(
        SettingsSection(
            id = "reminders",
            title = R.string.set_notifications,
            group = SettingsGroup.Notify,
            order = 10,
            words = R.string.nat_find_notify,
            heading = SettingsHeading.Notifications,
            line = { remindersLine() },
            content = { RemindersSettings() },
        ),
        if (!server.flag(AccountSettings.SERVER_FLAG)) null else SettingsSection(
            id = "overdue",
            title = R.string.set_overdue,
            group = SettingsGroup.Notify,
            order = 30,
            words = R.string.nat_find_overdue,
            heading = SettingsHeading.Notifications,
            finds = listOf(
                SettingsFind("overdue", R.string.set_overdue, R.string.nat_find_overdue),
                SettingsFind(OVERDUE_TIME, R.string.set_overdue_time, R.string.nat_find_overdue),
            ),
            everyDevice = true,
            line = { overdueLine() },
            content = { OverdueSettings() },
        ),
    )

    // The switch is remembered in `:core`, because an alarm starts the app without starting its features.
    override fun start(ctx: FeatureContext) {
        TickCore.peek()?.reminders?.setEnabled(true)
    }

    override fun stop() {
        TickCore.peek()?.reminders?.setEnabled(false)
    }

    // The name of the channel in the phone's settings is a text of the app.
    override fun onLanguageChanged() {
        TickCore.peek()?.let { AndroidNoticeBoard(it.context).ensureChannel() }
    }
}
