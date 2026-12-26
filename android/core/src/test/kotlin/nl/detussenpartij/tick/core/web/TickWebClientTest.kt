package nl.detussenpartij.tick.core.web

import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import java.util.Date

/**
 * The page host's rules where Android asks them: for every address a page wants to go to, and again when a load
 * really starts. The callbacks are called as the WebView calls them; nothing is drawn.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TickWebClientTest {
    private val base = "https://tick.example.com"
    private val log = ArrayList<String>()
    private val events = object : WebEvents {
        override fun shown() { log += "shown" }
        override fun done(reason: String?) { log += "done:$reason" }
        override fun sessionLost() { log += "login" }
        override fun failed(offline: Boolean) { log += "failed:$offline" }
        override fun crashed() { log += "crashed" }
    }
    private val client = TickWebClient(base, events) { log += "browser:$it" }
    private val view = WebView(RuntimeEnvironment.getApplication())

    private fun request(url: String, mainFrame: Boolean = true) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** Does the page host keep [url] from loading? */
    private fun stopped(url: String, mainFrame: Boolean = true) = client.shouldOverrideUrlLoading(view, request(url, mainFrame))

    @Test fun `pages of the Tick itself load in the page host`() {
        assertFalse(stopped("https://tick.example.com/?settings=account&app=native&theme=dark"))
        assertFalse(stopped("https://tick.example.com/api/export"))
        assertFalse(stopped("https://TICK.example.com:443/x"))
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `another site never loads in the page host, it opens in the browser`() {
        assertTrue(stopped("https://evil.example/login"))
        assertTrue(stopped("http://tick.example.com/"))
        assertTrue(stopped("https://tick.example.com.evil.example/app-done?why=deleted"))
        assertEquals(listOf("browser:https://evil.example/login", "browser:http://tick.example.com/", "browser:https://tick.example.com.evil.example/app-done?why=deleted"), log)
    }

    @Test fun `a frame of another site does not load and opens nothing`() {
        assertTrue(stopped("https://evil.example/frame", mainFrame = false))
        assertTrue(stopped("https://tick.example.com/app-done?why=deleted", mainFrame = false))
        assertTrue(stopped("https://tick.example.com/login", mainFrame = false))
        assertEquals("a frame cannot close the page, end its session or open the browser", emptyList<String>(), log)
    }

    @Test fun `intent links and every other scheme are refused, and start nothing`() {
        val urls = listOf(
            "intent://tick.example.com/#Intent;scheme=https;package=com.evil;end", "intent:#Intent;action=android.intent.action.CALL;S.x=y;end",
            "market://details?id=com.evil", "tel:112", "sms:112?body=x", "mailto:sam@example.test", "file:///data/data/x/shared_prefs/tick.xml",
            "content://com.android.contacts/contacts", "javascript:alert(1)", "data:text/html,x", "blob:https://tick.example.com/1", "ticktodo://x", "about:blank",
            "https://user:pw@tick.example.com/", "https://tick.example.com\\@evil.example/",
        )
        for (url in urls) assertTrue(url, stopped(url))
        assertEquals(emptyList<String>(), log)
        assertEquals("nothing was started on the phone", null, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test fun `the finished address closes with its reason and does not load`() {
        assertTrue(stopped("https://tick.example.com/app-done?why=closed"))
        assertTrue(stopped("https://tick.example.com/app-done?why=deleted"))
        assertTrue(stopped("https://tick.example.com/app-done?why=format-the-phone"))
        assertEquals(listOf("done:closed", "done:deleted", "done:null"), log)
    }

    @Test fun `the login page means the session ended, it is never shown`() {
        assertTrue(stopped("https://tick.example.com/login"))
        assertEquals(listOf("login"), log)
    }

    @Test fun `a load that starts somewhere else is stopped as well`() {
        // A redirect of the first load, or a step in the history: shouldOverrideUrlLoading is not always asked.
        client.onPageStarted(view, "https://tick.example.com/?settings=data", null)
        assertEquals(emptyList<String>(), log)
        client.onPageStarted(view, "https://tick.example.com/login", null)
        client.onPageStarted(view, "https://tick.example.com/app-done?why=logout", null)
        client.onPageStarted(view, "https://evil.example/", null)
        client.onPageStarted(view, "intent://x#Intent;end", null)
        client.onPageStarted(view, null, null)
        assertEquals(listOf("login", "done:logout", "failed:false", "failed:false", "failed:false"), log)
        assertEquals("another site is not opened by itself: nobody tapped", false, log.any { it.startsWith("browser:") })
    }

    @Test fun `only a page of the Tick counts as shown`() {
        client.onPageCommitVisible(view, "https://tick.example.com/?settings=account")
        client.onPageCommitVisible(view, "https://evil.example/")
        client.onPageCommitVisible(view, "https://tick.example.com/login")
        client.onPageCommitVisible(view, "about:blank")
        client.onPageCommitVisible(view, null)
        assertEquals(listOf("shown"), log)
    }

    @Test fun `an error of the server on the page itself is a failure, of a part of the page not`() {
        val broken = WebResourceResponse("text/html", "utf-8", 502, "Bad Gateway", emptyMap(), null)
        val missing = WebResourceResponse("text/html", "utf-8", 404, "Not Found", emptyMap(), null)
        client.onReceivedHttpError(view, request("https://tick.example.com/img.png", mainFrame = false), broken)
        client.onReceivedHttpError(view, request("https://tick.example.com/x"), missing)
        assertEquals(emptyList<String>(), log)
        client.onReceivedHttpError(view, request("https://tick.example.com/"), broken)
        assertEquals(listOf("failed:false"), log)
    }

    /** A certificate that is not right, for [url]: was the load refused, and never let through? */
    @Suppress("DEPRECATION") // no other constructor makes one
    private fun badCertificate(url: String): Boolean {
        val certificate = SslCertificate("CN=wrong", "CN=nobody", Date(0), Date(1))
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        client.onReceivedSslError(view, handler, SslError(SslError.SSL_UNTRUSTED, certificate, url))
        return shadowOf(handler).wasCancelCalled() && !shadowOf(handler).wasProceedCalled()
    }

    @Test fun `a certificate that is not right is refused, and ends the page when it is the Tick's own`() {
        assertTrue(badCertificate("https://tick.example.com/?map=1&app=native"))
        assertEquals("the page itself could not load", listOf("failed:false"), log)
        log.clear()
        client.onPageStarted(view, "https://tick.example.com/?map=1&app=native", null)
        assertTrue(badCertificate("https://tick.example.com/map.js"))
        assertEquals(listOf("failed:false"), log)
    }

    @Test fun `before there is a page every bad certificate is that of the page, wherever it was sent`() {
        assertTrue(badCertificate("https://elsewhere.example/"))
        assertEquals(listOf("failed:false"), log)
    }

    // ---------- the map of the place chooser ----------

    @Test fun `one tile of the map with a bad certificate is refused, and the map stays`() {
        client.onPageStarted(view, "https://tick.example.com/?map=1&app=native", null)
        assertTrue(badCertificate("https://tile.openstreetmap.org/15/16825/10769.png"))
        client.onPageCommitVisible(view, "https://tick.example.com/?map=1&app=native")
        assertTrue(badCertificate("https://tile.openstreetmap.org/15/16825/10770.png"))
        assertEquals(listOf("shown"), log)
    }

    @Test fun `the map's tiles are pictures, not navigations - the same site as a page or a frame is refused`() {
        // The page host decides navigations only. It has no shouldInterceptRequest of its own, so what a page draws
        // is up to the Tick's own policy (`img-src 'self' data: https://tile.openstreetmap.org`).
        val declared = TickWebClient::class.java.declaredMethods.map { it.name }.toSet()
        assertFalse("subresources are not intercepted", "shouldInterceptRequest" in declared)
        assertFalse("onLoadResource" in declared)
        // The tile server as a page goes to the phone's browser (a link somebody tapped), never into the page host...
        assertTrue(client.shouldOverrideUrlLoading(view, request("https://tile.openstreetmap.org/15/16825/10769.png")))
        assertEquals(listOf("browser:https://tile.openstreetmap.org/15/16825/10769.png"), log)
        log.clear()
        // ...as a frame it does not load and opens nothing...
        assertTrue(client.shouldOverrideUrlLoading(view, request("https://tile.openstreetmap.org/15/16825/10769.png", mainFrame = false)))
        assertTrue(client.shouldOverrideUrlLoading(view, request("https://www.openstreetmap.org/copyright", mainFrame = false)))
        assertEquals(emptyList<String>(), log)
        // ...and a load that ends up there anyway is stopped.
        client.onPageStarted(view, "https://tile.openstreetmap.org/", null)
        assertEquals(listOf("failed:false"), log)
        assertEquals(WebTarget.EXTERNAL, WebAddress.target(base, "https://tile.openstreetmap.org/1/1/1.png"))
    }

    @Test fun `a page host never reads a place from the address of a finished page`() {
        assertTrue(stopped("$base/app-done?why=place&lat=52.1&lng=5.3&radius=450&name=Markt"))
        assertEquals(listOf("done:null"), log)
    }
}
