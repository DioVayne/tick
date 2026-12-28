package nl.detussenpartij.tick.feature.welcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.WatchesShell
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher

/**
 * The walk past the permissions after logging in: one short screen per thing the phone must still allow
 * (notifications, alarms on the minute, location for place alerts, "all the time", not slowed down in the
 * background), each with why it helps and a way to skip it.
 *
 * It comes once per account on this phone, the first time the app's screens show after a login, when the first
 * refresh is done (only then the phone knows which features this Tick has). A step is there only when its feature is
 * on and the phone does not allow it yet; with nothing to ask there is no walk. After "Done", "Skip all" or going back
 * it never comes again for that account: everything it asks stays under Settings → Advanced, with the same
 * way of asking (`rememberPhoneAsk`).
 *
 * No switch, and nothing of the login screens knows about it: it watches the shell ([WatchesShell]).
 */
object WelcomeFeature : Feature, WatchesShell {
    override val id = "welcome"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_welcome_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_welcome) }

    override val userSwitchable: Boolean get() = false

    init {
        // The data of an account left the phone: a logout, or the moment before a new login. The next account that
        // shows is one that just logged in.
        SyncHooks.accountWiped += { context -> if (!mayReturn) WelcomeStore(context).arm() }
        // The app came in the place of the one before it, with its login: the walk is due as well, as this app needs a
        // permission that one did not have (alarms on the minute). Nothing missing: no walk.
        SyncHooks.takenOver += { context -> WelcomeStore(context).arm() }
    }

    override fun destinations() = listOf(
        Destination(
            id = DEST,
            label = { stringResource(R.string.nat_welcome_title) },
            overlay = true,
            content = { WelcomeScreen() },
        ),
    )

    @Composable
    override fun Watch() {
        val context = LocalContext.current.applicationContext
        val nav = LocalNavigator.current
        val repo = LocalRepository.current
        val account by repo.account.collectAsStateWithLifecycle()
        val enabled by rememberUpdatedState(LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet())
        val store = remember(context) { WelcomeStore(context) }
        val work = LocalWorkDispatcher.current
        val who = account as? AccountState.LoggedIn ?: return
        LaunchedEffect(who) {
            val mark = Welcome.mark(who.base, who.userId)
            // Which features this Tick has is known after the first refresh; until then the walk would miss steps. And
            // only then a takeover from the app before this one is surely done, which makes a walk due.
            repo.syncState.first { it.lastSync != null }
            if (!withContext(work) { store.due(mark) }) return@LaunchedEffect
            if (Welcome.steps(enabled, BuildConfig.PLAY_STORE, PhoneChecks.read(context)).isEmpty()) store.done(mark) else nav.open(DEST)
        }
    }

    const val DEST = "welcome"
}
