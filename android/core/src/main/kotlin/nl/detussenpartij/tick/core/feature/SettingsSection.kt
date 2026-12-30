package nl.detussenpartij.tick.core.feature

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * The subjects of Settings, in the order of its start screen: each is one row there, and the page behind it. Every
 * setting stands in one of them. A new feature picks one that is there; a new subject only when nothing fits, and
 * never more than twelve.
 */
enum class SettingsGroup {
    /** Who you are, on which devices, your data, logging out. */
    Account,

    /** How the app looks. */
    Display,

    /** What the phone tells you, and when. */
    Notify,

    /** Your places, the notifications there, and on the road. */
    Places,

    /** The calendars Tick knows. */
    Calendars,

    /** Adding tasks and ticking them off. */
    Tasks,

    /** What uses AI, and how much of it is left today. */
    Ai,

    /** The tasks on the home screen. */
    Widget,

    /** How Tick counts days and weeks. */
    Time,

    /** Permissions: what this phone must allow for the features that are on. */
    Phone,

    /** What few people need: links with other apps, parts of the app on and off. */
    Advanced,

    /** How things work, what is new, which version this is. */
    Help;

    /** The argument of `Dest.SETTINGS` that opens this group. No section has such an id: theirs have no dash. */
    val arg: String get() = "group-" + name.lowercase()
}

/**
 * The headings on the page of a group, so the settings of different features can stand together under one. A heading is
 * only drawn while something stands under it.
 */
enum class SettingsHeading {
    /** Notifications: when they come. */
    Reminders,

    /** Notifications: what the app itself shows. */
    InTick,

    /** Notifications and places: do the notifications work? */
    Check,

    YourPlaces, OnTheRoad,

    /** Calendars: the ones of this phone. */
    OnThisPhone,

    /** Help: the app itself. */
    App,
}

/** Where a [SettingsSection] is drawn. */
sealed interface SettingsPlace {
    /** On the page of its group, in boxes of its own (`RowGroup`), which the content draws: for what stands apart from the rows around it. */
    data object Boxes : SettingsPlace

    /**
     * On the page of its group, as rows (`core/design/SettingRows.kt`: `OpenRow`, `SwitchRow`, `SplitRow`,
     * `ChoiceRow`): the content draws one or more of them, without a box, and they stand in one box with the rows
     * before and after them.
     */
    data object Rows : SettingsPlace

    /** On top of the page of its group, above every heading: the large switch ([SettingsMaster]). */
    data object Top : SettingsPlace

    /**
     * At the end of the page of its group, under everything else: the switch of a feature as an ordinary row
     * ([SettingsMaster.atFoot]).
     */
    data object Foot : SettingsPlace

    /** A row on the screen of its group, that opens a page of its own with the content, which draws its own boxes there: for what is long or rarely needed. */
    data object Page : SettingsPlace

    /** A page of its own as [Page], opened from a row another section draws ([LocalSettingsOpen]): it has no row itself. */
    data object Behind : SettingsPlace

    /** A row that opens the screen [dest] ([Destination]) with [arg]. */
    data class Screen(val dest: String, val arg: String? = null) : SettingsPlace

    /** A row that does something else, such as leaving the app. */
    class Action(val run: @Composable () -> (() -> Unit)) : SettingsPlace
}

/** What a section says for the row of its group on the start screen ([SettingsSection.line]). */
sealed interface SettingsLine {
    /** Nothing: the next section of the group may say something. */
    data object None : SettingsLine

    /** How it stands is not known yet (the server never said). Never a guess: the row describes itself instead. */
    data object Unknown : SettingsLine

    /**
     * How it stands now, in a few words with a capital: "Overdue tasks at 09:00".
     *
     * @property warning something is wrong that the person must not overlook: the line is in the colour of a warning.
     *   The words themselves say what is wrong; the colour is never alone.
     */
    data class Says(val text: String, val warning: Boolean = false) : SettingsLine

    companion object {
        /** [text], or [Unknown] while there is none. */
        fun of(text: String?): SettingsLine = if (text == null) Unknown else Says(text)
    }
}

/**
 * One setting as the search field of Settings finds it.
 *
 * @property id unique in all of Settings. The setting is drawn in a `SettingSpot` with this id (`core/design`), so
 *   the screen can open at it; the id of the section itself needs none.
 * @property name what the setting is called where it stands.
 * @property words other everyday words for it, with spaces between them ("light dark night"). Both the name and the
 *   words are searched in every language of the app.
 */
class SettingsFind(val id: String, @param:StringRes val name: Int, @param:StringRes val words: Int)

