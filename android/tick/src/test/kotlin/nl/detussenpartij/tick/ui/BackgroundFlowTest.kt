package nl.detussenpartij.tick.ui

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.background.BackgroundFeature
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.screenshots.BackgroundSample
import nl.detussenpartij.tick.screenshots.BackgroundServer
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * The background photo in the app's real shell, drawn: a photo of one colour, so a pixel says whether it is there and
 * what lies on it. The rules without a screen: BackgroundPhotoTest in `:core`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class BackgroundFlowTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int): String = context.getString(id)
    private val red: BackgroundServer.() -> Unit = { picture = BackgroundSample.plain(Color.RED) }
    private val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    @Before fun clean() {
        BackgroundFeature.root(context.filesDir).deleteRecursively()
    }

    @Composable private fun App(tick: SampleTick, vararg stack: Screen.Destination) {
        val back = remember { BackStack(stack.first()).also { b -> stack.drop(1).forEach { b.push(it) } } }
        Shell(tick.features, back, remember { DrawerState(DrawerValue.Closed) })
    }

    private class Shot(private val image: android.graphics.Bitmap, private val density: Float) {
        /** The colour at a place in dp; from the right or the bottom with a negative one. */
        fun at(x: Float, y: Float): Int = image.getPixel(((if (x < 0) image.width / density + x else x) * density).toInt(), ((if (y < 0) image.height / density + y else y) * density).toInt())
    }

    private fun AppStage.shot(): Shot {
        val file = File.createTempFile("tick-bg", ".png")
        try {
            capture(file)
            return Shot(BitmapFactory.decodeFile(file.path), context.resources.displayMetrics.density)
        } finally {
            file.delete()
        }
    }

    private fun near(what: String, expected: Int, found: Int) {
        val off = maxOf(abs(Color.red(expected) - Color.red(found)), abs(Color.green(expected) - Color.green(found)), abs(Color.blue(expected) - Color.blue(found)))
        assertTrue("$what: expected ${Integer.toHexString(expected)}, was ${Integer.toHexString(found)}", off <= 3)
    }

    @Test fun `the photo lies beside the card, and a little of it shines through`() {
        val (tick) = BackgroundSample.tick("en", red)
        appStage(tick, content = { App(tick, all) }) {
            val on = shot()
            near("beside the card", Color.RED, on.at(4f, 500f))
            near("beside the card, right", Color.RED, on.at(-4f, 500f))
            val card = on.at(16f, 700f)
            assertTrue("the card is nearly its own colour: ${Integer.toHexString(card)}", Color.red(card) > 230 && Color.green(card) in 205..245)
        }
        val (dark) = BackgroundSample.tick("en", red)
        appStage(dark, night = true, content = { App(dark, all) }) { near("dimmed in the dark", Color.rgb(140, 0, 0), shot().at(4f, 500f)) }
    }

    @Test fun `on a wide screen the card is as wide as in the web app, with the photo around it`() {
        val (tablet) = BackgroundSample.tick("en", red)
        appStage(tablet, width = 800, content = { App(tablet, all) }) {
            val on = shot()
            // `max-width: min(720px, calc(100% - 24px))`: from 40 to 760, with 12 of photo under it.
            for (x in listOf(37f, -37f)) near("beside the card at $x", Color.RED, on.at(x, 500f))
            for (x in listOf(43f, -43f)) assertTrue("the card at $x", Color.green(on.at(x, 500f)) > 200)
            near("under the card", Color.RED, on.at(400f, -6f))
        }
        val (wide) = BackgroundSample.tick("en", red)
        appStage(wide, width = 1280, content = { App(wide, all) }) {
            val on = shot()
            assertTrue("the menu beside it is nearly its own colour: ${Integer.toHexString(on.at(4f, 700f))}", Color.green(on.at(4f, 700f)) in 190..245)
            // From 1024 px on the card has all the room between the menu and the third column, with 12 of photo around it.
            for (x in listOf(227f, -391f)) near("around the card at $x", Color.RED, on.at(x, 500f))
            for (x in listOf(236f, -400f)) assertTrue("the card at $x", Color.green(on.at(x, 500f)) > 200)
            // The column lets as much of the photo through as the menu (`body.has-bg #detail`).
            assertTrue("the third column: ${Integer.toHexString(on.at(-6f, 700f))}", Color.green(on.at(-6f, 700f)) in 190..245)
            near("the top bar has no surface of its own", Color.RED, on.at(800f, 25f))
        }
    }

    @Test fun `nothing shines through the open drawer`() {
        val colours = listOf<BackgroundServer.() -> Unit>(red, { version = null }).map { setup ->
            clean()
            val (tick) = BackgroundSample.tick("en", setup)
            var seen = emptyList<Int>()
            appStage(tick, content = { Shell(tick.features, remember { BackStack(all) }, remember { DrawerState(DrawerValue.Open) }) }) {
                val on = shot()
                seen = (0..160).map { on.at(2f + it % 8 * 34f, 20f + it * 5f) }
            }
            seen
        }
        assertEquals("the menu is the same with a photo and without", colours[1], colours[0])
    }

    @Test fun `without a photo nothing is different, whatever the reason`() {
        val plain = SampleTick("en")
        var without = 0
        appStage(plain, content = { App(plain, all) }) { without = shot().at(4f, 500f) }
        for ((why, setup) in listOf<Pair<String, BackgroundServer.() -> Unit>>(
            "none chosen" to { version = null },
            "not for the app" to { status = 403 },
            "no storage" to { status = 404 },
            "no picture" to { picture = "hello".toByteArray() },
        )) {
            val (tick, server) = BackgroundSample.tick("en", setup)
            appStage(tick, content = { App(tick, all) }) {
                assertEquals(why, without, shot().at(4f, 500f))
                repeat(3) { runBlocking { tick.repo.refresh() }; settle() }
                assertTrue("$why: ${server.asked}", server.asked.count { it.startsWith("photo") } <= 1)
                assertEquals(why, 1, server.asked.count { it == "settings" })
            }
        }
    }

    @Test fun `a Tick that keeps no files is not asked at all, and has no row`() {
        val (tick, server) = BackgroundSample.tick("en", red)
        tick.features.setServerConfig(nl.detussenpartij.tick.core.feature.ServerConfig(flags = mapOf("webLogin" to true, "attachments" to false)))
        appStage(tick, content = { App(tick, all, Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Display))) }) {
            assertFalse(has(s(R.string.set_background)))
            assertEquals(emptyList<String>(), server.asked)
        }
    }

    @Test fun `the row is there on a Tick that keeps files, also when the app may not have the photo`() {
        for (status in listOf(200, 403)) {
            val (tick) = BackgroundSample.tick("en", { this.status = status })
            appStage(tick, content = { App(tick, all, Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Display))) }) {
                assertTrue(all().toString(), canClick(s(R.string.set_background)))
                assertTrue(has(s(R.string.nat_web_background_note)))
            }
        }
    }

    @Test fun `a login of before the switch-over is told at the row and on its page how the photo comes`() {
        val (tick, server) = BackgroundSample.tick("en", red, kind = "")
        val display = arrayOf(all, Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Display)))
        appStage(tick, content = { App(tick, *display) }) {
            assertTrue(all().toString(), has(s(R.string.nat_web_background_login)))
            click(s(R.string.set_background))
            assertTrue(all().toString(), has(s(R.string.nat_web_background_relogin)) && canClick(s(R.string.nat_web_relogin_button)))
        }
        assertEquals("the server is not asked for what it would refuse", emptyList<String>(), server.asked)
    }

    @Test fun `another photo is there when the settings are asked again, a removed one is gone`() {
        val (tick, server) = BackgroundSample.tick("en", red)
        appStage(tick, content = { App(tick, all) }) {
            near("the first", Color.RED, shot().at(4f, 500f))
            server.picture = BackgroundSample.plain(Color.BLUE)
            server.version = "1893495700000"
            // What the page the photo is chosen on does when it closes.
            runBlocking { tick.repo.settings.load(changed = true) }
            settle()
            near("the second", Color.BLUE, shot().at(4f, 500f))
            server.version = null
            runBlocking { tick.repo.settings.load(changed = true) }
            settle()
            assertNotEquals(Color.BLUE, shot().at(4f, 500f))
            assertEquals(2, server.asked.count { it.startsWith("photo") })
        }
    }

    @Test fun `scrolling, another screen and turning the phone read nothing again`() {
        val (tick, server) = BackgroundSample.tick("en", red)
        appStage(tick, content = { App(tick, all) }) {
            val image = checkNotNull(tick.repo.background.shown.value?.image)
            move(200f, 600f, 200f, 200f)
            click(s(R.string.bb_today))
            turn(891)
            near("on its side", Color.RED, shot().at(4f, 200f))
            turn(411)
            assertSame(image, tick.repo.background.shown.value?.image)
            assertEquals(1, server.asked.count { it.startsWith("photo") })
        }
    }

    @Test fun `after the logout there is no photo on the screen or on the phone`() {
        val (tick) = BackgroundSample.tick("en", red)
        val root = BackgroundFeature.root(context.filesDir)
        appStage(tick, content = { App(tick, all) }) {
            near("there", Color.RED, shot().at(4f, 500f))
            assertEquals(1, root.walkTopDown().count { it.isFile })
            runBlocking { tick.repo.logout(agreed = 0) }
            settle()
            assertNotEquals(Color.RED, shot().at(4f, 500f))
        }
        SyncHooks.runAccountWiped(context, mayReturn = true)
        assertFalse(root.exists())
    }

    @Test fun `switched off it is gone, and back again without asking the server`() {
        val (tick, server) = BackgroundSample.tick("en", red)
        appStage(tick, content = { App(tick, all) }) {
            tick.features.context.user.set("background", false)
            settle()
            assertNotEquals(Color.RED, shot().at(4f, 500f))
            tick.features.context.user.set("background", true)
            settle()
            near("back", Color.RED, shot().at(4f, 500f))
            assertEquals(1, server.asked.count { it.startsWith("photo") })
        }
    }

    @Test fun `an open task covers the list under it, and neither it nor the photo shines through`() {
        val (tick) = BackgroundSample.tick("en", red)
        tick.look.change { it.copy(mode = ThemeMode.Light) }
        appStage(tick, content = { App(tick, all, Screen.Destination(Dest.TASK, "meeting")) }) {
            val on = shot()
            // One even colour at the edge, where the photo lies bare, and further in, where the list has its card.
            near("the panel over the photo and over the card", on.at(3f, 380f), on.at(16f, 380f))
            assertNotEquals(Color.RED, on.at(3f, 380f))
        }
    }
}
