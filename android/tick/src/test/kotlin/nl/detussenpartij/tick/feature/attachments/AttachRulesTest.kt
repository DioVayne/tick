package nl.detussenpartij.tick.feature.attachments

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.AttachResult
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.net.ServerError
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

/** The rules of the attachments feature without a screen or a phone; each test names what it mirrors in public/attachments.js. */
class AttachRulesTest {
    private val dir: File = Files.createTempDirectory("tick-att-rules").toFile()

    @After fun clean() {
        dir.deleteRecursively()
    }

    private val en = Locale.ENGLISH
    private val nl = Locale.forLanguageTag("nl")

    // ---------- sizes as text ----------

    /** `fmtSize`: B under 1024, kB under 1024², else MB with one decimal; the number as the language writes it. */
    @Test fun `a size is B, kB or MB, written as the language does`() {
        assertEquals(Say(R.string.att_bytes, listOf("0")), Sizes.of(0, en))
        assertEquals(Say(R.string.att_bytes, listOf("1,023")), Sizes.of(1023, en))
        assertEquals(Say(R.string.att_bytes, listOf("1.023")), Sizes.of(1023, nl))
        assertEquals(Say(R.string.att_kb, listOf("1")), Sizes.of(1024, en))
        assertEquals("a half rounds up, as toLocaleString does", Say(R.string.att_kb, listOf("2")), Sizes.of(1536, en))
        assertEquals(Say(R.string.att_kb, listOf("3")), Sizes.of(2560, en))
        assertEquals(Say(R.string.att_kb, listOf("1,024")), Sizes.of(1024 * 1024 - 1, en))
        assertEquals(Say(R.string.att_kb, listOf("1.024")), Sizes.of(1024 * 1024 - 1, nl))
        assertEquals(Say(R.string.att_mb, listOf("1")), Sizes.of(1024 * 1024, en))
        assertEquals(Say(R.string.att_mb, listOf("1.5")), Sizes.of(1536 * 1024, en))
        assertEquals(Say(R.string.att_mb, listOf("1,5")), Sizes.of(1536 * 1024, nl))
        assertEquals(Say(R.string.att_mb, listOf("10.3")), Sizes.of((10.25 * 1024 * 1024).toLong(), en))
        assertEquals(Say(R.string.att_mb, listOf("2,048")), Sizes.of(2048L * 1024 * 1024, en))
    }

    // ---------- prepare ----------

    /** `prepare`, and stricter: whatever can hold the place it was taken is saved again. */
    @Test fun `a photo is always saved again, a PNG or WebP only when it is large or carries notes, a GIF never`() {
        val small = 10_000L
        val large = Prepare.KEEP_BELOW + 1
        assertTrue("a JPEG always: its EXIF data must go", Prepare.plan("image/jpeg", small, 800, 600).recode)
        assertFalse(Prepare.plan("image/png", small, 800, 600).recode)
        assertFalse("exactly 300 kB stays", Prepare.plan("image/png", Prepare.KEEP_BELOW, 800, 600).recode)
        assertTrue(Prepare.plan("image/png", large, 800, 600).recode)
        assertTrue(Prepare.plan("image/webp", large, 800, 600).recode)
        assertTrue("a small file with many pixels", Prepare.plan("image/png", small, 3000, 10).recode)
        assertFalse("exactly 2560 is not too wide", Prepare.plan("image/webp", small, 2560, 2560).recode)
        for (type in listOf("image/png", "image/webp", "image/gif")) assertTrue(type, Prepare.plan(type, small, 800, 600, notes = true).recode)
        for (type in listOf("image/heic", "image/heif", "image/avif", "image/x-adobe-dng", "image/tiff", "image/bmp", "image/of-tomorrow")) {
            assertTrue(type, Prepare.plan(type, small, 800, 600).recode)
            assertFalse(type, Prepare.keepOriginal(type, 1.0, savedSize = 500_000, originalSize = 400_000))
        }
        assertFalse("it would stop moving", Prepare.plan("image/gif", large, 5000, 5000).recode)
        assertTrue("an SVG is text", Prepare.drawing("image/svg+xml"))
        assertFalse(Prepare.drawing("image/heic"))
    }

    /** `scale = Math.min(1, MAX_SIDE / Math.max(w, h))`, `Math.max(1, Math.round(w * scale))`. */
    @Test fun `the longest side becomes at most 2560, the other follows`() {
        assertEquals(Prepare.Plan(true, 800, 600, 1.0), Prepare.plan("image/jpeg", 1, 800, 600))
        assertEquals(Prepare.Plan(true, 2560, 1920, 0.64), Prepare.plan("image/jpeg", 1, 4000, 3000))
        assertEquals(Prepare.Plan(true, 1920, 2560, 0.64), Prepare.plan("image/jpeg", 1, 3000, 4000))
        val thin = Prepare.plan("image/png", 1, 5000, 100)
        assertEquals(2560 to 51, thin.width to thin.height)
        assertEquals("never 0 pixels", 1, Prepare.plan("image/png", 1, 10000, 1).height)
        assertEquals("what is not saved again keeps its size", Prepare.Plan(false, 5000, 100, 1.0), Prepare.plan("image/gif", 1, 5000, 100))
    }

