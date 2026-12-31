package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the app learns that this Tick has the map without a login (`openMap` in `GET /api/hello`), and what follows from it. */
class OpenMapKnownTest {
    private val hello = "GET /api/hello"
    private val appAccount = Account("https://tick.test", "tick_test", "u1", Account.KIND_APP)

    /** What the Tick says in `GET /api/hello`; null: that request fails. */
    private var says: HttpResponse? = json("""{"app":"tick","openMap":true}""")

    private fun rig(account: Account = Rig.ACCOUNT, webLogin: Boolean? = true) = Rig(account = account).also { rig ->
        rig.server.config = when (webLogin) {
            null -> """{"vapidPublicKey":"x"}"""
            else -> """{"vapidPublicKey":"x","webLogin":$webLogin}"""
        }
        rig.server.intercept = { r -> if (r.line() == hello) says ?: HttpResponse(500, "") else null }
    }

    private fun Rig.asked() = transport.lines().count { it == hello }
    private suspend fun Rig.access() = repo.mapAccess.first()

    // ---------- who has a map ----------

    @Test fun `with the map without a login everybody has a map, whatever the login and the Tick`() {
        for (app in listOf(true, false)) for (offered in listOf(null, true, false)) assertEquals("$app $offered", MapAccess.YES, MapAccess.of(app, offered, open = true))
        for (app in listOf(true, false)) {
            assertEquals(MapAccess.UNKNOWN, MapAccess.of(app, null, open = false))
            assertEquals(MapAccess.NEVER, MapAccess.of(app, false, open = false))
        }
        assertEquals(MapAccess.YES, MapAccess.of(app = true, offered = true, open = false))
        assertEquals(MapAccess.NEEDS_LOGIN, MapAccess.of(app = false, offered = true, open = false))
    }

    @Test fun `after a round it is known, for every kind of login`() = runBlocking {
        for (account in listOf(Rig.ACCOUNT, appAccount)) for (webLogin in listOf(true, false, null)) {
            val rig = rig(account, webLogin)
            rig.repo.load()
            assertEquals(MapAccess.UNKNOWN, rig.access())
            rig.engine.sync(Parts.ALL)
            assertEquals("${account.kind} $webLogin", MapAccess.YES, rig.access())
            assertTrue(rig.repo.openMap.first())
        }
    }

    @Test fun `a Tick that does not say it stays as it was`() = runBlocking {
        for (answer in listOf("""{"app":"tick"}""", """{"app":"tick","openMap":false}""", """{"app":"tick","openMap":"true"}""", """{"app":"tick","openMap":null}""")) {
            says = json(answer)
            for ((account, webLogin, want) in listOf(
                Triple(Rig.ACCOUNT, true, MapAccess.NEEDS_LOGIN), Triple(appAccount, true, MapAccess.YES),
                Triple(Rig.ACCOUNT, null, MapAccess.NEVER), Triple(appAccount, false, MapAccess.NEVER),
            )) {
                val rig = rig(account, webLogin)
                rig.repo.refresh()
                assertEquals("$answer ${account.kind} $webLogin", want, rig.access())
                assertFalse(rig.repo.openMap.first())
            }
        }
    }

    // ---------- when it is asked ----------

    @Test fun `once the Tick has it, it is not asked again, and it counts without a connection`() = runBlocking {
        val rig = rig()
        rig.engine.sync(Parts.ALL)
        assertEquals(1, rig.asked())
        rig.now += SyncEngine.CONFIG_EVERY_MS
        rig.engine.sync(Parts.ALL)
        rig.repo.refresh()
        assertEquals(1, rig.asked())
        rig.server.offline = true
        rig.repo.refresh()
        assertEquals(MapAccess.YES, rig.access())
    }

    @Test fun `a Tick that gets it later is found out with the settings, once an hour, not by every round`() = runBlocking {
        says = json("""{"app":"tick"}""")
        val rig = rig()
        rig.engine.sync(Parts.ALL)
        rig.engine.sync(Parts.ALL)
        rig.now += SyncEngine.CONFIG_EVERY_MS
        rig.engine.sync(Parts.TASKS)
        assertEquals("nobody looks at a map in the background", 1, rig.asked())
        says = json("""{"app":"tick","openMap":true}""")
        rig.engine.sync(Parts.ALL)
        assertEquals(2, rig.asked())
        assertEquals(MapAccess.YES, rig.access())
    }

    /** The settings of the app before this change are there and fresh: the first round of the new one asks all the same. */
    @Test fun `an app that was just updated does not wait an hour`() = runBlocking {
        val rig = rig()
        rig.engine.sync(Parts.ALL)
        rig.store.write { it.setMeta(Meta.OPEN_MAP, null) }
        assertEquals(MapAccess.NEEDS_LOGIN, rig.access())
        rig.transport.clear()
        rig.engine.sync(Parts.ALL)
        assertEquals(1, rig.asked())
        assertFalse("the settings themselves are not fetched for it", "GET /api/config" in rig.transport.lines())
        assertEquals(MapAccess.YES, rig.access())
    }

    @Test fun `no answer, or one that is not of a Tick, changes nothing`() = runBlocking {
        for (nothing in listOf(null, json("""{"hello":"wifi"}"""), HttpResponse(200, "<html>log in to the wifi</html>"), json("""{"app":"other","openMap":true}"""))) {
            says = nothing
            val rig = rig()
            rig.repo.refresh()
            assertNull(rig.store.read { it.meta(Meta.OPEN_MAP) })
            assertEquals("the round itself went well", rig.now, rig.state().lastSync)
            assertEquals(MapAccess.NEEDS_LOGIN, rig.access())
            says = json("""{"app":"tick","openMap":true}""")
            rig.engine.sync(Parts.ALL)
            says = nothing
            rig.repo.refresh()
            assertEquals(MapAccess.YES, rig.access())
        }
    }

    // ---------- the page is gone ----------

    @Test fun `a page that is not there makes the app ask again, and a Tick that has none is as before`() = runBlocking {
        for ((account, after) in listOf(Rig.ACCOUNT to MapAccess.NEEDS_LOGIN, appAccount to MapAccess.YES)) {
            says = json("""{"app":"tick","openMap":true}""")
            val rig = rig(account)
            rig.repo.refresh()
            assertFalse("the Tick says it is there", rig.repo.openMapMissing())
            assertTrue(rig.repo.openMap.first())
            says = null
            assertFalse("nobody knows", rig.repo.openMapMissing())
            assertTrue(rig.repo.openMap.first())
            says = json("""{"app":"tick"}""")
            assertTrue(rig.repo.openMapMissing())
            assertFalse(rig.repo.openMap.first())
            assertEquals(after, rig.access())
            // The server is put forward again.
            says = json("""{"app":"tick","openMap":true}""")
            rig.now += SyncEngine.CONFIG_EVERY_MS
            rig.engine.sync(Parts.ALL)
            assertTrue(rig.repo.openMap.first())
        }
    }

    @Test fun `it belongs to the login, so to its Tick`() = runBlocking {
        val rig = rig()
        rig.repo.refresh()
        rig.repo.logout(agreed = 0)
        assertNull(rig.store.read { it.meta(Meta.OPEN_MAP) })
        assertEquals(MapAccess.UNKNOWN, rig.access())
        // A database that holds what another person had.
        val other = rig()
        other.store.write { it.setMeta(Meta.OWNER, "https://elsewhere.test|u9"); it.setMeta(Meta.OPEN_MAP, "1") }
        says = json("""{"app":"tick"}""")
        other.repo.refresh()
        assertFalse(other.repo.openMap.first())
    }
}
