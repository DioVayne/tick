package nl.detussenpartij.tick.feature.devices

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.NoteBox
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.SettingsPage
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.settings.BrowserDevice
import nl.detussenpartij.tick.core.settings.DevicesAnswer
import nl.detussenpartij.tick.core.settings.PhoneDevice
import nl.detussenpartij.tick.core.settings.PhoneStatus
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.reason
import nl.detussenpartij.tick.core.data.offered
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.feature.webpages.WebPagesFeature

/** How the screen stands. */
internal sealed interface DevicesView {
    /** The server is being asked. */
    data object Loading : DevicesView

    /** This login cannot read the list: log in again. */
    data object NeedsLogin : DevicesView

    /** This Tick does not give the list to the app (an older server): it is in the web app. */
    data object WebOnly : DevicesView

    /** No connection: the list is only there online. */
    data object Offline : DevicesView

    /** The server said no or failed; [reason] is what it said. */
    data class Failed(val reason: String) : DevicesView

    /** The list, with every line as text already. [removing]: the address of a browser that is being taken off. */
    data class Listed(val phones: List<PhoneLine>, val browsers: List<BrowserLine>, val removing: String? = null) : DevicesView
}

/** A phone as its row shows it. [problems]: what that phone must still allow, each a sentence. */
internal data class PhoneLine(val keyId: String, val name: String, val current: Boolean, val details: String, val problems: List<String>)

/** A browser as its row shows it; [endpoint] is what removing it names. */
internal data class BrowserLine(val endpoint: String, val name: String, val since: String?)

/** The words of the rows (`phoneRow`, `browserRow` and `deviceName` in public/settingsview.js). */
internal object DevicesText {
    /** A phone: its names, when it was last seen and what it told about itself, and what is not in order. */
    fun phone(context: Context, phone: PhoneDevice, now: Instant, times: TaskTimes): PhoneLine {
        val status = phone.status
        val name = (phone.name ?: context.getString(R.string.set_phone_install)) + (status?.name?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
        val seen = phone.seen?.let { context.getString(R.string.set_seen, moment(it, now, times)) } ?: context.getString(R.string.set_never_seen)
        if (status == null) return PhoneLine(phone.keyId, name, phone.current, seen + SEP + context.getString(R.string.set_status_needs_app), emptyList())
        val where = when (status.location) {
            PhoneStatus.ALWAYS -> context.getString(R.string.set_loc_always)
            PhoneStatus.FOREGROUND -> context.getString(R.string.set_loc_foreground)
            PhoneStatus.OFF -> context.getString(R.string.set_loc_off)
            else -> status.location
        }
        val details = listOfNotNull(
            seen,
            context.getString(if (status.notifications) R.string.set_notif_on else R.string.set_notif_off),
            context.getString(R.string.set_location, where),
            status.appVersion?.let { context.getString(R.string.set_app_version, it) },
        ).joinToString(SEP)
        val problems = listOfNotNull(
            if (phone.locationShort) context.getString(R.string.set_fix_location) else null,
            if (!status.notifications) context.getString(R.string.set_fix_notifications) else null,
        )
        return PhoneLine(phone.keyId, name, phone.current, details, problems)
    }

    /** A browser: "Firefox on Linux", one of the two, or "Unknown browser"; and since when. */
    fun browser(context: Context, browser: BrowserDevice, times: TaskTimes): BrowserLine {
        val name = when {
            browser.browser.isNotEmpty() && browser.os.isNotEmpty() -> context.getString(R.string.set_device_name, browser.browser, browser.os)
            else -> browser.browser.ifEmpty { browser.os }.ifEmpty { context.getString(R.string.set_browser_unknown) }
        }
        return BrowserLine(browser.endpoint, name, browser.since?.let { context.getString(R.string.set_signed_up, date(it, times)) })
    }

    /**
     * When a phone was last seen: the day and the time within the last month, else the date. (The web app says "3
     * hours ago"; the app writes the moment itself, as everywhere else.)
     */
    fun moment(at: Instant, now: Instant, times: TaskTimes): String = if (now.toEpochMilli() - at.toEpochMilli() < MONTH_MS) times.full(at) else date(at, times)

    /** "9 Jan 2030" (`fmtDate`). */
    fun date(at: Instant, times: TaskTimes): String = DateTimeFormatter.ofPattern("d MMM yyyy", times.locale).withZone(times.zone).format(at).replace(".", "")

    /** The server's answer as the screen shows it. */
    fun listed(context: Context, answer: DevicesAnswer.Ok, now: Instant, times: TaskTimes): DevicesView.Listed = DevicesView.Listed(
        // This phone first; the rest in the order of the server (by when they were linked).
        phones = answer.phones.sortedByDescending { it.current }.map { phone(context, it, now, times) },
        browsers = answer.browsers.map { browser(context, it, times) },
    )

    private const val SEP = " · "
    private const val MONTH_MS = 30L * 24 * 60 * 60_000
}

/** The screen "Devices", wired: asks the server when it opens and when the app comes back to it. See [DevicesFeature]. */
@Composable
internal fun DevicesScreen() {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val clock = LocalClock.current
    val nav = LocalNavigator.current
    val access by repo.settings.access.collectAsStateWithLifecycle(null)
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val language = LocalConfiguration.current.locales[0].language
    val times = remember(zone, language) { TaskTimes(zone, language) }
    val listed = remember { mutableStateOf<DevicesAnswer?>(null) }
    var answer by listed
    // Removing a browser finishes and says what went wrong, also when the phone is turned or the screen is left.
    val removing = rememberErrand("browser") { listed }

    suspend fun load() {
        answer = repo.devices.load()
    }
    // Opening the screen, and coming back to it (from the phone's settings, from the web app): ask again.
    LifecycleResumeEffect(access) {
        if (access == SettingsAccess.OK) scope.launch { load() }
        onPauseOrDispose {}
    }

    val a = answer
    val view: DevicesView = when {
        access == SettingsAccess.NEEDS_LOGIN -> DevicesView.NeedsLogin
        access == SettingsAccess.WEB_ONLY -> DevicesView.WebOnly
        a is DevicesAnswer.Ok -> DevicesText.listed(context, a, Instant.ofEpochMilli(clock()), times).copy(removing = removing.about as? String)
        a is DevicesAnswer.Failed -> DevicesView.Failed(context.reason(a.error))
        a == DevicesAnswer.Offline -> DevicesView.Offline
        else -> DevicesView.Loading
    }
    DevicesScreenContent(
        view = view,
        onRetry = {
            answer = null
            scope.launch { load() }
        },
        onRemove = { endpoint ->
            removing.run({
                val res = repo.devices.removeBrowser(endpoint)
                res to if (res is Online.Ok) repo.devices.load() else null
            }, about = endpoint) { (res, fresh), list, _ ->
                if (fresh != null) list.value = fresh
                when (res) {
                    is Online.Ok -> Unit
                    Online.Offline -> Tell.show(context.applicationContext, R.string.set_online_only)
                    is Online.Refused -> Tell.show(context.applicationContext, context.reason(res.error))
                }
            }
        },
        onLogin = rememberRelogin(),
        onThisPhone = { nav.open(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Phone)) },
        onRevoke = if (offered(WebPagesFeature.WEB)) ({ nav.open(WebPagesFeature.WEB, "advanced") }) else null,
    )
}

