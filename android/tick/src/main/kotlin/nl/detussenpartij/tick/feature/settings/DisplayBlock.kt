package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.design.GroupHeading
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.Segments
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * Display, as `paintDisplay` of public/settingsview.js: the language, the theme, the colour theme, the text size and
 * the room between tasks, each applied at once and kept on this phone (`LookStore`), with a small example of two
 * tasks on top that shows what a choice does.
 *
 * Under them [AccountDisplayRows]: what is about the look but saved on the account.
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
        DisplayPreview()
        GroupHeading(stringResource(R.string.set_this_device))
        Choice(
            label = stringResource(R.string.set_language),
            options = listOf(
                AppLanguage.Auto to stringResource(R.string.set_lang_auto),
                AppLanguage.English to stringResource(R.string.set_lang_en),
                AppLanguage.Dutch to stringResource(R.string.set_lang_nl),
            ),
            selected = look.language,
        ) { language -> store.change { it.copy(language = language) } }
        Choice(
            label = stringResource(R.string.set_theme),
            options = listOf(
                ThemeMode.Auto to stringResource(R.string.set_theme_auto),
                ThemeMode.Light to stringResource(R.string.set_theme_light),
                ThemeMode.Dark to stringResource(R.string.set_theme_dark),
            ),
            selected = look.mode,
        ) { mode -> store.change { it.copy(mode = mode) } }
        Choice(
            label = stringResource(R.string.set_palette),
            options = listOf(
                TickPalettes.Standard.id to stringResource(R.string.set_palette_default),
                TickPalettes.Retro.id to stringResource(R.string.set_palette_retro),
            ),
            selected = TickPalettes.byId(look.palette).id,
        ) { palette -> store.change { it.copy(palette = palette) } }
        Choice(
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
            label = stringResource(R.string.set_density),
            options = listOf(
                RowDensity.Compact to stringResource(R.string.set_density_compact),
                RowDensity.Normal to stringResource(R.string.set_density_normal),
                RowDensity.Roomy to stringResource(R.string.set_density_roomy),
            ),
            selected = look.density,
        ) { density -> store.change { it.copy(density = density) } }
        AccountDisplayRows(SettingsBlocks.inDisplay(SettingsBlocks.all()))
    }
}

/**
 * The place for what is about the look but saved on the account, so the same on every device: the background photo,
 * the celebration, the driving mode, Tidy up. A feature puts its block here with `group = SettingsGroup.Display`;
 * each is drawn under its title, in the order of its `order`. Empty (and without its heading) while no feature does.
 */
@Composable
private fun AccountDisplayRows(blocks: List<SettingsSection>) {
    if (blocks.isEmpty()) return
    val sp = TickTheme.spacing
    GroupHeading(stringResource(R.string.nat_display_account))
    for (block in blocks) {
        Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
            Text(block.title(), style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.text, modifier = Modifier.semantics { heading() })
            block.content()
        }
    }
}

/** One setting: its name and the words to choose from. A screen reader hears the name with every word. */
@Composable
private fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val names = options.associate { (_, name) -> name to stringResource(R.string.nat_choice, label, name) }
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.block)) {
                Box(Modifier.size(18.dp).border(shapes.checkBorder, colors.muted, shapes.check))
                // The padding of a real task row (core/tasklist/TaskRow).
                Text(title, style = TickTheme.type.row, color = colors.text, modifier = Modifier.weight(1f).padding(vertical = sp.rowPad + sp.gap))
            }
        }
    }
}
