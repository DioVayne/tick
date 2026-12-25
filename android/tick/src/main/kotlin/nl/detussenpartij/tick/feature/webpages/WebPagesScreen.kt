package nl.detussenpartij.tick.feature.webpages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebPage
import nl.detussenpartij.tick.core.web.WebTexts

/** The app's texts for the page host of `:core` (it has none of its own). */
internal val WebPageTexts = WebTexts(
    back = R.string.nat_back,
    close = R.string.nat_web_close,
    loading = R.string.nat_web_loading,
    offline = R.string.nat_web_offline,
    failed = R.string.nat_web_failed,
    retry = R.string.render_retry,
    relogin = R.string.nat_web_relogin,
    reloginNote = R.string.nat_web_relogin_note,
    reloginButton = R.string.nat_web_relogin_button,
)

/** The screen of the destination: the page [entry], or nothing (and closed at once) for an id that is not a page. */
@Composable
internal fun WebPageScreen(entry: WebPageEntry?) {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    if (entry == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    var busy by remember { mutableStateOf(false) }
    WebPage(
        path = entry.path,
        title = stringResource(entry.title),
        texts = WebPageTexts,
        onDone = { reason ->
            nav.back()
            // The page logged out or removed the account: the app does not take its word for it, it asks the server.
            // A key that is gone gives a 401, and that logs the app out the usual way.
            if (WebAddress.accountMayHaveChanged(reason)) scope.launch { repo.refresh() }
        },
        onLogin = {
            // The app's own login, for the same Tick; it replaces the key on this phone when it succeeds and changes
            // nothing when it is closed. First send what still waits: a new login starts with a fresh copy. Without
            // an answer the login opens anyway after a moment (it needs the connection itself).
            val base = (repo.account.value as? AccountState.LoggedIn)?.base
            if (base != null && !busy) {
                busy = true
                scope.launch {
                    withTimeoutOrNull(SEND_FIRST_MS) { repo.refresh() }
                    busy = false
                    nav.open(Dest.LOGIN, base)
                }
            }
        },
    )
}

// How long "Log in again" waits for the changes that still have to be sent.
private const val SEND_FIRST_MS = 5_000L

/** The block in Settings: one row per page. */
@Composable
internal fun WebPagesSettings() {
    val nav = LocalNavigator.current
    Column(Modifier.fillMaxWidth()) {
        for (entry in WebPagesFeature.PAGES) {
            WebPageRow(stringResource(entry.title), stringResource(entry.note)) { nav.open(WebPagesFeature.WEB, entry.id) }
        }
    }
}

@Composable
private fun WebPageRow(title: String, note: String, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp).padding(vertical = TickTheme.spacing.gap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = TickTheme.type.body, color = colors.text)
            Text(note, style = TickTheme.type.meta, color = colors.muted)
        }
        // "Opens further": the back arrow, turned around.
        Icon(TickIcons.Back, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp).rotate(180f))
    }
}
