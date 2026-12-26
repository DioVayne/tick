package nl.detussenpartij.tick.feature.voice

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.phoneNeeds

/**
 * Speaking tasks: the microphone button in Quick add records up to a minute, the server turns it into a list of
 * tasks, and nothing is added until you checked that list and tapped Add. The work is the code of the old app
 * (`src/general/java`: VoiceAdd; `src/main/java`: VoicePlan); `LegacyPhone.install` puts it on the hook of
 * QuickAddActivity.
 *
 * Not in the Google Play build: that build does not compile VoiceAdd at all (`src/play/java`), has no microphone
 * permission, and the app's feature list leaves the id out. In the general build it exists only on a Tick where the
 * owner turned the test feature `voicetasks` on and the server can do it (`voiceTasks` in the server's settings).
 *
 * Switched off (Settings → Features) the microphone button is not in Quick add. The window of Quick add runs without
 * the registry of features having started anything, so it reads the layers itself (VoiceAdd.available: the build,
 * the user's switch and the server's setting); this object gives the feature its switch and its block in Settings.
 */
object VoiceFeature : Feature, KeepsUnsent {
    override val id = "voice"
    override val name: (@Composable () -> String) = { stringResource(R.string.voice_button) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_voice) }
    override val needsLine: (@Composable () -> String?) = { phoneNeeds(PhoneCheck.MICROPHONE) }

    /** The server's setting that says speaking tasks is on for this Tick. */
    const val SERVER_FLAG = LegacyPhone.VOICE_FLAG

    init {
        LegacyPhone.install()
    }

    override fun available(ctx: FeatureContext): Boolean = !ctx.build.playStore && LegacyPhone.voiceInBuild() && ctx.server.flag(SERVER_FLAG)

    /** A recording, or the tasks made of it, that was not added yet. */
    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? = if (LegacyPhone.spokenWaits(context)) Unsent(1, R.string.nat_unsent_spoken) else null

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "voice",
            title = R.string.voice_button,
            group = SettingsGroup.Tasks,
            order = 20,
            words = R.string.nat_find_voice,
            line = { stringResource(R.string.nat_now_voice) },
            content = { BlockText(stringResource(R.string.nat_voice_help), quiet = true) },
        ),
    )
}
