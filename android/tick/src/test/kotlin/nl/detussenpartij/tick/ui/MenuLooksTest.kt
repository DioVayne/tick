package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The menus of a task (its list, repeat, a Home Assistant trigger) and the lines of the card, as the web app lays them out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuLooksTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun card(tick: SampleTick, act: AppStage.() -> Unit) {
        val stack = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)))
        appStage(tick, content = { Shell(tick.features, stack) }) {
            click(s(R.string.ui_new_task_placeholder))
            type(s(R.string.ui_new_task), "Sort the shed")
            act()
        }
    }

    private fun AppStage.cancelInTheMiddle() = assertEquals("Cancel stands in the middle", 411f / 2, spot(s(R.string.dialog_cancel), last = true).center.x, 1.5f)

    @Test fun `choosing a list has no heading, and New list and Cancel under the lists`() {
        for (lang in listOf("en", "nl")) card(SampleTick(lang)) {
            click(all().first { it.startsWith(s(R.string.add_in) + " ") })
            assertEquals("a screen reader hears it", listOf(s(R.string.lists_pick)), panes())
            assertFalse("no heading: ${all()}", isHeading(s(R.string.lists_pick)))
            assertTrue(isSelected("Inbox"))
            val new = spot(s(R.string.lists_new_list))
            assertTrue("under the lists", new.top > spot(if (lang == "nl") "Werk" else "Work", last = true).bottom)
            assertTrue(spot(s(R.string.dialog_cancel), last = true).top > new.bottom)
            assertTrue("at the left, without a plus before it: $new", new.left < 24f)
            cancelInTheMiddle()
            for (line in listOf("Inbox", s(R.string.lists_new_list), s(R.string.dialog_cancel))) assertTrue(line, touchSize(line) >= 48f)
            click(s(R.string.dialog_cancel))
            assertTrue(has(s(R.string.ui_add)))
        }
    }

    @Test fun `repeat has Cancel in the middle, and the end date over the whole width`() = card(SampleTick("en")) {
        click(s(R.string.add_repeat))
        cancelInTheMiddle()
        click("Custom…")
        val label = spot(s(R.string.rep_ends))
        val date = place("Pick a date")
        assertTrue("under its label: $label, $date", date.top >= label.bottom)
        assertTrue("over the whole width: $date", date.width > 411f - 60f)
        assertTrue(touchSize("Pick a date") >= 48f)
    }

    @Test fun `a trigger is chosen under one sentence, with Done at the left and Cancel in the middle`() = card(LinesTick("en").tick) {
        click(s(R.string.hatrigger_add))
        assertEquals(listOf(s(R.string.hatrigger_menu)), panes())
        assertFalse("no heading: ${all()}", isHeading(s(R.string.hatrigger_menu)))
        assertTrue(has(s(R.string.hatrigger_menu_hint)))
        val done = spot(s(R.string.hatrigger_done))
        assertTrue("$done", done.left < 80f)
        assertTrue("the button is as wide as the menu", place(s(R.string.hatrigger_done)).width > 411f - 60f)
        assertTrue(spot(s(R.string.dialog_cancel), last = true).top > done.bottom)
        cancelInTheMiddle()
        for (line in listOf(s(R.string.hatrigger_done), s(R.string.dialog_cancel))) assertTrue(line, touchSize(line) >= 48f)
    }

    @Test fun `the lines of the card stand 44 apart, and none lies over another`() = card(SampleTick("en")) {
        val lines = listOf(s(R.string.add_when), s(R.string.add_repeat), s(R.string.add_place)).map(::place)
        for ((above, under) in lines.zipWithNext()) {
            assertEquals("$above, $under", 44f, under.top - above.top, 0.6f)
            assertTrue("$above, $under", under.top >= above.bottom - 0.6f)
        }
    }

    @Test fun `on a tablet held upright repeat and the triggers come from the bottom over the whole width, and on its side in the middle`() = card(LinesTick("en").tick) {
        for ((width, height) in listOf(915 to 411, 800 to 1280)) {
            turn(width, height)
            click(s(R.string.add_repeat))
            assertTrue("$width: ${place("Every day")}", place("Every day").width > width - 60f)
            click("Custom…")
            val days = listOf("Monday", "Sunday").map(::place)
            assertEquals("the days stand in one line: $days", days[0].top, days[1].top, 0.6f)
            assertTrue(place("Pick a date").width > width - 60f)
            click("Pick a date")
            val heading = spot(s(R.string.rep_ends), last = true)
            assertTrue("the calendar stands in the middle and is not pulled wide: $heading in $width", heading.left > width / 2f - 215f)
            back()
            back()
            back()
            click(s(R.string.hatrigger_add))
            assertTrue(place(s(R.string.hatrigger_done)).width > width - 60f)
            back()
        }
        turn(1280, 800)
        click(s(R.string.add_repeat))
        assertTrue("${place("Every day")}", place("Every day").width < 400f)
    }
}
