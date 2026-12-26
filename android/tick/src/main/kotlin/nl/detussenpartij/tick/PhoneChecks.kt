package nl.detussenpartij.tick

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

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
)

/** One line of the list: [check] and whether the phone allows it. */
data class PhoneCheckRow(val check: PhoneCheck, val ok: Boolean)

/** What the button of a line does. */
sealed interface PhoneAction {
    /** The phone's own question for these permissions. */
    data class Ask(val permissions: List<String>) : PhoneAction

    /** First Tick's own explanation of why it wants your location ([background]: "all the time"), then the phone's question. */
    data class Explain(val background: Boolean) : PhoneAction

    /** The phone's settings screen for Tick's notifications. */
    data object NotificationSettings : PhoneAction

    /** The phone's settings screen "Alarms & reminders". */
    data object ExactAlarmSettings : PhoneAction

    /** The battery question (in the Google Play build: the app's settings, with a hint). */
    data object Battery : PhoneAction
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

    /**
     * @param enabled the ids of the features that are on now (`FeatureRegistry.enabledFlow`).
     * @param playStore the Google Play build: it has no "Physical activity" and no microphone, whatever [enabled] says.
     */
    fun rows(enabled: Set<String>, playStore: Boolean, facts: PhoneFacts): List<PhoneCheckRow> = buildList {
        fun line(check: PhoneCheck) = add(PhoneCheckRow(check, ok(check, facts)))
        val places = "places" in enabled
        if ("reminders" in enabled || "push" in enabled || places || "updates" in enabled) line(PhoneCheck.NOTIFICATIONS)
        if ("reminders" in enabled) line(PhoneCheck.EXACT_ALARMS)
        if (places) {
            line(PhoneCheck.LOCATION)
            line(PhoneCheck.LOCATION_ALWAYS)
        }
        if (!playStore && places && "road" in enabled && facts.roadOn) line(PhoneCheck.ACTIVITY)
        if ("phonecal" in enabled) line(PhoneCheck.CALENDAR)
        if (!playStore && "voice" in enabled) line(PhoneCheck.MICROPHONE)
        if ("battery" in enabled && (places || "widget" in enabled)) line(PhoneCheck.BATTERY)
    }

    /**
     * What the button of [check] does. Location is never asked without Tick's own explanation first (Google Play
     * wants that, and so does a person), and "all the time" only after location itself.
     */
    fun action(check: PhoneCheck, facts: PhoneFacts): PhoneAction = when (check) {
        PhoneCheck.NOTIFICATIONS -> if (facts.notificationPermission) PhoneAction.NotificationSettings else PhoneAction.Ask(listOf(Manifest.permission.POST_NOTIFICATIONS))
        PhoneCheck.EXACT_ALARMS -> PhoneAction.ExactAlarmSettings
        PhoneCheck.LOCATION -> PhoneAction.Explain(background = false)
        PhoneCheck.LOCATION_ALWAYS -> PhoneAction.Explain(background = facts.location)
        PhoneCheck.ACTIVITY -> PhoneAction.Ask(listOf(Manifest.permission.ACTIVITY_RECOGNITION))
        PhoneCheck.CALENDAR -> PhoneAction.Ask(listOf(Manifest.permission.READ_CALENDAR))
        PhoneCheck.MICROPHONE -> PhoneAction.Ask(listOfNotNull(microphonePermission))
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
     * What of [rows] the phone does not allow while it is needed now: Settings warns about these. The calendar only
     * counts when a calendar of this phone is ticked ([calendars]): until then nothing reads it. The microphone never
     * does: the phone asks for it at the first tap on the button that records. The battery does not when the person
     * chose to leave it ([batteryLeft], see [BatteryChoice]).
     */
    fun needed(rows: List<PhoneCheckRow>, calendars: Boolean, batteryLeft: Boolean): List<PhoneCheck> = rows.filter { !it.ok }.map { it.check }.filter {
        when (it) {
            PhoneCheck.MICROPHONE -> false
            PhoneCheck.CALENDAR -> calendars
            PhoneCheck.BATTERY -> !batteryLeft
            else -> true
        }
    }

    /** Reads how the phone stands. Cheap (no database, no network): fine on the main thread. */
    fun read(context: Context): PhoneFacts {
        fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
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
        )
    }
}
