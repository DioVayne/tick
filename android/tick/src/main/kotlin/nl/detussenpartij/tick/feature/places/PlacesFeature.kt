package nl.detussenpartij.tick.feature.places

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.phoneNeeds

/**
 * Place alerts: a notification for a task when you arrive at or leave its place, also with the app closed. The work
 * is the code of the old app, copied as it was (`src/main/java`: Geo, GeofenceReceiver, SafetyNet, Notify, …, and
 * "only when everything fits" with its alarm, CondAllAlarm); this feature starts and stops it through
 * [LegacyLocation] and adds to Settings whether they work, how late notifications came, and the log.
 *
 * Switched off (Settings → Features) the geofences, the alarm and the subscription to driving and cycling go, and a
 * sync, the 15-minute job and a restart of the phone set nothing again.
 */
object PlacesFeature : Feature {
    override val id = "places"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_loc_channel) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_places) }
    override val needsLine: (@Composable () -> String?) = { phoneNeeds(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS) }

    init {
        // In every start of the process, also one without a screen (a geofence, the job, a restart): the app's
        // feature list names this object, so the work that follows a sync is hung on the data layer before any runs.
        LegacyLocation.install()
    }

    /** The block in Settings that says what is missing and asks for it. */
    const val SETTINGS = "places"

    /** "Location reminders are not working on this phone", above everything else in a list ([PlaceBar]). */
    override fun listParts() = listOf(ListPart(id = "places.bar", above = true, order = ListPart.FIRST) { PlaceBar() })

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = SETTINGS,
            title = R.string.nat_loc_channel,
            group = SettingsGroup.Notify,
            order = 40,
            words = R.string.nat_find_places,
            heading = SettingsHeading.Places,
            content = { PlacesSettings() },
        ),
        SettingsSection(
            id = "geolog",
            title = R.string.nat_geolog_title,
            group = SettingsGroup.Advanced,
            order = 40,
            words = R.string.nat_find_geolog,
            heading = SettingsHeading.Phone,
            place = SettingsPlace.Page,
            icon = TickIcons.Place,
            subtitle = { stringResource(R.string.nat_geolog_note) },
            content = { PlacesLog() },
        ),
    )

    /** "Remind me at a place" in the composer and the detail panel (PlaceLine.kt). */
    override fun timelineLines(): List<TimelineLine> = listOf(PlaceTimelineLine)

    override fun start(ctx: FeatureContext) = LegacyLocation.startPlaces()

    override fun stop() = LegacyLocation.stopPlaces()

    override fun onLanguageChanged() = LegacyLocation.nameChannel()
}
