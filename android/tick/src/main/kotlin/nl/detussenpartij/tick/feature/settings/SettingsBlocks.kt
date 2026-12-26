package nl.detussenpartij.tick.feature.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/** What stands under one heading on the screen of a group, in the order it is drawn. */
internal class SettingsBlock(
    /** The heading; null: rows without one. */
    @param:StringRes val title: Int?,
    val sections: List<SettingsSection>,
)

/**
 * Where an argument of `Dest.SETTINGS` leads.
 *
 * @property section the section [at] is in, or the one that is this page; null: the screen of the group from its top.
 * @property page the page is [section]'s own ([SettingsPlace.Page]); else it is the screen of [group].
 * @property at the setting to open at.
 */
internal data class SettingsSpot(val group: SettingsGroup, val section: SettingsSection? = null, val page: Boolean = false, val at: String? = null)

/**
 * All of Settings there is now, and where each piece stands: the sections of Settings itself ([OwnSettings]) and
 * those the enabled features bring (`Feature.settings`). Which group, which heading and which place comes from the
 * section; nothing here names a feature.
 */
internal object SettingsBlocks {
    /** The title and the icon of each group, as the start screen shows them. */
    @StringRes
    fun title(group: SettingsGroup): Int = when (group) {
        SettingsGroup.Display -> R.string.set_display
        SettingsGroup.Notify -> R.string.nat_group_notify
        SettingsGroup.Tasks -> R.string.nat_group_tasks
        SettingsGroup.Time -> R.string.nat_group_time
        SettingsGroup.Account -> R.string.nat_group_account
        SettingsGroup.Help -> R.string.nat_group_help
        SettingsGroup.Advanced -> R.string.set_advanced
    }

    fun icon(group: SettingsGroup): ImageVector = when (group) {
        SettingsGroup.Display -> TickIcons.Palette
        SettingsGroup.Notify -> TickIcons.Bell
        SettingsGroup.Tasks -> TickIcons.Checkbox
        SettingsGroup.Time -> TickIcons.Calendar
        SettingsGroup.Account -> TickIcons.User
        SettingsGroup.Help -> TickIcons.Book
        SettingsGroup.Advanced -> TickIcons.Sliders
    }

    @StringRes
    fun title(heading: SettingsHeading): Int = when (heading) {
        SettingsHeading.Notifications -> R.string.set_notifications
        SettingsHeading.Places -> R.string.nat_head_places
        SettingsHeading.Road -> R.string.nat_head_road
        SettingsHeading.Calendars -> R.string.nat_head_calendars
        SettingsHeading.Time -> R.string.set_time_block
        SettingsHeading.Phone -> R.string.nat_head_phone
        SettingsHeading.Links -> R.string.nat_head_links
        SettingsHeading.App -> R.string.nat_head_app
    }

    /** The argument of `Dest.SETTINGS` that opens [group]. No section has such an id: theirs have no dash. */
    fun arg(group: SettingsGroup): String = "group-" + group.name.lowercase()

    /** The argument of `Dest.SETTINGS` that opens the page with the switches of the features at the one of [featureId]. */
    fun featureArg(featureId: String): String = FEATURE + featureId

    private const val FEATURE = "feature-"

    /** The sections of Settings itself and of [features], as they are on a Tick whose server said [server]. */
    fun of(features: List<Feature>, server: ServerConfig): List<SettingsSection> {
        val theirs = features.flatMap { it.settings(server) }
        return (OwnSettings.sections(theirs) + theirs).sortedWith(compareBy({ it.group }, { it.order }, { it.id }))
    }

    /** Every section there is now; follows the features that go on and off and the answers of the server. */
    @Composable
    fun all(): List<SettingsSection> {
        val features = LocalFeatures.current ?: return remember { of(emptyList(), ServerConfig.NONE) }
        val enabled by features.enabledFlow.collectAsState()
        val server by features.serverFlow.collectAsState()
        return remember(enabled, server) { of(enabled, server) }
    }

    /** The groups that have something in them. */
    fun groups(sections: List<SettingsSection>): List<SettingsGroup> = SettingsGroup.entries.filter { group -> sections.any { it.group == group } }

    /**
     * What is on the screen of [group]: what shares a heading together, at the place of the first of them; a setting
     * without one under its own title; and rows without a heading that follow each other in one card.
     */
    fun blocks(group: SettingsGroup, sections: List<SettingsSection>): List<SettingsBlock> {
        val here = sections.filter { it.group == group }.sortedWith(compareBy({ it.order }, { it.id }))
        val out = ArrayList<SettingsBlock>()
        for (section in here) {
            val heading = section.heading
            when {
                heading != null -> if (out.none { it.title == title(heading) }) out += SettingsBlock(title(heading), here.filter { it.heading == heading })
                section.place == SettingsPlace.Here -> out += SettingsBlock(section.title.takeIf { section.card }, listOf(section))
                out.lastOrNull()?.isRows() == true -> out[out.lastIndex] = SettingsBlock(null, out.last().sections + section)
                else -> out += SettingsBlock(null, listOf(section))
            }
        }
        return out
    }

    private fun SettingsBlock.isRows() = title == null && sections.all { it.place != SettingsPlace.Here }

    /**
     * Where [arg] leads: a group ([arg]), the switch of a feature ([featureArg]), a section or one setting in it, by its id. Null when there is no such thing
     * now (its feature is off, this Tick does not have it).
     */
    fun find(arg: String, sections: List<SettingsSection>): SettingsSpot? {
        groups(sections).firstOrNull { arg(it) == arg }?.let { return SettingsSpot(it) }
        if (arg.startsWith(FEATURE)) return sections.firstOrNull { it.id == OwnSettings.FEATURES }?.let { SettingsSpot(it.group, it, page = true, at = arg) }
        val section = sections.firstOrNull { it.id == arg } ?: sections.firstOrNull { s -> s.finds.any { it.id == arg } } ?: return null
        val page = section.place == SettingsPlace.Page
        return SettingsSpot(section.group, section, page, at = arg.takeIf { !page || it != section.id })
    }
}
