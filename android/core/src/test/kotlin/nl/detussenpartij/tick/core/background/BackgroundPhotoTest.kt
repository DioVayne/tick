package nl.detussenpartij.tick.core.background

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/**
 * The photo behind the lists, through the repository, against a small server that answers as src/background.ts does
 * once it lets the app's key read it, and as the servers of before: 403, or 404 on a Tick that keeps no files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackgroundPhotoTest {
    private val root: File = Files.createTempDirectory("tick-bg").toFile()
    private val watching = ArrayList<Job>()

    /** What the server has: the version in the settings, and what it says to somebody who asks for the photo. */
    private var version: String? = "1700000000001"
    private var photo: () -> HttpResponse = { HttpResponse(200, "", mapOf("etag" to listOf("\"a1\""), "content-type" to listOf("image/png"), "cache-control" to listOf("private, no-cache")), PICTURE) }

    @After fun clean() {
        watching.forEach { it.cancel() }
        root.deleteRecursively()
    }

    private fun rig(): Rig = Rig(account = ACCOUNT).also { rig ->
        rig.server.config = """{"appSettings":true}"""
        rig.server.intercept = { r ->
            when {
                r.line() == "GET /api/settings" -> json("""{"timeZone":"Europe/Amsterdam","background":${version?.let { "\"$it\"" }}}""")
                r.method == "GET" && "/api/background" in r.url -> photo()
                else -> null
            }
        }
        rig.repo.background.read = { file, _, _ -> if (file.readBytes().contentEquals(PICTURE)) IMAGE else null }
        runBlocking { rig.repo.load() }
    }

    /** The app's screens are open. */
    private fun Rig.look(): Job = CoroutineScope(Dispatchers.Unconfined).launch { repo.background.watch(1080, 2400) { root } }.also { watching += it }
    private fun Rig.sync() = runBlocking { repo.refresh() }
    private fun Rig.asked(what: String = "/api/background"): List<String> = transport.lines().filter { what in it }
    private val Rig.shown get() = repo.background.shown.value
    private fun files(): List<String> = root.walkTopDown().filter { it.isFile }.map { it.name }.sorted().toList()

    @Test fun `the photo is fetched once with its version and kept on the phone`() {
        val rig = rig()
        rig.look()
        assertNull("nothing before the server said so", rig.shown)
        rig.sync()
        assertEquals("1700000000001", rig.shown!!.version)
        assertSame(IMAGE, rig.shown!!.image)
        assertEquals(listOf("GET /api/background?v=1700000000001"), rig.asked())
        repeat(5) { rig.sync() }
        assertEquals("once, whatever number of rounds", 1, rig.asked().size)
        assertEquals("the settings too", 1, rig.asked("/api/settings").size)
        assertEquals(listOf("1700000000001"), files())
    }

    /** test/background.test.ts: an ETag, and 304 for who sends it back. The app has the version for that and never does. */
    @Test fun `the photo is asked for whole, with the key of the app and nothing else`() {
        val rig = rig()
        rig.look()
        rig.sync()
        val asked = rig.transport.requests.single { "/api/background" in it.url }
        assertEquals("Bearer tick_test", asked.headers["Authorization"])
        assertTrue(asked.headers.keys.toString(), asked.headers.keys.none { it.equals("if-none-match", true) || it.equals("cookie", true) })
        assertTrue("the app never changes it", rig.transport.requests.none { "/api/background" in it.url && it.method != "GET" })
    }

    @Test fun `without a connection it is there from the phone`() {
        val rig = rig()
        rig.look()
        rig.sync()
        val again = Rig(account = ACCOUNT, wrap = { rig.store })
        again.repo.background.read = rig.repo.background.read
        again.server.offline = true
        runBlocking { again.repo.load() }
        again.look()
        assertSame(IMAGE, again.shown!!.image)
        assertEquals(emptyList<String>(), again.asked())
    }

    @Test fun `another photo takes the place of the old one, and a removed one is gone`() {
        val rig = rig()
        rig.look()
        rig.sync()
        version = "1700000000002"
        runBlocking { rig.repo.settings.load(changed = true) }
        assertEquals("1700000000002", rig.shown!!.version)
        assertEquals(listOf("1700000000002"), files())
        version = null
        runBlocking { rig.repo.settings.load(changed = true) }
        assertNull(rig.shown)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `a new photo that cannot be fetched yet leaves the old one, also after a start of the app`() {
        val rig = rig()
        rig.look()
        rig.sync()
        version = "1700000000002"
        photo = { throw java.io.IOException("no network") }
        runBlocking { rig.repo.settings.load(changed = true) }
        assertEquals("1700000000001", rig.shown!!.version)
        val again = Rig(account = ACCOUNT, wrap = { rig.store })
        again.repo.background.read = rig.repo.background.read
        again.server.offline = true
        runBlocking { again.repo.load() }
        again.look()
        assertEquals("1700000000001", again.shown!!.version)
        // There is a connection again: the next round brings it.
        photo = { HttpResponse(200, "", bytes = PICTURE) }
        rig.now += 1
        rig.sync()
        assertEquals("1700000000002", rig.shown!!.version)
        assertEquals(listOf("1700000000002"), files())
    }

    @Test fun `a server that does not give it to the app is asked once per version, and it is no error`() {
        for ((status, key) in listOf(403 to "err.forbidden", 404 to "err.not_found")) {
            version = "1700000000001"
            photo = { refusal(status, key) }
            val rig = rig()
            rig.look()
            repeat(5) {
                rig.sync()
                rig.now += 3 * BackgroundPhoto.AGAIN_MS
            }
            assertNull(rig.shown)
            assertEquals("$status", 1, rig.asked().size)
            assertNull(runBlocking { rig.state() }.errorKey)
            assertNotNull("the login is not touched", rig.sessions.current())
            // The version changed: once more.
            version = "1700000000002"
            repeat(3) {
                rig.sync()
                rig.now += 3 * BackgroundPhoto.AGAIN_MS
            }
            assertEquals("$status", 2, rig.asked().size)
            assertEquals(emptyList<String>(), files())
        }
    }

    @Test fun `a server in trouble is asked again after a while, not every round`() {
        photo = { HttpResponse(503, "busy") }
        val rig = rig()
        rig.look()
        repeat(5) { rig.now += 1000; rig.sync() }
        assertEquals(1, rig.asked().size)
        photo = { HttpResponse(200, "", bytes = PICTURE) }
        rig.now += BackgroundPhoto.AGAIN_MS
        rig.sync()
        assertSame(IMAGE, rig.shown!!.image)
    }

    @Test fun `a file that is no picture shows nothing, and is not asked for again and again`() {
        photo = { HttpResponse(200, "", bytes = "<html>".toByteArray()) }
        val rig = rig()
        rig.look()
        repeat(4) { rig.now += 1000; rig.sync() }
        assertNull(rig.shown)
        assertEquals(1, rig.asked().size)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `a photo of a login that ended is gone from the screen in the same step, and never shown to the next person`() {
        val rig = rig()
        rig.look()
        rig.sync()
        assertNotNull(rig.shown)
        runBlocking { rig.repo.logout(agreed = 0) }
        assertNull(rig.shown)
        // The hook of the feature did not come round (the app was stopped just then): the next login sweeps it away.
        assertEquals(1, files().size)
        version = null
        rig.server.token = "tick_alex"
        assertTrue(runBlocking { rig.repo.loginWithKey(ACCOUNT.base, "tick_alex") } is LoginResult.Ok)
        rig.look()
        rig.sync()
        assertNull(rig.shown)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `a photo that comes in after the logout is not kept`() {
        val rig = rig()
        photo = {
            runBlocking { rig.repo.logout(agreed = 0) }
            HttpResponse(200, "", bytes = PICTURE)
        }
        rig.look()
        rig.sync()
        assertNull(rig.shown)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `an old login has no settings and so no photo, without asking`() {
        val rig = rig()
        rig.server.config = "{}"
        rig.look()
        rig.sync()
        assertEquals(emptyList<String>(), rig.asked("/api/settings") + rig.asked())
    }

    @Test fun `only a version the web app would take`() {
        fun kept(value: String) = """{"owner":"o","answer":{"background":$value}}"""
        fun of(value: String, owner: String? = "o") = nl.detussenpartij.tick.core.settings.AccountSettings.backgroundOf(kept(value), owner)
        assertEquals("17", of("\"17\""))
        for (wrong in listOf("null", "\"\"", "\"../x\"", "\"17a\"", "\"12345678901234567\"")) assertNull(wrong, of(wrong))
        assertNull("of somebody else", of("\"17\"", "p"))
        assertNull(of("\"17\"", null))
    }

    // ---------- reading the picture ----------

    @Test fun `a photo is read just large enough for the window, upright and on its side`() {
        assertEquals(3200 to 2400, BackgroundPhoto.cover(8000, 6000, 1080, 2400))
        assertEquals("never larger than it is", 800 to 600, BackgroundPhoto.cover(800, 600, 1080, 2400))
        assertEquals(2400 to 2400, BackgroundPhoto.cover(5000, 5000, 1080, 2400))
    }

    @Test fun `a real picture is read, anything else is not`() {
        val file = File(root, "a").also { it.writeBytes(PICTURE) }
        val image = BackgroundPhoto.decode(file, 20, 40)!!
        assertEquals(80 to 40, image.width to image.height)
        file.writeBytes(PICTURE.copyOf(30))
        assertNull(BackgroundPhoto.decode(file, 20, 40))
        assertNull(BackgroundPhoto.decode(File(root, "none"), 20, 40))
        assertFalse(File(root, "none").exists())
    }

    private companion object {
        val ACCOUNT = Account("https://tick.test", "tick_test", "u1", Account.KIND_APP)
        val IMAGE: ImageBitmap by lazy { Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImageBitmap() }
        val PICTURE: ByteArray by lazy {
            ByteArrayOutputStream().also { Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    }
}
