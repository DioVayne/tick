package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.settings.OwnSettings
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
 * What stands around a screen, as in the web app: the field of the search in the place of the title with the bars as they
 * were, driving mode without the bottom bar, and the number at Today that can be switched off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SearchAndDriveTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val drive = Screen.Destination(DriveFeature.DEST)

    private fun app(lang: String, vararg screens: Screen, tick: SampleTick = SampleTick(lang), width: Int = 411, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    @Test fun `the search is a field in the top bar, in the place of the title, and the bars stay`() = both { lang ->
        app(lang, today, tasks) { stack ->
            assertTrue(isHeading(s(R.string.ui_all)))
            click(s(R.string.ui_search))
            assertEquals(Dest.SEARCH, (stack.current as Screen.Destination).id)
            assertFalse("the title gave its place: ${all()}", isHeading(s(R.string.ui_all)))
            val field = place(s(R.string.ui_search))
            assertTrue("in the bar at the top: $field", field.top < 60f)
            assertFalse("no arrow back: the search is closed, not left", has(s(R.string.nat_back)))
            for (button in listOf(R.string.set_title, R.string.ui_theme_dark)) assertTrue("${s(button)}: ${all()}", place(s(button)).top < 60f)
            assertEquals("\"More\" is not where you are", false, selected(s(R.string.bb_more)))

            // Words stay over a turn of the phone; the cross takes them away first, and closes the search after that.
            type(s(R.string.ui_search), "parcel")
            turn(891)
            assertEquals("parcel", text(s(R.string.ui_search)))
            turn(411)
            assertTrue(touchSize(s(R.string.nat_search_clear)) >= 47.9f)
            click(s(R.string.nat_search_clear))
            assertEquals("", text(s(R.string.ui_search)))
            click(s(R.string.nat_search_close))
            assertEquals(tasks, stack.current)
            assertTrue("the title is back", isHeading(s(R.string.ui_all)))
        }
    }

    @Test fun `driving mode has no bottom bar, keeps its own bar, and a new task starts at the top`() = both { lang ->
        app(lang, tasks, drive) { stack ->
            assertFalse("no bottom bar: ${all()}", has(s(R.string.bb_nav)) || has(s(R.string.bb_more)))
            assertTrue("the bar of the list under it: ${all()}", isHeading(s(R.string.ui_all)) && canTap(s(R.string.ui_menu)) && canTap(s(R.string.ui_search)))
            assertFalse(has(s(R.string.nat_back)))
            val at = place(s(R.string.drive_detected))
            val add = s(R.string.ui_new_task) + "\u2026"
            assertTrue("a new task directly under the bar", place(add).top > at.bottom && place(add).top < 300f)
            for (button in listOf(add, s(R.string.drive_not_now), s(R.string.drive_never))) assertTrue("$button: ${touchSize(button)} dp", touchSize(button) >= 52f)
            scroll(600f)
            assertEquals("the bar stays while the tasks scroll", at, place(s(R.string.drive_detected)))
            click(s(R.string.drive_add), last = true)
            assertEquals(Dest.ADD, (stack.current as Screen.Destination).id)
        }
    }

    @Test fun `the counter that is switched off takes the number at Today away`() = both { lang ->
        val tick = SampleTick(lang)
        app(lang, tasks, tick = tick) { stack ->
            assertFalse("a number: ${all()}", has(s(R.string.bb_today)))
            stack.push(Screen.Destination(Dest.SETTINGS, OwnSettings.COUNTER))
            settle()
            assertEquals(true, switchedOn(s(R.string.set_badge)))
            click(s(R.string.set_badge))
            assertFalse(tick.look.look.value.counter)
            back()
            assertTrue("only its name: ${all()}", has(s(R.string.bb_today)))
        }
    }
}
