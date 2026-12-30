package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.ListFollow
import nl.detussenpartij.tick.core.tasklist.TaskView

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

/** What the line at the foot of the top bar says about the connection (`renderNet` in public/render.js). */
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
     * One button of the bottom bar.
     *
     * @property id the screen it names and goes to: [Dest.TODAY], [Dest.TASKS], the id of a page in the bar, or [MORE].
     * @property selected you are there.
     * @property back the task screen in the stack that it goes back to because a page stands in front of it; null when
     *   it switches the main screen, or opens a page, instead.
     */
    data class BarSpot(val id: String, val selected: Boolean = false, val back: Screen.Destination? = null)

    /** The buttons on both sides of the "+": always as many [left] as [right], so the "+" stands in the middle. */
    data class BarPlan(val left: List<BarSpot>, val right: List<BarSpot>)

    /** The last button of the bar: it opens the menu. */
    const val MORE = "more"

    /**
     * The buttons of the bottom bar. The order is always Today, Tasks, the pages features put there ([pages], in their
     * order: the Calendar, Tidy up), More; what is off falls out ([today]: is the screen Today there?).
     *
     * An even number: a button each. An odd number: the first two share the first button, and it names the one of the two
     * you are not on. With a page in front it goes back to the task screen underneath, or to the tasks when there is
     * none ([stack]: the screens up to the one that is drawn, the start screen first). So with everything on the first
     * button swaps between Today and Tasks, as in public/bottombar.js.
     *
     * [here]: the entry the drawn screen belongs to, when that is another one than itself (a round of Tidy up).
     */
    fun bar(today: Boolean, pages: List<String>, stack: List<Screen.Destination>, here: Screen.Destination = stack.last()): BarPlan {
        val shown = stack.last()
        val page = !isTaskScreen(shown)
        val under = stack.lastOrNull(::isTaskScreen)
        fun spot(id: String) = BarSpot(
            id,
            selected = when (id) {
                Dest.TODAY, Dest.TASKS -> !page && shown.id == id
                MORE -> moreSelected(here, pages)
                else -> here.id == id
            },
            back = under?.takeIf { page && it.id == id },
        )
        val all = listOfNotNull(Dest.TODAY.takeIf { today }, Dest.TASKS) + pages + MORE
        val spots = if (all.size % 2 == 0) all.map(::spot) else {
            val (first, second) = all
            val target = when {
                page -> under?.id?.takeIf { it == first || it == second } ?: Dest.TASKS
                shown.id == first -> second
                else -> first
            }
            listOf(spot(target)) + all.drop(2).map(::spot)
        }
        return BarPlan(spots.take(spots.size / 2), spots.drop(spots.size / 2))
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

    /** Is [shown] a search: its field stands in the place of the title, and it lies in the screen it looks in. */
    fun isSearch(shown: Screen.Destination): Boolean = shown.id == Dest.SEARCH || shown.id == Dest.TRASH_SEARCH

    /** The search the magnifier opens on [shown], or null where there is none (`#btn-search` in public/style.css). */
    fun search(shown: Screen.Destination): Screen.Destination? =
        if (shown.id == Dest.TRASH) Screen.Destination(Dest.TRASH_SEARCH) else view(shown)?.let { Screen.Destination(Dest.SEARCH, searchFrom(it).arg) }

    /** Today, Completed and the trash: in the web app one step in front of the list you came from (`toView` in public/app.js). */
    private fun isView(s: Screen.Destination): Boolean = s.id == Dest.TODAY || s.id == Dest.TRASH || view(s) == TaskView.Done

    /**
     * The bottom bar or the drawer goes to [to], a list, Today, Completed or the trash, as a click in `#side` does in
     * public/app.js. A list is where the app starts from: Back leaves the app there. The other three stand in front of
     * the list you came from, in each other's place, so Back goes to that list in one step. What was open on top (a
     * page, a search, a list opened from a row) goes. [last]: the list for when there is none in the stack, because the
     * app was opened on Today.
     */
    fun go(stack: BackStack, to: Screen.Destination, last: Screen.Destination) {
        if (!isView(to)) return stack.switchTo(to)
        // The app was opened there, and nothing else is: it is there already.
        if (stack.screens == listOf(to)) return
        val steps = stack.screens.filterIsInstance<Screen.Destination>().filter { isView(it) || isTaskScreen(it) }
        val list = steps.takeWhile { !isView(it) }.lastOrNull() ?: last
        stack.show(listOf(list, to))
    }

    /**
     * The bottom bar or the drawer opens the page [to] (the Calendar, Tidy up, Help, Settings) in front of the screen
     * with tasks, Completed or the trash that is there; a new task that is being typed in it stays. One page takes the place of the other (`pageStep` in
     * public/app.js), so Back never goes from page to page. A block of Settings ([to] with an argument) lies on the list
     * of Settings when that is open.
     *
     * Settings is the exception: it lies on the page that is there ([under], whether a screen is such a page), so Back
     * leads to where you came from.
     *
     * [keep]: the screens that stand beside a page and not under it, so they stay (the open task in the third column).
     */
    fun openPage(stack: BackStack, to: Screen.Destination, keep: (Screen.Destination) -> Boolean = { false }, under: (Screen.Destination) -> Boolean = { false }) {
        val screens = stack.screens.filterIsInstance<Screen.Destination>()
        val step = screens.indexOfLast { isView(it) || isTaskScreen(it) || isSearch(it) } + 1
        val over = screens.drop(step)
        val card = over.firstOrNull { !keep(it) }?.takeIf { it.id == Dest.ADD }
        val list = to.copy(arg = null)
        val pages = if (to.id == Dest.SETTINGS) over.takeWhile { it.id != Dest.SETTINGS }.filter(under) else emptyList()
        stack.show(screens.take(step) + over.filter { it == card || keep(it) || it in pages } + listOfNotNull(list.takeIf { to.id == Dest.SETTINGS && to.arg != null && it in over }, to))
    }

    /**
     * [screens] with the card for a new task where it belongs: there is one, and with something in it ([filled]) it stays
     * open as in the web app, at the top of whatever list, or Today, is shown last. So it goes along to another list, is
     * still there after back, and lies under a page. A sheet with it (driving mode) stays where it is.
     *
     * [quiet]: the card that is there came along and was not opened by hand; under a page it goes when it is empty by now.
     */
    fun withCard(screens: List<Screen.Destination>, filled: Boolean, quiet: Boolean = false): List<Screen.Destination> {
        val card = screens.indexOfLast { it.id == Dest.ADD }
        val one = screens.filterIndexed { i, s -> s.id != Dest.ADD || i == card }
        val none = one.filter { it.id != Dest.ADD }
        if (!filled) return if (quiet && one.last().id != Dest.ADD) none else one
        val list = none.indexOfLast(::isTaskScreen)
        if (list < 0 || one.indexOfLast { it.id == Dest.ADD } > list) return one
        return none.take(list + 1) + Screen.Destination(Dest.ADD, addView(none).arg) + none.drop(list + 1)
    }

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

    /** What the line at the foot of the top bar says, or null: nothing. Sending only when it takes long ([slowSave]). */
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
        view(shown) != null || shown.id == Dest.TRASH || isSearch(shown) -> false
        shown.id == Dest.SETTINGS -> shown.arg != null
        else -> place == NavPlace.None
    }

    /**
     * Are you in Settings: on its start, on one of its pages, or on a screen that was opened out of it (Help, the
     * permissions)? [stack]: the screens up to the one that is drawn. Not any more on a screen with tasks, or on one with
     * an entry of its own in the bar ([bar], their ids). On a phone the top bar is then for Settings alone: the way back
     * and the title or the search, no gear, no light/dark, and no bar at the bottom.
     */
    fun inSettings(stack: List<Screen.Destination>, bar: Collection<String> = emptyList()): Boolean =
        stack.takeLastWhile { !isTaskScreen(it) && !isView(it) && it.id !in bar }.any { it.id == Dest.SETTINGS }

    /** Is [shown] a screen with its search field in the top bar when that bar is its own: the start of Settings. */
    fun hasField(shown: Screen.Destination): Boolean = shown.id == Dest.SETTINGS && shown.arg == null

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
     * What a tap on the gear does (`goSettings` in public/app.js): it opens Settings in front of the tasks that are
     * there, or of the Calendar or another page, so back leads there again ([openPage]). With Settings on the
     * screen nothing happens; from one of its blocks, or from a screen that was opened out of Settings, it goes back to
     * the list of Settings instead of opening it once more. [keep] and [under]: as in [openPage].
     */
    fun openSettings(stack: BackStack, keep: (Screen.Destination) -> Boolean = { false }, under: (Screen.Destination) -> Boolean = { false }) {
        val settings = Screen.Destination(Dest.SETTINGS)
        val screens = stack.screens.filterIsInstance<Screen.Destination>()
        val at = screens.lastIndexOf(settings)
        if (at < 0) openPage(stack, settings, keep, under) else stack.show(screens.take(at + 1) + screens.drop(at + 1).filter(keep))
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
