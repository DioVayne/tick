package nl.detussenpartij.tick

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import nl.detussenpartij.tick.core.notify.Notices

/** Something the phone must allow for a feature to work, as "What the phone must allow" lists it. */
enum class PhoneCheck {
    NOTIFICATIONS,

    /** "Alarms & reminders": ringing on the minute. */
    EXACT_ALARMS,
    LOCATION,

    /** Location "Allow all the time". */
    LOCATION_ALWAYS,

    /** "Physical activity": driving and cycling. */
    ACTIVITY,
    CALENDAR,
    MICROPHONE,

    /** Not slowed down in the background. */
    BATTERY,
}

/**
 * How the phone stands, read in one go ([PhoneChecks.read]): each permission, and [roadOn], the user's own switch of
 * "on time on the road" (without it nothing needs "Physical activity").
 */
data class PhoneFacts(
    val notifications: Boolean = false,
    /** The permission for notifications itself is there (always so before Android 13); then only the phone's own switch can be off. */
    val notificationPermission: Boolean = true,
    val exactAlarms: Boolean = false,
    val location: Boolean = false,
    val locationAlways: Boolean = false,
    val activity: Boolean = false,
    val calendar: Boolean = false,
    val microphone: Boolean = false,
    val battery: Boolean = false,
    val roadOn: Boolean = false,
    /** The category "Reminders" is on in the phone's settings for Tick's notifications (or was never made yet). */
    val reminderChannel: Boolean = true,
    /** The same for the category of location notifications. */
    val placeChannel: Boolean = true,
    /** What was refused for good ([AskedRights]): Android does not ask any more, only the phone's settings can change it. */
    val refused: Set<PhoneCheck> = emptySet(),
)

/** One line of the list: [check] and whether the phone allows it. */
data class PhoneCheckRow(val check: PhoneCheck, val ok: Boolean, val asks: Boolean = true)

/** What the button of a line does. */
sealed interface PhoneAction {
    /** The phone's own question for these permissions. */
    data class Ask(val permissions: List<String>) : PhoneAction

    /** First Tick's own explanation of why it wants your location ([background]: "all the time"), then the phone's question. */
    data class Explain(val background: Boolean) : PhoneAction

    /** The phone's settings screen for Tick's notifications. */
    data object NotificationSettings : PhoneAction

    /** The page of one category of Tick's notifications in the phone's settings. */
    data class ChannelSettings(val channel: String) : PhoneAction

    /** Tick's own page in the phone's settings, with a hint what to do there for [check]: Android does not ask any more. */
    data class AppSettings(val check: PhoneCheck) : PhoneAction

    /** The phone's settings screen "Alarms & reminders". */
    data object ExactAlarmSettings : PhoneAction

    /** The battery question (in the Google Play build: the app's settings, with a hint). */
    data object Battery : PhoneAction

    /** Tick's own page about the battery in Settings, with the steps for this brand. */
    data object BatteryPage : PhoneAction

    /** Tick's own page in the phone's settings, to change what is allowed already. */
    data object AppPage : PhoneAction
}

/**
 * Which permissions "What the phone must allow" lists: only those a feature that is on needs, so a feature that is switched
 * off (or not in this build) asks for nothing. Pure, so the rule can be tested without a phone.
 */
object PhoneChecks {
    /**
     * The microphone permission, or null in the Google Play build: that app has no voice add, and does not even name
     * the permission (it comes from `GeneralParts`, which that build compiles empty).
     */
    val microphonePermission: String? get() = GeneralParts.MICROPHONE

    /** The categories of notifications for reminders and for places, as the phone knows them. */
    const val REMINDER_CHANNEL: String = Notices.CHANNEL
    const val PLACE_CHANNEL: String = LegacyLocation.CHANNEL

    /** The permission that [check] is about, for what Android asks itself. */
    fun permission(check: PhoneCheck): String? = when (check) {
        PhoneCheck.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
        PhoneCheck.LOCATION -> Manifest.permission.ACCESS_FINE_LOCATION
        PhoneCheck.LOCATION_ALWAYS -> Manifest.permission.ACCESS_BACKGROUND_LOCATION
        PhoneCheck.ACTIVITY -> Manifest.permission.ACTIVITY_RECOGNITION
        PhoneCheck.CALENDAR -> Manifest.permission.READ_CALENDAR
        PhoneCheck.MICROPHONE -> microphonePermission
        PhoneCheck.EXACT_ALARMS, PhoneCheck.BATTERY -> null
    }

