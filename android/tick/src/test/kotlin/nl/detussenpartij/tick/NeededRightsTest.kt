package nl.detussenpartij.tick

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What still has to be allowed (NeededRights.kt), without a phone: which permissions count and in what order, what each
 * row says and what its button does, on every Android version and in the Google Play build. And when Android may still
 * ask.
 */
class NeededRightsTest {
    private val all = setOf("reminders", "push", "places", "road", "phonecal", "voice", "updates", "battery", "widget")

    /** Everything is allowed. */
    private val fine = PhoneFacts(notifications = true, exactAlarms = true, location = true, locationAlways = true, activity = true, calendar = true, microphone = true, battery = true, roadOn = true)

    /** A new installation on Android 14 or newer, and on 13: nothing was asked yet. */
    private val new14 = PhoneFacts(notificationPermission = false, roadOn = true)
    private val new13 = new14.copy(exactAlarms = true)

    /** Android 12 has no question for notifications: they are on, until somebody switches them off. */
    private val new12 = new13.copy(notifications = true, notificationPermission = true)

    private fun rights(facts: PhoneFacts, enabled: Set<String> = all, playStore: Boolean = false, inUse: Boolean = true, left: Boolean = false) =
        NeededRights.list(enabled, playStore, facts, placesInUse = inUse, batteryLeft = left)

    private fun checks(facts: PhoneFacts, enabled: Set<String> = all, playStore: Boolean = false, inUse: Boolean = true, left: Boolean = false) =
        rights(facts, enabled, playStore, inUse, left).map { it.check }

