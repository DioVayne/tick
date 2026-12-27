package nl.detussenpartij.tick.feature.celebrate

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import nl.detussenpartij.tick.core.settings.Celebration
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.sharing.ShareMember
import nl.detussenpartij.tick.core.sharing.TaskShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

/**
 * The party of a tick with pictures (Q-95, milestone 6D), against the web app's own files: the names of the two
 * sets (`SETS` in public/celebrate.js), every coin of public/feest/diertjes through the app's own reader, the
 * numbers of the animation (`feest-hop` in public/style.css and the `style` inside a coin), which picture comes next
 * (`pick`), and what the phone keeps and throws away.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PartyTest {
    private val feest = File("../../public/feest")
    private val coins = File(feest, "diertjes")
    private val films = File(feest, "pixelpret")

    private fun near(want: Float, got: Float) = assertEquals(want, got, 0.01f)

    @Test fun `a screen that stopped listening does not keep Try it from the others`() = runBlocking {
        val asleep = CompletableDeferred<Unit>()
        val stuck = launch(Dispatchers.Unconfined) { Party.tries.collect { asleep.await() } }
        val heard = ArrayList<Celebration>()
        val live = launch(Dispatchers.Unconfined) { Party.tries.collect { heard += it } }
        repeat(12) { Party.tries.tryEmit(Celebration.PIXEL) }
        yield()
        stuck.cancel()
        live.cancel()
        assertEquals(List(12) { Celebration.PIXEL }, heard)
    }

    // ---------- hearts ----------

    @Test fun `a task of exactly the two of the web app gives hearts, whatever is chosen but nothing`() {
        // The names are those of the web app itself (`COUPLE` in public/confetti.js).
        val pair = Regex("COUPLE = '([^']+)'").find(File("../../public/confetti.js").readText())!!.groupValues[1].split(',')
        fun share(owner: String, vararg members: Pair<String, Boolean>) =
            TaskShare(Person("u1", owner), true, members.mapIndexed { i, (name, accepted) -> ShareMember("s$i", "u${i + 2}", name, accepted) })
        assertTrue(Confetti.hearts(share(pair[0], pair[1] to true)))
        assertTrue("any order, with a surname", Confetti.hearts(share(" " + pair[1].uppercase() + " Example", pair[0] to true)))
        assertFalse("not accepted yet", Confetti.hearts(share(pair[0], pair[1] to false)))
        assertTrue("who did not accept does not count", Confetti.hearts(share(pair[0], pair[1] to true, "Alex" to false)))
        assertFalse(Confetti.hearts(share(pair[0], pair[1] to true, "Alex" to true)))
        assertFalse(Confetti.hearts(share("Sam", "Alex" to true)))
        assertFalse(Confetti.hearts(null))
        for (kind in Celebration.entries) {
            assertEquals(if (kind == Celebration.OFF) PartyMotion.Plan.Nothing else PartyMotion.Plan.Burst, PartyMotion.plan(kind, calm = false, hearts = true))
            assertEquals("less motion", PartyMotion.Plan.Nothing, PartyMotion.plan(kind, calm = true, hearts = true))
        }
        assertTrue(Confetti.pieces(Random(1), hearts = true).all { it.heart in 9f..16f })
        assertTrue(Confetti.pieces(Random(1)).all { it.heart == 0f })
    }

    // ---------- the names ----------

    @Test fun `the names of both sets are the files of the web app, each once`() {
        assertEquals(coins.list()!!.filter { it.endsWith(".svg") }.map { it.removeSuffix(".svg") }.sorted(), PartyNames.ANIMALS.sorted())
        assertEquals(films.list()!!.filter { it.endsWith(".gif") }.map { it.removeSuffix(".gif") }.sorted(), PartyNames.PIXEL.sorted())
        assertEquals(150, PartyNames.ANIMALS.toSet().size)
        assertEquals(150, PartyNames.PIXEL.toSet().size)
        // The list in celebrate.js is the one the web app shows: the same names, in its words.
        val js = File("../../public/celebrate.js").readText()
        for (name in PartyNames.ANIMALS + PartyNames.PIXEL) assertTrue(name, Regex("\\b$name\\b").containsMatchIn(js))
        assertEquals("/feest/diertjes/abbi.svg", PartySet.ANIMALS.path("abbi"))
        assertEquals("/feest/pixelpret/${PartyNames.PIXEL.first()}.gif", PartySet.PIXEL.path(PartyNames.PIXEL.first()))
        assertTrue(js.contains("/feest/diertjes/") && js.contains("/feest/pixelpret/"))
        assertEquals(PartySet.ANIMALS, PartySet.of(Celebration.ANIMALS))
        assertEquals(PartySet.PIXEL, PartySet.of(Celebration.PIXEL))
        assertNull(PartySet.of(Celebration.CONFETTI))
        assertNull(PartySet.of(Celebration.OFF))
    }

    // ---------- the reader of a coin ----------

    @Test fun `every coin of the web app is read - a coin, its name on the banner and six sparkles`() {
        for (name in PartyNames.ANIMALS) {
            val text = File(coins, "$name.svg").readText()
            assertTrue("$name carries the one style", text.contains("<style>${CoinSvg.STYLE}</style>"))
            val art = CoinSvg.read(text)
            assertNotNull("$name is read", art)
            assertTrue("$name: a coin of some shapes (${art!!.coin.size})", art.coin.size >= 5)
            assertEquals("$name: six sparkles", 6, art.stars.size)
            assertTrue("$name: the sparkles twinkle in the three rhythms", art.stars.all { it.phase in "abc" && it.shapes.isNotEmpty() })
            val labels = art.coin.mapNotNull { it.form as? CoinForm.Label }
            assertEquals("$name: one name on the banner", 1, labels.size)
            assertTrue("$name: ${labels[0].text}", labels[0].text.isNotBlank() && labels[0].size > 0f)
            // Everything is painted with something, and nothing stands far outside the frame of 300.
            for (shape in art.coin) {
                assertFalse("$name: a shape without paint", shape.fill == CoinPaint.None && shape.stroke == CoinPaint.None)
                val (x, y) = shape.matrix.map(0f, 0f)
                assertTrue("$name: at $x, $y", x in -400f..400f && y in -400f..400f)
            }
            // And it can be made ready to draw (paths, gradients).
            CoinPicture(art)
        }
    }

    @Test fun `what is not exactly a coin is not read`() {
        val good = File(coins, "abbi.svg").readText()
        assertNotNull(CoinSvg.read(good))
        fun bad(why: String, text: String) = assertNull(why, CoinSvg.read(text))
        bad("empty", "")
        bad("a page of the server instead of a picture", "<!doctype html><html><body><form action=\"/login\"></form></body></html>")
        bad("a doctype", "<!DOCTYPE svg [<!ENTITY x \"y\">]>$good")
        bad("an entity", good.replaceFirst("</text>", "&x;</text>"))
        bad("another style", good.replace("#s{fill:#fffddd}", "#s{fill:#ff0000}"))
        bad("a script", good.replaceFirst("<defs>", "<script>alert(1)</script><defs>"))
        bad("an element it does not know", good.replaceFirst("<defs>", "<foreignObject/><defs>"))
        bad("an image from elsewhere", good.replaceFirst("<defs>", "<image href=\"https://example.test/x.png\"/><defs>"))
        bad("an attribute it does not know", good.replaceFirst("<svg ", "<svg onload=\"x()\" "))
        bad("a use of something outside the file", good.replaceFirst("href=\"#s\"", "href=\"https://example.test/a.svg#s\""))
        bad("another frame", good.replaceFirst("viewBox=\"-150 -150 300 300\"", "viewBox=\"0 0 9000 9000\""))
        bad("a number that is none", good.replaceFirst("y2=\"1\"", "y2=\"1e999x\""))
        bad("cut off", good.substring(0, good.length / 2))
        bad("far too long", good.replaceFirst("</svg>", " ".repeat(CoinSvg.MAX_CHARS) + "</svg>"))
        bad("deeper than a coin goes", good.replaceFirst("<defs>", "<g>".repeat(40) + "</g>".repeat(40) + "<defs>"))
    }

    @Test fun `a transform is worked out as the browser does - the outer one first`() {
        val m = Affine.translate(10f, 20f).then(Affine.scale(2f, 3f))
        assertEquals(12f to 23f, m.map(1f, 1f))
        val turned = Affine.rotate(90f).map(1f, 0f)
        near(0f, turned.first)
        near(1f, turned.second)
    }

    // ---------- what a tick shows, and how it moves ----------

    @Test fun `what a tick shows follows the choice, and with animations off nothing moves`() {
        assertEquals(PartyMotion.Plan.Nothing, PartyMotion.plan(Celebration.OFF, calm = false))
        assertEquals(PartyMotion.Plan.Burst, PartyMotion.plan(Celebration.CONFETTI, calm = false))
        assertEquals(PartyMotion.Plan.Picture(PartySet.ANIMALS, still = false), PartyMotion.plan(Celebration.ANIMALS, calm = false))
        assertEquals(PartyMotion.Plan.Picture(PartySet.PIXEL, still = false), PartyMotion.plan(Celebration.PIXEL, calm = false))
        // prefers-reduced-motion in celebrate.js: no confetti, no pixel animation, a coin that stands still.
        assertEquals(PartyMotion.Plan.Nothing, PartyMotion.plan(Celebration.OFF, calm = true))
        assertEquals(PartyMotion.Plan.Nothing, PartyMotion.plan(Celebration.CONFETTI, calm = true))
        assertEquals(PartyMotion.Plan.Nothing, PartyMotion.plan(Celebration.PIXEL, calm = true))
        assertEquals(PartyMotion.Plan.Picture(PartySet.ANIMALS, still = true), PartyMotion.plan(Celebration.ANIMALS, calm = true))
        // The picture did not come in time: confetti, unless nothing may move.
        assertEquals(PartyMotion.Plan.Burst, PartyMotion.fallback(calm = false))
        assertEquals(PartyMotion.Plan.Nothing, PartyMotion.fallback(calm = true))
        // The numbers of celebrate.js.
        val js = File("../../public/celebrate.js").readText()
        assertTrue(js.contains("WAIT_MS = 900"))
        assertEquals(900L, PartyMotion.WAIT_MS)
        assertEquals(1700f, PartySet.ANIMALS.ms)
        assertEquals(2100f, PartySet.PIXEL.ms)
    }

    @Test fun `the hop has the keyframes of feest-hop, and standing still only appears and goes`() {
        val css = File("../../public/style.css").readText()
        assertTrue("the web app still hops like this", css.contains("feest-hop"))
        fun at(f: Float) = PartyMotion.hop(f)
        near(0f, at(0f).alpha); near(24f, at(0f).dy); near(0.4f, at(0f).scale)
        near(1f, at(0.18f).alpha); near(-10f, at(0.18f).dy); near(1.05f, at(0.18f).scale)
        near(-4f, at(0.30f).dy); near(1f, at(0.30f).scale)
        near(-14f, at(0.80f).dy); near(1f, at(0.80f).alpha)
        near(0f, at(1f).alpha); near(-34f, at(1f).dy); near(0.96f, at(1f).scale)
        assertTrue("on its way in it is partly seen", at(0.05f).alpha in 0.01f..0.99f)
        near(0f, PartyMotion.hop(-1f).alpha)
        near(0f, PartyMotion.hop(2f).alpha)
        for (f in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) {
            val still = PartyMotion.hop(f, still = true)
            near(0f, still.dy)
            near(1f, still.scale)
        }
        near(0f, PartyMotion.hop(0f, still = true).alpha)
        near(1f, PartyMotion.hop(0.5f, still = true).alpha)
        near(0f, PartyMotion.hop(1f, still = true).alpha)
    }

    @Test fun `the coin pops in and its sparkles twinkle, with the numbers of the style inside the file`() {
        near(0.2f, PartyMotion.pop(0f).scale); near(-22f, PartyMotion.pop(0f).degrees); near(0f, PartyMotion.pop(0f).alpha)
        val top = PartyMotion.pop(650f * 0.65f)
        near(1.08f, top.scale); near(4f, top.degrees)
        val rest = PartyMotion.pop(650f)
        near(1f, rest.scale); near(0f, rest.degrees); near(1f, rest.alpha)
        near(1f, PartyMotion.pop(5000f).scale)
        // t: 0% and 100% faint and small, 45% whole and a little bigger; b and c run 0.7 s and 1.3 s ahead.
        near(0.12f, PartyMotion.twinkle(0f, 'a').alpha); near(0.3f, PartyMotion.twinkle(0f, 'a').scale)
        near(1f, PartyMotion.twinkle(900f, 'a').alpha); near(1.1f, PartyMotion.twinkle(900f, 'a').scale)
        near(1f, PartyMotion.twinkle(200f, 'b').alpha)
        near(1f, PartyMotion.twinkle(1600f, 'c').alpha)
        near(PartyMotion.twinkle(300f, 'a').alpha, PartyMotion.twinkle(2300f, 'a').alpha)
    }

    @Test fun `a picture stands on the tap and stays inside the screen`() {
        // In the middle: its bottom middle on the tap.
        assertEquals(Offset(450f, 800f), PartyMotion.place(Offset(500f, 1000f), 100f, 200f, 1080f, 2000f, 8f))
        // At an edge it is kept inside (place in celebrate.js).
        assertEquals(Offset(8f, 8f), PartyMotion.place(Offset(0f, 0f), 100f, 200f, 1080f, 2000f, 8f))
        assertEquals(Offset(972f, 1792f), PartyMotion.place(Offset(1080f, 2500f), 100f, 200f, 1080f, 2000f, 8f))
    }

    // ---------- which picture ----------

    @Test fun `never the same picture twice in a row, and the one fetched ahead is the one shown`() {
        val pick = PartyPick(Random(7))
        var last = ""
        repeat(600) {
            val name = pick.take(PartySet.ANIMALS)
            assertTrue(name in PartyNames.ANIMALS)
            assertNotEquals(last, name)
            last = name
        }
        // A random that always says the same: the neighbour is taken.
        val stuck = PartyPick(object : Random() {
            override fun nextBits(bitCount: Int) = 0
            override fun nextInt(until: Int) = 3
        })
        assertEquals(PartyNames.PIXEL[3], stuck.take(PartySet.PIXEL))
        assertEquals(PartyNames.PIXEL[4], stuck.take(PartySet.PIXEL))
        assertEquals(PartyNames.PIXEL[3], stuck.take(PartySet.PIXEL))

        val ahead = PartyPick(Random(1))
        val chosen = ahead.ahead(PartySet.ANIMALS)!!
        assertNull("one waits already", ahead.ahead(PartySet.ANIMALS))
        assertNotNull("each set its own", ahead.ahead(PartySet.PIXEL))
        assertEquals(chosen, ahead.take(PartySet.ANIMALS))
        val again = ahead.ahead(PartySet.ANIMALS)!!
        assertNotEquals("not the one just shown", chosen, again)
        // It could not be fetched: the tick chooses anew, and the next warm-up may choose again.
        ahead.missed(PartySet.ANIMALS, again)
        assertNotNull(ahead.ahead(PartySet.ANIMALS))
    }

    // ---------- what the phone keeps ----------

    private fun folder() = File(RuntimeEnvironment.getApplication().cacheDir, "feest-test-${System.nanoTime()}")

    private class Fetch(private val from: File, private val ok: Boolean = true) {
        val asked = ArrayList<String>()
        val give: suspend (String, File, Int) -> Boolean = { path, into, _ ->
            asked += path
            if (ok) {
                into.parentFile?.mkdirs()
                File(from, path.removePrefix("/feest/")).copyTo(into, overwrite = true)
            }
            ok
        }
    }

    @Test fun `a picture is fetched once from the Tick and kept - the next time nothing is asked`() = runBlocking {
        val pictures = PartyPictures(folder(), Dispatchers.Unconfined)
        val fetch = Fetch(feest)
        val art = pictures.load(PartySet.ANIMALS, "abbi", fetch.give)
        assertTrue(art is PartyArt.Coin)
        assertEquals(listOf("/feest/diertjes/abbi.svg"), fetch.asked)
        assertTrue(pictures.file(PartySet.ANIMALS, "abbi").isFile)
        assertTrue(pictures.load(PartySet.ANIMALS, "abbi", fetch.give) is PartyArt.Coin)
        assertEquals("kept: not asked again", 1, fetch.asked.size)
        // Not a name of the set: the server is not asked at all (no path made of what somebody typed).
        assertNull(pictures.load(PartySet.ANIMALS, "../../config", fetch.give))
        assertNull(pictures.load(PartySet.ANIMALS, PartyNames.PIXEL.first { it !in PartyNames.ANIMALS }, fetch.give))
        assertEquals(1, fetch.asked.size)
    }

    @Test fun `no connection, a page instead of a picture or a file that is too big - nothing is kept`() = runBlocking {
        val dir = folder()
        val pictures = PartyPictures(dir, Dispatchers.Unconfined)
        assertNull("no connection", pictures.load(PartySet.ANIMALS, "abbi", Fetch(feest, ok = false).give))
        assertFalse(pictures.file(PartySet.ANIMALS, "abbi").exists())

        val page: suspend (String, File, Int) -> Boolean = { _, into, _ ->
            into.parentFile?.mkdirs()
            into.writeText("<!doctype html><html><body>Log in</body></html>")
            true
        }
        assertNull("a login page", pictures.load(PartySet.ANIMALS, "abbi", page))
        assertFalse("thrown away", pictures.file(PartySet.ANIMALS, "abbi").exists())
        assertNull("a page where an animation should be", pictures.load(PartySet.PIXEL, PartyNames.PIXEL[0], page))
        assertFalse(pictures.file(PartySet.PIXEL, PartyNames.PIXEL[0]).exists())

        val huge: suspend (String, File, Int) -> Boolean = { _, into, _ ->
            into.parentFile?.mkdirs()
            into.writeBytes(ByteArray(PartyPictures.MAX_BYTES.toInt() + 1))
            true
        }
        assertNull("too big", pictures.load(PartySet.PIXEL, PartyNames.PIXEL[0], huge))
        assertFalse(pictures.file(PartySet.PIXEL, PartyNames.PIXEL[0]).exists())
        val empty: suspend (String, File, Int) -> Boolean = { _, into, _ ->
            into.parentFile?.mkdirs()
            into.writeBytes(ByteArray(0))
            true
        }
        assertNull("empty", pictures.load(PartySet.ANIMALS, "abbi", empty))
        assertFalse(pictures.file(PartySet.ANIMALS, "abbi").exists())
    }

    @Test fun `at most sixty pictures per set stay on the phone - the oldest go`() = runBlocking {
        val pictures = PartyPictures(folder(), Dispatchers.Unconfined)
        val fetch = Fetch(feest)
        val names = PartyNames.ANIMALS.take(PartyPictures.MAX_FILES + 5)
        names.forEachIndexed { i, name ->
            assertNotNull(pictures.file(PartySet.ANIMALS, name, fetch.give))
            pictures.file(PartySet.ANIMALS, name).setLastModified(1_700_000_000_000L + i * 60_000L)
        }
        val kept = pictures.file(PartySet.ANIMALS, names.last()).parentFile!!.list()!!.map { it.removeSuffix(".svg") }.toSet()
        assertEquals(PartyPictures.MAX_FILES, kept.size)
        assertEquals("the newest stay", names.takeLast(PartyPictures.MAX_FILES).toSet(), kept)
        // The other set has its own sixty.
        assertNotNull(pictures.file(PartySet.PIXEL, PartyNames.PIXEL[0], fetch.give))
        assertEquals(PartyPictures.MAX_FILES, pictures.file(PartySet.ANIMALS, names.last()).parentFile!!.list()!!.size)
    }

    @Test fun `the pictures go when the account goes from the phone`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val pictures = PartyPictures(Party.dir(context), Dispatchers.Unconfined)
        assertNotNull(pictures.file(PartySet.ANIMALS, "abbi", Fetch(feest).give))
        assertNotNull(pictures.file(PartySet.PIXEL, PartyNames.PIXEL[0], Fetch(feest).give))
        assertTrue(Party.dir(context).isDirectory)
        assertTrue("in the cache of the app, not with its data", Party.dir(context).path.startsWith(context.cacheDir.path))
        Party.wipe(context)
        assertFalse(Party.dir(context).exists())
    }

    @Test fun `every pixel animation of the web app is a small GIF, and one is read and drawn at its own size`() = runBlocking {
        for (name in PartyNames.PIXEL) {
            val file = File(films, "$name.gif")
            val head = file.inputStream().use { input -> ByteArray(10).also { input.read(it) } }
            assertEquals("$name is a GIF", "GIF8", String(head, 0, 4, Charsets.US_ASCII))
            val width = (head[6].toInt() and 0xff) or ((head[7].toInt() and 0xff) shl 8)
            val height = (head[8].toInt() and 0xff) or ((head[9].toInt() and 0xff) shl 8)
            assertTrue("$name is $width × $height", width in 1..PartyPictures.MAX_SIDE && height in 1..PartyPictures.MAX_SIDE)
            assertTrue("$name is ${file.length()} bytes", file.length() in 1..PartyPictures.MAX_BYTES)
            // Shown at twice its size in the frame of the set (160 × 144 dp for 80 × 72).
            assertEquals("$name has the shape of its frame", PartySet.PIXEL.widthDp / PartySet.PIXEL.heightDp, width.toFloat() / height, 0.01f)
        }
        val pictures = PartyPictures(folder(), Dispatchers.Unconfined)
        val film = pictures.load(PartySet.PIXEL, PartyNames.PIXEL[0], Fetch(feest).give)
        assertTrue("read as an animation: $film", film is PartyArt.Film)
        film as PartyArt.Film
        assertEquals(80, film.width)
        assertEquals(72, film.height)
        film.start()
        val frame = film.frame()
        film.stop()
        assertEquals(80, frame.width)
        assertEquals(72, frame.height)
    }
}
