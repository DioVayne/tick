package nl.detussenpartij.tick.core.web

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.design.TickPalette
import nl.detussenpartij.tick.core.design.TickPalettes
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** What the page host tells the screen around it. Always called on the main thread. */
interface WebEvents {
    /** A page of the Tick itself is on screen. */
    fun shown()

    /** The page went to the fixed "finished" address; [reason] is its hint (`closed`, `logout`, `deleted`) or null. */
    fun done(reason: String?)

    /** The page was sent to the Tick's login page: its session ended, or the one-time link did not work. */
    fun sessionLost()

    /** The page could not be loaded. [offline]: there was no answer at all (no connection, a time-out). */
    fun failed(offline: Boolean)

    /** The process that draws the page died. This page host cannot be used again: a next try needs a new one. */
    fun crashed()
}

/**
 * The rules of the page host, as a [WebViewClient]: which addresses load, which go to the phone's browser and which
 * are refused ([WebAddress.target]).
 *
 * Only pages of the Tick at [base] load. That is decided twice: when the page asks to go somewhere
 * ([shouldOverrideUrlLoading]) and again when a load really starts ([onPageStarted]), for the cases where the first is
 * not asked (a redirect of the first load on some WebView versions, a step in the history).
 *
 * Only navigations are decided here: of the page itself and of every frame in it. What a page draws (its pictures,
 * styles and scripts, the map's tiles from `tile.openstreetmap.org`) is not a navigation and is not looked at; the
 * Tick's own security policy says which of those may load (`img-src` in src/index.ts). So a map tile loads as a
 * picture, while the same site as a page or in a frame is refused like every other site.
 *
 * @param openExternal opens a plain web address of another site in the phone's browser.
 */
class TickWebClient(
    private val base: String,
    private val events: WebEvents,
    private val openExternal: (String) -> Unit,
) : WebViewClient() {

    /** A page of the Tick has come in: from then on a load that fails is a part of it (a tile of the map), or a next page. */
    private var opened = false

    // The page is finished. The host reads nothing from its address but the reason.
    private fun finished(url: String) = events.done(WebAddress.doneReason(url))

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString().orEmpty()
        return when (WebAddress.target(base, url)) {
            WebTarget.OWN -> false
            WebTarget.DONE -> true.also { if (request.isForMainFrame) finished(url) }
            WebTarget.LOGIN -> true.also { if (request.isForMainFrame) events.sessionLost() }
            // Another site never loads here, also not in a frame. Only a link of the page itself goes to the browser.
            WebTarget.EXTERNAL -> true.also { if (request.isForMainFrame) openExternal(url) }
            WebTarget.REFUSED -> true
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        when (WebAddress.target(base, url.orEmpty())) {
            WebTarget.OWN -> opened = true
            WebTarget.DONE -> {
                view.stopLoading()
                finished(url.orEmpty())
            }
            WebTarget.LOGIN -> {
                view.stopLoading()
                events.sessionLost()
            }
            // Not opened in the browser from here: nobody tapped a link, the load just ended up somewhere else.
            WebTarget.EXTERNAL, WebTarget.REFUSED -> {
                view.stopLoading()
                events.failed(offline = false)
            }
        }
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (WebAddress.target(base, url.orEmpty()) == WebTarget.OWN) events.shown()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        // Only the page itself; a picture or script that fails is the page's own business.
        if (request.isForMainFrame) events.failed(offline = true)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame && errorResponse.statusCode >= 500) events.failed(offline = false)
    }

    /**
     * A certificate that is not right is never accepted: that load stops. The page itself is only given up when it was
     * the page's own ([ownCertificate]); of anything else in it (one tile of the map) just that part is not there.
     */
    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        if (ownCertificate(base, error, opened)) events.failed(offline = false)
    }

    /** The page's process died (out of memory, a crash): the page host is thrown away instead of the app. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        events.crashed()
        return true
    }
}

/**
 * Is a refused certificate that of the page itself? The phone does not say which load it was: before a page came in
 * ([opened]) it is the page, wherever that was sent on to, and after that everything from the Tick's own address, which
 * then has a certificate that is not right.
 */
private fun ownCertificate(base: String, error: SslError, opened: Boolean): Boolean = !opened || WebAddress.origin(error.url.orEmpty()) == WebAddress.origin(base)

/** What the page host without a session tells the screen around it. Always called on the main thread. */
interface PublicWebEvents {
    /** One of the public pages is on screen. */
    fun shown()

    /** The page went to the Tick's login page (or said it is finished): back to the app's own login screen. */
    fun toLogin()

