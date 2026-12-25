package nl.detussenpartij.tick.core.web

import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The map of the place chooser as a web page: what the app asks the page (`mapRequest` in public/native.js reads it)
 * and the one thing it takes back, the place under the pin (`placeUrl` there writes it). The result is read strictly:
 * every refusal below is "closed without choosing".
 */
class PlaceResultTest {
    private val base = "https://tick.example.com"
    private fun done(query: String) = "$base/app-done?$query"
    private fun read(query: String) = WebAddress.placeResult(base, done(query))

    // ---------- the request ----------

    @Test fun `the map page is asked with numbers only, never a name`() {
        assertEquals("/?map=1", WebAddress.mapPath(PlaceMapRequest(null, exit = false, others = emptyList())))
        val spot = Spot("Dentist, Main Street 12", 52.370216, 4.895168, 500)
        assertEquals("/?map=1&at=52.370216,4.895168,500", WebAddress.mapPath(PlaceMapRequest(spot, false, emptyList())))
        val all = WebAddress.mapPath(PlaceMapRequest(Spot("Home", -33.9, -70.6, 200), exit = true, others = listOf(Spot("Shop & co", 52.1, 5.3, 300), Spot("x", 51.9, 4.5, 2000))))
        assertEquals("/?map=1&at=-33.900000,-70.600000,200&exit=1&others=52.100000,5.300000,300;51.900000,4.500000,2000", all)
        assertFalse(all.contains("Home") || all.contains("Shop"))
    }

    @Test fun `the path is always one the app may ask a link for, also with every place a task can have`() {
        val many = (0 until 30).map { Spot("p$it", -89.123456 + it, -179.123456 + it, 2000) }
        val path = WebAddress.mapPath(PlaceMapRequest(Spot("a", -89.999999, -179.999999, 2000), true, many))
        assertTrue(path, WebAddress.isOwnPath(path))
        assertTrue(WebAddress.isOwnPath(WebAddress.landing(path, dark = false)))
        assertEquals("a task has at most ten places: nine others", 9, path.substringAfter("others=").split(';').size)
        assertEquals(WebTarget.OWN, WebAddress.target(base, base + path))
    }

    @Test fun `tiny numbers are written as plain digits and a place off the map is left out`() {
        val path = WebAddress.mapPath(PlaceMapRequest(Spot("a", 0.00001, -0.000004, 50), false, listOf(Spot("b", Double.NaN, 5.0, 300), Spot("c", 91.0, 5.0, 300), Spot("d", 1.0, 181.0, 300), Spot("e", 1.0, 2.0, 99999))))
        assertEquals("/?map=1&at=0.000010,-0.000004,200&others=1.000000,2.000000,2000", path)
        assertEquals("/?map=1", WebAddress.mapPath(PlaceMapRequest(Spot("a", Double.POSITIVE_INFINITY, 0.0, 300), false, emptyList())))
    }

    // ---------- the result ----------

    @Test fun `a chosen place is the four values and nothing else`() {
        assertEquals(PickedPlace(52.370216, 4.895168, 500, "Dorpsstraat 38"), read("why=place&lat=52.370216&lng=4.895168&radius=500&name=Dorpsstraat%2038"))
        assertEquals(PickedPlace(-33.9, -70.6, 200, ""), read("why=place&lat=-33.9&lng=-70.6&radius=200&name="))
        assertEquals("the order does not matter", PickedPlace(1.0, 2.0, 300, "x"), read("name=x&radius=300&lng=2&lat=1&why=place"))
        assertEquals(PickedPlace(90.0, -180.0, 2000, "Café & Zn #1"), read("why=place&lat=90&lng=-180&radius=2000&name=Caf%C3%A9%20%26%20Zn%20%231"))
    }

