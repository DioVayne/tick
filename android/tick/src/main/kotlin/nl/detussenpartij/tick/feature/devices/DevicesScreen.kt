package nl.detussenpartij.tick.feature.devices

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.settings.BrowserDevice
import nl.detussenpartij.tick.core.settings.DevicesAnswer
import nl.detussenpartij.tick.core.settings.PhoneDevice
import nl.detussenpartij.tick.core.settings.PhoneStatus
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.web.rememberRelogin
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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

    /** Why something that needs the server did not happen. */
    fun failed(res: Online.Refused): String = res.message?.takeIf { it.isNotBlank() } ?: res.key.orEmpty()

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
    val access by repo.settings.access.collectAsStateWithLifecycle(null)
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val language = LocalConfiguration.current.locales[0].language
    val times = remember(zone, language) { TaskTimes(zone, language) }
    var answer by remember { mutableStateOf<DevicesAnswer?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }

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
        a is DevicesAnswer.Ok -> DevicesText.listed(context, a, Instant.ofEpochMilli(clock()), times).copy(removing = removing)
        a is DevicesAnswer.Failed -> DevicesView.Failed(a.message?.takeIf { it.isNotBlank() } ?: a.key.orEmpty())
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
            if (removing == null) {
                removing = endpoint
                scope.launch {
                    val res = repo.devices.removeBrowser(endpoint)
                    when (res) {
                        is Online.Ok -> load()
                        Online.Offline -> Toast.makeText(context.applicationContext, R.string.set_online_only, Toast.LENGTH_LONG).show()
                        is Online.Refused -> Toast.makeText(context.applicationContext, DevicesText.failed(res), Toast.LENGTH_LONG).show()
                    }
                    removing = null
                }
            }
        },
        onLogin = rememberRelogin(),
    )
}

/** The screen without its wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun DevicesScreenContent(view: DevicesView, onRetry: () -> Unit, onRemove: (endpoint: String) -> Unit, onLogin: () -> Unit) {
    val sp = TickTheme.spacing
    // The browser the question "Remove this browser?" is about.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.tight, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(sp.page),
    ) {
        when (view) {
            DevicesView.Loading -> BlockText(stringResource(R.string.set_loading), quiet = true)
            DevicesView.NeedsLogin -> Section(null) {
                BlockText(stringResource(R.string.nat_web_relogin))
                BlockText(stringResource(R.string.nat_web_relogin_note), quiet = true)
                BlockButton(stringResource(R.string.nat_web_relogin_button), onLogin)
            }
            DevicesView.WebOnly -> Section(null) { BlockText(stringResource(R.string.nat_web_only)) }
            DevicesView.Offline -> Section(null) {
                BlockText(stringResource(R.string.set_online_only), live = true)
                BlockButton(stringResource(R.string.render_retry), onRetry)
            }
            is DevicesView.Failed -> Section(null) {
                BlockText(stringResource(R.string.set_load_failed, view.reason), live = true, color = TickTheme.colors.danger)
                BlockButton(stringResource(R.string.render_retry), onRetry)
            }
            is DevicesView.Listed -> {
                Section(stringResource(R.string.set_phones)) {
                    if (view.phones.isEmpty()) BlockText(stringResource(R.string.set_no_phones), quiet = true)
                    for (phone in view.phones) PhoneRow(phone)
                }
                if (view.browsers.isNotEmpty()) {
                    Section(stringResource(R.string.nat_dev_browsers)) {
                        for (browser in view.browsers) BrowserRow(browser, enabled = view.removing == null) { asking = browser.endpoint }
                    }
                }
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

/** A phone: its name (with "This phone" for the one in your hand), what it told, and what it must still allow. */
@Composable
private fun PhoneRow(phone: PhoneLine) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    // One element for a screen reader: the name, whether it is this phone, and how it stands.
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair)) {
        Text(phone.name, style = type.body, color = colors.text)
        if (phone.current) Text(stringResource(R.string.nat_dev_this_phone), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.link)
        Text(phone.details, style = type.meta, color = colors.muted)
        for (problem in phone.problems) Text(problem, style = type.meta, color = colors.danger)
    }
}

/** A browser: what it is, since when, and the button that takes it off the list. */
@Composable
private fun BrowserRow(browser: BrowserLine, enabled: Boolean, onRemove: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val remove = stringResource(R.string.set_remove)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair)) {
            Text(browser.name, style = type.body, color = colors.text)
            browser.since?.let { Text(it, style = type.meta, color = colors.muted) }
        }
        OutlinedButton(
            onClick = onRemove,
            enabled = enabled,
            shape = TickTheme.shapes.control,
            // "Remove, Firefox on Linux": which one, for who does not see the row above the button.
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = remove + ", " + browser.name },
        ) {
            Text(remove, style = type.label, color = if (enabled) colors.danger else colors.muted)
        }
    }
}

/** A block of the screen: its heading (when it has one) and, in a card, what belongs to it (as the blocks of Settings). */
@Composable
private fun Section(title: String?, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        if (title != null) {
            Text(title, style = TickTheme.type.label, fontWeight = FontWeight.Bold, color = colors.text, modifier = Modifier.padding(horizontal = sp.tight).semantics { heading() })
        }
        Column(
            modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(sp.block),
            verticalArrangement = Arrangement.spacedBy(sp.block),
            content = content,
        )
    }
}

/** The block in Settings that leads to the screen. */
@Composable
internal fun DevicesSettings() {
    val navigator = LocalNavigator.current
    DevicesSettingsContent { navigator.open(DevicesFeature.SCREEN) }
}

/** The block without its wiring. */
@Composable
internal fun DevicesSettingsContent(onOpen: () -> Unit) {
    val show = stringResource(R.string.nat_phone_open)
    // "Show, Devices": Settings has another button that says "Show", and a screen reader may reach this one first.
    val named = show + ", " + stringResource(R.string.set_devices)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_dev_note), quiet = true)
        OutlinedButton(onClick = onOpen, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = named }) {
            Text(show, style = TickTheme.type.label, color = TickTheme.colors.text)
        }
    }
}
