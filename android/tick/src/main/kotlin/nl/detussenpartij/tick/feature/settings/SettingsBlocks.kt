package nl.detussenpartij.tick.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * The blocks of Settings: its own four and the one of every enabled feature, and where each stands.
 *
 * A block is a [SettingsSection]. Its `group` and `order` place its row; the numbers follow the order of the web app
 * (public/settingsview.js, `build`), with room between them for a new block:
 *
 * - [SettingsGroup.Top]: What's new.
 * - [SettingsGroup.Use]: Display 10, location notifications 20 (with "on time on the road" 22, battery saving 24 and
 *   the test notification 26), calendars on this phone 30, the widget 40, Quick add 42, speaking tasks 44.
 * - [SettingsGroup.You]: notifications 10, the account 30, Tick on this phone 40.
 * - [SettingsGroup.Admin]: more settings (pages of the web app) 20, features 30, app updates 90, about 99.
 */
internal object SettingsBlocks {
    const val DISPLAY = "display"
    const val ACCOUNT = "account"
    const val FEATURES = "features"
    const val ABOUT = "about"

    /** The blocks Settings has itself. They draw their own cards; a feature's block is drawn in one. */
    val own: List<SettingsSection> = listOf(
        SettingsSection(
            id = DISPLAY,
            title = { stringResource(R.string.set_display) },
            order = 10,
            group = SettingsGroup.Use,
            icon = TickIcons.Palette,
            subtitle = { stringResource(R.string.set_this_device) },
            content = { DisplayBlock() },
        ),
        SettingsSection(
            id = ACCOUNT,
            title = { stringResource(R.string.set_account) },
            order = 30,
            group = SettingsGroup.You,
            icon = TickIcons.User,
            subtitle = { accountLine() },
            content = { AccountBlock() },
        ),
        SettingsSection(
            id = FEATURES,
            title = { stringResource(R.string.nat_features) },
            order = 30,
            group = SettingsGroup.Admin,
            icon = TickIcons.Sliders,
            subtitle = { stringResource(R.string.nat_features_sub) },
            content = { FeaturesBlock() },
        ),
        SettingsSection(
            id = ABOUT,
            title = { stringResource(R.string.nat_about) },
            order = 99,
            group = SettingsGroup.Admin,
            icon = TickIcons.Info,
            subtitle = { stringResource(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()) },
            content = { AboutBlock() },
        ),
    )

    fun isOwn(section: SettingsSection): Boolean = own.any { it === section }

    /** Every block there is now: Settings' own and those of the features that are on. */
    @Composable
    fun all(): List<SettingsSection> {
        val features = LocalFeatures.current ?: return own
        val enabled by features.enabledFlow.collectAsState()
        return remember(enabled) { own + enabled.mapNotNull { it.settingsSection } }
    }

    /**
     * The rows of Settings: per group that has blocks, in the order of [SettingsGroup], the blocks by their `order`
     * (and by id when two have the same number, so the order never depends on the list of features). The blocks that
     * are drawn inside Display ([SettingsGroup.Display]) are no rows.
     */
    fun rows(sections: List<SettingsSection>): List<Pair<SettingsGroup, List<SettingsSection>>> =
        SettingsGroup.entries.filter { it != SettingsGroup.Display }.mapNotNull { group ->
            sections.filter { it.group == group }.sortedWith(compareBy({ it.order }, { it.id })).takeIf { it.isNotEmpty() }?.let { group to it }
        }

    /** The blocks that are drawn inside Display, in order. */
    fun inDisplay(sections: List<SettingsSection>): List<SettingsSection> =
        sections.filter { it.group == SettingsGroup.Display }.sortedWith(compareBy({ it.order }, { it.id }))

    /** "Sam · tick.example.com": who is logged in and where, under "Account". */
    @Composable
    private fun accountLine(): String? {
        val repo = LocalRepository.current
        val account by repo.account.collectAsStateWithLifecycle()
        val userName by repo.userName.collectAsStateWithLifecycle(null)
        val host = (account as? AccountState.LoggedIn)?.base.orEmpty().substringAfter("://")
        return listOfNotNull(userName?.takeIf { it.isNotBlank() }, host.takeIf { it.isNotEmpty() }).joinToString(" · ").takeIf { it.isNotEmpty() }
    }
}
