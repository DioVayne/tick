package nl.detussenpartij.tick.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.NoteBox
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.web.rememberRelogin

/*
 * What the pages of Settings are made of besides the rows and the page of core/design (SettingRows.kt, SettingsPage.kt):
 * the explanation at its foot, and the line about the settings of the account.
 */

/** The explanation at the foot of a page: what its [sections] say ([SettingsSection.info]), in their order and each sentence once. */
@Composable
internal fun PageInfo(sections: List<SettingsSection>) {
    val says = sections.mapNotNull { section -> section.info?.let { key(section.id) { it() } } }.distinct()
    if (says.isNotEmpty()) InfoLine(says.joinToString(" "))
}

/**
 * Why the settings of the account cannot be changed at all, above the first of them on a page: the login is of before
 * the app could do that (with the way to log in again), or this Tick keeps them for the browser. Nothing when they can;
 * without a connection each row says so itself.
 */
@Composable
internal fun AccountNote() {
    val gate by LocalRepository.current.settings.gate.collectAsStateWithLifecycle(null)
    val login = rememberRelogin()
    when (gate) {
        SettingsGate.NEEDS_LOGIN -> NoteBox(stringResource(R.string.nat_set_relogin), stringResource(R.string.nat_web_relogin_note), RowButton(stringResource(R.string.nat_web_relogin_button), onClick = login))
        SettingsGate.WEB_ONLY -> NoteBox(stringResource(R.string.nat_web_only))
        else -> Unit
    }
}
