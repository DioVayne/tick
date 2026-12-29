package nl.detussenpartij.tick.core.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import nl.detussenpartij.tick.core.design.Backdrop
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.ColumnScroll

/**
 * One switchable part of Tick: Today, the widget, place alerts, voice add, …
 *
 * A feature is a package `nl.detussenpartij.tick.feature.<id>` in the app module with one object that implements this
 * interface, plus one line in the app's feature list. Nothing else knows the feature exists: the shell, the task row,
 * the composer and Settings ask the [FeatureRegistry] what the enabled features contribute. So adding a feature is a
 * new package and one line, and a feature that is off draws nothing and starts no work.
 *
 * Every contribution point below has a default that contributes nothing; a feature overrides only what it has.
 *
 * Rules:
 * - `:core` never imports a feature (LayeringTest), and a feature does not import another feature or the shell: what
 *   features share lives in `:core`.
 * - Whether a feature is on is decided by three layers, see [FeatureRegistry].
 */
interface Feature {
    /**
     * Stable name: lowercase letters and digits, the same as the package name. It is the key of the user's switch and
     * the name a build uses to leave the feature out, so never rename it once released.
     */
    val id: String

    /**
     * Can this feature exist here? Check what the feature itself needs from the build and the server, for example
     * `!ctx.build.playStore && ctx.server.flag("voiceTasks")`. Must be cheap and free of side effects: it is asked
     * again whenever a switch changes.
     *
     * The registry adds the general checks on top: the build did not leave the id out ([BuildFlags.compiledOut]) and
     * the user did not switch it off ([UserSwitches]).
     */
    fun available(ctx: FeatureContext): Boolean = true

    /**
     * Does the user get a switch for this under Settings → Features? Parts the app cannot do without (the task list,
     * Settings itself) say false and are then on whenever [available] says so.
     */
    val userSwitchable: Boolean get() = true

    /** Screens this feature adds to the app. */
    fun destinations(): List<Destination> = emptyList()

    /** The marks this feature draws on a task row (who it is shared with, who took it on), or null. */
    val taskRowSlot: TaskRowSlot? get() = null

    /**
     * What Settings calls this feature at its switch: a real name a person recognises ("Shared lists"), never the
     * [id]. Every feature has one (`FeatureListTest` says which text to add when one is missing).
     */
    val name: (@Composable () -> String)? get() = null

    /** One short line under the name at its switch: what the feature does, in plain words. Every feature has one. */
    val about: (@Composable () -> String)? get() = null

    /**
     * What the feature still needs before it can work, as one line under its switch ("The phone does not allow this
     * yet: Location"), or null when it has all it needs. Asked while Settings → Features is open: keep it cheap.
     */
    val needsLine: (@Composable () -> String?)? get() = null

    /** What this feature draws in every task screen above or under the rows (invitations, the completed tasks of a shared list). */
    fun listParts(): List<ListPart> = emptyList()

    /**
     * A button where a new task starts, for another way to make one than typing (the microphone), or null: at the end of
     * the bar "New task" above the tasks, and in the card for a new task in front of its cross. `list` is the list the
     * task is for. At most 48 dp wide.
     */
    val addButton: (@Composable (list: String) -> Unit)? get() = null

    /**
     * Something this feature draws over the whole app, on top of every screen (the confetti of a tick), or null. It
     * must not take touches: draw only. `lastTap` gives where the screen was touched last (px in the window), or null.
     */
    val appLayer: (@Composable (lastTap: () -> Offset?) -> Unit)? get() = null

    /**
     * What this feature lays behind the whole app (the background photo), or null. The shell draws it under every
     * screen and makes the surfaces on it see-through (`core/design/Backdrop.kt`). Called while the screens are open;
     * the function itself gives null while there is nothing. The first feature that has something wins.
     */
    val backdrop: (@Composable () -> Backdrop?)? get() = null

    /** What this feature shows in the third column of a wide window while no task is open there; see [ColumnPart]. */
    fun columnParts(): List<ColumnPart> = emptyList()

    /** Lines this feature adds to the timeline in the composer and the detail panel (when, repeat, place, …). */
    fun timelineLines(): List<TimelineLine> = emptyList()

