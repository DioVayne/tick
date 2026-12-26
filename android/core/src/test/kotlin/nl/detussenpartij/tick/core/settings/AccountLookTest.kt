package nl.detussenpartij.tick.core.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.data.Online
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
import java.time.LocalTime

/**
 * The settings of the account that are about the look and about what the app does, changed from the app with its own
 * key (Q-95, milestone 6D): the celebration, driving mode, the Tickmanager, "What's new" seen, and the day reset as
 * the rest of the app reads it.
 *
 * What the server allows is in test/app-instellingen.test.ts (the app's key may `PATCH /api/settings`),
 * test/feestje.test.ts (`celebration`), test/rijmodus.test.ts (`driveMode`), test/tickmanager-api.test.ts (`tickmanager`),
 * test/whatsnew.test.ts (`newsSeen`) and test/lapse.test.ts (`dayReset`); the small server below answers as those say.
 */
class AccountLookTest {
    private class Server {
        var celebration = "confetti"
        var driveMode = true
        var tickmanager = true
        var dayReset = "04:00"

        /** What the account saw; null: never opened (then `/config.js` gives the day the account was made). */
        var newsSeen: String? = null
        val created = "2026-10-01"

        fun settings() = """{"timeZone":"Europe/Amsterdam","reminderTime":"08:00","overdueTime":"09:00","dayReset":"$dayReset","weekStart":"mon",""" +
            """"defaultLocale":"en","driveMode":$driveMode,"tickmanager":$tickmanager,"reviewNewDays":14,"reviewSeenDays":30,"celebration":"$celebration",""" +
            """"newsSeen":${newsSeen?.let { "\"$it\"" } ?: "null"}}"""

        fun config() = """export default {"timeZone":"Europe/Amsterdam","reminderTime":"08:00","dayReset":"$dayReset","weekStart":"mon","userId":"u1",""" +
            """"userName":"Sam","driveMode":$driveMode,"tickmanager":$tickmanager,"celebration":"$celebration","newsSeen":"${newsSeen ?: created}"};"""
    }

    private val app = Rig.ACCOUNT.copy(kind = Account.KIND_APP)

    private fun rig(server: Server = Server(), account: Account = app, flag: Boolean = true) = Rig(account).also { rig ->
        runBlocking {
            rig.server.config = if (flag) """{"vapidPublicKey":"x","webLogin":true,"appSettings":true}""" else """{"vapidPublicKey":"x","webLogin":true}"""
            rig.server.intercept = { r ->
                when (r.line()) {
                    "GET /api/settings" -> json(server.settings())
                    "PATCH /api/settings" -> {
                        val body = TickJson.parseToJsonElement(r.body ?: "{}") as JsonObject
                        val day = (body["newsSeen"] as? JsonPrimitive)?.content
                        when {
                            // src/settings-api.ts: a day is YYYY-MM-DD, anything else is refused.
                            day != null && !Regex("""\d{4}-\d{2}-\d{2}""").matches(day) -> refusal(400, "err.invalid_news_seen")
                            else -> {
                                (body["celebration"] as? JsonPrimitive)?.let { server.celebration = it.content }
                                (body["driveMode"] as? JsonPrimitive)?.booleanOrNull?.let { server.driveMode = it }
                                (body["tickmanager"] as? JsonPrimitive)?.booleanOrNull?.let { server.tickmanager = it }
                                (body["dayReset"] as? JsonPrimitive)?.let { server.dayReset = it.content }
                                day?.let { server.newsSeen = it }
                                json(server.settings())
                            }
                        }
                    }
                    "GET /config.js" -> json(server.config())
                    else -> null
                }
            }
            rig.repo.refresh()
            rig.transport.clear()
        }
    }

    private fun Rig.patches() = transport.requests.filter { it.method == "PATCH" }.map { it.body }

    // ---------- the celebration, driving mode, the Tickmanager ----------

    @Test fun `the three are read from the stored config - on and confetti until the server says otherwise`() = runBlocking {
        val plain = rig().repo.settings.prefs.first()
        assertEquals(Celebration.CONFETTI, plain.celebration)
        assertTrue(plain.driveMode)
        assertTrue(plain.tickmanager)
        val set = rig(Server().apply { celebration = "pixel"; driveMode = false; tickmanager = false }).repo.settings.prefs.first()
        assertEquals(Celebration.PIXEL, set.celebration)
        assertFalse(set.driveMode)
        assertFalse(set.tickmanager)
        // A word the app does not know is the confetti, as `celebration()` of public/celebrate.js.
        assertEquals(Celebration.CONFETTI, Celebration.of("hearts"))
        assertEquals(Celebration.CONFETTI, Celebration.of(null))
        assertEquals(listOf("confetti", "animals", "pixel", "off"), Celebration.entries.map { it.key })
    }

