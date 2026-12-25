package nl.detussenpartij.tick

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickTheme

/*
 * The small parts the Settings blocks of the location features are made of (feature/places, road, battery,
 * placecheck): a line of text, a button, a switch, a part that folds open and the dialog that explains before the
 * phone asks. Drawn with the design system of :core, so they follow the theme and the text size.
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
    Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
    openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
