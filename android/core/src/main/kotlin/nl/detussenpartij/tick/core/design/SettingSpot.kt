package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp

/** The setting a screen of Settings was opened at (a result of its search, a link), or none. */
interface SettingTarget {
    /** Does the screen look for the setting [id]? */
    fun wants(id: String): Boolean

    /** The setting [id] stands at [at]. */
    fun found(id: String, at: LayoutCoordinates)

    /** Is [id] the setting to point out now? */
    fun lit(id: String): Boolean
}

val LocalSettingTarget = staticCompositionLocalOf<SettingTarget?> { null }

/**
 * The settings something is drawn in, by the ids of every [SettingSpot] around it (one row can be two settings: the
 * daily reminder and its time). A row with a surface of its own shows with it that it is pointed out.
 */
internal val LocalSpot = compositionLocalOf { emptyList<String>() }

/**
 * The place of one setting on a screen of Settings, by the id its `SettingsFind` has: a screen that is opened at this
 * setting scrolls to it and points it out for a moment. It draws nothing itself.
 */
@Composable
fun SettingSpot(id: String, modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.spacedBy(TickTheme.spacing.pad), content: @Composable ColumnScope.() -> Unit) {
    val target = LocalSettingTarget.current?.takeIf { it.wants(id) }
    val color = TickTheme.colors.sel
    val mark = if (target == null) Modifier else Modifier
        .onGloballyPositioned { target.found(id, it) }
        .drawBehind {
            if (!target.lit(id)) return@drawBehind
            val out = 8.dp.toPx()
            drawRoundRect(color, Offset(-out, -out / 2), Size(size.width + 2 * out, size.height + out), CornerRadius(out))
        }
    CompositionLocalProvider(LocalSpot provides LocalSpot.current + id) { Column(modifier.fillMaxWidth().then(mark), verticalArrangement = arrangement, content = content) }
}
