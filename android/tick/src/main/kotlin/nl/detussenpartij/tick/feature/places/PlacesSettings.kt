package nl.detussenpartij.tick.feature.places

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.NeededRight
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.MasterAccess
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.feature.settings.PageRights
import nl.detussenpartij.tick.feature.settings.PageWarning
import nl.detussenpartij.tick.feature.settings.PageWarnings
import nl.detussenpartij.tick.feature.settings.featureOn
import nl.detussenpartij.tick.feature.settings.rememberPageRights
import nl.detussenpartij.tick.feature.settings.warning
import nl.detussenpartij.tick.openSettings
import nl.detussenpartij.tick.rememberPlacesInUse

/**
 * How the phone stands for place alerts: what it allows from the one source for that ([rememberPageRights]), and whether
 * location is switched on at all, which is no permission and changes by the day.
 */
@Composable
private fun placesState(rights: PageRights): PlacesState {
    val context = LocalContext.current
    var location by remember { mutableStateOf(LegacyLocation.permissions(context).systemLocation) }
    LifecycleResumeEffect(Unit) {
        location = LegacyLocation.permissions(context).systemLocation
        onPauseOrDispose {}
    }
    val facts = rights.facts
    return PlacesState(facts.notifications, channelBlocked = !facts.placeChannel, fine = facts.location, background = facts.locationAlways, systemLocation = location)
}

private fun PageRights.noLocation(): NeededRight? = missing(PlacesFeature.id).firstOrNull { it.check == PhoneCheck.LOCATION || it.check == PhoneCheck.LOCATION_ALWAYS }

/**
 * What the switch "Use location notifications" needs of the phone, and the questions for it step by step, each with its
 * explanation ([PlacesFlow]; a task that gets a place asks the same). What Android does not ask any more leads to the
 * phone's settings at once, as the warning on top of the page does.
 */
@Composable
internal fun placesAccess(): MasterAccess {
    val context = LocalContext.current
    val rights = rememberPageRights()
    val state = placesState(rights)
    // Back on the screen (also from the phone's settings): set the places when that is possible now.
    LifecycleResumeEffect(Unit) {
        LegacyLocation.resumed(context)
        onPauseOrDispose {}
    }
    val ask = rememberPlacesAsk()
    val refused = rights.noLocation()?.takeIf { !it.asks }
    val step = PlacesFlow.next(state)
    val (title, why) = when {
        refused != null -> R.string.nat_loc_always to R.string.nat_loc_settings_hint_background
        step == PlacesStep.EXPLAIN_LOCATION -> R.string.nat_pair_loc_title to R.string.nat_pair_loc_text
        step == PlacesStep.EXPLAIN_BACKGROUND -> R.string.nat_loc_background_title to R.string.nat_loc_background_text
        else -> R.string.nat_loc_channel to R.string.nat_places_refused_text
    }
    return MasterAccess(
        missing = PlacesFlow.missing(context, state),
        title = stringResource(title),
        why = stringResource(why),
        allow = { if (refused != null) rights.go(refused) else ask.allow() },
        ask = { if (refused != null) rights.go(refused) else ask.start() },
        opens = refused != null || step == PlacesStep.CHANNEL_SETTINGS || step == PlacesStep.LOCATION_SETTINGS,
    )
}

/**
 * On top of Places, why no notification comes at a place: only while they are switched on and used (there is a place, or
 * a task with one). Switched off in Tick is a choice, and the large switch says it.
 *
 * That the phone allows no notifications at all is said on top of Notifications; here only when the reminders are off,
 * or when just the category of location notifications is.
 */
