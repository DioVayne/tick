package nl.detussenpartij.tick.feature.phonecal

import android.Manifest
import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.AskedRights
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.PhoneCalState
import nl.detussenpartij.tick.PhoneCalLinks
import nl.detussenpartij.tick.nameOf
import nl.detussenpartij.tick.via
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.calendar.CalendarLink
import nl.detussenpartij.tick.core.calendar.LinkPlan
import nl.detussenpartij.tick.core.calendar.Take
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.openAppSettings

/**
 * "Calendars on this phone" in Settings: the row that asks the phone for the calendar (read only), then a switch for
 * each calendar of the phone, and how it stands. A change is kept and sent at once.
 *
 * A calendar that is in Tick already through something else has a check mark in the place of its switch, and says
 * through what; see [PhoneCalLinks] for how that is known, and [LinkWindow] for what a tap tells.
 */
@Composable
internal fun PhoneCalSettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val lasting = LocalEditScope.current
    val clock = LocalClock.current
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val calendars = repo.calendars
    val linked by calendars.linked.collectAsStateWithLifecycle(null)
    val server by repo.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    var state by remember { mutableStateOf<PhoneCalState?>(null) }
    var plan by remember { mutableStateOf<LinkPlan?>(null) }
    // The window that is open: the number of the calendar, and whether it is the one about the page Linked calendars.
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    var toPage by rememberSaveable { mutableStateOf(false) }
    val sending = Sending.busy(lasting.coroutineContext[SessionMark])

    fun reload() {
        scope.launch {
            // What was known the last time comes with the first rows; comparing goes on behind them.
            if (plan == null) plan = PhoneCalLinks.known(context, repo, clock())
            state = LegacyPhone.phoneCalState(context)
        }
    }

    // Back on the screen (also from the phone's settings, perhaps with the permission, or from the page Linked
    // calendars): look again, and ask the server when what the phone has of it is old. One request at most.
    LifecycleResumeEffect(Unit) {
        reload()
        val asking = scope.launch { PhoneCalLinks.renew(context, repo, clock()) }
        onPauseOrDispose { asking.cancel() }
    }

    // Another answer of the server (also about which calendars are this phone's), or other ticks: compared again, off the
    // main thread.
    val own by PhoneCalLinks.ownChanges.collectAsStateWithLifecycle()
    LaunchedEffect(linked, state, own) {
        val before = state ?: return@LaunchedEffect
        if (linked == null) return@LaunchedEffect
        plan = PhoneCalLinks.check(context, repo, clock())
        // This phone may have taken over a calendar that was just unlinked.
        val now = LegacyPhone.phoneCalState(context)
        if (now.rows != before.rows) state = now
    }

    // Sent, by this screen or by the one from before the phone was turned: how it went.
    if (sending) DisposableEffect(Unit) { onDispose { reload() } }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AskedRights.answered(context, mapOf(Manifest.permission.READ_CALENDAR to granted))
        // Refused before: Android does not ask again, so the app's page in the phone's settings.
        if (!granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR) == false) {
            context.openAppSettings(R.string.nat_phonecal_settings_hint)
        }
        LegacyPhone.phoneCalPermissionAnswered(context)
        reload()
    }

    // Not the scope of this screen: a tick is sent, also when the phone is turned or the screen is left at once.
    fun send(work: suspend () -> Unit) {
        lasting.launch {
            // The tick shows at once; the line under the list says it is on its way.
            val mark = currentCoroutineContext()[SessionMark]
            Sending.start(mark)
            try {
                work()
            } finally {
                Sending.end(mark)
            }
        }
    }

    fun toggle(id: String, checked: Boolean) {
        lasting.launch {
            if (!LegacyPhone.togglePhoneCal(context, id, checked)) {
                Tell.show(context.applicationContext, context.tooMany())
                return@launch
            }
            send {
                state = LegacyPhone.phoneCalState(context)
                LegacyPhone.sendPhoneCals(context)
                // What the rest of the app says about the linked calendars follows, and where they come from.
                calendars.refresh()
            }
        }
    }

    fun take(id: String, link: CalendarLink) = send {
        val taken = PhoneCalLinks.take(context, repo, id, link.feed)
        state = LegacyPhone.phoneCalState(context)
        context.taken(taken, link)?.let { Tell.show(context.applicationContext, it, ok = taken == PhoneCalLinks.Taken.DONE) }
    }

    fun forget(id: String) {
        lasting.launch {
            PhoneCalLinks.forget(context, id)
            plan = PhoneCalLinks.check(context, repo, clock())
        }
    }

    // There twice: this phone's one goes, the other one stays.
    fun leave(id: String) = send {
        val link = plan?.rows?.get(id) ?: return@send
        val left = PhoneCalLinks.leave(context, repo, id, link.feed)
        if (left != PhoneCalLinks.Left.DONE) {
            val name = context.nameOf(link.name)
            Tell.show(context.applicationContext, context.getString(if (left == PhoneCalLinks.Left.LAST) R.string.nat_phonecal_leave_last else R.string.nat_phonecal_leave_not_asked, name), ok = left == PhoneCalLinks.Left.LAST)
            return@send
        }
        state = LegacyPhone.phoneCalState(context)
        LegacyPhone.sendPhoneCals(context)
        calendars.refresh()
    }

    // The page to unlink on; a Tick without pages for the app has none.
    val page: (() -> Unit)? = if (server.flag(LegacyPhone.WEB_FLAG)) ({ nav.open(LegacyPhone.WEB, "calendar") }) else null
    val now = state ?: return
    PhoneCalSettingsContent(
        state = now,
        sending = sending,
        onAllow = { ask.launch(Manifest.permission.READ_CALENDAR) },
        onToggle = ::toggle,
        plan = plan,
        onOpen = { asked = it; toPage = false },
        onTake = { id, link ->
            if (link.take == Take.TAP) take(id, link) else {
                asked = id
                toPage = true
            }
        },
        onForget = ::forget,
        onLeave = ::leave,
        onPage = page,
    )

    val id = asked ?: return
    val link = plan?.rows?.get(id)?.takeIf { it.kind != CalendarLink.Kind.GONE } ?: return
    val close = { asked = null }
    LinkWindow(
        link, toPage && link.take != null,
        onClose = close,
        onToggle = { on ->
            close()
            toggle(id, on)
        },
        onTake = {
            if (link.take == Take.TAP) {
                close()
                take(id, link)
            } else toPage = true
        },
        onPage = page?.let { open ->
            {
                close()
                // Only who chose to take over: this phone does it as soon as the other one is unlinked.
                val waits = toPage && link.kind == CalendarLink.Kind.IN
                lasting.launch { if (waits) PhoneCalLinks.waitFor(context, id, link, clock()) }
                open()
            }
        },
    )
}

