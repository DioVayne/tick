package nl.detussenpartij.tick.core.takeover

import android.content.Context
import android.content.SharedPreferences
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.keyPrint

/**
 * "Log in once more": the question after the switch-over (docs/switch-over.md). A login of the app before this one goes
 * on working, but its key is not of the kind that opens the Tick's own pages ([Account.opensWebPages]), so there is no
 * map, no background photo and no changing of the account's settings until the person logs in again.
 *
 * What is kept is which key was taken over, not what it is, and whether the person said "Later" to it. So the question is
 * over for good after "Later", goes by itself with another key, never comes for a login that was made in this app, and
 * comes again only when the app before this one ran again and got a new key. It belongs to the account
 * (`LegacyInvariants.OWN_WIPED`).
 */
object LoginOnce {
    /** In the file `tick`. */
    const val KEY = "nextLogin"
    private const val LATER = ":later"

    /** The login of [account] was made by the app before this one. */
    internal fun taken(prefs: SharedPreferences, account: Account) {
        if (account.opensWebPages) return
        val key = keyPrint(account.token)
        if ((prefs.all[KEY] as? String)?.removeSuffix(LATER) != key) prefs.edit().putString(KEY, key).commit()
    }

    /** Is the question still to be asked to who is logged in with [account]? Reads the disk. */
    fun due(context: Context, account: Account): Boolean = !account.opensWebPages && prefs(context).all[KEY] == keyPrint(account.token)

    /** "Later": not for this key again. Writes the disk. */
    fun later(context: Context, account: Account) {
        if (due(context, account)) prefs(context).edit().putString(KEY, keyPrint(account.token) + LATER).commit()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(OldApp.FILE, Context.MODE_PRIVATE)
}
