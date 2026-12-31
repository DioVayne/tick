package nl.detussenpartij.tick.core.web

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * The texts of the page host, as resources of the app (`:core` has none of its own; they come from public/i18n.js).
 */
class WebTexts(
    /** "Back" and "Close" for a screen reader (nat.back, nat.web_close). */
    @param:StringRes val back: Int,
    @param:StringRes val close: Int,
    /** "Opening…" (nat.web_loading). */
    @param:StringRes val loading: Int,
    /** "This page needs a connection." (nat.web_offline). */
    @param:StringRes val offline: Int,
    /** "This page could not be opened." (nat.web_failed). */
    @param:StringRes val failed: Int,
    /** "Try again" (render.retry). */
    @param:StringRes val retry: Int,
    /** "Log in again to open this page.", its second line and its button (nat.web_relogin, _note, _button). */
    @param:StringRes val relogin: Int,
    @param:StringRes val reloginNote: Int,
    @param:StringRes val reloginButton: Int,
    /** "The page was opened again while you were choosing. Choose the file once more." (nat.web_file_again). */
    @param:StringRes val fileAgain: Int,
)

/** What the page host shows. */
enum class WebPhase {
    /** Asking the link, or the page has nothing on screen yet. */
    LOADING,

    /** The page is on screen. */
    SHOWN,

    /** No connection: "needs a connection", with Try again. */
    OFFLINE,

    /** This login cannot open web pages: "log in again", with a button to the app's login. */
    NEEDS_LOGIN,

    /** It did not work for another reason: Try again. */
    FAILED,
}

/**
 * Where the page host is: what it shows and whether a new link has to be asked. No Android in here, so every step has
 * a test. The host calls it from the main thread only.
 *
 * @param autoRetries how often a page that was sent to the login page gets a fresh link by itself, before it shows
 *   "could not be opened". Once covers a session that ran out while the page stood open.
 * @param waits the first thing the page draws is not yet what was asked for (the web app starts with its empty task
 *   list): it only counts as shown when somebody who looked says so ([ready]).
 */
class WebPageState(private val autoRetries: Int = 1, private val waits: Boolean = false) : WebEvents {
    var phase by mutableStateOf(WebPhase.LOADING)
        private set

    /** The page drew something, and it is not known yet whether that is what was asked for ([waits]). */
    var drawn by mutableStateOf(false)
        private set

    /** Goes up each time a fresh link has to be asked. */
    var attempt by mutableIntStateOf(0)
        private set

    /** The page said it is finished; `null` until then, afterwards its reason (may be empty). */
    var finished: String? by mutableStateOf(null)
        private set

    /** Goes up when the page host died and a new one has to be made. */
    var generation by mutableIntStateOf(0)
        private set

    /** There is no page host at all: this phone could not make one. */
    var hostless = false
        private set

    private var retried = 0
    private var errored = false

    /** The phone has no WebView at the moment (switched off, or the store is replacing it). Try again tries to make one. */
    fun noHost() {
        hostless = true
        failed(offline = false)
    }

    /** The answer to asking a link. Returns the address to open, or null when there is nothing to open. */
    fun link(result: WebLink): String? {
        errored = false
        drawn = false
        return when (result) {
            is WebLink.Ok -> result.url.also { phase = WebPhase.LOADING }
            WebLink.Offline -> null.also { phase = WebPhase.OFFLINE }
            WebLink.NeedsLogin -> null.also { phase = WebPhase.NEEDS_LOGIN }
            WebLink.Failed -> null.also { phase = WebPhase.FAILED }
        }
    }

    override fun shown() {
        // The error page of a load that failed is "a page on screen" too: it never counts.
        if (phase != WebPhase.LOADING || errored) return
        if (waits) drawn = true else open()
    }

    /** What the page drew is what was asked for ([waits]); or it took too long to wait for that any longer. */
    fun ready() {
        if (drawn && phase == WebPhase.LOADING && !errored) open()
    }

