package nl.detussenpartij.tick.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.SettingRow
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.Segments
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickPalette
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * Display, as `paintDisplay` of public/settingsview.js: the theme, the colour theme, the text size, the room between
 * tasks and the language, each applied at once and kept on this phone (`LookStore`), with a small example of two
 * tasks under the room between tasks that shows what a choice does.
 */
@Composable
internal fun DisplayBlock() {
    val sp = TickTheme.spacing
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    // The phone's own settings may have changed the language of the app meanwhile (Android 13 and later).
    LifecycleResumeEffect(store) {
        store.refreshLanguage()
        onPauseOrDispose {}
    }
    Column(verticalArrangement = Arrangement.spacedBy(sp.page)) {
        Choice(
            id = OwnSettings.THEME,
            label = stringResource(R.string.set_theme),
            options = listOf(
                ThemeMode.Auto to stringResource(R.string.set_theme_auto),
                ThemeMode.Light to stringResource(R.string.set_theme_light),
                ThemeMode.Dark to stringResource(R.string.set_theme_dark),
            ),
            selected = look.mode,
        ) { mode -> store.change { it.copy(mode = mode) } }
        Choice(
            id = OwnSettings.PALETTE,
            label = stringResource(R.string.set_palette),
            options = TickPalettes.all.map { it.id to stringResource(paletteName(it)) },
            selected = TickPalettes.byId(look.palette).id,
        ) { palette -> store.change { it.copy(palette = palette) } }
        Choice(
            id = OwnSettings.FONT,
            label = stringResource(R.string.set_font),
            options = listOf(
                TextSize.S to stringResource(R.string.set_font_s),
                TextSize.M to stringResource(R.string.set_font_m),
                TextSize.L to stringResource(R.string.set_font_l),
                TextSize.XL to stringResource(R.string.set_font_xl),
            ),
            selected = look.textSize,
        ) { size -> store.change { it.copy(textSize = size) } }
        Choice(
            id = OwnSettings.DENSITY,
            label = stringResource(R.string.set_density),
            options = listOf(
                RowDensity.Compact to stringResource(R.string.set_density_compact),
                RowDensity.Normal to stringResource(R.string.set_density_normal),
                RowDensity.Roomy to stringResource(R.string.set_density_roomy),
            ),
            selected = look.density,
        ) { density -> store.change { it.copy(density = density) } }
        DisplayPreview()
        LanguageRow(look.language) { language -> store.change { it.copy(language = language) } }
        BlockText(stringResource(R.string.set_this_device), quiet = true)
    }
}

/** The language of the app: the one that is chosen, and a tap opens the choice. */
@Composable
private fun LanguageRow(language: AppLanguage, onChoose: (AppLanguage) -> Unit) {
    val colors = TickTheme.colors
    var asking by rememberSaveable { mutableStateOf(false) }
    val options = listOf(
        AppLanguage.Auto to stringResource(R.string.set_lang_auto),
        AppLanguage.English to stringResource(R.string.set_lang_en),
        AppLanguage.Dutch to stringResource(R.string.set_lang_nl),
    )
    SettingSpot(OwnSettings.LANGUAGE) {
        SettingRow(stringResource(R.string.set_language), options.first { it.first == language }.second, note = null, enabled = true) { asking = true }
    }
    if (asking) TickDialog(onDismiss = { asking = false }, title = stringResource(R.string.set_language)) {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            for ((value, name) in options) {
                val selected = value == language
                Row(
                    modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.control).selectable(selected = selected, role = Role.RadioButton) {
                        asking = false
                        if (!selected) onChoose(value)
                    }.heightIn(min = 48.dp).padding(horizontal = TickTheme.spacing.pad, vertical = TickTheme.spacing.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = TickTheme.type.body, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) colors.link else colors.text)
                }
            }
        }
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost) { asking = false }
    }
}

/** One setting ([id]: where the search of Settings opens it): its name and the words to choose from. A screen reader hears the name with every word. */
@Composable
private fun <T> Choice(id: String, label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val names = options.associate { (_, name) -> name to stringResource(R.string.nat_choice, label, name) }
    SettingSpot(id, arrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        // The name is said with each choice, so it is not read once more on its own.
        Text(label, style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.text, modifier = Modifier.clearAndSetSemantics { })
        Segments(options = options, selected = selected, describe = { names[it] ?: it }, onSelect = onSelect)
    }
}

/**
 * Two example tasks in the look that is chosen now (`displayPreview` of the web app): the text size, the room between
 * tasks, the colours and the shape of the tick box all show at once. Only a picture: a screen reader skips it.
 */
@Composable
private fun DisplayPreview() {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val shapes = TickTheme.shapes
    Column(
        modifier = Modifier.fillMaxWidth().clip(shapes.card).background(colors.bg).border(1.dp, colors.line, shapes.card)
            .padding(horizontal = sp.block, vertical = sp.pad).clearAndSetSemantics { },
    ) {
        Text(
            text = stringResource(R.string.set_preview).uppercase(),
            style = TickTheme.type.small.copy(letterSpacing = 0.6.sp),
            fontWeight = FontWeight.SemiBold,
            color = colors.muted,
            modifier = Modifier.padding(bottom = sp.tight),
        )
        for (title in listOf(stringResource(R.string.set_preview_task), stringResource(R.string.set_preview_task2))) {
            // A task as it stands in a list (core/tasklist/TaskRow), without what only a real one has.
            Row(
                modifier = Modifier.padding(top = sp.gap).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.fill).padding(horizontal = 10.dp, vertical = sp.rowPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(18.dp).border(shapes.checkBorder, colors.muted, shapes.check))
                Text(title, style = TickTheme.type.rowTitle, color = colors.text, modifier = Modifier.weight(1f).heightIn(min = 38.dp).wrapContentHeight().padding(horizontal = 2.dp, vertical = 4.dp))
            }
        }
    }
}

/** What a colour theme is called. */
@StringRes
internal fun paletteName(palette: TickPalette): Int = if (palette == TickPalettes.Retro) R.string.set_palette_retro else R.string.set_palette_default
