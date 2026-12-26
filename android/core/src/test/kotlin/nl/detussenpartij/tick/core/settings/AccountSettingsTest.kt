package nl.detussenpartij.tick.core.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.write
import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId

/**
 * [AccountSettings]: the settings of the account, read and changed from the app with its own key (`GET` and
 * `PATCH /api/settings`; test/app-instellingen.test.ts holds what the server allows). What the rest of the app reads
 * (the stored `/config.js` and the time zone) must follow an answer at once.
 */
class AccountSettingsTest {
    /** The settings as a small server keeps them: `GET /api/settings`, `PATCH /api/settings` and `/config.js`. */
    private class Server {
        var timeZone = "Europe/Amsterdam"
        var reminderTime = "08:00"
        var dayReset = "04:00"
        var weekStart = "mon"
        var overdueTime: String? = "09:00"
        var newDays = 14

        /** `/config.js` fails from now on: what the app shows must then come from the answer to the change itself. */
        var configDown = false

        fun settings() = """{"timeZone":"$timeZone","reminderTime":"$reminderTime","overdueTime":${overdueTime?.let { "\"$it\"" } ?: "null"},"dayReset":"$dayReset",""" +
            """"weekStart":"$weekStart","defaultLocale":"en","fallbackWebhook":null,"driveMode":"ask","tickmanager":true,"reviewNewDays":$newDays,"reviewSeenDays":30,"celebration":"on"}"""

        fun config() = """export default {"timeZone":"$timeZone","reminderTime":"$reminderTime","dayReset":"$dayReset","weekStart":"$weekStart",""" +
            """"userId":"u1","userName":"Sam","reviewNewDays":$newDays,"reviewSeenDays":30};"""
    }

    private val app = Rig.ACCOUNT.copy(kind = Account.KIND_APP)

    private fun rig(account: Account = app, flag: Boolean = true, server: Server = Server()) = Rig(account).also { rig ->
        runBlocking {
            rig.server.config = if (flag) """{"vapidPublicKey":"x","webLogin":true,"appSettings":true}""" else """{"vapidPublicKey":"x","webLogin":true}"""
            rig.server.intercept = { r ->
                when (r.line()) {
                    "GET /api/settings" -> json(server.settings())
                    "PATCH /api/settings" -> {
                        val body = TickBody.of(r.body)
                        body["timeZone"]?.let { server.timeZone = it.content }
                        body["reminderTime"]?.let { server.reminderTime = it.content }
                        body["dayReset"]?.let { server.dayReset = it.content }
                        body["weekStart"]?.let { server.weekStart = it.content }
                        if ("overdueTime" in body) server.overdueTime = body["overdueTime"]?.takeIf { it !is JsonNull }?.content
                        json(server.settings())
                    }
                    "GET /config.js" -> if (server.configDown) refusal(500, "err.server") else json(server.config())
                    else -> null
                }
            }
            rig.repo.refresh()
            rig.transport.clear()
        }
    }

    private object TickBody {
        fun of(body: String?): Map<String, JsonPrimitive> =
            (nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(body ?: "{}") as kotlinx.serialization.json.JsonObject).mapValues { it.value as JsonPrimitive }
    }

    // ---------- may the app change them ----------

    @Test fun `a Tick that says so lets the app's own key change settings, an older login must log in again, an older Tick only takes them from the web app`() {
        val yes = """{"appSettings":true}"""
        assertEquals(SettingsAccess.OK, AccountSettings.access(app = true, config = yes))
        assertEquals(SettingsAccess.NEEDS_LOGIN, AccountSettings.access(app = false, config = yes))
        assertEquals(SettingsAccess.WEB_ONLY, AccountSettings.access(app = true, config = """{"webLogin":true}"""))
        assertEquals(SettingsAccess.WEB_ONLY, AccountSettings.access(app = false, config = """{"appSettings":false}"""))
        // Until the server answered nothing is held against it.
        assertEquals(SettingsAccess.OK, AccountSettings.access(app = true, config = null))
        assertEquals(SettingsAccess.NEEDS_LOGIN, AccountSettings.access(app = false, config = "not json"))
    }

    @Test fun `a row is open, or says why not - and no connection only matters when the rest is in order`() {
        assertEquals(SettingsGate.OPEN, SettingsGate.of(SettingsAccess.OK, reachable = true))
        assertEquals(SettingsGate.OFFLINE, SettingsGate.of(SettingsAccess.OK, reachable = false))
        assertEquals(SettingsGate.NEEDS_LOGIN, SettingsGate.of(SettingsAccess.NEEDS_LOGIN, reachable = false))
        assertEquals(SettingsGate.WEB_ONLY, SettingsGate.of(SettingsAccess.WEB_ONLY, reachable = true))
    }

