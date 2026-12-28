package nl.detussenpartij.tick.core.taskedit

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.StoreTx
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The task that is being made, as the phone stores it ([Meta.DRAFT]).
 *
 * @property owner whose it is ([Owner]).
 * @property on the list of the screen it was typed on.
 * @property ids the ids of the lists it knows by name ([ComposerState.listIds]).
 */
internal data class StoredDraft(val owner: String, val draft: ComposerDraft, val on: String? = null, val ids: Map<String, String> = emptyMap()) {
    fun toJson(): String = buildJsonObject {
        put("owner", owner)
        put("draft", TickJson.parseToJsonElement(draft.toJson()))
        on?.let { put("on", it) }
        put("ids", JsonObject(ids.mapValues { JsonPrimitive(it.value) }))
    }.toString()

    companion object {
        /** Null for what cannot be read: then there is no draft, and nothing else goes wrong. */
        fun fromJson(json: String?): StoredDraft? = try {
            (json?.let { TickJson.parseToJsonElement(it) } as? JsonObject)?.let { o ->
                ComposerDraft.fromJson(o.child("draft")?.toString())?.let { draft ->
                    StoredDraft(
                        owner = o.text("owner").orEmpty(),
                        draft = draft,
                        on = o.text("on"),
                        ids = o.child("ids").orEmpty().mapNotNull { (name, id) -> (id as? JsonPrimitive)?.contentOrNull?.let { name to it } }.toMap(),
                    )
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Keeps the task that is being made ([ComposerDrafts]) in the phone's own store as well, so it is there again after an
 * update of the app, a forced stop or a restart of the phone. It stands next to the tasks of the account and goes with
 * them: logging out or somebody else's login removes it, and after the server ended a login it waits for the same person.
 *
 * - Read once per login, on the data layer's thread, before the first screen of that login ([load]).
 * - Written at the first letter, after that at most once per [EVERY_MS] while somebody types, and when a screen of the app
 *   goes to the background. Never on the main thread. An emptied draft (the cross) goes at once.
 * - Save takes it away in the same step that makes the task ([into], `TickRepository.addTask`): when the app is ended
 *   right then there is the task or the draft, never both and never neither. Until that step nobody else touches it
 *   ([saving]).
 */
class DraftKeeper(private val store: LocalStore, private val scope: CoroutineScope, private val pause: Long = EVERY_MS) {
    /** The login whose stored draft was read: before that nothing is written, or it would be lost unseen. */
    @Volatile private var read: SessionMark? = null

    private val saves = AtomicInteger()

    /** Reads the stored draft for the login [mark]. */
    suspend fun load(mark: SessionMark) {
        if (read === mark) return
        val stored = quietly { store.read { it.meta(Meta.DRAFT) } to true } ?: return
        StoredDraft.fromJson(stored.first)?.let { found ->
            val account = mark.account ?: return
            if (Owner.whose(found.owner, account) != Owner.Whose.OTHER) ComposerDrafts.found(mark, found)
        }
        read = mark
    }

    /** Is there a task somebody was making, also when nobody is logged in and the app was started anew? */
    suspend fun waits(): Boolean =
        ComposerDrafts.waits || (read?.live != true && quietly { store.read { StoredDraft.fromJson(it.meta(Meta.DRAFT)) }?.draft?.empty } == false)

    /** Stores what there is now. */
    suspend fun write() {
        val mark = read ?: return
        quietly { store.write(mark) { tx -> if (saves.get() == 0) into(tx, mark) } }
    }

    /** In a step that changes the store: the draft becomes what it is at this moment, or goes. */
    internal fun into(tx: StoreTx, mark: SessionMark) {
        if (read !== mark) return
        val now = ComposerDrafts.toStore(mark)?.toJson()
        if (tx.meta(Meta.DRAFT) != now) tx.setMeta(Meta.DRAFT, now)
    }

    /**
     * The draft becomes a task: call this first, then empty the draft. Until [Saving.over] the stored draft stays as it
     * is, except in the step that makes the task.
     */
    fun saving(): Saving {
        saves.incrementAndGet()
        return Saving()
    }

    inner class Saving internal constructor() {
        private val open = AtomicBoolean(true)

        /** The task is there, or it was not made after all. More than once is harmless. */
        fun over() {
            if (!open.compareAndSet(true, false)) return
            saves.decrementAndGet()
            scope.launch { write() }
        }
    }

    /** Follows what is typed, for as long as the app runs, and writes when a screen of [app] goes to the background. Once, on the main thread. */
    fun start(app: Application?) {
        scope.launch {
            ComposerDrafts.changes.collect {
                write()
                // Whatever changes meanwhile is written together after it; only an emptied draft does not wait.
                withTimeoutOrNull(pause) { ComposerDrafts.changes.first { count -> count != it && ComposerDrafts.nothing } }
            }
        }
        app?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPaused(activity: Activity) = now()
            override fun onActivityStopped(activity: Activity) = now()
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun now() {
        scope.launch { write() }
    }

    // A store that does not open or is full does not stop the app: the draft is in memory still.
    private suspend fun <T> quietly(work: suspend () -> T): T? = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        /** While somebody types, the draft is written at most this often. */
        const val EVERY_MS = 1_000L
    }
}
