package nl.detussenpartij.tick.core.agenda

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.logic.WeekGrid
import java.time.Instant

private const val MINUTE_MS = 60_000L

/**
 * Says in which appointment a moment falls: "during Dentist", or null (`duringNote` in public/steps.js). From what the
 * phone has of the linked calendars.
 */
@Composable
internal fun rememberDuring(): (Instant) -> String? {
    val repo = LocalRepository.current
    val texts = LocalAgendaTexts.current
    val resources = LocalResources.current
    val events by remember(repo) { AgendaData.calendar(repo).map { it.events }.distinctUntilChanged() }.collectAsStateWithLifecycle(null)
    return remember(events, texts, resources) {
        { at -> WeekGrid.busyAt(at.toEpochMilli(), events, MINUTE_MS)?.let { resources.getString(texts.during, it.title.ifEmpty { resources.getString(texts.noTitle) }) } }
    }
}