    /**
     * @param enabled the ids of the features that are on now (`FeatureRegistry.enabledFlow`).
     * @param playStore the Google Play build: it has no "Physical activity" and no microphone, whatever [enabled] says.
     */
    fun rows(enabled: Set<String>, playStore: Boolean, facts: PhoneFacts): List<PhoneCheckRow> = buildList {
        val places = "places" in enabled
        fun line(check: PhoneCheck, ok: Boolean = ok(check, facts)) =
            add(PhoneCheckRow(check, ok, NeededRights.asks(action(check, facts, reminders = "reminders" in enabled, places = places), playStore)))
        if ("reminders" in enabled || "push" in enabled || places || "updates" in enabled) {
            line(PhoneCheck.NOTIFICATIONS, facts.notifications && offChannel(facts, "reminders" in enabled, places) == null)
        }
        if ("reminders" in enabled) line(PhoneCheck.EXACT_ALARMS)
        if (places) {
            line(PhoneCheck.LOCATION)
            line(PhoneCheck.LOCATION_ALWAYS)
        }
        if (!playStore && places && "road" in enabled && facts.roadOn) line(PhoneCheck.ACTIVITY)
        if ("phonecal" in enabled) line(PhoneCheck.CALENDAR)
        if (!playStore && "voice" in enabled) line(PhoneCheck.MICROPHONE)
        if ("battery" in enabled && (places || "widget" in enabled || "reminders" in enabled)) line(PhoneCheck.BATTERY)
    }

    /** What a tap on a line does that the phone allows already: the screen closest to it where that can be changed. */
    fun change(check: PhoneCheck): PhoneAction = when (check) {
        PhoneCheck.NOTIFICATIONS -> PhoneAction.NotificationSettings
        PhoneCheck.EXACT_ALARMS -> PhoneAction.ExactAlarmSettings
        PhoneCheck.BATTERY -> PhoneAction.BatteryPage
        PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.ACTIVITY, PhoneCheck.CALENDAR, PhoneCheck.MICROPHONE -> PhoneAction.AppPage
    }

    /** The category that is switched off in the phone, of those that tell something: [reminders], or [places]. */
    fun offChannel(facts: PhoneFacts, reminders: Boolean, places: Boolean): String? = when {
        reminders && !facts.reminderChannel -> REMINDER_CHANNEL
        places && !facts.placeChannel -> PLACE_CHANNEL
        else -> null
    }

    /**
     * What the button of [check] does. Location is never asked without Tick's own explanation first (Google Play
     * wants that, and so does a person), and "all the time" only after location itself. What was refused for good is
     * not asked: that leads to the phone's settings.
     *
     * @param reminders the category of reminders counts, and [places] that of location notifications (see [offChannel]).
     */
    fun action(check: PhoneCheck, facts: PhoneFacts, reminders: Boolean = true, places: Boolean = true): PhoneAction = when (check) {
        PhoneCheck.NOTIFICATIONS -> when {
            !facts.notificationPermission && check !in facts.refused -> PhoneAction.Ask(listOf(Manifest.permission.POST_NOTIFICATIONS))
            facts.notifications -> offChannel(facts, reminders, places)?.let { PhoneAction.ChannelSettings(it) } ?: PhoneAction.NotificationSettings
            else -> PhoneAction.NotificationSettings
        }
        PhoneCheck.EXACT_ALARMS -> PhoneAction.ExactAlarmSettings
        PhoneCheck.LOCATION -> if (check in facts.refused) PhoneAction.AppSettings(check) else PhoneAction.Explain(background = false)
        PhoneCheck.LOCATION_ALWAYS -> when {
            !facts.location -> action(PhoneCheck.LOCATION, facts)
            check in facts.refused -> PhoneAction.AppSettings(check)
            else -> PhoneAction.Explain(background = true)
        }
        PhoneCheck.ACTIVITY, PhoneCheck.CALENDAR, PhoneCheck.MICROPHONE ->
            if (check in facts.refused) PhoneAction.AppSettings(check) else PhoneAction.Ask(listOfNotNull(permission(check)))
        PhoneCheck.BATTERY -> PhoneAction.Battery
    }

