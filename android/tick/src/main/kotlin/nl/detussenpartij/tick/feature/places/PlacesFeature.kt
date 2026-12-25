package nl.detussenpartij.tick.feature.places

import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.TimelineLine

/**
 * Place alerts: a notification for a task when you arrive at or leave its place, also with the app closed. The work
 * is the code of the old app, copied as it was (`src/main/java`: Geo, GeofenceReceiver, SafetyNet, Notify, …, and
 * "only when everything fits" with its alarm, CondAllAlarm); this feature starts and stops it through
 * [LegacyLocation] and adds the block to Settings: the permissions, how late notifications came and the log.
 *
 * Switched off (Settings → Features) the geofences, the alarm and the subscription to driving and cycling go, and a
 * sync, the 15-minute job and a restart of the phone set nothing again.
 */
object PlacesFeature : Feature {
    override val id = "places"

    init {
        // In every start of the process, also one without a screen (a geofence, the job, a restart): the app's
        // feature list names this object, so the work that follows a sync is hung on the data layer before any runs.
        LegacyLocation.install()
    }

    override val settingsSection = SettingsSection(
        id = "places",
        title = { stringResource(R.string.nat_loc_channel) },
        order = 40,
        content = { PlacesSettings() },
    )

    /** "Remind me at a place" in the composer and the detail panel (PlaceLine.kt). */
    override fun timelineLines(): List<TimelineLine> = listOf(PlaceTimelineLine)

    override fun start(ctx: FeatureContext) = LegacyLocation.startPlaces()

    override fun stop() = LegacyLocation.stopPlaces()
}