    private fun open() {
        phase = WebPhase.SHOWN
        retried = 0
    }

    override fun done(reason: String?) {
        if (finished == null) finished = reason.orEmpty()
    }

    override fun sessionLost() {
        if (finished != null) return
        if (retried < autoRetries) {
            retried++
            drawn = false
            phase = WebPhase.LOADING
            attempt++
        } else {
            errored = true
            phase = WebPhase.FAILED
        }
    }

    override fun failed(offline: Boolean) {
        if (finished != null || phase == WebPhase.NEEDS_LOGIN) return
        errored = true
        // "Needs a connection" stays when a second, vaguer error follows the first.
        phase = if (offline || phase == WebPhase.OFFLINE) WebPhase.OFFLINE else WebPhase.FAILED
    }

    override fun crashed() {
        if (finished != null) return
        errored = true
        drawn = false
        phase = WebPhase.FAILED
        generation++
    }

    /** Try again was tapped: a fresh link. */
    fun retry() {
        retried = 0
        errored = false
        drawn = false
        finished = null
        if (hostless) generation++
        hostless = false
        phase = WebPhase.LOADING
        attempt++
    }
}

// What survives a rotation and the system stopping the app: the page's own history (WebView.saveState). The view
// itself does not survive: it is made again and continues from this.
internal class WebKeep(var saved: Bundle? = null) {
    var view: WebView? = null
    var restored = false

    /** An address to open as soon as there is a view (the page host without a session, when its wipe was done first). */
    var pending: String? = null

    /** The file chooser the page waits for; it must always get an answer, or the page can never ask again. */
    var files: ValueCallback<Array<Uri>>? = null

    fun answerFiles(uris: Array<Uri>?) {
        files?.onReceiveValue(uris)
        files = null
    }
}

internal val KeepSaver = Saver<WebKeep, Bundle>(
    save = { keep -> Bundle().also { keep.view?.saveState(it) }.takeIf { !it.isEmpty } },
    restore = { WebKeep(it) },
)

/**
 * A page of the Tick itself inside the app, already logged in: for the rarely used screens the app has no own version
 * of. Over the whole screen, with the app's own top bar; back goes back inside the page first, then closes.
 *
 * How it opens: the repository asks the server for a one-time link (`TickRepository.webLink`), the page host opens
 * that link, and the server trades it for a session of its own and sends the page on to [path]. The app's key never
 * enters the page. See [WebHost] for what the page host may and may not do, and [TickWebClient] for where it may go.
 *
 * @param path a path on the Tick, from a fixed list in the code of the caller (never text from outside the app).
 * @param title what the top bar says.
 * @param onDone the page is finished or was closed; `reason` is the page's hint (see [WebAddress.doneReason]) or null
 *   when the user closed it. Close the screen; after `logout` or `deleted` let the app sync, the server then says
 *   what happened to the account.
 * @param onLogin "Log in again" was tapped: open the app's login. The host never logs out by itself.
 * @param ready how to see that the page draws what was asked for ([WebHost.SETTINGS_READY]); until then "Opening…"
 *   stays. Null: the first thing it draws is it.
 */