    /** `if (file.type !== 'image/jpeg' && scale === 1 && blob.size >= file.size) return { file, … }`. */
    @Test fun `a PNG that would grow goes as it is, a JPEG never`() {
        assertTrue(Prepare.keepOriginal("image/png", 1.0, savedSize = 500_000, originalSize = 400_000))
        assertTrue(Prepare.keepOriginal("image/webp", 1.0, savedSize = 400_000, originalSize = 400_000))
        assertFalse(Prepare.keepOriginal("image/png", 1.0, savedSize = 300_000, originalSize = 400_000))
        assertFalse("made smaller in pixels: the new one goes", Prepare.keepOriginal("image/png", 0.5, savedSize = 500_000, originalSize = 400_000))
        assertFalse("nor a PNG with notes", Prepare.keepOriginal("image/png", 1.0, savedSize = 500_000, originalSize = 400_000, notes = true))
        assertFalse("a JPEG is never sent with its EXIF data", Prepare.keepOriginal("image/jpeg", 1.0, savedSize = 500_000, originalSize = 400_000))
    }

    /** `file.name.replace(/\.[^.]*$/, '') + '.jpg'`. */
    @Test fun `a photo that was saved again is called jpg`() {
        assertEquals("garden.jpg", Prepare.jpgName("garden.png"))
        assertEquals("garden.jpg", Prepare.jpgName("garden.JPEG"))
        assertEquals("plan.v2.jpg", Prepare.jpgName("plan.v2.webp"))
        assertEquals("garden.jpg", Prepare.jpgName("garden"))
        assertEquals(".jpg", Prepare.jpgName(".png"))
    }

    @Test fun `a large picture is read coarsely, but never smaller than it is needed`() {
        assertEquals(1, Prepare.sample(4000, 3000, 2560, 1920))
        assertEquals(2, Prepare.sample(8000, 6000, 2560, 1920))
        assertEquals(8, Prepare.sample(4000, 3000, 364, 364))
        assertEquals(1, Prepare.sample(200, 100, 364, 364))
        assertEquals("a thin strip keeps its short side", 1, Prepare.sample(5000, 400, 364, 364))
    }

    /** Whatever its shape, a picture that is drawn stays within what a screen takes; an ordinary one is not touched. */
    @Test fun `a very long picture is read more coarsely, until it can be drawn`() {
        assertEquals("an ordinary thumbnail", 8, Prepare.drawable(4000, 3000, 8))
        assertEquals("a long screenshot keeps what fits", 2, Prepare.drawable(1080, 8000, 2))
        for ((w, h) in listOf(400 to 50_000, 50_000 to 400, 1 to 1_000_000, 65_500 to 65_500, 4095 to 4095, 12_000 to 9_000)) {
            for (side in listOf(364, 2048)) for (n in listOf(Prepare.sample(w, h, side, side), Prepare.sample(maxOf(w, h), maxOf(w, h), side, side))) {
                val m = Prepare.drawable(w, h, n)
                assertTrue("$w x $h at $m: too long", maxOf(w, h) / m <= 4096)
                assertTrue("$w x $h at $m: too large", (w / m).toLong() * (h / m) * 4 <= 32L * 1024 * 1024)
            }
        }
    }

    // ---------- the block and the large view ----------

    /** `images = list.filter(isImage)`, `files = list.filter((a) => !isImage(a))`: each in the order of the server. */
    @Test fun `pictures first, then the other files, each in the order they were added`() {
        fun a(id: String, mime: String) = Attachment(id, "$id.x", mime, 1)
        val list = AttachList.of(listOf(a("1", "text/plain"), a("2", "image/png"), a("3", "application/pdf"), a("4", "image/jpeg"), a("5", "image/heic")))
        assertEquals(listOf("2", "4"), list.images.map { it.id })
        assertEquals(listOf("1", "3", "5"), list.files.map { it.id })
        assertFalse(list.empty)
        assertTrue(AttachList.of(emptyList()).empty)
    }

    /** `show((n + images.length) % images.length)`. */
    @Test fun `previous and next go round`() {
        assertEquals(1, ViewerRules.step(0, 1, 3))
        assertEquals(0, ViewerRules.step(2, 1, 3))
        assertEquals(2, ViewerRules.step(0, -1, 3))
        assertEquals(0, ViewerRules.step(0, 1, 1))
        assertEquals(-1, ViewerRules.step(0, 1, 0))
    }

