package nl.detussenpartij.tick.feature.share

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.sharing.ConfirmBox
import nl.detussenpartij.tick.core.sharing.ShareButton
import nl.detussenpartij.tick.core.sharing.Sharing

/**
 * Reporting and blocking only exist on a public Tick (`reportsOn` in public/report.js): `openSignup` in the server's
 * answer. On a Tick of your own you know everyone on it.
 */
internal const val REPORT_FLAG = "openSignup"

/** Does this Tick have reporting and blocking? */
@Composable
internal fun reportsOn(): Boolean {
    val features = LocalFeatures.current ?: return false
    // Read again when the features change, which is also when the server's answer changed.
    val enabled by features.enabledFlow.collectAsStateWithLifecycle()
    return remember(enabled) { features.context.server.flag(REPORT_FLAG) }
}

/** The texts of a reason, in the order of [Sharing.REPORT_REASONS]. */
private val REASON_TEXTS = mapOf(
    "spam" to (R.string.report_reason_spam to R.string.report_reason_spam_hint),
    "inappropriate" to (R.string.report_reason_inappropriate to R.string.report_reason_inappropriate_hint),
    "illegal" to (R.string.report_reason_illegal to R.string.report_reason_illegal_hint),
    "other" to (R.string.report_reason_other to R.string.report_reason_other_hint),
)

/**
 * The report dialog of the web app (`openReportDialog` in public/report.js) for a task someone shared with you: why,
 * a note, and "Also block …" (on, as there). "Only block" blocks without a report, after asking. The server decides
 * who is reported; the app only names the task.
 *
 * @param title the title of the task; [name] who shared it.
 * @param busy the answer is on its way: the buttons rest. [error] is what went wrong the last time.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReportSheet(
    title: String,
    name: String,
    busy: Boolean,
    error: String?,
    onReport: (reason: String, note: String, block: Boolean) -> Unit,
    onBlock: () -> Unit,
    onDismiss: () -> Unit,
    startBlocking: Boolean = false,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    var reason by rememberSaveable { mutableStateOf(Sharing.REPORT_REASONS.first()) }
    var note by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var block by rememberSaveable { mutableStateOf(true) }
    var blocking by rememberSaveable { mutableStateOf(startBlocking) }
    val heading = stringResource(R.string.report_title, title)
    val cancel = stringResource(R.string.dialog_cancel)
    PickerFrame(title = heading, onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(heading, style = type.heading, color = colors.text, modifier = Modifier.semantics { heading() })
            if (blocking) {
                ConfirmBox(
                    title = stringResource(R.string.report_block_title, name),
                    text = stringResource(R.string.report_block_text, name),
                    confirm = stringResource(R.string.report_block_button),
                    cancel = cancel,
                    busy = busy,
                    onConfirm = onBlock,
                    onCancel = { blocking = false },
                )
            } else {
                Text(stringResource(R.string.report_intro), style = type.label, color = colors.muted)
                Text(stringResource(R.string.report_reason_label), style = type.meta, color = colors.muted)
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (r in Sharing.REPORT_REASONS) {
                        val (label, hint) = REASON_TEXTS.getValue(r)
                        ReasonRow(stringResource(label), stringResource(hint), on = reason == r, enabled = !busy) { reason = r }
                    }
                }
                TickField(note, { note = it }, label = stringResource(R.string.report_note_label), maxLength = Sharing.REPORT_NOTE)
                Row(
                    Modifier.fillMaxWidth().clip(TickTheme.shapes.control).toggleable(value = block, enabled = !busy, role = Role.Checkbox) { block = it }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(22.dp).clip(TickTheme.shapes.small).background(if (block) colors.accent else Color.Transparent)
                            .border(2.dp, if (block) colors.accent else colors.muted, TickTheme.shapes.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (block) Icon(TickIcons.Check, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(16.dp))
                    }
                    Text(stringResource(R.string.report_also_block, name), style = type.row, color = colors.text, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
                }
            }
            if (error != null) Text(error, style = type.label, color = colors.danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
            if (!blocking) {
                // Wraps with large text: three buttons do not fit next to each other then.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShareButton(cancel, enabled = !busy, onClick = onDismiss)
                    ShareButton(stringResource(R.string.report_block_only), enabled = !busy) { blocking = true }
                    ShareButton(stringResource(R.string.report_send), danger = true, enabled = !busy) { onReport(reason, note.text, block) }
                }
            }
        }
    }
}

/** One reason: its name, what it means, and the dot of the one that is chosen. */
@Composable
private fun ReasonRow(label: String, hint: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(TickTheme.shapes.control).background(if (on) colors.sel else Color.Transparent)
            .selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (on) colors.accent else colors.muted, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(colors.accent))
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = TickTheme.type.row, fontWeight = FontWeight.SemiBold, color = colors.text)
            Text(hint, style = TickTheme.type.meta, color = colors.muted)
        }
    }
}
