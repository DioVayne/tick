package nl.detussenpartij.tick

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which permissions "What the phone must allow" lists, how each stands, and what its button does. */
class PhoneChecksTest {
    private val all = setOf("reminders", "push", "places", "road", "battery", "widget", "phonecal", "voice", "updates")
    private val granted = PhoneFacts(
        notifications = true, notificationPermission = true, exactAlarms = true, location = true, locationAlways = true,
        activity = true, calendar = true, microphone = true, battery = true, roadOn = true,
    )

    private fun checks(enabled: Set<String>, playStore: Boolean = false, facts: PhoneFacts = PhoneFacts()) =
        PhoneChecks.rows(enabled, playStore, facts).map { it.check }

    @Test fun `only what a feature that is on needs is listed`() {
        assertEquals(emptyList<PhoneCheck>(), checks(emptySet()))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS), checks(setOf("reminders")))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS), checks(setOf("push")))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS), checks(setOf("updates")))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS), checks(setOf("places")))
        assertEquals(listOf(PhoneCheck.CALENDAR), checks(setOf("phonecal")))
        assertEquals(listOf(PhoneCheck.MICROPHONE), checks(setOf("voice")))
        assertEquals(listOf(PhoneCheck.BATTERY), checks(setOf("battery", "widget")))
        assertEquals("the battery matters for nothing that is on", emptyList<PhoneCheck>(), checks(setOf("battery")))
        assertEquals(emptyList<PhoneCheck>(), checks(setOf("widget", "quickadd", "today", "tasks", "settings")))
    }

    @Test fun `the battery is listed for reminders too`() {
        assertTrue(PhoneCheck.BATTERY in checks(setOf("battery", "reminders")))
    }

    @Test fun `what is allowed opens the place where it can be changed, and never asks`() {
        assertEquals(PhoneAction.NotificationSettings, PhoneChecks.change(PhoneCheck.NOTIFICATIONS))
        assertEquals(PhoneAction.ExactAlarmSettings, PhoneChecks.change(PhoneCheck.EXACT_ALARMS))
        assertEquals(PhoneAction.BatteryPage, PhoneChecks.change(PhoneCheck.BATTERY))
        for (check in listOf(PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.ACTIVITY, PhoneCheck.CALENDAR, PhoneCheck.MICROPHONE)) assertEquals(PhoneAction.AppPage, PhoneChecks.change(check))
    }

    @Test fun `physical activity is only asked while on time on the road is switched on`() {
        val road = setOf("places", "road")
        assertTrue(PhoneCheck.ACTIVITY !in checks(road, facts = PhoneFacts(roadOn = false)))
        assertTrue(PhoneCheck.ACTIVITY in checks(road, facts = PhoneFacts(roadOn = true)))
        assertTrue("not without place alerts", PhoneCheck.ACTIVITY !in checks(setOf("road"), facts = PhoneFacts(roadOn = true)))
    }

    @Test fun `the Google Play app never lists physical activity or the microphone`() {
        assertEquals(
            listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.CALENDAR, PhoneCheck.BATTERY),
            checks(all, playStore = true, facts = granted),
        )
        assertEquals(PhoneCheck.entries, checks(all, playStore = false, facts = granted))
    }

    @Test fun `each line says how the phone stands`() {
        assertEquals(emptyList<PhoneCheckRow>(), PhoneChecks.rows(all, false, granted).filter { !it.ok })
        assertEquals(8, PhoneChecks.rows(all, false, PhoneFacts(roadOn = true)).count { !it.ok })
        val rows = PhoneChecks.rows(all, false, granted.copy(calendar = false, exactAlarms = false))
        assertEquals(listOf(PhoneCheck.EXACT_ALARMS, PhoneCheck.CALENDAR), rows.filter { !it.ok }.map { it.check })
        // "All the time" cannot be there without location itself (Android keeps it when "only while in use" is taken).
        val noLocation = PhoneChecks.rows(setOf("places"), false, granted.copy(location = false))
        assertEquals(listOf(PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS), noLocation.filter { !it.ok }.map { it.check })
    }

    @Test fun `a category that is switched off shows in the list, when a feature tells by it`() {
        fun notices(enabled: Set<String>, facts: PhoneFacts) = PhoneChecks.rows(enabled, false, facts).first { it.check == PhoneCheck.NOTIFICATIONS }.ok
        assertTrue(notices(all, granted))
        assertFalse(notices(all, granted.copy(reminderChannel = false)))
        assertFalse(notices(all, granted.copy(placeChannel = false)))
        assertTrue(notices(setOf("push"), granted.copy(reminderChannel = false, placeChannel = false)))
    }

    @Test fun `the button asks the phone, or opens the right screen of its settings`() {
        val none = PhoneFacts(notificationPermission = false)
        assertEquals(PhoneAction.Ask(listOf(Manifest.permission.POST_NOTIFICATIONS)), PhoneChecks.action(PhoneCheck.NOTIFICATIONS, none))
        assertEquals("allowed, but switched off in the phone: its settings", PhoneAction.NotificationSettings, PhoneChecks.action(PhoneCheck.NOTIFICATIONS, PhoneFacts(notificationPermission = true)))
        assertEquals(PhoneAction.ExactAlarmSettings, PhoneChecks.action(PhoneCheck.EXACT_ALARMS, none))
        assertEquals(PhoneAction.Ask(listOf(Manifest.permission.ACTIVITY_RECOGNITION)), PhoneChecks.action(PhoneCheck.ACTIVITY, none))
        assertEquals(PhoneAction.Ask(listOf(Manifest.permission.READ_CALENDAR)), PhoneChecks.action(PhoneCheck.CALENDAR, none))
        // The Google Play build does not know the microphone at all (and never lists its line).
        assertEquals(if (BuildConfig.PLAY_STORE) null else Manifest.permission.RECORD_AUDIO, PhoneChecks.microphonePermission)
        assertEquals(PhoneAction.Ask(listOfNotNull(PhoneChecks.microphonePermission)), PhoneChecks.action(PhoneCheck.MICROPHONE, none))
        assertEquals(PhoneAction.Battery, PhoneChecks.action(PhoneCheck.BATTERY, none))
        // What was refused for good is not asked: the app's page in the phone's settings.
        val refused = none.copy(refused = PhoneCheck.entries.toSet())
        for (check in listOf(PhoneCheck.ACTIVITY, PhoneCheck.CALENDAR, PhoneCheck.MICROPHONE, PhoneCheck.LOCATION)) assertEquals(PhoneAction.AppSettings(check), PhoneChecks.action(check, refused))
    }

    @Test fun `the places are set again only when the phone just gave what they wait for`() {
        val none = PhoneFacts()
        assertTrue(PhoneChecks.gainedLocation(none, none.copy(location = true)))
        assertTrue(PhoneChecks.gainedLocation(none.copy(location = true), none.copy(location = true, locationAlways = true)))
        assertTrue(PhoneChecks.gainedLocation(granted.copy(activity = false), granted))
        assertFalse("nothing changed", PhoneChecks.gainedLocation(granted, granted))
        assertFalse("taken away: the next sync notices", PhoneChecks.gainedLocation(granted, none))
        assertFalse("another permission", PhoneChecks.gainedLocation(none, none.copy(calendar = true, microphone = true, notifications = true)))
    }

    @Test fun `location is never asked without Tick's own explanation, and all the time only after location itself`() {
        assertEquals(PhoneAction.Explain(background = false), PhoneChecks.action(PhoneCheck.LOCATION, PhoneFacts()))
        assertEquals("first location itself", PhoneAction.Explain(background = false), PhoneChecks.action(PhoneCheck.LOCATION_ALWAYS, PhoneFacts(location = false)))
        assertEquals(PhoneAction.Explain(background = true), PhoneChecks.action(PhoneCheck.LOCATION_ALWAYS, PhoneFacts(location = true)))
    }
}
