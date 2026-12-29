package nl.detussenpartij.tick.core.attachments

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.JvmTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Attachments against a real Tick server, with the app's real transport: a file goes up as it is read and comes back
 * the same, the server's own "too big" arrives with its number although the server answers before it has read the
 * file, and a delete works twice. Skipped unless the environment says where the server is, as `ServerSmokeTest`:
 * `TICK_SMOKE_BASE`, `TICK_SMOKE_EMAIL`, `TICK_SMOKE_PASSWORD` (a **local** `wrangler dev` with a bucket `FILES`;
 * never a live Tick). Skipped too when that server keeps no files. It logs in once.
 */
class AttachmentsSmokeTest {
    private val base = System.getenv("TICK_SMOKE_BASE").orEmpty()
    private val email = System.getenv("TICK_SMOKE_EMAIL").orEmpty()
    private val password = System.getenv("TICK_SMOKE_PASSWORD").orEmpty()

    private val api = Api(JvmTransport())
    private val accounts = MemoryAccountStore()
    private val sessions = Sessions(accounts)
    private val store = MemoryStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engine = SyncEngine(api, sessions, store)
    private val repo = TickRepository(sessions, store, engine, Login(api, Login.deviceName("Attachments smoke test")), scope)

    @Test fun `upload, download, too big, delete - with the key of the app`() = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        val dir = Files.createTempDirectory("tick-att-smoke").toFile()
        try {
            val login = repo.loginWithPassword(base, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            assertEquals(SyncResult.Ok, repo.refresh())
            val account = accounts.load()!!
            val config = (api.call(account.base, "GET", "/config.js", auth = Auth.Key(account.token)) as ApiResult.Ok).body
            assumeTrue("this server keeps no files (no FILES bucket)", "\"attachments\":true" in config)
            val att = repo.attachments
            val maxMb = att.maxUploadMb()

            val id = repo.addTask("Attachments smoke ${System.currentTimeMillis()}")!!
            assertEquals("the new task is on the server", SyncResult.Ok, repo.refresh())

            // --- up: 300 kB, so the progress comes in steps ---
            val bytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
            val file = File(dir, "up.bin").also { it.writeBytes(bytes) }
            val heard = ArrayList<Float>()
            val up = att.upload(id, file, "garden plan (1).bin", "application/octet-stream") { heard += it }
            assertTrue("upload: $up", up is AttachResult.Ok)
            val made = (up as AttachResult.Ok).attachment!!
            assertEquals("garden plan (1).bin", made.name)
            assertEquals(300_000L, made.size)
            assertEquals(account.userId, made.userId)
            assertTrue("progress in steps up to the end: $heard", heard.size > 2 && heard.last() == 1f && heard == heard.sorted())
            assertEquals(listOf(made.id), Attachment.of(repo.task(id)!!).map { it.id })
            att.refresh()
            assertEquals("the server lists it on the task", listOf(made.id), Attachment.of(repo.task(id)!!).map { it.id })

            // --- down ---
            val got = File(dir, "cache/${made.id}/down.bin")
            assertEquals(AttachResult.Ok(), att.download(made.id, got))
            assertTrue("the same bytes came back", bytes.contentEquals(got.readBytes()))

            // --- too big: the server says so from the length alone, before the file has gone ---
            val big = File(dir, "big.bin").also { f -> f.outputStream().use { out -> repeat(maxMb) { out.write(ByteArray(1024 * 1024)) }; out.write(ByteArray(10)) } }
            val refused = att.upload(id, big, "big.bin", "application/octet-stream")
            assertTrue("too big: $refused", refused is AttachResult.Refused)
            assertEquals(413, (refused as AttachResult.Refused).status)
            assertEquals("err.file_too_big", refused.error.key)
            assertEquals(maxMb.toString(), refused.error.vars["max"])

            // --- a file that is not there ---
            val none = File(dir, "cache/none/none.bin")
            assertEquals("err.not_found", (att.download("00000000-0000-4000-8000-00000000dead", none) as AttachResult.Refused).error.key)
            assertFalse(none.exists())

            // --- delete, twice ---
            assertEquals(AttachResult.Ok(), att.delete(id, made.id))
            assertEquals(emptyList<Attachment>(), Attachment.of(repo.task(id)!!))
            assertEquals("already gone counts as deleted", AttachResult.Ok(), att.delete(id, made.id))
            att.refresh()
            assertEquals(emptyList<Attachment>(), Attachment.of(repo.task(id)!!))

            repo.deleteTask(id)
            assertEquals(SyncResult.Ok, repo.refresh())
        } finally {
            dir.deleteRecursively()
            scope.cancel()
        }
    }
}
