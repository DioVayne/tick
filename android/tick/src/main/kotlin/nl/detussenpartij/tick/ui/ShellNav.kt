package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.ListFollow
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.logic.Slot
import nl.detussenpartij.tick.logic.Today

/** How the shell stands around a screen. */
enum class Frame {
    /** A phone held upright: the bar at the bottom, the menu behind "More". */
    Bar,

    /** A phone on its side or a small tablet: ☰ and the switch Today | Tasks on top, and round buttons over the tasks. */
    Floating,

    /** A large tablet or a wide window: the menu always beside the screen. */
    Beside,
}

/** What the quiet mark in the top bar says about the sync. */
enum class SyncMark {
    None,

    /** A change was refused or set aside: the user has to look at it. */
    Refused,

    /** Fetching, and that takes longer than a moment. */
    Syncing,
}

/** What the line under the top bar says about the connection (`renderNet` in public/render.js). */
enum class NetLine {
    Offline,

    /** Offline, and changes made on this phone wait to be sent. */
    OfflineWaiting,

    /** Changes are being sent, and that takes longer than a moment. */
    Saving,
}

/**
 * What the button light/dark at the end of the top bar shows and does, as `#btn-lightdark` of the web app: it shows
 * what a tap gives, never what the screen is now.
 *
 * @property to the theme a tap chooses. It is kept as the choice of this phone; Automatic comes back in Settings →
 *   Display.
 */
enum class ThemeSwitch(val to: ThemeMode) {
    /** On a light screen: the moon, "Dark screen". */
    ToDark(ThemeMode.Dark),

    /** On a dark screen: the sun, "Light screen". */
    ToLight(ThemeMode.Light),
}

/**
 * What the shell works out from the back stack and the state of the sync. Pure, so it is tested without a screen.
 * The rules are those of public/bottombar.js and sidebar.js.
 */
object ShellNav {
    /** One of the two screens with open tasks: Today, or a list. Completed, Settings and the rest are pages in front. */
    fun isTaskScreen(s: Screen.Destination): Boolean = s.id == Dest.TODAY || (s.id == Dest.TASKS && TaskView.parse(s.arg) != TaskView.Done)

    /**
     * The first slot of the bottom bar.
     *
     * @property target the screen its label names and it goes to.
     * @property back the task screen in the stack that it goes back to because a page stands in front of it; null when
     *   it switches the main screen instead.
     */
    data class SlotState(val target: Slot, val back: Screen.Destination?)

    /**
     * Where the first slot of the bar goes, for the screens up to the one that is drawn ([stack], the start screen
     * first). On Today it says Tasks and on a list it says Today; with a page in front (Settings, Completed) it goes
     * back to the task screen underneath, or to the tasks when there is none.
     */
    fun slot(stack: List<Screen.Destination>): SlotState {
        val under = stack.lastOrNull(::isTaskScreen)
        val page = stack.lastOrNull()?.let { !isTaskScreen(it) } ?: false
        val target = Today.slotTarget(page, today = under?.id == Dest.TODAY)
        return SlotState(target, if (page) under else null)
    }

    /**
     * Is "More" the current entry of the bar? On the screens that are only reached through the drawer: not a task
     * screen, and not a screen with an entry of its own in the bar ([bar], their ids: the Calendar, Tidy up).
     */
    fun moreSelected(shown: Screen.Destination, bar: Collection<String> = emptyList()): Boolean = !isTaskScreen(shown) && shown.id !in bar

    /** The view "+" adds a task to: the task screen that is showing or lies under the page in front; else all tasks. */
    fun addView(stack: List<Screen.Destination>): TaskView {
        val under = stack.lastOrNull(::isTaskScreen) ?: return TaskView.All
        return if (under.id == Dest.TODAY) TaskView.Today else TaskView.parse(under.arg)
    }

