package nl.detussenpartij.tick.ui

import android.content.Context
import android.view.KeyEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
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
import org.robolectric.annotation.GraphicsMode

/**
 * The card for a new task in the list, where the bar "New task…" is, with the tasks under it in reach; and what
 * closes it and what does not. The rules are those of public/composer.js on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TopCardTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = context.getString(id, *args)

    private val list = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val card = Screen.Destination(Dest.ADD, TaskView.All.arg)
    private val field = "New task"
    private val bar get() = s(R.string.ui_new_task_placeholder)
    private val first = "Prepare the team meeting"

    private fun app(vararg over: Screen, tick: SampleTick = SampleTick("en"), width: Int = 411, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(listOf<Screen>(list) + over)
        appStage(tick, "en", width = width, fontScale = fontScale, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun SampleTick.made(title: String): List<Task> = runBlocking { repo.openTasks.first() }.filter { it.title == title }

    @Test fun `the bar opens in its own place, with the tasks under it`() {
        for (width in listOf(411, 1000)) app(width = width) { stack ->
            val before = place(bar)
            click(bar)
            assertEquals(listOf<Screen>(list, card), stack.screens)
            assertEquals("no sheet: ${panes()}", emptyList<String>(), panes())
            val at = spot(field)
            assertTrue("in the place of the bar: $before, $at", at.top >= before.top - 1 && at.bottom <= before.bottom + 1)
            assertTrue("the tasks are under it: ${all()}", inView(first) && canTap(first) && place(first).top > at.bottom)
            key(KeyEvent.KEYCODE_X)
            assertEquals("ready to type", "x", text(field).lowercase())
            assertTrue("and still there while typing", inView(first) && place(first).top > place("Save").bottom)
        }
    }

    @Test fun `plus opens it there too, from wherever the list was scrolled to`() = app { stack ->
        scroll(700f)
        assertFalse(inView(bar))
        click(field)
        assertEquals(listOf<Screen>(list, card), stack.screens)
        assertTrue("the list went to its top: ${all()}", inView(bar))
        type(field, "Sort the shed")
        scroll(700f)
        assertFalse(inView("Save"))
        // Once more: the same card, back in view, and the cursor in it.
        tap(205f, 840f)
        assertEquals(listOf<Screen>(list, card), stack.screens)
        assertTrue(all().toString(), inView("Save"))
        key(KeyEvent.KEYCODE_S)
        assertEquals("Sort the sheds", text(field))
    }

    @Test fun `Save closes the card and shows the list, with the new task in it`() {
        val tick = SampleTick("en")
        app(tick = tick) { stack ->
            click(bar)
            type(field, "Sort the shed")
            click("Save")
            assertEquals(listOf<Screen>(list), stack.screens)
            assertFalse(has("Save"))
            assertTrue("the bar is back: ${all()}", isButton(bar) && has("Sort the shed"))
            key(KeyEvent.KEYCODE_X)
            click(bar)
            assertEquals("nothing is typed in a card that closed", "", text(field))
        }
        assertEquals(1, tick.made("Sort the shed").size)
    }

    @Test fun `Enter saves and leaves the empty field ready for the next task`() {
        for (send in listOf<AppStage.() -> Unit>({ enter(field) }, { key(KeyEvent.KEYCODE_ENTER) })) {
            val tick = SampleTick("en")
            app(tick = tick) { stack ->
                click(bar)
                type(field, "Sort the shed")
                send()
                assertEquals(listOf<Screen>(list, card), stack.screens)
                assertEquals("", text(field))
                assertFalse("folded to its field: ${all()}", has("Save") || has("Remind me…"))
                key(KeyEvent.KEYCODE_B)
                assertEquals("b", text(field).lowercase())
                assertTrue(has("Save") && has("Remind me…"))
                type(field, "Buy a rake")
                send()
                // Nothing typed: nothing is made, and the field stays.
                send()
                assertEquals(listOf<Screen>(list, card), stack.screens)
            }
            assertEquals(listOf(1, 1, 0), listOf("Sort the shed", "Buy a rake", "").map { tick.made(it).size })
        }
    }

    @Test fun `Shift and Enter saves and opens the task`() {
        val tick = SampleTick("en")
        app(tick = tick) { stack ->
            click(bar)
            type(field, "Sort the shed")
            key(KeyEvent.KEYCODE_ENTER, shift = true)
            settle()
            val made = tick.made("Sort the shed").single()
            assertEquals(listOf<Screen>(list, Screen.Destination(Dest.TASK, made.id)), stack.screens)
        }
    }

    @Test fun `with nothing typed a tap in the list folds it up, with something typed it stays`() = app { stack ->
        click(bar)
        val row = place(first)
        tap(row.right - 60f, (row.top + row.bottom) / 2)
        val task = Screen.Destination(Dest.TASK, "meeting")
        assertEquals("the task opened, the empty card is gone", listOf<Screen>(list, task), stack.screens)
        back()
        click(bar)
        type(field, "Sort the shed")
        click(first)
        assertEquals(listOf<Screen>(list, card, task), stack.screens)
        back()
        assertEquals("Sort the shed", text(field))
        key(KeyEvent.KEYCODE_X)
        assertEquals("the keyboard does not come back by itself", "Sort the shed", text(field))
        back()
        assertEquals(listOf<Screen>(list), stack.screens)
        click(bar)
        assertEquals("kept for the next time", "Sort the shed", text(field))
    }

    @Test fun `a tap in the list under the card ends the typing, and does what it does`() = app { stack ->
        click(bar)
        type(field, "Sort the shed")
        val at = spot("Pay the energy bill")
        tap((at.left + at.right) / 2, (at.top + at.bottom) / 2)
        assertEquals(listOf<Screen>(list, card, Screen.Destination(Dest.TASK, "bill")), stack.screens)
        back()
        assertEquals("Sort the shed", text(field))
    }

    @Test fun `what was typed outlives a turn, a change of theme and a list that is scrolled away`() = app { _ ->
        click(bar)
        type(field, "Sort the shed")
        click(s(R.string.add_more).takeIf(::has) ?: s(R.string.nat_add_more))
        click(s(R.string.add_subtasks))
        type(s(R.string.add_subtasks), "Sweep")
        fun same(how: String) {
            assertEquals(how, "Sort the shed", text(field))
            assertEquals(how, "Sweep", text(s(R.string.add_subtasks)))
        }
        scroll(3000f)
        scroll(-3000f)
        same("scrolled")
        turn(891)
        same("on its side")
        turn(411)
        same("upright")
        look(night = true)
        same("dark")
    }

    @Test fun `a picker lies over the whole screen, and the card is there again after it`() = app { stack ->
        click(bar)
        type(field, "Sort the shed")
        click("Remind me…")
        assertEquals(listOf(s(R.string.when_title)), panes())
        assertFalse("the list is out of reach: ${all()}", has(first) || has("Save"))
        back()
        assertEquals(listOf<Screen>(list, card), stack.screens)
        assertTrue(has(first) && has("Save"))
        key(KeyEvent.KEYCODE_X)
        assertTrue("the cursor is back in the field", text(field).endsWith("x", ignoreCase = true))
    }

    @Test fun `the week grid lies over the card, and the card has its text and picks after a pick, a close and a turn`() {
        val grid = s(R.string.apick_other)
        for (width in listOf(411, 1000)) {
            val tick = SampleTick("en")
            app(tick = tick, width = width) { stack ->
                click(bar)
                // Nothing typed yet: the empty card does not fold up behind the grid.
                click("Remind me…")
                assertTrue(all().toString(), canClick(grid))
                assertFalse("the list and the card are out of reach: ${all()}", has(first) || has(field))
                click(s(R.string.apick_close))
                assertEquals(listOf<Screen>(list, card), stack.screens)
                assertFalse(has(grid))
                click("Remind me…")
                click("tomorrow 12:00")
                assertEquals(listOf<Screen>(list, card), stack.screens)
                val set = all().first { it.startsWith("Remind me Thu, 10 Jan, 12:00") }
                type(field, "Sort the shed")
                click(all().first { it.startsWith("In Inbox") })
                click("Work")
                // Again, and closed without a pick, after the phone was turned with the grid open.
                click(set)
                assertTrue(canClick(grid))
                turn(if (width == 411) 891 else 700)
                assertTrue("the grid is still there: ${all()}", canClick(grid))
                turn(width)
                back()
                assertFalse(has(grid))
                assertEquals("Sort the shed", text(field))
                assertTrue("the picks are there: ${all()}", has(set) && all().any { it.startsWith("In Work") })
                // On its side a phone is only as high as the card with its lines.
                if (width == 411) assertTrue("the list is under it: ${all()}", has(first))
                click("Save")
                assertEquals(listOf<Screen>(list), stack.screens)
            }
            val made = tick.made("Sort the shed").single()
            assertEquals(listOf("Work", "2030-01-10T11:00:00Z"), listOf(made.list, made.remindAt.toString()))
        }
    }

    // With real letters: without them a word is only a few pixels wide.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun `with large text on a small phone all of it can be reached`() = app(width = 320, fontScale = 2f) { _ ->
        click(field)
        type(field, "Sort the shed and bring what is broken to the yard")
        assertTrue(all().toString(), has("Remind me…") && has("Save") && has("Cancel"))
        assertTrue("Save ${place("Save")}, Cancel ${place("Cancel")}, ${spot(field)}", touchSize("Save") >= 48f && touchSize("Cancel") >= 48f)
        assertTrue("room for what is typed: ${spot(field)}", spot(field).width > 200f)
        assertEquals("nothing cut", emptyList<String>(), cut())
    }
}