    /**
     * What this feature adds to Settings, each with its group and its place there; see [SettingsSection]. Asked again
     * when the features that are on or the answer of the [server] change: leave out what this Tick does not have.
     * Must be cheap and free of side effects.
     */
    fun settings(server: ServerConfig): List<SettingsSection> = emptyList()

    /**
     * The switch of this feature on a page of Settings, for a feature that is what that page is about; see
     * [SettingsMaster]. Only for one with a switch ([userSwitchable]).
     */
    val master: SettingsMaster? get() = null

    /**
     * The language of the app changed (in the app, or in the phone's settings): redo what was made with texts in the
     * old language and stays around (the name of a notification channel, a widget). Screens need nothing: they are
     * drawn again. Called for enabled features only, on the main thread: return quickly.
     */
    fun onLanguageChanged() {}

    /**
     * The feature has become enabled: start background work (jobs, geofences, listeners). Called once per switch-on,
     * on the thread that changed the switch, so return quickly and move real work off the main thread.
     */
    fun start(ctx: FeatureContext) {}

    /**
     * The feature has been switched off: stop everything [start] began, in an earlier start of the app too. Also called
     * once in every start of the app while the user has the feature switched off, without a [start] before it: it must
     * be safe to repeat, and return quickly (real work off the main thread).
     */
    fun stop() {}

    /**
     * A notification event (a push message, a tap on a notification or one of its buttons). Return true when this
     * feature handled it; the registry then stops asking.
     */
    fun onNotification(event: NotificationEvent): Boolean = false
}

/**
 * A screen in the app.
 *
 * @property id unique across all features; the name the back stack and [nl.detussenpartij.tick.core.nav.Navigator]
 *   use. Start it with the feature id.
 * @property label the name of its entry in the bar, as a text resource of the app (texts come from public/i18n.js).
 * @property place where the shell offers it; [NavPlace.None] for screens that are only opened from other screens.
 * @property order position within its place, low first.
 * @property title the title above the screen when that depends on `arg` (the name of a list); without it [label].
 * @property overlay drawn over the screen below instead of in its place (a sheet): that screen stays visible, and
 *   going back closes the overlay.
 * @property inList an overlay that stands in the task list itself when that is the screen below, in the place of the
 *   bar at its top ([nl.detussenpartij.tick.core.tasklist.TopCard]): the list stays in reach. Over another screen it
 *   is a sheet like the others.
 * @property content the screen; `arg` is what the opener passed (a task id, a list id) or null.
 * @property mark what its entry in the bar shows besides the icon and the name (a number); null for nothing.
 * @property offered is its entry in the bar and the drawer there right now? Asked while the shell draws them; without
 *   it the entry is always there. For a feature that stays on while the account has it switched off, so its block in
 *   Settings (with the switch to turn it on again) stays: Tidy up.
 * @property menuLabel its name in the drawer, when that is another one than in the bar (the bar says "Tidy up" where the
 *   drawer says "Tickmanager"); without it [title], or else [label].
 * @property undoBar does the screen draw the bar with Undo itself (every screen with task rows does)? On another
 *   screen the shell draws it, for a task that was deleted while it lay over that screen.
 * @property fresh once it is closed (gone from the back stack) it starts anew the next time: no scroll position, no
 *   typed words. Without it a screen is as it was left.
 * @property alone the screen has no bottom bar under it (driving mode). The way to the menu is in the top bar then,
 *   with the name of the task screen it lies over.
 * @property within the id of the page this screen is a part of (a round of Tidy up, the search in the trash): the top
 *   bar has the name of that page, its entry in the bars is the chosen one, and there is no arrow back, since the
 *   screen has a way back of its own.
 * @property noBar the bottom bar is away while this screen shows, until the screen asks for it back
 *   ([nl.detussenpartij.tick.core.nav.WithBottomBar]): a round, where a tap beside the card would lose it.
 * @property column an overlay that stands in the third column where the window has one, beside the screen instead of
 *   over it (the open task). One at a time: the next one takes its place.
 * @property backTo what the way back to it says, from a task that was opened over it, as a whole sentence ("Back to
 *   tidying up"); without it the name of the screen.
 * @property page what the screen paints behind itself when that is not the colour of the app's pages (the grey of
 *   Settings): the shell paints it under the top bar and beside the screen too. Not asked where a photo lies behind the app.
 */
