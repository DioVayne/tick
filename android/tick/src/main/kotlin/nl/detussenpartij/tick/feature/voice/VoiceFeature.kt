package nl.detussenpartij.tick.feature.voice

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.VoiceInApp
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.phoneNeeds

/**
 * Speaking tasks: the microphone records up to a minute, the server turns it into a list of tasks, and nothing is added
 * until you checked that list and tapped Save. It is in the bar "New task" above the tasks, in the card for a new task
 * ([addButton], as `initVoice` of public/voicetasks.js) and in Quick add. The work is the code of the old app
 * (`src/general/java`: VoiceAdd; `src/main/java`: VoicePlan), in all three places; `LegacyPhone.install` puts it on
 * the hook of QuickAddActivity, and [VoiceInApp] gives it the window of the app.
 *
 * Not in the Google Play build: that build does not compile VoiceAdd at all (`src/play/java`), has no microphone
 * permission, and the app's feature list leaves the id out. In the general build it exists only on a Tick where the
 * owner turned the test feature `voicetasks` on and the server can do it (`voiceTasks` in the server's settings).
 *
 * Switched off (Settings → Features, or the page "AI features": the same switch) there is no microphone anywhere. The
 * window of Quick add runs without the registry of features having started anything, so it reads the layers itself
 * (VoiceAdd.available: the build, the user's switch and the server's setting); this object gives the feature its
 * switch and its block in Settings.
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

    override val addButton: (@Composable (list: String) -> Unit) = { list -> Microphone(list) }

    /** Nothing to see: it holds the dialogs of a recording ([VoiceInApp.Window]). */
    override val appLayer: (@Composable (lastTap: () -> Offset?) -> Unit) = { VoiceInApp.Window() }

    /** A recording, or the tasks made of it, that was not added yet. */
    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? = if (LegacyPhone.spokenWaits(context)) Unsent(1, R.string.nat_unsent_spoken) else null

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "voice",
            title = R.string.voice_button,
            group = SettingsGroup.Tasks,
            order = 40,
            words = R.string.nat_find_voice,
            heading = SettingsHeading.Adding,
            place = SettingsPlace.Page,
            subtitle = { stringResource(R.string.nat_voice_from) },
            content = { VoiceSettings() },
        ),
    )
}

/** The page of speaking tasks: where the microphone is and what it does. Its switch is with the AI features. */
@Composable
private fun VoiceSettings() {
    RowGroup { RowBox { Text(stringResource(R.string.nat_voice_help), style = TickTheme.type.body, color = TickTheme.colors.text) } }
    InfoLine(stringResource(R.string.nat_info_voice))
}

/** The microphone (`.voice-btn`): 20 dp in the colour of a link, with room for a finger. */
@Composable
private fun Microphone(list: String) {
    val window = LocalActivity.current ?: return
    val says = stringResource(R.string.voice_button)
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { VoiceInApp.speak(window, list) }.semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Icon(TickIcons.Mic, contentDescription = null, tint = TickTheme.colors.link, modifier = Modifier.size(20.dp))
    }
}
