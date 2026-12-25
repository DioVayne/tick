package nl.detussenpartij.tick.feature.reminders

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.notify.AndroidNoticeBoard
import nl.detussenpartij.tick.core.notify.NoticeTexts
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.phoneNeeds

/**
 * Reminders as real Android notifications: when a task's reminder time comes the phone shows it by itself, also
 * without a connection, with the buttons Done and In 1 hour. The work is in `:core` (`core.notify`: one alarm for the
 * next reminder, the channel `herinneringen`, the buttons, no doubles with a push of the server); this feature gives
 * it the app's texts, switches it on and off, and adds the Notifications block to Settings.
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

    override val settingsSection = SettingsSection(
        id = "reminders",
        title = { stringResource(R.string.set_notifications) },
        order = 10,
        group = SettingsGroup.You,
        icon = TickIcons.Bell,
        subtitle = { stringResource(R.string.nat_line_reminders) },
        content = { RemindersSettings() },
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
