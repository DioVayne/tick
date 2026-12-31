package nl.detussenpartij.tick.core.web

import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import nl.detussenpartij.tick.core.places.MapPin
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import java.io.File
import java.util.Date

/** The map without a login: the one address its page host opens, what the app says to it, and how its answer is read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenMapTest {
    private val base = "https://tick.example.com"
    private val page = "$base/app-map"
    private val log = ArrayList<String>()
    private val events = object : OpenMapEvents {
        override fun shown() { log += "shown" }
        override fun missing() { log += "missing" }
        override fun failed(offline: Boolean) { log += "failed:$offline" }
        override fun crashed() { log += "crashed" }
    }
    private val client = MapWebClient(base, events) { log += "browser:$it" }
    private val view = WebView(RuntimeEnvironment.getApplication())

    private fun request(url: String, mainFrame: Boolean = true, tap: Boolean = true, redirect: Boolean = false) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = redirect
        override fun hasGesture() = tap
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private fun stopped(url: String, mainFrame: Boolean = true, tap: Boolean = true, redirect: Boolean = false) =
        client.shouldOverrideUrlLoading(view, request(url, mainFrame, tap, redirect))

    /** Addresses that look like the page and are not. */
    private val near = listOf(
        "$base/app-map/", "$base/app-map/x", "$base/app-map?", "$base/app-map?q", "$base/app-map?at=52.1,5.1,300", "$base/app-map#", "$base/app-map#x",
        "$base/app%2Dmap", "$base/app-ma%70", "$base/%61pp-map", "$base//app-map", "$base/./app-map", "$base/x/../app-map", "$base/App-map", "$base/app-mapx", "$base/app-map;x", "$base/app-map%20", "$base/app-map ",
        "http://tick.example.com/app-map", "$base:8443/app-map", "$base:80/app-map", "https://tick.example.com./app-map", "https://tick.example.com.evil.example/app-map",
        "https://sam@tick.example.com/app-map", "https://tick.example.com@evil.example/app-map", "https:\\\\tick.example.com/app-map", "https://evil.example/app-map", "//tick.example.com/app-map",
        "/app-map", "app-map", "", "about:blank", "javascript:alert(1)", "data:text/html,x", "file:///app-map", "intent://tick.example.com/app-map#Intent;end",
        base, "$base/", "$base/?map=1", "$base/login", "$base/app-done?why=place&lat=1&lng=2&radius=200&name=", "$base/api/tasks",
    )

    // ---------- where it may go ----------

    @Test fun `one address is the page, to the letter`() {
        assertEquals(page, WebAddress.openMap(base))
        assertEquals("http://10.0.2.2:8787/app-map", WebAddress.openMap("http://10.0.2.2:8787"))
        assertNull(WebAddress.openMap(""))
        assertNull(WebAddress.openMap("https://sam@tick.example.com"))
        assertEquals(MapTarget.OWN, WebAddress.mapTarget(base, page))
        for (url in near) assertFalse(url, WebAddress.mapTarget(base, url) == MapTarget.OWN)
        for (url in near) assertFalse("without a Tick there is no page: $url", WebAddress.mapTarget("", url) == MapTarget.OWN)
    }

    @Test fun `only an https address of another site may go to the browser`() {
        for (url in listOf("https://www.openstreetmap.org/copyright", "https://tile.openstreetmap.org/1/1/1.png")) assertEquals(url, MapTarget.EXTERNAL, WebAddress.mapTarget(base, url))
        for (url in listOf("http://www.openstreetmap.org/copyright", "$base/privacy", "$base/", "https://a@b.example/", "geo:52.1,5.1", "market://details?id=x", "mailto:sam@example.test")) {
            assertEquals(url, MapTarget.REFUSED, WebAddress.mapTarget(base, url))
        }
    }

    @Test fun `once the page is there it goes nowhere, and only a tap on the line of the map opens the browser`() {
        assertFalse(stopped(page))
        client.onPageStarted(view, page, null)
        client.onPageCommitVisible(view, page)
        assertEquals(listOf("shown"), log)
        log.clear()
        for (url in near.filter { WebAddress.mapTarget(base, it) == MapTarget.REFUSED }) assertTrue(url, stopped(url))
        val osm = "https://www.openstreetmap.org/copyright"
        assertTrue("a script of the page", stopped(osm, tap = false))
        assertTrue("a redirect", stopped(osm, redirect = true))
        assertTrue("a frame", stopped(osm, mainFrame = false))
        assertTrue("not in a frame either", stopped(page, mainFrame = false))
        assertEquals(emptyList<String>(), log)
        assertTrue(stopped(osm))
        assertEquals(listOf("browser:$osm"), log)
        assertNull("the client itself starts nothing", shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test fun `an older Tick that sends the app to its login does not have the page`() {
        assertTrue(stopped("$base/login?next=%2Fapp-map", tap = false, redirect = true))
        assertEquals("not a browser, and no login", listOf("missing"), log)
        log.clear()
        // Some WebViews do not ask about a redirect: the load that starts is looked at too.
        for (url in near) client.onPageStarted(view, url, null)
        assertEquals(near.map { "missing" }, log)
        log.clear()
        for (url in near) client.onPageCommitVisible(view, url)
        assertEquals("nothing else counts as shown", emptyList<String>(), log)
    }

    @Test fun `what the Tick answers for the page itself decides, not for a part of it`() {
        fun answer(url: String, status: Int, main: Boolean) = client.onReceivedHttpError(view, request(url, main), WebResourceResponse("text/html", "utf-8", status, "x", emptyMap(), null))
        answer("https://tile.openstreetmap.org/1/1/1.png", 404, false)
        answer("$base/appmap.js", 500, false)
        assertEquals(emptyList<String>(), log)
        answer(page, 404, true)
        answer(page, 503, true)
        assertEquals(listOf("missing", "failed:false"), log)
    }

    @Test @Suppress("DEPRECATION") // no other constructor makes a certificate
    fun `a certificate that is not right is refused, and only that of the page itself ends it`() {
        client.onPageStarted(view, page, null)
        for ((url, ends) in listOf("https://tile.openstreetmap.org/1/1/1.png" to false, "$base/appmap.js" to true)) {
            log.clear()
            val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
            client.onReceivedSslError(view, handler, SslError(SslError.SSL_UNTRUSTED, SslCertificate("CN=wrong", "CN=nobody", Date(0), Date(1)), url))
            assertTrue(shadowOf(handler).wasCancelCalled() && !shadowOf(handler).wasProceedCalled())
            assertEquals(url, if (ends) listOf("failed:false") else emptyList(), log)
        }
    }

    // ---------- how it stands ----------

    @Test fun `the first thing that goes wrong is what counts, also when the browser's error page comes after it`() {
        OpenMapState().run {
            failed(offline = true)
            shown()
            missing()
            assertEquals(WebPhase.OFFLINE, phase)
            assertFalse(gone)
        }
        OpenMapState().run {
            missing()
            shown()
            failed(offline = true)
            assertEquals(WebPhase.FAILED, phase)
            assertTrue(gone)
        }
        OpenMapState().run {
            failed(offline = false)
            assertEquals(WebPhase.FAILED, phase)
            assertFalse("a server in trouble still has it", gone)
        }
        OpenMapState().run {
            shown()
            assertEquals(WebPhase.SHOWN, phase)
            crashed()
            assertEquals("a map whose process died is no map any more", WebPhase.FAILED, phase)
            assertFalse(gone)
        }
    }

    // ---------- what the app says ----------

    private val evil = "Home');alert(1)//"

    @Test fun `what the app says holds its own numbers and yes or no, never a name`() {
        val others = listOf(Spot(evil, 52.0, 5.0, 300), Spot("off the map", 100.0, 5.0, 300), Spot("Shop", 51.0, 4.0, 5))
        assertEquals(
            "window.tickMap.start({at:[52.373000,-4.892500,2000],exit:true,others:[[52.000000,5.000000,300],[51.000000,4.000000,200]],dark:true,retro:false})",
            OpenMapScript.start(PlaceMapRequest(Spot(evil, 52.373, -4.8925, 99_999), exit = true, others = others), dark = true, retro = false),
        )
        val none = "window.tickMap.start({at:null,exit:false,others:[],dark:false,retro:true})"
        assertEquals(none, OpenMapScript.start(PlaceMapRequest(null, exit = false, others = emptyList()), dark = false, retro = true))
        assertEquals("a place that is nowhere is no place", none, OpenMapScript.start(PlaceMapRequest(Spot("x", Double.NaN, 5.0, 300), exit = false, others = emptyList()), dark = false, retro = true))
        assertEquals("window.tickMap.others([[52.000000,5.000000,300],[51.000000,4.000000,200]])", OpenMapScript.others(others))
        assertEquals("window.tickMap.others([])", OpenMapScript.others(emptyList()))
        assertEquals("a task has ten places at most", 9, Regex("5\\.000000,300").findAll(OpenMapScript.others(List(30) { Spot("x", 52.0, 5.0, 300) })).count())
        assertEquals("window.tickMap.show(0.000010,-5.250000)", OpenMapScript.show(0.00001, -5.25))
        for ((lat, lng) in listOf(90.1 to 0.0, 0.0 to 180.1, Double.NaN to 0.0, 0.0 to Double.NEGATIVE_INFINITY)) assertNull(OpenMapScript.show(lat, lng))
        assertEquals(listOf(200, 640, 2000), listOf(5, 640, 99_999).map { OpenMapScript.radius(it).removePrefix("window.tickMap.radius(").removeSuffix(")").toInt() })
        assertEquals("window.tickMap.theme(true,false)", OpenMapScript.theme(dark = true, retro = false))
    }

    @Test fun `where the pin is, is three things of the right kind and nothing else`() {
        fun said(lat: String, lng: String = "5.3", moved: String = "true") = OpenMapScript.pin("""{"moved":$moved,"lat":$lat,"lng":$lng}""")
        assertEquals(MapPin(52.1, 5.3, true), said("52.1"))
        assertEquals("another order is the same answer", MapPin(-33.9, -70.6, false), OpenMapScript.pin("""{"lng":-70.6,"moved":false,"lat":-33.9}"""))
        assertEquals("as the page host writes whole and very small numbers", MapPin(52.0, 0.000001, false), said("52.0", "1e-06", "false"))
        assertEquals(MapPin(-90.0, 180.0, true), said("-90", "180"))
        for (wrong in listOf("\"52.1\"", "null", "true", "[52.1]", "{}", "91", "-90.1", "1e3", "NaN", "Infinity", "0x34", "1000", "52.1f", "")) assertNull(wrong, said(wrong))
        for (wrong in listOf("\"5.3\"", "null", "180.1", "-181", "NaN")) assertNull(wrong, said("52.1", lng = wrong))
        for (wrong in listOf("1", "0", "\"true\"", "null", "yes", "{}")) assertNull(wrong, said("52.1", moved = wrong))
        for (wrong in listOf(
            null, "", "null", "true", "[]", "{}", "\"{}\"", "nonsense", """{"moved":true,"lat":52.1}""", """{"moved":true,"lat":52.1,"lng":5.3,"name":"x"}""", """{"Moved":true,"lat":52.1,"lng":5.3}""", """[{"moved":true,"lat":52.1,"lng":5.3}]""",
        )) assertNull(wrong, OpenMapScript.pin(wrong))
    }

    // ---------- the page ----------

    /** `public/appmap.js` comes with the server (Q-130) and may not be in this tree yet; from then on this holds the two together. */
    @Test fun `the page has every name the app uses`() {
        val file = File("../../public/appmap.js")
        assumeTrue("public/appmap.js is not in this tree yet", file.exists())
        val code = file.readText()
        val said = listOf(
            OpenMapScript.READY, OpenMapScript.FAILED, OpenMapScript.PIN, OpenMapScript.show(1.0, 1.0)!!, OpenMapScript.radius(300), OpenMapScript.others(emptyList()), OpenMapScript.theme(dark = true, retro = true),
            OpenMapScript.start(PlaceMapRequest(null, exit = false, others = emptyList()), dark = false, retro = false),
        )
        assertTrue("window.tickMap", Regex("""defineProperty\(window, 'tickMap'""").containsMatchIn(code))
        for (name in said.flatMap { s -> Regex("""window\.tickMap\.(\w+)""").findAll(s).map { it.groupValues[1] } }.distinct()) {
            assertTrue("$name in public/appmap.js", Regex("""(?m)^\s+$name\(|\b$name: """).containsMatchIn(code))
        }
        for (name in listOf("at", "exit", "others", "dark", "retro")) assertTrue("o.$name in public/appmap.js", "o.$name" in code)
        assertTrue("the three things of the pin", Regex("""return \{ moved, lat: [^}]*, lng: [^}]*\}""").containsMatchIn(code))
        assertTrue("the address, and the word in GET /api/hello", File("../../src/index.ts").readText().let { "app.get('${WebAddress.OPEN_MAP_PATH}'" in it && "openMap: true" in it })
    }
}
