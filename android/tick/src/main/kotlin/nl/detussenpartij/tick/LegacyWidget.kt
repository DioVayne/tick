package nl.detussenpartij.tick

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncState
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The door between the features `widget` and `quickadd` and the classes copied from the old app (`src/main/java`:
 * TaskWidgetProvider, TaskListService, WidgetRows, QuickAddActivity, …; see [LegacyInvariants]).
 *
 * When the widgets are drawn again (the old app did this from `Sync.refresh`, `MainActivity.setUp` and its own
 * receivers):
 * - **the data changed on the phone** (a tick in the app, a task added, the sync brought something, the connection
 *   went): [watch] follows the open tasks and the state of the sync and redraws a moment after the last change
 *   ([DEBOUNCE_MS]); it starts with the feature, and in a process the widget itself started (its receiver, its list);
 * - **a round of the sync ended** ([install], `SyncHooks.afterSync`), also in a process without a screen (the
 *   15-minute job, a geofence);
 * - **the widget's own alarm**, every five minutes while the phone is awake (TaskWidgetProvider), which also syncs;
 * - **a restart of the phone or an update of the app** (BootReceiver → `TaskWidgetProvider.repair`);
 * - **the refresh button**, which syncs first.
 *
 * Whether the widget is on is asked from the user's switch itself ([Features]), like place alerts: the widget's
 * receiver and list run in processes where the registry of features starts nothing.
 */
object LegacyWidget {
    private const val TAG = "Tick"

    /** How long after the last change of the data the widgets are drawn again. */
    const val DEBOUNCE_MS = 400L

    /** What [watch] follows. */
    class Source(
        val tasks: Flow<List<Task>>,
        val state: Flow<SyncState>,
        val account: Flow<AccountState>,
        val scope: CoroutineScope,
        val lists: Flow<List<TaskList>> = flowOf(emptyList()),
    )

    /** Where [watch] gets the data layer; a test puts its own in. */
    @Volatile var source: (Context) -> Source = { context ->
        TickCore.get(context).let { Source(it.repository.openTasks, it.repository.syncState, it.repository.account, it.scope, it.repository.lists) }
    }

    /** How long [watch] waits after the last change; a test makes it short. */
    @Volatile var debounceMs: Long = DEBOUNCE_MS

    /** Draws every widget again; a test counts the calls. */
    @Volatile var redraw: (Context) -> Unit = { TaskWidgetProvider.updateAll(it) }