    @Test fun `the celebration is one request with the word of the web app, and the party follows at once`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        assertEquals(Online.Ok(1), rig.repo.settings.setCelebration(Celebration.ANIMALS))
        assertEquals(listOf("""{"celebration":"animals"}"""), rig.patches())
        assertEquals("animals", server.celebration)
        assertEquals(Celebration.ANIMALS, rig.repo.settings.prefs.first().celebration)
        assertEquals("what the party itself reads", "animals", rig.repo.celebration.first())
        assertEquals(Online.Ok(1), rig.repo.settings.setCelebration(Celebration.OFF))
        assertEquals("off", rig.repo.celebration.first())
    }

    @Test fun `driving mode off is off for the features at once, and on again brings it back`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        assertTrue(rig.repo.serverConfig.first().flag("driveMode"))
        assertEquals(Online.Ok(1), rig.repo.settings.setDriveMode(false))
        assertEquals(listOf("""{"driveMode":false}"""), rig.patches())
        assertFalse(server.driveMode)
        assertFalse(rig.repo.settings.prefs.first().driveMode)
        assertFalse("the feature reads this", rig.repo.serverConfig.first().flag("driveMode"))
        assertEquals(Online.Ok(1), rig.repo.settings.setDriveMode(true))
        assertTrue(rig.repo.serverConfig.first().flag("driveMode"))
    }

    @Test fun `the Tickmanager off takes its entries away at once`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        assertEquals(Online.Ok(1), rig.repo.settings.setTickmanager(false))
        assertEquals(listOf("""{"tickmanager":false}"""), rig.patches())
        assertFalse(rig.repo.settings.prefs.first().tickmanager)
        assertEquals(false, rig.repo.serverConfig.first().flags["tickmanager"])
        assertEquals(Online.Ok(1), rig.repo.settings.setTickmanager(true))
        assertEquals(true, rig.repo.serverConfig.first().flags["tickmanager"])
    }

    @Test fun `what was changed in the browser comes with the next look`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        server.celebration = "pixel"
        server.driveMode = false
        assertEquals(Online.Ok(1), rig.repo.settings.load())
        val prefs = rig.repo.settings.prefs.first()
        assertEquals(Celebration.PIXEL, prefs.celebration)
        assertFalse(prefs.driveMode)
        assertEquals("pixel", rig.repo.celebration.first())
    }

    @Test fun `a change that is refused or has no connection leaves everything as it was`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.settings.setCelebration(Celebration.PIXEL))
        assertEquals(Online.Offline, rig.repo.settings.setDriveMode(false))
        rig.server.offline = false
        val before = rig.server.intercept
        rig.server.intercept = { r -> if (r.line() == "PATCH /api/settings") refusal(403, "err.forbidden") else before(r) }
        assertTrue(rig.repo.settings.setTickmanager(false) is Online.Refused)
        val prefs = rig.repo.settings.prefs.first()
        assertEquals(Celebration.CONFETTI, prefs.celebration)
        assertTrue(prefs.driveMode)
        assertTrue(prefs.tickmanager)
        assertEquals("nothing waits to be sent later", 0, rig.state().waiting)
    }

    // ---------- when does a task expire ----------

    @Test fun `the day reset of the account is what a waiting task lapses by, and a change counts at once`() = runBlocking {
        val server = Server().apply { dayReset = "06:30" }
        val rig = rig(server)
        assertEquals("public/condall.js reads CONFIG.dayReset the same way", LocalTime.of(6, 30), rig.repo.conditions.dayReset.first())
        assertEquals(Online.Ok(1), rig.repo.settings.setDayReset(LocalTime.of(3, 0)))
        assertEquals(LocalTime.of(3, 0), rig.repo.conditions.dayReset.first())
        assertEquals(LocalTime.of(3, 0), rig.repo.settings.prefs.first().dayReset)
    }

    // ---------- What's new, seen ----------

    @Test fun `the day the account saw the news comes with the config - for a new account the day it was made`() = runBlocking {
        assertEquals("2026-10-01", rig().repo.settings.newsSeen.first())
        assertEquals("2026-12-20", rig(Server().apply { newsSeen = "2026-12-20" }).repo.settings.newsSeen.first())
        assertNull("nobody logged in: not known", Rig(null).repo.settings.newsSeen.first())
    }

    @Test fun `seen on this phone goes to the account as the day, once`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        assertEquals(Online.Ok(1), rig.repo.settings.setNewsSeen("2026-12-24"))
        assertEquals(listOf("""{"newsSeen":"2026-12-24"}"""), rig.patches())
        assertEquals("2026-12-24", server.newsSeen)
        assertEquals("the app knows at once", "2026-12-24", rig.repo.settings.newsSeen.first())
        rig.transport.clear()
        assertEquals("the same day again: nothing to tell", Online.Ok(0), rig.repo.settings.setNewsSeen("2026-12-24"))
        assertEquals("an older day is never sent", Online.Ok(0), rig.repo.settings.setNewsSeen("2026-11-01"))
        assertEquals(emptyList<String>(), rig.transport.lines())
        assertTrue("not a day: not sent", rig.repo.settings.setNewsSeen("yesterday") is Online.Refused)
        assertEquals(emptyList<String>(), rig.transport.lines())
    }

    @Test fun `an answer without a day does not take the day away, and never sets it back`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        // `GET /api/settings` says null for an account that never opened the news; `/config.js` gave the day it was made.
        assertEquals(Online.Ok(1), rig.repo.settings.load())
        assertEquals("2026-10-01", rig.repo.settings.newsSeen.first())
        assertEquals(Online.Ok(1), rig.repo.settings.setNewsSeen("2026-12-24"))
        // Another setting is changed while the server still answers with an older day (a slow copy): the newer stays.
        server.newsSeen = "2026-12-01"
        val before = rig.server.intercept
        rig.server.intercept = { r -> if (r.line() == "GET /config.js") refusal(500, "err.server") else before(r) }
        assertEquals(Online.Ok(1), rig.repo.settings.setCelebration(Celebration.PIXEL))
        assertEquals("2026-12-24", rig.repo.settings.newsSeen.first())
    }

    @Test fun `the hook of What's new tells the account, and only where the app may change settings`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        val news = AccountNews(rig.repo.settings, rig.sessions, CoroutineScope(Dispatchers.Unconfined))
        assertEquals("2026-10-01", news.seen.first())
        news.mark("2026-12-24")
        assertEquals("2026-12-24", server.newsSeen)
        assertEquals("2026-12-24", news.seen.first())

        // An older login (a pasted key): the server would refuse, so it is not asked.
        val old = rig(Server(), account = Rig.ACCOUNT)
        AccountNews(old.repo.settings, old.sessions, CoroutineScope(Dispatchers.Unconfined)).mark("2026-12-24")
        assertEquals(emptyList<String?>(), old.patches())
        // A Tick that takes settings from the browser only: the same.
        val web = rig(Server(), flag = false)
        AccountNews(web.repo.settings, web.sessions, CoroutineScope(Dispatchers.Unconfined)).mark("2026-12-24")
        assertEquals(emptyList<String?>(), web.patches())
    }

    @Test fun `without a connection the day waits and goes with the next round - a refusal is not tried again`() = runBlocking {
        val server = Server()
        val rig = rig(server)
        val news = AccountNews(rig.repo.settings, rig.sessions, CoroutineScope(Dispatchers.Unconfined))
        rig.server.offline = true
        news.mark("2026-12-20")
        news.mark("2026-12-24")
        assertNull(server.newsSeen)
        assertEquals("both were tried, in vain", 2, rig.patches().size)
        rig.transport.clear()
        rig.server.offline = false
        news.retry()
        assertEquals("the newest of what waited", "2026-12-24", server.newsSeen)
        assertEquals(1, rig.patches().size)
        news.retry()
        assertEquals("nothing waits any more", 1, rig.patches().size)

        val before = rig.server.intercept
        rig.server.intercept = { r -> if (r.line() == "PATCH /api/settings") refusal(403, "err.forbidden") else before(r) }
        news.mark("2026-12-25")
        news.retry()
        assertEquals("asked once", 2, rig.patches().size)
    }
}
