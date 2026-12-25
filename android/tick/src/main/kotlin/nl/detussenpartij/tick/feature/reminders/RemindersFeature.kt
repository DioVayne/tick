package nl.detussenpartij.tick.feature.reminders

import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.notify.NoticeTexts
import nl.detussenpartij.tick.core.notify.Notices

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
        order = 30,
        content = { RemindersSettings() },
    )

    // The switch is remembered in `:core`, because an alarm starts the app without starting its features.
    override fun start(ctx: FeatureContext) {
        TickCore.peek()?.reminders?.setEnabled(true)
    }

    override fun stop() {
        TickCore.peek()?.reminders?.setEnabled(false)
    }
}