/**
 * The screen without its wiring: drawn from [view] alone, so a test or a screenshot can show every state.
 *
 * @param onThisPhone a tap on the phone in your hand: to what it allows.
 * @param onRevoke opens the page with the keys, where another phone is logged out; null: this Tick has no such page for the app.
 */
@Composable
internal fun DevicesScreenContent(view: DevicesView, onRetry: () -> Unit, onRemove: (endpoint: String) -> Unit, onLogin: () -> Unit, onThisPhone: () -> Unit = {}, onRevoke: (() -> Unit)? = null) {
    // The browser the question "Remove this browser?" is about.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    // The name of the phone the window "Revoke access" is about.
    var revoking by rememberSaveable { mutableStateOf<String?>(null) }
    SettingsPage {
        val again = RowButton(stringResource(R.string.render_retry), onClick = onRetry)
        when (view) {
            DevicesView.Loading -> NoteBox(stringResource(R.string.set_loading))
            DevicesView.NeedsLogin -> NoteBox(stringResource(R.string.nat_web_relogin), stringResource(R.string.nat_web_relogin_note), RowButton(stringResource(R.string.nat_web_relogin_button), onClick = onLogin))
            DevicesView.WebOnly -> NoteBox(stringResource(R.string.nat_web_only))
            DevicesView.Offline -> NoteBox(stringResource(R.string.set_online_only), button = again)
            is DevicesView.Failed -> NoteBox(stringResource(R.string.set_load_failed, view.reason), button = again)
            is DevicesView.Listed -> {
                Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
                    RowHeading(stringResource(R.string.set_phones))
                    RowGroup {
                        if (view.phones.isEmpty()) FactRow(stringResource(R.string.set_no_phones))
                        for (phone in view.phones) PhoneRow(phone, canRevoke = onRevoke != null) {
                            if (phone.current) onThisPhone() else revoking = phone.name
                        }
                    }
                }
                if (view.browsers.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
                        RowHeading(stringResource(R.string.nat_dev_browsers))
                        RowGroup { for (browser in view.browsers) OpenRow(browser.name, browser.since, enabled = view.removing == null) { asking = browser.endpoint } }
                    }
                    InfoLine(stringResource(R.string.nat_info_browsers))
                }
            }
        }
    }

    val phone = revoking
    if (phone != null && onRevoke != null) {
        TickDialog(onDismiss = { revoking = null }, title = phone, text = stringResource(R.string.nat_dev_revoke_text)) {
            DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost) { revoking = null }
            DialogButton(stringResource(R.string.nat_dev_revoke)) {
                revoking = null
                onRevoke()
            }
        }
    }

    val endpoint = asking
    if (endpoint != null) {
        TickDialog(onDismiss = { asking = null }, title = stringResource(R.string.set_remove_browser_title), text = stringResource(R.string.set_remove_browser_text)) {
            DialogButton(stringResource(R.string.set_remove), kind = ButtonKind.Danger) {
                asking = null
                onRemove(endpoint)
            }
            DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost) { asking = null }
        }
    }
}

/** A phone of the list; only one that nothing can be done with is no button. */
@Composable
private fun PhoneRow(phone: PhoneLine, canRevoke: Boolean, onOpen: () -> Unit) {
    val state = listOfNotNull(if (phone.current) stringResource(R.string.nat_dev_this_phone) else null, phone.details).joinToString(" · ")
    val trouble = phone.problems.joinToString("\n").ifEmpty { null }
    if (phone.current || canRevoke) OpenRow(phone.name, state, warning = trouble, both = true, onClick = onOpen)
    else FactRow(phone.name, state, warning = trouble)
}