class Destination(
    val id: String,
    val label: @Composable () -> String,
    val icon: ImageVector? = null,
    val place: NavPlace = NavPlace.None,
    val order: Int = 0,
    val title: (@Composable (arg: String?) -> String)? = null,
    val overlay: Boolean = false,
    val content: @Composable (arg: String?) -> Unit,
    val mark: (@Composable () -> BarMark?)? = null,
    val offered: (@Composable () -> Boolean)? = null,
    val menuLabel: (@Composable () -> String)? = null,
    val undoBar: Boolean = false,
    val fresh: Boolean = false,
    val inList: Boolean = false,
    val alone: Boolean = false,
    val within: String? = null,
    val noBar: Boolean = false,
    val column: Boolean = false,
    val backTo: (@Composable () -> String)? = null,
    val page: (@Composable () -> Color)? = null,
)

/**
 * What the entry of a [Destination] in the bottom bar shows besides its icon and its name, as the entry "Tidy up" of
 * public/bottombar.js with its number of old tasks.
 *
 * @property count the number on the icon, drawn quietly (grey), and behind the name in the drawer; 0 for none.
 * @property description what a screen reader says for the entry instead of its name ("Tidy up: 7 old tasks").
 * @property tint the colour of the icon while the entry is not the current one; null for the bar's own grey.
 * @property menuTint the colour of the icon in the drawer, whether or not the entry is the current one; null for the
 *   drawer's own.
 * @property dot a small dot at the entry: something new waits there (the dot of "What's new" at Settings).
 */
class BarMark(val count: Int = 0, val description: String? = null, val tint: Color? = null, val dot: Boolean = false, val menuTint: Color? = null)

/** Where the shell shows the entry of a [Destination]. */
enum class NavPlace { BottomBar, Sidebar, None }

/**
 * A feature's marks on a task row, in the line under the title, as the web app draws "Shared with Alex" and "Take it"
 * there. That line has one order, whatever feature is on (`taskItem` in public/render.js): who takes it, the time, the
 * place, the trigger, shared with, how long it takes, the files, and the first line of the notes at the end.
 *
 * @property shows has this feature anything to draw for the task? Asked for every row that is drawn, on the main
 *   thread: only look at the task itself. A row without a mark then keeps its height.
 * @property order where in that line: one of the numbers below. A feature that does not say stands behind who it is
 *   shared with and before the files: the place of the duration.
 * @property openOnly not on a row that is ticked, also not in the moment it still waits for Undo.
 * @property content draws the marks: small, one line high (`RowMark`, or a text in the style of `rowMetaStyle`).
 */
class TaskRowSlot(
    val shows: (task: Task) -> Boolean,
    val order: Int = DURATION,
    val openOnly: Boolean = false,
    val content: @Composable (task: Task) -> Unit,
) {
    companion object {
        /** Before the time: who takes the task on. */
        const val CLAIM = 0

        /** From here on behind the time and the place. */
        const val TRIGGER = 10
        const val SHARED = 20
        const val DURATION = 30
        const val FILES = 40
    }
}

/**
 * A block a feature draws in the task screens, scrolling with the rows.
 *
 * @property id unique across all features; start it with the feature id.
 * @property above over the first row (invitations that wait for an answer); false: under the last row.
 * @property content draws it, and draws nothing when it has nothing to show; `view` is the screen it is on, as
 *   `TaskView.arg` names it (all tasks, one list, Today).
 * @property order where it stands among the parts on the same side, the lowest on top; with the same number in the order
 *   of the features. What says that something does not work stands over everything else ([FIRST]).
 * @property typing does it stay while somebody types in the search of that list? The bar for a new task does not.
 * @property known for a part above the rows that has to look something up first: does it know by now whether it shows
 *   something? Asked from the moment the list is opened, beside the reading of the tasks, so the two come on the screen
 *   together. `listParts()` is called once for a list, so what was looked up can wait in the part for [content].
 */
class ListPart(
    val id: String,
    val above: Boolean,
    val order: Int = 50,
    val typing: Boolean = above,
    val known: (@Composable () -> Boolean)? = null,
    val content: @Composable (view: String) -> Unit,
) {
    companion object {
        const val FIRST = 0
    }
}