    @Test fun `the radius comes within what the chooser has`() {
        assertEquals(200, read("why=place&lat=1&lng=2&radius=0&name=")!!.radius)
        assertEquals(200, read("why=place&lat=1&lng=2&radius=199&name=")!!.radius)
        assertEquals(2000, read("why=place&lat=1&lng=2&radius=99999&name=")!!.radius)
        assertEquals(750, read("why=place&lat=1&lng=2&radius=750&name=")!!.radius)
    }

    @Test fun `numbers that are not plain, finite and on the map are no place`() {
        for (lat in listOf("", "x", "NaN", "Infinity", "-Infinity", "1e2", "1E2", "0x10", "+1", " 1", "1 ", "1,5", "91", "-90.000001", "90.1", "1.", ".5", "1.12345678", "0001", "١", "1%2E5", "--1", "1f", "1d")) {
            assertNull("lat=$lat", read("why=place&lat=$lat&lng=2&radius=300&name="))
        }
        for (lng in listOf("", "180.1", "-181", "1e3", "NaN", "999", "2;3")) assertNull("lng=$lng", read("why=place&lat=1&lng=$lng&radius=300&name="))
        for (radius in listOf("", "-300", "300.5", "3e2", "abc", "123456", "0x12", " 300", "300m", "%33%30%30")) assertNull("radius=$radius", read("why=place&lat=1&lng=2&radius=$radius&name="))
    }

    @Test fun `anything missing, double or extra is no place`() {
        val ok = "why=place&lat=1&lng=2&radius=300&name=x"
        assertNotNull(read(ok))
        for (query in listOf(
            "", "why=place", "lat=1&lng=2&radius=300&name=x", "why=place&lat=1&lng=2&radius=300", "why=place&lat=1&lng=2&name=x",
            "why=closed&lat=1&lng=2&radius=300&name=x", "why=deleted&lat=1&lng=2&radius=300&name=x", "why=Place&lat=1&lng=2&radius=300&name=x",
            "$ok&lat=5", "$ok&why=place", "$ok&name=y", "$ok&extra=1", "$ok&", "&$ok", "$ok&key=tick_secret", "$ok&next=https://evil.example",
            "why=place&lat=1&lng=2&radius=300&name", "why&lat=1&lng=2&radius=300&name=x", "WHY=place&lat=1&lng=2&radius=300&name=x",
        )) assertNull(query, read(query))
        assertNull("a fragment is not read", WebAddress.placeResult(base, done(ok) + "#x"))
        assertNull(WebAddress.placeResult(base, "$base/app-done#$ok"))
    }

    @Test fun `only the finished address of this Tick counts`() {
        val ok = "why=place&lat=1&lng=2&radius=300&name=x"
        for (url in listOf(
            "https://evil.example/app-done?$ok", "http://tick.example.com/app-done?$ok", "https://tick.example.com.evil.example/app-done?$ok",
            "$base/?$ok", "$base/app-done/x?$ok", "$base/app-done2?$ok", "$base/login?$ok", "https://user@tick.example.com/app-done?$ok",
            "javascript:location='$base/app-done?$ok'", "intent://tick.example.com/app-done?$ok#Intent;end", "/app-done?$ok", "",
        )) assertNull(url, WebAddress.placeResult(base, url))
        assertNull("too long to be a place", read("why=place&lat=1&lng=2&radius=300&name=" + "a".repeat(3000)))
    }

    @Test fun `the name is plain text, cut to what the server keeps`() {
        fun name(encoded: String) = read("why=place&lat=1&lng=2&radius=300&name=$encoded")?.name
        assertEquals("<script>alert(1)</script>", name("%3Cscript%3Ealert(1)%3C%2Fscript%3E"))
        assertEquals("a+b", name("a+b"))
        assertEquals("trimmed", name("%20%20trimmed%20"))
        assertEquals(100, name("x".repeat(300))!!.length)
        assertEquals("the cut never leaves half a character", "y".repeat(99), name("y".repeat(99) + "%F0%9F%93%8D"))
        assertEquals("📍 Markt", name("%F0%9F%93%8D%20Markt"))
        // Not well-formed, or with something in it that is not text: no place at all.
        for (bad in listOf("%", "%2", "%zz", "%C3", "%C3%28", "%FF", "%ED%A0%80", "a%00b", "a%0Ab", "a%0D%0Ab", "a%09b", "a%1Bb", "a%7Fb", "a%E2%80%AEb", "a%E2%80%A8b", "a b", "a\tb", "é")) {
            assertNull(bad, name(bad))
        }
    }