    @Test fun `from nothing to four things, the worst first, and location counts once`() {
        assertEquals(emptyList<PhoneCheck>(), checks(fine))
        assertEquals(listOf(PhoneCheck.EXACT_ALARMS), checks(fine.copy(exactAlarms = false)))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION), checks(fine.copy(notifications = false, location = false)))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.BATTERY), checks(new14.copy(location = true, locationAlways = true)))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.BATTERY, PhoneCheck.LOCATION), checks(new14))
        assertEquals("all the time only once location itself may", listOf(PhoneCheck.LOCATION_ALWAYS), checks(fine.copy(locationAlways = false)))
    }

    @Test fun `what each Android version starts with`() {
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.BATTERY, PhoneCheck.LOCATION), checks(new14))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.BATTERY, PhoneCheck.LOCATION), checks(new13))
        assertEquals(listOf(PhoneCheck.BATTERY, PhoneCheck.LOCATION), checks(new12))
        for (facts in listOf(new14, new13, new12)) assertEquals("the same for Google Play", checks(facts), checks(facts, playStore = true))
    }

    @Test fun `calendar, microphone and physical activity never`() {
        assertEquals(emptyList<PhoneCheck>(), checks(fine.copy(activity = false, calendar = false, microphone = false)))
    }

    @Test fun `location only while a place is in use`() {
        val none = fine.copy(location = false, locationAlways = false)
        assertEquals(emptyList<PhoneCheck>(), checks(none, inUse = false))
        assertEquals(listOf(PhoneCheck.LOCATION), checks(none))
        assertEquals("the feature is off", emptyList<PhoneCheck>(), checks(none, enabled = all - "places"))
    }

    @Test fun `notifications for reminders, or for places that are in use, and not when the person switched them off`() {
        val none = fine.copy(notifications = false, exactAlarms = false)
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS), checks(none, inUse = false))
        assertEquals("reminders off in Tick, no place", emptyList<PhoneCheck>(), checks(none, enabled = all - "reminders", inUse = false))
        assertEquals("reminders off in Tick, but places tell", listOf(PhoneCheck.NOTIFICATIONS), checks(none, enabled = all - "reminders"))
        assertEquals("nothing that tells", emptyList<PhoneCheck>(), checks(none, enabled = setOf("push", "updates")))
    }

    @Test fun `the battery as it was, and gone after Leave it`() {
        val limited = fine.copy(battery = false)
        assertEquals(listOf(PhoneCheck.BATTERY), checks(limited))
        assertEquals(emptyList<PhoneCheck>(), checks(limited, left = true))
        assertEquals("neither places nor the widget", emptyList<PhoneCheck>(), checks(limited, enabled = all - "places" - "widget"))
        assertEquals("only that one", listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION), checks(new14, left = true))
        fun text(enabled: Set<String>, inUse: Boolean) = rights(limited, enabled = enabled, inUse = inUse).single().text
        assertEquals(R.string.nat_need_battery_places, text(all, inUse = true))
        assertEquals(R.string.nat_need_battery_changes, text(all, inUse = false))
        assertEquals(R.string.nat_need_battery_changes, text(all - "widget", inUse = false))
        assertTrue(rights(limited).single().canLeave)
        assertFalse(rights(new14).first().canLeave)
    }

    @Test fun `each says what goes wrong and what to do`() {
        val said = (rights(new14) + rights(fine.copy(locationAlways = false))).associate { it.check to (it.title to it.text) }
        assertEquals(
            mapOf(
                PhoneCheck.NOTIFICATIONS to (R.string.nat_need_notifications to R.string.nat_need_notifications_do),
                PhoneCheck.EXACT_ALARMS to (R.string.nat_need_exact to R.string.nat_need_exact_do),
                PhoneCheck.BATTERY to (R.string.nat_need_battery to R.string.nat_need_battery_places),
                PhoneCheck.LOCATION to (R.string.nat_need_location to R.string.nat_need_location_do),
                PhoneCheck.LOCATION_ALWAYS to (R.string.nat_need_always to R.string.nat_need_always_do),
            ),
            said,
        )
    }

    // ---------- the button ----------

    @Test fun `the button asks while Android may, and otherwise opens the right page of the phone`() {
        fun right(facts: PhoneFacts, playStore: Boolean = false) = rights(facts, playStore = playStore).first()
        val post = PhoneAction.Ask(listOf(Manifest.permission.POST_NOTIFICATIONS))
        assertEquals(post to true, right(new14).let { it.action to it.asks })
        assertEquals("refused for good", PhoneAction.NotificationSettings to false, right(new14.copy(refused = setOf(PhoneCheck.NOTIFICATIONS))).let { it.action to it.asks })
        assertEquals("Android 12, or switched off in the phone", PhoneAction.NotificationSettings to false, right(fine.copy(notifications = false)).let { it.action to it.asks })
        assertEquals("never a question", PhoneAction.ExactAlarmSettings to false, right(fine.copy(exactAlarms = false)).let { it.action to it.asks })
        assertEquals(PhoneAction.Battery to true, right(fine.copy(battery = false)).let { it.action to it.asks })
        assertEquals("Google Play may not ask", PhoneAction.Battery to false, right(fine.copy(battery = false), playStore = true).let { it.action to it.asks })
        assertEquals(PhoneAction.Explain(background = false) to true, right(fine.copy(location = false)).let { it.action to it.asks })
        assertEquals(PhoneAction.AppSettings(PhoneCheck.LOCATION) to false, right(fine.copy(location = false, refused = setOf(PhoneCheck.LOCATION))).let { it.action to it.asks })
        assertEquals(PhoneAction.Explain(background = true) to true, right(fine.copy(locationAlways = false)).let { it.action to it.asks })
        assertEquals(PhoneAction.AppSettings(PhoneCheck.LOCATION_ALWAYS) to false, right(fine.copy(locationAlways = false, refused = setOf(PhoneCheck.LOCATION_ALWAYS))).let { it.action to it.asks })
    }

    @Test fun `a category that is switched off counts as refused, and that category is opened`() {
        val reminders = rights(fine.copy(reminderChannel = false)).single()
        assertEquals(PhoneCheck.NOTIFICATIONS, reminders.check)
        assertEquals(PhoneAction.ChannelSettings(PhoneChecks.REMINDER_CHANNEL) to false, reminders.action to reminders.asks)
        val places = rights(fine.copy(placeChannel = false)).single()
        assertEquals(PhoneAction.ChannelSettings(PhoneChecks.PLACE_CHANNEL) to false, places.action to places.asks)
        assertEquals("the reminders do come", R.string.nat_need_location to R.string.nat_need_notifications_do, places.title to places.text)
        assertEquals("that one is not used", emptyList<PhoneCheck>(), checks(fine.copy(placeChannel = false), inUse = false))
        assertEquals("nor that one", emptyList<PhoneCheck>(), checks(fine.copy(reminderChannel = false), enabled = all - "reminders"))
        assertEquals("the app as a whole goes first", PhoneAction.NotificationSettings, rights(fine.copy(notifications = false, reminderChannel = false)).single().action)
    }

    // ---------- the reminders, for the line on Today ----------

    @Test fun `what keeps a reminder from ringing in time`() {
        fun trouble(facts: PhoneFacts, enabled: Set<String> = all) = NeededRights.reminders(enabled, facts)
        assertEquals(emptyList<PhoneCheck>(), trouble(fine.copy(battery = false, location = false)))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS), trouble(new14))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS), trouble(fine.copy(reminderChannel = false)))
        assertEquals(listOf(PhoneCheck.EXACT_ALARMS), trouble(fine.copy(exactAlarms = false, placeChannel = false)))
        assertEquals("switched off by the person", emptyList<PhoneCheck>(), trouble(new14, all - "reminders"))
    }

    // ---------- was it asked ----------

    @Test fun `never asked and refused for good are told apart, though Android says the same of both`() {
        fun final(mark: Int, granted: Boolean = false, rationale: Boolean = false) = AskedRights.final(mark, granted, rationale)
        assertFalse("nobody asked", final(AskedRights.NEVER))
        // Refused once: Android would like it explained, and asks again.
        val once = AskedRights.after(AskedRights.NEVER, granted = false, rationale = true, answered = true)
        assertFalse(final(once, rationale = true))
        // Refused twice: no more explaining, no more question.
        val twice = AskedRights.after(once, granted = false, rationale = false, answered = true)
        assertTrue(final(twice))
        assertFalse("and allowed in the phone's settings", final(AskedRights.after(twice, granted = true, rationale = false, answered = false), granted = true))
        assertEquals("then it all starts again", AskedRights.NEVER, AskedRights.after(twice, granted = true, rationale = false, answered = false))
    }

    @Test fun `a question that was only put aside is asked once more`() {
        val aside = AskedRights.after(AskedRights.NEVER, granted = false, rationale = false, answered = true)
        assertFalse(AskedRights.final(aside, granted = false, rationale = false))
        // Refused for good before the app kept this: the second try that shows nothing says so.
        assertTrue(AskedRights.final(AskedRights.after(aside, granted = false, rationale = false, answered = true), granted = false, rationale = false))
        assertEquals("only looked at", aside, AskedRights.after(aside, granted = false, rationale = false, answered = false))
    }
}
