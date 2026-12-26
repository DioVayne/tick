package nl.detussenpartij.tick.logic

import java.net.URLDecoder

/**
 * Reading a value out of the query of a link. The names of the character set are texts here on purpose: the versions of
 * `URLDecoder.decode` and `URLEncoder.encode` that take a `Charset` came with Android 13, and the app runs from 12
 * (`ApiLevelTest` in `:tick` watches over that).
 */
object UrlText {
    /** [text] with its percent codes read (a plus is a space), or null when a code is broken (`%4`, `%zz`). */
    @JvmStatic
    fun decode(text: String): String? = try {
        URLDecoder.decode(text, "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }
}