@Composable
fun WebPage(
    path: String,
    title: String,
    texts: WebTexts,
    onDone: (reason: String?) -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    ready: String? = null,
) {
    val repo = LocalRepository.current
    val base = remember { (repo.account.value as? AccountState.LoggedIn)?.base.orEmpty() }
    val state = remember { WebPageState(waits = ready != null) }
    val keep = rememberSaveable(saver = KeepSaver) { WebKeep() }
    val onDoneNow by rememberUpdatedState(onDone)
    // Closing happens once: the cross and a page that says it is finished may come together.
    var closed by remember { mutableStateOf(false) }
    fun done(reason: String?) {
        if (closed) return
        closed = true
        onDoneNow(reason)
    }

    // The page said it is finished: close, once.
    val finished = state.finished
    LaunchedEffect(finished) { if (finished != null) done(finished.ifEmpty { null }) }

    // First a question of the page that is open, then a step back in the page, then the page itself.
    var asking by remember { mutableStateOf(false) }
    fun back() {
        val view = keep.view
        // Once more while the page has not answered: out of it.
        if (state.phase != WebPhase.SHOWN || view == null || asking) return done(null)
        asking = true
        WebHost.closeDialog(view) { closed ->
            if (!asking) return@closeDialog
            asking = false
            when {
                closed -> Unit
                keep.view === view && view.canGoBack() -> view.goBack()
                else -> done(null)
            }
        }
    }
    BackHandler { back() }
    // A page that is still busy (or hangs) does not answer: back must not look dead, so the page closes.
    LaunchedEffect(asking) {
        if (!asking) return@LaunchedEffect
        delay(ANSWER_MS)
        asking = false
        done(null)
    }

    WebPageFrame(
        title = title,
        texts = texts,
        phase = state.phase,
        onBack = ::back,
        onClose = { done(null) },
        onRetry = state::retry,
        onLogin = onLogin,
        modifier = modifier,
    ) {
        PageHost(base, path, state, keep, texts, ready)
    }
}

/**
 * The page of the Tick itself, without anything around it: it asks for the one-time link, opens it, follows the theme of
 * the app and answers the page when that asks for a file. What it is doing is in [state]; what the caller draws around
 * it or over it follows that ([WebPage], and the map of the place chooser: `WebMap`).
 */
@Composable
internal fun PageHost(base: String, path: String, state: WebPageState, keep: WebKeep, texts: WebTexts, ready: String? = null) {
    val repo = LocalRepository.current
    val colors = TickTheme.colors
    val dark by rememberUpdatedState(colors.isDark)
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val files = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        // The screen was made again meanwhile (a rotation, or Android stopped the app): the page that asked is gone,
        // and the one that took its place cannot be given a file it did not ask for.
        if (files != null && keep.files == null) Tell.show(context, texts.fileAgain)
        keep.answerFiles(files)
    }

    // A fresh link: at the start (unless the page continues from what was kept) and on every retry.
    LaunchedEffect(state.attempt) {
        if (state.hostless || state.attempt == 0 && keep.restored) return@LaunchedEffect
        val url = state.link(if (base.isEmpty()) WebLink.Failed else repo.webLink(WebAddress.landing(path, dark))) ?: return@LaunchedEffect
        val view = keep.view ?: return@LaunchedEffect
        view.loadUrl(url, WebHost.linkHeaders)
    }
    // The page draws something: is it what was asked for? Not for ever: a page that never says so is shown as it is.
    if (ready != null) LaunchedEffect(state.drawn) {
        if (!state.drawn) return@LaunchedEffect
        withTimeoutOrNull(READY_MS) { while (keep.view?.let { WebHost.holds(it, ready) } == false) delay(READY_STEP_MS) }
        // It is in the page now, but the screen may still have the picture from before it.
        withTimeoutOrNull(PICTURE_MS) { keep.view?.let { WebHost.pictured(it) } }
        state.ready()
    }
    // The app's theme changed while the page was open.
    LaunchedEffect(colors, state.phase) { if (state.phase == WebPhase.SHOWN) keep.view?.let { WebHost.applyTheme(it, dark, TickPalettes.of(colors)) } }

    // A page host whose process died is of no use any more: a new one takes its place (the old one is released).
    key(state.generation) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                pageHost(ctx, keep, state::noHost) {
                    WebHost.configure(this)
                    setBackgroundColor(colors.bg.toArgb())
                    webViewClient = TickWebClient(base, state) { url -> WebHost.openInBrowser(ctx, url) }
                    webChromeClient = FileChooserClient(keep) { intent ->
                        try {
                            picker.launch(intent)
                            true
                        } catch (_: ActivityNotFoundException) {
                            false
                        }
                    }
                    setDownloadListener { url, _, disposition, mime, _ -> WebHost.download(ctx, base, url.orEmpty(), disposition, mime) }
                    keep.view = this
                    // Only a history with a page in it counts: otherwise there is nothing to continue from.
                    keep.restored = (keep.saved?.let { restoreState(it) }?.size ?: 0) > 0
                    keep.saved = null
                }
            },
            onRelease = { view ->
                // The screen is gone (or this page host died): the page stops and its process is given back.
                // Nothing keeps the view after this: no leak.
                keep.answerFiles(null)
                release(view, keep)
            },
        )
    }
}