    /**
     * Does "+" leave the screen [shown] for the task list underneath? The card for a new task stands at the top of a
     * list, so from the Calendar, Tidy up, Settings, Completed, the trash or a search it goes back to the tasks first
     * (`newTask` in public/bottombar.js). Driving mode stays: there the card comes over it.
     */
    fun addLeaves(shown: Screen.Destination): Boolean = !isTaskScreen(shown) && shown.id != DRIVE

    /**
     * The view a search from [view] looks in: the view itself; from Completed all tasks, where the done ones the
     * server finds stand under the open ones.
     */
    fun searchFrom(view: TaskView): TaskView = if (view == TaskView.Done) TaskView.All else view

    /** The list whose menu the top bar offers on [view]: a list of your own making. Inbox and the other views have none. */
    fun menuList(view: TaskView): String? = (view as? TaskView.OneList)?.name?.takeIf { it != Task.INBOX }

    /**
     * The view "Tasks" goes back to: [arg], the one that was open last, unless that is a list that no longer exists
     * (deleted, or it got another name); then all tasks. While the lists are not known yet ([names] empty) it is kept.
     */
    fun listOrAll(arg: String, names: List<String>): String {
        val list = (TaskView.parse(arg) as? TaskView.OneList)?.name ?: return arg
        return if (names.isEmpty() || list in names) arg else TaskView.All.arg
    }

    /**
     * Follows the lists on the screen by their id ([ListFollow]): a list that got another name elsewhere (the web app,
     * another phone) keeps its screens in [stack], under its present name, and the screen of a list that was deleted
     * there becomes all tasks. Otherwise the old name stays on the screen, empty, and a task added there makes a new
     * list of that name. A search stays open, with what is typed in it: nothing is added there.
     *
     * What this phone does to a list itself, its menu tells the stack ([LIST_SHEETS]): while one is open, no screen goes.
     * [known] is what this gave the last time (id to name, of the lists on the screen); pass what it gives now the next time.
     */
    fun followLists(stack: BackStack, lists: List<TaskList>, known: Map<String, String>): Map<String, String> {
        if (!ListFollow.read(lists)) return known
        val names = lists.mapNotNull { list -> list.id?.let { it to list.name } }.toMap()
        val busy = stack.screens.any { it is Screen.Destination && it.id in LIST_SHEETS }
        val later = HashMap<String, String>()
        for ((id, was) in known) {
            val now = ListFollow.now(lists, was, id)
            when {
                now == was -> Unit
                now != null -> for (screen in LIST_SCREENS) stack.replace(screen, TaskView.OneList(was).arg, TaskView.OneList(now).arg)
                busy -> later[id] = was
                else -> stack.replace(Dest.TASKS, TaskView.OneList(was).arg, TaskView.All.arg)
            }
        }
        val shown = stack.screens.filterIsInstance<Screen.Destination>().filter { it.id in LIST_SCREENS }.mapNotNull { (TaskView.parse(it.arg) as? TaskView.OneList)?.name }.toSet()
        return names.filterValues { it in shown } + later
    }

    /** The screens whose argument is a view, so possibly a list by its name. */
    private val LIST_SCREENS = listOf(Dest.TASKS, Dest.SEARCH)

    /** The sheets that rename, delete or leave a list and then say themselves where its screens go. */
    private val LIST_SHEETS = listOf(Dest.LIST_MENU, Dest.LIST_SHARE, Dest.REPORT)

    /** The screen of a view, for the stack. */
    fun screen(view: TaskView): Screen.Destination =
        if (view == TaskView.Today) Screen.Destination(Dest.TODAY) else Screen.Destination(Dest.TASKS, view.arg)

    /** The view a screen shows, or null when it is not a screen with tasks. */
    fun view(s: Screen.Destination): TaskView? = when (s.id) {
        Dest.TODAY -> TaskView.Today
        Dest.TASKS -> TaskView.parse(s.arg)
        else -> null
    }

    /** What the mark in the top bar shows. Fetching only shows when it takes long ([slowSync]): a mark that flashes at every change says nothing. */
    fun syncMark(s: SyncState, slowSync: Boolean): SyncMark = when {
        s.aside.isNotEmpty() -> SyncMark.Refused
        s.syncing && slowSync -> SyncMark.Syncing
        else -> SyncMark.None
    }

