package nl.detussenpartij.tick

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.featureOn
import nl.detussenpartij.tick.core.design.SplitRow
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * The row of a feature that uses AI, on the page "AI features": the same switch as in the list of features, so one that
 * is off on this phone can be put on again here ([SettingsSection.stays]).
 */
internal fun aiSection(id: String, title: Int, order: Int, words: Int, content: @Composable () -> Unit) =
    SettingsSection(id = id, title = title, group = SettingsGroup.Ai, order = order, words = words, stays = true, content = content)

/**
 * The switch of [feature] on the page "AI features"; it counts on this phone only.
 *
 * @param rests why it cannot work now whatever its switch says ("Works once Tidy up is on"): then it is drawn off and
 *   rests, and what was chosen is kept.
 * @param needs what the phone must allow first, while it is on; a tap on the words then asks for it ([onAllow]).
 */
@Composable
internal fun AiSwitch(feature: Feature, state: String?, rests: String? = null, needs: String? = null, onAllow: () -> Unit = {}) {
    val features = LocalFeatures.current ?: return
    val enabled by features.enabledFlow.collectAsState()
    val on = feature in enabled
    val name = feature.name?.invoke() ?: feature.id
    val change: (Boolean) -> Unit = { features.context.user.set(feature.id, it) }
    when {
        rests != null -> SwitchRow(name, false, rests, enabled = false, onChange = change)
        on && needs != null -> SplitRow(name, state, true, onOpen = onAllow, warning = needs, opens = stringResource(R.string.nat_phone_perm_allow), onChange = change)
        else -> SwitchRow(name, on, state, onChange = change)
    }
}

/** Is Tidy up on for the account? Yes until the server says no, as `CONFIG.tickmanager !== false`. */
internal fun tidyOnAccount(server: ServerConfig): Boolean = server.flags["tickmanager"] != false

/** Is Tidy up on for the account right now? Follows the setting the moment it is changed. */
@Composable
internal fun tidyOnAccount(): Boolean {
    val start = LocalFeatures.current?.context?.server ?: ServerConfig.NONE
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(start)
    return tidyOnAccount(config)
}

/** Is Tidy up there: on for the account and on this phone? For what only works with it. */
@Composable
internal fun tidyOn(): Boolean = featureOn("manager") && tidyOnAccount()