/** How the page host without a session ended ([PublicWebPage]). */
sealed interface PublicEnd {
    /** Closed by the person, or the page went to the Tick's login page: back to the app's own login screen. */
    data object Closed : PublicEnd

    /**
     * The page logged someone in. [cookie] is that session (`tick_session=<value>`), to trade once for the app's own
     * key (`TickRepository.loginWithWebSession`). A secret: never log it, never store it.
     */
    class Session(val cookie: String) : PublicEnd {
        override fun toString(): String = "Session(***)"
    }
}

/** What a public page did that ends the host. */
enum class PublicOutcome { TO_LOGIN, ARRIVED }

/** Where the page host without a session is. No Android in here, so every step has a test. Main thread only. */
class PublicPageState : PublicWebEvents {
    var phase by mutableStateOf(WebPhase.LOADING)
        private set

    /** Goes up each time the page has to be opened again (Try again). */
    var attempt by mutableIntStateOf(0)
        private set

    /** Set once, by the first of the two: the page went to the login page, or to the start page. */
    var outcome: PublicOutcome? by mutableStateOf(null)
        private set

    /** Goes up when the page host died and a new one has to be made. */
    var generation by mutableIntStateOf(0)
        private set

    /** As [WebPageState.hostless]. */
    var hostless = false
        private set

    private var errored = false

    fun noHost() {
        hostless = true
        failed(offline = false)
    }

    override fun shown() {
        if (phase == WebPhase.LOADING && !errored) phase = WebPhase.SHOWN
    }

    override fun toLogin() {
        if (outcome == null) outcome = PublicOutcome.TO_LOGIN
    }

    override fun arrived() {
        if (outcome == null) outcome = PublicOutcome.ARRIVED
    }

    override fun failed(offline: Boolean) {
        if (outcome != null) return
        errored = true
        phase = if (offline || phase == WebPhase.OFFLINE) WebPhase.OFFLINE else WebPhase.FAILED
    }

    override fun crashed() {
        if (outcome != null) return
        errored = true
        phase = WebPhase.FAILED
        generation++
    }

    fun retry() {
        errored = false
        if (hostless) generation++
        hostless = false
        phase = WebPhase.LOADING
        attempt++
    }
}

/**
 * One of the Tick's pages for someone who is not logged in (making an account, a forgotten password), inside the app
 * and WITHOUT a session: no one-time link, no key, nothing of an account. Over the whole screen, with the app's own
 * top bar.
 *
 * - It starts empty and leaves nothing: everything the page host keeps is wiped before the page opens and again when
 *   this screen goes ([WebHost.wipeNow]). A cookie that is found here was therefore set by this page, just now.
 * - Only the few public pages load ([WebAddress.publicTarget], [PublicWebClient]); the same settings as every page
 *   host ([WebHost.configure]): no JavaScript interface, no files, no location.
 * - The Tick's login page means "back to the app's login". The Tick's start page means the page logged someone in:
 *   it is not loaded; the host reads the session cookie of [base], once, and hands it over as [PublicEnd.Session].
 *
 * @param base the Tick the person typed (`TickAddress.normalize`); nothing is read from or sent to another address.
 * @param path [WebAddress.SIGNUP_PATH] or [WebAddress.FORGOT_PATH]; anything else shows "could not be opened".
 */
