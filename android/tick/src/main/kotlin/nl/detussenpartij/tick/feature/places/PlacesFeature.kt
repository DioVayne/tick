package nl.detussenpartij.tick.feature.places

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.data.featureOn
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
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.web.WebMap
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.phoneNeeds
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.WebPageTexts

/**
 * Place alerts: a notification for a task when you arrive at or leave its place, also with the app closed. The work
 * is the code of the old app, copied as it was (`src/main/java`: Geo, GeofenceReceiver, SafetyNet, Notify, …, and
 * "only when everything fits" with its alarm, CondAllAlarm); this feature starts and stops it through
 * [LegacyLocation] and adds to Settings whether they work, how late notifications came, and the log.
 *
 * Switched off (Settings → Features) the geofences, the alarm and the subscription to driving and cycling go, and a
 * sync, the 15-minute job and a restart of the phone set nothing again.
 *
 * It also gives the screens that pick a place their map ([PlaceMap], [WebMap]): a page of the Tick.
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
        return listOf(ListPart(id = "places.bar", above = true, order = ListPart.FIRST, known = { look.known() }) { PlaceBar(look, it) })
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
            group = SettingsGroup.Places,
            order = 70,
            words = R.string.nat_find_geolog,
            heading = SettingsHeading.Check,
            place = SettingsPlace.Page,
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

    private var watching: Job? = null

    /** The map is offered while this feature is on and there is one for who is logged in (`TickRepository.mapAccess`). */
    override fun start(ctx: FeatureContext) {
        LegacyLocation.startPlaces()
        val core = TickCore.peek() ?: return
        watching?.cancel()
        watching = core.scope.launch { core.repository.mapAccess.collect { offerMap(it == MapAccess.YES) } }
    }

    override fun stop() {
        watching?.cancel()
        watching = null
        offerMap(false)
        LegacyLocation.stopPlaces()
    }

    /** Gives the place chooser its map ([PlaceMap]), or takes it away; without one it says why. */
    internal fun offerMap(offer: Boolean) {
        PlaceMap.screen = if (offer) MAP else null
    }

    private val MAP: @Composable (PlaceMapControl, Modifier) -> Unit = { map, modifier -> WebMap(map, WebPageTexts, modifier) }

    override fun onLanguageChanged() = LegacyLocation.nameChannel()
}
