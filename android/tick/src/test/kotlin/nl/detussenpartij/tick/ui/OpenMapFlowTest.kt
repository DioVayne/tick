package nl.detussenpartij.tick.ui

import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.places.LOOK_MS
import nl.detussenpartij.tick.feature.places.PlacesFeature
import nl.detussenpartij.tick.screenshots.LinesServer
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWebView

/** A page host whose page answers as [answer] says: a JVM test has no browser. */
@Implements(WebView::class)
class TalkingWebView : ShadowWebView() {
    @Implementation
    override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
        said += script
        val value = answer(script) ?: return
        callback?.onReceiveValue(value)
    }

    companion object {
        val said = ArrayList<String>()
        var answer: (String) -> String? = { "null" }
    }
}

/**
 * The map without a login (`GET /app-map`) in the place chooser: a key the app before this one made has it at once. The
 * page is a made-up one here; the real one was tried on phones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [TalkingWebView::class])
class OpenMapFlowTest {
    private val base = SampleTick.BASE
    private val page = "$base/app-map"
    private val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private var hello = """{"app":"tick","openMap":true}"""
    private var config = """{"vapidPublicKey":"x","testFeatures":[],"webLogin":true}"""
    private var asked = 0

    // The page: whether its map is up, and where its pin is.
    private var ready = "true"
    private var failed = "false"
    private var pin = """{"moved":false,"lat":52.1,"lng":5.1}"""

    private inner class Server(private val inner: HttpTransport) : HttpTransport {
        override fun send(request: HttpRequest): HttpResponse = when {
            request.url.endsWith("/api/config") -> HttpResponse(200, config)
            request.url.endsWith("/api/hello") -> HttpResponse(200, hello).also { asked++ }
            request.url.endsWith("/api/app/weblogin") -> HttpResponse(201, """{"link":"$link"}""")
            else -> inner.send(request)
        }
    }

    private val link = "/app-login/" + "a".repeat(43)

    @Before fun talk() {
        TalkingWebView.said.clear()
        TalkingWebView.answer = { script ->
            when {
                script.endsWith(".ready)") -> ready
                script.endsWith(".failed)") -> failed
                script.endsWith(".pin()") -> pin
                script.startsWith("window.tickMap.") -> "true"
                else -> "null"
            }
        }
    }

    @After fun quiet() {
        PlaceMap.screen = null
        TalkingWebView.said.clear()
    }

    private fun tick(lang: String = "en", kind: String = "") = SampleTick(lang, wrap = { inner -> Server(LinesServer(inner, lang)) }, kind = kind).also { tick ->
        runBlocking { tick.repo.places.load() }
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
    }

    /** The place chooser of a task, with the map the app itself would offer this login. */
    private fun chooser(tick: SampleTick, lang: String = "en", act: AppStage.() -> Unit) {
        val follow = CoroutineScope(Dispatchers.Unconfined)
        follow.launch { tick.repo.mapAccess.collect { PlacesFeature.offerMap(it == MapAccess.YES) } }
        try {
            val stack = BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport")))
            appStage(tick, lang, content = { Shell(tick.features, stack) }) {
                click(s(R.string.add_place))
                act()
            }
        } finally {
            follow.cancel()
        }
    }

    private val AppStage.web: WebView? get() = view(WebView::class.java)
    private fun WebView.shadow(): TalkingWebView = Shadow.extract(this)

    private fun main(url: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** The page comes in, and its map is up. */
    private fun AppStage.comes() {
        val view = checkNotNull(web) { "no page host: ${all()}" }
        val client = checkNotNull(shadowOf(view).webViewClient)
        client.onPageStarted(view, page, null)
        client.onPageCommitVisible(view, page)
        rest(300)
    }

    private fun AppStage.answers(status: Int) {
        val view = checkNotNull(web)
        shadowOf(view).webViewClient.onReceivedHttpError(view, main(page), WebResourceResponse("text/html", "utf-8", status, "x", emptyMap(), null))
        settle()
    }

    private fun said(what: String) = TalkingWebView.said.filter { it.startsWith("window.tickMap.$what(") }

    @Test fun `a login of the app before this one has the map at once, and what is under the pin is saved`() {
        for (lang in listOf("en", "nl")) for (config in listOf(config, """{"vapidPublicKey":"x","testFeatures":[]}""")) {
            this.config = config
            TalkingWebView.said.clear()
            pin = """{"moved":false,"lat":52.1,"lng":5.1}"""
            val tick = tick(lang)
            chooser(tick, lang) {
                assertFalse(all().toString(), has(s(R.string.nat_place_map_login)) || has(s(R.string.nat_place_map_never)))
                val view = checkNotNull(web)
                assertEquals("one address, with nothing added", page, shadowOf(view).lastLoadedUrl)
                assertEquals("only the language of the app goes with it: no key, no mark of the app", mapOf("Accept-Language" to lang), shadowOf(view).lastAdditionalHttpHeaders)
                assertFalse("this page keeps nothing", view.settings.domStorageEnabled)
                assertTrue("covered until the map is there", has(s(R.string.nat_web_loading)))
                comes()
                assertFalse(all().toString(), has(s(R.string.nat_web_loading)))
                assertEquals(listOf("window.tickMap.start({at:null,exit:false,others:[],dark:false,retro:false})"), said("start"))
                click(if (lang == "nl") "Werk" else "Work")
                assertTrue(said("show").toString(), said("show").last() == "window.tickMap.show(52.080100,5.110500)")
                pin = """{"moved":true,"lat":52.373,"lng":4.8925}"""
                rest(LOOK_MS + 200)
                slide(s(R.string.map_radius), 700f)
                assertEquals("window.tickMap.radius(700)", said("radius").last())
                click(s(R.string.map_use_place))
            }
            assertEquals(Spot(s(R.string.map_pinned_place), 52.373, 4.8925, 700).copy(name = if (lang == "nl") "Gepinde plek" else "Pinned place"), PlaceRules.of(runBlocking { tick.repo.task("passport") }!!)!!.first)
            assertEquals("never a name", emptyList<String>(), TalkingWebView.said.filter { "Work" in it || "Werk" in it })
        }
    }

    @Test fun `the app's own key has the same map`() {
        chooser(tick(kind = Account.KIND_APP)) { assertEquals(page, shadowOf(checkNotNull(web)).lastLoadedUrl) }
    }

    @Test fun `light or dark follows the app while the map is open`() {
        val tick = tick()
        chooser(tick) {
            comes()
            fun look(night: Boolean) {
                tick.look.change { it.copy(mode = if (night) ThemeMode.Dark else ThemeMode.Light) }
                settle()
            }
            look(night = true)
            assertEquals("window.tickMap.theme(true,false)", said("theme").last())
            look(night = false)
            assertEquals("window.tickMap.theme(false,false)", said("theme").last())
            assertEquals("it is set once, and stays where it is", 1, said("start").size)
        }
    }

    @Test fun `a Tick without it opens the page of the login, as before`() {
        hello = """{"app":"tick"}"""
        chooser(tick(kind = Account.KIND_APP)) { assertEquals(base + link, shadowOf(checkNotNull(web)).lastLoadedUrl) }
        chooser(tick()) {
            assertNull(web)
            assertTrue(all().toString(), has(s(R.string.nat_place_map_login)))
        }
    }

    @Test fun `without a connection it says so, and Try again brings the map`() {
        chooser(tick()) {
            val view = checkNotNull(web)
            shadowOf(view).webViewClient.onReceivedError(view, main(page), null)
            settle()
            assertTrue(all().toString(), has(s(R.string.nat_place_map_offline)))
            assertNull("the page host is given back", web)
            click(s(R.string.render_retry))
            assertFalse(has(s(R.string.nat_place_map_offline)))
            comes()
            assertEquals(1, said("start").size)
            assertFalse(all().toString(), has(s(R.string.nat_web_loading)))
        }
    }

    @Test fun `a page that is gone goes back to how it was, without anybody doing something`() {
        val old = tick()
        asked = 0
        chooser(old) {
            hello = """{"app":"tick"}"""
            answers(404)
            assertEquals(1, asked)
            assertTrue(all().toString(), has(s(R.string.nat_place_map_login)))
            assertNull(web)
        }
        hello = """{"app":"tick","openMap":true}"""
        chooser(tick(kind = Account.KIND_APP)) {
            hello = """{"app":"tick"}"""
            answers(404)
            assertEquals("the page of the login takes its place", base + link, shadowOf(checkNotNull(web)).lastLoadedUrl)
        }
    }

    /** What an older Tick really does with an address it does not know, for somebody without a session: on to `/login`. */
    @Test fun `a Tick that sends the app on to its login page has the map no more, and is asked once`() {
        val old = tick()
        asked = 0
        chooser(old) {
            hello = """{"app":"tick"}"""
            val view = checkNotNull(web)
            assertTrue("it is not followed", checkNotNull(shadowOf(view).webViewClient).shouldOverrideUrlLoading(view, main("$base/login")))
            settle()
            assertEquals(1, asked)
            assertTrue(all().toString(), has(s(R.string.nat_place_map_login)))
            assertNull(web)
        }
    }

    @Test fun `a page that does not work is said, whatever went wrong, and the Tick is only asked when it is not there`() {
        val wrong = listOf<Pair<Int, AppStage.() -> Unit>>(
            // The Tick says it has the page, and it is not there.
            1 to { answers(404) },
            0 to { answers(500) },
            0 to { shadowOf(checkNotNull(web)).webViewClient.onRenderProcessGone(checkNotNull(web), null); settle() },
            0 to { failed = "true"; ready = "false"; comes() },
            0 to { ready = "false"; comes(); rest(21_000) },
            0 to { TalkingWebView.answer = { null }; comes(); rest(21_000) },
        )
        for ((i, case) in wrong.withIndex()) {
            talk()
            ready = "true"
            failed = "false"
            chooser(tick()) {
                asked = 0
                case.second(this)
                assertTrue("$i: ${all()}", has(s(R.string.nat_place_map_failed)) && canClick(s(R.string.render_retry)))
                assertEquals("$i", case.first, asked)
                talk()
                ready = "true"
                failed = "false"
                click(s(R.string.render_retry))
                comes()
                assertFalse("$i: ${all()}", has(s(R.string.nat_place_map_failed)) || has(s(R.string.nat_web_loading)))
            }
        }
    }

    @Test fun `the map is offered only while there is one, and goes with the feature`() {
        PlacesFeature.offerMap(true)
        assertNotNull(PlaceMap.screen)
        PlacesFeature.offerMap(false)
        assertNull(PlaceMap.screen)
        PlacesFeature.offerMap(true)
        PlacesFeature.stop()
        assertNull("the feature went off", PlaceMap.screen)
    }
}
