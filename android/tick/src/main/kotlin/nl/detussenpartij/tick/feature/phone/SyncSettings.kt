package nl.detussenpartij.tick.feature.phone

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.why

/**
 * Refreshing, a page under "This phone" in Settings: when the phone last had what the Tick has, how many changes
 * still wait to be sent, why it did not work the last time, and a button that does it now.
 */
@Composable
internal fun SyncSettings() {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    SyncSettingsContent(lastSync(sync), sync.waiting, problem(context, sync)) { scope.launch { repo.refresh() } }
}

/** When the last round went well, as text; null: never. */
@Composable
private fun lastSync(sync: SyncState): String? {
    val zone by LocalRepository.current.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val language = LocalConfiguration.current.locales[0].language
    val times = remember(zone, language) { TaskTimes(zone, language) }
    return sync.lastSync?.let { times.full(Instant.ofEpochMilli(it)) }
}

/** The second line of its row: what went wrong, what still waits, or else when it was. */
@Composable
internal fun syncSubtitle(): String {
    val context = LocalContext.current
    val sync by LocalRepository.current.syncState.collectAsStateWithLifecycle(SyncState())
    return problem(context, sync) ?: if (sync.waiting > 0) waitingText(sync.waiting) else lastText(lastSync(sync))
}

@Composable
private fun lastText(last: String?): String = if (last != null) stringResource(R.string.nat_last_sync, last) else stringResource(R.string.nat_never_synced)

@Composable
private fun waitingText(waiting: Int): String = when (waiting) {
    0 -> stringResource(R.string.nat_phone_waiting_none)
    1 -> stringResource(R.string.nat_phone_waiting_one)
    else -> stringResource(R.string.nat_phone_waiting_many, waiting.toString())
}

/** Why the last round of the sync failed, in words; null when it went well. */
internal fun problem(context: Context, sync: SyncState): String? = when {
    sync.offline -> context.getString(R.string.nat_sync_failed, context.getString(R.string.nat_error_offline))
    sync.errorKey != null || sync.errorMessage != null -> context.getString(R.string.nat_sync_failed, context.why(sync.error) ?: context.getString(R.string.nat_error_server, "").trim())
    else -> null
}

/** The page without its wiring: drawn from what it is given, so a test or a screenshot can show every state. */
@Composable
internal fun SyncSettingsContent(lastSync: String?, waiting: Int, problem: String?, onRefresh: () -> Unit) {
    BlockText(lastText(lastSync))
    BlockText(waitingText(waiting))
    problem?.let { BlockText(it, live = true, color = TickTheme.colors.danger) }
    BlockButton(stringResource(R.string.nat_phone_refresh), onRefresh)
}
