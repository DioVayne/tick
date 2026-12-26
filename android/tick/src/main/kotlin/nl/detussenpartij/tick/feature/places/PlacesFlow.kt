package nl.detussenpartij.tick.feature.places

import android.content.Context
import kotlin.math.abs
import kotlin.math.roundToInt
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.R

/** What the button "Turn on location notifications" does next; see [PlacesFlow]. */
enum class PlacesStep {
    /** Explain why Tick wants your location, then the phone asks for location and notifications. */
    EXPLAIN_LOCATION,

    /** Location is there, notifications are not: the phone asks without an explanation of ours. */
    ASK_FOREGROUND,

    /** Explain "Allow all the time", then the phone asks for it (its own screen). */
    EXPLAIN_BACKGROUND,

    /** The channel of place alerts is switched off: the phone's settings of that channel. */
    CHANNEL_SETTINGS,

    /** Location is off on the phone: the phone's location settings. */
    LOCATION_SETTINGS,

    /** The phone no longer asks (refused before): the app's page in the phone's settings, with a hint. */
    APP_SETTINGS,
    APP_SETTINGS_BACKGROUND,

    /** Everything is there: register the places with Android now. */
    REGISTER,

    /** Refused this time; the phone will ask again next time. */
    NOTHING,
}

/**
 * The order in which the app asks what place alerts need, as the old app did (`MainActivity.enableLocation`): first
 * location and notifications in one question of the phone, with our explanation before it (Google Play wants the
 * explanation in the app before the system's question); then, apart, "Allow all the time", again explained first;
 * then what only the phone's settings can change.
 */
object PlacesFlow {
    /** The button was tapped. */
    fun next(s: PlacesState): PlacesStep = when {
        !s.notifications || !s.fine -> if (s.fine) PlacesStep.ASK_FOREGROUND else PlacesStep.EXPLAIN_LOCATION
        !s.background -> PlacesStep.EXPLAIN_BACKGROUND
        s.channelBlocked -> PlacesStep.CHANNEL_SETTINGS
        !s.systemLocation -> PlacesStep.LOCATION_SETTINGS
        else -> PlacesStep.REGISTER
    }

    /** The phone asked for location and notifications. [canAskAgain]: it would still show that question. */
    fun afterForeground(s: PlacesState, canAskAgain: Boolean): PlacesStep = when {
        s.notifications && s.fine -> next(s)
        !canAskAgain -> PlacesStep.APP_SETTINGS
        else -> PlacesStep.NOTHING
    }

    /** The phone asked for "Allow all the time". [wouldExplain]: Android says it would ask again (refused once). */
    fun afterBackground(s: PlacesState, wouldExplain: Boolean): PlacesStep = when {
        s.background -> next(s)
        !wouldExplain -> PlacesStep.APP_SETTINGS_BACKGROUND
        else -> PlacesStep.NOTHING
    }

    /**
     * Would Android still show the question for notifications and location? Not when notifications were switched off
     * in the app's settings (that only comes back there), nor when a permission was refused for good.
     *
     * @param notificationPermission the permission is given (always true before Android 13, which has none)
     * @param notificationsEnabled notifications of the app are on in the phone's settings
     * @param fineRationale, notificationRationale Android's `shouldShowRequestPermissionRationale` for each
     */
    fun canAskAgain(notificationPermission: Boolean, notificationsEnabled: Boolean, fine: Boolean, fineRationale: Boolean, notificationRationale: Boolean): Boolean {
        if (notificationPermission && !notificationsEnabled) return false
        if (!fine && !fineRationale) return false
        return notificationPermission || notificationRationale
    }

    /** "Still needed: location", or null when place alerts work. */
    fun missing(context: Context, s: PlacesState): String? {
        val missing = buildList {
            if (!s.notifications) add(context.getString(R.string.nat_loc_missing_notifications))
            else if (s.channelBlocked) add(context.getString(R.string.nat_loc_missing_channel))
            if (!s.fine) add(context.getString(R.string.nat_loc_missing_location))
            if (!s.background) add(context.getString(R.string.nat_loc_missing_background))
            if (!s.systemLocation) add(context.getString(R.string.nat_loc_missing_system_location))
        }
        return if (missing.isEmpty()) null else context.getString(R.string.nat_loc_status_missing, missing.joinToString(", "))
    }

    /** How many tasks do not fit in what a phone watches; null when all do. */
    fun skipped(context: Context, s: PlacesState): String? {
        if (s.skipped <= 0) return null
        val text = if (s.skipped == 1) R.string.nat_loc_status_too_many_one else R.string.nat_loc_status_too_many
        return context.getString(text, s.skipped.toString(), LegacyLocation.MAX_PLACES.toString())
    }

    /** How late arrival notifications came, in all and by car and by bike; null without measurements. */
    fun stats(context: Context, s: PlacesState): String? {
        val all = s.arrivals ?: return null
        val lines = ArrayList<String>()
        lines += context.getString(
            if (all.avgLate >= 0) R.string.nat_loc_stats_inside else R.string.nat_loc_stats_before,
            meters(all.avgLate), all.count.toString(),
        )
        for ((mode, name) in listOf(s.car to R.string.nat_road_car, s.bike to R.string.nat_road_bike)) {
            if (mode == null) continue
            lines += context.getString(
                if (mode.avgLate >= 0) R.string.nat_loc_stats_mode_inside else R.string.nat_loc_stats_mode_before,
                context.getString(name), meters(mode.avgLate),
            )
        }
        return lines.joinToString("\n")
    }

    private fun meters(avgLate: Double): String = abs(avgLate).roundToInt().toString()
}
