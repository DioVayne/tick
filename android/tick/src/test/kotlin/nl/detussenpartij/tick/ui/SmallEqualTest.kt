package nl.detussenpartij.tick.ui

import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TellNote
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.settings.DisplayBlock
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/** Small things that are as in the web app: where a message stands and its colour, the bars with Undo, and the like. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SmallEqualTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    private fun shell(tick: SampleTick, lang: String, vararg screens: Screen, width: Int = 411, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }) { act(stack) }
    }

    private fun root(lang: String = "en", dialogs: Boolean = false, tick: SampleTick = SampleTick(lang), act: AppStage.() -> Unit) =
        appStage(tick, lang, dialogs = dialogs, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look) }, act = act)

    // ---------- messages ----------

    @Test fun `a message is a block at the bottom, above the bar and above the keyboard, and goes by itself`() = root {
        val text = s(R.string.set_saved)
        Tell.show(activity, text, ok = true)
        settle()
        val low = spot(text)
        assertTrue("at the bottom: $low", low.top > 700f && low.bottom < 891f)
        assertEquals("in the middle", 411f / 2, low.center.x, 1f)
        keyboard(300f)
        val high = spot(text)
        assertTrue("above the keyboard: $high", high.bottom <= 591f && high.bottom > 500f)
        keyboard(0f)
        rest(Tell.SHORT_MS + 200)
        assertFalse("${all()}", has(text))
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test fun `what went wrong is red and what went well is not`() = root {
        fun red(ok: Boolean): Boolean {
            Tell.show(activity, "Hello there", ok)
            settle()
            val pixels = pixels("Hello there")
            val at = pixels[pixels.size / 2 + 6]
            return (at shr 16 and 0xFF) > (at and 0xFF) + 60
        }
        assertTrue(red(ok = false))
        assertFalse(red(ok = true))
    }

    @Test fun `while no screen of the app is in front it is a toast of the phone`() = root {
        covered {
            Tell.show(activity, s(R.string.set_saved))
            settle()
        }
        assertEquals(s(R.string.set_saved), ShadowToast.getTextOfLatestToast())
        assertFalse(has(s(R.string.set_saved)))
    }

    @Test fun `over a question in a window of its own the message is there too, once`() {
        val tick = SampleTick("en")
        appStage(tick, dialogs = true, content = {
            TellNote(R.string.nat_ok, null)
            TickDialog(onDismiss = {}, title = "Delete the list?") {}
        }) {
            Tell.show(activity, s(R.string.set_online_only))
            settle()
            assertEquals("${all()}", 1, all().count { it == s(R.string.set_online_only) })
            assertTrue(isSaid(s(R.string.set_online_only)))
            assertNull(ShadowToast.getTextOfLatestToast())
        }
    }

    // ---------- the bars with Undo ----------

    @Test fun `the bar after a tick stands right under the last row of a short list`() = both { lang ->
        val tick = SampleTick(lang)
        shell(tick, lang, Screen.Destination(Dest.TASKS, TaskView.OneList(if (lang == "nl") "Thuis" else "Home").arg)) {
            val row = tick.task("call").title
            click(s(R.string.render_check_named, row))
            val undo = place(s(R.string.render_undo_named, row))
            // What stands above it in the list, whatever that is: no empty screen between the two.
            val above = all().filter { it.isNotBlank() && it != row }.map { spot(it) }.filter { it.height > 0 && it.bottom < undo.center.y - 12 }.maxOf { it.bottom }
            assertTrue("right under the rows: $undo, the rows until $above; ${all()}", undo.top - above < 40f && undo.bottom < 600f)
        }
    }

    @Test fun `Deleted is a small block in the middle`() = both { lang ->
        val tick = SampleTick(lang)
        shell(tick, lang, tasks, Screen.Destination(Dest.TASK, "passport")) {
            val title = tick.task("passport").title
            click(s(R.string.detail_delete))
            val word = spot(s(R.string.swipe_deleted))
            val undo = place(s(R.string.render_undo_named, title))
            assertEquals("in the middle", 411f / 2, (word.left - 14f + undo.right + 6f) / 2, 4f)
            assertTrue("as wide as its words", undo.right - word.left < 260f)
        }
    }

    // ---------- the rest ----------

    @Test fun `Tab does not go through the closed menu`() = root {
        repeat(3) { key(KeyEvent.KEYCODE_TAB) }
        key(KeyEvent.KEYCODE_ENTER)
        assertFalse("nothing of the menu was opened: ${all()}", isHeading(s(R.string.help_title)) || isHeading(s(R.string.set_title)))
        assertFalse("not even there: ${all()}", inView(s(R.string.ui_trash)))
        click(s(R.string.bb_more))
        settle()
        assertTrue("the menu opens: ${all()}", canTap(s(R.string.ui_trash)))
    }

    @Test fun `the example of the look stands under the room between tasks, and four choices beside each other on a wide screen`() = both { lang ->
        for (width in listOf(411, 1000)) {
            val tick = SampleTick(lang)
            appStage(tick, lang, width = width, height = 1400, content = { DisplayBlock() }) {
                assertTrue(spot(s(R.string.set_preview_task)).top > place(s(R.string.nat_choice, s(R.string.set_density), s(R.string.set_density_normal))).bottom)
                val themes = listOf(R.string.set_theme_auto, R.string.set_theme_light, R.string.set_theme_dark).map { place(s(R.string.nat_choice, s(R.string.set_theme), s(it))) }
                if (width == 1000) assertEquals("one row: $themes", 1, themes.map { it.top }.toSet().size)
            }
        }
    }

    @Test fun `a task in a shared list can go to somebody who is in that list already`() = both { lang ->
        val share = ShareTick(lang)
        val list = share.share.lists.values.first { l -> l.mine && l.members.any { it.status == "accepted" } }
        val task = share.open().first { it.list == list.name && it.parentId == null }
        shell(share.tick, lang, tasks, Screen.Destination(Dest.TASK, task.id)) {
            click(all().first { "Alex" in it })
            for (member in list.members) assertTrue("${member.person.name}: ${all()}", has(member.person.name))
        }
    }
}
