package nl.detussenpartij.tick.feature.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.ExplainDialog
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneAction
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneCheckRow
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.openAppSettings
import nl.detussenpartij.tick.openSettings
import java.time.Instant
import java.time.ZoneId

/**
 * What the screen shows, without where it comes from.
 *
 * @property host the Tick this phone is on, without `https://`.
 * @property user the name of the account, or null while the server has not said it yet.
 * @property checks what the phone must allow for the features that are on.
 * @property lastSync when the phone last had what the server has, as text; null: never.
 * @property waiting how many changes wait to be sent.
 * @property problem why the last round failed, as text; null: it went well.
 * @property playStore the Google Play build.
 * @property log the log of place alerts can be copied (place alerts are on).
 */
data class PhoneView(
    val host: String,
    val user: String?,
    val checks: List<PhoneCheckRow>,
    val lastSync: String?,
    val waiting: Int,
    val problem: String?,
    val versionName: String,
    val versionCode: Int,
    val playStore: Boolean,
    val log: Boolean,
)

/** The name of a line in the list of permissions, and for what Tick needs it. */
internal fun checkTexts(check: PhoneCheck): Pair<Int, Int> = when (check) {
    PhoneCheck.NOTIFICATIONS -> R.string.nat_phone_perm_notifications to R.string.nat_phone_perm_notifications_for
    PhoneCheck.EXACT_ALARMS -> R.string.nat_phone_perm_exact to R.string.nat_phone_perm_exact_for
    PhoneCheck.LOCATION -> R.string.nat_phone_perm_location to R.string.nat_phone_perm_location_for
    PhoneCheck.LOCATION_ALWAYS -> R.string.nat_phone_perm_always to R.string.nat_phone_perm_always_for
    PhoneCheck.ACTIVITY -> R.string.nat_phone_perm_activity to R.string.nat_phone_perm_activity_for
    PhoneCheck.CALENDAR -> R.string.nat_phone_perm_calendar to R.string.nat_phone_perm_calendar_for
    PhoneCheck.MICROPHONE -> R.string.nat_phone_perm_microphone to R.string.nat_phone_perm_microphone_for
    PhoneCheck.BATTERY -> R.string.nat_phone_perm_battery to R.string.nat_phone_perm_battery_for
}

/** Where a refused question leads: the hint for the app's page in the phone's settings. */
private fun settingsHint(check: PhoneCheck): Int = when (check) {
    PhoneCheck.LOCATION_ALWAYS -> R.string.nat_loc_settings_hint_background
    PhoneCheck.ACTIVITY -> R.string.nat_road_settings_hint
    PhoneCheck.CALENDAR -> R.string.nat_phonecal_settings_hint
    PhoneCheck.MICROPHONE -> R.string.nat_phone_mic_hint
    else -> R.string.nat_loc_settings_hint
}

/** The first permission the phone's question for [check] is about (for "may the app ask again"). */
private fun permissionOf(check: PhoneCheck): String? = when (check) {
    PhoneCheck.NOTIFICATIONS -> Manifest.permission.POST_NOTIFICATIONS
    PhoneCheck.LOCATION -> Manifest.permission.ACCESS_FINE_LOCATION
    PhoneCheck.LOCATION_ALWAYS -> Manifest.permission.ACCESS_BACKGROUND_LOCATION
    PhoneCheck.ACTIVITY -> Manifest.permission.ACTIVITY_RECOGNITION
    PhoneCheck.CALENDAR -> Manifest.permission.READ_CALENDAR
    PhoneCheck.MICROPHONE -> PhoneChecks.microphonePermission
    else -> null
}

/**
 * "Tick on this phone": which Tick and account, what the phone must still allow, how the sync stands, about the app,
 * and logging out. See [PhoneFeature].
 */