@Composable
fun PublicWebPage(base: String, path: String, title: String, texts: WebTexts, onEnd: (PublicEnd) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = TickTheme.colors
    val state = remember { PublicPageState() }
    val keep = rememberSaveable(saver = KeepSaver) { WebKeep() }
    val dark by rememberUpdatedState(colors.isDark)
    val onEndNow by rememberUpdatedState(onEnd)
    var closed by remember { mutableStateOf(false) }
    fun end(result: PublicEnd) {
        if (closed) return
        closed = true
        onEndNow(result)
    }

    val outcome = state.outcome
    LaunchedEffect(outcome) {
        when (outcome) {
            PublicOutcome.TO_LOGIN -> end(PublicEnd.Closed)
            // Read here, once, for the Tick that was typed. No cookie: nobody was logged in, so back to the login.
            PublicOutcome.ARRIVED -> end(WebHost.sessionCookie(base)?.let { PublicEnd.Session(it) } ?: PublicEnd.Closed)
            null -> Unit
        }
    }
    // First everything of earlier pages goes, then the page opens; again on every retry.
    LaunchedEffect(state.attempt) {
        if (state.hostless || state.attempt == 0 && keep.restored) return@LaunchedEffect
        val url = WebAddress.publicLanding(base, path, dark)
        if (url == null) {
            state.failed(offline = false)
            return@LaunchedEffect
        }
        WebHost.wipeNow(context) {
            val view = keep.view
            if (view != null) view.loadUrl(url) else keep.pending = url
        }
    }
    LaunchedEffect(colors, state.phase) { if (state.phase == WebPhase.SHOWN) keep.view?.let { WebHost.applyTheme(it, dark, TickPalettes.of(colors)) } }
    // Nothing of the page stays on the phone.
    DisposableEffect(Unit) { onDispose { WebHost.wipeNow(context) } }

    fun back() {
        val view = keep.view
        if (state.phase == WebPhase.SHOWN && view != null && view.canGoBack()) view.goBack() else end(PublicEnd.Closed)
    }
    BackHandler { back() }

    WebPageFrame(
        title = title,
        texts = texts,
        phase = state.phase,
        onBack = ::back,
        onClose = { end(PublicEnd.Closed) },
        onRetry = state::retry,
        onLogin = { end(PublicEnd.Closed) },
        modifier = modifier,
    ) {
        key(state.generation) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    pageHost(ctx, keep, state::noHost) {
                        WebHost.configure(this)
                        setBackgroundColor(colors.bg.toArgb())
                        webViewClient = PublicWebClient(base, state) { url -> WebHost.openInBrowser(ctx, url) }
                        keep.view = this
                        keep.restored = (keep.saved?.let { restoreState(it) }?.size ?: 0) > 0
                        keep.saved = null
                        keep.pending?.let { loadUrl(it) }
                        keep.pending = null
                    }
                },
                onRelease = { view ->
                    release(view, keep)
                },
            )
        }
    }
}

/**
 * A page host, set up by [configure]; or an empty view when the phone has no WebView to give at the moment (it is
 * switched off, or the store is replacing it): making one then throws. [none] hears about that.
 */
internal fun pageHost(context: Context, keep: WebKeep, none: () -> Unit, configure: WebView.() -> Unit): View {
    WebHost.opened(context)
    var made: WebView? = null
    return try {
        WebView(context).also { made = it }.apply(configure)
    } catch (e: RuntimeException) {
        Log.w("Tick", "no page host", e)
        keep.view = null
        made?.destroy()
        WebHost.closed()
        none()
        View(context)
    }
}

/** The end of what [pageHost] gave. */
internal fun release(view: View, keep: WebKeep) {
    if (view !is WebView) return
    if (keep.view === view) keep.view = null
    view.setDownloadListener(null)
    view.webChromeClient = null
    view.destroy()
    WebHost.closed()
}