    /** The page went to the Tick's start page: it may have logged someone in. The host looks for the session. */
    fun arrived()

    /** The page could not be loaded. [offline]: there was no answer at all. */
    fun failed(offline: Boolean)

    /** The process that draws the page died. */
    fun crashed()
}

/**
 * The rules of the page host WITHOUT a session (making an account, a forgotten password), as a [WebViewClient]:
 * [WebAddress.publicTarget] decides, when the page asks to go somewhere and again when a load really starts. Stricter
 * than [TickWebClient]: only the few public pages load, and a page that answers with an error (a Tick that does not
 * offer it gives 404) counts as failed.
 */
class PublicWebClient(
    private val base: String,
    private val events: PublicWebEvents,
    private val openExternal: (String) -> Unit,
) : WebViewClient() {

    /** As in [TickWebClient]. */
    private var opened = false

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString().orEmpty()
        return when (WebAddress.publicTarget(base, url)) {
            PublicTarget.OWN -> false
            // A frame can never end the page, find a session or open the browser.
            PublicTarget.LOGIN -> true.also { if (request.isForMainFrame) events.toLogin() }
            PublicTarget.ARRIVED -> true.also { if (request.isForMainFrame) events.arrived() }
            PublicTarget.EXTERNAL -> true.also { if (request.isForMainFrame) openExternal(url) }
            PublicTarget.REFUSED -> true
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        when (WebAddress.publicTarget(base, url.orEmpty())) {
            PublicTarget.OWN -> opened = true
            PublicTarget.LOGIN -> {
                view.stopLoading()
                events.toLogin()
            }
            PublicTarget.ARRIVED -> {
                view.stopLoading()
                events.arrived()
            }
            PublicTarget.EXTERNAL, PublicTarget.REFUSED -> {
                view.stopLoading()
                events.failed(offline = false)
            }
        }
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (WebAddress.publicTarget(base, url.orEmpty()) == PublicTarget.OWN) events.shown()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) events.failed(offline = true)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame && errorResponse.statusCode >= 400) events.failed(offline = false)
    }

    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        if (ownCertificate(base, error, opened)) events.failed(offline = false)
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        events.crashed()
        return true
    }
}

/** What the page host of the map without a login tells the map around it. Always called on the main thread. */
interface OpenMapEvents {
    /** The page is on the screen; its map may still be on its way. */
    fun shown()

    /** This Tick does not have the page: it said so, or sent the app somewhere else (an older Tick: to its login). */
    fun missing()

    /** The page could not be loaded. [offline]: there was no answer at all. */
    fun failed(offline: Boolean)

    /** The process that draws the page died. */
    fun crashed()
}

/**
 * The rules of the page host of the map without a login, as a [WebViewClient]: [WebAddress.mapTarget] decides, when the
 * page asks to go somewhere and again when a load really starts. The strictest of the three: one address loads and
 * nothing else, in the page itself and in a frame. The Tick's own login page is not a way back to anything here, it is
 * refused like the rest.
 */
class MapWebClient(
    private val base: String,
    private val events: OpenMapEvents,
    private val openExternal: (String) -> Unit,
) : WebViewClient() {

    /** As in [TickWebClient]. */
    private var opened = false

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString().orEmpty()
        val target = WebAddress.mapTarget(base, url)
        if (request.isForMainFrame) when {
            target == MapTarget.OWN -> return false
            // The page did not come: the Tick sent the app on to another one.
            !opened -> events.missing()
            // Only what somebody tapped: no script of the page and no redirect opens the browser.
            target == MapTarget.EXTERNAL && request.hasGesture() && !request.isRedirect -> openExternal(url)
        }
        return true
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        if (WebAddress.mapTarget(base, url.orEmpty()) == MapTarget.OWN) {
            opened = true
        } else {
            view.stopLoading()
            events.missing()
        }
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (WebAddress.mapTarget(base, url.orEmpty()) == MapTarget.OWN) events.shown()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError?) {
        if (request.isForMainFrame) events.failed(offline = true)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (!request.isForMainFrame) return
        if (errorResponse.statusCode >= 500) events.failed(offline = false) else events.missing()
    }

    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        if (ownCertificate(base, error, opened)) events.failed(offline = false)
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
        events.crashed()
        return true
    }
}

