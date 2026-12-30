package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.sync.AsideChange
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.logic.Slot
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.ServerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the bottom bar and the drawer lead, and what the mark in the top bar says. */
class ShellNavTest {
    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private val settings = Screen.Destination(Dest.SETTINGS)
    private val done = tasks(TaskView.Done)

    @Test fun `the first slot of the bar points at the other task screen`() {
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = null), ShellNav.slot(listOf(today)))
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = null), ShellNav.slot(listOf(tasks())))
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = null), ShellNav.slot(listOf(tasks(TaskView.OneList("Home")))))
        // A list opened from a pill on Today: you are looking at a list now.
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = null), ShellNav.slot(listOf(today, tasks(TaskView.OneList("Home")))))
    }

    @Test fun `with a page in front the slot goes back to the task screen underneath`() {
        assertEquals(ShellNav.SlotState(Slot.TODAY, back = today), ShellNav.slot(listOf(today, settings)))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = tasks()), ShellNav.slot(listOf(tasks(), settings)))
        val home = tasks(TaskView.OneList("Home"))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = home), ShellNav.slot(listOf(today, home, settings)))
        // Completed came from the drawer and is the only screen: no task screen to go back to, so on to the tasks.
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = null), ShellNav.slot(listOf(done)))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = null), ShellNav.slot(listOf(done, settings)))
    }

    @Test fun `Today and the lists are task screens, Completed and Settings are pages behind More`() {
        assertTrue(ShellNav.isTaskScreen(today))
        assertTrue(ShellNav.isTaskScreen(tasks()))
        assertTrue(ShellNav.isTaskScreen(Screen.Destination(Dest.TASKS)))
        assertFalse(ShellNav.isTaskScreen(done))
        assertFalse(ShellNav.isTaskScreen(settings))
        assertEquals(listOf(false, false, true, true), listOf(today, tasks(), done, settings).map(ShellNav::moreSelected))
    }

    @Test fun `plus leaves a page in front for the tasks, and stays in driving mode`() {
        for (tasks in listOf(Screen.Destination(Dest.TODAY), Screen.Destination(Dest.TASKS, TaskView.All.arg), Screen.Destination(Dest.TASKS, TaskView.OneList("Work").arg))) assertFalse("$tasks", ShellNav.addLeaves(tasks))
        for (page in listOf(Screen.Destination(Dest.TASKS, TaskView.Done.arg), Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SEARCH), Screen.Destination(Dest.TRASH), Screen.Destination("calendar"))) assertTrue("$page", ShellNav.addLeaves(page))
        assertFalse("the card comes over the drive", ShellNav.addLeaves(Screen.Destination("drive")))
    }

    @Test fun `plus adds to the screen you are on, or the one under the page in front`() {
        assertEquals(TaskView.Today, ShellNav.addView(listOf(today)))
        assertEquals(TaskView.OneList("Home"), ShellNav.addView(listOf(today, tasks(TaskView.OneList("Home")))))
        assertEquals(TaskView.Today, ShellNav.addView(listOf(today, settings)))
        assertEquals(TaskView.All, ShellNav.addView(listOf(tasks())))
        assertEquals(TaskView.All, ShellNav.addView(listOf(done)))
    }

    @Test fun `a view and its screen are each other's reverse`() {
        for (view in listOf(TaskView.Today, TaskView.All, TaskView.Done, TaskView.Inbox, TaskView.OneList("Home"))) {
            assertEquals(view, ShellNav.view(ShellNav.screen(view)))
        }
        assertEquals(today, ShellNav.screen(TaskView.Today))
        assertNull(ShellNav.view(settings))
    }

    @Test fun `only a screen inside another has the arrow back`() {
        fun has(id: String, arg: String? = null, place: NavPlace = NavPlace.None) = ShellNav.hasBack(Screen.Destination(id, arg), place)
        assertFalse(has(Dest.TODAY, place = NavPlace.BottomBar))
        for (view in listOf(TaskView.All, TaskView.Inbox, TaskView.OneList("Home"), TaskView.Done)) assertFalse("$view", has(Dest.TASKS, view.arg, NavPlace.BottomBar))
        assertFalse("the Calendar, Tidy up", has("calendar", "2030-01-09", NavPlace.BottomBar))
        assertFalse("Help", has("help", place = NavPlace.Sidebar))
        assertFalse(has(Dest.TRASH))
        assertFalse("the search lies in its list", has(Dest.SEARCH, "all"))
        assertFalse(has(Dest.SETTINGS, place = NavPlace.Sidebar))
        assertTrue("a group of Settings", has(Dest.SETTINGS, "display", NavPlace.Sidebar))
        assertTrue("the permissions, a web page", has("phone"))
    }

    @Test fun `the round in the drawer opens the page of Settings that is really there`() =
        assertEquals(SettingsGroup.Account, SettingsBlocks.find(ShellNav.ACCOUNT, SettingsBlocks.of(emptyList(), ServerConfig.NONE))?.group)

    @Test fun `the gear is everywhere but in driving mode`() {
        for (screen in listOf(today, tasks(), done, settings, Screen.Destination("calendar"), Screen.Destination("help"))) assertTrue("$screen", ShellNav.hasGear(screen))
        assertFalse(ShellNav.hasGear(Screen.Destination(DriveFeature.DEST)))
    }

    @Test fun `in Settings are its pages and what is opened out of them, until a screen with tasks or of the bar`() {
        val calendar = Screen.Destination("calendar")
        fun inside(vararg stack: Screen.Destination) = ShellNav.inSettings(stack.toList(), listOf("calendar"))
        assertTrue(inside(today, settings))
        assertTrue(inside(settings))
        assertTrue(inside(today, calendar, settings, Screen.Destination(Dest.SETTINGS, "display")))
        assertTrue(inside(today, settings, Screen.Destination("help")))
        assertFalse(inside(today, Screen.Destination("help")))
        for (screen in listOf(today, tasks(), done, Screen.Destination(Dest.TRASH), calendar)) assertFalse("$screen", inside(today, settings, screen))
        assertTrue(ShellNav.hasField(settings))
        assertFalse(ShellNav.hasField(Screen.Destination(Dest.SETTINGS, "display")) || ShellNav.hasField(today))
    }

    @Test fun `the sync mark is quiet until there is something to say`() {
        val aside = AsideChange(seq = 1, type = OpType.UPDATE, taskId = "a", title = "Call Sam", status = 403, errorKey = "err.forbidden", message = null, at = 0)
        assertEquals(SyncMark.None, ShellNav.syncMark(SyncState(), false))
        assertEquals("a quick round shows nothing", SyncMark.None, ShellNav.syncMark(SyncState(syncing = true), false))
        assertEquals(SyncMark.Syncing, ShellNav.syncMark(SyncState(syncing = true), true))
        assertEquals("the line says that", SyncMark.None, ShellNav.syncMark(SyncState(offline = true, waiting = 2), false))
        assertEquals("a refused change comes before everything", SyncMark.Refused, ShellNav.syncMark(SyncState(syncing = true, offline = true, waiting = 2, aside = listOf(aside)), true))
    }

    /** `renderNet` in public/render.js. */
    @Test fun `the line about the connection`() {
        assertNull(ShellNav.netLine(SyncState(), true))
        assertNull("a change that is sent at once shows nothing", ShellNav.netLine(SyncState(waiting = 1), false))
        assertEquals(NetLine.Saving, ShellNav.netLine(SyncState(waiting = 1, syncing = true), true))
        assertEquals(NetLine.Offline, ShellNav.netLine(SyncState(offline = true), false))
        assertEquals(NetLine.OfflineWaiting, ShellNav.netLine(SyncState(offline = true, waiting = 2), true))
    }

    @Test fun `a badge shows at most two digits and nothing for zero`() {
        assertEquals(listOf(null, "1", "99", "99+"), listOf(0, 1, 99, 100).map(ShellNav::badge))
    }

    @Test fun `searching starts from the view on the screen, and from Completed in all tasks`() {
        assertEquals(TaskView.Today, ShellNav.searchFrom(TaskView.Today))
        assertEquals(TaskView.OneList("Home"), ShellNav.searchFrom(TaskView.OneList("Home")))
        assertEquals(TaskView.All, ShellNav.searchFrom(TaskView.Done))
    }

    @Test fun `only a list of your own making has a menu`() {
        assertEquals("Home", ShellNav.menuList(TaskView.OneList("Home")))
        assertNull(ShellNav.menuList(TaskView.Inbox))
        assertNull(ShellNav.menuList(TaskView.All))
        assertNull(ShellNav.menuList(TaskView.Today))
        assertNull(ShellNav.menuList(TaskView.Done))
    }

    @Test fun `Tasks goes back to the list that was open last, unless that list is gone`() {
        val names = listOf("Inbox", "Home")
        val home = TaskView.OneList("Home").arg
        assertEquals(home, ShellNav.listOrAll(home, names))
        assertEquals(TaskView.All.arg, ShellNav.listOrAll(TaskView.OneList("Garden").arg, names))
        assertEquals(TaskView.All.arg, ShellNav.listOrAll(TaskView.All.arg, names))
        assertEquals("the lists are not known yet: keep it", home, ShellNav.listOrAll(home, emptyList()))
    }

    @Test fun `the screens of a list follow its id to another name`() {
        fun list(name: String, id: String? = "id-$name") = TaskList(name, id)
        val home = tasks(TaskView.OneList("Home"))
        val stack = BackStack(listOf<Screen>(today, home, settings, Screen.Destination(Dest.SEARCH, home.arg)))
        val before = stack.screens
        val known = ShellNav.followLists(stack, listOf(list("Inbox"), list("Home"), list("Work")), emptyMap())
        assertEquals("only what is on the screen", mapOf("id-Home" to "Home"), known)
        assertEquals("the lists are not read: nothing changes", known, ShellNav.followLists(stack, emptyList(), known))
        assertEquals("nor when the phone has only Inbox of its own", known, ShellNav.followLists(stack, listOf(list("Inbox", null)), known))
        assertEquals("a task here is still in it", emptyMap<String, String>(), ShellNav.followLists(stack, listOf(list("Work"), list("Home", null)), known))
        assertEquals(before, stack.screens)
        val house = tasks(TaskView.OneList("House"))
        assertEquals(mapOf("id-Home" to "House"), ShellNav.followLists(stack, listOf(list("House", "id-Home"), list("Work")), known))
        assertEquals(listOf(today, house, settings, Screen.Destination(Dest.SEARCH, house.arg)), stack.screens)
    }

    @Test fun `the screen of a list that is deleted elsewhere becomes all tasks`() {
        fun list(name: String, id: String? = "id-$name") = TaskList(name, id)
        val home = tasks(TaskView.OneList("Home"))
        val search = Screen.Destination(Dest.SEARCH, home.arg)
        val known = mapOf("id-Home" to "Home")
        val left = listOf(list("Inbox"), list("Work"))
        val stack = BackStack(listOf<Screen>(today, home, settings, search))
        assertEquals(emptyMap<String, String>(), ShellNav.followLists(stack, left, known))
        assertEquals("what is typed in a search stays", listOf(today, tasks(), settings, search), stack.screens)

        // The menu of the list is open: what it did, it tells the stack itself.
        for (sheet in listOf(Dest.LIST_MENU, Dest.LIST_SHARE, Dest.REPORT)) {
            val busy = BackStack(listOf<Screen>(home, Screen.Destination(sheet, "Home")))
            assertEquals(known, ShellNav.followLists(busy, left, known))
            assertEquals(home, busy.screens.first())
            busy.pop()
            ShellNav.followLists(busy, left, known)
            assertEquals("closed, and the list is still gone", listOf<Screen>(tasks()), busy.screens)
        }

        // A list that never had an id: made on this phone, or of a server from before that.
        val fresh = BackStack(tasks(TaskView.OneList("New")))
        assertEquals(emptyMap<String, String>(), ShellNav.followLists(fresh, left + list("New", null), emptyMap()))
        ShellNav.followLists(fresh, left, emptyMap())
        assertEquals(listOf<Screen>(tasks(TaskView.OneList("New"))), fresh.screens)
    }

    @Test fun `searching and the trash are pages behind More`() {
        val search = Screen.Destination(Dest.SEARCH, TaskView.All.arg)
        val trash = Screen.Destination(Dest.TRASH)
        assertFalse(ShellNav.isTaskScreen(search))
        assertTrue(ShellNav.moreSelected(trash))
        // A screen with its own entry in the bar (the Calendar, Tidy up) lights that entry, not "More".
        val calendar = Screen.Destination("calendar")
        assertTrue(ShellNav.moreSelected(calendar))
        assertFalse(ShellNav.moreSelected(calendar, listOf("calendar", "manager")))
        assertTrue(ShellNav.moreSelected(trash, listOf("calendar", "manager")))
        assertFalse(ShellNav.moreSelected(tasks(), listOf("calendar", "manager")))
        assertEquals(ShellNav.SlotState(Slot.TASKS, back = tasks()), ShellNav.slot(listOf(tasks(), search)))
        assertEquals("a new task from the search goes to the list underneath", TaskView.OneList("Home"), ShellNav.addView(listOf(tasks(TaskView.OneList("Home")), search)))
    }

    // ---------- the button light/dark (`toggleTheme` in public/settingsview.js) ----------

    @Test fun `the button light or dark gives the other one than what is on the screen, never Automatic`() {
        assertEquals("a light screen: a tap makes it dark", ThemeSwitch.ToDark, ShellNav.themeSwitch(today, dark = false))
        assertEquals("a dark screen: a tap makes it light", ThemeSwitch.ToLight, ShellNav.themeSwitch(today, dark = true))
        assertEquals(ThemeMode.Dark, ThemeSwitch.ToDark.to)
        assertEquals(ThemeMode.Light, ThemeSwitch.ToLight.to)
        assertFalse("Automatic comes back in Settings, not with the button", ThemeSwitch.entries.any { it.to == ThemeMode.Auto })
    }

    @Test fun `every screen of the top bar has the button, driving mode has not`() {
        val screens = listOf(
            today, tasks(), tasks(TaskView.Inbox), tasks(TaskView.OneList("Home")), done, settings, Screen.Destination(Dest.SETTINGS, "display"),
            Screen.Destination(Dest.SEARCH, TaskView.All.arg), Screen.Destination(Dest.TRASH), Screen.Destination("calendar"), Screen.Destination("manager"),
            Screen.Destination("help"), Screen.Destination("phone"), Screen.Destination("devices"),
        )
        for (screen in screens) for (dark in listOf(false, true)) {
            assertEquals("$screen", if (dark) ThemeSwitch.ToLight else ThemeSwitch.ToDark, ShellNav.themeSwitch(screen, dark))
        }
        // The id the feature itself gives its screen.
        val drive = Screen.Destination(DriveFeature.DEST)
        assertNull(ShellNav.themeSwitch(drive, dark = false))
        assertNull(ShellNav.themeSwitch(drive, dark = true))
    }
}
