package nl.detussenpartij.tick.feature.webpages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.ComesAnew
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.sharing.InviteBar
import nl.detussenpartij.tick.core.takeover.LoginOnce
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.lineOwner

/** Whether [LoginOnceCard] is to be shown, looked up from the moment its list is opened. One for each list that is open. */
internal class LoginOnceLook {
    /** [LoginOnce.due]; null: not looked up yet. */
    var due by mutableStateOf<Boolean?>(null)
    val comes = ComesAnew()

    @Composable
    fun known(): Boolean {
        val context = LocalContext.current
        val repo = LocalRepository.current
        val work = LocalWorkDispatcher.current
        val app by repo.appLogin.collectAsStateWithLifecycle()
        LaunchedEffect(app) {
            val account = repo.sessions.peek()?.account
            due = account != null && withContext(work) { LoginOnce.due(context, account) }
        }
        return app || due != null
    }
}

/**
 * The question after the switch-over from the app before this one, above all tasks and Today: log in once more, with why.
 * "Later" takes it away for good; the places where something is missing keep saying so themselves. It goes by itself
 * after logging in.
 *
 * As the other lines there it only comes when somebody looks anew ([ComesAnew]), and on Today the line about the
 * reminders goes first.
 */
@Composable
internal fun LoginOnceCard(look: LoginOnceLook, view: String) {
    val today = view == TaskView.Today.arg
    if (!today && view != TaskView.All.arg) return
    val context = LocalContext.current
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current
    val scope = LocalEditScope.current
    val watch = LocalRights.current
    val who = lineOwner()
    val app by repo.appLogin.collectAsStateWithLifecycle()
    val map by repo.mapAccess.collectAsStateWithLifecycle(MapAccess.UNKNOWN)
    val login = rememberRelogin()
    if (!look.comes.shows(watch?.opening ?: 0, look.due == true && !app) { !today || watch?.lineWanted(who) != true }) return
    LoginOnceContent(
        map = map == MapAccess.NEEDS_LOGIN,
        onLogin = login,
        onLater = {
            look.due = false
            repo.sessions.peek()?.account?.let { account -> scope.launch(work) { LoginOnce.later(context, account) } }
        },
    )
}

/** The card without its wiring. [map]: the map is one of the things that come back. */
@Composable
internal fun LoginOnceContent(map: Boolean, onLogin: () -> Unit, onLater: () -> Unit) {
    val says = listOfNotNull(
        stringResource(R.string.nat_again_card),
        // A sentence of its own: the map may do without this login one day.
        if (map) stringResource(R.string.nat_again_card_map) else null,
        stringResource(R.string.nat_again_card_rest),
    )
    InviteBar(
        text = says.joinToString(" "),
        accept = stringResource(R.string.login_submit),
        decline = stringResource(R.string.nat_again_later),
        busy = false,
        // Three sentences: on a phone the buttons go under them.
        minText = 360.dp,
        onAccept = onLogin,
        onDecline = onLater,
    )
}
