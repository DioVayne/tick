package nl.detussenpartij.tick.feature.places

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsMaster
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.feature.settings.featureOn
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

    /** The switch in Settings that says what is missing and asks for it. */
    const val SETTINGS = "places"

    /** "Location reminders are not working on this phone", above everything else in a list ([PlaceBar]). */
    override fun listParts(): List<ListPart> {
        val look = PlaceBarLook()
        return listOf(ListPart(id = "places.bar", above = true, order = ListPart.FIRST, known = { look.known() }) { PlaceBar(look) })
    }

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "placelist",
            title = R.string.nat_head_your_places,
            group = SettingsGroup.Places,
            order = 10,
            words = R.string.nat_find_place_list,
            heading = SettingsHeading.YourPlaces,
            info = { stringResource(R.string.nat_info_location) + " " + stringResource(if (featureOn("drive")) R.string.nat_info_places_drive else R.string.nat_info_places) },
            // A place is also picked for a task by hand, and it counts on the other devices.
            stays = true,
            line = { placesLine() },
            content = { PlacesBlock() },
        ),
        SettingsSection(
            id = "geolog",
            title = R.string.nat_geolog_page,
            group = SettingsGroup.Phone,
            order = 50,
            words = R.string.nat_find_geolog,
            heading = SettingsHeading.PlaceCheck,
            place = SettingsPlace.Page,
            icon = TickIcons.Place,
            subtitle = { stringResource(R.string.nat_geolog_note) },
            content = { PlacesLog() },
        ),
    )

    override val master = SettingsMaster(
        group = SettingsGroup.Places,
        title = R.string.nat_use_places,
        words = R.string.nat_find_places,
        note = { on -> if (on) null else stringResource(R.string.nat_places_off) },
        access = { placesAccess() },
        notice = { PlacesWarning() },
    )

    /** Making or changing a favourite on the map, from the list in Settings; the argument is its id, or none for a new one. */
    override fun destinations() = listOf(
        Destination(
            id = EDIT,
            label = { stringResource(R.string.set_places) },
            title = { arg -> stringResource(if (arg == null) R.string.map_new_place else R.string.map_edit_place) },
            overlay = true,
            fresh = true,
            content = { arg -> PlaceEditor(arg) },
        ),
    )

    internal const val EDIT = "places.edit"

    /** "Remind me at a place" in the composer and the detail panel (PlaceLine.kt). */
    override fun timelineLines(): List<TimelineLine> = listOf(PlaceTimelineLine)

    override fun start(ctx: FeatureContext) = LegacyLocation.startPlaces()

    override fun stop() = LegacyLocation.stopPlaces()

    override fun onLanguageChanged() = LegacyLocation.nameChannel()
}
