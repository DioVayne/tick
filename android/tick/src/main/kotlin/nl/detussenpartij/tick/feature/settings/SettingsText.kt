package nl.detussenpartij.tick.feature.settings

import androidx.annotation.StringRes
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.sync.AsideChange

/** The texts of Settings that take some working out. */
internal object SettingsText {
    /** The app's text for an error key of the server (public/i18n.js), or null when it has none for it. */
    @StringRes
    fun known(key: String?): Int? = when (key) {
        "err.unauthorized" -> R.string.err_unauthorized
        "err.forbidden" -> R.string.err_forbidden
        "err.not_found" -> R.string.err_not_found
        "err.server" -> R.string.err_server
        else -> null
    }

    /**
     * Why a change was not saved, when the app has no text of its own for the server's key: what the server said, or
     * else the number of its answer.
     */
    fun reason(change: AsideChange): String = change.message?.trim()?.takeIf { it.isNotEmpty() } ?: change.status.toString()
}