private fun Context.tooMany(): String = getString(R.string.nat_phonecal_too_many, LegacyPhone.MAX_PHONE_CALS.toString())

/** What taking [link] over came to, in words; null: nothing to say, the rows show it. */
private fun Context.taken(how: PhoneCalLinks.Taken, link: CalendarLink): String? {
    val name = nameOf(link.name)
    return when (how) {
        PhoneCalLinks.Taken.DONE -> getString(R.string.nat_phonecal_taken, name)
        PhoneCalLinks.Taken.TOO_MANY -> tooMany()
        PhoneCalLinks.Taken.NOT_SENT -> getString(R.string.nat_phonecal_take_not_sent)
        PhoneCalLinks.Taken.LATER -> getString(R.string.nat_phonecal_take_later, name)
        PhoneCalLinks.Taken.AWAKE -> getString(R.string.nat_phonecal_take_awake, name, via(link.via, link.sameDevice))
        PhoneCalLinks.Taken.CALLED_OFF -> null
        PhoneCalLinks.Taken.REFUSED -> getString(R.string.nat_phonecal_take_refused, name)
    }
}

/**
 * How many ticks are on their way to the server, per login: also for a screen that is drawn again meanwhile, and not
 * for who logs in next. Main thread only.
 */
internal object Sending {
    private val counts = mutableStateMapOf<SessionMark, Int>()

    fun busy(mark: SessionMark?): Boolean = (mark ?: SessionMark.NOBODY) in counts

    fun start(mark: SessionMark?) {
        val of = mark ?: SessionMark.NOBODY
        counts[of] = (counts[of] ?: 0) + 1
    }

    fun end(mark: SessionMark?) {
        val of = mark ?: SessionMark.NOBODY
        val left = (counts[of] ?: 0) - 1
        if (left > 0) counts[of] = left else counts.remove(of)
    }
}

/**
 * The rows without their wiring: drawn from [state] and [plan] alone, so a test or a screenshot can show every state.
 *
 * @param plan which calendars are in Tick already through something else; null while that is not known.
 * @param onPage opens the page Linked calendars; null when this Tick has no pages for the app.
 */
@Composable
internal fun PhoneCalSettingsContent(
    state: PhoneCalState,
    sending: Boolean,
    onAllow: () -> Unit,
    onToggle: (id: String, checked: Boolean) -> Unit,
    plan: LinkPlan? = null,
    onOpen: (id: String) -> Unit = {},
    onTake: (id: String, link: CalendarLink) -> Unit = { _, _ -> },
    onForget: (id: String) -> Unit = {},
    onLeave: (id: String) -> Unit = {},
    onPage: (() -> Unit)? = null,
) {
    when {
        !state.permitted -> OpenRow(stringResource(R.string.nat_phonecal_button), action = true, onClick = onAllow)
        state.unread -> Unit // the line under it says so
        state.rows.isEmpty() -> FactRow(stringResource(R.string.nat_phonecal_none))
        else -> for (row in state.rows) key(row.id) {
            CalendarRow(row, plan?.rows?.get(row.id), plan?.maybe?.get(row.id), { onToggle(row.id, it) }, { onOpen(row.id) }, { onTake(row.id, it) }, { onForget(row.id) }, { onLeave(row.id) })
        }
    }
    // What went silent and is none of the calendars above: only said, never removed by itself.
    for (stale in plan?.stale.orEmpty()) key(stale.feed) { StaleRow(stale, onPage) }
    // How it stands with all of them together: on their way, sent, or why not. With nothing from this phone: what is there already.
    val already = plan?.rows.orEmpty().values.count { it.kind == CalendarLink.Kind.IN }
    val status = when {
        sending -> stringResource(R.string.nat_phonecal_sending)
        already == 0 || !state.permitted || state.unread || state.rows.any { it.checked } -> state.status
        already == 1 -> stringResource(R.string.nat_phonecal_in_status_one)
        else -> stringResource(R.string.nat_phonecal_in_status_many, already.toString())
    }
    if (status.isNotEmpty()) RowBox {
        Text(status, style = TickTheme.type.meta, color = TickTheme.colors.muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
