package nl.detussenpartij.tick

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme

/*
 * The small parts the settings of the features are made of: a line of text, a button, a switch, how something stands,
 * a part that folds open and the dialog that explains before the phone asks. Drawn with the design system of :core, so they follow the theme and the text size.
 */

/** A line in a block: what is the case ([quiet] false) or an explanation ([quiet] true). [live]: read out when it changes. */
@Composable
internal fun BlockText(text: String, quiet: Boolean = false, live: Boolean = false, color: Color? = null) {
    Text(
        text = text,
        style = if (quiet) TickTheme.type.meta else TickTheme.type.label,
        color = color ?: if (quiet) TickTheme.colors.muted else TickTheme.colors.text,
        modifier = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    )
}

@Composable
internal fun BlockButton(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(text, style = TickTheme.type.label, color = TickTheme.colors.text)
    }
}

@Composable
internal fun BlockSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = TickTheme.type.body, color = TickTheme.colors.text, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}

/** "Address   tick.example.com". The value wraps: an address must be readable to its end. */
@Composable
internal fun ValueLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.block)) {
        Text(label, style = TickTheme.type.label, color = TickTheme.colors.muted)
        Text(value, style = TickTheme.type.label, color = TickTheme.colors.text, modifier = Modifier.weight(1f))
    }
}

/**
 * How something stands, in one look: a green tick when it works, a warning when it does not, with a [title] and a
 * [note]. [action]: a short button at the end of the line (under it in large text), its word and what a screen reader
 * says for it.
 */
@Composable
internal fun StatusLine(ok: Boolean, title: String, note: String?, action: Pair<String, String>? = null, onAction: () -> Unit = {}) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val button: @Composable () -> Unit = {
        action?.let { (word, says) ->
            OutlinedButton(onClick = onAction, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = says }) {
                Text(word, style = TickTheme.type.label, color = colors.link)
            }
        }
    }
    val large = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(sp.pad)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.block)) {
            Icon(if (ok) TickIcons.Check else TickIcons.Bell, contentDescription = null, tint = if (ok) colors.ok else colors.bell, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(sp.hair)) {
                Text(title, style = TickTheme.type.body, fontWeight = FontWeight.SemiBold, color = colors.text)
                if (note != null) Text(note, style = TickTheme.type.meta, color = colors.muted)
            }
            if (!large) button()
        }
        if (large) button()
    }
}

/** A card that asks for attention (what the phone does not allow yet): a [title], what it is about, a button, and with [other] a quieter second one. */
@Composable
internal fun NoticeCard(title: String, text: String, button: String, other: Pair<String, () -> Unit>? = null, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.card
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.5.dp, colors.bell, shape).padding(TickTheme.spacing.block),
        verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap),
    ) {
        Text(title, style = TickTheme.type.body, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
        BlockText(text, quiet = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair)) {
            OutlinedButton(onClick = onClick, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(button, style = TickTheme.type.label, color = colors.link)
            }
            if (other != null) TextButton(onClick = other.second, modifier = Modifier.heightIn(min = 48.dp)) { Text(other.first, style = TickTheme.type.label, color = colors.link) }
        }
    }
}

/** A part that is folded shut until its [label] is tapped. */
@Composable
internal fun BlockFold(label: String, open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        TextButton(onClick = onToggle, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("$label ${if (open) "▾" else "▸"}", style = TickTheme.type.label, color = TickTheme.colors.link)
        }
        if (open) content()
    }
}

/** The explanation the app gives before the phone asks for a permission: [confirm] goes on, [dismiss] leaves it. */
@Composable
internal fun ExplainDialog(title: String, text: String, confirm: String, dismiss: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = TickTheme.type.heading) },
        text = {
            // The longest explanation does not fit a small screen with large text.
            Column(Modifier.verticalScroll(rememberScrollState())) { Text(text, style = TickTheme.type.body) }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = TickTheme.colors.link) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss, color = TickTheme.colors.text) } },
        containerColor = TickTheme.colors.card,
    )
}

/** Opens a screen of the phone's settings; false when this phone does not have it. */
internal fun Context.openSettings(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    Log.w("Tick", "dit instellingenscherm heeft deze telefoon niet", e)
    false
}

/** The app's own page in the phone's settings, with a short hint ([hint], a text resource) on what to do there. */
internal fun Context.openAppSettings(hint: Int) {
    Tell.toast(this, getString(hint))
    openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
