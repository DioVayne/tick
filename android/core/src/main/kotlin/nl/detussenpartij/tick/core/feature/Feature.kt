package nl.detussenpartij.tick.core.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import nl.detussenpartij.tick.core.model.Task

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
     * Something this feature draws over the whole app, on top of every screen (the confetti of a tick), or null. It
     * must not take touches: draw only. `lastTap` gives where the screen was touched last (px in the window), or null.
     */
    val appLayer: (@Composable (lastTap: () -> Offset?) -> Unit)? get() = null

    /** Lines this feature adds to the timeline in the composer and the detail panel (when, repeat, place, …). */
    fun timelineLines(): List<TimelineLine> = emptyList()

    /** The block this feature adds to Settings, or null. See [SettingsSection] for where it lands. */
    val settingsSection: SettingsSection? get() = null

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
 * @property content the screen; `arg` is what the opener passed (a task id, a list id) or null.
 * @property mark what its entry in the bar shows besides the icon and the name (a number); null for nothing.
 * @property covers an [overlay] that covers the whole app (the round of Tidy up): while it is open the screen under
 *   it is not there for a screen reader either, and the drawer does not open with a swipe.
 * @property offered is its entry in the bar and the drawer there right now? Asked while the shell draws them; without
 *   it the entry is always there. For a feature that stays on while the account has it switched off, so its block in
 *   Settings (with the switch to turn it on again) stays: Tidy up.
 * @property undoBar does the screen draw the bar with Undo itself (every screen with task rows does)? On another
 *   screen the shell draws it, for a task that was deleted while it lay over that screen.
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
    val covers: Boolean = false,
    val offered: (@Composable () -> Boolean)? = null,
    val undoBar: Boolean = false,
)

/**
 * What the entry of a [Destination] in the bottom bar shows besides its icon and its name, as the entry "Tidy up" of
 * public/bottombar.js with its number of old tasks.
 *
 * @property count the number on the icon, drawn quietly (grey), and behind the name in the drawer; 0 for none.
 * @property description what a screen reader says for the entry instead of its name ("Tidy up: 7 old tasks").
 * @property tint the colour of the icon while the entry is not the current one; null for the bar's own grey.
 * @property dot a small dot at the entry: something new waits there (the dot of "What's new" at Settings).
 */
class BarMark(val count: Int = 0, val description: String? = null, val tint: Color? = null, val dot: Boolean = false)

/** Where the shell shows the entry of a [Destination]. */
enum class NavPlace { BottomBar, Sidebar, None }

/**
 * A feature's marks on a task row, in the line under the title (after the time, the place and the list), as the web
 * app draws "Shared with Alex" and "Take it" there.
 *
 * @property shows has this feature anything to draw for the task? Asked for every row that is drawn, on the main
 *   thread: only look at the task itself. A row without a mark then keeps its height.
 * @property content draws the marks: small, one line high (a text in the `meta` style, an icon of 13 dp, a pill).
 */
class TaskRowSlot(val shows: (task: Task) -> Boolean, val content: @Composable (task: Task) -> Unit)

/**
 * A block a feature draws in the task screens, scrolling with the rows.
 *
 * @property id unique across all features; start it with the feature id.
 * @property above over the first row (invitations that wait for an answer); false: under the last row.
 * @property content draws it, and draws nothing when it has nothing to show; `view` is the screen it is on, as
 *   `TaskView.arg` names it (all tasks, one list, Today).
 */
class ListPart(val id: String, val above: Boolean, val content: @Composable (view: String) -> Unit)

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
 * @property section for a line from [TimelineOrder.NOTES] on: in the detail panel the line draws its whole block itself,
 *   heading and cards (the web app's Attachments: a heading with several cards under it, and nothing at all when
 *   there is nothing to show). Without it the panel puts the line in one card.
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
    /** From here on: the lines behind "Description, subtasks or attachment". */
    const val NOTES = 800
    const val SUBTASKS = 900
    const val ATTACHMENT = 1000
}

/**
 * A feature's block in Settings. Settings is a list of rows in groups, as in the web app (public/settingsview.js):
 * each block is one row with its [icon], [title] and [subtitle], and opens as a screen of its own with [content].
 *
 * Only [id], [title] and [content] are needed: a block that says nothing more lands in [SettingsGroup.Use], by its
 * [order], with a plain icon.
 *
 * @property id unique across all features; the name the block is opened by (`Navigator.open(Dest.SETTINGS, id)`).
 * @property order the place within its [group], low first.
 * @property group the group the row stands in.
 * @property icon the icon in front of the row.
 * @property subtitle a short second line under the title ("This device only"), or null for none.
 * @property dot is there something new in this block? Its row then has a dot, and so has Settings in the menu.
 * @property opens the id of a screen ([Destination]) the row opens instead of a block of its own ("Tick on this
 *   phone" is a whole screen); [content] is then only drawn where that screen does not exist.
 */
class SettingsSection(
    val id: String,
    val title: @Composable () -> String,
    val order: Int = 0,
    val group: SettingsGroup = SettingsGroup.Use,
    val icon: ImageVector? = null,
    val subtitle: (@Composable () -> String?)? = null,
    val dot: (@Composable () -> Boolean)? = null,
    val opens: String? = null,
    val content: @Composable () -> Unit,
)

/** The groups of Settings, in the order they are drawn; Use, You and Admin are those of the web app. */
enum class SettingsGroup {
    /** Above the groups, without a heading: "What's new". */
    Top,

    /** "Use": how the app looks and what it does on this phone. */
    Use,

    /** "For you": notifications, your account, this phone. */
    You,

    /** "Manage": your data, the features, updates, about the app. */
    Admin,

    /**
     * Not a row of its own: drawn inside Display, under what is kept on this phone, with its title above it. For what
     * is about the look but saved on the account (the background photo, the celebration, the driving mode, Tidy up).
     */
    Display,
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
