package nl.detussenpartij.tick.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.TaskArg
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.PlanTick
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
import java.io.File

/**
 * An open task as the web app shows it: over the whole window under 1024 dp (`body.task-open #detail`), and from there
 * on in a third column beside the list (`#app` in public/style.css). With no task open that column has what
 * `emptyPanel` of public/agendagrid.js says: the appointments of today and Tidy up, or "Pick a task".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThirdColumnTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
    private val today = Screen.Destination(Dest.TODAY)
    private val calendar = Screen.Destination(CalendarFeature.DEST)
    private val settings = Screen.Destination(Dest.SETTINGS)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun app(vararg screens: Screen, tick: SampleTick = SampleTick(), width: Int = 1280, height: Int = 800, lang: String = "en", font: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, height = height, fontScale = font, content = {
            CompositionLocalProvider(LocalListActions provides tick.listActions) {
                Shell(tick.features, stack, rememberSaveable(saver = DrawerState.Saver { true }) { DrawerState(DrawerValue.Closed) })
            }
        }) { act(stack) }
    }

    /** The screen as it is drawn: the colour at a place in dp. */
    private fun AppStage.shot(): (Float, Float) -> Int {
        val file = File.createTempFile("tick-column", ".png")
        try {
            capture(file)
            val image = BitmapFactory.decodeFile(file.path)
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            return { x, y -> image.getPixel((x * density).toInt(), (y * density).toInt()) }
        } finally {
            file.delete()
        }
    }

    /** Where the third column starts in a window of [width]. */
    private fun column(width: Int = 1280) = width - 380f
    private val delete: String get() = s(R.string.detail_delete)
    private val events: String get() = s(R.string.tagenda_title)
    private val pick: String get() = s(R.string.ui_pick_task)
    private val addSub: String get() = s(R.string.detail_add_subtask)

    // ---------- under 1024: the whole window ----------

    @Test fun `on a phone on its side and on a smaller tablet an open task takes the whole window`() {
        for ((width, height) in listOf(891 to 411, 640 to 360, 800 to 1280, 1023 to 700)) app(all, task("passport"), width = width, height = height) { stack ->
            val back = place(s(R.string.nat_back) + ": " + s(R.string.ui_all))
            assertTrue("$width: back at $back", back.left < 20f)
            assertTrue("$width: the title of the task ${spot("Renew the passport", last = true)}", spot("Renew the passport", last = true).left < 100f)
            assertTrue("$width: ${place(delete)}", place(delete).right > width - 40f)
            // A tap at the left, where the list shone through before, is a tap on the task.
            tap(8f, height - 120f)
            assertEquals(task("passport"), stack.current)
            back()
            assertEquals(all, stack.current)
        }
    }

    @Test fun `with a camera in the screen the task stands beside it`() = app(all, task("passport"), width = 891, height = 411) {
        val before = place(s(R.string.nat_back) + ": " + s(R.string.ui_all)).left
        notch(48f)
        assertEquals(before + 48f, place(s(R.string.nat_back) + ": " + s(R.string.ui_all)).left, 1f)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun `beside a camera there is no empty strip in the task`() {
        // Over the whole window: the head and the foot go on under the camera, only what is in them stands beside it.
        app(all, task("passport"), width = 891, height = 411) {
            notch(48f)
            val at = shot()
            val head = spot("Renew the passport", last = true).center.y
            assertEquals("the head", at(300f, head - 18f), at(4f, head - 18f))
            assertEquals("the foot", at(300f, place(delete).center.y), at(4f, place(delete).center.y))
            assertTrue("${place(delete)}", place(s(R.string.render_check_named, "Renew the passport")).left >= 48f)
        }
        // In the column the camera is on the other side, beside the menu: the task stands where it stood.
        app(all, task("passport")) {
            val before = listOf(place(delete), place(addSub), spot("Renew the passport", last = true))
            notch(48f)
            assertEquals(before, listOf(place(delete), place(addSub), spot("Renew the passport", last = true)))
            assertTrue("the menu stands beside it", place("Completed").left >= 48f)
        }
    }

    @Test fun `the round buttons never keep the last task from the finger`() {
        for ((width, height) in listOf(800 to 700, 891 to 411)) app(all, width = width, height = height) {
            val done = s(R.string.render_check_named, "")
            repeat(12) { scroll(400f, all().first { it.startsWith(done) }) }
            val rows = all().filter { it.startsWith(done) && inView(it) }.map { place(it).bottom }
            val button = place(s(R.string.ui_new_task))
            assertTrue("$width: the last row ends at ${rows.max()}, the button starts at $button", rows.max() <= button.top)
        }
    }

    @Test fun `on a phone on its side what the card for a new task offers can be reached over the keyboard`() = app(all, width = 891, height = 411) {
        val card = s(R.string.ui_new_task)
        val remind = s(R.string.add_when)
        click(s(R.string.ui_new_task_placeholder))
        keyboard(265f)
        val room = 411f - 265f
        // The bar on top makes room, as it scrolls away in the web app.
        assertFalse("the top bar", has("Dark screen"))
        assertTrue("the field: ${spot(card)}", spot(card).bottom <= room)
        assertTrue("the icons: ${place(remind)}", place(remind).bottom <= room)
        type(card, "Sort the shed")
        for (line in listOf(remind, s(R.string.nat_add_more))) {
            repeat(20) { if (place(line).bottom > room) scroll(40f, card) }
            assertTrue("$line: ${place(line)}", place(line).let { it.bottom <= room && it.top >= 0f })
        }
        assertEquals("Sort the shed", text(card))
        keyboard(0f)
        assertTrue("the bar is there again", has("Dark screen"))
        assertEquals("Sort the shed", text(card))
    }

    // ---------- from 1024: a column ----------

    @Test fun `from 1024 on the open task stands beside the list, which stays in use`() {
        for (width in listOf(1024, 1280, 1600)) app(all, width = width, height = 1000) { stack ->
            click("Pay the energy bill")
            assertEquals(task("bill"), stack.current)
            assertTrue("$width: ${place(delete)}", place(delete).left >= column(width))
            assertTrue("$width: the list is beside it: ${place("Pick up the parcel")}", canTap("Pick up the parcel") && place("Pick up the parcel").right <= column(width))
            // Another task takes its place: one is open at a time, and one step back closes it.
            click("Pick up the parcel")
            assertEquals(listOf<Screen>(all, task("parcel")), stack.screens)
            back()
            assertEquals(listOf<Screen>(all), stack.screens)
        }
    }

    @Test fun `the list is as wide as the room between the menu and the column`() = app(all, task("passport"), width = 1600) {
        val row = place("Pick up the parcel")
        assertTrue("$row", row.left < 221f + 30f && row.right > column(1600) - 40f)
    }

    @Test fun `the column has no way back of its own, only the task a subtask is in`() = app(all, task("meeting")) { stack ->
        assertFalse(all().toString(), all().any { it.startsWith(s(R.string.nat_back)) })
        assertFalse(all().toString(), has("‹ Prepare the team meeting"))
        click("Book a room", last = true)
        assertEquals(task("room"), stack.current)
        click("‹ Prepare the team meeting")
        assertEquals(listOf<Screen>(all, task("meeting")), stack.screens)
    }

    @Test fun `another list closes the task, the same list and a page keep it`() = app(home, task("plants")) { stack ->
        // In the menu, not the title above the list.
        spot("Home").let { tap(it.center.x, it.center.y) }
        assertEquals(listOf<Screen>(home, task("plants")), stack.screens)
        // A page in front of the list: the task stays beside it, and back closes the page first.
        click(s(R.string.bb_calendar))
        assertEquals(calendar, stack.current)
        assertTrue(canTap(delete) && place(delete).left >= column())
        back()
        assertEquals(listOf<Screen>(home, task("plants")), stack.screens)
        click(s(R.string.set_title))
        assertEquals(listOf<Screen>(home, task("plants"), settings), stack.screens)
        assertTrue(canTap(delete))
        back()
        click("Work")
        assertEquals(1, stack.screens.size)
        assertFalse(all().toString(), has(delete))
    }

    @Test fun `a search keeps the task, finds another, and closes by its own button`() = app(all, task("passport")) { stack ->
        click(s(R.string.ui_search))
        assertTrue(canTap(delete))
        type(s(R.string.ui_search), "parcel")
        rest(400)
        click("Pick up the parcel")
        assertTrue(all().toString(), all().any { it == "parcel" })
        assertEquals(task("parcel"), stack.current)
        click(s(R.string.nat_search_close))
        assertEquals(listOf<Screen>(all, task("parcel")), stack.screens)
        assertTrue(canTap(delete))
    }

    @Test fun `a new task is typed in the list while another is open, and back closes the open one`() = app(all, task("passport")) { stack ->
        click(s(R.string.ui_new_task_placeholder))
        type(s(R.string.ui_new_task), "Sweep the path")
        assertTrue("in the list: ${spot("Sweep the path")}", spot("Sweep the path").right < column())
        assertTrue(canTap(delete))
        // A picker of the card lies over the column too.
        click(s(R.string.add_when))
        assertFalse(all().toString(), canTap(delete))
        back()
        assertTrue(canTap(delete))
        assertEquals("Sweep the path", text(s(R.string.ui_new_task)))
        back()
        assertEquals("the task closes, a card with something in it does not", listOf<Screen>(all, Screen.Destination(Dest.ADD, all.arg)), stack.screens)
    }

    @Test fun `deleting the open task leaves the empty column, with one Undo`() = app(all, task("passport"), tick = PlanTick().tick) { stack ->
        assertFalse(has(events))
        click(delete)
        assertEquals(listOf<Screen>(all), stack.screens)
        assertTrue(all().toString(), has(events))
        assertEquals(1, tappable(s(R.string.render_undo)))
    }

    // ---------- what opens from the column ----------

    @Test fun `what opens from the task lies over the whole window, menu and list included`() = app(all, task("parcel")) {
        assertTrue(canTap("Work"))
        click(s(R.string.add_when))
        assertFalse("the menu is under it", canTap("Work"))
        assertFalse("the list is under it", canTap("Renew the passport"))
        val close = place(s(R.string.apick_close))
        assertTrue("960 dp in the middle of the window: $close", close.right in 1280 / 2f + 480 - 24..1280 / 2f + 480)
        // Beside it, over the menu: a tap there closes the grid and nothing else.
        tap(20f, 400f)
        assertTrue(canTap("Work") && canTap(delete))
    }

    @Test fun `the week grid of a round lies over the open task`() {
        app(all, tick = PlanTick().tick) { stack ->
            stack.open(ManagerFeature.DEST)
            settle()
            click(s(R.string.mgr_start), last = true)
            stack.show(stack.screens.dropLast(2) + task("passport") + stack.screens.takeLast(2))
            settle()
            assertTrue(canTap(delete))
            click(s(R.string.mgr_plan))
            assertFalse("the task is under it", canTap(delete))
            val close = place(s(R.string.apick_close))
            tap(close.center.x, close.center.y)
            assertTrue(canTap(delete))
        }
    }

    @Test fun `the task of a notification takes the place of the open one, also over a page`() = app(all, task("parcel"), settings) { stack ->
        OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "passport").putExtra(Notices.EXTRA_WHEN, true))
        until("the task") { stack.current != settings }
        assertEquals(listOf<Screen>(all, settings, Screen.Destination(Dest.TASK, TaskArg("passport", pickWhen = true).arg)), stack.screens)
        assertTrue("its week grid is open", has(s(R.string.apick_close)))
        back()
        assertTrue(canTap(delete))
    }

    @Test fun `Settings has one pane where the screen is narrow, and two where there is room`() {
        for ((width, panes) in listOf(1024 to 1, 1280 to 2)) app(settings, width = width) { stack ->
            val screens = stack.screens.size
            click(s(R.string.nat_group_tasks))
            assertEquals("$width", if (panes == 1) screens + 1 else screens, stack.screens.size)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun `the row of the open task is marked, and only there`() {
        val marked = HashMap<Pair<Int, Boolean>, Boolean>()
        for (width in listOf(1023, 1280)) for (open in listOf(false, true)) app(all, *(if (open) arrayOf(task("bill")) else emptyArray()), width = width) {
            if (width < 1024 && open) back()
            fun surface(name: String) = pixels(name).groupBy { it }.maxBy { it.value.size }.key
            marked[width to open] = surface("Pay the energy bill") != surface("Call Sanne about the weekend")
        }
        assertEquals(mapOf((1023 to false) to false, (1023 to true) to false, (1280 to false) to false, (1280 to true) to true), marked.toMap())
    }

    // ---------- turning, the process, the keyboard ----------

    @Test fun `turning a tablet keeps the open task, with what was typed and what was open`() = app(all, task("shopping")) { stack ->
        type(addSub, "Coff")
        for (width in listOf(800, 1280)) {
            turn(width)
            assertEquals("$width", "Coff", text(addSub))
            assertEquals(task("shopping"), stack.current)
        }
        click(s(R.string.add_when))
        for (width in listOf(800, 1280)) {
            turn(width)
            assertTrue("$width: the grid is still there", has(s(R.string.apick_close)))
        }
        back()
        assertTrue(canTap(delete))
    }

    @Test fun `after the system stopped the app the task is in its column again`() {
        val tick = SampleTick()
        appStage(tick, width = 1280, height = 800, content = { Shell(tick.features, rememberBackStack(all)) }) {
            click("Weekly shopping")
            type(addSub, "Coff")
            // A page came and went beside it, and one is there now.
            click(s(R.string.bb_calendar))
            back()
            click(s(R.string.set_title))
            for (again in 1..2) {
                turn(1280)
                assertEquals("$again", "Coff", text(addSub))
            }
            // Back closes Settings, which lies in front of the list, then the task.
            back()
            assertTrue(canTap("Pay the energy bill") && canTap(delete))
            back()
            assertFalse(has(delete))
        }
    }

    @Test fun `with the keyboard up the field in the column stays above it`() = app(all, task("shopping")) {
        type(addSub, "Coffee")
        keyboard(330f)
        assertTrue("${spot("Coffee")}", spot("Coffee").bottom <= 800f - 330f + 1f)
        assertFalse("the buttons make room", has(delete))
    }

    // ---------- no task open ----------

    @Test fun `without an open task the column has the appointments of today`() {
        for (screen in listOf(all, home, today, calendar, settings, Screen.Destination(Dest.TRASH), Screen.Destination(Dest.TASKS, TaskView.Done.arg))) app(screen, tick = PlanTick().tick) {
            assertTrue("$screen: ${all()}", isHeading(events) && spot(events).left >= column())
            assertTrue(has(s(R.string.tagenda_sub)))
            // A whole day that does not count as busy is a line above the hours; what has a time has its place.
            assertTrue("$screen: ${all()}", spot("Working from home", last = true).left >= column())
            val review = s(R.string.tagenda_open_event, "Project review · Work", "15:00–16:00")
            val choir = s(R.string.tagenda_open_event, "Choir rehearsal · Family", "19:30–21:00")
            assertTrue("$screen: ${all()}", canClick(review) && canClick(choir))
            // Nothing of the task that could be open, and no invitation to pick one.
            assertFalse(has(delete) || has(pick))
        }
        // Not under 1024: there is no third column there.
        for ((width, height) in listOf(1023 to 700, 411 to 891)) app(all, tick = PlanTick().tick, width = width, height = height) { assertFalse(has(events)) }
    }

    @Test fun `an appointment stands as high as it is long, and the hours follow the day`() = app(all, tick = PlanTick().tick) {
        val review = place(s(R.string.tagenda_open_event, "Project review · Work", "15:00–16:00"))
        val choir = place(s(R.string.tagenda_open_event, "Choir rehearsal · Family", "19:30–21:00"))
        assertEquals("an hour is two half hours of 22", 42f, review.height, 1f)
        assertEquals(64f, choir.height, 1f)
        assertEquals("four and a half hours further down", 9 * 22f, choir.top - review.top, 1f)
    }

    @Test fun `a tap on an appointment opens the calendar on today with that appointment in view`() = app(all, tick = PlanTick { busy = true }.tick) { stack ->
        click(s(R.string.tagenda_open_event, "Choir rehearsal · Family", "19:30–21:00"))
        assertEquals(CalendarFeature.DEST, (stack.current as Screen.Destination).id)
        assertTrue(all().toString(), inView("Choir rehearsal, 19:30–21:00, " + s(R.string.cal_from_calendar_name, "Family")))
        back()
        assertEquals(listOf<Screen>(all), stack.screens)
        click(s(R.string.cal_open), last = true)
        assertEquals(calendar, stack.current)
    }

    @Test fun `Tidy up is a strip above the appointments, and not on its own page`() = app(all, tick = PlanTick().tick) { stack ->
        val start = place(s(R.string.mgr_start))
        assertTrue("$start", start.left >= column() && start.bottom < spot(events).top)
        assertFalse("small: without the explanation", has(s(R.string.mgr_intro)))
        assertTrue(has(s(R.string.mgr_count, 3)))
        click(s(R.string.mgr_start))
        assertEquals(listOf<Screen>(all, Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND)), stack.screens)
        assertTrue(all().toString(), has(events) && !has(s(R.string.mgr_count, 3)))
        back()
        assertEquals("only the button of the page itself", 1, tappable(s(R.string.mgr_start)))
        assertTrue(place(s(R.string.mgr_start)).right < column())
    }

    @Test fun `without a linked calendar the column has Tidy up, and without that Pick a task`() {
        app(all, tick = PlanTick { linked = false }.tick) {
            assertTrue(all().toString(), has(s(R.string.mgr_intro)) && has(s(R.string.mgr_count, 3)) && spot(s(R.string.mgr_start)).left >= column())
            assertFalse(has(events) || has(pick))
        }
        app(all, tick = PlanTick { linked = false; tickmanager = false }.tick) {
            assertTrue(all().toString(), spot(pick).left >= column())
            assertFalse(has(events) || has(s(R.string.mgr_start)))
        }
    }

    @Test fun `a feature that is off leaves nothing behind in the column`() {
        val plan = PlanTick().tick
        app(all, tick = plan) {
            plan.features.context.user.set(CalendarFeature.id, false)
            settle()
            assertFalse(all().toString(), has(events))
            assertTrue(has(s(R.string.mgr_intro)))
            plan.features.context.user.set(ManagerFeature.id, false)
            settle()
            assertTrue(all().toString(), has(pick))
        }
    }

    @Test fun `in Dutch, and with large letters nothing is cut off`() {
        app(all, tick = PlanTick("nl").tick, lang = "nl") {
            assertTrue(all().toString(), has("Agenda vandaag") && has("Uit je gekoppelde agenda · alleen afspraken") && has("Opruimen starten"))
        }
        for (width in listOf(1024, 1280)) app(all, tick = PlanTick("nl").tick, lang = "nl", width = width, font = 2f) {
            val cut = cut()
            for (text in listOf("Agenda vandaag", "Kalender", "Opruimen starten", "Tickmanager", "Uit je gekoppelde agenda · alleen afspraken")) assertFalse("$width: $cut", text in cut)
        }
    }
}
