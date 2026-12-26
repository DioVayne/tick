package nl.detussenpartij.tick.core.taskedit

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.sync.SyncResult

/**
 * What a feature does with a new task once the server has it, as `afterCreate` in public/composer.js does for
 * sharing, Home Assistant triggers and attachments: things that are not fields of the task but calls of their own.
 *
 * The line of the feature keeps its choice in the composer's draft under a name that starts with `@`
 * (`LocalTimelineScope.current.put("@hatrigger", ids)`). Such a field is **not** sent with the task: after Save the
 * composer hands it to the feature that names it here, once the task is on the server. The feature's object
 * implements this next to `Feature`; only enabled features are asked.
 */
interface AfterCreate {
    /** The name of the draft field this feature reads, with the `@` in front. */
    val draftField: String

    /**
     * The task [taskId] is on the server; [value] is what the line put in the draft. Do the call, and tell the user
     * when it failed (a toast): the composer is already empty by now. Runs on the main thread, in a scope that
     * outlives the composer.
     */
    suspend fun created(context: Context, repo: TickRepository, taskId: String, value: JsonElement)

    /**
     * The task [taskId] was made on the phone; the server may not have it for a long time. For what may not get lost
     * meanwhile: keep it with the task. Without a connection [created] does not follow.
     */
    suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement) = Unit

    /** The server was out of reach: [created] does not follow, and what was kept only for that can go. */
    suspend fun missed(context: Context, repo: TickRepository, taskId: String, value: JsonElement) = Unit
}

/** Runs the [AfterCreate]s of a new task. */
object AfterCreates {
    /** A draft field with this in front waits for [AfterCreate] instead of going to the server with the task. */
    const val PREFIX = "@"

    /**
     * As `afterCreate` in composer.js: first a round with the server, so the task is there. Without a connection (or
     * when the task still waits to be sent) nothing is done and [onOffline] says to do it from the task later.
     *
     * All of it is work for the login that made the task: when that ends meanwhile, nothing more is asked or sent.
     *
     * @param later the `@` fields of the draft ([NewTask.later]).
     */
    suspend fun run(context: Context, repo: TickRepository, taskId: String, later: Map<String, JsonElement>, features: List<AfterCreate>, onOffline: () -> Unit) {
        val work = features.mapNotNull { f -> later[f.draftField]?.let { f to it } }
        if (work.isNotEmpty()) repo.sessions.work { run(context, repo, taskId, work, onOffline) }
    }

    private suspend fun run(context: Context, repo: TickRepository, taskId: String, work: List<Pair<AfterCreate, JsonElement>>, onOffline: () -> Unit) {
        for ((feature, value) in work) feature.made(context, repo, taskId, value)
        val round = repo.refresh()
        if (round != SyncResult.Ok || repo.syncState.first().waiting > 0) {
            for ((feature, value) in work) feature.missed(context, repo, taskId, value)
            onOffline()
            return
        }
        for ((feature, value) in work) feature.created(context, repo, taskId, value)
    }
}
