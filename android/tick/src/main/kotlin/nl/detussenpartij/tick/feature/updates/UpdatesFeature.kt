package nl.detussenpartij.tick.feature.updates

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.phoneNeeds

/**
 * The update check of the general app (the one from GitHub, not from Google Play): once a day the app asks GitHub
 * Releases whether there is a newer version and tells so in a notification; Settings has a button that asks now. A
 * tap opens the download in the browser. The app never downloads or installs anything by itself, and has no
 * permission to install: Android asks when the downloaded file is opened. The work is the code of the old app
 * (`src/general/java`: Updates; `src/main/java`: UpdateCheck).
 *
 * The safety rule (UpdateRule): the app may only ever offer a file that updates THIS app. The release files are built
 * for one application id; while this app has another one (Tick Next's ends in `.next`) the feature is not available
 * and offers nothing. Not in the Google Play build either: that build does not compile Updates at all, and the app's
 * feature list leaves the id out.
 *
 * Switched off (Settings → Features) the app does not look and tells nothing.
 */
object UpdatesFeature : Feature {
    override val id = "updates"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_update_channel) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_updates) }
    override val needsLine: (@Composable () -> String?) = { phoneNeeds(PhoneCheck.NOTIFICATIONS) }

    init {
        LegacyPhone.install()
    }

    override fun available(ctx: FeatureContext): Boolean = !ctx.build.playStore && LegacyPhone.updatesAvailable()

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "updates",
            title = R.string.nat_update_channel,
            group = SettingsGroup.Advanced,
            order = 100,
            words = R.string.nat_find_updates,
            heading = SettingsHeading.App,
            place = SettingsPlace.Page,
            icon = TickIcons.Download,
            subtitle = { stringResource(R.string.nat_line_updates) },
            content = { UpdatesSettings() },
        ),
    )
}