    @Test fun `the login tells whether it is the app's own key, and that follows a logout`() = runBlocking {
        val rig = rig()
        assertTrue(rig.repo.appLogin.value)
        assertEquals(SettingsAccess.OK, rig.repo.settings.access.first())
        assertEquals(SettingsGate.OPEN, rig.repo.settings.gate.first())
        rig.repo.logout(agreed = 99)
        assertFalse(rig.repo.appLogin.value)

        val old = rig(account = Rig.ACCOUNT)
        assertFalse(old.repo.appLogin.value)
        assertEquals(SettingsAccess.NEEDS_LOGIN, old.repo.settings.access.first())
        assertEquals(SettingsGate.NEEDS_LOGIN, old.repo.settings.gate.first())

        val olderTick = rig(flag = false)
        assertEquals(SettingsAccess.WEB_ONLY, olderTick.repo.settings.access.first())
    }

    // ---------- reading ----------

    @Test fun `the settings are read from the stored config, and the overdue reminder from the server's last answer`() {
        assertEquals(AccountPrefs(), AccountSettings.read(null, null, null))
        assertEquals(AccountPrefs(), AccountSettings.read("not json", "not json", "o"))
        assertEquals(LocalTime.of(9, 0), AccountPrefs().overdueTime)
        val web = """{"timeZone":"Europe/Amsterdam","reminderTime":"07:30","dayReset":"05:15","weekStart":"sun"}"""
        val prefs = AccountSettings.read(web, null, "o")
        assertEquals(AccountPrefs("Europe/Amsterdam", LocalTime.of(7, 30), LocalTime.of(5, 15), WeekStart.SUN, LocalTime.of(9, 0)), prefs)

        fun kept(owner: String, overdue: String) = """{"owner":"$owner","answer":{"timeZone":"Asia/Tokyo","reminderTime":"10:00","overdueTime":$overdue}}"""
        // The stored config wins where both say something: it is what the sync keeps fresh.
        assertEquals(prefs.copy(overdueTime = LocalTime.of(18, 45), overdueKnown = true), AccountSettings.read(web, kept("o", "\"18:45\""), "o"))
        assertEquals("off", null, AccountSettings.read(web, kept("o", "null"), "o").overdueTime)
        assertEquals("nonsense is the default", LocalTime.of(9, 0), AccountSettings.read(web, kept("o", "\"25:99\""), "o").overdueTime)
        // Without a stored config the answer is all there is.
        assertEquals(AccountPrefs("Asia/Tokyo", LocalTime.of(10, 0), overdueTime = LocalTime.of(18, 45), overdueKnown = true), AccountSettings.read(null, kept("o", "\"18:45\""), "o"))
        // An answer of another account is nobody's here.
        assertEquals(prefs, AccountSettings.read(web, kept("other", "null"), "o"))
        assertEquals(prefs, AccountSettings.read(web, kept("o", "null"), null))
    }

    @Test fun `a time goes to the server as hours and minutes`() {
        assertEquals("07:05", AccountSettings.hhmm(LocalTime.of(7, 5)))
        assertEquals("00:00", AccountSettings.hhmm(LocalTime.MIDNIGHT))
        assertEquals("23:59", AccountSettings.hhmm(LocalTime.of(23, 59, 30)))
    }

    @Test fun `loading asks the server once for two blocks, and brings what the config does not have`() = runBlocking {
        val server = Server().apply { overdueTime = "07:15" }
        val rig = rig(server = server)
        assertEquals("the default until the server said", LocalTime.of(9, 0), rig.repo.settings.prefs.first().overdueTime)
        assertFalse("and it says that it is only that", rig.repo.settings.prefs.first().overdueKnown)
        assertEquals(Online.Ok(1), rig.repo.settings.load())
        assertTrue(rig.repo.settings.prefs.first().overdueKnown)
        assertEquals(Online.Ok(), rig.repo.settings.load())
        assertEquals(listOf("GET /api/settings"), rig.transport.lines())
        assertEquals(LocalTime.of(7, 15), rig.repo.settings.prefs.first().overdueTime)
        // A while later the block asks again: it may have been changed somewhere else.
        server.overdueTime = null
        rig.now += 6_000
        assertEquals(Online.Ok(1), rig.repo.settings.load())
        assertNull(rig.repo.settings.prefs.first().overdueTime)
    }

