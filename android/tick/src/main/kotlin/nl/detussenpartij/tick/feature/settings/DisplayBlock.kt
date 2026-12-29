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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.design.BOX_GAP
import nl.detussenpartij.tick.core.design.ChoiceRow
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.ROW_HEIGHT
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.Segments
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickPalette
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.rowInset

/**
 * Display, as `paintDisplay` of public/settingsview.js: a small example of two tasks that shows what a choice does, and
 * under it the theme, the colour theme, the text size and the room between tasks, each applied at once and kept on
 * this phone (`LookStore`). The language is a box of its own ([LanguageBlock]).
 */
@Composable
internal fun DisplayBlock() {
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(BOX_GAP)) {
        RowGroup { RowBox { DisplayPreview() } }
        RowGroup {
            RowBox {
                SettingSpot(OwnSettings.THEME) {
                    // The name is said with each choice, so it is not read once more on its own.
                    Text(stringResource(R.string.set_theme), style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = TickTheme.colors.text, modifier = Modifier.clearAndSetSemantics { })
                    ThemeButtons()
                }
            }
            SettingSpot(OwnSettings.PALETTE) {
                ChoiceRow(
                    title = stringResource(R.string.set_palette),
                    options = TickPalettes.all.map { it.id to stringResource(paletteName(it)) },
                    selected = TickPalettes.byId(look.palette).id,
                    close = stringResource(R.string.dialog_cancel),
                ) { palette -> store.change { it.copy(palette = palette) } }
            }
            SettingSpot(OwnSettings.FONT) { TextSizeRow() }
            SettingSpot(OwnSettings.DENSITY) {
                ChoiceRow(
                    title = stringResource(R.string.set_density),
                    options = listOf(
                        RowDensity.Compact to stringResource(R.string.set_density_compact),
                        RowDensity.Normal to stringResource(R.string.set_density_normal),
                        RowDensity.Roomy to stringResource(R.string.set_density_roomy),
                    ),
                    selected = look.density,
                    close = stringResource(R.string.dialog_cancel),
                ) { density -> store.change { it.copy(density = density) } }
            }
        }
    }
}

/**
 * The three buttons of the theme, without a name beside them: the one control for it, wherever it stands. It reads and
 * changes the `LookStore` itself. A screen reader hears the name with every word ("Theme: Dark").
 */
@Composable
internal fun ThemeButtons(modifier: Modifier = Modifier) {
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    val options = listOf(
        ThemeMode.Auto to stringResource(R.string.set_theme_auto),
        ThemeMode.Light to stringResource(R.string.set_theme_light),
        ThemeMode.Dark to stringResource(R.string.set_theme_dark),
    )
    val label = stringResource(R.string.set_theme)
    val says = options.associate { (_, name) -> name to stringResource(R.string.nat_choice, label, name) }
    Segments(options, selected = look.mode, describe = { says[it] ?: it }, modifier = modifier) { mode -> store.change { it.copy(mode = mode) } }
}

/** The text size as a row with its window: the one control for it, wherever it stands. It reads and changes the `LookStore` itself. */
@Composable
internal fun TextSizeRow(minHeight: Dp = ROW_HEIGHT) {
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    ChoiceRow(
        title = stringResource(R.string.set_font),
        options = listOf(
            TextSize.S to stringResource(R.string.set_font_s),
            TextSize.M to stringResource(R.string.set_font_m),
            TextSize.L to stringResource(R.string.set_font_l),
            TextSize.XL to stringResource(R.string.set_font_xl),
        ),
        selected = look.textSize,
        close = stringResource(R.string.dialog_cancel),
        minHeight = minHeight,
    ) { size -> store.change { it.copy(textSize = size) } }
}

/** The language of the app: the one that is chosen, and a tap opens the choice. */
@Composable
internal fun LanguageBlock() {
    val store = LocalLookStore.current
    val look by store.look.collectAsState()
    // The phone's own settings may have changed the language of the app meanwhile (Android 13 and later).
    LifecycleResumeEffect(store) {
        store.refreshLanguage()
        onPauseOrDispose {}
    }
    RowGroup {
        ChoiceRow(
            title = stringResource(R.string.set_language),
            options = listOf(
                AppLanguage.Auto to stringResource(R.string.set_lang_auto),
                AppLanguage.English to stringResource(R.string.set_lang_en),
                AppLanguage.Dutch to stringResource(R.string.set_lang_nl),
            ),
            selected = look.language,
            close = stringResource(R.string.dialog_cancel),
        ) { language -> if (language != look.language) store.change { it.copy(language = language) } }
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
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        for (title in listOf(stringResource(R.string.set_preview_task), stringResource(R.string.set_preview_task2))) {
            // A task as it stands in a list (core/tasklist/TaskRow), without what only a real one has.
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TickTheme.rowInset).padding(horizontal = 10.dp, vertical = sp.rowPad),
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
