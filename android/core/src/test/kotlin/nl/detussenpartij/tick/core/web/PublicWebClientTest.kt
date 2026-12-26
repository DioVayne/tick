package nl.detussenpartij.tick.core.web

import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import nl.detussenpartij.tick.core.account.Login
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
 * The page host WITHOUT a session (making an account, a forgotten password): where it may go, what it tells the
 * screen, how the state follows, and the one cookie the app ever reads from it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PublicWebClientTest {
    private val base = "https://tick.example.com"
    private val log = ArrayList<String>()
    private val events = object : PublicWebEvents {
        override fun shown() { log += "shown" }
        override fun toLogin() { log += "login" }
        override fun arrived() { log += "arrived" }
        override fun failed(offline: Boolean) { log += "failed:$offline" }
        override fun crashed() { log += "crashed" }
    }
    private val client = PublicWebClient(base, events) { log += "browser:$it" }
    private val context = RuntimeEnvironment.getApplication()
    private val view = WebView(context)

    private fun request(url: String, mainFrame: Boolean = true) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private fun stopped(url: String, mainFrame: Boolean = true) = client.shouldOverrideUrlLoading(view, request(url, mainFrame))

    /** A certificate that is not right, for [url]: was the load refused, and never let through? */
    @Suppress("DEPRECATION") // no other constructor makes one
    private fun badCertificate(url: String): Boolean {
        val certificate = SslCertificate("CN=wrong", "CN=nobody", Date(0), Date(1))
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        client.onReceivedSslError(view, handler, SslError(SslError.SSL_UNTRUSTED, certificate, url))
        return shadowOf(handler).wasCancelCalled() && !shadowOf(handler).wasProceedCalled()
    }

    @Test fun `a certificate that is not right is always refused, and only that of the page itself ends it`() {
        assertTrue(badCertificate("$base/signup"))
        assertEquals(listOf("failed:false"), log)
        log.clear()
        client.onPageStarted(view, "$base/signup", null)
        assertTrue(badCertificate("https://pictures.example/one.png"))
        assertEquals(emptyList<String>(), log)
        assertTrue(badCertificate("$base/style.css"))
        assertEquals(listOf("failed:false"), log)
    }

    // ---------- where the page may go ----------

    @Test fun `the public pages load, nothing is told`() {
        for (path in listOf("/signup?app=native&theme=dark", "/forgot", "/privacy", "/terms", "/voorwaarden")) assertFalse(path, stopped(base + path))
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `the login page ends the host, the start page means someone was logged in - neither loads`() {
        assertTrue(stopped("$base/login"))
        assertTrue(stopped("$base/"))
        assertTrue(stopped("$base/app-done?why=closed"))
        assertEquals(listOf("login", "arrived", "login"), log)
    }

    @Test fun `every other page of the Tick is refused and tells nothing`() {
        for (path in listOf("/admin", "/api/export", "/api/keys", "/demo", "/reset/abc", "/config.js", "/app-login/" + "A".repeat(43))) assertTrue(path, stopped(base + path))
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `another site opens in the browser, never here, and other schemes start nothing`() {
        assertTrue(stopped("https://evil.example/signup"))
        assertEquals(listOf("browser:https://evil.example/signup"), log)
        log.clear()
        for (url in listOf("intent://x#Intent;scheme=https;end", "market://details?id=x", "javascript:alert(1)", "file:///data/x", "content://x/y", "mailto:sam@example.test", "tel:112")) assertTrue(url, stopped(url))
        assertEquals(emptyList<String>(), log)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun `a frame can never end the page, find a session or open the browser`() {
        for (url in listOf("$base/", "$base/login", "$base/app-done?why=closed", "https://evil.example/", "$base/admin")) assertTrue(url, stopped(url, mainFrame = false))
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `the same is decided again when a load really starts`() {
        client.onPageStarted(view, "$base/signup", null)
        assertEquals(emptyList<String>(), log)
        client.onPageStarted(view, "$base/", null)
        client.onPageStarted(view, "$base/login", null)
        client.onPageStarted(view, "$base/api/export", null)
        client.onPageStarted(view, "https://evil.example/", null)
        assertEquals(listOf("arrived", "login", "failed:false", "failed:false"), log)
    }

    @Test fun `only a public page counts as shown`() {
        client.onPageCommitVisible(view, "$base/signup?app=native&theme=light")
        client.onPageCommitVisible(view, "$base/")
        client.onPageCommitVisible(view, "https://evil.example/signup")
        client.onPageCommitVisible(view, "about:blank")
        assertEquals(listOf("shown"), log)
    }

    @Test fun `a Tick that does not have the page fails, a picture that fails does not`() {
        client.onReceivedHttpError(view, request("$base/signup"), WebResourceResponse("text/html", "utf-8", 404, "Not Found", emptyMap(), null))
        client.onReceivedHttpError(view, request("$base/icon.svg", mainFrame = false), WebResourceResponse("text/html", "utf-8", 404, "Not Found", emptyMap(), null))
        client.onReceivedHttpError(view, request("$base/forgot"), WebResourceResponse("text/html", "utf-8", 500, "Error", emptyMap(), null))
        assertEquals(listOf("failed:false", "failed:false"), log)
    }

    // ---------- the state ----------

    @Test fun `the first outcome counts and nothing after it`() {
        val state = PublicPageState()
        assertEquals(WebPhase.LOADING, state.phase)
        state.shown()
        assertEquals(WebPhase.SHOWN, state.phase)
        state.arrived()
        state.toLogin()
        state.failed(offline = true)
        state.crashed()
        assertEquals(PublicOutcome.ARRIVED, state.outcome)
        assertEquals("an error after the end changes nothing", WebPhase.SHOWN, state.phase)
        val other = PublicPageState()
        other.toLogin()
        other.arrived()
        assertEquals(PublicOutcome.TO_LOGIN, other.outcome)
    }

    @Test fun `no connection and a failure show what is wrong, and Try again starts over`() {
        val state = PublicPageState()
        state.failed(offline = true)
        assertEquals(WebPhase.OFFLINE, state.phase)
        state.shown()
        assertEquals("the browser's error page is not the page", WebPhase.OFFLINE, state.phase)
        state.failed(offline = false)
        assertEquals("needs a connection stays", WebPhase.OFFLINE, state.phase)
        state.retry()
        assertEquals(WebPhase.LOADING, state.phase)
        assertEquals(1, state.attempt)
        state.failed(offline = false)
        assertEquals(WebPhase.FAILED, state.phase)
        state.retry()
        state.crashed()
        assertEquals(WebPhase.FAILED, state.phase)
        assertEquals("a dead page host is replaced", 1, state.generation)
    }

    // ---------- the cookie ----------

    private val session = "1798761600000.3f0b2c1a-aaaa-bbbb-cccc-0123456789ab.1.sid_AbC-123." + "ab12".repeat(16)

    @Test fun `the session is read strictly out of what the cookie store holds`() {
        assertEquals("tick_session=$session", Login.webSessionCookie("tick_session=$session"))
        assertEquals("tick_session=$session", Login.webSessionCookie("theme=dark; tick_session=$session; x=y"))
        for (jar in listOf(
            null, "", "x=y", "tick_session=", "tick_session=short", "tick_session=$session; tick_session=$session", "tick_session=$session; tick_session=other-session-value-1234",
            "tick_session=has space in the value", "tick_session=$session\r\nX-Evil: 1", "tick_session=\"$session\"", "tick_session=$session,evil", "tick_session=a=b=c=d=e=f=g=h=i=j",
            "xtick_session=$session", "tick_session2=$session", "TICK_SESSION=$session", "tick_session=" + "a".repeat(600), "tick_session=${session}é",
        )) assertNull(jar, Login.webSessionCookie(jar))
    }

    @Test fun `the page host gives the session of the typed Tick only`() {
        val cookies = CookieManager.getInstance()
        cookies.setCookie("$base/", "tick_session=$session; Path=/; HttpOnly; Secure; SameSite=Lax")
        cookies.setCookie("https://evil.example/", "tick_session=evil-session-value-0123456789; Path=/")
        assertEquals("tick_session=$session", WebHost.sessionCookie(base))
        assertNull("another Tick has no session here", WebHost.sessionCookie("https://other.example.com"))
        // Only an address as the app keeps it: nothing that could be read as another site.
        for (bad in listOf("", "tick.example.com", "$base/", "$base/x", "https://user@tick.example.com", "https://TICK.example.com", "javascript:alert(1)")) assertNull(bad, WebHost.sessionCookie(bad))
    }

    @Test fun `the forced wipe always runs, removes the cookies and says when it is done`() {
        val cookies = CookieManager.getInstance()
        cookies.setCookie("$base/", "tick_session=$session; Path=/")
        val prefs = context.getSharedPreferences(WebHost.PREFS, android.content.Context.MODE_PRIVATE)
        assertFalse("nothing was opened: the usual wipe would do nothing", prefs.getBoolean(WebHost.USED, false))
        var done = 0
        WebHost.wipeNow(context) { done++ }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, done)
        assertNull(WebHost.sessionCookie(base))
        // With its own clearing (a test): it is called, and "done" only comes when it says so.
        var held: Runnable? = null
        WebHost.wipeNow(context, clear = { held = it }) { done++ }
        assertEquals(1, done)
        held!!.run()
        assertEquals(2, done)
    }
}