@Composable
internal fun PhoneScreen() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val repo = LocalRepository.current
    val features = LocalFeatures.current
    val scope = rememberCoroutineScope()
    val account by repo.account.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val userName by repo.userName.collectAsStateWithLifecycle(null)
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val enabled = features?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    var asked by rememberSaveable { mutableStateOf<PhoneCheck?>(null) }
    var explain by rememberSaveable { mutableStateOf<PhoneCheck?>(null) }
    var confirmLogout by rememberSaveable { mutableStateOf(false) }

    // Something may have changed in the phone's settings: look again, set the places when location was just given,
    // and tell the server how the phone stands (DeviceStatus only sends when that changed).
    fun changed() {
        val before = facts
        facts = PhoneChecks.read(context)
        if ("places" in enabled && PhoneChecks.gainedLocation(before, facts)) LegacyLocation.permissionsChanged(context)
        LegacyPhone.reportStatus()
    }

    LifecycleResumeEffect(Unit) {
        changed()
        onPauseOrDispose {}
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val check = asked
        asked = null
        changed()
        // Refused before: Android does not ask again, so the app's page in the phone's settings.
        val permission = check?.let(::permissionOf)
        if (check != null && permission != null && !PhoneChecks.ok(check, facts) && activity?.shouldShowRequestPermissionRationale(permission) == false) {
            context.openAppSettings(settingsHint(check))
        }
    }

    fun go(check: PhoneCheck) {
        when (val action = PhoneChecks.action(check, facts)) {
            is PhoneAction.Ask -> {
                asked = check
                ask.launch(action.permissions.toTypedArray())
            }
            is PhoneAction.Explain -> explain = if (action.background) PhoneCheck.LOCATION_ALWAYS else PhoneCheck.LOCATION
            PhoneAction.NotificationSettings -> context.openSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
            PhoneAction.ExactAlarmSettings -> {
                if (!context.openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))) {
                    context.openAppSettings(R.string.nat_loc_settings_hint)
                }
            }
            PhoneAction.Battery -> activity?.let { LegacyLocation.askBattery(it) }
        }
    }

    val language = LocalConfiguration.current.locales[0].language
    val view = PhoneView(
        host = (account as? AccountState.LoggedIn)?.base.orEmpty().substringAfter("://"),
        user = userName,
        checks = PhoneChecks.rows(enabled, BuildConfig.PLAY_STORE, facts),
        lastSync = sync.lastSync?.let { remember(zone, language) { TaskTimes(zone, language) }.full(Instant.ofEpochMilli(it)) },
        waiting = sync.waiting,
        problem = problem(context, sync),
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        playStore = BuildConfig.PLAY_STORE,
        log = "places" in enabled,
    )
    PhoneScreenContent(
        view = view,
        onAllow = ::go,
        onRefresh = { scope.launch { repo.refresh() } },
        onCopyLog = { LegacyLocation.copyLog(context) },
        onLogout = { confirmLogout = true },
    )

    explain?.let { check ->
        val background = check == PhoneCheck.LOCATION_ALWAYS
        ExplainDialog(
            title = stringResource(if (background) R.string.nat_loc_background_title else R.string.nat_pair_loc_title),
            text = stringResource(if (background) R.string.nat_loc_background_text else R.string.nat_pair_loc_text),
            confirm = stringResource(R.string.nat_pair_loc_ok),
            dismiss = stringResource(R.string.nat_pair_loc_later),
            onConfirm = {
                explain = null
                asked = check
                ask.launch(
                    if (background) arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            onDismiss = { explain = null },
        )
    }

    if (confirmLogout) {
        val colors = TickTheme.colors
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(stringResource(R.string.nat_logout_confirm), style = TickTheme.type.heading) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
                    Text(stringResource(R.string.nat_logout_note), style = TickTheme.type.body)
                    if (sync.waiting > 0) Text(stringResource(R.string.nat_logout_unsent, sync.waiting.toString()), style = TickTheme.type.body, color = colors.danger)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    scope.launch { repo.logout() }
                }) { Text(stringResource(R.string.ui_logout), color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(stringResource(R.string.dialog_cancel)) } },
            containerColor = colors.card,
        )
    }
}

/** Why the last round of the sync failed, in words; null when it went well. */
internal fun problem(context: Context, sync: SyncState): String? = when {
    sync.offline -> context.getString(R.string.nat_sync_failed, context.getString(R.string.nat_error_offline))
    sync.errorKey != null || sync.errorMessage != null -> context.getString(R.string.nat_sync_failed, sync.errorMessage ?: sync.errorKey.orEmpty())
    else -> null
}

