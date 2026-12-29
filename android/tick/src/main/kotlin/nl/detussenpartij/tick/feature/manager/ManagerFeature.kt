package nl.detussenpartij.tick.feature.manager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.AccountSwitch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.BarMark
import nl.detussenpartij.tick.core.feature.ColumnPart
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.feature.settings.featureOn

/**
 * Tidy up, the Tickmanager of the web app (public/manager.js): tasks that were not looked at for a long time come
 * back one by one, and for each the person chooses: schedule it, move it to the top, leave it, or delete it. In the
 * bottom bar right of the "+", with the number of old tasks, and in the drawer.
 *
 * Its entries are gone when the person switched the Tickmanager off for the account (`tickmanager` in `/config.js`),
 * as those of the web app are; "Show Tickmanager" in Settings ([ManagerSettings]) changes that for every
 * device, and the user can switch the feature off on this phone alone.
 */
object ManagerFeature : Feature {
    override val id = "manager"
    override val name: (@Composable () -> String) = { stringResource(R.string.bb_manager) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_manager) }

    /**
     * There while the account shows the Tickmanager, and on a Tick that lets the app change that also while it does
     * not: its switch in Settings must stay to bring it back. The entries follow the account ([shown]).
     */
    override fun available(ctx: FeatureContext): Boolean = shown(ctx.server) || ctx.server.flag(AccountSettings.SERVER_FLAG)

    /** Does the account show the Tickmanager? Yes until the server says no, as `CONFIG.tickmanager !== false`. */
    internal fun shown(server: ServerConfig): Boolean = server.flags[FLAG] != false

    /** "Show Tickmanager", under the name the screen has in the app. */
    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "manager",
            title = R.string.bb_manager,
            group = SettingsGroup.Tasks,
            order = 20,
            words = R.string.nat_find_manager,
            everyDevice = true,
            // With the party the two are named in one sentence.
            info = { stringResource(if (featureOn("celebrate")) R.string.nat_info_celebrate_tidy else R.string.nat_info_tidy) },
            content = { ManagerSettings() },
        ),
    )

    override fun destinations() = listOf(
        Destination(
            id = DEST,
            label = { stringResource(R.string.bb_manager) },
            icon = ManagerIcons.Bolt,
            place = NavPlace.BottomBar,
            order = 60,
            title = { tidyFront()?.title() ?: stringResource(R.string.mgr_title) },
            content = { ManagerScreen() },
            backTo = { stringResource(R.string.mgr_back_card) },
            mark = { managerMark() },
            offered = { shownNow() },
            // The bar says what you do there, the drawer has the name of the web app's sidebar.
            menuLabel = { stringResource(R.string.mgr_title) },
        ),
        // The round stands in the page: its title bar stays, the bottom bar is away while there is a card. Going back stops it.
        Destination(
            id = ROUND,
            label = { stringResource(R.string.mgr_round) },
            within = DEST,
            noBar = true,
            undoBar = true,
            fresh = true,
            content = { RoundScreen() },
            backTo = { stringResource(R.string.mgr_back_card) },
        ),
    )

    /** Beside a list, above the appointments of today; not beside its own page, which has the same button. */
    override fun columnParts() = listOf(
        ColumnPart(id = "manager-start", order = 20, above = true, shows = { page -> if (page == DEST || !shownNow()) false else staleCount()?.let { true } }, content = { alone, _ -> ManagerCard(alone) }),
    )

    const val DEST = Dest.MANAGER
    const val ROUND = "manager-round"
    private const val FLAG = "tickmanager"
}

/** Does the account show the Tickmanager right now? Follows the setting the moment it is changed. */
@Composable
private fun shownNow(): Boolean {
    val start = LocalFeatures.current?.context?.server ?: ServerConfig.NONE
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(start)
    return ManagerFeature.shown(config)
}

/** "Tidy up" (`managerRow`, "Show Tickmanager", in public/settingsview.js): on the account, so for every device. */
@Composable
internal fun ManagerSettings() {
    AccountSwitch(
        name = stringResource(R.string.bb_manager),
        note = stringResource(R.string.nat_tidy_row),
        read = { it.tickmanager },
        save = { settings, on -> settings.setTickmanager(on) },
    )
}

/** The number of old tasks on the entry in the bar, what a screen reader says for it, and the warm colour of its icon (the full orange in the drawer). */
@Composable
private fun managerMark(): BarMark {
    val n = staleCount() ?: 0
    val colors = TickTheme.colors
    val description = when (n) {
        0 -> null
        1 -> stringResource(R.string.bb_manager_count_one)
        else -> stringResource(R.string.bb_manager_count, n)
    }
    return BarMark(count = n, description = description, tint = lerp(colors.text, colors.manager, 0.55f), menuTint = colors.manager)
}

internal object ManagerIcons {
    /** The lightning bolt of the web app's entry (`bolt` in public/icons.js). */
    val Bolt: ImageVector by lazy {
        ImageVector.Builder(name = "bolt", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes("M13 2 4 14h7l-1 8 9-12h-7l1-8z"),
                stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }
}
