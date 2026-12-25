package nl.detussenpartij.tick.feature.updates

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
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.ExplainDialog
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.UpdateAnswer
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * The block "App updates" in Settings: what the app does by itself, and the button that asks GitHub now. A newer
 * version asks first; only the tap on Download opens the browser.
 */
@Composable
internal fun UpdatesSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<UpdateAnswer?>(null) }
    var offer by rememberSaveable { mutableStateOf<String?>(null) }

    UpdatesSettingsContent(
        said = when (val a = answer) {
            null -> if (busy) stringResource(R.string.nat_update_busy) else null
            is UpdateAnswer.Newer -> stringResource(R.string.nat_update_title, a.version)
            UpdateAnswer.Latest -> stringResource(R.string.nat_update_latest, BuildConfig.VERSION_NAME)
            is UpdateAnswer.Failed -> stringResource(R.string.nat_update_failed, a.reason)
        },
        onCheck = {
            if (!busy) {
                busy = true
                answer = null
                scope.launch {
                    val got = LegacyPhone.checkForUpdate(context)
                    busy = false
                    answer = got
                    offer = (got as? UpdateAnswer.Newer)?.version
                }
            }
        },
    )

    offer?.let { version ->
        ExplainDialog(
            title = stringResource(R.string.nat_update_title, version),
            text = stringResource(R.string.nat_update_text),
            confirm = stringResource(R.string.nat_update_download),
            dismiss = stringResource(R.string.dialog_cancel),
            onConfirm = {
                offer = null
                LegacyPhone.openUpdateDownload(context)
            },
            onDismiss = { offer = null },
        )
    }
}

/** The block without its wiring: [said] is the answer to the last tap on the button, or null. */
@Composable
internal fun UpdatesSettingsContent(said: String?, onCheck: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_update_help), quiet = true)
        BlockButton(stringResource(R.string.nat_update_check), onCheck)
        if (said != null) BlockText(said, live = true)
    }
}
