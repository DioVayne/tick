package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.logic.Slot
import nl.detussenpartij.tick.logic.Today

/** What the quiet mark in the top bar says about the sync. */
enum class SyncMark {
    None,

    /** A change was refused or set aside: the user has to look at it. */
    Refused,
    Offline,

    /** Offline, and changes made on this phone wait to be sent. */
    OfflineWaiting,

    /** Changes are being sent, and that takes longer than a moment. */
    Saving,

    /** Fetching, and that takes longer than a moment. */
    Syncing,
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

    /** The screen of a view, for the stack. */
    fun screen(view: TaskView): Screen.Destination =
        if (view == TaskView.Today) Screen.Destination(Dest.TODAY) else Screen.Destination(Dest.TASKS, view.arg)

    /** The view a screen shows, or null when it is not a screen with tasks. */
    fun view(s: Screen.Destination): TaskView? = when (s.id) {
        Dest.TODAY -> TaskView.Today
        Dest.TASKS -> TaskView.parse(s.arg)
        else -> null
    }

    /**
     * What the mark in the top bar shows. Sending and fetching only show when they take long ([slowSave], [slowSync]):
     * a mark that flashes at every change says nothing.
     */
    fun syncMark(s: SyncState, slowSync: Boolean, slowSave: Boolean): SyncMark = when {
        s.aside.isNotEmpty() -> SyncMark.Refused
        s.offline -> if (s.waiting > 0) SyncMark.OfflineWaiting else SyncMark.Offline
        s.waiting > 0 && slowSave -> SyncMark.Saving
        s.syncing && slowSync -> SyncMark.Syncing
        else -> SyncMark.None
    }

    /**
     * Does the title of the top bar keep enough room beside the words of the mark? It does when it fits whole, or when
     * what is [left] still shows a good part of it (about a dozen letters). With large text on a small screen it does
     * not ("Bo…"); then the mark is its dot alone. All in pixels; [em] is the size of the title's letters.
     */
    fun titleFits(title: Int, left: Int, em: Float): Boolean = title <= left || left >= TITLE_EMS * em

    private const val TITLE_EMS = 6.5f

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
