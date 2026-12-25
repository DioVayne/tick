package nl.detussenpartij.tick.feature.push

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext

/**
 * Push from the server over Firebase Cloud Messaging: what the phone cannot know by itself (a task someone shares
 * with you, a trigger of Home Assistant, a clash with the calendar, the daily round of overdue tasks) arrives as a
 * notification without the app being open, and a reminder made elsewhere arrives without waiting for the next sync.
 *
 * Asleep until the owner of the server set Firebase up: the server then gives the Firebase project in
 * `GET /api/config` (`fcm`), and only then, and only when it lists this app, is Firebase started at all. What shows
 * and what the buttons do is `core.notify`, the same code as the phone's own reminders.
 *
 * The Firebase library is only in a build with push ([PushBackend], chosen by `-PtickPush` in build.gradle); a build
 * without it has this feature switched off for good and Settings says so.
 */
object PushFeature : Feature {
    override val id = "push"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_name_push) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_push) }

    /** Part of notifications: the user's switch is the one of reminders. */
    override val userSwitchable: Boolean get() = false

    override fun available(ctx: FeatureContext): Boolean = PushBackend.IN_BUILD

    override fun start(ctx: FeatureContext) {
        val core = TickCore.peek() ?: return
        PushBackend.source(core.context)?.let(core.push::start)
    }

    override fun stop() {
        TickCore.peek()?.push?.stop()
    }
}
