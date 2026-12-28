package nl.detussenpartij.tick.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.TaskArg
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.logic.UrlText
import java.net.URI

/**
 * A screen something outside the app asked it to show.
 *
 * @property view the screen with tasks to bring up (the widget's title or one of its rows), or null.
 * @property screen the id of another screen to open on top (the app shortcut "Phone settings": [Dest.SETTINGS]), or null.
 * @property task the id of the task that was tapped, or null; it opens through its own [TaskRequest].
 * @property arg what [screen] is opened with, or null (Settings: the id of the block to show).
 */
data class OpenRequest(val view: TaskView? = null, val screen: String? = null, val task: String? = null, val arg: String? = null)

/**
 * A task something outside the app asked it to open (a notification, a row of the widget), and for the button
 * "Another time" of a reminder its reminder picker.
 */
data class TaskRequest(val taskId: String, val pickWhen: Boolean = false)

/**
 * The launcher activity's intent extras that name a place in the app, and what they ask of the shell (the extras
 * themselves are in [Notices]):
 *
 * - [Notices.EXTRA_LIST] (`tick.open.list`): the screen to show, as the widget names its view: a list name, `@today`
 *   for Today, an empty text for all tasks.
 * - [Notices.EXTRA_SCREEN] (`tick.open.screen`): the id of a screen to open on top (`settings`), with
 *   [EXTRA_ARG] (`tick.open.arg`) what to open it with: the block of Settings a link of the web app names
 *   ([TickLinks], through [LinkActivity]).
 * - [Notices.EXTRA_TASK] (`tick.open.task`, with [Notices.EXTRA_WHEN]) of a reminder, a push notification or a widget
 *   row; the `task` in the server's own target [Notices.EXTRA_URL] (`/?task=<id>&geo=1`); or the `id` of a place alert
 *   ([EXTRA_PLACE_TASK]): the task to open on top.
 *
 * The activity hands its intent to [accept] in `onCreate` (a fresh start only) and `onNewIntent`; the shell follows
 * [request] and [task] with [OpenRequestEffect]: first the screen, then the task on top of it, once someone is logged
 * in. A task the phone does not know (deleted meanwhile, another account) opens nothing: the list is where you land.
 *
 * **Any app on the phone can start the launcher activity with these extras**, so nothing in them is trusted: a screen
 * only from [SCREENS] with an argument it lists (never the login, whose argument is the address the password goes to),
 * a list name and an id only as long as the server lets them be. Anything else asks nothing, and the app stays where it
 * was. A new way in from outside the app starts with a line in [SCREENS] and in `OpenRequestsTest`.
 */
object OpenRequests {
    /** The widget's own name for Today (`WidgetFilter.TODAY`). */
    const val TODAY = "@today"

    /** What the screen of [Notices.EXTRA_SCREEN] is opened with. */
    const val EXTRA_ARG = "tick.open.arg"

    /** The extra a place alert carries: the id of its task (`ActionReceiver.EXTRA_ID` of the copied classes). */
    const val EXTRA_PLACE_TASK = "id"

    /**
     * The screens [Notices.EXTRA_SCREEN] may name, each with the arguments ([EXTRA_ARG]) it may be opened with (null:
     * none). Who asks for them: the app shortcut "Phone settings" and `tick://settings` ([TickLinks.PHONE]),
     * `tick://settings?show=phonecal`, and shortcuts pinned with the first versions of this app (Settings). The two
     * screens with invitations are reached only by the server's own target ([inviteScreen]), without an argument.
     */
    val SCREENS: Map<String, Set<String?>> = mapOf(
        TickLinks.PHONE to setOf(null),
        Dest.SETTINGS to setOf(null, TickLinks.PHONECAL),
    )

    /** The longest list name the server takes (`MAX_LIST` in src/index.ts). */
    const val MAX_LIST = 100

    /** Longer than any id of a task (a UUID, 36). */
    const val MAX_ID = 100

    /** Longer than any target the server sends (`/?task=<id>&geo=1`). */
    const val MAX_URL = 2_000

    private val pending = MutableStateFlow<OpenRequest?>(null)
    private val waiting = MutableStateFlow<TaskRequest?>(null)

    /** The screen request that waits for the shell, or null. */
    val request: StateFlow<OpenRequest?> = pending

    /** The task that waits to be opened, or null. */
    val task: StateFlow<TaskRequest?> = waiting

    /**
     * Takes what [intent] asks, if anything. The list and screen extras are taken out, so the same intent (a rotation,
     * the app coming back from the background) does not navigate twice. An intent Android replays from the list of
     * recent apps asks nothing: its tap was answered when it was new.
     */
    fun accept(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        try {
            if (BuildConfig.SWITCHED) fromOldApp(intent)
            take(intent)
        } catch (_: RuntimeException) {
            // Extras another app filled with something that cannot be read here: a plain start.
        }
    }

