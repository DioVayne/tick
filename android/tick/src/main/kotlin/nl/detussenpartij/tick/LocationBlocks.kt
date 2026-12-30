package nl.detussenpartij.tick

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Composable
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog

/*
 * What the settings of the features share besides the rows of `core/design/SettingRows.kt`: the dialog that
 * explains before the phone asks, and the ways into the phone's own settings.
 */

/** The explanation the app gives before the phone asks for a permission: [confirm] goes on, [dismiss] leaves it. */
@Composable
internal fun ExplainDialog(title: String, text: String, confirm: String, dismiss: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    TickDialog(onDismiss = onDismiss, title = title, text = text) {
        DialogButton(dismiss, kind = ButtonKind.Ghost, onClick = onDismiss)
        DialogButton(confirm, onClick = onConfirm)
    }
}

/** Opens a screen of the phone's settings; false when this phone does not have it. */
internal fun Context.openSettings(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    Log.w("Tick", "dit instellingenscherm heeft deze telefoon niet", e)
    false
}

/** The app's own page in the phone's settings, with a short hint ([hint], a text resource) on what to do there, if any. */
internal fun Context.openAppSettings(hint: Int? = null) {
    if (hint != null) Tell.toast(this, getString(hint))
    openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
