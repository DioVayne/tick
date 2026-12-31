package nl.detussenpartij.tick.feature.webpages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.PhoneCalLinks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.core.web.WebPage
import nl.detussenpartij.tick.core.web.WebTexts
import nl.detussenpartij.tick.core.web.rememberRelogin

/** The app's texts for the page host of `:core` (it has none of its own). */
internal val WebPageTexts = webPageTexts(R.string.nat_web_relogin)

/** With [relogin] for a login that cannot open the page. */
private fun webPageTexts(relogin: Int) = WebTexts(
    back = R.string.nat_back,
    close = R.string.nat_web_close,
    loading = R.string.nat_web_loading,
    offline = R.string.nat_web_offline,
    failed = R.string.nat_web_failed,
    retry = R.string.render_retry,
    relogin = relogin,
    reloginNote = R.string.nat_web_relogin_note,
    reloginButton = R.string.nat_web_relogin_button,
    fileAgain = R.string.nat_web_file_again,
)

/** The screen of the destination: the page [entry], or nothing (and closed at once) for an id that is not a page. */
@Composable
internal fun WebPageScreen(entry: WebPageEntry?) {
    val close = rememberClose()
    val repo = LocalRepository.current
    val context = LocalContext.current
    val clock = LocalClock.current
    // Not the scope of this screen: it closes first.
    val scope = LocalEditScope.current
    if (entry == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    WebPage(
        path = entry.path,
        title = stringResource(entry.title),
        texts = remember(entry) { webPageTexts(entry.relogin) },
        onDone = { reason ->
            close()
            // The page logged out or removed the account, or (the block "Advanced") took away the key the app itself
            // uses: the app does not take the page's word for it, it asks the server. A key that is gone gives a 401,
            // and that logs the app out the usual way.
            if (WebAddress.accountMayHaveChanged(reason) || entry.id == KEYS_PAGE) scope.launch { repo.refresh() }
            // A calendar may have been linked, changed or taken away there.
            if (entry.path == CALENDAR_PAGE) scope.launch { PhoneCalLinks.backFromPage(context, repo, clock()) }
            // Another photo, or none: the settings of the account say which, and what lies behind the lists follows them.
            if (entry.id == WebPagesFeature.BACKGROUND) scope.launch { repo.settings.load(changed = true) }
        },
        // The app's own login, for the same Tick (the one action for "log in again", shared with the settings of the account).
        onLogin = rememberRelogin(),
        // The web app starts with its task list and only then opens the block: not a word of that is shown.
        ready = entry.ready,
    )
}

// The page where keys are made and taken away, the app's own among them.
private const val KEYS_PAGE = "advanced"

// The page where calendars are linked by their address, and get their colour.
private const val CALENDAR_PAGE = "/?settings=calendar"

/** Opens the Tick in the phone's browser: the row "Manage this Tick" of an administrator. */
@Composable
internal fun rememberOpenTick(): () -> Unit {
    val repo = LocalRepository.current
    val context = LocalContext.current
    return { (repo.account.value as? AccountState.LoggedIn)?.base?.let { base -> WebHost.openInBrowser(context, base) } }
}
