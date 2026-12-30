package nl.detussenpartij.tick.feature.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.afterSave
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.featureOn
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.ChoiceWindow
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.LargeSwitch
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.SplitRow
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.gateValue
import nl.detussenpartij.tick.logic.ReviewRound
import nl.detussenpartij.tick.rememberAccountPrefs

/** The one switch of Tidy up, for its row and for its page: how it stands, and a tap on it. */
private class Tidy(val switch: TidySwitch, val on: Boolean, val busy: Boolean, val change: (Boolean) -> Unit)

@Composable
private fun rememberTidy(): Tidy? {
    val context = LocalContext.current
    val features = LocalFeatures.current ?: return null
    val settings = LocalRepository.current.settings
    val saving = rememberErrand("switch:tidy")
    val phone = featureOn(ManagerFeature.id)
    val (prefs, gate) = rememberAccountPrefs() ?: return null
    val now = TidySwitch(account = prefs.tickmanager, phone = phone, gate = gate)
    return Tidy(now, on = saving.about as? Boolean ?: now.on, busy = saving.busy) { want ->
        fun here() {
            if (now.asksPhone(want)) features.context.user.set(ManagerFeature.id, true)
        }
        if (!now.asksAccount(want)) here()
        else saving.run({ settings.setTickmanager(want) }, about = want) { res, _, _ ->
            if (res is Online.Ok) here()
            Tell.show(context.applicationContext, context.afterSave(res), ok = res is Online.Ok)
        }
    }
}

/** Tidy up on the page Tasks: the words open its page ([TidyPage]), the switch turns it on or off. */
@Composable
internal fun TidyRow(open: () -> Unit) {
    val tidy = rememberTidy() ?: return
    val data = rememberManagerData()
    val page by remember(data) { data.page }.collectAsStateWithLifecycle(null)
    TidyRowContent(tidy.switch, tidy.on, tidy.busy, page?.newDays, open, tidy.change)
}

/** [TidyRow] without its wiring. [days]: after how many days a task is old; null: not read yet. */
@Composable
internal fun TidyRowContent(switch: TidySwitch, on: Boolean, busy: Boolean, days: Int?, onOpen: () -> Unit, onChange: (Boolean) -> Unit) {
    val state = when {
        !on && switch.account && !switch.phone -> stringResource(R.string.nat_off_here)
        !on -> stringResource(R.string.nat_now_off)
        days == null -> ""
        else -> inDays(days, R.string.nat_tidy_days, R.string.nat_tidy_days_one)
    }
    // A Tick that keeps its settings for the browser: nothing to switch, but the lists on its page work.
    if (switch.gate == SettingsGate.WEB_ONLY && !switch.free) {
        OpenRow(stringResource(R.string.bb_manager), state, onClick = onOpen)
        return
    }
    SplitRow(
        title = stringResource(R.string.bb_manager),
        // What is free can be changed without a connection too: then nothing has to be said about that.
        state = if (switch.free) state else gateValue(switch.gate, state) ?: state,
        on = on,
        onOpen = onOpen,
        switchEnabled = switch.free && !busy,
        onChange = onChange,
    )
}

/** The page of Tidy up in Settings: its switch, the way to it, when a task is old, and at which lists it looks. */
@Composable
internal fun TidyPage() {
    val tidy = rememberTidy() ?: return
    val data = rememberManagerData()
    val page by remember(data) { data.page }.collectAsStateWithLifecycle(null)
    val p = page ?: return
    val nav = LocalNavigator.current
    val review = LocalRepository.current.review
    val say = rememberSay()
    val move = rememberMoveList(say)
    TidyPageContent(
        switch = tidy.switch,
        on = tidy.on,
        busy = tidy.busy,
        page = p.copy(lists = p.lists.map { it.copy(included = MovedLists[it.name] ?: it.included) }),
        onChange = tidy.change,
        onGo = { nav.open(Dest.MANAGER) },
        newDays = { review.saveDays(newDays = it) },
        seenDays = { review.saveDays(seenDays = it) },
        onList = move,
    )
}