/** The page host's settings and what it keeps on the phone. */
object WebHost {
    /**
     * Sets [view] up for a page of the Tick. What a page needs is on (JavaScript, its own storage); everything that
     * reaches outside the page is off:
     *
     * - no JavaScript interface is ever added: the page cannot call into the app;
     * - no files and no content providers of the phone (`file:`, `content:`);
     * - no plain-http parts in an https page;
     * - Safe Browsing stays on;
     * - no new windows, no location for the page, no cookies for other sites.
     *
     * It also says that the page is as high as its room. Without layout parameters of its own the view gets "as high
     * as its content" from Compose, and then a page host answers 0 for the height of the window (`vh` in CSS): the
     * panel of the map (`max-height: 55vh`), with the button that chooses the place, was not there at all.
     *
     * And a finger that comes down on the page belongs to the page, whichever way it goes: a drag sideways moved the
     * map a little and then pulled the app's drawer open over it.
     */
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun configure(view: WebView) {
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.setOnTouchListener { page, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) page.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
    }

    /** The extra header the one-time link is opened with ([WebAddress.APP_HEADER]). */
    val linkHeaders: Map<String, String> = mapOf(WebAddress.APP_HEADER to WebAddress.APP_HEADER_VALUE)

    /**
     * Sets the theme of the page that is shown to the app's (`data-theme` and `data-palette`, as `public/theme.js`
     * does): the colour theme is not in the address, and both can change after the page was opened. The colour theme
     * goes into the page host's own storage too, so the next page starts with it. Fixed text: nothing from outside
     * goes into the script ([palette] is one of the app's own).
     */
    fun applyTheme(view: WebView, dark: Boolean, palette: TickPalette) = view.evaluateJavascript(themeScript(dark, palette), null)

    internal fun themeScript(dark: Boolean, palette: TickPalette): String {
        val theme = if (dark) "dark" else "light"
        val (store, show) = if (palette.id == TickPalettes.Standard.id) {
            "localStorage.removeItem('tick.palette')" to "delete r.palette"
        } else {
            "localStorage.setItem('tick.palette','${palette.id}')" to "r.palette='${palette.id}'"
        }
        return "(function(){try{sessionStorage.setItem('tick.nativeTheme','$theme');$store}catch(e){}" +
            "var r=document.documentElement.dataset;r.theme='$theme';$show})()"
    }

    /**
     * The back button while a question of the page is open ("Restore backup?"): that question closes as with Escape,
     * not the whole page, as the phone's browser does it for the web app. [then] hears whether there was one; it is
     * called on the main thread, and never when the page does not answer any more. Fixed text: nothing from outside
     * goes into the script, and the only thing that comes back is yes or no.
     */
    fun closeDialog(view: WebView, then: (Boolean) -> Unit) = view.evaluateJavascript(CLOSE_DIALOG) { then(it == "true") }

    // `cancel` first, as for Escape: a dialog that has something to do on closing hears it, and may refuse.
    internal const val CLOSE_DIALOG =
        "(function(){var d=Array.prototype.slice.call(document.querySelectorAll('dialog[open]')).pop();if(!d)return false;" +
            "if(d.dispatchEvent(new Event('cancel',{cancelable:true})))d.close();return true})()"

    /** How long a page that will say itself that it is ready may take before it is read as an older one, in ms. */
    private const val SIGN_MS = 5_000

    /** Is [question] true in the page? A fixed text of the app, never anything from outside; only yes or no comes back. */
    internal suspend fun holds(view: WebView, question: String): Boolean = ask(view, question) == "true"

