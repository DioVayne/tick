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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.web.PickedPlace
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebHost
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

/**
 * "Log in again" of a page host: the app's own login, for the same Tick; it replaces the key on this phone when it
 * succeeds and changes nothing when it is closed. First send what still waits: a new login starts with a fresh copy.
 * Without an answer the login opens anyway after a moment (it needs the connection itself). [before] runs just
 * before the login opens (the map closes itself first).
 */
@Composable
private fun rememberRelogin(before: () -> Unit = {}): () -> Unit {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    return {
        val base = (repo.account.value as? AccountState.LoggedIn)?.base
        if (base != null && !busy) {
            busy = true
            scope.launch {
                withTimeoutOrNull(SEND_FIRST_MS) { repo.refresh() }
                busy = false
                before()
                nav.open(Dest.LOGIN, base)
            }
        }
    }
}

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
    WebPage(
        path = entry.path,
        title = stringResource(entry.title),
        texts = WebPageTexts,
        onDone = { reason ->
            nav.back()
            // The page logged out or removed the account, or (the block "Advanced") took away the key the app itself
            // uses: the app does not take the page's word for it, it asks the server. A key that is gone gives a 401,
            // and that logs the app out the usual way.
            if (WebAddress.accountMayHaveChanged(reason) || entry.id == KEYS_PAGE) scope.launch { repo.refresh() }
        },
        onLogin = rememberRelogin(),
    )
}

// The page where keys are made and taken away, the app's own among them.
private const val KEYS_PAGE = "advanced"

/**
 * The map of the place chooser (`PlaceMap.screen`): the web app's own map picker as a page (`/?map=1`, public/map.js),
 * over the whole chooser. The page is told where the pin starts, whether the circle is for leaving and where the
 * task's other places are, in numbers only ([WebAddress.mapPath]). It gives back the place under the pin, which the
 * page host reads strictly ([WebAddress.placeResult]); everything else, and closing, is "nothing chosen".
 */
@Composable
internal fun WebMapScreen(request: PlaceMapRequest, done: (Spot?) -> Unit) {
    val path = remember { WebAddress.mapPath(request) }
    val pinned = stringResource(R.string.map_pinned_place)
    // What the page chose, kept until the host says it is done (the two come right after each other).
    val picked = remember { arrayOfNulls<PickedPlace>(1) }
    var closed by remember { mutableStateOf(false) }
    fun close(spot: Spot?) {
        if (closed) return
        closed = true
        done(spot)
    }
    WebPage(
        path = path,
        title = stringResource(R.string.nat_place_map),
        texts = WebPageTexts,
        onDone = { close(picked[0]?.let { mapSpot(it, request.spot, pinned) }) },
        onLogin = rememberRelogin(before = { close(null) }),
        onPlace = { picked[0] = it },
    )
}

/**
 * The place the map gave, as the chooser takes it. The name is the page's (the address that was searched for there);
 * without one the place keeps the name it came with, as in the web app (`autoName` in public/map.js), and a place
 * that never had one is called [pinned] ("Pinned place").
 */
internal fun mapSpot(place: PickedPlace, before: Spot?, pinned: String): Spot {
    val name = place.name.ifBlank { before?.name.orEmpty() }.ifBlank { pinned }
    return Spot(name.take(WebAddress.MAX_PLACE_NAME), place.lat, place.lng, PlaceRules.clampRadius(place.radius.toDouble()))
}

// How long "Log in again" waits for the changes that still have to be sent.
private const val SEND_FIRST_MS = 5_000L

/** The block in Settings: one row per page this person has, and for an administrator the way to the Tick in the browser. */
@Composable
internal fun WebPagesSettings() {
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val context = LocalContext.current
    val features = LocalFeatures.current
    // Drawn again when the features change, which is also when the server's answer changed.
    val enabled = features?.enabledFlow?.collectAsStateWithLifecycle()?.value
    val server = remember(enabled) { features?.context?.server ?: ServerConfig.NONE }
    WebPagesRows(
        entries = WebPagesFeature.rows(server),
        admin = WebPagesFeature.adminRow(server),
        onOpen = { nav.open(WebPagesFeature.WEB, it.id) },
        onAdmin = { (repo.account.value as? AccountState.LoggedIn)?.base?.let { base -> WebHost.openInBrowser(context, base) } },
    )
}

/** The rows themselves, without where they come from (a screenshot draws them as they are). */
@Composable
internal fun WebPagesRows(entries: List<WebPageEntry>, admin: Boolean, onOpen: (WebPageEntry) -> Unit, onAdmin: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        for (entry in entries) {
            WebPageRow(stringResource(entry.title), stringResource(entry.note)) { onOpen(entry) }
        }
        // Not a page in the app: it leaves the app, and the line under it says so.
        if (admin) WebPageRow(stringResource(R.string.nat_web_admin), stringResource(R.string.nat_web_admin_note), onClick = onAdmin)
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
