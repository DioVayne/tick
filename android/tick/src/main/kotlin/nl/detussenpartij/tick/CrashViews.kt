package nl.detussenpartij.tick

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.crash.CrashReport
import nl.detussenpartij.tick.core.crash.LocalCrashLog
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * Puts the details of a stop or an error ([text], see `CrashText`) on the clipboard, for the person to paste where
 * they like. This is the only way a report leaves the app. Android 13 and up show what was copied themselves; before
 * that the app says so.
 */
internal fun copyDetails(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    try {
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.nat_crash_copy), text))
    } catch (_: RuntimeException) {
        return
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, R.string.nat_crash_copied, Toast.LENGTH_SHORT).show()
}

/**
 * The bar on top of the app at the first start after it stopped by itself: says so in one line, with "Copy details"
 * and "Dismiss". It stays until it is dismissed. Draws under the status bar itself, so what is under it must not
 * keep room for that bar again.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CrashBar(report: CrashReport, modifier: Modifier = Modifier, onDismiss: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxWidth().background(colors.fill)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = sp.page, end = sp.pad, top = sp.block),
        verticalArrangement = Arrangement.spacedBy(sp.hair),
    ) {
        Text(
            text = stringResource(R.string.nat_crash_title), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(stringResource(R.string.nat_crash_note), style = type.meta, color = colors.muted)
        FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(sp.tight)) {
            BarAction(stringResource(R.string.nat_crash_copy)) { copyDetails(context, report.text) }
            BarAction(stringResource(R.string.nat_crash_dismiss), onDismiss)
        }
    }
}

@Composable
private fun BarAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).padding(horizontal = TickTheme.spacing.block),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.link)
    }
}

/**
 * In place of a screen whose content could not be worked out (`Shown.Failed`): says so in plain words, with "Try
 * again" and, for whoever looks into it, "Copy details". The rest of the app goes on.
 */
@Composable
internal fun CouldNotShow(error: Throwable, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    val sp = TickTheme.spacing
    val context = LocalContext.current
    val crashes = LocalCrashLog.current
    Column(modifier.fillMaxSize().padding(horizontal = sp.page, vertical = sp.block), verticalArrangement = Arrangement.spacedBy(sp.block)) {
        Text(
            text = stringResource(R.string.nat_show_failed), style = TickTheme.type.body, color = TickTheme.colors.text,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        DialogButton(stringResource(R.string.render_retry), onClick = onRetry)
        if (crashes != null) DialogButton(stringResource(R.string.nat_crash_copy), kind = ButtonKind.Ghost) { copyDetails(context, crashes.describe(error)) }
    }
}
