package nl.detussenpartij.tick.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.NeededRight
import nl.detussenpartij.tick.NeededRights
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.RightsPhone
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.WarningCard
import nl.detussenpartij.tick.core.design.WarningGroup
import nl.detussenpartij.tick.core.design.WarningRow
import nl.detussenpartij.tick.rememberAsking

/**
 * What the phone does not allow, for the switch and the warning of one page: the same look at the phone and the same rules
 * as the dot on the gear and the line on Today have (`NeededRights`), so these never say different things.
 *
 * @property facts how the phone stands.
 * @property go does what the button of a permission does.
 */
internal class PageRights(val facts: PhoneFacts, val go: (NeededRight) -> Unit) {
    /** What the feature [id] needs and misses, as if it is switched on and used: whether that is so, the page knows. */
    fun missing(id: String): List<NeededRight> = NeededRights.list(setOf(id), BuildConfig.PLAY_STORE, facts, placesInUse = true, batteryLeft = true)
}

/** From the shell ([LocalRights]). A screen that is drawn without it looks for itself. */
@Composable
internal fun rememberPageRights(): PageRights {
    val context = LocalContext.current
    val watch = LocalRights.current
    if (watch != null) return PageRights(watch.facts ?: remember { RightsPhone.read(context) }, watch.go)

    var facts by remember { mutableStateOf(RightsPhone.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = RightsPhone.read(context)
        onPauseOrDispose {}
    }
    val ask = rememberAsking({ facts }) { facts = RightsPhone.read(context) }
    return PageRights(facts) { ask(it.check, it.action) }
}

/** One thing that is wrong on top of a page: what, what to do about it, and the button that does it. */
internal class PageWarning(val icon: ImageVector, val title: String, val text: String, val button: RowButton)

/** [text] and the button for something the phone does not allow: "Allow", or "Open phone settings" where Android does not ask. */
@Composable
internal fun PageRights.warning(right: NeededRight, icon: ImageVector, title: String, text: String) =
    PageWarning(icon, title, text, RowButton(stringResource(right.button), outside = !right.asks) { go(right) })

/** The warnings on top of a page, the worst first; nothing when there are none. */
@Composable
internal fun PageWarnings(warnings: List<PageWarning>) {
    val only = warnings.singleOrNull()
    if (only != null) WarningCard(only.icon, only.title, only.text, only.button)
    else if (warnings.isNotEmpty()) WarningGroup {
        warnings.forEachIndexed { at, it -> WarningRow(it.icon, it.title, it.text, it.button, filled = at == 0) }
    }
}
