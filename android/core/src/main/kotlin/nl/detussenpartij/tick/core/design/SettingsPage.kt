package nl.detussenpartij.tick.core.design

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The widest a page is drawn: in a very wide window the text does not run from edge to edge. */
val PAGE_WIDTH = 640.dp

/** A screen of its own that belongs to Settings (Devices, Permissions): the same page around its boxes. */
@Composable
fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    val sp = TickTheme.spacing
    Column(Modifier.fillMaxSize().background(TickTheme.settingsPage).verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.pad, bottom = 32.dp)) {
        Column(Modifier.widthIn(max = PAGE_WIDTH), verticalArrangement = Arrangement.spacedBy(BOX_GAP), content = content)
    }
}

/** A box with a sentence instead of rows: what is the case, what comes with it ([note]), and the [button] that goes on. */
@Composable
fun NoteBox(text: String, note: String? = null, button: RowButton? = null) = RowGroup {
    RowBox {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text, style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = TickTheme.colors.text)
            if (note != null) Text(note, style = TickTheme.type.meta, color = TickTheme.colors.muted)
        }
        if (button != null) PillButton(button)
    }
}
