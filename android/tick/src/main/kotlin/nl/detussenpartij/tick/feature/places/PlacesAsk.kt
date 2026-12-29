package nl.detussenpartij.tick.feature.places

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.AskedRights
import nl.detussenpartij.tick.ExplainDialog
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.openAppSettings
import nl.detussenpartij.tick.openSettings

/** Which explanation is on the screen. */
private enum class Explain { NONE, LOCATION, BACKGROUND }

/** Asks the phone, step by step, for what place alerts need ([PlacesFlow]); made by [rememberPlacesAsk]. */
internal class PlacesAsk(
    /** Does the next step, from what is there now: an explanation and a question, the phone's settings, or nothing. */
    val start: () -> Unit,
    /** [start] for who was just told why: the phone's question at once. What comes after it is explained as always. */
    val allow: () -> Unit,
)

/**
 * The questions place alerts need, in the order and with the explanations of the old app ([PlacesFlow]): for the
 * button in Settings, and for the moment a task gets a place. Draws the explanations itself.
 *
 * @param settings also open the phone's settings for what only they can change (the channel, location off, a
 *   permission refused for good). Without it (a place was just chosen, nobody asked for a trip to the settings)
 *   one sentence says where to allow it instead.
 * @param onChanged a question was answered or a step was done: look at the permissions again.
 */
@Composable
internal fun rememberPlacesAsk(settings: Boolean = true, onChanged: () -> Unit = {}): PlacesAsk {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val changed by rememberUpdatedState(onChanged)
    var explain by rememberSaveable { mutableStateOf(Explain.NONE) }

    // What a step does needs the questions below, and their answers lead to a next step.
    val go = remember { mutableStateOf<(PlacesStep) -> Unit>({}) }
    val askForeground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        AskedRights.answered(context, answers)
        val now = LegacyLocation.permissions(context)
        changed()
        go.value(PlacesFlow.afterForeground(now, canAskAgain = activity?.let(::canAskAgain) ?: true))
    }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AskedRights.answered(context, mapOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION to granted))
        val now = LegacyLocation.permissions(context)
        changed()
        val wouldExplain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ?: true
        go.value(PlacesFlow.afterBackground(now, wouldExplain))
    }
    go.value = { step ->
        when (step) {
            PlacesStep.EXPLAIN_LOCATION -> explain = Explain.LOCATION
            PlacesStep.ASK_FOREGROUND -> askForeground.launch(FOREGROUND)
            PlacesStep.EXPLAIN_BACKGROUND -> explain = Explain.BACKGROUND
            PlacesStep.REGISTER -> {
                LegacyLocation.permissionsChanged(context)
                changed()
            }
            PlacesStep.NOTHING -> Unit
            else -> if (!settings) {
                Tell.show(context, R.string.nat_quick_place_no_permission)
            } else when (step) {
                PlacesStep.CHANNEL_SETTINGS -> context.openSettings(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, LegacyLocation.CHANNEL),
                )
                PlacesStep.LOCATION_SETTINGS -> context.openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                PlacesStep.APP_SETTINGS -> context.openAppSettings(R.string.nat_loc_settings_hint)
                else -> context.openAppSettings(R.string.nat_loc_settings_hint_background)
            }
        }
    }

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

    return remember {
        val next = { PlacesFlow.next(LegacyLocation.permissions(context)) }
        PlacesAsk(
            start = { go.value(next()) },
            allow = {
                when (val step = next()) {
                    PlacesStep.EXPLAIN_LOCATION -> askForeground.launch(FOREGROUND)
                    PlacesStep.EXPLAIN_BACKGROUND -> askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    else -> go.value(step)
                }
            },
        )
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
