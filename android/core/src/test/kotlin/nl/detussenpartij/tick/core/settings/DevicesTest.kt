package nl.detussenpartij.tick.core.settings

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * [Devices]: the answer to `GET /api/devices` as the screen "Devices" shows it (`paintDevices`, `phoneRow`,
 * `browserRow` and `deviceName` in public/settingsview.js; the route: test/apparaten.test.ts and
 * test/app-instellingen.test.ts).
 */
class DevicesTest {
    private val chromeOnAndroid = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
    private val firefoxOnLinux = "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0"

    private val answer = """
        {"browsers":[
          {"endpoint":"https://push.example/a","user_agent":"$firefoxOnLinux","created_at":"2029-12-01T08:00:00.000Z"},
          {"endpoint":"https://push.example/b","user_agent":null,"created_at":null},
          {"user_agent":"no endpoint"}
        ],"phones":[
          {"key_id":"k1","name":"Pixel 9 (Tick Next)","created_at":"2029-11-01T08:00:00.000Z","last_used_at":"2030-01-07T08:00:00.000Z","current":true,
           "status":{"name":"Pixel 9","notifications":true,"location":"always","app_version":"2.0.0","seen_at":"2030-01-07T08:30:00.000Z"}},
          {"key_id":"k2","name":"Old phone","created_at":"2029-10-01T08:00:00.000Z","last_used_at":"2029-12-24T08:00:00.000Z",
           "status":{"name":"","notifications":false,"location":"foreground","app_version":null,"seen_at":"2029-12-24T09:00:00.000Z"}},
          {"key_id":"k3","name":null,"created_at":"2029-10-01T08:00:00.000Z","last_used_at":null,"status":null},
          {"name":"no key id"}
        ]}
    """.trimIndent()

    private fun parsed() = Devices.parse(TickJson.parseToJsonElement(answer) as JsonObject)

    @Test fun `the browsers - what they are, since when, and the row without an address is left out`() {
        val browsers = parsed().browsers
        assertEquals(listOf("https://push.example/a", "https://push.example/b"), browsers.map { it.endpoint })
        assertEquals(BrowserDevice("https://push.example/a", "Firefox", "Linux", Instant.parse("2029-12-01T08:00:00Z")), browsers[0])
        assertEquals(BrowserDevice("https://push.example/b", "", "", null), browsers[1])
    }

    @Test fun `the phones - this one marked, what each told, and when it was last seen`() {
        val phones = parsed().phones
        assertEquals(listOf("k1", "k2", "k3"), phones.map { it.keyId })
        val mine = phones[0]
        assertTrue(mine.current)
        assertEquals("Pixel 9 (Tick Next)", mine.name)
        assertEquals("the moment it told its status", Instant.parse("2030-01-07T08:30:00Z"), mine.seen)
        assertEquals(PhoneStatus("Pixel 9", notifications = true, location = "always", appVersion = "2.0.0"), mine.status)
        assertFalse(mine.locationShort)

        val old = phones[1]
        assertFalse(old.current)
        assertEquals(PhoneStatus("", notifications = false, location = "foreground", appVersion = null), old.status)
        assertTrue("only 'always' lets Tick warn at a place", old.locationShort)

        val setup = phones[2]
        assertNull("the key from the setup has no name", setup.name)
        assertNull(setup.seen)
        assertNull("an app too old to tell", setup.status)
        assertFalse(setup.locationShort)
    }

    @Test fun `a phone without a status was last seen when its key was used`() {
        val one = Devices.parse(TickJson.parseToJsonElement("""{"phones":[{"key_id":"k","name":"x","last_used_at":"2030-01-01T10:00:00.000Z","status":null}]}""") as JsonObject)
        assertEquals(Instant.parse("2030-01-01T10:00:00Z"), one.phones.single().seen)
        assertEquals(emptyList<BrowserDevice>(), one.browsers)
    }

    @Test fun `the kind of browser and of device, as the web app reads them`() {
        assertEquals("Chrome" to "Android", Devices.browserOf(chromeOnAndroid) to Devices.osOf(chromeOnAndroid))
        assertEquals("Firefox" to "Linux", Devices.browserOf(firefoxOnLinux) to Devices.osOf(firefoxOnLinux))
        val edge = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36 Edg/140.0.0.0"
        assertEquals("Edge" to "Windows", Devices.browserOf(edge) to Devices.osOf(edge))
        val safari = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
        assertEquals("Safari" to "iPhone", Devices.browserOf(safari) to Devices.osOf(safari))
        val samsung = "Mozilla/5.0 (Linux; Android 14; SM-S921B) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/27.0 Chrome/125.0.0.0 Mobile Safari/537.36"
        assertEquals("Samsung Internet" to "Android", Devices.browserOf(samsung) to Devices.osOf(samsung))
        val mac = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
        assertEquals("Safari" to "macOS", Devices.browserOf(mac) to Devices.osOf(mac))
        assertEquals("" to "", Devices.browserOf("curl/8") to Devices.osOf("curl/8"))
        assertEquals("" to "", Devices.browserOf("") to Devices.osOf(""))
    }

    @Test fun `the list is asked from the server - and offline or refused says so`() = runBlocking {
        val rig = Rig()
        rig.server.intercept = { r -> if (r.line() == "GET /api/devices") json(answer) else null }
        val ok = rig.repo.devices.load()
        assertEquals(parsed(), ok)
        assertEquals(listOf("GET /api/devices"), rig.transport.lines())

        rig.server.intercept = { r -> if (r.line() == "GET /api/devices") refusal(403, "err.forbidden", "Not allowed with this sign-in") else null }
        assertEquals(DevicesAnswer.Failed(ServerError("err.forbidden", message = "Not allowed with this sign-in")), rig.repo.devices.load())
        rig.server.intercept = { r -> if (r.line() == "GET /api/devices") json("[]") else null }
        assertEquals("an answer that is no list of devices", DevicesAnswer.Failed(ServerError.NONE), rig.repo.devices.load())
        rig.server.offline = true
        assertEquals(DevicesAnswer.Offline, rig.repo.devices.load())
    }

    @Test fun `removing a browser names its address`() = runBlocking {
        val rig = Rig()
        rig.server.intercept = { r -> if (r.line() == "DELETE /api/push/subscribe") json("""{"ok":true}""") else null }
        assertEquals(Online.Ok(1), rig.repo.devices.removeBrowser("https://push.example/a"))
        assertEquals("""{"endpoint":"https://push.example/a"}""", rig.transport.requests.single().body)
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.devices.removeBrowser("https://push.example/a"))
    }
}
