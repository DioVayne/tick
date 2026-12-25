package nl.detussenpartij.tick.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * What something outside the app asked it to show.
 *
 * @property view the screen with tasks to bring up (the widget's title or one of its rows), or null.
 * @property screen the id of another screen to open on top (the app shortcut "Phone settings": [Dest.SETTINGS]), or null.
 * @property task the id of the task that was tapped, or null. Nothing opens a single task yet: the shell only brings
 *   up [view], where the task is; the detail panel takes it from here when it exists.
 */
data class OpenRequest(val view: TaskView? = null, val screen: String? = null, val task: String? = null)

/**
 * The launcher activity's intent extras that name a place in the app, and the request they make of the shell
 * (milestone 4A: the home-screen widget and the app shortcuts; the extras themselves are in [Notices]):
 *
 * - [Notices.EXTRA_LIST] (`tick.open.list`): the screen to show, as the widget names its view: a list name, `@today`
 *   for Today, an empty text for all tasks.
 * - [Notices.EXTRA_SCREEN] (`tick.open.screen`): the id of a screen to open on top (`settings`).
 * - [Notices.EXTRA_TASK] (`tick.open.task`): the task that was tapped. It is passed on in [OpenRequest.task] and also
 *   left in the intent; the list and screen extras are taken out, so the same intent (a rotation, the app coming back
 *   from the background) does not navigate twice.
 *
 * The activity hands its intent to [accept] in `onCreate` (a fresh start only) and `onNewIntent`; the shell follows
 * [request] with [OpenRequestEffect].
 */
object OpenRequests {
    /** The widget's own name for Today (`WidgetFilter.TODAY`). */
    const val TODAY = "@today"

    private val pending = MutableStateFlow<OpenRequest?>(null)

    /** The request that waits for the shell, or null. */
    val request: StateFlow<OpenRequest?> = pending

    /** Takes what [intent] asks, if anything. */
    fun accept(intent: Intent?) {
        val asked = read(intent) ?: return
        intent?.removeExtra(Notices.EXTRA_LIST)
        intent?.removeExtra(Notices.EXTRA_SCREEN)
        pending.value = asked
    }

    /** What [intent] asks, or null when it names no list and no screen (a plain start, a notification). */
    fun read(intent: Intent?): OpenRequest? {
        val list = intent?.getStringExtra(Notices.EXTRA_LIST)
        val screen = intent?.getStringExtra(Notices.EXTRA_SCREEN)?.takeIf { it.isNotBlank() }
        if (list == null && screen == null) return null
        return OpenRequest(list?.let(::view), screen, intent?.getStringExtra(Notices.EXTRA_TASK)?.takeIf { it.isNotBlank() })
    }

    /** The view a widget means with [list]. */
    fun view(list: String): TaskView = when {
        list.isBlank() -> TaskView.All
        list == TODAY -> TaskView.Today
        else -> TaskView.OneList(list.trim())
    }

    /**
     * Where [asked] takes the stack: the main screen to switch to and the screen to open on top, each only when it
     * exists ([has]: is this screen id there; a feature can be off). Today switched off falls back to all tasks.
     */
    fun route(asked: OpenRequest, has: (String) -> Boolean): Pair<Screen.Destination?, String?> {
        val main = asked.view?.let { view ->
            ShellNav.screen(view).takeIf { has(it.id) } ?: ShellNav.screen(TaskView.All).takeIf { view == TaskView.Today && has(it.id) }
        }
        return main to asked.screen?.takeIf(has)
    }

    /** The shell did what was asked. */
    fun done(asked: OpenRequest) {
        pending.compareAndSet(asked, null)
    }
}

/** Brings the stack to what was asked from outside the app ([OpenRequests]); one line in the shell. */
@Composable
fun OpenRequestEffect(backStack: BackStack, has: (String) -> Boolean) {
    val asked by OpenRequests.request.collectAsState()
    LaunchedEffect(asked) {
        val request = asked ?: return@LaunchedEffect
        val (main, top) = OpenRequests.route(request, has)
        if (main != null) backStack.switchTo(main)
        if (top != null) backStack.open(top)
        OpenRequests.done(request)
    }
}
