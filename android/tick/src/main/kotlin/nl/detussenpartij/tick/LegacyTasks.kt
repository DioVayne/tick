package nl.detussenpartij.tick

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import org.json.JSONObject

/**
 * Where the classes copied from the old app (`src/main/java`: Geo, GeofenceReceiver, SafetyNet, Road, …) get their
 * data in the new app. The old app kept the answer of `GET /api/tasks` as text (`Prefs.cache`) and wrote to the server
 * itself (`Api.call`); here the tasks come from the data layer of `:core` (each task still as the server's own JSON,
 * with the changes made on this phone on top) and every write goes through the repository and its outbox.
 *
 * Every function blocks (the database, sometimes the network) and is meant for the background threads those classes
 * already run on: a receiver's `goAsync` thread, a job, the work after a sync. Never call them on the main thread.
 */
class LegacyTasks(
    private val repo: TickRepository,
    private val engine: SyncEngine,
    private val scope: CoroutineScope,
) {
    /**
     * The open tasks as the old cache had them: the JSON array of `GET /api/tasks` as text, in the server's order
     * (pinned first, then by position; subtasks included). A task ticked or deleted on this phone is already gone, a
     * task added or changed here is already as it will be.
     */
    fun cache(): String = try {
        runBlocking { json(repo.openTasks.first()) }
    } catch (e: Exception) {
        Log.w(TAG, "Open taken lezen mislukt", e)
        "[]"
    }

    /**
     * [cache] after a round of the sync, when that round ends within [timeoutMs]; otherwise what the phone had (the
     * round goes on by itself). As the short `GET /api/tasks` of the old GeofenceReceiver: a task that was done or
     * moved elsewhere a moment ago should not give a notification. Asked as "by the user", so it is tried also when
     * a round failed a moment ago (the old app always tried).
     */
    fun fresh(timeoutMs: Long): String {
        try {
            runBlocking {
                val round = scope.async { engine.sync(Parts.TASKS, byUser = true) }
                withTimeoutOrNull(timeoutMs) { round.await() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Verse controle mislukt, wat de telefoon had gebruikt", e)
        }
        return cache()
    }

    /**
     * One round of the sync (tasks only), waited for, also when a round failed a moment ago. True when the phone now
     * has what the server has.
     */
    fun sync(): Boolean = try {
        runBlocking { engine.sync(Parts.TASKS, byUser = true) } == SyncResult.Ok
    } catch (e: Exception) {
        false
    }

    /**
     * Tasks ticked on this phone that the server does not know yet, as the old `Prefs.pending` (id → moment). Always
     * empty here: the data layer takes a ticked task out of the open tasks at once, so the classes that ask this
     * (NotifyDecision, RearmDecision) simply no longer find it.
     */
    fun pending(): JSONObject = JSONObject()

    /**
     * Sets `location_notified` of a task: on the phone at once, and through the outbox on the server (now, or when
     * there is a connection again). False when it could not be stored (no login, the task is gone, the database).
     */
    fun locationNotified(id: String, value: Boolean): Boolean = try {
        runBlocking {
            repo.editTask(id) { put("location_notified", value) }
            repo.task(id)?.json?.flag("location_notified") == value
        }
    } catch (e: Exception) {
        Log.w(TAG, "location_notified bewaren mislukt", e)
        false
    }

    /** "Complete" in a place notification: ticks the task as the task list does (a repeating task moves on). */
    fun done(id: String) {
        try {
            runBlocking { repo.setDone(id) }
        } catch (e: Exception) {
            Log.w(TAG, "Afvinken mislukt", e)
        }
    }

    /** Takes that tick back. */
    fun undo(id: String) {
        try {
            runBlocking { repo.undoDone(id) }
        } catch (e: Exception) {
            Log.w(TAG, "Ongedaan maken mislukt", e)
        }
    }

    /** `POST` [path] with the JSON text [body] as the logged-in account. True when the server took it. Not queued. */
    fun post(path: String, body: String): Boolean = try {
        runBlocking { engine.call("POST", path, TickJson.parseToJsonElement(body)) } is ApiResult.Ok
    } catch (e: Exception) {
        false
    }

    companion object {
        private const val TAG = "Tick"

        /** In tests: the adapter every class gets, instead of the one on the app's data layer. */
        @JvmStatic
        @Volatile
        var override: LegacyTasks? = null

        @Volatile private var own: LegacyTasks? = null

        /** The adapter on the app's data layer. */
        @JvmStatic
        fun of(context: Context): LegacyTasks = override ?: own ?: synchronized(this) {
            own ?: TickCore.get(context).let { LegacyTasks(it.repository, it.engine, it.scope) }.also { own = it }
        }

        /** [tasks] as the text of a JSON array: every task exactly as the data layer keeps it (the server's JSON). */
        fun json(tasks: List<Task>): String = tasks.joinToString(separator = ",", prefix = "[", postfix = "]") { it.raw }
    }
}