/** [TidyPage] without its wiring: drawn from what it is given, so a test or a screenshot can show every state. */
@Composable
internal fun TidyPageContent(
    switch: TidySwitch,
    on: Boolean,
    busy: Boolean,
    page: ManagerPage,
    onChange: (Boolean) -> Unit,
    onGo: () -> Unit,
    newDays: suspend (Int) -> Online,
    seenDays: suspend (Int) -> Online,
    onList: (ListLine, Boolean) -> Unit,
) {
    val spacing = Arrangement.spacedBy(TickTheme.spacing.pad)
    val gate = switch.gate
    val note = stringResource(R.string.nat_use_tidy_note)
    LargeSwitch(
        title = stringResource(R.string.nat_use_tidy),
        on = on,
        state = when {
            !on && switch.account && !switch.phone -> stringResource(R.string.nat_off_here) + ". " + note
            !switch.free && gate == SettingsGate.OFFLINE -> stringResource(R.string.set_online_only)
            else -> note
        },
        enabled = switch.free && !busy,
        onChange = onChange,
    )
    RowGroup {
        val n = page.stale.size
        OpenRow(
            stringResource(R.string.nat_tidy_go),
            when (n) {
                0 -> stringResource(R.string.nat_tidy_old_none)
                1 -> stringResource(R.string.nat_tidy_old_one)
                else -> stringResource(R.string.nat_tidy_old, n.toString())
            },
            // The round works on the tasks of the phone, so also without a connection.
            enabled = on,
            onClick = onGo,
        )
    }
    Column(verticalArrangement = spacing) {
        RowHeading(stringResource(R.string.nat_tidy_when))
        RowGroup {
            val free = on && gate == SettingsGate.OPEN
            DaysRow("new", stringResource(R.string.nat_tidy_new), stringResource(R.string.nat_tidy_new_pick), page.newDays, free, gate, newDays) { inDays(it, R.string.nat_tidy_new_after, R.string.nat_tidy_new_after_one) }
            DaysRow("seen", stringResource(R.string.nat_tidy_seen), stringResource(R.string.nat_tidy_seen_pick), page.seenDays, free, gate, seenDays) { inDays(it, R.string.nat_tidy_seen_after, R.string.nat_tidy_seen_after_one) }
        }
    }
    if (page.lists.isNotEmpty()) Column(verticalArrangement = spacing) {
        RowHeading(stringResource(R.string.nat_tidy_lists))
        RowGroup {
            for (line in page.lists) key(line.name) {
                // A list that is only on this phone yet is not known to the server, so it cannot be left alone.
                val known = line.id != null
                SwitchRow(
                    title = line.name,
                    on = line.included,
                    state = if (known) stringResource(R.string.mgr_list_count, line.old) else stringResource(R.string.mgr_list_new),
                    // Another way to the server than the settings: also open for an older login, as on the screen of Tidy up.
                    enabled = known && on && gate != SettingsGate.OFFLINE,
                ) { onList(line, it) }
            }
        }
    }
    InfoLine(stringResource(R.string.nat_tidy_foot))
}

@Composable
private fun inDays(n: Int, many: Int, one: Int): String = if (n == 1) stringResource(one) else stringResource(many, n.toString())

/** The answer in the window for another number than those in the row. */
private const val OTHER = 0

/**
 * After how many days a task is old: a window with a few numbers, and "Other number…" with a field. What is typed there
 * stays until it is saved or cancelled, also when the phone is turned or saving did not work.
 */
@Composable
private fun DaysRow(id: String, title: String, pick: String, days: Int, enabled: Boolean, gate: SettingsGate, save: suspend (Int) -> Online, says: @Composable (Int) -> String) {
    val say = rememberSay()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val login = LocalEditScope.current.coroutineContext[SessionMark]
    // Also open when the phone was turned with the window there: the page may then stand in another place ([TypedDays]).
    var typing by rememberSaveable { mutableStateOf(TypedDays.of(login, id) != null) }
    val stop = {
        typing = false
        TypedDays.forget()
    }
    val errand = rememberErrand("tidy-days:$id") { stop }
    val shown = errand.about as? Int ?: days
    val change: (Int) -> Unit = { want ->
        if (want == days) stop()
        else errand.run({ save(want) }, about = want) { res, close, _ ->
            if (res is Online.Ok) close()
            say(ManagerText.saved(res), res is Online.Ok)
        }
    }
    OpenRow(title, gateValue(gate, says(shown)) ?: says(shown), enabled = enabled && !errand.busy) { choosing = true }
    if (choosing) {
        val options = ReviewRound.dayOptions(shown).map { it to inDays(it, R.string.nat_days, R.string.nat_days_one) } + (OTHER to stringResource(R.string.nat_days_other))
        ChoiceWindow(pick, options, shown, stringResource(R.string.dialog_cancel), onDismiss = { choosing = false }) {
            choosing = false
            if (it == OTHER) typing = true else change(it)
        }
    }
    if (typing) DaysWindow(pick, TypedDays.of(login, id) ?: shown.toString(), errand.busy, onTyped = { TypedDays.keep(login, id, it) }, onDismiss = stop, onSave = change)
}

/**
 * What is typed in the window for a number of days, for as long as that is open. In a wide window a page of Settings stands
 * beside the start screen and in a narrow one it is a screen of its own, so what Compose keeps of it does not come along
 * when the phone is turned; this does.
 */
private object TypedDays {
    private class Typed(val login: SessionMark?, val id: String, val text: String)

    private var now: Typed? = null

    fun of(login: SessionMark?, id: String): String? = now?.takeIf { it.login == login && it.id == id }?.text

    fun keep(login: SessionMark?, id: String, text: String) {
        now = Typed(login, id, text)
    }

    fun forget() {
        now = null
    }
}

/** The window to type a number of days in, from 1 to 365, with [start] in it. A wrong one stays there to be put right. */
@Composable
internal fun DaysWindow(title: String, start: String, busy: Boolean, onTyped: (String) -> Unit = {}, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var typed by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    var wrong by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(typed.text) { onTyped(typed.text) }
    val save = {
        val n = ReviewRound.days(typed.text)
        wrong = n == null
        if (n != null && !busy) onSave(n)
    }
    TickDialog(onDismiss = onDismiss, title = title) {
        TickField(
            typed,
            {
                if (it.text != typed.text) wrong = false
                typed = it
            },
            label = stringResource(R.string.nat_days_field),
            maxLength = 3,
            focus = true,
            digits = true,
            onDone = save,
        )
        Text(
            stringResource(if (wrong) R.string.err_invalid_review_days else R.string.nat_days_field),
            style = TickTheme.type.meta,
            color = if (wrong) TickTheme.colors.danger else TickTheme.colors.muted,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        )
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onDismiss)
        DialogButton(stringResource(R.string.map_save), enabled = !busy, onClick = save)
    }
}
