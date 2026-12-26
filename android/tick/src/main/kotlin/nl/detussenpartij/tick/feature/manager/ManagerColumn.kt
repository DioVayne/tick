package nl.detussenpartij.tick.feature.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.text

/** How many tasks are old, or null while the phone's own data is still read. */
@Composable
internal fun staleCount(): Int? {
    val data = rememberManagerData()
    val page by remember(data) { data.page }.collectAsStateWithLifecycle(null)
    return page?.stale?.size
}

/**
 * Tidy up in the third column of a wide window (`managerCard` in public/detail.js): what it does, how many tasks wait
 * and the button that starts the round. Next to something else there ([alone] is false) it is a low strip.
 */
@Composable
internal fun ManagerCard(alone: Boolean) {
    val n = staleCount() ?: return
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.card
    val card = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape)
    // With the AI the page asks first what there is room for (feature `aimanager`), as in the web app.
    val asks = tidyFront() != null
    val start = {
        nav.open(ManagerFeature.DEST)
        if (!asks) nav.open(ManagerFeature.ROUND)
    }
    val count = if (n > 0) context.text(ManagerText.count(n)) else stringResource(R.string.mgr_all_clear)
    if (alone) {
        Column(Modifier.padding(top = 24.dp).then(card).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(ManagerIcons.Bolt, contentDescription = null, tint = colors.manager, modifier = Modifier.size(28.dp))
            Text(stringResource(R.string.mgr_title), style = type.heading, color = colors.text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.mgr_intro), style = type.body, color = colors.text, textAlign = TextAlign.Center)
            Text(count, style = type.heading, fontWeight = if (n > 0) FontWeight.SemiBold else FontWeight.Normal, color = colors.text, textAlign = TextAlign.Center)
            if (n > 0) StartButton(Modifier.padding(top = 6.dp), start)
        }
        return
    }
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(ManagerIcons.Bolt, contentDescription = null, tint = colors.manager, modifier = Modifier.size(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.mgr_title), style = type.row, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
                Text(count, style = type.meta, color = colors.muted)
            }
        }
    }
    val inside = card.padding(horizontal = 14.dp, vertical = 12.dp)
    // With large letters the button goes under the words, or neither has room.
    if (largeText(from = 1.3f)) {
        Column(inside, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            words(Modifier.fillMaxWidth())
            if (n > 0) StartButton(Modifier.fillMaxWidth(), start)
        }
    } else {
        Row(inside, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            words(Modifier.weight(1f))
            if (n > 0) StartButton(Modifier, start)
        }
    }
}

/** "Start tidying" in the orange of the Tickmanager (`.mgr-start`). */
@Composable
private fun StartButton(modifier: Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier.clip(TickTheme.shapes.control).background(colors.manager).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(R.string.mgr_start), style = TickTheme.type.body, fontWeight = FontWeight.SemiBold, color = colors.managerText, textAlign = TextAlign.Center) }
}