    // ---------- pages without a login ----------

    @Test fun `without a session only the pages a person without an account needs load`() {
        fun to(path: String) = WebAddress.publicTarget(base, base + path)
        for (path in listOf("/signup", "/signup?app=native&theme=dark", "/forgot", "/privacy", "/terms", "/voorwaarden", "/delete-account")) assertEquals(path, PublicTarget.OWN, to(path))
        assertEquals(PublicTarget.LOGIN, to("/login"))
        assertEquals(PublicTarget.LOGIN, to("/login?next=%2Fjoin%2Fabc"))
        assertEquals(PublicTarget.LOGIN, to("/app-done?why=closed"))
        assertEquals("the start page is never loaded: it means someone was logged in", PublicTarget.ARRIVED, to("/"))
        assertEquals(PublicTarget.ARRIVED, to("/?app=android&pair=1"))
        assertEquals(PublicTarget.ARRIVED, WebAddress.publicTarget(base, base))
        // Every other page of the Tick is refused, also once the page has a session: this is not a browser for the Tick.
        for (path in listOf("/admin", "/admin/reports", "/api/export", "/api/tasks", "/api/keys", "/config.js", "/demo", "/reset/abc", "/join/abc", "/signup/x", "/Signup",
            "/signup/../admin", "/app-login/" + "A".repeat(43), "/index.html", "/cal", "//evil.example/signup")) {
            assertEquals(path, PublicTarget.REFUSED, to(path))
        }
    }

    @Test fun `without a session another site goes to the browser and everything else is refused`() {
        assertEquals(PublicTarget.EXTERNAL, WebAddress.publicTarget(base, "https://evil.example/signup"))
        assertEquals(PublicTarget.EXTERNAL, WebAddress.publicTarget(base, "http://tick.example.com/signup"))
        assertEquals(PublicTarget.EXTERNAL, WebAddress.publicTarget(base, "https://tick.example.com.evil.example/"))
        for (url in listOf("intent://x#Intent;end", "javascript:alert(1)", "file:///data/x", "content://x", "data:text/html,x", "blob:$base/1", "tel:112", "mailto:sam@example.test",
            "https://user:pw@tick.example.com/signup", "https://tick.example.com\\@evil.example/signup", "about:blank", "")) {
            assertEquals(url, PublicTarget.REFUSED, WebAddress.publicTarget(base, url))
        }
    }

    @Test fun `the public page opens on the typed Tick only, in the app's theme`() {
        assertEquals("$base/signup?app=native&theme=dark", WebAddress.publicLanding(base, "/signup", dark = true))
        assertEquals("$base/forgot?app=native&theme=light", WebAddress.publicLanding(base, "/forgot", dark = false))
        assertEquals("http://localhost:8799/signup?app=native&theme=light", WebAddress.publicLanding("http://localhost:8799", "/signup", false))
        for (path in listOf("/", "/login", "/demo", "/admin", "/privacy", "//evil.example", "https://evil.example/signup", "/signup?next=//evil.example", "")) {
            assertNull(path, WebAddress.publicLanding(base, path, false))
        }
        for (bad in listOf("", "tick.example.com", "https://tick.example.com/", "https://TICK.example.com", "https://user@tick.example.com", "javascript:alert(1)", "https://tick.example.com/x")) {
            assertNull(bad, WebAddress.publicLanding(bad, "/signup", false))
        }
    }
}
