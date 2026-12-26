package nl.detussenpartij.tick.core.web

import androidx.compose.runtime.Composable
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalPlace
import nl.detussenpartij.tick.core.taskedit.rememberErrand

/**
 * "Log in again": what the button does wherever a login cannot do something a newer one can (open a page of the Tick
 * in the app, change a setting of the account). One action for all of them.
 *
 * It opens the app's own login for the same Tick; that replaces the key on this phone when it succeeds and changes
 * nothing when it is closed. First what still waits is sent. The same person keeps it anyway (`TickRepository`), but
 * somebody else who logs in here would lose it. Without an answer the login opens after a moment (it needs the
 * connection itself). A second tap while it waits does nothing, also after a rotation; who left the screen meanwhile
 * gets no login over what is there now.
 */
@Composable
fun rememberRelogin(): () -> Unit {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val place = LocalPlace.current
    val errand = rememberErrand("relogin:${place?.id}:${place?.arg}") { nav }
    return {
        val base = (repo.account.value as? AccountState.LoggedIn)?.base
        if (base != null) errand.run({ withTimeoutOrNull(SEND_FIRST_MS) { repo.refresh() } }) { _, here, shown -> if (shown) here.open(Dest.LOGIN, base) }
    }
}

// How long "Log in again" waits for the changes that still have to be sent.
private const val SEND_FIRST_MS = 5_000L
