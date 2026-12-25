package nl.detussenpartij.tick.feature.attachments

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SamplePictures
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
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The files of the feature on a phone (Robolectric, with real pictures): making a pick ready to send as `prepare` in
 * public/attachments.js does, the files the app keeps and when they go, and how a file is handed to another app.
 * What was "picked" is served by the app's own file provider, so the app reads it as it reads a real pick.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AttachFilesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val root: File get() = AttachPaths.root(context.cacheDir)
    private val mb = 1024L * 1024

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    private fun pick(name: String, bytes: ByteArray) = Pick(Picked.file(context, name, bytes).toString())
    private fun read(name: String, bytes: ByteArray, max: Long = 10 * mb): Read = runBlocking { UriReader(context).read(pick(name, bytes), "key", max) }
    private fun ready(name: String, bytes: ByteArray, max: Long = 10 * mb): Outgoing = (read(name, bytes, max) as? Read.Ready)?.out ?: error("not ready: $name")
    private fun decoded(file: File): Bitmap = BitmapFactory.decodeFile(file.path)
    private fun contains(bytes: ByteArray, text: String): Boolean = String(bytes, Charsets.ISO_8859_1).contains(text)

    /** A JPEG of 40 × 20 pixels, red on the left and blue on the right, with EXIF data that says how to turn it and a note. */
    private fun jpegWithExif(orientation: Int): ByteArray {
        val pixels = IntArray(40 * 20) { i -> if (i % 40 < 20) Color.RED else Color.BLUE }
        val jpeg = SamplePictures.encoded(Bitmap.createBitmap(pixels, 40, 20, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.JPEG, 95)
        val note = "taken at home\u0000".toByteArray(Charsets.US_ASCII)
        val tiff = byteArrayOf(
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, // big-endian, the first list at 8
            0, 2, // two entries
            0x01, 0x0E, 0, 2, 0, 0, 0, note.size.toByte(), 0, 0, 0, 38, // ImageDescription, text, at 38
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, // Orientation
            0, 0, 0, 0, // no further list
        ) + note
        val exif = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII) + tiff
        val length = exif.size + 2
        // Right after the start marker of the JPEG.
        return jpeg.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + exif + jpeg.copyOfRange(2, jpeg.size)
    }

    private fun isRed(c: Int) = Color.red(c) > 170 && Color.blue(c) < 90
    private fun isBlue(c: Int) = Color.blue(c) > 170 && Color.red(c) < 90

    // ---------- prepare ----------

    /** `prepare`: a JPEG is always drawn again, upright (`imageOrientation: 'from-image'`), and its EXIF data is gone. */
    @Test fun `a JPEG is saved again without its EXIF data, turned upright`() {
        val original = jpegWithExif(6)
        assertTrue("the test photo carries the note", contains(original, "taken at home") && contains(original, "Exif"))
        val out = ready("holiday.jpeg", original)
        assertEquals("holiday.jpg", out.name)
        assertEquals("image/jpeg", out.mime)
        assertEquals("as it is shown: a quarter turn", 20 to 40, out.width to out.height)
        assertTrue(out.temp && AttachPaths.owns(root, out.file))
        val saved = out.file.readBytes()
        assertFalse("no EXIF data, so no place and no camera", contains(saved, "Exif") || contains(saved, "taken at home"))
        val bitmap = decoded(out.file)
        assertEquals(20 to 40, bitmap.width to bitmap.height)
        // Stored left (red) is the top after the turn, stored right (blue) the bottom.
        assertTrue(isRed(bitmap.getPixel(10, 5)) && isBlue(bitmap.getPixel(10, 35)))
    }

    @Test fun `the other way round and without a turn`() {
        val left = decoded(ready("left.jpg", jpegWithExif(8)).file)
        assertEquals(20 to 40, left.width to left.height)
        assertTrue("a quarter turn the other way: red at the bottom", isBlue(left.getPixel(10, 5)) && isRed(left.getPixel(10, 35)))
        val plain = ready("plain.jpg", jpegWithExif(1))
        assertEquals(40 to 20, plain.width to plain.height)
        val bitmap = decoded(plain.file)
        assertTrue(isRed(bitmap.getPixel(5, 10)) && isBlue(bitmap.getPixel(35, 10)))
        val upside = decoded(ready("upside.jpg", jpegWithExif(3)).file)
        assertTrue("half a turn", isBlue(upside.getPixel(5, 10)) && isRed(upside.getPixel(35, 10)))
    }

    /** A PNG under 300 kB and not wider than 2560 goes as it is. */
    @Test fun `a small PNG goes as it is, with its size in pixels`() {
        val png = SamplePictures.png(120, 80)
        val out = ready("drawing.png", png)
        assertEquals("drawing.png", out.name)
        assertEquals("image/png", out.mime)
        assertEquals(120 to 80, out.width to out.height)
        assertTrue(png.contentEquals(out.file.readBytes()))
    }

    /** `size > KEEP_BELOW`: drawn on white (a JPEG has no see-through) and saved as JPEG, when that is smaller. */
    @Test fun `a large PNG becomes a smaller JPEG on a white ground`() {
        val png = SamplePictures.noisyPng(420, 420, clear = true)
        assertTrue("larger than 300 kB: ${png.size}", png.size > Prepare.KEEP_BELOW)
        val out = ready("noise.png", png)
        assertEquals("noise.jpg", out.name)
        assertEquals("image/jpeg", out.mime)
        assertEquals(420 to 420, out.width to out.height)
        assertTrue("smaller: ${out.file.length()} < ${png.size}", out.file.length() < png.size)
        val top = decoded(out.file).getPixel(200, 2)
        assertTrue("what was see-through is white", Color.red(top) > 235 && Color.green(top) > 235 && Color.blue(top) > 235)
    }

    /** `scale < 1`: the longest side becomes 2560, also for a small file. */
    @Test fun `a picture wider than 2560 is made smaller`() {
        val out = ready("strip.png", SamplePictures.png(3000, 10))
        assertEquals("strip.jpg", out.name)
        assertEquals(2560 to 9, out.width to out.height)
        val bitmap = decoded(out.file)
        assertEquals(2560 to 9, bitmap.width to bitmap.height)
    }

    /** `!file.type.startsWith('image/') || file.type === 'image/svg+xml'`, and types outside `RECODE`: unchanged. */
    @Test fun `other files and pictures of other kinds go as they are`() {
        val text = "Bring the green folder.".toByteArray()
        val note = ready("note.txt", text)
        assertEquals(Triple("note.txt", "text/plain", null), Triple(note.name, note.mime, note.width))
        assertTrue(text.contentEquals(note.file.readBytes()))
        val svg = ready("logo.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray())
        assertEquals(Triple("logo.svg", "image/svg+xml", null), Triple(svg.name, svg.mime, svg.width))
        // Not a picture this phone can measure: as it is, like a HEIC in a browser that cannot draw it.
        val heic = ready("scan.heic", ByteArray(64) { it.toByte() })
        assertEquals(Triple("scan.heic", "image/heic", null), Triple(heic.name, heic.mime, heic.width))
        val unknown = ready("data.q9z", ByteArray(5))
        assertEquals("application/octet-stream", unknown.mime)
    }

    /** Before anything is read into memory: the size the system gives is enough to say no. */
    @Test fun `a file larger than the server takes is refused before it is copied`() {
        assertEquals(Read.TooBig, read("film.bin", ByteArray(5000), max = 1000))
        assertEquals("nothing was made for it", null, File(root, "out").list()?.toList()?.takeIf { it.isNotEmpty() })
        assertTrue("exactly the limit fits", read("fits.bin", ByteArray(1000), max = 1000) is Read.Ready)
        // A JPEG is judged after it was saved again.
        assertEquals(Read.TooBig, read("photo.jpg", SamplePictures.jpeg(400, 300), max = 200))
        assertEquals(listOf("key"), File(root, "out").list()!!.toList())
    }

    @Test fun `what can no longer be read is unreadable, and a name comes from the system`() = runBlocking {
        val reader = UriReader(context)
        val gone = Pick(AttachOpen.uri(context, File(root, "picked/none/gone.jpg")).toString())
        assertEquals(Read.Unreadable, reader.read(gone, "key", 10 * mb))
        assertFalse(reader.readable(gone))
        val there = pick("list.txt", "milk".toByteArray())
        assertTrue(reader.readable(there))
        assertEquals("list.txt", reader.name(there))
        assertEquals("a name that was found before is kept", "Shopping.txt", reader.name(there.copy(name = "Shopping.txt")))
        // `catch { return { blob: file, name: file.name } }`: called a photo but not one the phone can read: as it is.
        val odd = (reader.read(pick("odd.jpg", "not a photo".toByteArray()), "key2", 10 * mb) as Read.Ready).out
        assertEquals(Triple("odd.jpg", "image/jpeg", null), Triple(odd.name, odd.mime, odd.width))
        assertEquals("not a photo", odd.file.readText())
    }

    @Test fun `what was made for an upload, and a photo of the camera, are removed when it ends`() = runBlocking {
        val reader = UriReader(context)
        val photo = AttachPaths.camera(root, "shot-1").also { it.parentFile!!.mkdirs(); it.writeBytes(SamplePictures.jpeg(64, 48)) }
        val pick = Pick(AttachOpen.uri(context, photo).toString(), "photo-20300109-111500.jpg", camera = true)
        val out = (reader.read(pick, "k", 10 * mb) as Read.Ready).out
        assertEquals("photo-20300109-111500.jpg", out.name)
        assertTrue(out.file.isFile && photo.isFile)
        reader.done(pick, out)
        assertFalse(out.file.exists() || photo.exists())
        // A pick of another app is not the app's to remove.
        val other = pick("list.txt", "milk".toByteArray())
        reader.done(other, null)
        assertTrue(Picked.fileOf(context, Uri.parse(other.uri)).isFile)
    }

    @Test fun `what a stopped app left half-way goes after a day`() {
        val old = AttachPaths.outgoing(root, "old", ".jpg").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        val shot = AttachPaths.camera(root, "old").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        val fresh = AttachPaths.outgoing(root, "fresh").also { it.writeText("x") }
        val kept = AttachPaths.fetched(root, "owner", "att-1", "plan.pdf").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        val now = System.currentTimeMillis()
        old.setLastModified(now - 25 * 60 * 60_000L)
        shot.setLastModified(now - 25 * 60 * 60_000L)
        kept.setLastModified(now - 25 * 60 * 60_000L)
        UriReader.sweep(context.cacheDir, now)
        assertFalse(old.exists() || shot.exists())
        assertTrue("an upload of now, and the files that were fetched, stay", fresh.exists() && kept.exists())
    }

    @Test fun `a new photo is named after when it was taken`() {
        assertEquals("photo-20300109-111500.jpg", photoName(java.time.Instant.parse("2030-01-09T10:15:00Z").toEpochMilli(), java.time.ZoneId.of("Europe/Amsterdam")))
    }

    // ---------- the files the app keeps ----------

    private class Rig {
        lateinit var server: AttachServer
        val tick = SampleTick("en", wrap = { inner -> AttachServer(inner).also { server = it } })
    }

    private fun Rig.hub() = AttachHub.of(RuntimeEnvironment.getApplication(), tick.repo)
    private fun Rig.photo(name: String = "garden.jpg", width: Int = 1600, height: Int = 1200): Attachment {
        val id = server.put("parcel", name, "image/jpeg", SamplePictures.jpeg(width, height), width, height)
        return Attachment.fromJson(server.files.getValue(id).meta)!!
    }

    @Test fun `a file is fetched once and kept under the account it belongs to`() = runBlocking {
        val rig = Rig()
        val a = rig.photo()
        val (file, _) = rig.hub().images.file(a)
        assertEquals(listOf("GET /api/attachments/${a.id}"), rig.server.asked)
        assertEquals(File(root, "${rig.tick.repo.attachments.owner()}/${a.id}/garden.jpg"), file)
        assertTrue(rig.server.files.getValue(a.id).bytes.contentEquals(file!!.readBytes()))
        rig.hub().images.file(a)
        assertEquals("not asked again", 1, rig.server.asked.size)
        // Without a connection what is on the phone still shows, and what is not says why.
        rig.tick.server.offline = true
        assertNotNull(rig.hub().images.file(a).first)
        val other = rig.photo("other.jpg")
        assertNull(rig.hub().images.file(other).first)
        assertEquals(Say(R.string.att_offline), (rig.hub().images.picture(other, 100) as Picture.Failed).reason)
    }

    @Test fun `a large photo is read coarsely for a thumbnail and for the large view`() = runBlocking {
        val rig = Rig()
        val a = rig.photo(width = 1600, height = 1200)
        val thumb = (rig.hub().images.picture(a, 150) as Picture.Ready).bitmap
        assertEquals("an eighth: still at least 150 on each side", 200 to 150, thumb.width to thumb.height)
        assertTrue("there at once the next time", rig.hub().images.ready(a, 150) === thumb)
        val large = (rig.hub().images.picture(a, 800, fit = true) as Picture.Ready).bitmap
        assertEquals("half: the longest side still at least 800", 800 to 600, large.width to large.height)
        assertEquals("one fetch for both", 1, rig.server.asked.size)
    }

    @Test fun `a very long picture can be drawn, as a thumbnail and large`() = runBlocking {
        val rig = Rig()
        for ((width, height) in listOf(300 to 24_000, 24_000 to 300)) {
            val a = rig.photo("strip-$width.jpg", width, height)
            for ((side, fit) in listOf(364 to false, 2048 to true)) {
                val shown = (rig.hub().images.picture(a, side, fit) as Picture.Ready).bitmap
                assertTrue("${shown.width} x ${shown.height}", maxOf(shown.width, shown.height) in 2_000..4_096)
                assertTrue("${shown.width} x ${shown.height}", minOf(shown.width, shown.height) >= 25)
            }
        }
    }

    @Test fun `a file with a long name in another script is fetched and keeps its extension`() = runBlocking {
        val rig = Rig()
        // 196 letters and ".jpg": as long as the server takes, and 592 bytes on the disk.
        val a = rig.photo("\u4E2D".repeat(196) + ".jpg")
        val (file, res) = rig.hub().images.file(a)
        assertEquals(nl.detussenpartij.tick.core.attachments.AttachResult.Ok(), res)
        assertTrue(file!!.isFile && file.name.endsWith(".jpg"))
    }

    @Test fun `a file the phone cannot save says so, not that there is no connection`() = runBlocking {
        val rig = Rig()
        val a = rig.photo()
        // A file where the folder of the account should be.
        root.mkdirs()
        File(root, rig.tick.repo.attachments.owner()!!).writeText("in the way")
        assertEquals(Say(R.string.nat_att_not_saved), (rig.hub().images.picture(a, 100) as Picture.Failed).reason)
    }

    @Test fun `a deleted attachment leaves no file, and logging out removes everything`() = runBlocking {
        val rig = Rig()
        val a = rig.photo()
        val b = rig.photo("b.jpg")
        val images = rig.hub().images
        val fileA = images.file(a).first!!
        val fileB = images.file(b).first!!
        assertNotNull((images.picture(b, 100) as Picture.Ready).bitmap)
        images.forget(a)
        assertFalse(fileA.exists() || fileA.parentFile!!.exists())
        assertTrue(fileB.exists())
        // The account leaves the phone (the hook the app runs on logout): nothing of it stays, in files or in memory.
        assertEquals("attachments", AttachmentsFeature.id)
        val camera = AttachPaths.camera(root, "shot").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        SyncHooks.runAccountWiped(context)
        assertFalse(root.exists() || fileB.exists() || camera.exists())
        assertNull(images.ready(b, 100))
    }

    // ---------- handing a file to another app ----------

    @Test fun `the provider reaches the attachments folder and nothing else`() {
        val authority = AttachOpen.authority(context)
        assertEquals(context.packageName + ".files", authority)
        val info = context.packageManager.resolveContentProvider(authority, 0)!!
        assertFalse("other apps cannot ask it for files themselves", info.exported)
        assertTrue("access goes per address, with the intent", info.grantUriPermissions)

        val inside = AttachPaths.fetched(root, "owner", "att-1", "plan.pdf").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        val uri = AttachOpen.uri(context, inside)
        assertEquals("content", uri.scheme)
        assertEquals(authority, uri.authority)
        assertEquals("/attachments/owner/att-1/plan.pdf", uri.path)
        for (outside in listOf(File(context.cacheDir, "other.txt"), File(context.filesDir, "tick.db"), File(root, "../other.txt"), File("/etc/hosts"))) {
            assertTrue(outside.path, runCatching { AttachOpen.uri(context, outside) }.exceptionOrNull() is IllegalArgumentException)
        }
        // The provider itself has no path for anything else either.
        assertTrue(runCatching { FileProvider.getUriForFile(context, authority, File(context.cacheDir, "other.txt")) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { FileProvider.getUriForFile(context, authority, File(context.filesDir, "tick.db")) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun `a file opens in another app through a content address with read access for that address only`() {
        val file = AttachPaths.fetched(root, "owner", "att-1", "plan.pdf").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        val a = Attachment("att-1", "plan.pdf", "application/pdf", 1)
        val view = AttachOpen.view(context, file, a)
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals("content://${context.packageName}.files/attachments/owner/att-1/plan.pdf", view.dataString)
        assertEquals("application/pdf", view.type)
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("never write access", 0, view.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val chooser = AttachOpen.send(context, file, a)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals(view.data, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(view.data, send.clipData!!.getItemAt(0).uri)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        // The kind of file: what it was uploaded as, else by its name.
        assertEquals("application/pdf", AttachOpen.type(Attachment("x", "plan.pdf", "application/octet-stream", 1)))
        assertEquals("application/octet-stream", AttachOpen.type(Attachment("x", "data.q9z", "application/octet-stream", 1)))

        assertTrue(AttachOpen.open(context, file, a))
        assertEquals(Intent.ACTION_VIEW, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.action)
        // A phone without an app for it: no crash, the caller says so.
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        assertFalse(AttachOpen.open(context, file, a))
    }
}