    @Test fun `loading takes over what was changed somewhere else, for the whole app at once`() = runBlocking {
        val server = Server()
        val rig = rig(server = server)
        assertEquals(WeekStart.MON, rig.repo.dayPrefs.first().weekStart)
        server.weekStart = "sun"
        server.reminderTime = "06:45"
        server.timeZone = "America/New_York"
        server.newDays = 21
        server.configDown = true
        assertEquals(Online.Ok(1), rig.repo.settings.load())
        assertEquals(WeekStart.SUN, rig.repo.dayPrefs.first().weekStart)
        assertEquals(LocalTime.of(6, 45), rig.repo.dayPrefs.first().defaultTime)
        assertEquals(21, rig.repo.review.settings.first().review.newDays)
        assertEquals(ZoneId.of("America/New_York"), rig.repo.timeZone.first())
        assertEquals("the changes made on this phone count in the new zone too", ZoneId.of("America/New_York"), rig.engine.timeZone)
        assertEquals("who is logged in stays in the stored config", "Sam", rig.repo.userName.first())
    }

    @Test fun `without a connection the phone keeps what it had and says the server could not be asked`() = runBlocking {
        val rig = rig()
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.settings.load())
        assertFalse(rig.repo.settings.reachable.value)
        assertEquals(SettingsGate.OFFLINE, rig.repo.settings.gate.first())
        assertEquals(LocalTime.of(8, 0), rig.repo.settings.prefs.first().reminderTime)
        // Back online: the next time a block asks, the rows open again (no waiting for "a while later").
        rig.server.offline = false
        assertEquals(Online.Ok(1), rig.repo.settings.load())
        assertTrue(rig.repo.settings.reachable.value)
        assertEquals(SettingsGate.OPEN, rig.repo.settings.gate.first())
    }

    @Test fun `a server that fails leaves the rows closed too`() = runBlocking {
        val rig = rig()
        val was = rig.server.intercept
        rig.server.intercept = { r -> if (r.line() == "GET /api/settings") refusal(500, "err.server", "Broken") else was(r) }
        assertEquals(Online.Refused("err.server", "Broken"), rig.repo.settings.load())
        assertFalse(rig.repo.settings.reachable.value)
    }

    // ---------- changing ----------

    @Test fun `a change is one request, shows at once everywhere and is fetched again`() = runBlocking {
        val server = Server()
        val rig = rig(server = server)
        assertEquals(Online.Ok(1), rig.repo.settings.setReminderTime(LocalTime.of(7, 30)))
        assertEquals("""{"reminderTime":"07:30"}""", rig.transport.requests.single { it.method == "PATCH" }.body)
        assertEquals(listOf("PATCH /api/settings", "GET /api/config", "GET /config.js"), rig.transport.lines().take(3).let { listOf(it[0]) + it.drop(1).sorted() })
        assertFalse("the tasks are not fetched for it", rig.transport.lines().any { it.startsWith("GET /api/tasks") })
        assertEquals(LocalTime.of(7, 30), rig.repo.settings.prefs.first().reminderTime)
        assertEquals("a date without a time gets it", LocalTime.of(7, 30), rig.repo.dayPrefs.first().defaultTime)
        assertEquals("and so does Tidy up", LocalTime.of(7, 30), rig.repo.review.settings.first().reminderTime)
    }

    @Test fun `what the app shows comes from the answer to the change itself, not from the fetch after it`() = runBlocking {
        val server = Server().apply { configDown = false }
        val rig = rig(server = server)
        server.configDown = true
        assertEquals(Online.Ok(1), rig.repo.settings.setWeekStart(WeekStart.SUN))
        assertEquals("""{"weekStart":"sun"}""", rig.transport.requests.single { it.method == "PATCH" }.body)
        assertEquals(WeekStart.SUN, rig.repo.dayPrefs.first().weekStart)
        assertEquals(WeekStart.SUN, rig.repo.review.settings.first().weekStart)
        assertEquals(Online.Ok(1), rig.repo.settings.setDayReset(LocalTime.of(5, 30)))
        assertEquals(LocalTime.of(5, 30), rig.repo.settings.prefs.first().dayReset)
        assertEquals("05:30", server.dayReset)
    }

    /** A phone with older time zone rules: the server takes a zone it never heard of. One clock everywhere, the phone's own. */
    @Test fun `a zone this phone does not know leaves no other zone behind`() = runBlocking {
        val phone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo"))
        try {
            val tokyo = ZoneId.of("Asia/Tokyo")
            // Through the sync: another device chose it.
            val server = Server()
            val rig = rig(server = server)
            assertEquals(ZoneId.of("Europe/Amsterdam"), rig.repo.timeZone.first())
            server.timeZone = "Mars/Olympus"
            rig.repo.refresh()
            assertEquals(tokyo, rig.engine.timeZone)
            assertEquals("the lists, the calendar and the pickers count as the changes do", tokyo, rig.repo.timeZone.first())
            rig.engine.loadSettings() // another start of the app
            assertEquals(tokyo, rig.engine.timeZone)
            assertEquals("Settings shows what the server has", "Mars/Olympus", rig.repo.settings.prefs.first().timeZone)
            server.timeZone = "Europe/Amsterdam"
            rig.repo.refresh()
            assertEquals(ZoneId.of("Europe/Amsterdam"), rig.repo.timeZone.first())

            // Through an answer of the settings themselves.
            rig.repo.settings.setTimeZone("Mars/Olympus")
            assertEquals(tokyo, rig.engine.timeZone)
            assertEquals(tokyo, rig.repo.timeZone.first())
        } finally {
            java.util.TimeZone.setDefault(phone)
        }
    }

    /** What the server accepts (`Intl.DateTimeFormat`) is more than java.time takes: capitals aside, and the old short names. */
    @Test fun `a zone the server writes in another way is known`() = runBlocking {
        val server = Server()
        val rig = rig(server = server)
        for ((theirs, here) in listOf("europe/amsterdam" to "Europe/Amsterdam", "PST" to "America/Los_Angeles", "+0200" to "+02:00")) {
            server.timeZone = theirs
            rig.repo.refresh()
            assertEquals(theirs, ZoneId.of(here), rig.repo.timeZone.first())
            assertEquals(theirs, ZoneId.of(here), rig.engine.timeZone)
        }
    }

    @Test fun `another time zone counts at once, and the tasks the server moved are fetched`() = runBlocking {
        val rig = rig()
        assertEquals(ZoneId.of("Europe/Amsterdam"), rig.repo.timeZone.first())
        assertEquals(Online.Ok(1), rig.repo.settings.setTimeZone("Asia/Tokyo"))
        assertEquals("""{"timeZone":"Asia/Tokyo"}""", rig.transport.requests.single { it.method == "PATCH" }.body)
        assertEquals("Asia/Tokyo", rig.repo.settings.prefs.first().timeZone)
        assertEquals(ZoneId.of("Asia/Tokyo"), rig.repo.timeZone.first())
        assertEquals(ZoneId.of("Asia/Tokyo"), rig.engine.timeZone)
        assertEquals("Asia/Tokyo", rig.store.read { it.meta(Meta.ZONE) })
        val after = rig.transport.lines().dropWhile { it != "PATCH /api/settings" }
        assertTrue("the open tasks again: $after", "GET /api/tasks" in after)
    }

    @Test fun `the overdue reminder goes off with null and on with a time`() = runBlocking {
        val server = Server()
        val rig = rig(server = server)
        assertEquals(Online.Ok(1), rig.repo.settings.setOverdueTime(null))
        assertEquals("""{"overdueTime":null}""", rig.transport.requests.single { it.method == "PATCH" }.body)
        assertNull(server.overdueTime)
        assertNull(rig.repo.settings.prefs.first().overdueTime)
        rig.transport.clear()
        assertEquals(Online.Ok(1), rig.repo.settings.setOverdueTime(LocalTime.of(18, 5)))
        assertEquals("""{"overdueTime":"18:05"}""", rig.transport.requests.single { it.method == "PATCH" }.body)
        assertEquals(LocalTime.of(18, 5), rig.repo.settings.prefs.first().overdueTime)
    }

    @Test fun `a refused change leaves everything as it was, and so does one without a connection - nothing waits`() = runBlocking {
        val rig = rig()
        val was = rig.server.intercept
        rig.server.intercept = { r -> if (r.line() == "PATCH /api/settings") refusal(403, "err.forbidden", "Not allowed with this sign-in") else was(r) }
        assertEquals(Online.Refused("err.forbidden", "Not allowed with this sign-in"), rig.repo.settings.setReminderTime(LocalTime.of(7, 30)))
        assertEquals(LocalTime.of(8, 0), rig.repo.settings.prefs.first().reminderTime)
        assertEquals(LocalTime.of(8, 0), rig.repo.dayPrefs.first().defaultTime)
        assertTrue("the server was reached: the rows stay open", rig.repo.settings.reachable.value)
        assertEquals(listOf("PATCH /api/settings"), rig.transport.lines())

        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.settings.setTimeZone("Asia/Tokyo"))
        assertEquals(ZoneId.of("Europe/Amsterdam"), rig.repo.timeZone.first())
        assertFalse(rig.repo.settings.reachable.value)
        assertEquals(0, rig.state().waiting)
    }

    /** Every request is answered with [answer] for the login that asks, after [meanwhile]. */
    private class Answers(private val sessions: Sessions, private val answer: () -> String, private val meanwhile: suspend () -> Unit = {}) : OnlineCall {
        override suspend fun invoke(method: String, path: String, body: JsonObject?, done: suspend SessionMark.(ApiResult.Ok) -> Int): Online = work { mark ->
            meanwhile()
            Online.Ok(done(mark, ApiResult.Ok(200, answer())))
        }

        override suspend fun <T> work(block: suspend (SessionMark) -> T): T = sessions.work(block)
    }

    @Test fun `an answer that arrives after another account logged in is not kept`() = runBlocking {
        val store = MemoryStore()
        val web = """{"weekStart":"mon","userId":"u1"}"""
        store.write { it.setMeta(Meta.OWNER, "one"); it.setMeta(Meta.WEB_CONFIG, web) }
        var adopted = 0
        var switch = true
        val sessions = Sessions(MemoryAccountStore(app))
        val settings = AccountSettings(
            store, Dispatchers.Unconfined, clock = { 0L },
            online = Answers(sessions, { Server().apply { weekStart = "sun" }.settings() }) {
                // While the request is on its way, the phone becomes somebody else's.
                if (switch) {
                    sessions.end(mayReturn = false)
                    store.write { it.setMeta(Meta.OWNER, "two") }
                    sessions.begin(app.copy(token = "tick_two", userId = "u2"))
                }
            },
            appLogin = flowOf(true), adopted = { adopted++ }, renew = { }, sessions = sessions,
        )
        settings.setWeekStart(WeekStart.SUN)
        assertEquals("not written into the other account's config", web, store.read { it.meta(Meta.WEB_CONFIG) })
        assertNull(store.read { it.meta(AccountSettings.KEY) })
        assertEquals(0, adopted)

        // The same answer for the account that asked is taken over, and who keeps a copy in memory hears of it.
        switch = false
        settings.setWeekStart(WeekStart.SUN)
        assertEquals("sun", WebConfig.parse(store.read { it.meta(Meta.WEB_CONFIG) }.orEmpty())?.text("weekStart"))
        assertEquals("what the config knows of who is logged in stays", "u1", WebConfig.parse(store.read { it.meta(Meta.WEB_CONFIG) }.orEmpty())?.text("userId"))
        assertEquals(1, adopted)
        assertEquals("Europe/Amsterdam", store.read { it.meta(Meta.ZONE) })
    }

    @Test fun `without a stored config an answer is kept, but no config is made up from it`() = runBlocking {
        val store = MemoryStore()
        val sessions = Sessions(MemoryAccountStore(app))
        store.write { it.setMeta(Meta.OWNER, Owner.of(app)) }
        val settings = AccountSettings(
            store, Dispatchers.Unconfined, clock = { 0L },
            online = Answers(sessions, { Server().apply { overdueTime = null }.settings() }),
            appLogin = flowOf(true), adopted = { }, renew = { }, sessions = sessions,
        )
        assertEquals(Online.Ok(1), settings.load())
        assertNull("the sync brings the config, with who is logged in", store.read { it.meta(Meta.WEB_CONFIG) })
        assertNull(store.read { it.meta(Meta.ZONE) })
        assertNull(settings.prefs.first().overdueTime)
        assertEquals("Europe/Amsterdam", settings.prefs.first().timeZone)
    }

    @Test fun `the kept answer is of the account that asked`() = runBlocking {
        val rig = rig(server = Server().apply { overdueTime = null })
        rig.repo.settings.load()
        assertNull(rig.repo.settings.prefs.first().overdueTime)
        val kept = rig.store.read { it.meta(AccountSettings.KEY) }!!
        assertTrue(kept, Owner.of(app) in kept)
        // Another account on this phone starts from the default again.
        rig.store.write { it.setMeta(Meta.OWNER, Owner.of(app.copy(userId = "u2"))) }
        assertEquals(LocalTime.of(9, 0), rig.repo.settings.prefs.first().overdueTime)
    }
}
