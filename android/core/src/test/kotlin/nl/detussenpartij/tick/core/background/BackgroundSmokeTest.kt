package nl.detussenpartij.tick.core.background

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.JvmTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/**
 * The background photo against a real Tick server, with the app's real transport: chosen with a session, as the web
 * page does, and shown by the app with its own key, which cannot replace or remove it. Skipped unless the environment
 * says where the server is, as `AttachmentsSmokeTest` (a **local** `wrangler dev` with a bucket `FILES`; never a live
 * Tick). It logs in twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackgroundSmokeTest {
    private val base = System.getenv("TICK_SMOKE_BASE").orEmpty()
    private val email = System.getenv("TICK_SMOKE_EMAIL").orEmpty()
    private val password = System.getenv("TICK_SMOKE_PASSWORD").orEmpty()

    private val transport = JvmTransport()
    private val api = Api(transport)
    private val accounts = MemoryAccountStore()
    private val sessions = Sessions(accounts)
    private val store = MemoryStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repo = TickRepository(sessions, store, SyncEngine(api, sessions, store), Login(api, Login.deviceName("Background smoke test")), scope)

    @Test fun `a photo chosen on the page is in the app, a replaced one follows and a removed one goes`() = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        val root = Files.createTempDirectory("tick-bg-smoke").toFile()
        val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        try {
            val login = repo.loginWithPassword(base, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            val account = accounts.load()!!
            val key = Auth.Key(account.token)
            val config = (api.call(account.base, "GET", "/config.js", auth = key) as ApiResult.Ok).body
            assumeTrue("this server keeps no files (no FILES bucket)", "\"attachments\":true" in config)

            val res = api.call(account.base, "POST", "/login", buildJsonObject { put("email", email); put("password", password) }) as ApiResult.Ok
            val session = Auth.Session(res.headers("set-cookie").firstNotNullOf(Login::sessionCookie))
            fun send(method: String, bytes: ByteArray?, headers: Map<String, String>) =
                transport.send(HttpRequest(method, account.base + "/api/background", headers + ("content-type" to "image/jpeg"), bytes = bytes)).status
            val asPage = mapOf("Cookie" to session.cookie)
            val asApp = mapOf("Authorization" to "Bearer ${account.token}")
            assertEquals(200, send("DELETE", null, asPage))

            repo.background.read = { _, _, _ -> picture }
            suspend fun shown(ok: (BackgroundPhoto.Shown?) -> Boolean) = withTimeout(20_000) { repo.background.shown.first(ok) }
            fun kept() = root.walkTopDown().filter { it.isFile }.toList()
            val watching = scope.launch { repo.background.watch(1080, 2400) { root } }

            // --- none yet ---
            assertEquals(SyncResult.Ok, repo.refresh())
            repo.settings.load(changed = true)
            assertNull(repo.settings.background.first())
            assertEquals(404, (api.call(account.base, "GET", "/api/background", auth = key) as ApiResult.Refused).status)

            // --- chosen, and another one ---
            val first = ByteArray(300_000) { (it * 31 % 251).toByte() }
            assertEquals(200, send("PUT", first, asPage))
            repo.settings.load(changed = true)
            val one = shown { it?.image != null }!!
            assertArrayEquals("the same bytes came", first, kept().single().readBytes())
            val second = ByteArray(1000) { 7 }
            assertEquals(200, send("PUT", second, asPage))
            repo.settings.load(changed = true)
            shown { it?.image != null && it.version != one.version }
            assertArrayEquals(second, withTimeout(20_000) { while (kept().size != 1) kotlinx.coroutines.delay(20); kept().single().readBytes() })

            // --- the app's key only looks ---
            assertEquals(403, send("PUT", first, asApp))
            assertEquals(403, send("DELETE", null, asApp))

            // --- removed ---
            assertEquals(200, send("DELETE", null, asPage))
            repo.settings.load(changed = true)
            shown { it == null }
            withTimeout(20_000) { while (kept().isNotEmpty()) kotlinx.coroutines.delay(20) }
            watching.cancel()
            repo.logout(agreed = 0)
            Unit
        } finally {
            root.deleteRecursively()
            scope.cancel()
        }
    }
}