    /**
     * What a widget or a notification of the app before this one still asks, until it is drawn again: the address of the
     * web app with `task` or `list` in it (`StartUrl.java` there). Only those two are read, as the extras they are now;
     * the address itself is not used.
     */
    internal fun fromOldApp(intent: Intent) {
        val url = intent.dataString?.takeIf { it.startsWith("http") } ?: return
        val asked = short(url).substringBefore('#').substringAfter('?', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        if (asked["app"] != "android") return
        intent.data = null
        asked["task"]?.let(UrlText::decode)?.let { intent.putExtra(Notices.EXTRA_TASK, it) }
        asked["list"]?.let(UrlText::decode)?.let { intent.putExtra(Notices.EXTRA_LIST, it) }
    }

    private fun take(intent: Intent) {
        parse(intent)?.let { waiting.value = it }
        val asked = read(intent) ?: return
        intent.removeExtra(Notices.EXTRA_LIST)
        intent.removeExtra(Notices.EXTRA_SCREEN)
        intent.removeExtra(EXTRA_ARG)
        if (inviteScreen(intent.getStringExtra(Notices.EXTRA_URL)) != null) intent.removeExtra(Notices.EXTRA_URL)
        pending.value = asked
    }

    /**
     * The screen [intent] asks for, or null when it names no list and no screen (a plain start, a notification), or
     * one that may not be opened from outside the app.
     */
    fun read(intent: Intent?): OpenRequest? {
        if (intent == null) return null
        val named = intent.getStringExtra(Notices.EXTRA_SCREEN)?.takeIf { it.isNotBlank() }
        val arg = intent.getStringExtra(EXTRA_ARG)?.takeIf { it.isNotBlank() }
        val view = intent.getStringExtra(Notices.EXTRA_LIST)?.let { view(it) ?: return null }
        if (named != null && !mayOpen(named, arg)) return null
        val screen = named ?: inviteScreen(intent.getStringExtra(Notices.EXTRA_URL))
        if (view == null && screen == null) return null
        return OpenRequest(view, screen, id(intent.getStringExtra(Notices.EXTRA_TASK)), arg.takeIf { named != null })
    }

    /** May an intent open [screen] with [arg]? Only what [SCREENS] lists. */
    private fun mayOpen(screen: String, arg: String?): Boolean = SCREENS[screen]?.contains(arg) == true

    /** The view a widget means with [list], or null when that cannot be the name of a list. */
    fun view(list: String): TaskView? = when {
        list.isBlank() -> TaskView.All
        list == TODAY -> TaskView.Today
        else -> list.trim().takeIf { it.length <= MAX_LIST }?.let(TaskView::OneList)
    }

    /** [text] as the id of a task, or null when it cannot be one. */
    private fun id(text: String?): String? = text?.takeIf { it.isNotBlank() && it.length <= MAX_ID && it.none(Char::isISOControl) }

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

    /** The shell did what [asked] wanted. */
    fun done(asked: OpenRequest) {
        pending.compareAndSet(asked, null)
    }

    /**
     * The task these extras of an intent ask for, or null: `tick.open.task` (with `tick.open.when`) of a reminder or a
     * push notification, the `task` in the server's own target `tick.open.url` (`/?task=<id>&geo=1`), or the `id` of
     * a place alert.
     */
    fun parse(task: String?, pickWhen: Boolean, url: String?, placeTask: String?): TaskRequest? {
        val id = if (!task.isNullOrBlank()) id(task) else id(taskOf(url)) ?: id(placeTask)
        if (id == null) return null
        return TaskRequest(id, pickWhen && !task.isNullOrBlank())
    }

    fun parse(intent: Intent?): TaskRequest? {
        val extras = intent?.extras ?: return null
        return parse(
            task = extras.getString(Notices.EXTRA_TASK),
            pickWhen = extras.getBoolean(Notices.EXTRA_WHEN, false),
            url = extras.getString(Notices.EXTRA_URL),
            placeTask = extras.getString(EXTRA_PLACE_TASK),
        )
    }

    /** [request] was handled (opened, or its task is not there). */
    fun opened(request: TaskRequest) {
        waiting.compareAndSet(request, null)
    }

    /**
     * The screen with invitations a server target is about, or null: `/?share=<id>` is a task someone wants to share
     * with you ([Dest.SHARE_INVITES]), `/?listInvite=<id>` a list ([Dest.LIST_INVITES]). The screen fetches what waits.
     */
    fun inviteScreen(url: String?): String? = try {
        val keys = URI(short(url)).rawQuery?.split('&')?.map { it.substringBefore('=') }.orEmpty()
        when {
            "share" in keys -> Dest.SHARE_INVITES
            "listInvite" in keys -> Dest.LIST_INVITES
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    /** [url], or nothing when it is too long to be a target of the server. */
    private fun short(url: String?): String = url?.takeIf { it.length <= MAX_URL }.orEmpty()

    /** The `task` of the query of a server target such as `/?task=<id>&geo=1`. */
    private fun taskOf(url: String?): String? = try {
        URI(short(url)).rawQuery?.split('&')?.firstOrNull { it.startsWith("task=") }?.removePrefix("task=")?.let(UrlText::decode)?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

/** What a link of the web app asks of the app ([TickLinks]). */
sealed interface TickLink {
    /** Show the screen [screen], opened with [arg] (Settings: the id of a block). */
    data class Open(val screen: String, val arg: String? = null) : TickLink

    /** Refresh now, with nothing on the screen. [task] and [since]: the task the web app just changed and when it was changed before that. */
    data class Sync(val task: String? = null, val since: String? = null) : TickLink

    /** The pairing link: `PairActivity` handles it (and reads it itself, with `PairLink`). */
    data object Pair : TickLink
}

/**
 * The links with which the web app opens the app, the same three the current app answers (its manifest):
 *
 * | Link | What it does there | Here |
 * |---|---|---|
 * | `tick://settings` | "Tick on this phone" (`MainActivity`) | the screen "What the phone must allow" |
 * | `tick://settings?show=phonecal` | that screen, at "Calendars on this phone" | Settings, the block "Calendars on this phone" |
 * | `tick://sync?task=…&since=…` | refresh at once, nothing shown (`SyncActivity`) | the same ([LinkActivity]) |
 * | `tick://pair?code=…&base=…&nonce=…` | pair this phone (`PairActivity`) | `PairActivity`, which has no filter yet |
 *
 * Reading a link is pure, so it can be tested without a phone.
 */
object TickLinks {
    /** The screen "What the phone must allow" (`LegacyPhone.SCREEN`). */
    const val PHONE = "phone"

    /** The block "Calendars on this phone" of Settings (the id of the feature `phonecal`). */
    const val PHONECAL = "phonecal"

    /**
     * What [link] asks, or null: not a link of the scheme [scheme] (`tick`, or `tick-next` while this app lives next
     * to the current one), or one this app does not know.
     */
    fun read(link: String?, scheme: String): TickLink? {
        val uri = try {
            URI(link.orEmpty())
        } catch (_: Exception) {
            return null
        }
        if (!uri.scheme.equals(scheme, ignoreCase = true)) return null
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate { part ->
            part.substringBefore('=') to (UrlText.decode(part.substringAfter('=', "")) ?: return null)
        }
        return when (uri.host?.lowercase()) {
            "settings" -> if (query["show"] == PHONECAL) TickLink.Open(Dest.SETTINGS, PHONECAL) else TickLink.Open(PHONE)
            "sync" -> TickLink.Sync(query["task"]?.takeIf { it.isNotBlank() }, query["since"]?.takeIf { it.isNotBlank() })
            "pair" -> TickLink.Pair
            else -> null
        }
    }
}

/**
 * Brings the stack to what was asked from outside the app ([OpenRequests]); one line in the shell, which only draws
 * this when someone is logged in. First the screen (the widget's list, a shortcut's screen), then the task on top of
 * it; the task is read from the phone's own data, which is there as soon as the database is. [openTask] opens it: on
 * top, or in the third column in the place of the one that is open there.
 */
@Composable
fun OpenRequestEffect(backStack: BackStack, openTask: (String) -> Unit = { backStack.open(Dest.TASK, it) }, has: (String) -> Boolean) {
    val repo = LocalRepository.current
    val asked by OpenRequests.request.collectAsState()
    val wanted by OpenRequests.task.collectAsState()
    val canOpen = has(Dest.TASK)
    val open by rememberUpdatedState(openTask)
    LaunchedEffect(asked, wanted, canOpen) {
        asked?.let { request ->
            val (main, top) = OpenRequests.route(request, has)
            if (main != null) backStack.switchTo(main)
            if (top != null) backStack.open(top, request.arg)
            OpenRequests.done(request)
        }
        val ask = wanted ?: return@LaunchedEffect
        if (!canOpen) return@LaunchedEffect
        val task = repo.task(ask.taskId)
        OpenRequests.opened(ask)
        if (task != null && !task.deleted) open(TaskArg(task.id, pickWhen = ask.pickWhen && !task.done).arg)
    }
}
