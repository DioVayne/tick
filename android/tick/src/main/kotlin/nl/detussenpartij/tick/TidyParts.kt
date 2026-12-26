package nl.detussenpartij.tick

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.pickers.WhenPicker
import nl.detussenpartij.tick.core.taskedit.rememberPickerSettings
import nl.detussenpartij.tick.core.pickers.rememberWhenPickerState
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.logic.ReviewAge
import java.time.Instant

/*
 * What the two rounds of Tidy up have in common: the ordinary one (feature `manager`) and the one per kind of task
 * (feature `aimanager`).
 */

/** A text of the app with what goes into its `{…}` places; such a value can be a text of the app itself. */
internal data class Words(@param:StringRes val id: Int, val args: List<Any> = emptyList())

internal fun Context.text(words: Words): String = getString(words.id, *words.args.map { if (it is Words) text(it) else it }.toTypedArray())

/** "Not looked at for 4 months" (`ageText`). */
internal fun ageWords(age: ReviewAge): Words = when (age.unit) {
    ReviewAge.Unit.DAYS -> if (age.n == 1L) Words(R.string.mgr_age_days_one) else Words(R.string.mgr_age_days, listOf(age.n))
    ReviewAge.Unit.WEEKS -> if (age.n == 1L) Words(R.string.mgr_age_weeks_one) else Words(R.string.mgr_age_weeks, listOf(age.n))
    ReviewAge.Unit.MONTHS -> if (age.n == 1L) Words(R.string.mgr_age_months_one) else Words(R.string.mgr_age_months, listOf(age.n))
}

/** Now, and again at the start of every minute: a task grows old while the app is open. */
internal fun minutes(clock: () -> Long): Flow<Long> = flow {
    while (true) {
        val now = clock()
        emit(now)
        delay(60_000 - now % 60_000 + 50)
    }
}

/** A change that is finished even when the round closes right after the tap. */
internal fun CoroutineScope.write(block: suspend () -> Unit) = launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { block() } }

/** To the trash with Undo in the tray, as a swipe does; without the app's list actions (a preview) just to the trash. */
internal fun deleteInRound(task: Task, actions: ListActions?, scope: CoroutineScope, plain: suspend () -> Unit) {
    if (actions != null) actions.delete(task) else scope.write(plain)
}

/** The task on a card: its title, its list and how long it was not looked at, and the start of its notes; [label] above it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoundCard(title: String, list: String, age: String, notes: String? = null, label: (@Composable () -> Unit)? = null) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape).padding(horizontal = sp.page, vertical = sp.page),
        verticalArrangement = Arrangement.spacedBy(sp.gap),
    ) {
        label?.invoke()
        Text(title, style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(sp.block), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(list, style = type.label, color = colors.muted)
            Text(age, style = type.label, color = colors.muted)
        }
        if (notes != null) Text(notes, style = type.body, color = colors.muted)
    }
}

/** A choice of a card: a quiet button with a line around it; deleting in the colour of danger. */
@Composable
internal fun RoundButton(label: String, modifier: Modifier = Modifier, danger: Boolean = false, enabled: Boolean = true, back: Boolean = false, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.line, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (back) Icon(TickIcons.Chevron, contentDescription = null, tint = colors.text, modifier = Modifier.size(18.dp).rotate(180f))
            Text(label, style = TickTheme.type.body, color = if (!enabled) colors.muted else if (danger) colors.danger else colors.text, textAlign = TextAlign.Center)
        }
    }
}

/** "Schedule": the picker for a day and a time. [onPick] gets null for Clear. */
@Composable
internal fun PlanPicker(task: Task, now: Instant, onPick: (Instant?) -> Unit, onDismiss: () -> Unit) {
    val settings = rememberPickerSettings()
    PickerFrame(title = stringResource(R.string.mgr_plan), onDismiss = onDismiss) {
        if (settings == null) return@PickerFrame
        val state = rememberWhenPickerState(task.remindAt, now, settings.zone, settings.days.weekStart, settings.days.defaultTime)
        WhenPicker(state = state, onPick = onPick, onCancel = onDismiss)
    }
}

/** A task that others have too is only deleted after this question. */
@Composable
internal fun DeleteSharedQuestion(task: Task, onDelete: () -> Unit, onDismiss: () -> Unit) {
    TickDialogInScreen(
        onDismiss = onDismiss,
        title = stringResource(R.string.detail_delete_title),
        text = stringResource(R.string.detail_confirm_delete_shared, task.title),
    ) {
        DialogButton(stringResource(R.string.detail_delete), kind = ButtonKind.Danger, onClick = onDelete)
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onDismiss)
    }
}