    /**
     * [missing] as a sentence names it: "all the time" is left out while location itself is missing, because it is
     * asked only after that. The list of permissions has a line for both.
     */
    fun named(missing: List<PhoneCheck>): List<PhoneCheck> = if (PhoneCheck.LOCATION in missing) missing - PhoneCheck.LOCATION_ALWAYS else missing

    /** Does the phone allow [check] now? */
    fun ok(check: PhoneCheck, facts: PhoneFacts): Boolean = when (check) {
        PhoneCheck.NOTIFICATIONS -> facts.notifications
        PhoneCheck.EXACT_ALARMS -> facts.exactAlarms
        PhoneCheck.LOCATION -> facts.location
        PhoneCheck.LOCATION_ALWAYS -> facts.location && facts.locationAlways
        PhoneCheck.ACTIVITY -> facts.activity
        PhoneCheck.CALENDAR -> facts.calendar
        PhoneCheck.MICROPHONE -> facts.microphone
        PhoneCheck.BATTERY -> facts.battery
    }

    /**
     * Did the phone just give something place alerts wait for (location, "all the time", physical activity)? Then
     * the places are registered with Android at once, instead of at the next sync.
     */
    fun gainedLocation(before: PhoneFacts, now: PhoneFacts): Boolean =
        (!before.location && now.location) || (!before.locationAlways && now.locationAlways) || (!before.activity && now.activity)

    /**
     * What the phone does not allow while Tick needs it now, the worst first; at most four, because location counts as
     * one. [NeededRights] says what each means, and everything that warns about it asks there.
     *
     * - Notifications: for reminders, or for places that are in use. Reminders that somebody switched off in Tick need
     *   nothing, and that there is a message from the server or a newer version is no reason to warn.
     * - "Alarms & reminders": for reminders.
     * - The battery: while places or the widget is on, unless the person chose to leave it ([batteryLeft], see
     *   [BatteryChoice]).
     * - Location: for places that are in use; "all the time" only once location itself is allowed.
     *
     * The calendar, the microphone and physical activity belong to their own feature, which says it where it is used.
     *
     * @param placesInUse there is a saved place, or an open task with a place.
     */
    fun needed(enabled: Set<String>, facts: PhoneFacts, placesInUse: Boolean, batteryLeft: Boolean): List<PhoneCheck> = buildList {
        val places = "places" in enabled
        val used = places && placesInUse
        val reminders = "reminders" in enabled
        if ((reminders || used) && !(facts.notifications && offChannel(facts, reminders, used) == null)) add(PhoneCheck.NOTIFICATIONS)
        if (reminders && !facts.exactAlarms) add(PhoneCheck.EXACT_ALARMS)
        if ("battery" in enabled && (places || "widget" in enabled) && !facts.battery && !batteryLeft) add(PhoneCheck.BATTERY)
        if (used && !facts.location) add(PhoneCheck.LOCATION) else if (used && !facts.locationAlways) add(PhoneCheck.LOCATION_ALWAYS)
    }

    /**
     * Reads how the phone stands. Cheap (no database, no network; what the app keeps itself is in memory by then): fine
     * on the main thread. Whether Android still asks for something only the activity behind [context] can tell.
     */
    fun read(context: Context): PhoneFacts {
        fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val notices = context.getSystemService(NotificationManager::class.java)
        // Asked without making it: a category that was never made is not switched off.
        fun on(channel: String) = notices.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
        return PhoneFacts(
            notifications = DeviceStatus.notificationsOk(context),
            notificationPermission = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
            exactAlarms = context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true,
            location = granted(Manifest.permission.ACCESS_FINE_LOCATION),
            locationAlways = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            activity = granted(Manifest.permission.ACTIVITY_RECOGNITION),
            calendar = granted(Manifest.permission.READ_CALENDAR),
            microphone = microphonePermission?.let(::granted) == true,
            battery = Battery.unrestricted(context),
            roadOn = Prefs.roadOn(context),
            reminderChannel = on(REMINDER_CHANNEL),
            placeChannel = on(PLACE_CHANNEL),
            refused = AskedRights.refused(context),
        )
    }
}
