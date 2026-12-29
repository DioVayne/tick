package nl.detussenpartij.tick.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.LargeSwitch
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsMaster
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.rememberMaster

/** What the start screen says of it: that the person switched it off. What the phone does not allow is said on top of that screen. */
@Composable
private fun masterLine(feature: Feature, master: SettingsMaster): SettingsLine {
    val off = master.off ?: return SettingsLine.None
    val features = LocalFeatures.current ?: return SettingsLine.None
    val enabled by features.enabledFlow.collectAsState()
    return if (feature in enabled) SettingsLine.None else SettingsLine.Says(stringResource(off), warning = master.offWarns)
}

/** The section of the switch of [feature]; null when it has none. Its id is that of the feature. */
internal fun masterSection(feature: Feature): SettingsSection? = feature.master?.let { master ->
    SettingsSection(
        id = feature.id,
        title = master.title,
        group = master.group,
        // Its line comes before every other of the group, wherever the switch itself stands.
        order = 0,
        words = master.words,
        place = if (master.atFoot) SettingsPlace.Foot else SettingsPlace.Top,
        line = { masterLine(feature, master) },
        pageNotice = master.notice,
        content = {
            rememberMaster(feature, ask = true)?.let {
                if (master.atFoot) SwitchRow(it.title, it.on, state = it.note, warning = it.missing) { _ -> it.onChange() } else LargeSwitch(it.title, it.on, it.missing, it.note) { _ -> it.onChange() }
            }
        },
    )
}

/** Is this the switch of a whole feature ([masterSection])? */
internal val SettingsSection.isMaster: Boolean get() = place == SettingsPlace.Top || place == SettingsPlace.Foot
