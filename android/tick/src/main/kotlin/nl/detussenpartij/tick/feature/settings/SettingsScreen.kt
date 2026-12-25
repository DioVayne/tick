package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.LocalLookStore
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.core.sync.AsideChange
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import java.time.Instant
import java.time.ZoneId

/**
 * Settings. Changes the server did not take stand on top while there are any (the mark in the top bar leads here);
 * then the account, the theme (applied at once, kept on the phone), a switch per feature the user may turn off, the
 * block of every feature that has one, and about the app. The language follows the phone.
 */
@Composable
internal fun SettingsScreen() {
    val sp = TickTheme.spacing
    val colors = TickTheme.colors
    val type = TickTheme.type
    val repo = LocalRepository.current
    val look = LocalLookStore.current
    val features = LocalFeatures.current
    val scope = rememberCoroutineScope()
    val account by repo.account.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val userName by repo.userName.collectAsStateWithLifecycle(null)
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val mode by look.mode.collectAsState()
    var confirmLogout by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.tight, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(sp.page),
    ) {
        if (sync.aside.isNotEmpty()) {
            Section(stringResource(R.string.nat_aside_title), danger = true) {
                Text(stringResource(R.string.nat_aside_note), style = type.meta, color = colors.muted)
                for (change in sync.aside) {
                    AsideRow(change, onRetry = { scope.launch { repo.retryAside(change.seq) } }, onDrop = { scope.launch { repo.dropAside(change.seq) } })
                }
            }
        }

        Section(stringResource(R.string.set_account)) {
            userName?.let { Text(it, style = type.body, color = colors.text) }
            val base = (account as? AccountState.LoggedIn)?.base.orEmpty()
            Line(stringResource(R.string.set_address), base.substringAfter("://"))
            OutlinedButton(onClick = { confirmLogout = true }, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.ui_logout), style = type.label, color = colors.danger)
            }
        }

        Section(stringResource(R.string.set_display)) {
            Text(stringResource(R.string.set_theme), style = type.label, color = colors.muted)
            val themes = listOf(ThemeMode.Auto to R.string.set_theme_auto, ThemeMode.Light to R.string.set_theme_light, ThemeMode.Dark to R.string.set_theme_dark)
            // Next to each other; under each other when the phone's text is set so large that the words would be cut off.
            if (LocalDensity.current.fontScale > 1.3f) {
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                    for ((theme, name) in themes) Choice(stringResource(name), mode == theme, Modifier.fillMaxWidth()) { look.setMode(theme) }
                }
            } else {
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
                    for ((theme, name) in themes) Choice(stringResource(name), mode == theme, Modifier.weight(1f)) { look.setMode(theme) }
                }
            }
        }

        if (features != null) {
            val enabled by features.enabledFlow.collectAsState()
            val switchable = remember(enabled) { features.switchable() }
            if (switchable.isNotEmpty()) {
                Section(stringResource(R.string.nat_features)) {
                    for (feature in switchable) {
                        FeatureSwitch(feature, on = feature in enabled, onChange = { features.context.user.set(feature.id, it) })
                    }
                }
            }
            val blocks = remember(enabled) { enabled.mapNotNull { it.settingsSection }.sortedBy { it.order } }
            for (block in blocks) Section(block.title()) { block.content() }
        }

        Section(stringResource(R.string.nat_about)) {
            Text(stringResource(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()), style = type.label, color = colors.text)
            val first = StartTimer.toFirstFrameMs
            val full = StartTimer.toFullyDrawnMs
            if (first != null && full != null) {
                Text(stringResource(R.string.nat_start_times, first.toString(), full.toString()), style = type.meta, color = colors.muted)
            }
            val language = LocalConfiguration.current.locales[0].language
            val last = sync.lastSync?.let { remember(zone, language) { TaskTimes(zone, language) }.full(Instant.ofEpochMilli(it)) }
            Text(
                text = if (last != null) stringResource(R.string.nat_last_sync, last) else stringResource(R.string.nat_never_synced),
                style = type.meta,
                color = colors.muted,
            )
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(stringResource(R.string.nat_logout_confirm), style = type.heading) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(sp.pad)) {
                    Text(stringResource(R.string.nat_logout_note), style = type.body)
                    if (sync.waiting > 0) Text(stringResource(R.string.nat_logout_unsent, sync.waiting.toString()), style = type.body, color = colors.danger)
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

/** A block of Settings: its heading and, in a card, what belongs to it. */
@Composable
private fun Section(title: String, danger: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        Text(
            text = title,
            style = TickTheme.type.label,
            fontWeight = FontWeight.Bold,
            color = if (danger) colors.danger else colors.text,
            modifier = Modifier.padding(horizontal = sp.tight).semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(sp.block),
            verticalArrangement = Arrangement.spacedBy(sp.pad),
            content = content,
        )
    }
}

/** "Address   tick.example.com". */
@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.block)) {
        Text(label, style = TickTheme.type.label, color = TickTheme.colors.muted)
        Text(value, style = TickTheme.type.label, color = TickTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** One of a few choices next to each other; the chosen one is filled. */
@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Text(
        text = label,
        style = TickTheme.type.label,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) colors.accentText else colors.text,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(TickTheme.shapes.control)
            .background(if (selected) colors.accent else colors.sel)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = TickTheme.spacing.pad, vertical = 14.dp),
    )
}

/**
 * The switch of a feature. Its name is its own (`Feature.name`), else that of its first screen, else that of its block
 * in Settings; a feature without any of these shows its id.
 */
@Composable
private fun FeatureSwitch(feature: Feature, on: Boolean, onChange: (Boolean) -> Unit) {
    val name = feature.name?.invoke()
        ?: remember(feature) { feature.destinations().firstOrNull() }?.label?.invoke()
        ?: feature.settingsSection?.title?.invoke()
        ?: feature.id
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = TickTheme.type.body, color = TickTheme.colors.text, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}

/** A change the server did not take: which task, why, and the two ways out. */
@Composable
private fun AsideRow(change: AsideChange, onRetry: () -> Unit, onDrop: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val known = SettingsText.known(change.errorKey)
    val reason = if (known != null) stringResource(known) else SettingsText.reason(change)
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair)) {
        if (change.title.isNotBlank()) Text(change.title, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.store_change_refused, reason), style = type.meta, color = colors.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.render_retry), color = colors.link) }
            TextButton(onClick = onDrop, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.nat_aside_drop), color = colors.danger) }
        }
    }
}