/** The system's file picker for an upload of the page (the backup to restore, a file to import). No storage permission. */
private class FileChooserClient(private val keep: WebKeep, private val launch: (Intent) -> Boolean) : WebChromeClient() {
    override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams): Boolean {
        keep.answerFiles(null) // an earlier question that never got its answer
        keep.files = filePathCallback
        val started = launch(fileChooserParams.createIntent())
        if (!started) keep.answerFiles(null)
        return true
    }
}

/**
 * What is around a page of the Tick inside the app: the top bar (back, the title, close) and, while the page is not on
 * screen, what is going on instead. Apart from [WebPage] so it can be drawn without a page (a screenshot).
 */
@Composable
fun WebPageFrame(
    title: String,
    texts: WebTexts,
    phase: WebPhase,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    page: @Composable () -> Unit,
) {
    val colors = TickTheme.colors
    // A keyboard that is still open for a field of the screen below (the title of a new task) would take half the page.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }
    Box(
        modifier
            .fillMaxSize()
            .background(colors.bg)
            // A tap here is not a tap on the screen below.
            .pointerInput(Unit) { detectTapGestures { } }
            // Nor is a swipe over the bar or the "loading" text one that opens the app's drawer.
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume() } }
            .semantics { paneTitle = title },
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // As high as the bar of the other screens; the strip for "Saving…" under it is the page's own (`html.app-native #topbar`).
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                BarButton(TickIcons.Back, stringResource(texts.back), onBack)
                Text(
                    text = title,
                    style = TickTheme.type.title,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                BarButton(TickIcons.Close, stringResource(texts.close), onClose)
            }
            // Clipped: until the page is there a page host paints its background over everything it may draw on, and
            // without this that was the whole screen, top bar included.
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                page()
                if (phase != WebPhase.SHOWN) WebStatus(phase, texts, onRetry, onLogin)
            }
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.size(22.dp))
    }
}

// Instead of the page: a quiet line while it opens, or what is wrong with the one thing to do about it. It covers the
// page host, so a half-drawn page or the browser's own error page is never seen.
@Composable
private fun WebStatus(phase: WebPhase, texts: WebTexts, onRetry: () -> Unit, onLogin: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Box(
        Modifier.fillMaxSize().background(colors.bg).pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 72.dp, bottom = 24.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.block),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (phase) {
                WebPhase.LOADING -> Text(stringResource(texts.loading), style = type.body, color = colors.muted, textAlign = TextAlign.Center)
                WebPhase.OFFLINE -> {
                    Text(stringResource(texts.offline), style = type.body, color = colors.text, textAlign = TextAlign.Center)
                    StatusButton(stringResource(texts.retry), onRetry)
                }
                WebPhase.FAILED -> {
                    Text(stringResource(texts.failed), style = type.body, color = colors.text, textAlign = TextAlign.Center)
                    StatusButton(stringResource(texts.retry), onRetry)
                }
                WebPhase.NEEDS_LOGIN -> {
                    Text(stringResource(texts.relogin), style = type.body, color = colors.text, textAlign = TextAlign.Center)
                    Text(stringResource(texts.reloginNote), style = type.label, color = colors.muted, textAlign = TextAlign.Center)
                    StatusButton(stringResource(texts.reloginButton), onLogin)
                }
                WebPhase.SHOWN -> Unit
            }
        }
    }
}

@Composable
private fun StatusButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = TickTheme.shapes.control, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(label, style = TickTheme.type.body, fontWeight = FontWeight.SemiBold)
    }
}

/** How long the page gets to draw what was asked for, before it is shown as it is; and how often the app looks. */
private const val READY_MS = 15_000L
private const val READY_STEP_MS = 50L

/** How long the page gets to put on the screen what is in it, before it is shown as it is. */
private const val PICTURE_MS = 1_500L

/** How long the page may take to say whether it has a question open, before back closes it. */
private const val ANSWER_MS = 1000L
