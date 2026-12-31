package nl.detussenpartij.tick.ui

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.taskedit.ForLogin
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.account.LoginDraft
import nl.detussenpartij.tick.screenshots.ALLOWED
import nl.detussenpartij.tick.screenshots.BackgroundServer
import nl.detussenpartij.tick.screenshots.FakeMap
import nl.detussenpartij.tick.screenshots.LinesServer
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.security.MessageDigest

/**
 * A login the app before this one made: it works, but its key may not open the Tick's own pages, and the map is one of
 * them. Everywhere the map would be it says so with the way to log in, nothing is lost on that way, and after the
 * switch-over one card asks for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OldKeyTest {
    private val base = SampleTick.BASE
    private val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val app get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    /** What `GET /api/config` answers; null: no answer. */
    private var config: String? = """{"vapidPublicKey":"x","testFeatures":[],"webLogin":true,"appSettings":true}"""
    private var user = "u1"

    /** This Tick has the map without a login. */
    private var openMap = false

    private inner class Server(private val inner: HttpTransport) : HttpTransport {
        override fun send(request: HttpRequest): HttpResponse {
            val post = request.method == "POST"
            val url = request.url
            return when {
                url.endsWith("/api/config") -> config?.let { HttpResponse(200, it) } ?: HttpResponse(500, "")
                url.endsWith("/api/hello") -> HttpResponse(200, """{"app":"tick","signup":false,"forgot":true,"demo":false,"openMap":$openMap}""")
                post && url.endsWith("/login") -> HttpResponse(200, """{"ok":true}""", mapOf("set-cookie" to listOf("tick_session=1798761600000.abc.1.sid; Path=/; HttpOnly")))
                post && url.endsWith("/api/pair") -> HttpResponse(201, """{"id":"p1","code":"483920"}""")
                post && url.endsWith("/api/pair/redeem") -> HttpResponse(201, """{"key":"tick_new","user_id":"$user","kind":"app"}""")
                post && url.endsWith("/logout") -> HttpResponse(200, """{"ok":true}""")
                url.endsWith("/config.js") && request.headers["Cookie"] != null -> HttpResponse(200, "export default {\"userId\":\"$user\"};\n")
                else -> inner.send(request)
            }
        }
    }

    private lateinit var lines: LinesServer

    private fun tick(lang: String = "en", kind: String = "") = SampleTick(lang, wrap = { inner -> Server(LinesServer(inner, lang).also { lines = it }) }, kind = kind).also { tick ->
        runBlocking { tick.repo.places.load() }
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
    }

    private fun stage(tick: SampleTick, lang: String, stack: BackStack, drafts: Boolean = false, act: AppStage.() -> Unit) =
        appStage(tick, lang, drafts = drafts, content = { ForLogin { Shell(tick.features, stack) } }, act = act)

    private fun AppStage.logIn() {
        type(s(R.string.login_email), "sam@example.com")
        type(s(R.string.login_password), "secret")
        click(s(R.string.login_submit))
        settle()
        assertEquals("", LoginDraft.secret)
    }

    private fun words(vararg ids: Int) = ids.map { s(it) }

    // ---------- the map ----------

    @Test fun `the place chooser says why there is no map, and logging in there brings it with everything still chosen`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang)
            val work = if (lang == "nl") "Werk" else "Work"
            // Something that was not sent yet.
            tick.server.offline = true
            runBlocking { tick.repo.addTask("Buy stamps for the cards") }
            tick.server.offline = false
            FakeMap().run {
                use(tick.repo) {
                    val stack = BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport")))
                    stage(tick, lang, stack) {
                        click(s(R.string.add_place))
                        assertTrue(all().toString(), has(s(R.string.nat_place_map_login)) && canClick(s(R.string.nat_web_relogin_button)))
                        click(work)
                        click(s(R.string.map_on_leave))
                        slide(s(R.string.map_radius), 200f)

                        // To the login and back without logging in: as it was.
                        click(s(R.string.nat_web_relogin_button))
                        assertTrue(all().toString(), has(s(R.string.login_password)))
                        stack.pop()
                        settle()
                        assertTrue(all().toString(), has(s(R.string.nat_place_map_login)) && has(work))

                        click(s(R.string.nat_web_relogin_button))
                        logIn()
                        assertFalse("the map is there: ${all()}", has(s(R.string.nat_place_map_login)))
                        assertEquals(1, controls.size)
                        assertEquals("at the place that was chosen", 52.0801, pin.lat, 0.0)
                        assertEquals("with its circle", 200, metres)
                        click(s(R.string.map_use_place))
                        val place = PlaceRules.of(tick.task("passport"))!!
                        assertEquals(Spot(work, 52.0801, 5.1105, 200), place.first)
                        assertTrue(place.exit)
                    }
                }
            }
            assertEquals("nothing waits", 0, runBlocking { tick.repo.syncState.first().unsent })
            assertTrue(runBlocking { tick.repo.openTasks.first() }.any { it.title == "Buy stamps for the cards" })
        }
    }

    @Test fun `a task that is being made is still there after logging in from its place chooser`() {
        val tick = tick()
        FakeMap().run {
            use(tick.repo) {
                val stack = BackStack(listOf(all, Screen.Destination(Dest.ADD, TaskView.All.arg)))
                stage(tick, "en", stack) {
                    type(s(R.string.ui_new_task), "Bring the ladder back")
                    click(s(R.string.add_place))
                    click("Home")
                    click(s(R.string.nat_web_relogin_button))
                    logIn()
                    assertEquals("the chooser stands there with its map: ${all()}", 1, controls.size)
                    assertEquals(52.0912, pin.lat, 0.0)
                    click(s(R.string.map_use_place))
                    assertEquals("Bring the ladder back", text(s(R.string.ui_new_task)))
                    assertTrue(all().toString(), all().any { "Home" in it })
                }
            }
        }
    }

    @Test fun `a favourite place says it too, and keeps what was typed`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang)
            FakeMap().run {
                use(tick.repo) {
                    val stack = BackStack(listOf(all, Screen.Destination(Dest.SETTINGS, "placelist")))
                    stage(tick, lang, stack) {
                        settle()
                        click(if (lang == "nl") "Thuis" else "Home")
                        assertTrue(all().toString(), has(s(R.string.nat_place_map_login)) && canClick(s(R.string.nat_web_relogin_button)))
                        type(s(R.string.map_favorite_name), "Sam")
                        slide(s(R.string.map_radius), 600f)
                        click(s(R.string.nat_web_relogin_button))
                        logIn()
                        assertEquals(1, controls.size)
                        assertEquals("Sam", text(s(R.string.map_favorite_name)))
                        assertEquals(600, metres)
                        click(s(R.string.map_save))
                        assertEquals(Spot("Sam", 52.0912, 5.1224, 600), runBlocking { tick.repo.places.saved.first() }.single { it.name == "Sam" }.spot)
                    }
                }
            }
        }
    }

    @Test fun `a Tick without pages for the app says there is no map, without a button that would not help`() {
        config = """{"vapidPublicKey":"x","testFeatures":[]}"""
        for (lang in listOf("en", "nl")) for (kind in listOf("", Account.KIND_APP)) {
            val tick = tick(lang, kind)
            stage(tick, lang, BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport")))) {
                click(s(R.string.add_place))
                assertTrue(all().toString(), has(s(R.string.nat_place_map_never)))
                assertFalse(has(s(R.string.nat_web_relogin_button)))
            }
        }
    }

    @Test fun `until the Tick answered nothing is claimed, and without a connection that is what it says`() {
        config = null
        val tick = tick()
        val stack = { BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport"))) }
        stage(tick, "en", stack()) {
            click(s(R.string.add_place))
            rest(3_000)
            for (words in words(R.string.nat_place_map_login, R.string.nat_place_map_never, R.string.nat_place_map_offline, R.string.nat_place_map_failed)) assertFalse(words, has(words))
        }
        tick.server.offline = true
        runBlocking { tick.repo.refresh() }
        stage(tick, "en", stack()) {
            click(s(R.string.add_place))
            assertTrue(all().toString(), has(s(R.string.nat_place_map_offline)))
            tick.server.offline = false
            config = """{"webLogin":true}"""
            click(s(R.string.render_retry))
            assertTrue(all().toString(), has(s(R.string.nat_place_map_login)))
        }
    }

    @Test fun `a map that should be there and does not come is not an empty place`() {
        val tick = tick(kind = Account.KIND_APP)
        stage(tick, "en", BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport")))) {
            click(s(R.string.add_place))
            assertFalse(has(s(R.string.nat_place_map_failed)))
            rest(2_000)
            assertTrue(all().toString(), has(s(R.string.nat_place_map_failed)))
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // reads a real picture
    @Test fun `the background photo comes right after logging in from its page, without a new start`() {
        lateinit var photo: BackgroundServer
        val tick = SampleTick("en", wrap = { inner -> Server(BackgroundServer(LinesServer(inner)).also { photo = it }) })
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        val stack = BackStack(listOf(all, Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.WEB, "background")))
        stage(tick, "en", stack) {
            assertTrue(all().toString(), has(s(R.string.nat_web_background_relogin)))
            assertNull(tick.repo.background.shown.value)
            assertEquals(emptyList<String>(), photo.asked)
            click(s(R.string.nat_web_relogin_button))
            // The round after logging in has a time of its own.
            tick.now += 60_000
            logIn()
            assertEquals(photo.asked.toString(), photo.version, tick.repo.background.shown.value?.version)
        }
    }

    // ---------- the card ----------

    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)

    /** As the takeover writes it down: this key was made by the app before this one. */
    private fun takenOver(token: String = "tick_sample") =
        prefs.edit().putString("nextLogin", MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).take(8).joinToString("") { "%02x".format(it) }).commit()

    private fun AppStage.card() = all().any { s(R.string.nat_again_card) in it }

    @Test fun `after the switch-over one card asks to log in once more, and goes by itself after that`() {
        for (lang in listOf("en", "nl")) {
            takenOver()
            val tick = tick(lang)
            val stack = BackStack(listOf(all))
            stage(tick, lang, stack) {
                assertTrue(all().toString(), card() && all().any { s(R.string.nat_again_card_map) in it && s(R.string.nat_again_card_rest) in it })
                click(s(R.string.login_submit))
                assertTrue(all().toString(), has(s(R.string.login_password)))
                stack.pop()
                settle()
                assertTrue("closed without logging in: it still asks", card())
                click(s(R.string.login_submit))
                logIn()
                assertEquals("back in the list", listOf<Screen>(all), stack.screens)
                assertFalse(all().toString(), card())
            }
        }
    }

    @Test fun `on a Tick whose map needs no login the card does not speak of the map, and the map is there`() {
        openMap = true
        takenOver()
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang)
            stage(tick, lang, BackStack(listOf(all))) {
                assertTrue(all().toString(), card() && all().any { s(R.string.nat_again_card_rest) in it })
                assertFalse(all().toString(), all().any { s(R.string.nat_again_card_map) in it })
            }
            FakeMap().run {
                use(tick.repo) {
                    stage(tick, lang, BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport")))) {
                        click(s(R.string.add_place))
                        assertEquals(1, controls.size)
                        assertFalse(has(s(R.string.nat_place_map_login)))
                    }
                }
            }
        }
    }

    @Test fun `Later takes it away for good, the places keep saying it`() {
        takenOver()
        val tick = tick()
        stage(tick, "en", BackStack(listOf(all))) {
            assertTrue(card())
            click(s(R.string.nat_again_later))
            assertFalse(card())
        }
        for (view in listOf(all, Screen.Destination(Dest.TODAY))) stage(tick, "en", BackStack(listOf(view))) { assertFalse(card()) }
        stage(tick, "en", BackStack(listOf(all, Screen.Destination(Dest.TASK, "passport")))) {
            click(s(R.string.add_place))
            assertTrue(has(s(R.string.nat_place_map_login)))
        }
    }

    @Test fun `it is not there for a login of this app, for another key, or on a Tick where it would not help`() {
        fun shows(tick: SampleTick): Boolean {
            var shown = false
            stage(tick, "en", BackStack(listOf(all))) { shown = card() }
            return shown
        }
        assertFalse("somebody new, or a pasted key", shows(tick()))
        takenOver("tick_before")
        assertFalse("another key", shows(tick()))
        takenOver()
        assertFalse("the app's own key", shows(tick(kind = Account.KIND_APP)))
        assertTrue(shows(tick()))
        config = """{"vapidPublicKey":"x","testFeatures":[]}"""
        assertFalse("an older Tick", shows(tick()))
    }

    @Test fun `on Today the line about the reminders goes first, and it never lies over a task`() {
        takenOver()
        val tick = tick()
        stage(tick, "en", BackStack(listOf(Screen.Destination(Dest.TODAY)))) { assertTrue(all().toString(), card()) }
        tick.phone = PhoneFacts(notifications = false, exactAlarms = true, location = true, locationAlways = true, activity = true, calendar = true, microphone = true, battery = true)
        stage(tick, "en", BackStack(listOf(Screen.Destination(Dest.TODAY)))) {
            assertTrue(all().toString(), has(s(R.string.nat_need_reminders)))
            assertFalse(card())
        }
        tick.phone = ALLOWED
        stage(tick, "en", BackStack(listOf(Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)))) { assertFalse("not above one list", card()) }
    }
}
