package nl.detussenpartij.tick.feature.updates

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.ExplainDialog
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.UpdateAnswer
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.taskedit.rememberErrand

/**
 * The page "App updates" in Settings: what the app does by itself, and the row that asks GitHub now. A newer
 * version asks first; only the tap on Download opens the browser.
 *
 * @param check asks GitHub; a test gives its own.
 */
@Composable
internal fun UpdatesSettings(check: suspend (Context) -> UpdateAnswer = LegacyPhone::checkForUpdate) {
    val context = LocalContext.current
    val found = remember { mutableStateOf<UpdateAnswer?>(null) }
    val asking = rememberSaveable { mutableStateOf<String?>(null) }
    var offer by asking
    val errand = rememberErrand("update") { UpdatesHere(found, asking) }

    UpdatesSettingsContent(
        said = if (errand.busy) stringResource(R.string.nat_update_busy) else found.value?.let { said(context, it) },
        onCheck = {
            errand.run({ check(context.applicationContext) }) { answer, here, shown ->
                here.found.value = answer
                here.offer.value = (answer as? UpdateAnswer.Newer)?.version
                if (!shown) Tell.show(context.applicationContext, said(context, answer), ok = answer !is UpdateAnswer.Failed)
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

/** What of the block the answer is for. */
private class UpdatesHere(val found: MutableState<UpdateAnswer?>, val offer: MutableState<String?>)

private fun said(context: Context, answer: UpdateAnswer): String = when (answer) {
    is UpdateAnswer.Newer -> context.getString(R.string.nat_update_title, answer.version)
    UpdateAnswer.Latest -> context.getString(R.string.nat_update_latest, BuildConfig.VERSION_NAME)
    is UpdateAnswer.Failed -> context.getString(R.string.nat_update_failed, answer.reason)
}

/** The page without its wiring: [said] is the answer to the last tap on the row, or null. */
@Composable
internal fun UpdatesSettingsContent(said: String?, onCheck: () -> Unit) {
    RowGroup { OpenRow(stringResource(R.string.nat_update_check), said, action = true, live = true, onClick = onCheck) }
    InfoLine(stringResource(R.string.nat_update_help))
}