/**
 * A piece of Settings a feature brings ([Feature.settings]): one setting, or a few that belong together. Settings
 * draws it on the page of its [group], finds it with its search field, and asks its [line] for the row of the group
 * on the start screen; it knows no feature by name.
 *
 * @property id unique across all features, and the name it is opened by: `Navigator.open(Dest.SETTINGS, id)` shows
 *   the screen it is on, at the right place.
 * @property order its place within the [group], low first; under a [heading] the lowest order of what stands there counts.
 * @property heading the heading it shares with others; without one it stands in a box without a heading.
 * @property words see [SettingsFind.words]; what the section is found by, unless it has [finds].
 * @property finds the settings in it, when it has more than one. Name every setting: one that is not named here is
 *   not found.
 * @property everyDevice it is one of the settings of the account (`AccountSettings`), changed on the server and only
 *   with a login that may. When it cannot be changed at all now (an older login, an older Tick) the page says why, once,
 *   above the first box with such a setting. That it counts for all devices is for [info] to say.
 * @property info a sentence for the explanation at the foot of the page of its group: what a person has to know, or
 *   whether it counts for this phone or for all devices. The page writes those of all its sections after each other,
 *   each sentence once; keep it to two for a page.
 * @property icon in front of its row ([SettingsPlace.Page], [SettingsPlace.Screen] and [SettingsPlace.Action]).
 * @property subtitle the second line of its row: how it stands now, or what it is for.
 * @property row draws the row of a [SettingsPlace.Page] itself, for one that also has a switch (`SplitRow`); it is given what
 *   opens the page. Null: the ordinary row, with [icon] and [subtitle].
 * @property line what it says for the row of its group on the start screen. One line there, so the first section of the
 *   group (by [order]) that does not say [SettingsLine.None] decides. Read it from what the phone has itself, and
 *   follow it: the line must be there at once and stay right. Null: it never says anything.
 * @property dot is there something new in it? Then its row, its group and Settings itself have a dot.
 * @property notice draws a card on top of the start screen while something in it does not work and the user can solve
 *   that, and nothing otherwise.
 * @property pageNotice the same on top of the page of its group (`WarningCard` in `core/design`).
 * @property stays it is also there while the user has its feature switched off (your places, which you also pick for a
 *   task by hand). Without it everything of a feature that is off is gone, but for its [Feature.master].
 * @property needs the id of the feature it means nothing without: gone while the user has that one switched off.
 * @property content the settings themselves; empty for a row that opens something else.
 */
class SettingsSection(
    val id: String,
    @param:StringRes val title: Int,
    val group: SettingsGroup,
    val order: Int,
    @param:StringRes val words: Int,
    val heading: SettingsHeading? = null,
    val place: SettingsPlace = SettingsPlace.Rows,
    val finds: List<SettingsFind> = listOf(SettingsFind(id, title, words)),
    val everyDevice: Boolean = false,
    val icon: ImageVector? = null,
    val subtitle: (@Composable () -> String?)? = null,
    val row: (@Composable (open: () -> Unit) -> Unit)? = null,
    val line: (@Composable () -> SettingsLine)? = null,
    val dot: (@Composable () -> Boolean)? = null,
    val notice: (@Composable () -> Unit)? = null,
    val pageNotice: (@Composable () -> Unit)? = null,
    val info: (@Composable () -> String?)? = null,
    val stays: Boolean = false,
    val needs: String? = null,
    val content: @Composable () -> Unit = {},
)

/**
 * Opens something from a page of Settings: the id of a destination and its argument. In a wide window a page of Settings
 * then opens beside the start screen. Null outside Settings: use the navigator.
 */
val LocalSettingsOpen = staticCompositionLocalOf<((dest: String, arg: String?) -> Unit)?> { null }

/**
 * The switch of a feature on a page of Settings ([Feature.master]), large on top of it or as an ordinary row at its
 * end: the same switch, with the same stored value, as the one the feature has in the list of features. It is there
 * whether the feature is on or off; while it is off the rest of what the feature brings is gone, but for what
 * [SettingsSection.stays].
 *
 * It is drawn as "off" too while the phone does not allow what the feature needs ([access]), with a line that says
 * what is missing: a switch that says "on" while nothing comes would be a lie.
 *
 * Its id among the sections of Settings is the id of the feature, so `Navigator.open(Dest.SETTINGS, "places")` opens
 * the page at the switch.
 *
 * @property group the page it stands on; one per page.
 * @property title what a person does with it: "Use notifications".
 * @property words see [SettingsFind.words].
 * @property atFoot false: the large switch, on top ([SettingsPlace.Top]); true: a row at the end ([SettingsPlace.Foot]).
 * @property off what the start screen says while the person has it switched off; null: whatever the rest of the group says.
 * @property offWarns being off is to be seen at once: [off] is then a warning. For what nearly everybody needs.
 * @property note the line under the title of the switch, with whether it is switched on; while something is missing that
 *   is said instead.
 * @property access what the phone must allow, and the way to ask for it; null when it needs nothing. What is missing is
 *   said once on the start screen, in the card on top of it, so not at the row of the group too.
 * @property notice see [SettingsSection.pageNotice].
 * @property offQuestion what to ask before it is switched off ("Turn off notifications?") and what being off then means;
 *   null: it is switched off at once. Cancel changes nothing.
 */
class SettingsMaster(
    val group: SettingsGroup,
    @param:StringRes val title: Int,
    @param:StringRes val words: Int,
    val atFoot: Boolean = false,
    @param:StringRes val off: Int? = null,
    val offWarns: Boolean = false,
    val note: (@Composable (on: Boolean) -> String?)? = null,
    val access: (@Composable () -> MasterAccess)? = null,
    val notice: (@Composable () -> Unit)? = null,
    val offQuestion: OffQuestion? = null,
)

/** The question before a [SettingsMaster] goes off: its title and the line under it. */
class OffQuestion(@param:StringRes val title: Int, @param:StringRes val text: Int)

/**
 * How the phone stands for a [SettingsMaster], read again every time the screen comes back.
 *
 * @property missing what is still needed, as one line ("Still needed: allow location all the time"); null when the
 *   phone allows everything.
 * @property title and [why]: the window that explains it before the phone asks.
 * @property allow goes straight to the phone's question, or to the right screen of its settings: the explanation was
 *   just given.
 * @property ask the same with the explanations where they are needed: for a switch that was just turned on.
 * @property opens the phone does not ask (any more): both lead to its settings, and a button for it says so.
 */
class MasterAccess(val missing: String?, val title: String, val why: String, val allow: () -> Unit, val ask: () -> Unit, val opens: Boolean = false)