@Composable
internal fun PlacesWarning() {
    if (!featureOn(PlacesFeature.id) || rememberPlacesInUse() != true) return
    val context = LocalContext.current
    val rights = rememberPageRights()
    val state = placesState(rights)
    val reminders = featureOn("reminders")
    val warnings = rights.missing(PlacesFeature.id).filter { it.check != PhoneCheck.NOTIFICATIONS || !reminders || state.notifications }.map { right ->
        if (right.check == PhoneCheck.NOTIFICATIONS) rights.warning(right, TickIcons.Bell, stringResource(right.title), stringResource(right.text))
        else rights.warning(right, TickIcons.Place, stringResource(R.string.nat_loc_always), stringResource(if (right.asks) R.string.nat_loc_always_ask else R.string.nat_loc_settings_hint_background))
    }
    val off = PageWarning(
        TickIcons.Place, stringResource(R.string.nat_loc_phone_off), stringResource(R.string.nat_loc_phone_off_do),
        RowButton(stringResource(R.string.nat_need_open), outside = true) { context.openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
    )
    PageWarnings(if (state.systemLocation) warnings else warnings + off)
}

/**
 * "2 places, notifications on" (or off, when the person switched them off), for the start screen of Settings. While the
 * phone does not allow something only "2 places": the card on top of that screen says what is wrong, and "on" would be
 * a lie.
 */
@Composable
internal fun placesLine(): SettingsLine {
    val context = LocalContext.current
    val places = LocalRepository.current.places
    val count by places.count.collectAsStateWithLifecycle(null)
    // Nobody opened the list on this phone yet: ask, once.
    LaunchedEffect(places) { if (places.count.first() == null) places.load() }
    val allowed = PlacesFlow.missing(context, placesState(rememberPageRights())) == null
    val on = placesOn()
    val n = count ?: return SettingsLine.Unknown
    if (n == 0) return SettingsLine.Says(stringResource(R.string.nat_now_no_places))
    val many = if (n == 1) stringResource(R.string.set_places_one) else stringResource(R.string.set_places_count, n.toString())
    return SettingsLine.Says(if (!on) stringResource(R.string.nat_now_places_off, many) else if (allowed) stringResource(R.string.nat_now_places_on, many) else many)
}

/** Did the person leave the notifications at places switched on? */
@Composable
private fun placesOn(): Boolean = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().any { it.id == PlacesFeature.id }

/** What the phone says of the places it watches, read anew each time the screen comes back; null for the first moment. */
@Composable
private fun placesState(): PlacesState? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<PlacesState?>(null) }
    LifecycleResumeEffect(Unit) {
        scope.launch { state = LegacyLocation.placesState(context) }
        onPauseOrDispose {}
    }
    return state
}

/** Your places in Settings, and that some tasks are not watched when there are more than a phone watches. */
@Composable
internal fun PlacesBlock() {
    val context = LocalContext.current
    // Only while the notifications are on: without them nothing is watched, and that is what the switch says.
    val on = placesOn()
    if (on) placesState()?.let { PlacesFlow.skipped(context, it) }?.let { RowBox { Text(it, style = TickTheme.type.meta, color = TickTheme.colors.bell) } }
    PlaceList(change = on)
}

/** The page with the log of what Tick did with your places, and the button that copies it to send it along with a question. */
@Composable
internal fun PlacesLog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var log by remember { mutableStateOf("") }
    LifecycleResumeEffect(Unit) {
        scope.launch { log = LegacyLocation.logText(context) }
        onPauseOrDispose {}
    }
    PlacesLogContent(log, placesState()?.let { PlacesFlow.stats(context, it) }) { LegacyLocation.copyLog(context) }
}

/** The page without its wiring. [stats]: how late the notifications came on average ([PlacesFlow.stats]). */
@Composable
internal fun PlacesLogContent(log: String, stats: String? = null, onCopy: () -> Unit) {
    RowGroup {
        stats?.let { RowBox { Text(it, style = TickTheme.type.body, color = TickTheme.colors.text) } }
        OpenRow(stringResource(R.string.nat_geolog_copy), action = true, onClick = onCopy)
    }
    // Above the log: that can be very long.
    InfoLine(stringResource(R.string.nat_info_geolog))
    RowGroup { RowBox { Text(log, style = TickTheme.type.meta, color = TickTheme.colors.text) } }
}
