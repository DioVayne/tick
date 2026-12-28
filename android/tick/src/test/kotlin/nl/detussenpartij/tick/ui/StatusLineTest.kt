package nl.detussenpartij.tick.ui

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * "Saving…", "offline" and "Not saved yet – no connection" stand at the foot of the top bar, in a place that is always
 * free for them (`#net` in public/style.css, test/rust-regel.test.ts): nothing on any screen moves when the line comes,
 * changes or goes, it lies over nothing, and no button lies under it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StatusLineTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
    private val offline get() = s(R.string.render_offline)
    private val waits get() = s(R.string.render_pending_offline)
    private val saving get() = s(R.string.render_pending)

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    private fun app(tick: SampleTick, screen: Screen, width: Int = 411, height: Int = 891, fontScale: Float = 1f, lang: String = "en", act: AppStage.() -> Unit) {
        val stack = BackStack(listOf(today, screen).distinct())
        appStage(tick, lang = lang, width = width, height = height, fontScale = fontScale, content = { Shell(tick.features, stack) }) { act() }
    }

    /** Where everything that is on the screen stands, but the line itself. */
    private fun AppStage.places(): Map<String, Rect> = (all().toSet() - setOf(offline, waits, saving)).filter { inView(it) }.associateWith { spot(it) }

    private fun AppStage.buttons(): List<Rect> = listOf(R.string.ui_search, R.string.ui_menu, R.string.ui_theme_dark).map(::s).filter { canTap(it) }.map { place(it) }

    private fun SampleTick.connection(on: Boolean) {
        server.offline = !on
        runBlocking { repo.refresh() }
    }

    @Test fun `nothing moves when the line comes, changes and goes, on every screen, in every window and with every size of letter`() {
        val screens = listOf(today, tasks, Screen.Destination(Dest.TASKS, TaskView.Done.arg)) + listOf(Dest.TRASH, "calendar", "manager", "help", Dest.SETTINGS).map { Screen.Destination(it) } +
            Screen.Destination(Dest.SETTINGS, "display")
        val windows = listOf(Triple(411, 891, 1f), Triple(411, 891, 1.3f), Triple(411, 891, 2f), Triple(800, 1100, 1f), Triple(891, 411, 1f), Triple(1280, 800, 1f), Triple(1280, 800, 2f))
        for ((width, height, letters) in windows) for (screen in screens) {
            if (letters != 1f && screen != tasks && screen.id != Dest.SETTINGS) continue
            val tick = SampleTick()
            app(tick, screen, width, height, letters) {
                val where = "$screen at $width x $height, letters $letters"
                val still = places()
                assertTrue("$where: ${all()}", still.size > 3 && !has(offline))
                tick.connection(false)
                settle()
                assertTrue("$where: ${all()}", inView(offline) && isSaid(offline))
                assertFalse("not a button", canClick(offline))
                val line = spot(offline)
                assertTrue("$where: $line under the buttons ${buttons()}", buttons().all { it.bottom <= line.top + 0.5f })
                val now = places()
                assertEquals("$where: only the line is new", still, now.filterKeys { it in still })
                tick.connection(true)
                settle()
                assertFalse(where, has(offline))
                assertEquals("$where: and it is gone", still, places().filterKeys { it in still })
            }
        }
    }

    @Test fun `a change that waits and one that takes long are said at the same place`() {
        val tick = SampleTick()
        app(tick, Screen.Destination("help")) {
            val still = places()
            tick.connection(false)
            settle()
            val line = spot(offline)
            runBlocking { tick.repo.editTask("passport") { put("title", "Renew it") } }
            settle()
            assertEquals("the same place: ${all()}", line, spot(waits))
            assertFalse(has(offline))
            assertEquals(still, places().filterKeys { it in still })
            tick.connection(true)
            settle()
            assertFalse("sent, so nothing waits: ${all()}", has(waits))
            assertEquals(still, places().filterKeys { it in still })
            // The server takes its time.
            val gate = tick.slow { it.method == "PATCH" }
            val sending = Thread { runBlocking { tick.repo.editTask("passport") { put("title", "Renew the passport") } } }.apply { start() }
            gate.arrived()
            settle()
            assertFalse("not at once", has(saving))
            rest(2_200)
            assertEquals("the same place: ${all()}", line, spot(saving))
            assertEquals(still, places().filterKeys { it in still })
            gate.release()
            sending.join(10_000)
            until("it is saved") { !has(saving) }
            assertEquals(still, places().filterKeys { it in still })
        }
    }

    @Test fun `with large letters on a narrow phone it stays one line inside its place`() {
        for (lang in listOf("en", "nl")) for (letters in listOf(1f, 1.3f, 2f)) {
            val tick = SampleTick(lang)
            app(tick, tasks, width = 320, fontScale = letters, lang = lang) {
                tick.connection(false)
                tick.tick("parcel")
                settle()
                val line = spot(waits)
                assertTrue("$lang $letters: $line", line.left >= 0f && line.right <= 320f && line.height in 15.5f..(16.5f * letters))
            }
        }
    }
}
