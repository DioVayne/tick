package nl.detussenpartij.tick.feature.ai

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * The page "AI features" of Settings (public/aifeatures.js): the features of this app that use AI, each with its
 * switch, and how much of the day's budget they used together. The switches are those of Settings → Features, so a
 * feature that is off for this phone can be put on again here too.
 *
 * There as soon as the server has one of them for this person; no switch of its own, it only shows and switches others.
 */
object AiFeature : Feature {
    override val id = "ai"
    override val userSwitchable = false
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_web_ai) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_web_ai_note) }

    /** The features that use AI by their id, in the order of the web app, with what the server calls them. */
    internal val FLAGS = linkedMapOf("voice" to "voiceTasks", "makesmaller" to "makeSmaller", "aiduration" to "aiDuration", "aimanager" to "aiManager")

    // The Google Play build has no recording, so there speaking tasks alone does not make a page.
    override fun available(ctx: FeatureContext): Boolean = FLAGS.any { (id, flag) -> ctx.server.flag(flag) && !(id == "voice" && ctx.build.playStore) }

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "ai",
            title = R.string.nat_web_ai,
            group = SettingsGroup.Tasks,
            order = 50,
            heading = SettingsHeading.Smart,
            words = R.string.nat_find_ai,
            place = SettingsPlace.Page,
            subtitle = { stringResource(R.string.nat_web_ai_note) },
            content = { AiBlock() },
        ),
    )
}
