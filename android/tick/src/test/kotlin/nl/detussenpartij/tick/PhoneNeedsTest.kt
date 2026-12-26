package nl.detussenpartij.tick

import org.junit.Assert.assertEquals
import org.junit.Test

/** The line under a switch in Settings → Features that says what the phone does not allow yet. */
class PhoneNeedsTest {
    private val places = listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS)

    @Test fun `only what the phone does not allow is named`() {
        assertEquals(emptyList<PhoneCheck>(), PhoneNeeds.missing(places, PhoneFacts(notifications = true, location = true, locationAlways = true)))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS), PhoneNeeds.missing(places, PhoneFacts(location = true, locationAlways = true)))
        assertEquals(listOf(PhoneCheck.LOCATION_ALWAYS), PhoneNeeds.missing(places, PhoneFacts(notifications = true, location = true)))
        assertEquals(listOf(PhoneCheck.MICROPHONE), PhoneNeeds.missing(listOf(PhoneCheck.MICROPHONE), PhoneFacts()))
    }

    @Test fun `without location, all the time is not asked for yet`() {
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION), PhoneNeeds.missing(places, PhoneFacts()))
    }

    @Test fun `every permission has the name the list of permissions gives it`() {
        assertEquals(PhoneCheck.entries.size, PhoneCheck.entries.map(PhoneNeeds::label).distinct().size)
        assertEquals(R.string.nat_phone_perm_location, PhoneNeeds.label(PhoneCheck.LOCATION))
        assertEquals(R.string.nat_phone_perm_notifications, PhoneNeeds.label(PhoneCheck.NOTIFICATIONS))
    }
}
