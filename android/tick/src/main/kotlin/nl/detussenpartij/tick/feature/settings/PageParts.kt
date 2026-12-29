package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.BOX_GAP
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.PillButton
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.web.rememberRelogin

/*
 * What the pages of Settings are made of besides the rows of core/design/SettingRows.kt: the page itself for a screen
 * that belongs to Settings, the explanation at its foot, a box that tells why something is not there, and the line about
 * the settings of the account.
 */

/** The widest a page is drawn: in a very wide window the text does not run from edge to edge. */
internal val PAGE_WIDTH = 640.dp

/** A screen of its own that belongs to Settings (Devices, Permissions): the same page around its boxes. */
@Composable
internal fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    val sp = TickTheme.spacing
    Column(Modifier.fillMaxSize().background(TickTheme.settingsPage).verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.pad, bottom = 32.dp)) {
        Column(Modifier.widthIn(max = PAGE_WIDTH), verticalArrangement = Arrangement.spacedBy(BOX_GAP), content = content)
    }
}

/** The explanation at the foot of a page: what its [sections] say ([SettingsSection.info]), in their order and each sentence once. */
@Composable
internal fun PageInfo(sections: List<SettingsSection>) {
    val says = sections.mapNotNull { section -> section.info?.let { key(section.id) { it() } } }.distinct()
    if (says.isNotEmpty()) InfoLine(says.joinToString(" "))
}

/** A box with a sentence instead of rows: what is the case, what comes with it ([note]), and the [button] that goes on. */
@Composable
internal fun NoteBox(text: String, note: String? = null, button: RowButton? = null) = RowGroup {
    RowBox {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text, style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = TickTheme.colors.text)
            if (note != null) Text(note, style = TickTheme.type.meta, color = TickTheme.colors.muted)
        }
        if (button != null) PillButton(button)
    }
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

/** Is the feature [id] there and switched on now? For a sentence that names what else is on the page. */
@Composable
internal fun featureOn(id: String): Boolean {
    val enabled by (LocalFeatures.current ?: return false).enabledFlow.collectAsState()
    return enabled.any { it.id == id }
}
