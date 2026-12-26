package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.detussenpartij.tick.core.design.SettingTarget

/** How long a screen that was opened at a setting keeps it in place (what stands above may still come in) and points it out. */
private const val POINT_OUT_MS = 2_000L

/**
 * Where a screen was opened: at the setting with the id [at], or while that is not drawn (its values are still read)
 * at its section. Set up by [rememberSettingTarget].
 */
internal class PageTarget(private val at: String?, private val section: String?) : SettingTarget {
    private var content: LayoutCoordinates? = null
    private val places = mutableStateMapOf<String, Float>()

    /** On the scrolling content: what the places are measured from. */
    val page: Modifier = if (at == null) Modifier else Modifier.onGloballyPositioned { content = it }

    /** False when it is done: the person scrolls on from here. */
    var active by mutableStateOf(true)

    /** Where to scroll to, in pixels from the top of the content; null while nothing of it is there. */
    val y: Float? get() = places[at] ?: places[section]

    override fun wants(id: String): Boolean = at != null && (id == at || id == section)

    override fun found(id: String, at: LayoutCoordinates) {
        val from = content?.takeIf { it.isAttached } ?: return
        places[id] = from.localPositionOf(at, Offset.Zero).y
    }

    override fun lit(id: String): Boolean = active && id == at
}

/** Opens the screen of [spot] at its setting: scrolls to it and points it out, once (not again after the phone was turned). */
@Composable
internal fun rememberSettingTarget(spot: SettingsSpot, scroll: ScrollState): PageTarget {
    var done by rememberSaveable { mutableStateOf(spot.at == null) }
    val target = remember(spot.at) { PageTarget(spot.at, spot.section?.id) }
    val above = with(LocalDensity.current) { 16.dp.roundToPx() }
    if (done) target.active = false
    val y = target.y
    LaunchedEffect(y, scroll.maxValue, done) { if (!done && y != null) scroll.scrollTo(y.toInt() - above) }
    LaunchedEffect(done) {
        if (done) return@LaunchedEffect
        delay(POINT_OUT_MS)
        done = true
    }
    return target
}