    @Test fun `the large view stays on its photo, and after a delete shows the one that took its place`() {
        assertEquals(1, ViewerRules.place(listOf("a", "b", "c"), "b", 0))
        assertEquals("b was deleted: c took its place", 1, ViewerRules.place(listOf("a", "c"), "b", 1))
        assertEquals("the last was deleted: the one before", 1, ViewerRules.place(listOf("a", "b"), "c", 2))
        assertEquals("none left: the view closes", -1, ViewerRules.place(emptyList(), "a", 0))
    }

    // ---------- what went wrong, in words ----------

    /** `errorText` in i18n.js: the server's key in the language of the app, with the server's numbers. */
    @Test fun `a refusal is said with the app's own text for the server's key`() {
        fun refused(status: Int, key: String?, vars: Map<String, String> = emptyMap(), message: String? = null) = AttachText.refused(status, ServerError(key, vars, message))
        assertEquals(Say(R.string.err_file_too_big, listOf("2")), refused(413, "err.file_too_big", mapOf("max" to "2"), "This file is too big (at most 2 MB)."))
        assertEquals(Say(R.string.err_storage_full, listOf("3")), refused(413, "err.storage_full", mapOf("max" to "3.0")))
        assertEquals("a limit that is not whole megabytes", Say(R.string.err_storage_full, listOf("2.5")), refused(413, "err.storage_full", mapOf("max" to "2.5")))
        assertEquals(Say(R.string.err_too_many_files, listOf("20")), refused(400, "err.too_many_files", mapOf("max" to "20")))
        assertEquals(Say(R.string.err_length_required), refused(411, "err.length_required"))
        assertEquals(Say(R.string.err_not_found), refused(404, "err.not_found"))
        assertEquals(Say(R.string.err_forbidden), refused(403, "err.forbidden"))
        assertEquals(Say(R.string.err_unauthorized), refused(401, "err.unauthorized"))
        assertEquals(Say(R.string.err_server), refused(500, "err.server"))
        // A key the app has no text for, or one without its number: the server's own sentence, else the key, else the number.
        assertEquals("Too many requests.", refused(429, "err.rate_limited", message = " Too many requests. "))
        assertEquals("This file is too big.", refused(413, "err.file_too_big", message = "This file is too big."))
        assertEquals("err.rate_limited", refused(429, "err.rate_limited"))
        assertEquals("502", refused(502, null))
    }

    /** What stays with a task about a file that was refused is kept as text, and reads as the message about it did. */
    @Test fun `a reason that was kept says the same as the message`() {
        for ((status, error) in listOf(413 to ServerError("err.storage_full", mapOf("max" to "3")), 413 to ServerError("err.file_too_big", message = "Too big."), 429 to ServerError("err.rate_limited"), 413 to ServerError.NONE)) {
            val kept = ServerError.parse(AttachText.why(AttachResult.Refused(status, error)).body())
            assertEquals(AttachText.refused(status, error), AttachText.words(kept))
        }
        assertEquals(AttachText.tooBig(10), AttachText.words(AttachText.tooLarge(10)))
        assertEquals(Say(R.string.nat_att_unreadable), AttachText.words(ServerError.parse(AttachText.UNREADABLE.body())))
        assertEquals(Say(R.string.nat_att_not_cleaned), AttachText.words(ServerError.parse(AttachText.NOT_CLEANED.body())))
        // Of use once there is room; a file that is too large stays too large.
        assertEquals(listOf(true, true, false, false), listOf("err.storage_full", "err.too_many_files", "err.file_too_big", "err.forbidden").map { AttachText.mayFitLater(ServerError(it)) })
    }

    /** `toast(t('att.failed', { name, reason }))`, `toast(t('att.offline'))`, `t('err.file_too_big', { max })`. */
    @Test fun `the messages of the web app`() {
        assertEquals(null, AttachText.reason(AttachResult.Ok()))
        assertEquals(Say(R.string.att_offline), AttachText.reason(AttachResult.Offline))
        assertEquals("a full phone is not a lost connection", Say(R.string.nat_att_not_saved), AttachText.reason(AttachResult.NotSaved))
        assertEquals(Say(R.string.err_storage_full, listOf("3")), AttachText.reason(AttachResult.Refused(413, ServerError("err.storage_full", mapOf("max" to "3")))))
        assertEquals(Say(R.string.err_file_too_big, listOf("10")), AttachText.tooBig(10))
        assertEquals(Say(R.string.att_failed, listOf("plan.pdf", Say(R.string.err_file_too_big, listOf("10")))), AttachText.failed("plan.pdf", AttachText.tooBig(10)))
    }

