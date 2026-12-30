package nl.detussenpartij.tick.feature.help

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.GroupHeading
import nl.detussenpartij.tick.core.design.RowCard
import nl.detussenpartij.tick.core.design.RowDivider
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.headingOnPhoto
import nl.detussenpartij.tick.core.design.mix
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sharing.ShareIcons

/**
 * A card of the help page.
 *
 * @property feature the id of the feature the card is about; the card is only shown while that feature is on.
 * @property screen the id of a screen the card is about; the card is only shown while that screen exists.
 * @property tint the colour of its icon: the accent, or the colour the thing itself has in the app (`--c` in style.css).
 */
internal class HelpCard(
    val icon: ImageVector,
    @param:StringRes val title: Int,
    @param:StringRes val text: Int,
    val feature: String? = null,
    val screen: String? = null,
    val tint: @Composable () -> Color = { TickTheme.colors.accent },
)

internal class HelpGroup(@param:StringRes val title: Int, val cards: List<HelpCard>)

/**
 * The cards, in the groups and the order of `GROUPS` in public/help.js, with the web app's own sentences. Where a
 * sentence of the web app names something the app does not have (a right-click, the ⋯ of a list, dropping a task on a list,
 * a key) the app has its own (`nat.help_…`); the keyboard shortcuts are left out.
 */
internal object HelpCards {
    /** The full user guide (`GUIDE_URL` in public/help.js). */
    const val GUIDE_URL = "https://github.com/DioVayne/tick/blob/main/docs/README.md"

    val groups: List<HelpGroup> by lazy {
        listOf(
            HelpGroup(
                R.string.help_group_basic,
                listOf(
                    HelpCard(TickIcons.Plus, R.string.help_bar_h, R.string.help_bar),
                    HelpCard(TickIcons.Plus, R.string.nat_quick_title, R.string.nat_quick_help, feature = "quickadd"),
                    HelpCard(TickIcons.Mic, R.string.voice_button, R.string.nat_voice_help, feature = "voice"),
                    HelpCard(TickIcons.Menu, R.string.help_menu_h, R.string.help_menu),
                    HelpCard(TickIcons.Sun, R.string.help_today_h, R.string.help_today, feature = "today"),
                    HelpCard(TickIcons.Search, R.string.help_search_h, R.string.nat_help_search, screen = Dest.SEARCH),
                    HelpCard(TickIcons.Settings, R.string.help_gear_h, R.string.nat_help_gear),
                    HelpCard(TickIcons.Moon, R.string.help_theme_h, R.string.help_theme),
                    HelpCard(TickIcons.Checkbox, R.string.help_check_h, R.string.help_check),
                    HelpCard(TickIcons.Folder, R.string.help_list_h, R.string.nat_help_list, screen = Dest.LIST_MENU),
                ),
            ),
            HelpGroup(
                R.string.help_group_order,
                listOf(
                    HelpCard(TickIcons.Move, R.string.help_drag_h, R.string.nat_help_drag),
                    HelpCard(TickIcons.Swipe, R.string.help_swipe_h, R.string.help_swipe),
                    HelpCard(TickIcons.Bolt, R.string.help_manager_h, R.string.nat_help_manager, feature = "manager") { TickTheme.colors.manager },
                ),
            ),
            HelpGroup(
                R.string.help_group_time,
                listOf(
                    HelpCard(TickIcons.Bell, R.string.help_remind_h, R.string.help_remind) { TickTheme.colors.bell },
                    HelpCard(TickIcons.Calendar, R.string.help_quickdate_h, R.string.help_quickdate),
                    HelpCard(TickIcons.Repeat, R.string.help_repeat_h, R.string.help_repeat) { StepColors.repeat },
                    HelpCard(TickIcons.Place, R.string.help_place_h, R.string.help_place, feature = "places"),
                ),
            ),
            HelpGroup(
                R.string.help_group_together,
                listOf(
                    HelpCard(ShareIcons.Users, R.string.help_sharelist_h, R.string.nat_help_sharelist, feature = "sharedlists"),
                    HelpCard(TickIcons.User, R.string.help_take_h, R.string.help_take, feature = "sharedlists"),
                ),
            ),
            HelpGroup(
                R.string.help_group_back,
                listOf(
                    HelpCard(TickIcons.Done, R.string.help_done_h, R.string.help_done) { TickTheme.colors.ok },
                    HelpCard(TickIcons.Trash, R.string.help_trash_h, R.string.help_trash, screen = Dest.TRASH) { TickTheme.colors.danger },
                    HelpCard(TickIcons.Undo, R.string.help_undo_h, R.string.help_undo),
                ),
            ),
            HelpGroup(
                R.string.nat_web_ai,
                listOf(HelpCard(TickIcons.Sparkle, R.string.nat_help_budget_h, R.string.nat_help_budget, feature = "ai")),
            ),
        )
    }

    /**
     * The groups with the cards that count now: [features] are the ids of the features that are on, [screens] the
     * ids of the screens that exist. A group without a card left is left out.
     */
    fun visible(features: Set<String>, screens: Set<String>, all: List<HelpGroup> = groups): List<HelpGroup> = all.mapNotNull { group ->
        val cards = group.cards.filter { (it.feature == null || it.feature in features) && (it.screen == null || it.screen in screens) }
        if (cards.isEmpty()) null else HelpGroup(group.title, cards)
    }
}

/** The help page. The link to the user guide opens the phone's browser. */
@Composable
internal fun HelpScreen() {
    val sp = TickTheme.spacing
    val context = LocalContext.current
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty()
    val groups = remember(enabled) {
        HelpCards.visible(enabled.map { it.id }.toSet(), FeatureRegistry.destinations(enabled).map { it.id }.toSet())
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.pad).padding(top = sp.hair, bottom = 32.dp),
    ) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(sp.page)) {
            Text(stringResource(R.string.help_intro), style = TickTheme.type.body, color = TickTheme.colors.muted, modifier = Modifier.headingOnPhoto().padding(horizontal = sp.tight))
            for (group in groups) {
                Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                    GroupHeading(stringResource(group.title))
                    RowCard {
                        group.cards.forEachIndexed { at, card ->
                            if (at > 0) RowDivider()
                            HelpRow(card.icon, stringResource(card.title), stringResource(card.text), tint = card.tint())
                        }
                    }
                }
            }
            RowCard {
                HelpRow(
                    TickIcons.Book,
                    stringResource(R.string.help_guide),
                    stringResource(R.string.help_guide_note),
                    onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HelpCards.GUIDE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: ActivityNotFoundException) {
                            // A phone without a browser: nothing to open it with.
                        }
                    },
                )
            }
        }
    }
}

/**
 * A row of the page (`.help-item`): the icon in a soft circle of its own colour at the height of the title, which stands
 * over its sentence. With [onClick] (`.help-guide`) the title is a link, with an arrow at the end.
 */
@Composable
private fun HelpRow(icon: ImageVector, title: String, text: String, tint: Color = TickTheme.colors.accent, onClick: (() -> Unit)? = null) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) { })
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = if (onClick != null) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).background(mix(colors.card, tint, 0.15f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = mix(colors.text, tint, 0.8f), modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f).padding(top = 1.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = type.row, fontWeight = FontWeight.SemiBold, color = if (onClick != null) colors.link else colors.text)
            Text(text, style = if (onClick != null) type.meta else type.label.copy(lineHeight = 1.45.em), color = colors.muted)
        }
        if (onClick != null) Icon(TickIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
    }
}