    /** What the page answers to [script], as JSON. It never comes when the page does not answer any more: put a time on it. */
    internal suspend fun ask(view: WebView, script: String): String? = suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) }
    }

    /** Waits until what is in the page now is what the next picture of it shows. May never come (see [ask]): put a time on it. */
    internal suspend fun pictured(view: WebView): Unit = suspendCancellableCoroutine { cont ->
        view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (cont.isActive) cont.resume(Unit)
            }
        })
    }

    /**
     * `p` is the page with the one block (`single` in public/settingsview.js). It draws itself twice: at once with
     * what the browser remembers, everything switched off, and again when the server has answered (`openSettings`);
     * some blocks then ask the server once more. A Tick since Q-119 says itself when all of that is done, also when it
     * failed or there is no connection: `data-ready="1"` (`public/setready.js`). `sign` is that word.
     *
     * An older Tick never says it. `wait` tells the two apart, so an old page need not be waited for in vain: the page
     * of a new one names the script in its head, from the first moment and whether or not it has run. Should the sign
     * still not come (a page and a script of two versions, one request that hangs), then after [SIGN_MS] the page is
     * read as an older one.
     */
    private const val SETTINGS_SIGN =
        "var p=document.querySelector('.set-single');if(!p)return false;" +
            "p.seen=p.seen||Date.now();var sign=p.dataset.ready==='1'," +
            "wait=!!document.querySelector('link[href=\"/setready.js\"]')&&Date.now()-p.seen<$SIGN_MS;"

    /**
     * An older page. Between its two times it is empty or grey, and one block says "only online" already. The field of
     * the webhook tells them apart, because it is in the page whichever block is open (`advancedBlock`,
     * `paintWebhook`): it can be used once the server answered; there is a line above it that says "only online" once
     * it did not; and until then neither. `up` is 1 with an answer, 0 without a connection and null while it is not
     * known. A page that is built another way (no such field) counts as answered.
     */
    private const val SETTINGS_UP =
        "var k=p.querySelector('.set-keys'),a=k&&k.closest('.set-block'),u=a&&a.querySelector('input.set-url[type=url]')," +
            "n=u&&u.disabled?u.closest('.set-inline').previousElementSibling:null," +
            "up=!u||!u.disabled?1:n&&n.textContent?0:null;"

    /**
     * The one block of the web app's Settings a page was opened for is there with all that is in it, and it can be used;
     * or it says itself that there is no connection. In an older page ([SETTINGS_UP]) some blocks are empty, or keep the
     * one line they had (`was`), until the server has answered once more (`paintCalendar`, `paintKeys`,
     * `paintHaSettings`). Fixed text, and only yes or no comes back.
     */
    const val SETTINGS_READY =
        "(function(){" + SETTINGS_SIGN + "if(sign)return true;if(wait)return false;" + SETTINGS_UP +
            "var o=p.querySelector('.set-only');if(!o||!o.open)return false;" +
            "var b=o.contains(k)?k:o.querySelector('.set-body');if(!b)return true;" +
            "if(up===null){p.was=b.textContent;return false}if(up===0)return true;" +
            "var c=b.children;if(c.length!==1||!c[0].classList.contains('set-note'))return c.length>0;" +
            "return p.was!==undefined&&b.textContent!==p.was})()"

    /**
     * The row "Background photo" of the web app's Settings (`backgroundRow` in public/settingsview.js) is there, and
     * it is all the page shows. That row is in the block "Display", which the web app does not open as a page of its
     * own (it is not in `NATIVE_SECTIONS` of public/native.js): the page is opened for another block, and this puts
     * the one with the photo in its place, with the web app's own classes for "only this block" (`single`). The rest
     * of "Display" is the look of a browser, which the app has itself: hidden, row by row, and again when the web app
     * draws the block again (before the phone shows that). Not with a rule of CSS: that takes `:has()`, which a WebView
     * older than 105 does not know, and it then throws the whole rule away.
     * Asked again after the page was made again (the phone was turned): it does no harm twice.
     *
     * As the other blocks it is not shown before the server has answered: whether there is a photo to remove comes with
     * that. The sign is about the blocks that are open, and goes for a moment when one opens or closes. So the photo's
     * takes the place of the other at once, that one is closed, and only a sign that is seen after that counts. An older
     * page is only touched when it is known how it stands. Fixed text, and only yes or no comes back.
     */
    const val BACKGROUND_READY =
        "(function(){" + SETTINGS_SIGN + SETTINGS_UP +
            "var i=p.querySelector('.set-block input[type=file][accept^=\"image\"]');if(!i)return false;" +
            "var b=i.closest('.set-block');if(b.classList.contains('set-only'))return b.open&&(sign||!wait&&up!==null);" +
            "if(!sign&&!wait&&up===null)return false;" +
            "p.querySelectorAll('.set-only').forEach(function(e){e.classList.remove('set-only');e.open=false});" +
            "p.querySelectorAll('.set-only-group').forEach(function(e){e.classList.remove('set-only-group')});" +
            "b.classList.add('set-only');b.closest('.set-group').classList.add('set-only-group');b.open=true;" +
            "b.querySelectorAll('.set-body').forEach(function(c){var h=function(){[].forEach.call(c.children,function(r){" +
            "if(r.querySelector('input[type=file]'))r.style.setProperty('border-top','0','important');" +
            "else r.style.setProperty('display','none','important')})};" +
            "h();new MutationObserver(h).observe(c,{childList:true})});return !sign&&!wait})()"

    /**
     * Opens [url] in the phone's browser. Only a plain web address ([WebTarget.EXTERNAL]); the intent names no app and
     * carries nothing of the page.
     */
    fun openInBrowser(context: Context, url: String) {
        if (WebAddress.origin(url) == null) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // No browser on this phone: nothing to open it with.
        }
    }

    /**
     * Hands a download of the page (the backup) to the phone's download manager: it lands in Downloads with a
     * notification, without a storage permission. Only a download from the Tick at [base] itself; the page's session
     * cookie goes with it, as the file is behind the login.
     *
     * @return false when it was refused or the phone has no download manager.
     */
    fun download(context: Context, base: String, url: String, contentDisposition: String?, mimeType: String?): Boolean {
        if (WebAddress.target(base, url) != WebTarget.OWN) return false
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return false
        return try {
            val request = DownloadManager.Request(Uri.parse(url))
            CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
            if (!mimeType.isNullOrEmpty()) request.setMimeType(mimeType)
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, contentDisposition, mimeType))
            manager.enqueue(request)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /** The preferences file of the page host: only [USED]. */
    const val PREFS = "tick_web"

    /** Set while the page host may hold something of the account (a cookie, the pages' storage). */
    const val USED = "used"

    /** Set from the moment a [wipe] is asked for until it is done. */
    const val OWED = "owed"

    // The page hosts that exist now (one at most, in practice).
    private val live = AtomicInteger(0)

    /**
     * Reads [PREFS] for whoever needs it on the main thread later: Android keeps a file it read once. For the start of
     * the app, on a background thread. A [wipe] that was asked for and did not get its turn is done now.
     */
    fun ahead(context: Context) {
        // The app was ended before the main thread came to an earlier [wipe].
        if (context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(OWED, false)) wipe(context)
    }

    /** A page host is being made: from now on there may be something of the account in it, so the next [wipe] has work. */
    fun opened(context: Context) {
        live.incrementAndGet()
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(USED, false)) prefs.edit().putBoolean(USED, true).apply()
    }

    /** That page host is gone. */
    fun closed() {
        live.updateAndGet { if (it > 0) it - 1 else 0 }
    }

    /**
     * Removes everything the page host keeps on the phone: the session cookie, the pages' own storage (the web app's
     * copy of the tasks) and the files it kept of pages. Called when the account leaves the phone (logout, a revoked
     * key, another login), so nothing of one account is left for the next. Safe from any thread.
     *
     * When no page was opened since the last wipe nothing happens: starting the phone's WebView just to find it empty
     * would make every login slower. While a page is still open the mark stays, so the wipe that comes with the next
     * login cleans up whatever that page wrote in its last moment.
     *
     * @param clear what does the wiping, on the main thread; only tests replace it.
     */
    fun wipe(context: Context, clear: Runnable? = null) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(USED, false) && !prefs.getBoolean(OWED, false)) return
        val main = Looper.myLooper() == Looper.getMainLooper()
        prefs.edit().putBoolean(OWED, true).apply { if (live.get() == 0) remove(USED) }.run { if (main) apply() else commit() }
        val run = Runnable {
            (clear ?: Runnable { clearAll(app) }).run()
            prefs.edit().remove(OWED).apply()
        }
        if (main) run.run() else Handler(Looper.getMainLooper()).post(run)
    }

    /**
     * Removes everything the page host keeps, now and whatever was or was not opened before, and calls [then] on the
     * main thread once the cookies are really gone. For the page host without a session: it starts empty (no cookie
     * of an earlier account can be found in it) and leaves nothing behind. Call on the main thread.
     *
     * @param clear what does the wiping; it must call its argument when done. Only tests replace it.
     */
    fun wipeNow(context: Context, clear: ((Runnable) -> Unit)? = null, then: Runnable = Runnable { }) {
        val app = context.applicationContext
        if (live.get() == 0) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(USED).apply()
        (clear ?: { done -> clearAll(app, done) })(then)
    }

    /**
     * The session cookie of the Tick at [base] as the page host holds it right now (`tick_session=<value>`), or null.
     * Only for the page host without a session, once, right after the page logged someone in: the app trades it for
     * its own key and ends that session (`Login.withSession`). Never log or store what this returns.
     */
    fun sessionCookie(base: String): String? {
        if (WebAddress.origin(base) != base) return null
        return try {
            Login.webSessionCookie(CookieManager.getInstance().getCookie(base))
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun clearAll(app: Context, then: Runnable? = null) {
        // [then] runs once: when the cookies are gone, or at once when there is no WebView to wipe.
        val ran = AtomicBoolean(false)
        val once = then?.let { t -> Runnable { if (ran.compareAndSet(false, true)) t.run() } }
        try {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies(once?.let { done -> ValueCallback<Boolean> { done.run() } })
            cookies.flush()
            WebStorage.getInstance().deleteAllData()
            // The files of pages (the HTTP cache) can only be cleared through a page host: one is made for it.
            WebView(app).apply {
                clearCache(true)
                destroy()
            }
        } catch (_: RuntimeException) {
            // No WebView on this phone (it is being updated, or was removed): then there is nothing of it to wipe.
            once?.run()
        }
    }
}
