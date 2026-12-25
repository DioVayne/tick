package nl.detussenpartij.tick.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.Navigator
import nl.detussenpartij.tick.core.nav.TaskArg
import nl.detussenpartij.tick.core.notify.Notices
import java.net.URI
import java.net.URLDecoder

/**
 * What a tap on a notification asks the app to open: a task, and for the button "Another time" its reminder picker.
 */
data class OpenRequest(val taskId: String, val pickWhen: Boolean = false)

/**
 * Notifications open the app with the task they are about. The activity hands every intent it gets to [offer]; the
 * shell opens the task once someone is logged in and the task is on the phone ([OpenTask]). A task the phone does
 * not know (deleted meanwhile, another account) opens nothing: the list is where you land.
 */
object OpenRequests {
    /** The extra a place alert carries: the id of its task (`ActionReceiver.EXTRA_ID` of the copied classes). */
    const val EXTRA_PLACE_TASK = "id"

    private val waiting = MutableStateFlow<OpenRequest?>(null)

    /** The request that waits to be opened, or null. */
    val pending: StateFlow<OpenRequest?> = waiting

    /**
     * What these extras of an intent ask for, or null: `tick.open.task` (with `tick.open.when`) of a reminder or a
     * push notification, the `task` in the server's own target `tick.open.url` (`/?task=<id>&geo=1`), or the `id` of
     * a place alert.
     */
    fun parse(task: String?, pickWhen: Boolean, url: String?, placeTask: String?): OpenRequest? {
        val id = task?.takeIf { it.isNotBlank() } ?: taskOf(url) ?: placeTask?.takeIf { it.isNotBlank() } ?: return null
        return OpenRequest(id, pickWhen && !task.isNullOrBlank())
    }

    fun parse(intent: Intent?): OpenRequest? {
        val extras = intent?.extras ?: return null
        return parse(
            task = extras.getString(Notices.EXTRA_TASK),
            pickWhen = extras.getBoolean(Notices.EXTRA_WHEN, false),
            url = extras.getString(Notices.EXTRA_URL),
            placeTask = extras.getString(EXTRA_PLACE_TASK),
        )
    }

    /** The intent the activity was started with, or got while it was open. */
    fun offer(intent: Intent?) {
        parse(intent)?.let { waiting.value = it }
    }

    /** [request] was handled (opened, or its task is not there). */
    fun done(request: OpenRequest) {
        waiting.compareAndSet(request, null)
    }

    /** The `task` of the query of a server target such as `/?task=<id>&geo=1`. */
    private fun taskOf(url: String?): String? = try {
        URI(url.orEmpty()).rawQuery?.split('&')?.firstOrNull { it.startsWith("task=") }?.removePrefix("task=")?.let { URLDecoder.decode(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

/**
 * Opens the task a notification asked for, on top of where the app is. The shell draws this, so it only runs when
 * someone is logged in; the task is read from the phone's own data, which is there as soon as the database is.
 */
@Composable
fun OpenTask(nav: Navigator, canOpen: Boolean) {
    val repo = LocalRepository.current
    val request by OpenRequests.pending.collectAsState()
    LaunchedEffect(request, canOpen) {
        val ask = request ?: return@LaunchedEffect
        if (!canOpen) return@LaunchedEffect
        val task = repo.task(ask.taskId)
        OpenRequests.done(ask)
        if (task != null && !task.deleted) nav.open(Dest.TASK, TaskArg(task.id, pickWhen = ask.pickWhen && !task.done).arg)
    }
}
