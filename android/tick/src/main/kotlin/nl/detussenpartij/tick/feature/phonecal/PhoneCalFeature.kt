package nl.detussenpartij.tick.feature.phonecal

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.calendarLine
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.phoneNeeds

/**
 * "Calendars on this phone": Tick uses the calendars that are already on the phone (Google, Samsung, the Outlook
 * app), without an address. The app reads the ticked calendars (it never writes) and sends the titles and times of
 * the next six weeks to the server, which then knows when you are busy, also on your computer. The work is the code
 * of the old app (`src/main/java`: PhoneCal, PhoneCalPlan, PhoneCalView); this feature adds its block to Settings.
 *
 * It only exists on a Tick that offers calendars (`calendarFeeds` in the server's settings; the address it sends to
 * does not exist otherwise). Sending rides on the sync (`LegacyPhone.install`), with the brake of the old app: at
 * most once per 14 minutes, at once when the ticks changed.
 *
 * Switched off (Settings → Features) nothing is read or sent, and the server is told once to forget the calendars of
 * this phone; the ticks stay on the phone and go to the server again when the feature is switched on.
 */
object PhoneCalFeature : Feature {
    override val id = "phonecal"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_phonecal_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_phonecal) }
    override val needsLine: (@Composable () -> String?) = { phoneNeeds(PhoneCheck.CALENDAR) }

    /** The server's setting that says calendars can be linked on this Tick. */
    const val SERVER_FLAG = LegacyPhone.CALENDARS_FLAG

    init {
        LegacyPhone.install()
    }

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "phonecal",
            title = R.string.nat_phonecal_title,
            group = SettingsGroup.Calendars,
            order = 10,
            words = R.string.nat_find_phonecal,
            heading = SettingsHeading.OnThisPhone,
            line = { calendarLine() },
            info = { stringResource(R.string.nat_info_phonecal) },
            content = { PhoneCalSettings() },
        ),
    )

    override fun start(ctx: FeatureContext) = LegacyPhone.phoneCalSwitched()

    override fun stop() = LegacyPhone.phoneCalSwitched()
}
