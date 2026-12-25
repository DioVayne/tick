package nl.detussenpartij.tick.feature.road

import android.Manifest
import android.content.Context
import android.widget.Toast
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
import nl.detussenpartij.tick.BlockSwitch
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.ExplainDialog
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.RoadState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.openAppSettings

/** The line under the switch: off, on with the margins Tick uses now, or what is missing. */
internal fun roadStatus(context: Context, s: RoadState): String = when {
    !s.on -> context.getString(R.string.nat_road_status_off)
    !s.places -> context.getString(R.string.nat_road_status_location)
    !s.activity -> context.getString(R.string.nat_road_status_permission)
    else -> context.getString(R.string.nat_road_status_on, s.carMargin.toString(), s.bikeMargin.toString())
}

/**
 * The block "On time on the road" in Settings: what it is, the switch and how it stands. Turning it on first explains
 * (Google Play wants that before the phone's question, and so does a person), then the phone asks for "Physical
 * activity"; turning it off ends the subscription and makes the circles normal again.
 */
@Composable
internal fun RoadSettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<RoadState?>(null) }
    var explain by rememberSaveable { mutableStateOf(false) }

    fun reload() {
        scope.launch { state = LegacyLocation.roadState(context) }
    }

    fun turnOn() {
        LegacyLocation.setRoad(context, true)
        reload()
    }

    LifecycleResumeEffect(Unit) {
        reload()
        onPauseOrDispose {}
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) turnOn()
        // Refused before: Android does not ask again, so the app's page in the phone's settings.
        else if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACTIVITY_RECOGNITION) == false) {
            context.openAppSettings(R.string.nat_road_settings_hint)
        }
    }

    val now = state ?: return
    RoadSettingsContent(now) { on ->
        when {
            !on -> {
                LegacyLocation.setRoad(context, false)
                reload()
            }
            // Without place alerts there are no circles to make bigger.
            !now.places -> Toast.makeText(context, R.string.nat_road_status_location, Toast.LENGTH_LONG).show()
            else -> explain = true
        }
    }

    if (explain) {
        ExplainDialog(
            title = stringResource(R.string.nat_road_dialog_title),
            text = stringResource(R.string.nat_road_dialog_text),
            confirm = stringResource(R.string.nat_road_dialog_ok),
            dismiss = stringResource(R.string.nat_road_dialog_cancel),
            onConfirm = {
                explain = false
                if (now.activity) turnOn() else ask.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            },
            onDismiss = { explain = false },
        )
    }
}

/** The block without its wiring: drawn from [state] alone. */
@Composable
internal fun RoadSettingsContent(state: RoadState, onSwitch: (Boolean) -> Unit) {
    val context: Context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_road_help), quiet = true)
        BlockSwitch(stringResource(R.string.nat_road_dialog_title), on = state.on, onChange = onSwitch)
        BlockText(roadStatus(context, state), live = true)
    }
}