    // ---------- where files are kept ----------

    @Test fun `a file name is made safe as the name of one file, and keeps its extension`() {
        assertEquals("plan.pdf", AttachPaths.fileName("plan.pdf"))
        assertEquals("passwd", AttachPaths.fileName("../../etc/passwd"))
        assertEquals("boot.ini", AttachPaths.fileName("..\\..\\boot.ini"))
        assertEquals("file", AttachPaths.fileName(".."))
        assertEquals("file", AttachPaths.fileName(""))
        assertEquals("file", AttachPaths.fileName(" . "))
        assertEquals("hidden", AttachPaths.fileName("..hidden"))
        assertEquals("ab.txt", AttachPaths.fileName("a\u0000b\n.txt"))
        assertEquals("what when.txt", AttachPaths.fileName("what? when*.txt"))
        val long = AttachPaths.fileName("x".repeat(300) + ".jpeg")
        assertEquals(120, long.length)
        assertTrue(long.endsWith(".jpeg"))
        // The disk counts bytes: 200 letters that the server takes are up to 800 of them.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        for (letter in listOf("\u0436", "\u4E2D", "\uD83D\uDE00", family, "e\u0301")) {
            val name = AttachPaths.fileName(letter.repeat(200 / letter.length) + ".jpeg")
            assertTrue("$name: ${name.toByteArray().size} bytes", name.toByteArray().size <= AttachPaths.MAX_NAME_BYTES)
            assertTrue(name, name.endsWith(".jpeg"))
            assertEquals("whole characters only", "", name.removeSuffix(".jpeg").replace(letter, ""))
        }
        assertEquals("\u4E2D".repeat(40) + ".pdf", AttachPaths.fileName("\u4E2D".repeat(40) + ".pdf"))
        assertEquals("abc-DEF_123", AttachPaths.plain("abc-DEF_123"))
        assertEquals("etc", AttachPaths.plain("../etc/"))
        assertEquals("x", AttachPaths.plain("../.."))
    }

    @Test fun `every file the app keeps is inside the attachments folder`() {
        val root = AttachPaths.root(dir)
        assertEquals(File(dir, "attachments"), root)
        assertEquals(File(root, "0123abcd/att-1/plan.pdf"), AttachPaths.fetched(root, "0123abcd", "att-1", "plan.pdf"))
        assertEquals("an id or a name cannot climb out", File(root, "x/etc/passwd"), AttachPaths.fetched(root, "../..", "../etc", "../../passwd"))
        assertEquals(File(root, "out/key-1.jpg"), AttachPaths.outgoing(root, "key-1", ".jpg"))
        assertEquals(File(root, "camera/key1.jpg"), AttachPaths.camera(root, "key/../1"))
        for (file in listOf(AttachPaths.fetched(root, "o", "a", "n"), AttachPaths.outgoing(root, "k"), AttachPaths.camera(root, "k"))) assertTrue(file.path, AttachPaths.owns(root, file))
    }

    @Test fun `a path that leaves the folder is refused, also through dots or a link`() {
        val root = AttachPaths.root(dir).also { it.mkdirs() }
        assertTrue(AttachPaths.owns(root, File(root, "a/b.txt")))
        assertFalse("the folder itself is not a file in it", AttachPaths.owns(root, root))
        assertFalse(AttachPaths.owns(root, File(dir, "other.txt")))
        assertFalse(AttachPaths.owns(root, File(root, "../other.txt")))
        assertFalse(AttachPaths.owns(root, File(root, "a/../../other.txt")))
        assertFalse("a folder whose name starts the same", AttachPaths.owns(root, File(dir, "attachments-old/x.txt")))
        val outside = File(dir, "outside").also { it.mkdirs() }
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        assertFalse("a link out of the folder", AttachPaths.owns(root, File(root, "link/secret.txt")))
        for (bad in listOf(arrayOf(".."), arrayOf("a", "..", "..", "x"), arrayOf("link", "secret.txt"))) {
            assertTrue(bad.joinToString("/"), runCatching { AttachPaths.inside(root, *bad) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun `wiping removes everything that was kept`() {
        val root = AttachPaths.root(dir)
        val kept = listOf(AttachPaths.fetched(root, "owner", "att-1", "plan.pdf"), AttachPaths.outgoing(root, "k", ".jpg"), AttachPaths.camera(root, "k"))
        kept.forEach { it.parentFile!!.mkdirs(); it.writeText("x") }
        val other = File(dir, "other.txt").also { it.writeText("stays") }
        AttachPaths.wipe(dir)
        assertFalse(root.exists())
        assertTrue("only the attachments folder", other.exists())
        AttachPaths.wipe(dir) // nothing there: fine
    }
}