    /** One thread for what a feature starts or stops (the system is asked about widgets and shortcuts). */
    @Volatile var worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "tick-widget").apply { isDaemon = true } }

    /** Where a feature's `start` and `stop` get the application from; see `LegacyLocation.application`. */
    @Volatile var application: () -> Context? = { TickCore.peek()?.context }

    private val installed = AtomicBoolean()
    private val lock = Any()
    private var watching: Job? = null

    private fun background(what: String, work: (Context) -> Unit) {
        val app = application() ?: return
        // For the login of the moment it is asked: work that waits here does nothing any more once that login is over.
        worker.execute(
            LegacyTasks.pin(app) {
                try {
                    work(app)
                } catch (t: Throwable) {
                    Log.w(TAG, "$what mislukt", t)
                }
            },
        )
    }

    /** Is the feature `widget` on (the user's switch)? */
    @JvmStatic
    fun on(context: Context): Boolean = Features.on(context, Features.WIDGET)

    /** The widgets of this app on the home screen. */
    fun widgetIds(context: Context): IntArray = try {
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, TaskWidgetProvider::class.java))
    } catch (e: RuntimeException) {
        IntArray(0)
    }

    // ---------- when the widgets are drawn again ----------

    /**
     * Hangs the widget on the data layer. Called when the app's list of features is made (the `init` of the feature),
     * so in every start of the process. Safe to call more than once.
     */
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        SyncHooks.afterSync += { context, round ->
            if (on(context)) {
                // For the refresh button's description (TaskWidgetProvider draws on the main thread and reads no database).
                if (round.result == SyncResult.Ok && round.parts.tasks) Prefs.setLastSync(context, System.currentTimeMillis())
                follow(context)
                if (round.result == SyncResult.Ok && round.parts.tasks && !round.parts.lists && missesLists(context)) LegacyTasks.of(context).fetchLists()
                redraw(context)
                watch(context)
            }
        }
        // The account's data is gone (Prefs.wipeAccountData took what was just ticked): the widgets say "log in".
        // On a thread of its own: the logging out does not wait for the home screen.
        SyncHooks.accountWiped += { context -> worker.execute { redraw(context) } }
        // Android ended the process after a tap in the widget: what was still to follow.
        Aftermath.resume += WidgetAfter::afterwards
    }

    /** What the widget shows besides the tasks: a change of this draws it again. Not the moment of the last sync (that round's own hook draws). */
    private data class Shown(val tasks: List<Task>, val lists: Map<String, String?>, val paired: Boolean, val offline: Boolean, val error: String?, val waiting: Int, val refused: Int)

    /**
     * Follows the data layer from now on, as long as the process lives: the widgets are drawn again [DEBOUNCE_MS]
     * after the open tasks or the state of the sync last changed. Does nothing when it already runs, when the feature
     * is off or when there is no widget on the home screen. Returns at once.
     *
     * The first drawing comes [DEBOUNCE_MS] after the watching began, with what the phone has then. The following
     * starts on another thread, so "what the widget was last drawn from" is not known here; drawing once more costs
     * little (once in the life of the process), and a change that fell just before the following began is not missed.
     */
    @JvmStatic
    fun watch(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            if (watching?.isActive == true) return
            if (!on(app) || widgetIds(app).isEmpty()) return
            val from = try {
                source(app)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Widget kan de gegevenslaag niet volgen", e)
                return
            }
            watching = from.scope.launch {
                combine(from.tasks, from.state, from.account, from.lists) { tasks, state, account, lists ->
                    Shown(tasks, lists.associate { it.name to it.id }, account is AccountState.LoggedIn, state.offline, state.errorKey, state.waiting, state.aside.size)
                }
                    .distinctUntilChanged()
                    .collectLatest {
                        delay(debounceMs)
                        if (!on(app)) return@collectLatest
                        follow(app)
                        redraw(app)
                    }
            }
        }
    }

    /** Stops [watch]. */
    fun unwatch() {
        synchronized(lock) {
            watching?.cancel()
            watching = null
        }
    }

    // ---------- the list of a widget ----------

    /**
     * Keeps every widget on its own list. What a widget shows is kept as the name of the list (`widget_<id>_view`), but
     * a list can get another name, on this phone or elsewhere; its id stays. So the id is kept beside the name: is there
     * a list with that id, then the widget takes over its present name. A widget that has no id yet (placed by the old
     * app, or just chosen), or whose list is gone, gets the id of the list that has its name. When no list has it (the
     * lists are not here yet, another account), nothing changes. True when a widget got another name. Reads the
     * database: never on the main thread.
     */
    @JvmStatic
    fun follow(context: Context): Boolean {
        val widgets = widgetIds(context).filter { onList(Prefs.widgetView(context, it)) }
        if (widgets.isEmpty()) return false
        var renamed = false
        // One login for the reading and the keeping: a widget never takes a name from the lists of somebody who has gone.
        LegacyTasks.pin(context) { renamed = follow(context, widgets) }.run()
        return renamed
    }

    private fun follow(context: Context, widgets: List<Int>): Boolean {
        val lists = LegacyTasks.of(context).taskLists().filter { it.id != null }
        var renamed = false
        for (widget in widgets) {
            val name = Prefs.widgetView(context, widget)
            val id = Prefs.widgetList(context, widget)
            val list = lists.firstOrNull { it.id == id }
                ?: lists.firstOrNull { it.name == name }
                ?: lists.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: continue
            if (list.id == id && list.name == name) continue
            if (Prefs.followWidgetList(context, widget, name, list.name, list.id.orEmpty()) && list.name != name) renamed = true
        }
        return renamed
    }

    /**
     * The list [from] was renamed to [to] on this phone. [follow] sees that by the id, except when [from] went up in a
     * list that existed already (its own id is gone then) or never had an id: a widget on it goes along here.
     */
    fun listRenamed(context: Context, from: String, to: String) {
        val app = context.applicationContext ?: context
        worker.execute(
            LegacyTasks.pin(app) {
                try {
                    val widgets = widgetIds(app).filter { Prefs.widgetView(app, it).equals(from, ignoreCase = true) }
                    for (widget in widgets) Prefs.followWidgetList(app, widget, Prefs.widgetView(app, widget), to, "")
                    if (widgets.isNotEmpty()) {
                        follow(app)
                        if (on(app)) redraw(app)
                    }
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Widget kan de lijst niet volgen", e)
                }
            },
        )
    }

    /**
     * Whether tasks came in of a list the phone does not know, while a widget follows a list by its id: that list may
     * have been renamed elsewhere. The 15-minute job fetches only tasks, so without this the widget stays empty until
     * the app is opened.
     */
    private fun missesLists(context: Context): Boolean =
        widgetIds(context).any { onList(Prefs.widgetView(context, it)) && Prefs.widgetList(context, it).isNotEmpty() } &&
            LegacyTasks.of(context).taskLists().any { it.id == null && !it.isInbox }

    /** Does a widget with this view show one list of the user's own (not everything, Today or Inbox)? */
    private fun onList(view: String): Boolean = view.isNotEmpty() && view != WidgetFilter.TODAY && WidgetFilter.normName(view) != WidgetFilter.INBOX

    // ---------- the feature `widget` ----------

    /** The feature went on (or the app came up with it on): the widgets show the tasks and their alarm is set. */
    fun start() = background("Widget starten") { app ->
        TaskWidgetProvider.repair(app)
        watch(app)
    }

    /** The feature was switched off: nothing refreshes any more and the widgets say so. */
    /** The language of the app changed: the widgets are drawn again, with their texts in the new one. */
    fun languageChanged() = background("Widget opnieuw tekenen") { app -> if (on(app)) redraw(app) }

    fun stop() = background("Widget stoppen") { app ->
        unwatch()
        TaskWidgetProvider.switchedOff(app)
    }

    /** For the block in Settings: how many widgets are on the home screen. */
    fun count(context: Context): Int = widgetIds(context).size

    /** Opens the settings of the widgets (the old "Widget settings": which list, the layout, text size). */
    fun openSettings(context: Context) {
        context.startActivity(Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Can the home screen of this phone put the widget down when an app asks for it? Not every one can. */
    fun canAdd(context: Context): Boolean = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true

    /** Asks the home screen to put the widget down; it shows its own question. */
    fun add(context: Context) {
        AppWidgetManager.getInstance(context)?.requestPinAppWidget(ComponentName(context, TaskWidgetProvider::class.java), null, null)
    }

    // ---------- the feature `quickadd` ----------

    /** The ids of the app shortcuts, as the old app set them (a pinned shortcut is found by its id). */
    const val SHORTCUT_ADD = "quick_add"
    const val SHORTCUT_SETTINGS = "phone_settings"

    /** Does the window of Quick add still have a task that was typed and not added, as it would show it when it opens? Reads: not on the main thread. */
    fun draftWaits(context: Context): Boolean =
        QuickAddPlan.Draft.fromJson(Prefs.quickDraft(context.applicationContext))?.let { it.worthKeeping() && !it.expired(System.currentTimeMillis()) } == true

    /** Quick add went on: the popup can be opened again (also by sharing to Tick) and the app icon offers "New task". */
    fun startQuickAdd() = background("Snel toevoegen starten") { app -> quickAdd(app, true) }

    /** Quick add was switched off: no share target, no "New task" under the app icon. */
    fun stopQuickAdd() = background("Snel toevoegen stoppen") { app -> quickAdd(app, false) }

    /**
     * Brings the system in step with the switch. On: QuickAddActivity is as the manifest says (enabled, with "share
     * text to Tick") and the app icon has the shortcuts "New task" and "Phone settings". Off: the activity is disabled,
     * so the share sheet no longer lists Tick, and only "Phone settings" stays (that is where the switch is).
     */
    fun quickAdd(context: Context, on: Boolean) {
        val component = ComponentName(context, QuickAddActivity::class.java)
        val wanted = if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        try {
            val pm = context.packageManager
            if (pm.getComponentEnabledSetting(component) != wanted) pm.setComponentEnabledSetting(component, wanted, PackageManager.DONT_KILL_APP)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Delen naar Tick aan- of uitzetten mislukt", e)
        }
        val shortcuts = context.getSystemService(ShortcutManager::class.java) ?: return
        val add = ShortcutInfo.Builder(context, SHORTCUT_ADD)
            .setShortLabel(context.getString(R.string.ui_new_task))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_add))
            .setIntent(Intent(Intent.ACTION_VIEW).setClass(context, QuickAddActivity::class.java))
            .build()
        val settings = ShortcutInfo.Builder(context, SHORTCUT_SETTINGS)
            .setShortLabel(context.getString(R.string.nat_phone_perms_title))
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            // Its own data URI and "bring the open app forward": an app that is already open gets the request too.
            .setIntent(
                Notify.openApp(context)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    // "What the phone must allow" (feature/phone, milestone 4C), as in the old app.
                    .setData(Uri.parse("tick://scherm/" + LegacyPhone.SCREEN))
                    .putExtra(Notices.EXTRA_SCREEN, LegacyPhone.SCREEN),
            )
            .build()
        // A shortcut pinned by an older version must never let the app crash.
        try {
            shortcuts.dynamicShortcuts = if (on) listOf(add, settings) else listOf(settings)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Snelkoppelingen zetten mislukt", e)
        }
        // The plus of a widget opens the popup, or the app when the popup is off: its tap target is set when it is drawn.
        redraw(context)
    }

    /** "Add another one after this": the popup stays open after adding. */
    fun keepOpen(context: Context): Boolean = Prefs.quickKeepOpen(context)

    fun setKeepOpen(context: Context, on: Boolean) = Prefs.setQuickKeepOpen(context, on)
}
