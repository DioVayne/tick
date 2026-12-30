package nl.detussenpartij.tick.feature.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.RowTint
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/** What stands under one heading on the page of a group, in the order it is drawn. */
internal class SettingsBlock(
    /** The heading; null: a box without one. */
    @param:StringRes val title: Int?,
    val sections: List<SettingsSection>,
)

/**
 * How a group looks on the start screen.
 *
 * @property title its name there and above its page; [about] what is in it, for while it has no state to tell.
 * @property tint which subjects belong together.
 * @property box the boxes of the start screen, from the top: rows with the same number stand in one.
 * @property was what the page this came from was called before and other words for it, so the search finds it by those.
 */
internal class GroupLook(@param:StringRes val title: Int, @param:StringRes val about: Int, val icon: ImageVector, val tint: RowTint, val box: Int, vararg val was: Int)

/**
 * Where an argument of `Dest.SETTINGS` leads.
 *
 * @property section the section [at] is in, or the one that is this page; null: the page of the group from its top.
 * @property page the page is [section]'s own ([SettingsPlace.Page], [SettingsPlace.Behind]); else it is the page of [group].
 * @property at the setting to open at.
 */
internal data class SettingsSpot(val group: SettingsGroup, val section: SettingsSection? = null, val page: Boolean = false, val at: String? = null)

/**
 * All of Settings there is now, and where each piece stands: the sections of Settings itself ([OwnSettings]) and
 * those the features bring (`Feature.settings`, `Feature.master`). Which group, which heading and which place comes
 * from the section; nothing here names a feature.
 */
internal object SettingsBlocks {
    fun look(group: SettingsGroup): GroupLook = when (group) {
        SettingsGroup.Account -> GroupLook(R.string.set_account, R.string.nat_about_account, TickIcons.User, RowTint.Blue, 1, R.string.nat_old_account, R.string.nat_find_account)
        SettingsGroup.Display -> GroupLook(R.string.set_display, R.string.nat_about_display, TickIcons.Palette, RowTint.Blue, 2)
        SettingsGroup.Notify -> GroupLook(R.string.set_notifications, R.string.nat_about_notify, TickIcons.Bell, RowTint.Blue, 2, R.string.nat_old_notify)
        SettingsGroup.Places -> GroupLook(R.string.set_places, R.string.nat_about_places, TickIcons.Place, RowTint.Blue, 2, R.string.nat_old_notify)
        SettingsGroup.Calendars -> GroupLook(R.string.nat_head_calendars, R.string.nat_about_calendars, TickIcons.Calendar, RowTint.Blue, 2, R.string.nat_old_time)
        SettingsGroup.Tasks -> GroupLook(R.string.nat_group_tasks, R.string.nat_about_tasks, TickIcons.Checkbox, RowTint.Green, 3, R.string.nat_old_tasks)
        SettingsGroup.Ai -> GroupLook(R.string.nat_web_ai, R.string.nat_web_ai_note, TickIcons.Sparkle, RowTint.Green, 3, R.string.nat_find_ai)
        SettingsGroup.Widget -> GroupLook(R.string.nat_name_widget, R.string.nat_about_widget, TickIcons.Blocks, RowTint.Green, 3, R.string.nat_old_tasks)
        SettingsGroup.Time -> GroupLook(R.string.nat_group_time, R.string.nat_about_time, TickIcons.Clock, RowTint.Green, 3, R.string.nat_old_time)
        SettingsGroup.Phone -> GroupLook(R.string.nat_phone_perms_title, R.string.nat_about_phone, TickIcons.Phone, RowTint.Grey, 4, R.string.nat_head_phone)
        SettingsGroup.Advanced -> GroupLook(R.string.set_advanced, R.string.nat_about_advanced, TickIcons.Sliders, RowTint.Grey, 4)
        SettingsGroup.Help -> GroupLook(R.string.help_title, R.string.nat_about_help, TickIcons.Book, RowTint.Amber, 5, R.string.nat_old_help)
    }

    @StringRes
    fun title(group: SettingsGroup): Int = look(group).title

    @StringRes
    fun title(heading: SettingsHeading): Int = when (heading) {
        SettingsHeading.Reminders -> R.string.reminders_channel
        SettingsHeading.InTick -> R.string.nat_head_in_tick
        SettingsHeading.Check -> R.string.nat_head_check
        SettingsHeading.YourPlaces -> R.string.nat_head_your_places
        SettingsHeading.OnTheRoad -> R.string.nat_head_road
        SettingsHeading.OnThisPhone -> R.string.nat_head_on_phone
        SettingsHeading.App -> R.string.nat_head_app
    }

    /** The argument of `Dest.SETTINGS` that opens [group]. No section has such an id: theirs have no dash. */
    fun arg(group: SettingsGroup): String = "group-" + group.name.lowercase()

