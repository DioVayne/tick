package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.PlanTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What stands around a round of Tidy up, as in the web app (`.mgr-round` in public/manager.js and bottombar.css): the
 * top bar of the page stays, with the gear and light/dark; the bottom bar is away while there is a card, and back at
 * the summary.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoundFrameTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val page = Screen.Destination(ManagerFeature.DEST)
    private val round = Screen.Destination(ManagerFeature.ROUND)

    private fun app(lang: String = "en", width: Int = 411, height: Int = 891, act: AppStage.(BackStack) -> Unit) {
        val plan = PlanTick(lang)
        val stack = BackStack(listOf(today, page, round))
        appStage(plan.tick, lang, width = width, height = height, content = { Shell(plan.tick.features, stack) }) { act(stack) }
    }

    @Test fun `the title, the gear and light or dark stay above a card, without the bottom bar and without an arrow`() = listOf("en", "nl").forEach { lang ->
        app(lang) { stack ->
            assertTrue("a card: ${all()}", has(s(R.string.mgr_progress, 1, 3)))
            assertTrue("the name of the page: ${all()}", isHeading(s(R.string.mgr_title)))
            for (button in listOf(R.string.set_title, R.string.ui_theme_dark)) assertTrue("${s(button)}: ${all()}", canTap(s(button)) && place(s(button)).top < 60f)
            assertFalse("no bottom bar", canTap(s(R.string.bb_more)))
            assertFalse("Stop is the way back", has(s(R.string.nat_back)))
            assertTrue("the card under the bar", place(s(R.string.mgr_stop)).top >= place(s(R.string.set_title)).bottom - 0.5f)

            click(s(R.string.mgr_keep))
            assertTrue(has(s(R.string.mgr_progress, 2, 3)))

            // The week grid lies over all of it.
            click(s(R.string.mgr_plan))
            assertFalse("the gear is under the sheet", canTap(s(R.string.set_title)))
            back()
            assertTrue(canTap(s(R.string.set_title)) && has(s(R.string.mgr_progress, 2, 3)))

            click(s(R.string.mgr_keep))
            click(s(R.string.mgr_keep))
            assertTrue(has(s(R.string.mgr_done)))
            assertTrue("the bar is back at the summary: ${all()}", canTap(s(R.string.bb_more)))
            click(s(R.string.mgr_back))
            assertEquals(today, stack.current)
        }
    }

    @Test fun `the gear takes the place of the round, as in the web app, and what was chosen counts`() = app { stack ->
        click(s(R.string.mgr_keep))
        click(s(R.string.set_title))
        assertEquals(listOf(today, Screen.Destination(Dest.SETTINGS)), stack.screens)
        back()
        assertEquals(today, stack.current)
        click(all().first { it.startsWith(s(R.string.bb_manager)) })
        click(s(R.string.mgr_start))
        assertTrue("two are left: ${all()}", has(s(R.string.mgr_progress, 1, 2)))
    }

    @Test fun `a round that is started again starts at its first card`() = app { stack ->
        click(s(R.string.mgr_keep))
        click(s(R.string.mgr_stop))
        assertEquals(page, stack.current)
        click(s(R.string.mgr_start))
        assertTrue("two are left: ${all()}", has(s(R.string.mgr_progress, 1, 2)))
    }

    @Test fun `on its side and beside the menu the bars stay too`() {
        app(width = 891, height = 411) {
            assertTrue(isHeading(s(R.string.mgr_title)) && canTap(s(R.string.ui_menu)) && canTap(s(R.string.set_title)))
            assertTrue(has(s(R.string.mgr_progress, 1, 3)))
        }
        app(width = 1280, height = 800) {
            assertTrue(isHeading(s(R.string.mgr_title)) && canTap(s(R.string.set_title)))
            assertTrue("the menu beside it stays", canTap(s(R.string.ui_new_list_button)))
            // The week grid is the wide dialog in the middle of the window, over the menu too: not one of the room beside it.
            click(s(R.string.mgr_plan))
            val close = place(s(R.string.apick_close))
            assertTrue("960 dp in the middle: $close", close.right in 1280 / 2f + 480 - 24..1280 / 2f + 480)
            assertFalse("the menu is under it", canTap(s(R.string.ui_new_list_button)))
        }
    }
}
