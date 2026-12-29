package nl.detussenpartij.tick.ui

import android.content.Context
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.places.PlaceBarRules
import nl.detussenpartij.tick.feature.places.PlaceTrouble
import nl.detussenpartij.tick.feature.places.PlacesFeature
import nl.detussenpartij.tick.feature.settings.OwnSettings
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.URI

/**
 * The drawer, the bottom bar, the menu of a list and the bars above a list in the whole app, held to the web app
 * (public/sidebar.js, bottombar.js, listmenu.js, androidapp.js and render.js).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MenuFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private val home = tasks(TaskView.OneList("Home"))
    private val newList: String get() = s(R.string.ui_new_list_button)
    private val nameField: String get() = s(R.string.ui_new_list_name)

    private lateinit var drawer: DrawerState

    @Before fun fresh() {
        RuntimeEnvironment.getApplication().getSharedPreferences("tick-place-bar", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun app(tick: SampleTick, vararg screens: Screen, open: Boolean = false, width: Int = 411, height: Int = 891, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, width = width, height = height, fontScale = fontScale, content = {
            drawer = rememberSaveable(saver = DrawerState.Saver { true }) { DrawerState(if (open) DrawerValue.Open else DrawerValue.Closed) }
            Shell(tick.features, stack, drawer)
        }) { act(stack) }
    }

    private fun SampleTick.lists(): List<String> = runBlocking { repo.lists.first() }.map { it.name }
    private fun SampleTick.offline() {
        server.offline = true
        runBlocking { repo.refresh() }
    }

    // ---------- the drawer ----------

    @Test fun `the drawer has the rows of the web app, in its order`() = app(SampleTick(), today, open = true) {
        val rows = listOf(
            s(R.string.side_account) + ", Sam", s(R.string.bb_today), s(R.string.ui_all), "Inbox", s(R.string.mgr_title),
            s(R.string.ui_lists), "Home", "Work", newList, s(R.string.cal_title), s(R.string.ui_completed), s(R.string.ui_trash), s(R.string.help_title), s(R.string.set_title),
        )
        var under = 0f
        for (name in rows) {
            // The screen and the bar below have some of these names too: the drawer is drawn last.
            val at = spot(name, last = true)
            assertTrue("$name: $at under $under", at.top >= under - 0.5f && at.left < 60f)
            under = at.top + 10f
        }
    }

    @Test fun `the rows are as high as in the web app, and the whole menu with six lists fits a phone of 412 x 819`() {
        val tick = SampleTick().also { tick ->
            tick.offline()
            for (name in listOf("Garden", "Holiday", "Birthdays", "Club")) runBlocking { tick.repo.createList(name) }
        }
        app(tick, today, open = true, width = 412, height = 819) {
            val settings = spot(s(R.string.set_title), last = true)
            assertTrue("$settings", settings.top > 700f && settings.bottom <= 819f && settings.height > 12f)
            for (name in listOf("Garden", newList)) assertEquals(name, 38f, touchSize(name), 0.6f)
        }
    }

    @Test fun `the round with your letter opens your account`() = app(SampleTick(), today, open = true) { stack ->
        click(s(R.string.side_account) + ", Sam")
        rest(600)
        assertEquals(Screen.Destination(Dest.SETTINGS, OwnSettings.ACCOUNT), stack.current)
        assertFalse(drawer.isOpen)
    }

    @Test fun `an empty list and an empty Inbox say 0, Today without tasks says nothing`() = app(SampleTick(empty = true).also { it.offline(); runBlocking { it.repo.createList("Garden") } }, tasks(), open = true) {
        // All, Inbox and Garden.
        assertEquals(all().toString(), 3, all().count { it == "0" })
    }

    @Test fun `a new list is typed in the drawer itself`() {
        val tick = SampleTick().also { it.offline() }
        app(tick, today, open = true) { stack ->
            click(newList)
            type(nameField, "Garden")
            enter(nameField)
            rest(600)
            assertTrue("Garden" in tick.lists())
            assertEquals(tasks(TaskView.OneList("Garden")), stack.current)
            assertFalse(drawer.isOpen)
            // The next time there is an empty row again.
            runBlocking { drawer.snapTo(DrawerValue.Open) }
            settle()
            assertTrue(has(newList) && !has(nameField))
        }
    }

    @Test fun `two taps on the keyboard's button make one list`() {
        val tick = SampleTick().also { it.offline() }
        app(tick, today, open = true) {
            click(newList)
            type(nameField, "Garden")
            enter(nameField)
            if (has(nameField)) enter(nameField)
            settle()
            assertEquals(1, tick.lists().count { it == "Garden" })
        }
    }

    @Test fun `a list that is there already opens under its own name, also without a connection`() {
        val tick = SampleTick().also { it.offline() }
        val before = tick.lists()
        app(tick, today, open = true) { stack ->
            click(newList)
            type(nameField, "  hOME ")
            enter(nameField)
            settle()
            assertEquals(home, stack.current)
            assertEquals(before, tick.lists())
        }
    }

    @Test fun `half a name stays over a rotation, and Back leaves the field before the drawer`() {
        val tick = SampleTick()
        app(tick, today, open = true) {
            click(newList)
            type(nameField, "Gard")
            turn(891)
            turn(411)
            assertEquals("Gard", text(nameField))
            back()
            assertTrue("the drawer is still open", drawer.isOpen && has(newList))
            assertFalse(has(nameField))
            click(newList)
            assertEquals("", text(nameField))
            enter(nameField)
            assertTrue("nothing typed, nothing made", has(newList) && drawer.isOpen)
            back()
            rest(600)
            assertFalse(drawer.isOpen)
        }
        assertFalse(tick.lists().any { it.startsWith("Gard") })
    }

    @Test fun `closing the drawer lets a half typed name go`() = app(SampleTick(), today, open = true) {
        click(newList)
        type(nameField, "Gard")
        runBlocking { drawer.snapTo(DrawerValue.Closed) }
        settle()
        runBlocking { drawer.snapTo(DrawerValue.Open) }
        settle()
        assertTrue(all().toString(), has(newList) && !has(nameField))
    }

    /** A Tick with ten lists of its own, so the row "+ New list" is far down. */
    private fun manyLists() = SampleTick().also { tick ->
        tick.offline()
        for (n in 1..8) runBlocking { tick.repo.createList("List $n") }
    }

    /** The whole field stands above a keyboard of [keyboard] dp in a window of [height] dp. */
    private fun AppStage.fieldAbove(keyboard: Float, height: Int, what: String) {
        val at = spot(nameField)
        assertTrue("$what: $at, the keyboard starts at ${height - keyboard}", at.height > 12f && at.top >= 0f && at.bottom <= height - keyboard + 0.5f)
    }

    @Test fun `the field for a new list stays above the keyboard`() {
        for ((width, height, font) in listOf(Triple(411, 891, 1f), Triple(320, 640, 2f), Triple(891, 411, 1f), Triple(1280, 800, 1f), Triple(1280, 800, 2f))) {
            val what = "$width x $height, text $font"
            val keyboard = height * 0.45f
            val tick = manyLists()
            app(tick, today, open = width < 1024, width = width, height = height, fontScale = font) { stack ->
                click(newList)
                keyboard(keyboard)
                fieldAbove(keyboard, height, what)
                type(nameField, "Garden")
                fieldAbove(keyboard, height, "$what, typed")
                // Back only leaves the field, and the keyboard goes; the next time it is there again.
                back()
                keyboard(0f)
                assertTrue(what, has(newList) && !has(nameField) && (width >= 1024 || drawer.isOpen))
                click(newList)
                keyboard(keyboard)
                fieldAbove(keyboard, height, "$what, again")
                type(nameField, "Garden")
                enter(nameField)
                keyboard(0f)
                rest(600)
                assertEquals(what, tasks(TaskView.OneList("Garden")), stack.current)
                assertTrue(what, "Garden" in tick.lists())
            }
        }
    }

    @Test fun `the field for a new list is above the keyboard again after the phone was turned`() = app(manyLists(), today, open = true) {
        click(newList)
        type(nameField, "Gard")
        keyboard(400f)
        turn(891)
        keyboard(200f)
        assertEquals("Gard", text(nameField))
        fieldAbove(200f, 411, "on its side")
        turn(411)
        keyboard(400f)
        assertEquals("Gard", text(nameField))
        fieldAbove(400f, 891, "upright again")
    }

    /** The key of [other] is Alex's, who has one list; every other key is Sam's. */
    private class TwoPeople(private val inner: HttpTransport) : HttpTransport {
        override fun send(request: HttpRequest): HttpResponse {
            if (request.headers["Authorization"]?.endsWith("tick_alex") != true) return inner.send(request)
            val path = URI(request.url).rawPath
            return when {
                path == "/config.js" -> HttpResponse(200, """export default {"timeZone":"Europe/Amsterdam","userId":"u2","userName":"Alex"};""" + "\n")
                path == "/api/lists" -> HttpResponse(200, """[{"id":"l9","name":"Allotment","open":0}]""")
                path == "/api/tasks" -> HttpResponse(200, "[]")
                else -> inner.send(request)
            }
        }
    }

    @Test fun `after somebody else logged in the drawer has nothing of the first person`() {
        val tick = SampleTick(wrap = ::TwoPeople)
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look) }) {
            click(s(R.string.bb_more))
            // Until it is really open the row stays shut.
            until("the drawer opens") {
                click(newList)
                has(nameField)
            }
            type(nameField, "Gard")
            val name = s(R.string.side_account)
            assertTrue(all().toString(), has("$name, Sam"))
            runBlocking { tick.repo.loginWithKey(SampleTick.BASE, "tick_alex") }
            val seen = ArrayList<String>()
            until("Alex is there") { seen += all(); has("$name, Alex") }
            settle()
            seen += all()
            for (old in listOf("Sam", "Home", "Work", "Gard")) assertFalse("$old is still there", seen.any { old in it.split(", ", " ") } || seen.any { it == old })
            assertFalse("the drawer of the other is shut, with an empty row", has(nameField))
        }
    }

    @Test fun `the drawer fits a small phone with large text`() = app(SampleTick(), today, open = true, width = 320, fontScale = 2f) {
        for (name in listOf(s(R.string.ui_all), "Home", newList)) assertTrue(name, spot(name).right <= 320f * 0.85f + 0.5f)
        assertEquals(emptyList<String>(), cut().filter { it == newList || it == "Home" })
    }

    // ---------- the menu of a list ----------

    @Test fun `the title of your own list opens its menu right under it, without a header or a way out`() = app(SampleTick(), today, home) { stack ->
        val title = place("Home", heading = true)
        click("Home")
        assertEquals(Dest.LIST_MENU, (stack.current as Screen.Destination).id)
        val first = place(s(R.string.lists_rename))
        assertTrue("under the title: $title $first", first.top >= title.bottom - 2f && first.top < title.bottom + 70f && first.left < 40f)
        for (item in listOf(R.string.lists_rename, R.string.lists_move_tasks, R.string.nat_clear_done, R.string.lists_delete)) assertTrue(s(item), isButton(s(item)) && touchSize(s(item)) in 33.9f..35f)
        // A tap next to it only closes it.
        tap(380f, 700f)
        settle()
        assertEquals(home, stack.current)
    }

    @Test fun `All, Inbox, Today and Completed have no menu in the title`() {
        for (screen in listOf(tasks(), tasks(TaskView.Inbox), today, tasks(TaskView.Done))) app(SampleTick(), screen) {
            val title = when (screen) {
                today -> s(R.string.bb_today)
                tasks(TaskView.Done) -> s(R.string.ui_completed)
                tasks() -> s(R.string.ui_all)
                else -> Task.INBOX
            }
            assertTrue(title, isHeading(title) && !(isButton(title) && canTap(title) && place(title).top < 50f && place(title).left < 60f))
        }
    }

    @Test fun `a new name is typed in the title, and Back leaves the old one`() {
        val tick = SampleTick().also { it.offline() }
        app(tick, today, home) { stack ->
            click("Home")
            click(s(R.string.lists_rename))
            val field = s(R.string.lists_new_name)
            assertEquals("Home", text(field))
            type(field, "Hou")
            turn(891)
            turn(411)
            assertEquals("Hou", text(field))
            back()
            assertEquals(home, stack.current)
            assertTrue("Home" in tick.lists())
            click("Home")
            click(s(R.string.lists_rename))
            type(field, "House")
            enter(field)
            settle()
            assertEquals(tasks(TaskView.OneList("House")), stack.current)
            assertTrue("House" in tick.lists() && "Home" !in tick.lists())
        }
    }

    @Test fun `a list that is held in the drawer has its menu there, over the open drawer`() {
        val tick = SampleTick().also { it.offline() }
        app(tick, today, open = true) { stack ->
            val row = spot("Work", last = true)
            tap(row.center.x, row.center.y, hold = true)
            settle()
            assertEquals(Screen.Destination(Dest.LIST_MENU, "Work"), stack.current)
            assertTrue(drawer.isOpen)
            val first = place(s(R.string.lists_rename))
            assertTrue("at the row: $row $first", first.top >= row.bottom && first.top < row.bottom + 40f)
            back()
            assertTrue("Back closes the menu, not the drawer", drawer.isOpen && stack.current == today)
            tap(row.center.x, row.center.y, hold = true)
            settle()
            click(s(R.string.lists_rename))
            type(s(R.string.lists_new_name), "Office")
            enter(s(R.string.lists_new_name))
            settle()
            assertTrue("Office" in tick.lists() && drawer.isOpen && has("Office"))
        }
    }

    @Test fun `sharing a list that was held in the drawer lies over the drawer too`() {
        app(ShareTick().tick, today, open = true) { stack ->
            spot("Work", last = true).let { tap(it.center.x, it.center.y, hold = true) }
            settle()
            click(s(R.string.slist_share_menu))
            assertEquals(Screen.Destination(Dest.LIST_SHARE, "Work"), stack.current)
            assertFalse("the drawer is out of reach: ${all()}", canTap(newList))
            back()
            assertTrue(drawer.isOpen && stack.current == today && canTap(newList))
        }
    }

    // ---------- the bottom bar and the way back ----------

    @Test fun `the first button of the bottom bar swaps between Today and Tasks, and Tasks has no number`() {
        val tick = SampleTick()
        app(tick, today) { stack ->
            click(s(R.string.bb_tasks))
            assertEquals(Dest.TASKS, (stack.current as Screen.Destination).id)
            assertTrue(all().toString(), canTap(s(R.string.bb_today)) && !canTap(s(R.string.bb_tasks)))
        }
    }

    @Test fun `the part of the plus that stands above the bar works too`() = app(SampleTick(), today) { stack ->
        val plus = spot(s(R.string.ui_new_task))
        val bar = spot(s(R.string.bb_calendar))
        assertTrue("$plus above $bar", plus.top <= bar.top - 18f)
        tap(plus.center.x, plus.top + 8f)
        settle()
        assertEquals(Dest.ADD, (stack.current as Screen.Destination).id)
    }

    @Test fun `no main screen has the arrow back, and the phone's own Back still leads back`() {
        for (screen in listOf(home, tasks(TaskView.Done), Screen.Destination(Dest.TRASH), Screen.Destination("calendar"), Screen.Destination("manager"), Screen.Destination("help"), Screen.Destination(Dest.SETTINGS))) {
            app(SampleTick(), today, screen) { stack ->
                assertFalse("$screen: ${all()}", has(s(R.string.nat_back)))
                back()
                assertEquals("$screen", today, stack.current)
            }
        }
        app(SampleTick(), today, Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SETTINGS, OwnSettings.DISPLAY)) { stack ->
            click(s(R.string.nat_back))
            assertEquals(Screen.Destination(Dest.SETTINGS), stack.current)
        }
    }

    // ---------- the bars above a list ----------

    @Test fun `without a connection a line says so on every screen, and whether something waits`() {
        val tick = SampleTick().also { it.offline() }
        app(tick, today) { stack ->
            assertTrue(all().toString(), has(s(R.string.render_offline)) && isSaid(s(R.string.render_offline)))
            tick.tick("parcel")
            settle()
            assertTrue(all().toString(), has(s(R.string.render_pending_offline)) && !has(s(R.string.render_offline)))
            for (screen in listOf("calendar", Dest.SETTINGS, "help")) {
                stack.open(screen)
                settle()
                assertTrue("$screen: ${all()}", has(s(R.string.render_pending_offline)))
            }
        }
    }

    @Test fun `an invitation waits for a connection, its buttons stand under the text on the left`() {
        val share = ShareTick()
        val accept = s(R.string.share_accept)
        // Narrow: a letter is one pixel wide here, so on a normal width everything would fit next to each other.
        app(share.tick, tasks(), width = 320) {
            val text = s(R.string.share_invite_shared, "Alex", share.share.invites.single().third)
            val says = "$accept: $text"
            assertTrue("${spot(text)} ${spot(says)}", spot(says).top >= spot(text).bottom - 0.5f && spot(says).right < 260f)
            assertTrue(touchSize(says) >= 47.9f)
            share.tick.offline()
            settle()
            assertFalse(all().toString(), all().any { accept in it })
        }
    }

    private fun SampleTick.lacks(location: Boolean = false, notifications: Boolean = false) = also {
        it.places = it.places.copy(notifications = !notifications, background = !location)
    }

    @Test fun `while place alerts do not work a bar above every list says why, and leads to the place that solves it`() {
        val tick = SampleTick().lacks(location = true)
        val fix = s(R.string.locbar_fix)
        app(tick, tasks()) { stack ->
            assertTrue(all().toString(), all().any { s(R.string.locbar_why_location) in it })
            assertTrue("above the tasks", spot(fix).bottom < spot("Pay the energy bill").top)
            click(fix)
            assertEquals(Screen.Destination(Dest.SETTINGS, PlacesFeature.SETTINGS), stack.current)
            assertFalse(has(fix))
        }
        app(tick, Screen.Destination("calendar")) { assertFalse(has(fix)) }
        app(SampleTick(), tasks()) { assertFalse(has(fix)) }
    }

    @Test fun `hidden it stays away, until something else is missing`() {
        val hide = s(R.string.locbar_hide)
        app(SampleTick().lacks(location = true), tasks()) {
            click(hide)
            assertFalse(has(hide))
        }
        app(SampleTick().lacks(location = true), today) { assertFalse(all().toString(), has(hide)) }
        app(SampleTick().lacks(location = true, notifications = true), tasks()) { assertTrue(all().any { s(R.string.locbar_why_both) in it }) }
    }

    @Test fun `the rules of the bar`() {
        val fine = SampleTick(loggedIn = false).places
        assertNull(PlaceBarRules.trouble(fine))
        assertNull("the phone's switch and the channel are told in Settings", PlaceBarRules.trouble(fine.copy(systemLocation = false, channelBlocked = true)))
        assertEquals(PlaceTrouble.LOCATION, PlaceBarRules.trouble(fine.copy(background = false)))
        assertEquals(PlaceTrouble.NOTIFICATIONS, PlaceBarRules.trouble(fine.copy(notifications = false)))
        assertEquals(PlaceTrouble.BOTH, PlaceBarRules.trouble(fine.copy(fine = false, notifications = false)))
        val key = PlaceBarRules.key("a", fine.copy(background = false))
        val hidden = PlaceBarRules.Hidden(key, 1_000)
        assertTrue(PlaceBarRules.shows(key, null, 1_000))
        assertFalse(PlaceBarRules.shows(key, hidden, 1_000 + 3 * 24 * 3_600_000L - 1))
        assertTrue("three days", PlaceBarRules.shows(key, hidden, 1_000 + 3 * 24 * 3_600_000L))
        assertTrue("somebody else", PlaceBarRules.shows(PlaceBarRules.key("b", fine.copy(background = false)), hidden, 1_001))
        assertTrue("less than before", PlaceBarRules.shows(PlaceBarRules.key("a", fine.copy(background = false, fine = false)), hidden, 1_001))
    }
}
