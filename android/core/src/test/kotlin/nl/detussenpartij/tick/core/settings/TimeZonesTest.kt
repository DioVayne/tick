package nl.detussenpartij.tick.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [TimeZones]: the list to choose a time zone from, and searching in it. */
class TimeZonesTest {
    private val phone = setOf("Europe/Amsterdam", "America/New_York", "America/Argentina/Buenos_Aires", "Etc/GMT-1", "SystemV/EST5", "EST5EDT", "UTC", "GMT", "Asia/Tokyo")

    @Test fun `the zones of places, by name, without the technical names of the same clocks`() {
        assertEquals(listOf("America/Argentina/Buenos_Aires", "America/New_York", "Asia/Tokyo", "Europe/Amsterdam", "UTC"), TimeZones.all(null, phone))
    }

    @Test fun `the zone that is set is always one of the choices`() {
        assertTrue("Etc/GMT-1" in TimeZones.all("Etc/GMT-1", phone))
        assertTrue("Mars/Olympus" in TimeZones.all("Mars/Olympus", phone))
        assertEquals(1, TimeZones.all("Asia/Tokyo", phone).count { it == "Asia/Tokyo" })
        assertEquals(TimeZones.all(null, phone), TimeZones.all("  ", phone))
    }

    @Test fun `the phone's own list has the usual places and the phone's own zone`() {
        val all = TimeZones.all(null)
        assertTrue("Europe/Amsterdam" in all)
        assertTrue("America/New_York" in all)
        assertFalse(all.any { it.startsWith("Etc/") })
        assertEquals(all.sorted(), all)
        assertTrue(TimeZones.ofPhone().isNotEmpty())
    }

    @Test fun `searching finds every word, capitals aside, and a space finds an underscore`() {
        val zones = TimeZones.all(null, phone)
        assertEquals(zones, TimeZones.search(zones, "  "))
        assertEquals(listOf("Europe/Amsterdam"), TimeZones.search(zones, "amster"))
        assertEquals(listOf("America/New_York"), TimeZones.search(zones, "New York"))
        assertEquals(listOf("America/New_York"), TimeZones.search(zones, "york america"))
        assertEquals(listOf("America/Argentina/Buenos_Aires", "America/New_York"), TimeZones.search(zones, "AMERICA"))
        assertEquals(listOf("America/Argentina/Buenos_Aires"), TimeZones.search(zones, "america/argentina"))
        assertEquals(emptyList<String>(), TimeZones.search(zones, "atlantis"))
    }
}
