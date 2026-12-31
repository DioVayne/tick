package nl.detussenpartij.tick.core.web

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import org.junit.After
import nl.detussenpartij.tick.core.design.TickPalettes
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
import java.io.File

/** What the page host is allowed, what leaves it (the browser, a download) and that nothing of an account stays behind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebHostTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(WebHost.PREFS, Context.MODE_PRIVATE)
    private val base = "https://tick.example.com"
    private var opened = 0

    private fun open() {
        WebHost.opened(context)
        opened++
    }

    private fun close() {
        WebHost.closed()
        opened--
    }

    @After fun closeAll() {
        while (opened > 0) close()
    }

    // ---------- what a page may do ----------

    @Test fun `a page gets JavaScript and its own storage, and nothing of the phone`() {
        val view = WebView(context)
        WebHost.configure(view)
        with(view.settings) {
            assertTrue(javaScriptEnabled)
            assertTrue(domStorageEnabled)
            assertFalse("no files of the phone", allowFileAccess)
            assertFalse("no content providers of the phone", allowContentAccess)
            assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, mixedContentMode)
            assertFalse(supportMultipleWindows())
            assertFalse(javaScriptCanOpenWindowsAutomatically)
            assertTrue(mediaPlaybackRequiresUserGesture)
        }
    }

    @Test fun `a page is as high as its room, so a height in vh is not zero`() {
        val view = WebView(context)
        WebHost.configure(view)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, view.layoutParams.height)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, view.layoutParams.width)
    }

    @Test fun `a finger on the page belongs to the page, not to the drawer of the app around it`() {
        var claimed = false
        val around = object : FrameLayout(context) {
            override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                claimed = disallowIntercept
            }
        }
        val view = WebView(context)
        WebHost.configure(view)
        around.addView(view)
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        view.dispatchTouchEvent(down)
        down.recycle()
        assertTrue(claimed)
    }

    @Test fun `closing the question of the page goes as Escape does`() {
        val view = WebView(context)
        var closed: Boolean? = null
        WebHost.closeDialog(view) { closed = it }
        val script = shadowOf(view).lastEvaluatedJavascript
        assertTrue("dialog[open]" in script)
        assertTrue("cancel first, so the page can refuse or tidy up", script.indexOf("'cancel'") in 0 until script.indexOf(".close()"))
        shadowOf(view).lastEvaluatedJavascriptCallback.onReceiveValue("null")
        assertEquals("anything but yes is no", false, closed)
        WebHost.closeDialog(view) { closed = it }
        shadowOf(view).lastEvaluatedJavascriptCallback.onReceiveValue("true")
        assertEquals(true, closed)
    }

    @Test fun `no page host anywhere in the app gets a bridge into the app, or the old file switches`() {
        // The page is the Tick's own, but a bridge would make every script on it (and every mistake in it) code of the app.
        val roots = listOf(File("src/main"), File("../tick/src/main")).filter { it.isDirectory }
        assertEquals("run from android/core", 2, roots.size)
        val forbidden = listOf(
            "addJavascriptInterface", "allowFileAccessFromFileURLs", "allowUniversalAccessFromFileURLs", "setWebContentsDebuggingEnabled",
            "MIXED_CONTENT_ALWAYS_ALLOW", "MIXED_CONTENT_COMPATIBILITY_MODE", "safeBrowsingEnabled = false", "setSafeBrowsingEnabled(false)", "EnableSafeBrowsing",
        )
        val hits = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java", "xml") }.toList() }
            .flatMap { file -> forbidden.filter { it in file.readText() }.map { "${file.name}: $it" } }
        assertEquals(emptyList<String>(), hits)
        // Safe Browsing is on by default and stays on; the test framework does not keep the setting, so the source is read.
        assertTrue("safeBrowsingEnabled = true" in File("src/main/kotlin/nl/detussenpartij/tick/core/web/WebHost.kt").readText())
    }

    @Test fun `the link is opened with the header only the app can add`() {
        assertEquals(mapOf("X-Tick-App" to "native"), WebHost.linkHeaders)
    }

    // ---------- what leaves the page host ----------

    @Test fun `a link to another site opens in the browser, with nothing of the page`() {
        WebHost.openInBrowser(context, "https://www.openstreetmap.org/copyright")
        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://www.openstreetmap.org/copyright", intent.dataString)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull("no app is named", intent.component)
        assertNull(intent.`package`)
        assertNull("no extras", intent.extras)
    }

    @Test fun `what is not a plain web address is not given to the phone at all`() {
        for (url in listOf("intent://x#Intent;end", "tel:112", "file:///sdcard/x", "content://x/y", "javascript:alert(1)", "market://details?id=x", "https://user:pw@evil.example/", "")) {
            WebHost.openInBrowser(context, url)
        }
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test fun `a download of the Tick itself goes to the phone's downloads, with the page's session`() {
        CookieManager.getInstance().setCookie(base, "tick_session=abc")
        assertTrue(WebHost.download(context, base, "$base/api/export", "attachment; filename=\"tick-backup-2030-01-07.json\"", "application/json"))
        val manager = shadowOf(context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager)
        assertEquals(1, manager.requestCount)
        val request = shadowOf(manager.getRequest(0)) // the first request has id 0
        assertEquals("$base/api/export", request.uri.toString())
        assertTrue("in Downloads, under the server's name", request.destination.toString().endsWith("/Download/tick-backup-2030-01-07.json"))
        assertEquals(listOf("Cookie" to "tick_session=abc"), request.requestHeaders.map { it.first to it.second })
    }

    @Test fun `a download from anywhere else is refused, and gets no cookie`() {
        CookieManager.getInstance().setCookie(base, "tick_session=abc")
        for (url in listOf("https://evil.example/x.apk", "http://tick.example.com/api/export", "https://tick.example.com.evil.example/api/export", "file:///data/x", "content://x/y", "blob:$base/1", "data:text/plain,x", "$base/login", "$base/app-done")) {
            assertFalse(url, WebHost.download(context, base, url, null, null))
        }
        assertEquals(0, shadowOf(context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).requestCount)
    }

    // ---------- nothing of an account stays behind ----------

    @Test fun `without a page since the last wipe nothing is started`() {
        var cleared = 0
        WebHost.wipe(context) { cleared++ }
        assertEquals(0, cleared)
        assertFalse(prefs.contains(WebHost.USED))
    }

    @Test fun `after a page the wipe clears once`() {
        var cleared = 0
        open()
        assertTrue(prefs.getBoolean(WebHost.USED, false))
        close()
        WebHost.wipe(context) { cleared++ }
        assertEquals(1, cleared)
        assertFalse(prefs.contains(WebHost.USED))
        WebHost.wipe(context) { cleared++ }
        assertEquals("the second time there is nothing", 1, cleared)
    }

    @Test fun `a wipe while a page is open is done again at the next one`() {
        var cleared = 0
        open()
        WebHost.wipe(context) { cleared++ }
        assertEquals(1, cleared)
        assertTrue("the page may still write in its last moment", prefs.getBoolean(WebHost.USED, false))
        close()
        WebHost.wipe(context) { cleared++ }
        assertEquals(2, cleared)
        assertFalse(prefs.contains(WebHost.USED))
    }

    @Test fun `the wipe removes the session cookie`() {
        val cookies = CookieManager.getInstance()
        cookies.setCookie(base, "tick_session=abc")
        assertEquals("tick_session=abc", cookies.getCookie(base))
        open()
        close()
        WebHost.wipe(context)
        assertNull(cookies.getCookie(base))
        assertFalse(cookies.hasCookies())
    }

    @Test fun `the script for the theme says light or dark and the colour theme, also for the next page`() {
        val retro = WebHost.themeScript(dark = true, TickPalettes.Retro)
        assertTrue(retro, "r.theme='dark'" in retro && "localStorage.setItem('tick.palette','retro')" in retro)
        val plain = WebHost.themeScript(dark = false, TickPalettes.Standard)
        assertTrue(plain, "r.theme='light'" in plain && "localStorage.removeItem('tick.palette')" in plain)
        for (palette in TickPalettes.all) for (colors in listOf(palette.light, palette.dark)) assertEquals(palette.id, TickPalettes.of(colors).id)
    }

    @Test fun `a wipe the main thread never came to is done at the next start`() {
        open()
        close()
        val cookies = CookieManager.getInstance()
        cookies.setCookie(base, "tick_session=abc")
        kotlin.concurrent.thread { WebHost.wipe(context) }.join()
        assertTrue("asked for, and the app was ended here", prefs.getBoolean(WebHost.OWED, false))
        shadowOf(android.os.Looper.getMainLooper()).let { it.pause(); android.os.Handler(android.os.Looper.getMainLooper()).removeCallbacksAndMessages(null) }
        assertTrue(cookies.hasCookies())
        WebHost.ahead(context)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(cookies.hasCookies())
        assertEquals(emptySet<String>(), prefs.all.keys)
    }
}
