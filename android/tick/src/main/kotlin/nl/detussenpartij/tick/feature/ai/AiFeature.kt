package nl.detussenpartij.tick.feature.ai

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * "AI features" in Settings (public/aifeatures.js): how much of the day's budget the features that use AI used together.
 * Each of those brings its own switch to the page ([aiSection]), the same as in the list of features; they count on this
 * phone only.
 *
 * There as soon as the server has one of them for this person; no switch of its own.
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
            id = "ai.budget",
            title = R.string.ai_today,
            group = SettingsGroup.Ai,
            order = 90,
            words = R.string.nat_find_ai,
            place = SettingsPlace.Boxes,
            line = { SettingsLine.Says(aiLine()) },
            info = { stringResource(R.string.nat_info_ai) },
            content = { AiToday() },
        ),
    )
}
