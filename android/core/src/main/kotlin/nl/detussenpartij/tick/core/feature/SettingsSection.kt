package nl.detussenpartij.tick.core.feature

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/** The groups of Settings, in the order of its start screen. Every setting stands in one of them. */
enum class SettingsGroup {
    /** How the app looks. */
    Display,

    /** What the phone tells you, and when: reminders, places, on the road. */
    Notify,

    /** Adding tasks and ticking them off, and the widget. */
    Tasks,

    /** The calendars Tick knows, and how it counts days and weeks. */
    Time,

    /** Who you are, on which devices, your data. */
    Account,

    /** What is new, how things work, which version this is. */
    Help,

    /** What few people need: what the phone allows, links with other apps, parts of the app on and off. */
    Advanced,
}

/**
 * The headings inside a group, so the settings of different features can stand together under one. A heading is only
 * drawn while something stands under it. A setting of its own kind needs none of these: it stands under its own title.
 */
enum class SettingsHeading { Notifications, Places, Road, Calendars, Time, Phone, Links, App }

/** Where a [SettingsSection] is drawn. */
sealed interface SettingsPlace {
    /** On the screen of its group. */
    data object Here : SettingsPlace

    /** A row on the screen of its group, that opens a page of its own with the content: for what is long or rarely needed. */
    data object Page : SettingsPlace

    /** A row that opens the screen [dest] ([Destination]) with [arg]. */
    data class Screen(val dest: String, val arg: String? = null) : SettingsPlace

    /** A row that does something else, such as leaving the app. */
    class Action(val run: @Composable () -> (() -> Unit)) : SettingsPlace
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
 * draws it on the screen of its [group], finds it with its search field, and lets its [line] count on its start
 * screen; it knows no feature by name.
 *
 * @property id unique across all features, and the name it is opened by: `Navigator.open(Dest.SETTINGS, id)` shows
 *   the screen it is on, at the right place.
 * @property order its place within the [group], low first; under a [heading] the lowest order of what stands there counts.
 * @property heading the heading it shares with others; without one it stands in a card under its own [title].
 * @property words see [SettingsFind.words]; what the section is found by, unless it has [finds].
 * @property finds the settings in it, when it has more than one. Name every setting: one that is not named here is
 *   not found.
 * @property everyDevice it is saved on the account, so it counts for all devices: Settings says so with it.
 * @property icon in front of its row ([SettingsPlace.Page], [SettingsPlace.Screen] and [SettingsPlace.Action]).
 * @property subtitle the second line of its row: how it stands now, or what it is for.
 * @property line what the group's line on the start screen says of it: how it stands now, or else what it is
 *   ("on", "week starts on Monday", "battery"), a few words that start with a small letter. Null: nothing. Read it from what the
 *   phone has itself, and follow it: the line must be there at once and stay right.
 * @property dot is there something new in it? Then its row, its group and Settings itself have a dot.
 * @property notice draws a card on top of the start screen while something in it does not work and the user can solve
 *   that, and nothing otherwise.
 * @property card false: the content draws its own cards, and stands without a heading.
 * @property content the settings themselves; empty for a row that opens something else.
 */
class SettingsSection(
    val id: String,
    @param:StringRes val title: Int,
    val group: SettingsGroup,
    val order: Int,
    @param:StringRes val words: Int,
    val heading: SettingsHeading? = null,
    val place: SettingsPlace = SettingsPlace.Here,
    val finds: List<SettingsFind> = listOf(SettingsFind(id, title, words)),
    val everyDevice: Boolean = false,
    val icon: ImageVector? = null,
    val subtitle: (@Composable () -> String?)? = null,
    val line: (@Composable () -> String?)? = null,
    val dot: (@Composable () -> Boolean)? = null,
    val notice: (@Composable () -> Unit)? = null,
    val card: Boolean = true,
    val content: @Composable () -> Unit = {},
)
