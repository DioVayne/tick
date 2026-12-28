package nl.detussenpartij.tick.ui

import android.graphics.BitmapFactory
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.RowSection
import nl.detussenpartij.tick.core.tasklist.TaskList
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberTaskData
import nl.detussenpartij.tick.feature.calendar.AgendaLine
import nl.detussenpartij.tick.feature.calendar.TaskLine
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Holding a task: its menu is there while the finger is still down, as on the home screen of a phone. Letting go
 * neither closes it nor chooses anything; moving on closes it and drags the task.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowHoldTest {
    /** What the fingers feel, in order. */
    private val felt = mutableListOf<HapticFeedbackType>()
    private val haptic = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            felt += hapticFeedbackType
        }
    }

    private fun list(sortable: Boolean = true, view: TaskView = HOME, act: AppStage.(SampleTick) -> Unit) {
        val tick = SampleTick("en")
        appStage(tick, dialogs = true, content = {
            val data = rememberTaskData()
            val model by remember(data) { data.list(view) }.collectAsState(null)
            model?.let { m ->
                CompositionLocalProvider(LocalListActions provides tick.listActions, LocalHapticFeedback provides haptic) {
                    TaskList(remember(m.rows) { listOf(RowSection("open", m.rows)) }, m.tray, rememberRowActions(data, view, sortable), onUndo = {}, onRefresh = {})
                }
            }
        }) { act(tick) }
    }

    private fun order(tick: SampleTick) = runBlocking { tick.repo.openTasks.first().filter { it.list == "Home" && it.parentId == null }.sortedBy { it.position }.map { it.id } }
    private fun open(tick: SampleTick) = runBlocking { tick.repo.openTasks.first().map { it.id }.toSet() }

    /** How far a finger may go before it is on its way, in dp. */
    private val AppStage.slop: Float get() = ViewConfiguration.get(activity).scaledTouchSlop / activity.resources.displayMetrics.density

    private val AppStage.menu: Boolean get() = has(DELETE)

    @Test fun `the menu is there while the finger is still down, and stays when it lets go`() = list { tick ->
        val before = tick.task("vitamins")
        val row = spot(VITAMINS)
        finger(row.center.x, row.center.y) {
            assertFalse("not at once", menu)
            hold()
            assertTrue("the finger is still down: ${all()}", menu)
            assertEquals("one tick in the fingers", listOf(HapticFeedbackType.LongPress), felt)
            up()
        }
        assertTrue("and after it let go: ${all()}", menu)
        repeat(5) { settle() }
        assertTrue(menu)
        assertEquals("nothing was chosen", before, tick.task("vitamins"))
        assertEquals(START, order(tick))
        assertEquals("no second one", listOf(HapticFeedbackType.LongPress), felt)
        click(PIN)
        assertFalse("chosen: it closes", menu)
        assertTrue(tick.task("vitamins").pinned)
    }

    @Test fun `moving on closes the menu and drags the task`() = list { tick ->
        val from = spot(CALL)
        val to = spot(PLANTS)
        finger(from.center.x, from.center.y) {
            hold()
            assertTrue(menu)
            by(0f, slop + 4f, steps = 6)
            assertFalse("it goes with the finger: ${all()}", menu)
            to(from.center.x, to.center.y + 6f)
            assertFalse(menu)
            up()
        }
        assertFalse("no menu after the drop either", menu)
        assertEquals(listOf("vitamins", "plants", "call", "birthday"), order(tick))
        assertEquals("one tick for the hold, not one more for the drag", 1, felt.count { it == HapticFeedbackType.LongPress })
    }

    @Test fun `a hand that trembles a little keeps the menu`() = list { tick ->
        val row = spot(VITAMINS)
        finger(row.center.x, row.center.y) {
            hold()
            repeat(6) {
                by(2f, 3f, steps = 2)
                by(-2f, -3f, steps = 2)
            }
            assertTrue("36 dp back and forth, never more than 3 away: ${all()}", menu)
            up()
        }
        assertTrue(menu)
        assertEquals(START, order(tick))
    }

    @Test fun `sideways the menu stays, and the row does not go along`() = list { tick ->
        val row = spot(VITAMINS)
        finger(row.center.x, row.center.y) {
            hold()
            by(-150f, 0f)
            assertTrue(menu)
            assertEquals(row.left, spot(VITAMINS).left, 0.5f)
            up()
        }
        assertTrue(menu)
        assertTrue("not swiped away", "vitamins" in open(tick))
    }

    @Test fun `a swipe, scrolling and a tap open no menu`() = list(view = TaskView.All) { tick ->
        val row = spot(CALL)
        finger(row.center.x, row.center.y) {
            by(60f, 0f)
            hold()
            assertFalse("a swipe that stands still", menu)
            by(-60f, 0f)
            up()
        }
        finger(row.center.x, row.center.y) {
            by(0f, -40f)
            hold()
            assertFalse("scrolling that stands still", menu)
            up()
        }
        assertFalse(menu)
        assertTrue("call" in open(tick))
        assertEquals("nothing was held", 0, felt.count { it == HapticFeedbackType.LongPress })
    }

    @Test fun `the dots open no menu, however long they are held`() = list { tick ->
        val row = spot(CALL)
        finger(21f, row.center.y) {
            hold()
            assertFalse(menu)
            up()
        }
        assertFalse(menu)
        assertEquals(START, order(tick))
    }

    @Test fun `where the order is not your own the menu stays however the finger moves`() = list(sortable = false) { tick ->
        val row = spot(VITAMINS)
        finger(row.center.x, row.center.y) {
            hold()
            assertTrue(menu)
            by(0f, 90f)
            assertTrue(menu)
            up()
        }
        assertTrue(menu)
        assertEquals(START, order(tick))
        assertEquals(1, felt.size)
    }

    @Test fun `a menu that was closed under the finger does not turn into a drag`() = list { tick ->
        val row = spot(CALL)
        finger(row.center.x, row.center.y) {
            hold()
            click(PIN) // With another finger.
            assertFalse(menu)
            by(0f, 90f)
            assertFalse(menu)
            up()
        }
        assertFalse(menu)
        assertTrue(tick.task("call").pinned)
        assertEquals("still in its place", START, order(tick))
    }

    @Test fun `when the phone takes the gesture away the menu stays`() = list { tick ->
        val row = spot(CALL)
        finger(row.center.x, row.center.y) {
            hold()
            cancel()
        }
        assertTrue(menu)
        assertEquals(START, order(tick))
    }

    @Test fun `with two fingers on the list there is a menu, but nothing is dragged`() = list { tick ->
        val row = spot(CALL)
        finger(row.center.x, row.center.y) {
            another(row.center.x + 60f, spot(BIRTHDAY).center.y)
            hold()
            assertTrue(menu)
            by(0f, 90f)
            up()
        }
        assertEquals(START, order(tick))
    }

    @Test fun `new rows leave the menu open, and a task that goes takes it along for good`() = list { tick ->
        val row = spot(VITAMINS)
        tap(row.center.x, row.center.y, hold = true)
        assertTrue(menu)
        runBlocking { tick.repo.deleteTask("birthday") }
        settle()
        assertTrue("another task went: ${all()}", menu)
        runBlocking { tick.repo.deleteTask("vitamins") }
        settle()
        assertFalse("the task itself went: ${all()}", menu)
        runBlocking { tick.repo.restoreTask("vitamins") }
        settle()
        assertTrue(has(VITAMINS))
        assertFalse("it is back, its menu is not: ${all()}", menu)
    }

    @Test fun `a task that goes from under the finger is not dragged`() = list { tick ->
        val row = spot(CALL)
        finger(row.center.x, row.center.y) {
            hold()
            runBlocking { tick.repo.deleteTask("call") }
            settle()
            assertFalse(menu)
            by(0f, 90f)
            up()
        }
        assertEquals(listOf("vitamins", "plants", "birthday"), order(tick))
    }

    @Test fun `new rows while the finger holds, and then the drag starts from where the task stands now`() = list { tick ->
        val row = spot(PLANTS)
        finger(row.center.x, row.center.y) {
            hold()
            runBlocking { tick.repo.deleteTask("call") }
            settle()
            assertTrue(menu)
            val now = spot(PLANTS)
            assertTrue("it moved up", now.top < row.top - 30f)
            by(0f, slop + 4f, steps = 6)
            assertEquals("as far from its new place as the finger went", now.top + slop + 4f, spot(PLANTS).top, 1f)
            by(0f, -slop - 4f, steps = 6)
            up()
        }
        assertEquals(listOf("vitamins", "plants", "birthday"), order(tick))
    }

    @Test fun `a screen reader opens it by holding, too`() = list { _ ->
        longClick(VITAMINS)
        assertTrue(menu)
        settle()
        assertTrue(menu)
    }

    @Test fun `a held task is lit while its menu is open`() = list { _ ->
        val row = spot(VITAMINS)
        val before = drawn(VITAMINS)
        val other = drawn(CALL)
        finger(row.center.x, row.center.y) {
            hold()
            assertFalse("while it is held", drawn(VITAMINS).contentEquals(before))
            up()
        }
        assertFalse("and after", drawn(VITAMINS).contentEquals(before))
        assertTrue("another one is not", drawn(CALL).contentEquals(other))
        closeMenu()
        assertFalse(menu)
        repeat(10) { settle() } // The mark of the finger fades.
        assertTrue("not any more", drawn(VITAMINS).contentEquals(before))
    }

    /** The pixels of the words [name] on the whole screen, with the windows over it. */
    private fun AppStage.drawn(name: String): IntArray {
        val file = File.createTempFile("tick-hold", ".png")
        try {
            captureScreen(file)
            val screen = BitmapFactory.decodeFile(file.path)
            val dp = activity.resources.displayMetrics.density
            val at = spot(name)
            val width = (at.width * dp).toInt()
            val height = (at.height * dp).toInt()
            return IntArray(width * height).also { screen.getPixels(it, 0, width, (at.left * dp).toInt(), (at.top * dp).toInt(), width, height) }
        } finally {
            file.delete()
        }
    }

    /** Back, with the menu on top: its window takes it. */
    private fun AppStage.closeMenu() {
        val window = WindowInspector.getGlobalWindowViews().first { it !== activity.window.decorView }
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) window.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_BACK))
        settle()
    }

    @Test fun `in the calendar the menu is there during the hold as well`() {
        val tick = SampleTick("en")
        var ticked = 0
        var opened = 0
        appStage(tick, dialogs = true, content = {
            CompositionLocalProvider(LocalHapticFeedback provides haptic) {
                Column { TaskLine(AgendaLine.OfTask("t:plants", remember { tick.task("plants") }, "17:00", null, tickable = true), onOpen = { opened++ }, onTick = { ticked++ }) }
            }
        }) {
            // The time stands before the name, in the same words.
            val name = all().first { PLANTS in it }
            val check = "Complete: $PLANTS"
            val row = spot(name)
            finger(row.left + 40f, row.center.y) {
                hold()
                assertTrue("the finger is still down: ${all()}", has(check))
                assertEquals(listOf(HapticFeedbackType.LongPress), felt)
                by(0f, 5f)
                up()
            }
            assertTrue("and after it let go", has(check))
            assertEquals("nothing chosen, nothing opened", 0 to 0, ticked to opened)
            click(check)
            assertEquals(1, ticked)
            assertFalse(has(check))
        }
    }

    private companion object {
        val HOME = TaskView.OneList("Home")
        val START = listOf("call", "vitamins", "plants", "birthday")
        const val CALL = "Call Sanne about the weekend"
        const val VITAMINS = "Take the vitamins"
        const val PLANTS = "Water the plants"
        const val BIRTHDAY = "Plan Sam's birthday: order the cake, send the invitations and think of a present"
        const val DELETE = "Delete"
        const val PIN = "Pin to the top"
    }
}
