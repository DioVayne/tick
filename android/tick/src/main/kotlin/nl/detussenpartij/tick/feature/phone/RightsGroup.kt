package nl.detussenpartij.tick.feature.phone

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BatteryChoice
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.NeededRight
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.RightsPhone
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.WarningGroup
import nl.detussenpartij.tick.core.design.WarningRow
import nl.detussenpartij.tick.core.nav.LocalNavigator

/**
 * Which rows [RightsGroup] shows: what is missing when the screen is opened or the app comes back. What is solved goes at
 * once; nothing comes in between, so no button moves away from under a finger. Location is one row, also when "all the
 * time" is what is left of it.
 */
internal class RightsGroupLook {
    private var opened: Any? = null
    private var may: Set<PhoneCheck>? = null

    /** @param opening changes when somebody looks anew; [complete]: [now] is all there is (until then rows may still be added). */
    fun rows(opening: Any, complete: Boolean, now: List<NeededRight>): List<NeededRight> {
        if (opened != opening) {
            opened = opening
            may = null
        }
        val rows = may?.let { shown -> now.filter { place(it) in shown } } ?: now
        if (complete) may = rows.mapTo(mutableSetOf(), ::place)
        return rows
    }

    companion object {
        /** The row that [right] stands in. */
        fun place(right: NeededRight): PhoneCheck = if (right.check == PhoneCheck.LOCATION_ALWAYS) PhoneCheck.LOCATION else right.check
    }
}

/**
 * "This still has to be turned on", on top of Settings: what the phone does not allow while Tick needs it, from the same
 * source as the dot on the gear and the line on Today ([LocalRights]). Nothing at all when nothing is missing.
 */
@Composable
internal fun RightsGroup() {
    val watch = LocalRights.current ?: return
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val look = remember { RightsGroupLook() }
    // When the app starts right here the shell may not have looked yet: then once now, so the group does not come later.
    val first = if (watch.facts == null) remember { RightsPhone.read(context) } else null
    val now = first?.let(watch::rights) ?: watch.rights
    // A feature that is switched on beside this list, on a tablet, may add what it needs.
    val rows = look.rows(watch.opening to watch.enabled, watch.complete, now)
    if (rows.isNotEmpty()) RightsGroupContent(rows, onGo = { watch.go(it) }, onLeave = { BatteryChoice.leave(context) }) { nav.open(LegacyPhone.SCREEN) }
}

/** At most this many with their own button; location is the last, so that is the one behind "1 more thing". */
private const val MOST = 3

/** The group without its wiring; [rights] is not empty. [onMore] opens the list of all permissions. */
@Composable
internal fun RightsGroupContent(rights: List<NeededRight>, onGo: (NeededRight) -> Unit, onLeave: () -> Unit, onMore: () -> Unit) {
    val slide = rememberCoroutineScope().let { scope -> remember(scope) { SlideShut(scope) } }
    Column(Modifier.fillMaxWidth().layout { content, room ->
        val placed = content.measure(room)
        layout(placed.width, slide.height(placed.height)) { placed.place(0, 0) }
    }, verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.nat_need_title))
        WarningGroup {
            rights.take(MOST).forEachIndexed { at, right ->
                key(RightsGroupLook.place(right)) {
                    WarningRow(
                        icon = icon(right.check),
                        title = stringResource(right.title),
                        text = stringResource(right.text),
                        button = RowButton(stringResource(right.button), outside = !right.asks) { onGo(right) },
                        filled = at == 0,
                        other = if (right.canLeave) RowButton(stringResource(R.string.nat_phone_leave), onClick = onLeave) else null,
                    )
                }
            }
            if (rights.size > MOST) OpenRow(stringResource(R.string.nat_need_more), onClick = onMore)
        }
    }
}

/**
 * The height of the group: what is solved slides away, what comes has its room at once. (`animateContentSize` would cut
 * off a new row until its animation is done.)
 */
private class SlideShut(private val scope: CoroutineScope) {
    private var shown = 0f
    private var goal = 0
    private var slide: Job? = null
    private var frame by mutableIntStateOf(0)

    fun height(now: Int): Int {
        frame // measured again with every step of the slide
        if (now >= shown) {
            slide?.cancel()
            shown = now.toFloat()
            goal = now
        } else if (now != goal) {
            goal = now
            slide?.cancel()
            slide = scope.launch {
                animate(shown, now.toFloat(), animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { height, _ ->
                    shown = height
                    frame++
                }
            }
        }
        return shown.roundToInt().coerceAtLeast(now)
    }
}

private fun icon(check: PhoneCheck): ImageVector = when (check) {
    PhoneCheck.EXACT_ALARMS -> TickIcons.Clock
    PhoneCheck.BATTERY -> TickIcons.Battery
    PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS -> TickIcons.Place
    else -> TickIcons.Bell
}
