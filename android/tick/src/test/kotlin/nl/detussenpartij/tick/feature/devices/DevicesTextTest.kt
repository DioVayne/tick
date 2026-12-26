package nl.detussenpartij.tick.feature.devices

import nl.detussenpartij.tick.core.settings.BrowserDevice
import nl.detussenpartij.tick.core.settings.DevicesAnswer
import nl.detussenpartij.tick.core.settings.PhoneDevice
import nl.detussenpartij.tick.core.settings.PhoneStatus
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/** The words of the screen "Devices" ([DevicesText]), as `phoneRow` and `browserRow` in public/settingsview.js write them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DevicesTextTest {
    private val now = Instant.parse("2030-01-09T10:15:00Z")
    private val times = TaskTimes(ZoneId.of("Europe/Amsterdam"), "en")
    private fun context(lang: String = "en") = RuntimeEnvironment.getApplication().also { RuntimeEnvironment.setQualifiers("+$lang") }

    private val mine = PhoneDevice("k1", "Pixel 9 (Tick Next)", Instant.parse("2030-01-09T10:10:00Z"), PhoneStatus("Pixel 9", true, "always", "2.0.0"), current = true)
    private val other = PhoneDevice("k2", "Alex's phone", Instant.parse("2029-11-01T08:00:00Z"), PhoneStatus("", false, "foreground", null), current = false)
    private val setup = PhoneDevice("k3", null, null, null, current = false)

    @Test fun `a phone that is in order - its names, when it was seen and what it told`() {
        val line = DevicesText.phone(context(), mine, now, times)
        assertEquals("Pixel 9 (Tick Next) (Pixel 9)", line.name)
        assertEquals(true, line.current)
        assertEquals("last seen Wed, 9 Jan, 11:10 · notifications on · location: always · app 2.0.0", line.details)
        assertEquals(emptyList<String>(), line.problems)
    }

    @Test fun `a phone that must still allow something says what, and one seen long ago shows the date`() {
        val line = DevicesText.phone(context(), other, now, times)
        assertEquals("Alex's phone", line.name)
        assertEquals("last seen 1 Nov 2029 · notifications off · location: only while in use", line.details)
        assertEquals(2, line.problems.size)
        assertEquals("Location reminders need location access all the time. Open Settings → Apps → Tick → Location → Allow all the time.", line.problems[0])
        assertEquals("Notifications are off for Tick. Open Settings → Apps → Tick → Notifications and turn them on.", line.problems[1])
        val off = DevicesText.phone(context(), other.copy(status = PhoneStatus("", true, "off", "1.15.22")), now, times)
        assertEquals("last seen 1 Nov 2029 · notifications on · location: off · app 1.15.22", off.details)
        assertEquals(1, off.problems.size)
    }

    @Test fun `the phone from the setup and an app too old to tell`() {
        val line = DevicesText.phone(context(), setup, now, times)
        assertEquals("Phone (from the setup)", line.name)
        assertEquals("not seen yet · status needs the Tick Android app 1.2 or newer", line.details)
        assertEquals(emptyList<String>(), line.problems)
    }

    @Test fun `a browser - what it is and since when`() {
        val since = Instant.parse("2029-11-18T09:30:00Z")
        assertEquals(BrowserLine("e1", "Firefox on Linux", "Signed up on 18 Nov 2029"), DevicesText.browser(context(), BrowserDevice("e1", "Firefox", "Linux", since), times))
        assertEquals("Firefox", DevicesText.browser(context(), BrowserDevice("e1", "Firefox", "", since), times).name)
        assertEquals("iPad", DevicesText.browser(context(), BrowserDevice("e1", "", "iPad", since), times).name)
        val unknown = DevicesText.browser(context(), BrowserDevice("e1", "", "", null), times)
        assertEquals("Unknown browser", unknown.name)
        assertNull(unknown.since)
    }

    @Test fun `this phone comes first, the rest in the order of the server`() {
        val listed = DevicesText.listed(context(), DevicesAnswer.Ok(emptyList(), listOf(other, setup, mine)), now, times)
        assertEquals(listOf("k1", "k2", "k3"), listed.phones.map { it.keyId })
        assertEquals(emptyList<BrowserLine>(), listed.browsers)
        assertNull(listed.removing)
    }

    @Test fun `in Dutch`() {
        val nl = TaskTimes(ZoneId.of("Europe/Amsterdam"), "nl")
        val line = DevicesText.phone(context("nl"), mine, now, nl)
        assertEquals("laatst gezien wo 9 jan, 11:10 · meldingen aan · locatie: altijd · app 2.0.0", line.details)
        assertEquals("Aangemeld op 18 nov 2029", DevicesText.browser(context("nl"), BrowserDevice("e1", "Firefox", "Linux", Instant.parse("2029-11-18T09:30:00Z")), nl).since)
        assertEquals("Firefox op Linux", DevicesText.browser(context("nl"), BrowserDevice("e1", "Firefox", "Linux", null), nl).name)
    }
}
