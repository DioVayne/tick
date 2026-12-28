package nl.detussenpartij.tick

import androidx.annotation.StringRes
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.sharing.ConfirmBox
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sharing.ShareButton
import nl.detussenpartij.tick.core.sharing.Sharing
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * Reporting and blocking only exist on a public Tick (`reportsOn` in public/report.js): `openSignup` in the server's
 * answer. On a Tick of your own you know everyone on it.
 */
internal const val REPORT_FLAG = "openSignup"

/** Does this Tick have reporting and blocking? */
@Composable
internal fun reportsOn(): Boolean = openTick()

/**
 * What the field for whom to share with asks for (`recipientField` in public/verifybar.js):
 * on a public Tick an e-mail address, as nobody may try out there which names exist; else a name will do too.
 *
 * @param others there are people to choose from above the field.
 */
@Composable
internal fun recipientHint(others: Boolean): String = stringResource(
    if (openTick()) if (others) R.string.share_to_placeholder_email_other else R.string.share_to_placeholder_email
    else if (others) R.string.share_to_placeholder_other else R.string.share_to_placeholder,
)

/** What the server takes for an e-mail address (`EMAIL_RE` in src/account.ts). */
internal fun isEmail(text: String): Boolean = Regex("""[^\s@]+@[^\s@]+\.[^\s@]+""").matches(text)

/** Can anybody make an account on this Tick (`CONFIG.openSignup`)? Then people are found by their e-mail address only. */
@Composable
internal fun openTick(): Boolean {
    val features = LocalFeatures.current ?: return false
    // Read again when the features change, which is also when the server's answer changed.
    val enabled by features.enabledFlow.collectAsStateWithLifecycle()
    return remember(enabled) { features.context.server.flag(REPORT_FLAG) }
}

/**
 * What a report is about, for the screen [Dest.REPORT] (more than one feature opens it): the thing, what it is called
 * and who shared it.
 */
internal object Reporting {
    fun arg(target: ReportTarget, title: String, name: String): String =
        listOf(target.field, target.id, name, title).joinToString("\n") { it.replace('\n', ' ') }

    data class About(val target: ReportTarget, val title: String, val name: String)

    fun parse(arg: String?): About? {
        val parts = arg.orEmpty().split('\n', limit = 4)
        return if (parts.size < 4) null else About(ReportTarget(parts[0], parts[1]), title = parts[3], name = parts[2])
    }
}

/**
 * [ReportSheet] for one thing, with what its buttons do. When the server took it, it ended the sharing: the thing
 * leaves this Tick, a message says it went well and [onDone] follows. What went wrong stands in the sheet.
 *
 * @param name who shared it, or null when the app does not know ("this person").
 */
@Composable
internal fun ReportThing(target: ReportTarget, title: String, name: String?, onDismiss: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val who = name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.report_this_person)
    val offline = stringResource(R.string.share_online_only)
    val finish by rememberUpdatedState(onDone)
    val trouble = remember { mutableStateOf<String?>(null) }
    // Goes on without this sheet: what is reported goes, and the panel or the row this was opened from with it.
    val errand = rememberErrand("report:${target.field}:${target.id}") { ReportHere(trouble) { finish() } }

    fun send(@StringRes done: Int, call: suspend () -> Online) {
        if (!errand.busy) trouble.value = null
        errand.run(call) { res, here, shown ->
            val why = context.trouble(res, offline)
            here.error.value = why
            if (why == null || !shown) Tell.show(context.applicationContext, why ?: context.getString(done, who), ok = why == null)
            if (why == null) here.onDone()
        }
    }

    ReportSheet(
        title = title,
        name = who,
        busy = errand.busy,
        error = trouble.value,
        onReport = { reason, note, block -> send(R.string.report_thanks) { repo.sharing.report(target, reason, note, block) } },
        onBlock = { send(R.string.report_blocked) { repo.sharing.block(target) } },
        onDismiss = onDismiss,
    )
}

/** What the server's answer changes in the sheet, and what follows when it took the report. */
private class ReportHere(val error: MutableState<String?>, val onDone: () -> Unit)

/** The screen [Dest.REPORT]: the report sheet over the screen below. A list that was reported is gone, and so is a screen of it. */
@Composable
internal fun ReportScreen(arg: String?) {
    val nav = LocalNavigator.current
    val close = rememberClose()
    val about = remember(arg) { Reporting.parse(arg) }
    if (about == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    ReportThing(
        target = about.target,
        title = about.title,
        name = about.name,
        onDismiss = { close() },
        onDone = {
            close()
            if (about.target == ReportTarget.list(about.target.id)) nav.replace(Dest.TASKS, TaskView.OneList(about.title).arg, null)
        },
    )
}

/** The texts of a reason, in the order of [Sharing.REPORT_REASONS]. */
private val REASON_TEXTS = mapOf(
    "spam" to (R.string.report_reason_spam to R.string.report_reason_spam_hint),
    "inappropriate" to (R.string.report_reason_inappropriate to R.string.report_reason_inappropriate_hint),
    "illegal" to (R.string.report_reason_illegal to R.string.report_reason_illegal_hint),
    "other" to (R.string.report_reason_other to R.string.report_reason_other_hint),
)

/**
 * The report dialog of the web app (`openReportDialog` in public/report.js) for something someone else shared: why, a
 * note, and "Also block …" (on, as there). "Only block" blocks without a report, after asking. The server decides who
 * is reported; the app only names the thing.
 *
 * @param title what the task, the list or the file is called; [name] who shared it.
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
