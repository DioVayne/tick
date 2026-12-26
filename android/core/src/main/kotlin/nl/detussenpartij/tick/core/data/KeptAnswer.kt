package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta

/**
 * The server's last answer to one question (the saved places, the Home Assistant triggers, …), kept on the phone so
 * a screen shows it at once and also without a connection. It is one named value of the store ([key]), next to
 * whose account it is: an answer of another account is never given. Logging out removes it with the rest of the
 * store. No database migration: the store's `meta` table holds any named value.
 */
internal class KeptAnswer(private val store: LocalStore, private val key: String) {
    /** The kept answer, or null when there is none (or it is of another account). A new value only when it changed. */
    val flow: Flow<JsonElement?> =
        combine(store.meta(key), store.meta(Meta.OWNER)) { kept, owner -> read(kept, owner) }.distinctUntilChanged()

    /** Keeps [answer] as the newest, for the login it was asked with. */
    suspend fun keep(mark: SessionMark, answer: JsonElement) = change(mark) { answer }

    /** Changes what is kept in one step; [update] gets what there is now (null: nothing) and gives what to keep. */
    suspend fun change(mark: SessionMark, update: (JsonElement?) -> JsonElement?) {
        store.write(mark) { tx ->
            val owner = tx.meta(Meta.OWNER) ?: return@write
            val before = read(tx.meta(key), owner)
            val after = update(before)
            if (after == before) return@write
            tx.setMeta(key, after?.let {
                buildJsonObject {
                    put("owner", owner)
                    put("answer", it)
                }.toString()
            })
        }
    }

    private fun read(kept: String?, owner: String?): JsonElement? {
        if (kept == null || owner == null) return null
        val o = try {
            TickJson.parseToJsonElement(kept) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        return if (o.text("owner") == owner) o["answer"] else null
    }
}