    /** The argument of `Dest.SETTINGS` that opens the page with the switches of the features at the one of [featureId]. */
    fun featureArg(featureId: String): String = FEATURE + featureId

    private const val FEATURE = "feature-"

    /** Ids that went into another: a screen the phone kept, or a link, may still have them. */
    private val BEFORE = mapOf(
        "web.calendars" to "web.calendar",
        // A page of its own that became the page of its group.
        "account" to arg(SettingsGroup.Account), "ai" to arg(SettingsGroup.Ai), "phone" to arg(SettingsGroup.Phone),
        "quickadd.keepopen" to "quickadd",
    )

    /**
     * The sections of Settings itself and of the features, as they are on a Tick whose server said [server].
     *
     * @param on the features that are enabled.
     * @param off the ones the user switched off here: of those only the switch itself is left, and what stays.
     */
    fun of(on: List<Feature>, server: ServerConfig, off: List<Feature> = emptyList()): List<SettingsSection> {
        val there = on.map { it.id }.toSet()
        val theirs = on.flatMap { it.settings(server) } + off.flatMap { it.settings(server) }.filter { it.stays }
        val masters = (on + off).mapNotNull(::masterSection)
        return (OwnSettings.sections(theirs) + theirs + masters).filter { it.needs == null || it.needs in there }
            .sortedWith(compareBy({ it.group }, { it.order }, { it.id }))
    }

    /** Every section there is now; follows the features that go on and off and the answers of the server. */
    @Composable
    fun all(): List<SettingsSection> {
        val features = LocalFeatures.current ?: return remember { of(emptyList(), ServerConfig.NONE) }
        val enabled by features.enabledFlow.collectAsState()
        val server by features.serverFlow.collectAsState()
        return remember(enabled, server) { of(enabled, server, features.switchedOff()) }
    }

    /** The groups that have something in them. */
    fun groups(sections: List<SettingsSection>): List<SettingsGroup> = SettingsGroup.entries.filter { group -> sections.any { it.group == group } }

    /** The boxes of the start screen, each with its groups; a box without any is not there. */
    fun boxes(sections: List<SettingsSection>): List<List<SettingsGroup>> = groups(sections).groupBy { look(it).box }.toSortedMap().values.toList()

    /** The large switch on top of the page of [group], or none. */
    fun top(group: SettingsGroup, sections: List<SettingsSection>): SettingsSection? = sections.firstOrNull { it.group == group && it.place == SettingsPlace.Top }

    /** The switch at the end of the page of [group], or none. */
    fun foot(group: SettingsGroup, sections: List<SettingsSection>): SettingsSection? = sections.firstOrNull { it.group == group && it.place == SettingsPlace.Foot }

    /**
     * What is on the page of [group] between its large switch and the one at its end: what shares a heading together, at the place of the first
     * of them; and rows without a heading that follow each other in one box.
     */
    fun blocks(group: SettingsGroup, sections: List<SettingsSection>): List<SettingsBlock> {
        val here = sections.filter { it.group == group && !it.isMaster && it.place != SettingsPlace.Behind }.sortedWith(compareBy({ it.order }, { it.id }))
        val out = ArrayList<SettingsBlock>()
        for (section in here) {
            val heading = section.heading
            when {
                heading != null -> if (out.none { it.title == title(heading) }) out += SettingsBlock(title(heading), here.filter { it.heading == heading })
                section.place != SettingsPlace.Boxes && out.lastOrNull()?.isRows() == true -> out[out.lastIndex] = SettingsBlock(null, out.last().sections + section)
                else -> out += SettingsBlock(null, listOf(section))
            }
        }
        return out
    }

    /** The pages of [group] without a row of their own ([SettingsPlace.Behind]). */
    fun behind(group: SettingsGroup, sections: List<SettingsSection>): List<SettingsSection> = sections.filter { it.group == group && it.place == SettingsPlace.Behind }

    private fun SettingsBlock.isRows() = title == null && sections.all { it.place != SettingsPlace.Boxes }

    /**
     * Where [arg] leads: a group ([arg]), the switch of a feature ([featureArg]), a section or one setting in it, by its id. Null when there is no such thing
     * now (its feature is off, this Tick does not have it).
     */
    fun find(arg: String, sections: List<SettingsSection>): SettingsSpot? {
        BEFORE[arg]?.let { return find(it, sections) }
        groups(sections).firstOrNull { arg(it) == arg }?.let { return SettingsSpot(it) }
        if (arg.startsWith(FEATURE)) return sections.firstOrNull { it.id == OwnSettings.FEATURES }?.let { SettingsSpot(it.group, it, page = true, at = arg) }
        val section = sections.firstOrNull { it.id == arg } ?: sections.firstOrNull { s -> s.finds.any { it.id == arg } } ?: return null
        val page = section.place == SettingsPlace.Page || section.place == SettingsPlace.Behind
        return SettingsSpot(section.group, section, page, at = arg.takeIf { !page || it != section.id })
    }
}
