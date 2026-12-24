package nl.detussenpartij.tick.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.nav.LocalNavigator

/**
 * The frame around every screen: a title on top, the current screen, the bottom bar. It knows no feature: the
 * screens and the entries of the bar come from the enabled features in [features], and it follows the switches.
 *
 * Draws edge to edge; the bars keep clear of the status bar, the gesture area and a display cutout.
 */
@Composable
fun Shell(features: FeatureRegistry, backStack: BackStack = rememberBackStack(Screen.Destination(FeatureList.START))) {
    val enabled by features.enabledFlow.collectAsState()
    val all = remember(enabled) { FeatureRegistry.destinations(enabled) }
    val bar = remember(all) { all.filter { it.place == NavPlace.BottomBar } }

    // The screen on top of the stack; when its feature is off (or no longer exists), the first screen of the bar.
    val top = backStack.current.destination()
    val shown = all.firstOrNull { it.id == top.id } ?: bar.firstOrNull()
    // The entry of the bar that is "current": the main screen at the bottom of the stack.
    val root = backStack.screens.first().destination().id.takeIf { id -> all.any { it.id == id } } ?: shown?.id

    BackHandler(enabled = backStack.canGoBack) { backStack.pop() }

    CompositionLocalProvider(LocalNavigator provides backStack) {
        Scaffold(
            topBar = { TopBar(shown?.label?.invoke().orEmpty()) },
            bottomBar = { BottomBar(bar, current = root, onOpen = { backStack.switchTo(Screen.Destination(it.id)) }) },
            containerColor = TickTheme.colors.bg,
            contentColor = TickTheme.colors.text,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        ) { inner ->
            Box(Modifier.fillMaxSize().padding(inner)) {
                shown?.content?.invoke(top.arg.takeIf { shown.id == top.id })
            }
        }
    }
}

/** Which feature screen draws this place in the app. A new kind of [Screen] gets its line here. */
private fun Screen.destination(): Screen.Destination = when (this) {
    is Screen.Destination -> this
}

@Composable
private fun TopBar(title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TickTheme.colors.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .heightIn(min = TickTheme.spacing.touch + TickTheme.spacing.pad)
            .padding(horizontal = TickTheme.spacing.page),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = TickTheme.type.title,
            color = TickTheme.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/**
 * The bar at the bottom: one entry per screen the enabled features put there. Tasks, Calendar and More are shown
 * greyed out until those features exist, so the bar already has its shape.
 */
@Composable
private fun BottomBar(entries: List<Destination>, current: String?, onOpen: (Destination) -> Unit) {
    val colors = TickTheme.colors
    val label = stringResource(R.string.bb_nav)
    Column(
        Modifier
            .fillMaxWidth()
            // Its own surface, apart from the tasks: white in the light, deeper than the page in the dark.
            .background(if (colors.isDark) colors.side else colors.bg),
    ) {
        HorizontalDivider(thickness = 1.dp, color = colors.text.copy(alpha = if (colors.isDark) 0.17f else 0.13f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = TickTheme.spacing.tight)
                .selectableGroup()
                .semantics { contentDescription = label },
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            for (entry in entries) {
                BarItem(entry.label(), entry.icon, selected = entry.id == current, onClick = { onOpen(entry) }, modifier = Modifier.weight(1f))
            }
            // Placeholders until the features land; each then comes from the registry like the entries above.
            BarItem(stringResource(R.string.bb_tasks), TickIcons.Checkbox, selected = false, onClick = null, modifier = Modifier.weight(1f))
            BarItem(stringResource(R.string.bb_calendar), TickIcons.Calendar, selected = false, onClick = null, modifier = Modifier.weight(1f))
            BarItem(stringResource(R.string.bb_more), TickIcons.Menu, selected = false, onClick = null, modifier = Modifier.weight(1f))
        }
    }
}

/** One entry of the bottom bar; without [onClick] it is a greyed-out placeholder. */
@Composable
private fun BarItem(label: String, icon: ImageVector?, selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val tint = when {
        selected -> colors.link
        onClick == null -> colors.muted.copy(alpha = 0.5f)
        else -> colors.muted
    }
    Column(
        modifier = modifier
            .heightIn(min = 58.dp)
            .then(
                if (onClick != null) Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
                else Modifier.semantics { disabled() },
            )
            .padding(horizontal = TickTheme.spacing.hair, vertical = TickTheme.spacing.gap),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair, Alignment.CenterVertically),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Text(
            text = label,
            style = TickTheme.type.small,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
