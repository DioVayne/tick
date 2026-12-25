package nl.detussenpartij.tick.feature.places

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockFold
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.ExplainDialog
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.openAppSettings
import nl.detussenpartij.tick.openSettings

/** Which explanation is on the screen. */
private enum class Explain { NONE, LOCATION, BACKGROUND }

/**
 * The block of place alerts in Settings: whether they work and what is still needed, the button that asks for it step
 * by step ([PlacesFlow]), how late arrival notifications came, and the log of what Tick did with your places.
 */
@Composable
internal fun PlacesSettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(LegacyLocation.permissions(context)) }
    var explain by rememberSaveable { mutableStateOf(Explain.NONE) }
    var logOpen by rememberSaveable { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            state = LegacyLocation.placesState(context)
            if (logOpen) log = LegacyLocation.logText(context)
        }
    }

    // Back on the screen (also from the phone's settings): look again, and set the places when that is possible now.
    LifecycleResumeEffect(Unit) {
        LegacyLocation.resumed(context)
        reload()
        onPauseOrDispose {}
    }

    // What a step does needs the questions below, and their answers lead to a next step.
    val go = remember { mutableStateOf<(PlacesStep) -> Unit>({}) }
    val askForeground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val now = LegacyLocation.permissions(context)
        reload()
        go.value(PlacesFlow.afterForeground(now, canAskAgain = activity?.let(::canAskAgain) ?: true))
    }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val now = LegacyLocation.permissions(context)
        reload()
        val wouldExplain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ?: true
        go.value(PlacesFlow.afterBackground(now, wouldExplain))
    }
    go.value = { step ->
        when (step) {
            PlacesStep.EXPLAIN_LOCATION -> explain = Explain.LOCATION
            PlacesStep.ASK_FOREGROUND -> askForeground.launch(FOREGROUND)
            PlacesStep.EXPLAIN_BACKGROUND -> explain = Explain.BACKGROUND
            PlacesStep.CHANNEL_SETTINGS -> context.openSettings(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, LegacyLocation.CHANNEL),
            )
            PlacesStep.LOCATION_SETTINGS -> context.openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            PlacesStep.APP_SETTINGS -> context.openAppSettings(R.string.nat_loc_settings_hint)
            PlacesStep.APP_SETTINGS_BACKGROUND -> context.openAppSettings(R.string.nat_loc_settings_hint_background)
            PlacesStep.REGISTER -> {
                LegacyLocation.permissionsChanged(context)
                reload()
            }
            PlacesStep.NOTHING -> Unit
        }
    }

    PlacesSettingsContent(
        state = state,
        log = if (logOpen) log else null,
        onEnable = { go.value(PlacesFlow.next(LegacyLocation.permissions(context))) },
        onToggleLog = {
            logOpen = !logOpen
            reload()
        },
        onCopyLog = { LegacyLocation.copyLog(context) },
    )

    when (explain) {
        Explain.LOCATION -> ExplainDialog(
            title = stringResource(R.string.nat_pair_loc_title),
            text = stringResource(R.string.nat_pair_loc_text),
            confirm = stringResource(R.string.nat_pair_loc_ok),
            dismiss = stringResource(R.string.nat_pair_loc_later),
            onConfirm = {
                explain = Explain.NONE
                askForeground.launch(FOREGROUND)
            },
            onDismiss = { explain = Explain.NONE },
        )
        // "Allow all the time" is never in the phone's first question. Since Android 11 this question opens Tick's
        // location page in the phone's settings, with that choice on it.
        Explain.BACKGROUND -> ExplainDialog(
            title = stringResource(R.string.nat_loc_background_title),
            text = stringResource(R.string.nat_loc_background_text),
            confirm = stringResource(R.string.nat_pair_loc_ok),
            dismiss = stringResource(R.string.nat_pair_loc_later),
            onConfirm = {
                explain = Explain.NONE
                askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
            onDismiss = { explain = Explain.NONE },
        )
        Explain.NONE -> Unit
    }
}

/** Notifications (a permission since Android 13) and location go in one question of the phone. */
private val FOREGROUND: Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
}.toTypedArray()

private fun canAskAgain(activity: Activity): Boolean {
    fun granted(permission: String) = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val post = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    return PlacesFlow.canAskAgain(
        notificationPermission = post,
        notificationsEnabled = activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
        fine = granted(Manifest.permission.ACCESS_FINE_LOCATION),
        fineRationale = activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION),
        notificationRationale = Build.VERSION.SDK_INT >= 33 && activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS),
    )
}

/** The block without its wiring: drawn from [state] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PlacesSettingsContent(state: PlacesState, log: String?, onEnable: () -> Unit, onToggleLog: () -> Unit, onCopyLog: () -> Unit) {
    val context: Context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(PlacesFlow.status(context, state), live = true)
        BlockButton(stringResource(R.string.nat_loc_button), onEnable)
        PlacesFlow.stats(context, state)?.let { BlockText(it, quiet = true) }
        BlockFold(stringResource(R.string.nat_geolog_title), open = log != null, onToggle = onToggleLog) {
            BlockText(stringResource(R.string.nat_geolog_help), quiet = true)
            BlockButton(stringResource(R.string.nat_geolog_copy), onCopyLog)
            BlockText(log.orEmpty())
        }
    }
}