    /** What the line under the top bar says, or null: nothing. Sending only when it takes long ([slowSave]). */
    fun netLine(s: SyncState, slowSave: Boolean): NetLine? = when {
        s.offline -> if (s.waiting > 0) NetLine.OfflineWaiting else NetLine.Offline
        s.waiting > 0 && slowSave -> NetLine.Saving
        else -> null
    }

    /**
     * Has the top bar of [shown] the arrow back? The web app has none on the screens the bottom bar and the drawer lead
     * to: these stand next to each other, and the phone's own back does what it always did. A screen inside another (a
     * group of Settings, a web page, the permissions) keeps it. The search lies in its list and closes with its own button. [place]: where its entry is, if it has one.
     */
    fun hasBack(shown: Screen.Destination, place: NavPlace): Boolean = when {
        view(shown) != null || shown.id == Dest.TRASH || shown.id == Dest.SEARCH -> false
        shown.id == Dest.SETTINGS -> shown.arg != null
        else -> place == NavPlace.None
    }

    /** Where the app opens after it stopped twice in a row on [avoid] (`CrashLog.State.avoid`): the task list, or Today when it was that one. */
    fun safeStart(avoid: String?): Screen.Destination =
        screen(if (avoid?.substringBefore('+') == Dest.TASKS) TaskView.Today else TaskView.All)

    /**
     * How the shell is laid out in a window of [width] by [height] dp: the two borders of public/style.css and
     * public/bottombar.css.
     */
    fun frame(width: Float, height: Float): Frame = when {
        width >= 1024 -> Frame.Beside
        width < 600 && height >= width -> Frame.Bar
        else -> Frame.Floating
    }

    /** Do the round buttons float over [shown]? On the screens where a task can be added, as `#fab` in public/sidebar.js. */
    fun floats(shown: Screen.Destination): Boolean = view(shown).let { it != null && it != TaskView.Done }

    /** The block of Settings with whoever is logged in (the id the feature `settings` gives it; ShellNavTest holds the two together). */
    const val ACCOUNT = "account"

    /** Has the top bar of [shown] the gear? Everywhere but in driving mode (`html[data-drive] #btn-gear` in style.css). */
    fun hasGear(shown: Screen.Destination): Boolean = shown.id != DRIVE

    /**
     * What a tap on the gear does (`goSettings` in public/app.js): it opens Settings over the screen that is there, so
     * back leads there again. With Settings on the screen nothing happens; from one of its blocks, or from a screen
     * that was opened out of Settings, it goes back to the list of Settings instead of opening it once more.
     */
    fun openSettings(stack: BackStack) {
        val settings = Screen.Destination(Dest.SETTINGS)
        if (stack.popTo(settings)) return
        // A block that was opened by itself: the list comes in its place.
        if ((stack.current as? Screen.Destination)?.id == Dest.SETTINGS && stack.pop()) return openSettings(stack)
        stack.open(Dest.SETTINGS)
    }

    /**
     * The button light/dark in the top bar of the screen [shown], or null where the bar has none. The rule is
     * `toggleTheme` of public/settingsview.js: a tap gives the other one than what is on the screen now ([dark]), also
     * while the theme follows the phone, and from then on that is the choice.
     *
     * Every screen with the top bar has it, as in the web app on a phone; only driving mode has not, where the web app
     * hides it too (`html[data-drive] #btn-lightdark`).
     */
    fun themeSwitch(shown: Screen.Destination, dark: Boolean): ThemeSwitch? = when {
        shown.id == DRIVE -> null
        dark -> ThemeSwitch.ToLight
        else -> ThemeSwitch.ToDark
    }

    /** The screen of driving mode (the id the feature `drive` gives it; ShellNavTest holds the two together). */
    private const val DRIVE = "drive"

    /** A number for a badge: at most two digits. */
    fun badge(n: Int): String? = when {
        n <= 0 -> null
        n > 99 -> "99+"
        else -> n.toString()
    }
}
