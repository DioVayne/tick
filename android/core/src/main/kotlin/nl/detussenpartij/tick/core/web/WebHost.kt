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
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.atomic.AtomicInteger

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
 * @param openExternal opens a plain web address of another site in the phone's browser.
 */
class TickWebClient(
    private val base: String,
    private val events: WebEvents,
    private val openExternal: (String) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString().orEmpty()
        return when (WebAddress.target(base, url)) {
            WebTarget.OWN -> false
            WebTarget.DONE -> true.also { if (request.isForMainFrame) events.done(WebAddress.doneReason(url)) }
            WebTarget.LOGIN -> true.also { if (request.isForMainFrame) events.sessionLost() }
            // Another site never loads here, also not in a frame. Only a link of the page itself goes to the browser.
            WebTarget.EXTERNAL -> true.also { if (request.isForMainFrame) openExternal(url) }
            WebTarget.REFUSED -> true
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        when (WebAddress.target(base, url.orEmpty())) {
            WebTarget.OWN -> Unit
            WebTarget.DONE -> {
                view.stopLoading()
                events.done(WebAddress.doneReason(url.orEmpty()))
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

    /** A certificate that is not right is never accepted: the load stops. */
    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        events.failed(offline = false)
    }

    /** The page's process died (out of memory, a crash): the page host is thrown away instead of the app. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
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
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(view: WebView) {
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
    }

    /** The extra header the one-time link is opened with ([WebAddress.APP_HEADER]). */
    val linkHeaders: Map<String, String> = mapOf(WebAddress.APP_HEADER to WebAddress.APP_HEADER_VALUE)

    /**
     * Sets the theme of the page that is shown to the app's (`data-theme`, as `public/theme.js` does), for when the
     * app's theme changed after the page was opened. Fixed text: nothing from outside goes into the script.
     */
    fun applyTheme(view: WebView, dark: Boolean) {
        val theme = if (dark) "dark" else "light"
        view.evaluateJavascript(
            "(function(){try{sessionStorage.setItem('tick.nativeTheme','$theme')}catch(e){}document.documentElement.dataset.theme='$theme'})()",
            null,
        )
    }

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

    // The page hosts that exist now (one at most, in practice).
    private val live = AtomicInteger(0)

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
        if (!prefs.getBoolean(USED, false)) return
        if (live.get() == 0) prefs.edit().remove(USED).apply()
        val run = clear ?: Runnable { clearAll(app) }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else Handler(Looper.getMainLooper()).post(run)
    }

    private fun clearAll(app: Context) {
        try {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies(null)
            cookies.flush()
            WebStorage.getInstance().deleteAllData()
            // The files of pages (the HTTP cache) can only be cleared through a page host: one is made for it.
            WebView(app).apply {
                clearCache(true)
                destroy()
            }
        } catch (_: RuntimeException) {
            // No WebView on this phone (it is being updated, or was removed): then there is nothing of it to wipe.
        }
    }
}
