package nl.detussenpartij.tick.feature.account

import androidx.annotation.StringRes
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.ServerError

/** A text of the app with what goes in its gaps, in the order of the gaps. */
internal data class Message(@param:StringRes val text: Int, val args: List<String> = emptyList())

/**
 * What the login screens say when something does not work. The server answers with the key of a text in
 * public/i18n.js; the keys a login can give are translated here, anything else gets the general text.
 */
internal object LoginText {
    /** Why the address was not accepted; null when it was. */
    fun address(check: AddressCheck): Message? = when (check) {
        is AddressCheck.Ok -> null
        AddressCheck.Invalid -> Message(R.string.nat_address_invalid)
        is AddressCheck.NotTick -> Message(R.string.nat_address_not_tick, listOf(host(check.base)))
        is AddressCheck.Unreachable -> Message(R.string.nat_address_unreachable, listOf(host(check.base)))
    }

    /** Why logging in did not work; null when it did. [withKey]: the user pasted a key instead of a password. */
    fun login(result: LoginResult, withKey: Boolean): Message? = when (result) {
        is LoginResult.Ok -> null
        LoginResult.Offline -> Message(R.string.nat_login_offline)
        is LoginResult.Refused -> known(result.error) ?: Message(if (withKey) R.string.nat_key_wrong else R.string.nat_login_error)
        is LoginResult.Failed -> Message(R.string.nat_login_error)
        // Not a failure: the screen asks ([lose]).
        is LoginResult.WouldLose -> null
    }

    /** What is asked before a login of somebody else throws away changes that were not sent. */
    fun lose(result: LoginResult.WouldLose): Message =
        Message(if (result.sure) R.string.nat_lose_other else R.string.nat_lose_unknown, listOf(result.unsent.toString()))

    /** The app's text for the server's error key, or null when it has none for it. */
    fun known(error: ServerError): Message? = when (error.key) {
        "err.login_failed" -> Message(R.string.err_login_failed)
        "err.too_many_attempts" -> Message(R.string.err_too_many_attempts)
        "err.account_suspended" -> error.vars["email"]?.takeIf { it.isNotBlank() }?.let { Message(R.string.err_account_suspended, listOf(it)) }
            ?: Message(R.string.err_account_suspended_plain)
        "err.account_suspended_plain" -> Message(R.string.err_account_suspended_plain)
        else -> null
    }

    /** An address without `https://`, as people say it. */
    fun host(base: String): String = base.substringAfter("://").trimEnd('/')
}
