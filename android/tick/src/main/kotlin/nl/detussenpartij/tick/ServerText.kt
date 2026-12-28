package nl.detussenpartij.tick

import android.content.Context
import androidx.annotation.StringRes
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.ServerError

/** A text of the app with the names of what the server sends along for it (`vars`), in the order of its gaps. */
internal class ServerSentence(@param:StringRes val id: Int, vararg val vars: String)

/**
 * Why the server said no, in the language of the app (`errorText` in public/i18n.js). The server sends the key of a
 * text and what goes in it; its own sentence is in the language of the request or of the Tick, which need not be that
 * of the app. So that sentence is only for a key the app does not know, from a newer Tick.
 *
 * Every screen that tells what the server said goes through here. The table is [SERVER_TEXTS].
 */
internal object ServerText {
    /** The app's own text for [error], made by [words] of the text and what goes in it; null when the app has none, or the server left out what goes in it. */
    fun <T : Any> known(error: ServerError, words: (Int, List<String>) -> T): T? {
        val sentence = SERVER_TEXTS[error.key] ?: return null
        val args = sentence.vars.map { whole(error.vars[it] ?: return null) }
        return words(sentence.id, args)
    }

    /** The server's own sentence, or null when it gave none. */
    fun said(error: ServerError): String? = error.message?.trim()?.takeIf { it.isNotEmpty() }

    /** For a text that is put into words later: the app's own text as [words] makes it, else the server's sentence, else its key. */
    fun reason(error: ServerError, words: (Int, List<String>) -> Any): Any = known(error, words) ?: said(error) ?: error.key.orEmpty()

    // A number may come as "10.0"; that reads worse than "10".
    private fun whole(value: String): String = value.toDoubleOrNull()?.takeIf { it == Math.floor(it) && it < 1e15 && '.' in value }?.toLong()?.toString() ?: value
}

/** Why the server said no, in the language of the app; null when it gave no reason. */
internal fun Context.why(error: ServerError): String? =
    ServerText.known(error) { id, args -> getString(id, *args.toTypedArray()) } ?: ServerText.said(error)

/** [why], or at least the server's key. */
internal fun Context.reason(error: ServerError): String = why(error) ?: error.key.orEmpty()

/**
 * What to tell when something that needs the server did not happen; null when it went well. Without a connection:
 * [offline] ("Sharing only works while online."); refused: the server's reason.
 */
internal fun Context.trouble(res: Online, offline: String): String? = when (res) {
    is Online.Ok -> null
    Online.Offline -> offline
    is Online.Refused -> reason(res.error)
}