/**
 * What stands in the third column of a wide window while no task is open (`emptyPanel` in public/agendagrid.js): the
 * appointments of today, Tidy up. When no feature has anything there, it says "Pick a task".
 *
 * @property id unique across all features; start it with the feature id.
 * @property order the place in the column, low first.
 * @property above next to another part it stays above it, in a small form, while the rest scrolls under it.
 * @property shows is it there beside the page `page` (the id of its [Destination])? Null: not known yet; the column
 *   then stays empty for the moment, so nothing is drawn that goes again.
 * @property content draws it; `alone`: nothing else stands in the column, so there is room for the whole of it. The
 *   navigator there opens a page as the menu does, in the place of another page.
 */
class ColumnPart(
    val id: String,
    val order: Int = 50,
    val above: Boolean = false,
    val shows: @Composable (page: String) -> Boolean?,
    val content: @Composable (alone: Boolean, scroll: ColumnScroll) -> Unit,
)

/**
 * A line in the timeline of the composer and the detail panel: the place of a task, who it is shared with, a Home
 * Assistant trigger, an attachment. The lines every task has (when, repeat, list, notes, subtasks) are built in
 * (`core/taskedit`); a feature's line is drawn between them, at its [order].
 *
 * Draw the line with `TimelineRow` of `core/taskedit` (the dot or tile with [icon], the sentence, Clear), so that it
 * looks like the built-in ones in both places. `LocalTimelineScope` gives the task that is open (null in the
 * composer) and `put(field, value)`: in the composer that sets a field of the task that is being made, in the detail
 * panel it sends the change.
 *
 * @property order the place among the lines, low first; see [TimelineOrder] for the places of the web app's lines
 *   (public/steps.js, composer.js and detail.js). From [TimelineOrder.NOTES] on the line belongs to "Description,
 *   subtasks or attachment": the composer shows it after a tap on that button, the detail panel under the subtasks.
 * @property icon the icon of the line: the composer shows it in its row of icons while nothing is typed yet. Without
 *   one the line is not in that row.
 * @property label what the icon is called for a screen reader ("Remind me at a place").
 * @property ownCard in the detail panel in a card of its own under the card with the built-in lines (the web app does
 *   that for "Together with" and the copies of a task); the composer has one timeline.
 * @property shows does the line belong to this task at all (`task` is null in the composer, `list` the list the task
 *   is in or will be in)? A line that says no is left out, with its card and its place on the rail. Without it the
 *   line is always there.
 * @property section for a line with its [ownCard] or from [TimelineOrder.NOTES] on: in the detail panel the line draws
 *   its whole block itself, heading and cards (the web app's "How long"; Attachments: a heading with several cards
 *   under it, and nothing at all when there is nothing to show). Without it the panel puts the line in one card.
 * @property content draws the line; `taskId` is null in the composer for a task that does not exist yet.
 */
class TimelineLine(
    val id: String,
    val order: Int = TimelineOrder.FEATURE,
    val icon: ImageVector? = null,
    val label: (@Composable () -> String)? = null,
    val ownCard: Boolean = false,
    val shows: (@Composable (task: Task?, list: String) -> Boolean)? = null,
    val section: Boolean = false,
    val content: @Composable (taskId: String?) -> Unit,
)

/**
 * The places of the lines of the timeline, as the web app orders them: the built-in ones and the ones features add.
 * A line with a number between two of these is drawn between them.
 */
object TimelineOrder {
    const val WHEN = 100
    /** "Add to calendar" (the detail panel only). */
    const val CALENDAR = 150
    const val REPEAT = 200
    const val PLACE = 300
    const val HOME_ASSISTANT = 400
    /** A line that names no place: after the triggers, before the list. */
    const val FEATURE = 450
    const val LIST = 500
    /** "Follow this task" in a shared list. */
    const val WATCH = 600
    const val SHARE = 700
    const val COPIES = 750
    /** "How long" (the detail panel only), with a heading of its own. */
    const val DURATION = 780
    /** From here on: the lines behind "Description, subtasks or attachment". */
    const val NOTES = 800
    const val SUBTASKS = 900
    const val ATTACHMENT = 1000
}

/**
 * Something that happened around a notification.
 *
 * @property kind what happened, for example `push`, `open`, `action`.
 * @property data the payload, as text.
 */
data class NotificationEvent(
    val kind: String,
    val data: Map<String, String> = emptyMap(),
)