/** The screen without its wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PhoneScreenContent(view: PhoneView, onAllow: (PhoneCheck) -> Unit, onRefresh: () -> Unit, onCopyLog: () -> Unit, onLogout: () -> Unit) {
    val sp = TickTheme.spacing
    val colors = TickTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.tight, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(sp.page),
    ) {
        Section(stringResource(R.string.set_account)) {
            BlockText(stringResource(R.string.nat_phone_linked))
            view.user?.let { Line(stringResource(R.string.nat_phone_user), it) }
            Line(stringResource(R.string.set_address), view.host)
        }

        Section(stringResource(R.string.nat_phone_perms_title)) {
            BlockText(stringResource(if (view.checks.all { it.ok }) R.string.nat_phone_perms_ok else R.string.nat_phone_perms_note), quiet = true)
            for (row in view.checks) CheckRow(row) { onAllow(row.check) }
        }

        Section(stringResource(R.string.nat_phone_sync_title)) {
            BlockText(if (view.lastSync != null) stringResource(R.string.nat_last_sync, view.lastSync) else stringResource(R.string.nat_never_synced))
            BlockText(
                when (view.waiting) {
                    0 -> stringResource(R.string.nat_phone_waiting_none)
                    1 -> stringResource(R.string.nat_phone_waiting_one)
                    else -> stringResource(R.string.nat_phone_waiting_many, view.waiting.toString())
                },
            )
            view.problem?.let { BlockText(it, live = true, color = colors.danger) }
            BlockButton(stringResource(R.string.nat_phone_refresh), onRefresh)
        }

        Section(stringResource(R.string.nat_about)) {
            BlockText(stringResource(R.string.nat_version, view.versionName, view.versionCode.toString()))
            BlockText(stringResource(if (view.playStore) R.string.nat_phone_build_play else R.string.nat_phone_build_general), quiet = true)
            if (view.log) {
                BlockText(stringResource(R.string.nat_phone_log_note), quiet = true)
                BlockButton(stringResource(R.string.nat_phone_log_copy), onCopyLog)
            }
        }

        Section(stringResource(R.string.ui_logout)) {
            BlockText(stringResource(R.string.nat_logout_note), quiet = true)
            OutlinedButton(onClick = onLogout, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.ui_logout), style = TickTheme.type.label, color = colors.danger)
            }
        }
    }
}

/** One thing the phone must allow: its name and what for, how it stands, and the button when it is not there yet. */
@Composable
private fun CheckRow(row: PhoneCheckRow, onAllow: () -> Unit) {
    val colors = TickTheme.colors
    val (name, why) = checkTexts(row.check)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(name), style = TickTheme.type.body, color = colors.text, modifier = Modifier.weight(1f))
            Text(
                text = stringResource(if (row.ok) R.string.nat_phone_perm_ok else R.string.nat_phone_perm_missing),
                style = TickTheme.type.label,
                fontWeight = FontWeight.SemiBold,
                color = if (row.ok) colors.muted else colors.danger,
            )
        }
        Text(stringResource(why), style = TickTheme.type.meta, color = colors.muted)
        if (!row.ok) {
            Spacer(Modifier.height(TickTheme.spacing.tight))
            BlockButton(stringResource(R.string.nat_phone_perm_allow), onAllow)
        }
    }
}

/** A block of the screen: its heading and, in a card, what belongs to it (as the blocks of Settings). */
@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        Text(
            text = title,
            style = TickTheme.type.label,
            fontWeight = FontWeight.Bold,
            color = colors.text,
            modifier = Modifier.padding(horizontal = sp.tight).semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(sp.block),
            verticalArrangement = Arrangement.spacedBy(sp.pad),
            content = content,
        )
    }
}

/** "Address   tick.example.com". The value wraps: an address must be readable to its end. */
@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.block)) {
        Text(label, style = TickTheme.type.label, color = TickTheme.colors.muted)
        Text(value, style = TickTheme.type.label, color = TickTheme.colors.text, modifier = Modifier.weight(1f))
    }
}

/**
 * The block on top of Settings that leads to the screen: one line on how the phone stands (how many permissions are
 * still missing) and the button.
 */
@Composable
internal fun PhoneSettings() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val features = LocalFeatures.current
    val enabled = features?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = PhoneChecks.read(context)
        onPauseOrDispose {}
    }
    PhoneSettingsContent(PhoneChecks.missing(PhoneChecks.rows(enabled, BuildConfig.PLAY_STORE, facts))) { navigator.open(LegacyPhone.SCREEN) }
}

/** The second line of the row in Settings: what the phone does not allow yet, or else what the screen is about. */
@Composable
internal fun phoneSubtitle(): String {
    val context = LocalContext.current
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = PhoneChecks.read(context)
        onPauseOrDispose {}
    }
    return when (val missing = PhoneChecks.missing(PhoneChecks.rows(enabled, BuildConfig.PLAY_STORE, facts))) {
        0 -> stringResource(R.string.nat_phone_settings_note)
        1 -> stringResource(R.string.nat_phone_missing_one)
        else -> stringResource(R.string.nat_phone_missing_many, missing.toString())
    }
}

/** The block without its wiring; [missing] is how many permissions the phone does not allow yet. */
@Composable
internal fun PhoneSettingsContent(missing: Int, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        when (missing) {
            0 -> BlockText(stringResource(R.string.nat_phone_settings_note), quiet = true)
            1 -> BlockText(stringResource(R.string.nat_phone_missing_one), live = true, color = TickTheme.colors.danger)
            else -> BlockText(stringResource(R.string.nat_phone_missing_many, missing.toString()), live = true, color = TickTheme.colors.danger)
        }
        BlockButton(stringResource(R.string.nat_phone_open), onOpen)
    }
}
